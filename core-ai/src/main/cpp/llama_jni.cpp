#include <atomic>
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

#define LOG_TAG "KeyVoiceLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_lastErrorMutex;
std::string g_lastError;

void setLastError(const std::string &msg) {
    std::lock_guard<std::mutex> lock(g_lastErrorMutex);
    g_lastError = msg;
    if (!msg.empty()) {
        LOGE("%s", msg.c_str());
    }
}

std::string getLastError() {
    std::lock_guard<std::mutex> lock(g_lastErrorMutex);
    return g_lastError;
}

/**
 * Android JNI の NewStringUTF は不正な UTF-8 バイト列（maxTokens 打ち切りでマルチバイト文字が
 * 途中で切れた場合など）で abort するため、有効な UTF-8 文字列へ安全にサニタイズする。
 */
std::string sanitizeUtf8(const std::string &input) {
    std::string out;
    out.reserve(input.size());
    const size_t n = input.size();
    size_t i = 0;
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(input[i]);
        if (c == 0) {
            ++i;
            continue;
        }
        if (c < 0x80) {
            out.push_back(static_cast<char>(c));
            ++i;
        } else if ((c & 0xE0) == 0xC0) {
            if (i + 1 < n && (static_cast<unsigned char>(input[i + 1]) & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x1F) << 6) | (static_cast<unsigned char>(input[i + 1]) & 0x3F);
                if (cp >= 0x80) {
                    out.append(input, i, 2);
                }
                i += 2;
            } else {
                ++i;
            }
        } else if ((c & 0xF0) == 0xE0) {
            if (i + 2 < n &&
                (static_cast<unsigned char>(input[i + 1]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(input[i + 2]) & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x0F) << 12) |
                              ((static_cast<unsigned char>(input[i + 1]) & 0x3F) << 6) |
                              (static_cast<unsigned char>(input[i + 2]) & 0x3F);
                if (cp >= 0x800 && !(cp >= 0xD800 && cp <= 0xDFFF)) {
                    out.append(input, i, 3);
                }
                i += 3;
            } else {
                ++i;
            }
        } else if ((c & 0xF8) == 0xF0) {
            if (i + 3 < n &&
                (static_cast<unsigned char>(input[i + 1]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(input[i + 2]) & 0xC0) == 0x80 &&
                (static_cast<unsigned char>(input[i + 3]) & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x07) << 18) |
                              ((static_cast<unsigned char>(input[i + 1]) & 0x3F) << 12) |
                              ((static_cast<unsigned char>(input[i + 2]) & 0x3F) << 6) |
                              (static_cast<unsigned char>(input[i + 3]) & 0x3F);
                if (cp >= 0x10000 && cp <= 0x10FFFF) {
                    out.append(input, i, 4);
                }
                i += 4;
            } else {
                ++i;
            }
        } else {
            ++i;
        }
    }
    return out;
}

struct LlamaSession {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int n_ctx = 512;
    std::mutex mu;
    // 次の入力が来て不要になった計算を、途中でやめるための印。
    std::atomic<bool> abort{false};
    std::vector<llama_token> lastPrompt;
    std::vector<llama_token> prefixTokens;
    std::vector<uint8_t> prefixState;

    ~LlamaSession() {
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

std::string jstringToStdString(JNIEnv *env, jstring jstr) {
    if (jstr == nullptr) return "";
    const char *chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return "";
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

// 指示文と例の部分は毎回同じなので、計算した状態を保存して使い回す。
// LFM のような畳み込みを持つモデルは途中からの削除ができないため、状態ごと戻す。
bool decodePrompt(LlamaSession *session, std::vector<llama_token> &tokens) {
    constexpr size_t MIN_REUSE = 64;
    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_memory_clear(mem, true);

    size_t done = 0;
    auto decodeTo = [&](size_t end) {
        llama_batch batch = llama_batch_get_one(tokens.data() + done, static_cast<int32_t>(end - done));
        if (llama_decode(session->ctx, batch) != 0) return false;
        done = end;
        return true;
    };

    const auto &saved = session->prefixTokens;
    if (!saved.empty() && saved.size() < tokens.size() && std::equal(saved.begin(), saved.end(), tokens.begin())) {
        if (llama_state_seq_set_data(session->ctx, session->prefixState.data(), session->prefixState.size(), 0) ==
            session->prefixState.size()) {
            done = saved.size();
        } else {
            llama_memory_clear(mem, true);
        }
    } else {
        // 前回の指示文と共通する部分が長ければ、そこまでを保存しておく。
        const auto &last = session->lastPrompt;
        size_t common = 0;
        while (common < last.size() && common + 1 < tokens.size() && last[common] == tokens[common]) common++;
        if (common >= MIN_REUSE) {
            if (!decodeTo(common)) return false;
            session->prefixState.resize(llama_state_seq_get_size(session->ctx, 0));
            const size_t written = llama_state_seq_get_data(
                    session->ctx, session->prefixState.data(), session->prefixState.size(), 0);
            if (written > 0 && written == session->prefixState.size()) {
                session->prefixTokens.assign(tokens.begin(), tokens.begin() + static_cast<long>(common));
            } else {
                session->prefixTokens.clear();
            }
        }
    }
    session->lastPrompt = tokens;
    return decodeTo(tokens.size());
}

std::string runCompletion(
        LlamaSession *session,
        const std::string &prompt,
        jint maxTokens,
        jfloat temperature,
        jfloat repeatPenalty,
        const std::string &stopSeq,
        const std::string &grammar) {
    if (prompt.empty()) {
        return "";
    }

    std::lock_guard<std::mutex> lock(session->mu);

    const int n_prompt_max = session->n_ctx - 16;
    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt_max));
    int n_tokens = llama_tokenize(
            session->vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            true,
            true);
    if (n_tokens < 0) {
        tokens.resize(static_cast<size_t>(-n_tokens));
        n_tokens = llama_tokenize(
                session->vocab,
                prompt.c_str(),
                static_cast<int32_t>(prompt.size()),
                tokens.data(),
                static_cast<int32_t>(tokens.size()),
                true,
                true);
    }
    if (n_tokens <= 0) {
        return "";
    }
    if (n_tokens > n_prompt_max) {
        n_tokens = n_prompt_max;
    }
    tokens.resize(static_cast<size_t>(n_tokens));

    if (!decodePrompt(session, tokens)) {
        LOGE("llama_decode failed for prompt (tokens=%d)", n_tokens);
        return "";
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler *sampler = llama_sampler_chain_init(sparams);
    if (!grammar.empty()) {
        llama_sampler *grammarSampler = llama_sampler_init_grammar(
                session->vocab,
                grammar.c_str(),
                "root");
        if (grammarSampler != nullptr) {
            llama_sampler_chain_add(sampler, grammarSampler);
        } else {
            LOGE("Failed to initialize GBNF grammar sampler");
        }
    }
    if (repeatPenalty > 1.001f) {
        llama_sampler_chain_add(
                sampler,
                llama_sampler_init_penalties(
                        llama_vocab_n_tokens(session->vocab),
                        64,
                        repeatPenalty,
                        0.0f,
                        0.0f));
    }
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(42));
    }

    std::string output;
    const int limit = std::max(1, std::min(static_cast<int>(maxTokens), session->n_ctx - n_tokens - 2));
    char pieceBuf[256];

    for (int step = 0; step < limit; ++step) {
        llama_token nextToken = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, nextToken)) {
            break;
        }

        int pieceLen = llama_token_to_piece(
                session->vocab,
                nextToken,
                pieceBuf,
                sizeof(pieceBuf) - 1,
                0,
                false);
        if (pieceLen > 0) {
            output.append(pieceBuf, static_cast<size_t>(pieceLen));
            if (!stopSeq.empty()) {
                auto pos = output.find(stopSeq);
                if (pos != std::string::npos) {
                    output.erase(pos);
                    break;
                }
            }
        }

        llama_batch nextBatch = llama_batch_get_one(&nextToken, 1);
        if (llama_decode(session->ctx, nextBatch) != 0) {
            break;
        }
    }

    llama_sampler_free(sampler);
    return sanitizeUtf8(output);
}

std::string runNBestCompletion(
        LlamaSession *session,
        const std::string &prompt,
        jint maxTokens,
        const std::string &stopSeq,
        jint maxCandidates) {
    if (prompt.empty() || maxCandidates <= 0) {
        return "";
    }

    std::lock_guard<std::mutex> lock(session->mu);
    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_memory_clear(mem, true);

    const int n_prompt_max = session->n_ctx - 16;
    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt_max));
    int n_tokens = llama_tokenize(
            session->vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            true,
            true);
    if (n_tokens < 0) {
        tokens.resize(static_cast<size_t>(-n_tokens));
        n_tokens = llama_tokenize(
                session->vocab,
                prompt.c_str(),
                static_cast<int32_t>(prompt.size()),
                tokens.data(),
                static_cast<int32_t>(tokens.size()),
                true,
                true);
    }
    if (n_tokens <= 0) {
        return "";
    }
    if (n_tokens > n_prompt_max) {
        LOGI("N-best: prompt too long");
        return "";
    }
    tokens.resize(static_cast<size_t>(n_tokens));

    llama_batch promptBatch = llama_batch_get_one(tokens.data(), n_tokens);
    if (llama_decode(session->ctx, promptBatch) != 0) {
        LOGE("llama_decode failed for n-best prompt (tokens=%d)", n_tokens);
        return "";
    }

    const int32_t n_vocab = llama_vocab_n_tokens(session->vocab);
    const float *logits = llama_get_logits_ith(session->ctx, -1);
    if (logits == nullptr || n_vocab <= 0) {
        return "";
    }

    // 先頭トークン上位候補を抽出（制御・EOG・PAD/UNK トークンを除外、最大 logit からの差が 3.0 以内）
    const int k = std::min<int>(std::max<int>(maxCandidates, 1), 5);
    const llama_token padTok = llama_vocab_pad(session->vocab);
    std::vector<std::pair<float, llama_token>> topFirst;
    topFirst.reserve(static_cast<size_t>(k + 1));

    for (llama_token tok = 0; tok < n_vocab; ++tok) {
        if (llama_vocab_is_eog(session->vocab, tok) ||
            llama_vocab_is_control(session->vocab, tok) ||
            tok == padTok ||
            (llama_vocab_get_attr(session->vocab, tok) & LLAMA_TOKEN_ATTR_UNKNOWN) != 0) {
            continue;
        }
        float val = logits[tok];
        if (static_cast<int>(topFirst.size()) < k) {
            topFirst.emplace_back(val, tok);
            if (static_cast<int>(topFirst.size()) == k) {
                std::sort(topFirst.begin(), topFirst.end(),
                          [](const auto &a, const auto &b) { return a.first > b.first; });
            }
        } else if (val > topFirst.back().first) {
            topFirst.back() = {val, tok};
            for (int j = k - 1; j > 0 && topFirst[j].first > topFirst[j - 1].first; --j) {
                std::swap(topFirst[j], topFirst[j - 1]);
            }
        }
    }
    std::sort(topFirst.begin(), topFirst.end(),
              [](const auto &a, const auto &b) { return a.first > b.first; });
    if (topFirst.empty()) {
        return "";
    }

    const float bestLogit = topFirst.front().first;
    std::vector<llama_token> branchStarts;
    for (const auto &item : topFirst) {
        if (branchStarts.empty() || (bestLogit - item.first) <= 3.0f) {
            branchStarts.push_back(item.second);
        }
    }

    const int limit = std::max(1, std::min(static_cast<int>(maxTokens), session->n_ctx - n_tokens - 2));
    char pieceBuf[256];
    std::vector<std::string> results;
    results.reserve(branchStarts.size());

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler *greedy = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(greedy, llama_sampler_init_greedy());

    for (size_t b = 0; b < branchStarts.size(); ++b) {
        if (b > 0) {
            // プロンプト部分の KV キャッシュを維持したまま生成トークンだけ削除
            if (!llama_memory_seq_rm(mem, 0, n_tokens, -1)) {
                break;
            }
        }

        std::string output;
        llama_token tok = branchStarts[b];
        bool completed = false;

        for (int step = 0; step < limit; ++step) {
            if (step > 0) {
                tok = llama_sampler_sample(greedy, session->ctx, -1);
                if (llama_vocab_is_eog(session->vocab, tok)) {
                    completed = true;
                    break;
                }
            }

            if (tok == padTok) break;
            int pieceLen = llama_token_to_piece(
                    session->vocab,
                    tok,
                    pieceBuf,
                    sizeof(pieceBuf) - 1,
                    0,
                    false);
            if (pieceLen < 0) break;
            if (pieceLen > 0) {
                output.append(pieceBuf, static_cast<size_t>(pieceLen));
                if (!stopSeq.empty()) {
                    auto pos = output.find(stopSeq);
                    if (pos != std::string::npos) {
                        output.erase(pos);
                        completed = true;
                        break;
                    }
                }
            }

            if (step + 1 >= limit) {
                break;
            }
            llama_batch nextBatch = llama_batch_get_one(&tok, 1);
            if (llama_decode(session->ctx, nextBatch) != 0) {
                break;
            }
        }

        if (!completed) {
            LOGI("N-best: incomplete branch discarded");
            continue;
        }
        std::string clean = sanitizeUtf8(output);
        if (!clean.empty() &&
            std::find(results.begin(), results.end(), clean) == results.end()) {
            results.push_back(std::move(clean));
        }
    }

    llama_sampler_free(greedy);

    std::string joined;
    for (size_t i = 0; i < results.size(); ++i) {
        if (i > 0) joined.push_back('\x1E');
        joined.append(results[i]);
    }
    return joined;
}

// 全トークン位置で分岐するビーム探索。先頭だけを分ける N-best と違い、文中の別変換も残る。
// 返り値は "累積対数確率\x1F本文" を \x1E で連結したもの（確率の高い順）。
std::string runBeamCompletion(
        LlamaSession *session,
        const std::string &prompt,
        jint maxTokens,
        const std::string &stopSeq,
        jint beamWidth) {
    if (prompt.empty() || beamWidth <= 0) return "";

    std::lock_guard<std::mutex> lock(session->mu);
    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_memory_clear(mem, true);

    const int width = std::min<int>(beamWidth, static_cast<int>(llama_n_seq_max(session->ctx)));
    std::vector<llama_token> tokens(static_cast<size_t>(session->n_ctx));
    const int n_prompt = llama_tokenize(
            session->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    if (n_prompt <= 0 || n_prompt > session->n_ctx - 16) return "";

    llama_batch promptBatch = llama_batch_get_one(tokens.data(), n_prompt);
    if (llama_decode(session->ctx, promptBatch) != 0) return "";

    struct Beam { std::string text; float score; llama_seq_id seq; llama_token next; int logitIndex; };
    struct Expansion { size_t parent; llama_token token; float score; };

    const int32_t n_vocab = llama_vocab_n_tokens(session->vocab);
    const llama_token padTok = llama_vocab_pad(session->vocab);
    std::vector<Beam> beams{{"", 0.0f, 0, 0, -1}};
    std::vector<std::pair<float, std::string>> finished;
    llama_batch batch = llama_batch_init(width, 0, 1);
    char pieceBuf[256];
    int position = n_prompt;
    const int limit = std::max(1, static_cast<int>(maxTokens));

    for (int step = 0; step < limit && !beams.empty(); ++step) {
        std::vector<Expansion> expansions;
        for (size_t b = 0; b < beams.size(); ++b) {
            const float *logits = llama_get_logits_ith(session->ctx, beams[b].logitIndex);
            if (logits == nullptr) continue;
            float maxLogit = logits[0];
            for (int32_t i = 1; i < n_vocab; ++i) maxLogit = std::max(maxLogit, logits[i]);
            double sum = 0.0;
            for (int32_t i = 0; i < n_vocab; ++i) sum += std::exp(logits[i] - maxLogit);
            const float logSum = maxLogit + static_cast<float>(std::log(sum));

            std::vector<std::pair<float, llama_token>> top;
            for (llama_token tok = 0; tok < n_vocab; ++tok) {
                const bool eog = llama_vocab_is_eog(session->vocab, tok);
                if (tok == padTok || (!eog && (llama_vocab_is_control(session->vocab, tok) ||
                    (llama_vocab_get_attr(session->vocab, tok) & LLAMA_TOKEN_ATTR_UNKNOWN) != 0))) continue;
                top.emplace_back(logits[tok], tok);
            }
            const size_t keep = std::min(top.size(), static_cast<size_t>(width));
            std::partial_sort(top.begin(), top.begin() + keep, top.end(),
                              [](const auto &a, const auto &c) { return a.first > c.first; });
            for (size_t i = 0; i < keep; ++i) {
                expansions.push_back({b, top[i].second, beams[b].score + top[i].first - logSum});
            }
        }
        std::sort(expansions.begin(), expansions.end(),
                  [](const Expansion &a, const Expansion &c) { return a.score > c.score; });

        std::vector<Beam> next;
        for (const auto &e : expansions) {
            if (static_cast<int>(next.size()) >= width) break;
            if (llama_vocab_is_eog(session->vocab, e.token)) {
                finished.emplace_back(e.score, beams[e.parent].text);
                continue;
            }
            std::string text = beams[e.parent].text;
            const int len = llama_token_to_piece(
                    session->vocab, e.token, pieceBuf, sizeof(pieceBuf) - 1, 0, false);
            if (len > 0) text.append(pieceBuf, static_cast<size_t>(len));
            const auto stop = stopSeq.empty() ? std::string::npos : text.find(stopSeq);
            if (stop != std::string::npos) {
                finished.emplace_back(e.score, text.substr(0, stop));
                continue;
            }
            // seq には一旦親の番号を入れ、下で実際の割り当てに置き換える。
            next.push_back({std::move(text), e.score, static_cast<llama_seq_id>(e.parent), e.token, -1});
        }

        // 対数確率は増えないため、完成済みが十分あり残りが追い越せなければ終了する。
        if (static_cast<int>(finished.size()) >= width) {
            std::sort(finished.begin(), finished.end(),
                      [](const auto &a, const auto &c) { return a.first > c.first; });
            if (next.empty() || next.front().score <= finished[width - 1].first) break;
        }
        if (next.empty()) break;

        // 親の KV を引き継ぐ。最初の子は親の系列をそのまま使い、2番目以降は空き系列へ複製する。
        std::vector<bool> used(static_cast<size_t>(width), false);
        std::vector<bool> claimed(beams.size(), false);
        std::vector<llama_seq_id> assigned(next.size(), -1);
        for (size_t i = 0; i < next.size(); ++i) {
            const size_t parent = static_cast<size_t>(next[i].seq);
            if (!claimed[parent]) {
                claimed[parent] = true;
                assigned[i] = beams[parent].seq;
                used[static_cast<size_t>(assigned[i])] = true;
            }
        }
        for (size_t i = 0; i < next.size(); ++i) {
            if (assigned[i] >= 0) continue;
            llama_seq_id slot = 0;
            while (used[static_cast<size_t>(slot)]) ++slot;
            used[static_cast<size_t>(slot)] = true;
            llama_memory_seq_rm(mem, slot, -1, -1);
            llama_memory_seq_cp(mem, beams[static_cast<size_t>(next[i].seq)].seq, slot, -1, -1);
            assigned[i] = slot;
        }
        for (int slot = 0; slot < width; ++slot) {
            if (!used[static_cast<size_t>(slot)]) llama_memory_seq_rm(mem, slot, -1, -1);
        }

        batch.n_tokens = static_cast<int32_t>(next.size());
        for (size_t i = 0; i < next.size(); ++i) {
            next[i].seq = assigned[i];
            next[i].logitIndex = static_cast<int>(i);
            batch.token[i] = next[i].next;
            batch.pos[i] = position;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = assigned[i];
            batch.logits[i] = 1;
        }
        ++position;
        beams = std::move(next);
        if (llama_decode(session->ctx, batch) != 0) break;
    }
    llama_batch_free(batch);

    std::sort(finished.begin(), finished.end(),
              [](const auto &a, const auto &c) { return a.first > c.first; });
    std::string joined;
    std::vector<std::string> seen;
    for (const auto &item : finished) {
        const std::string clean = sanitizeUtf8(item.second);
        if (clean.empty() || std::find(seen.begin(), seen.end(), clean) != seen.end()) continue;
        if (!joined.empty()) joined.push_back('\x1E');
        joined.append(std::to_string(item.first)).push_back('\x1F');
        joined.append(clean);
        seen.push_back(clean);
        if (static_cast<int>(seen.size()) >= width) break;
    }
    return joined;
}

// 各文の対数確率（prefix に続けて現れる確率）を、文章として自然かどうかの比較に使う。
// texts は \x1E 区切り。測れなかった文は "nan" を返す。
std::string runScoreTexts(LlamaSession *session, const std::string &prefix, const std::string &texts) {
    std::lock_guard<std::mutex> lock(session->mu);
    const int32_t n_vocab = llama_vocab_n_tokens(session->vocab);
    auto tokenize = [&](const std::string &text) {
        std::vector<llama_token> tokens(text.size() + 8);
        const int n = llama_tokenize(session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
                                     tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
        tokens.resize(static_cast<size_t>(std::max(n, 0)));
        return tokens;
    };
    const std::vector<llama_token> head = tokenize(prefix);
    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_batch batch = llama_batch_init(session->n_ctx, 0, 1);
    llama_memory_clear(mem, true);
    std::string joined;
    size_t begin = 0;
    // 直前に測った文と同じ書き出しは計算し直さない。logProbs[i] は i 番目の文字の対数確率。
    std::vector<llama_token> previous;
    std::vector<double> logProbs;
    while (begin <= texts.size()) {
        const size_t end = std::min(texts.find('\x1E', begin), texts.size());
        const std::vector<llama_token> tokens = tokenize(prefix + texts.substr(begin, end - begin));
        begin = end + 1;
        if (!joined.empty()) joined.push_back('\x1E');
        size_t start = 0;
        while (start < head.size() && start < tokens.size() && head[start] == tokens[start]) ++start;
        start = std::max<size_t>(start, 1);
        if (tokens.size() <= start || tokens.size() > static_cast<size_t>(session->n_ctx)) {
            joined.append("nan");
            continue;
        }
        size_t same = 0;
        while (same < previous.size() && same < tokens.size() && previous[same] == tokens[same]) ++same;
        // 食い違う文字の確率は1つ前の文字の出力から求めるため、そこから計算する。
        size_t from = same > 0 ? std::min(same, tokens.size() - 1) - (same < tokens.size() ? 1 : 0) : 0;
        if (from > 0 && !llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(from), -1)) from = 0;
        if (from == 0) llama_memory_clear(mem, true);
        logProbs.resize(tokens.size(), 0.0);
        batch.n_tokens = static_cast<int32_t>(tokens.size() - from);
        for (size_t i = from; i < tokens.size(); ++i) {
            const size_t slot = i - from;
            batch.token[slot] = tokens[i];
            batch.pos[slot] = static_cast<llama_pos>(i);
            batch.n_seq_id[slot] = 1;
            batch.seq_id[slot][0] = 0;
            batch.logits[slot] = i + 1 >= start && i + 1 < tokens.size();
        }
        if (llama_decode(session->ctx, batch) != 0) {
            previous.clear();
            joined.append("nan");
            continue;
        }
        previous = tokens;
        for (size_t i = std::max(start, from + 1); i < tokens.size(); ++i) {
            const float *logits = llama_get_logits_ith(session->ctx, static_cast<int32_t>(i - 1 - from));
            const float top = *std::max_element(logits, logits + n_vocab);
            double sum = 0.0;
            for (int32_t t = 0; t < n_vocab; ++t) sum += std::exp(logits[t] - top);
            logProbs[i] = logits[tokens[i]] - top - std::log(sum);
        }
        double score = 0.0;
        for (size_t i = start; i < tokens.size(); ++i) score += logProbs[i];
        joined.append(std::to_string(score));
    }
    llama_batch_free(batch);
    return joined;
}

// runScoreTexts と同じ値を、多くの文についてまとめて求める。全部の文に共通する書き出しは1回だけ計算する。
std::string runScoreBatch(LlamaSession *session, const std::string &prefix, const std::string &texts) {
    std::lock_guard<std::mutex> lock(session->mu);
    const int32_t n_vocab = llama_vocab_n_tokens(session->vocab);
    auto tokenize = [&](const std::string &text) {
        std::vector<llama_token> tokens(text.size() + 8);
        const int n = llama_tokenize(session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
                                     tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
        tokens.resize(static_cast<size_t>(std::max(n, 0)));
        return tokens;
    };
    std::vector<std::vector<llama_token>> items;
    for (size_t begin = 0; begin <= texts.size();) {
        const size_t end = std::min(texts.find('\x1E', begin), texts.size());
        items.push_back(tokenize(prefix + texts.substr(begin, end - begin)));
        begin = end + 1;
    }
    const std::vector<llama_token> head = tokenize(prefix);
    size_t shared = items[0].size();
    for (const auto &tokens : items) {
        size_t same = 0;
        while (same < shared && same < tokens.size() && tokens[same] == items[0][same]) ++same;
        // 続きが1つもない文を作らない。
        shared = std::min(same, tokens.empty() ? 0 : tokens.size() - 1);
    }
    const size_t capacity = static_cast<size_t>(session->n_ctx);
    const int lanes = static_cast<int>(llama_n_seq_max(session->ctx)) - 1;
    if (shared == 0 || shared >= capacity || lanes < 1) return "";
    size_t start = 0;
    while (start < head.size() && start < shared && head[start] == items[0][start]) ++start;
    start = std::max<size_t>(start, 1);

    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_memory_clear(mem, true);
    llama_batch batch = llama_batch_init(session->n_ctx, 0, 1);
    auto add = [&](llama_token token, size_t position, llama_seq_id seq, bool output) {
        const int slot = batch.n_tokens++;
        batch.token[slot] = token;
        batch.pos[slot] = static_cast<llama_pos>(position);
        batch.n_seq_id[slot] = 1;
        batch.seq_id[slot][0] = seq;
        batch.logits[slot] = output;
    };
    // index 番目の出力で、token が続く対数確率。正規化の値は同じ出力で使い回す。
    auto normalizer = [&](const float *logits) {
        const float top = *std::max_element(logits, logits + n_vocab);
        double sum = 0.0;
        for (int32_t t = 0; t < n_vocab; ++t) sum += std::exp(logits[t] - top);
        return top + std::log(sum);
    };
    batch.n_tokens = 0;
    for (size_t i = 0; i < shared; ++i) add(items[0][i], i, 0, i + 1 >= start);
    if (llama_decode(session->ctx, batch) != 0) {
        llama_batch_free(batch);
        return "";
    }
    double common = 0.0;
    for (size_t i = start; i < shared; ++i) {
        const float *logits = llama_get_logits_ith(session->ctx, static_cast<int32_t>(i - 1));
        common += logits[items[0][i]] - normalizer(logits);
    }
    const float *last = llama_get_logits_ith(session->ctx, static_cast<int32_t>(shared - 1));
    const double lastNorm = normalizer(last);
    const std::vector<float> next(last, last + n_vocab);

    std::vector<double> scores(items.size(), std::nan(""));
    for (size_t from = 0; from < items.size();) {
        batch.n_tokens = 0;
        size_t to = from;
        std::vector<int> offsets;
        while (to < items.size() && static_cast<int>(to - from) < lanes) {
            const size_t rest = items[to].size() - shared;
            if (shared + static_cast<size_t>(batch.n_tokens) + rest > capacity) break;
            const auto seq = static_cast<llama_seq_id>(to - from + 1);
            llama_memory_seq_cp(mem, 0, seq, -1, -1);
            offsets.push_back(batch.n_tokens);
            // 最後の字の後ろは使わないので計算しない。
            for (size_t i = 0; i + 1 < rest; ++i) add(items[to][shared + i], shared + i, seq, true);
            ++to;
        }
        if (to == from) { // 長すぎる文は測らない。
            ++from;
            continue;
        }
        const bool decoded = batch.n_tokens == 0 || llama_decode(session->ctx, batch) == 0;
        for (size_t item = from; decoded && item < to; ++item) {
            double score = common + next[items[item][shared]] - lastNorm;
            for (size_t i = shared + 1; i < items[item].size(); ++i) {
                const int index = offsets[item - from] + static_cast<int>(i - shared - 1);
                const float *logits = llama_get_logits_ith(session->ctx, index);
                score += logits[items[item][i]] - normalizer(logits);
            }
            scores[item] = score;
        }
        for (size_t item = from; item < to; ++item) llama_memory_seq_rm(mem, static_cast<llama_seq_id>(item - from + 1), -1, -1);
        from = to;
    }
    llama_batch_free(batch);
    std::string joined;
    for (size_t i = 0; i < scores.size(); ++i) {
        if (i > 0) joined.push_back('\x1E');
        joined.append(std::to_string(scores[i]));
    }
    return joined;
}

// かなの打ち間違い・聞き違いの起こりやすさ。行か段が同じ字は近く、濁点や小書きだけの違いはさらに近い。
struct KanaShape { int row; int column; };

const std::map<std::string, KanaShape> &kanaShapes() {
    static const std::map<std::string, KanaShape> shapes = [] {
        // 濁音・半濁音・小書きは、元の行と同じ番号にする。
        const std::vector<std::pair<int, std::vector<std::string>>> rows = {
                {0, {"ア", "イ", "ウ", "エ", "オ"}}, {1, {"カ", "キ", "ク", "ケ", "コ"}},
                {2, {"サ", "シ", "ス", "セ", "ソ"}}, {3, {"タ", "チ", "ツ", "テ", "ト"}},
                {4, {"ナ", "ニ", "ヌ", "ネ", "ノ"}}, {5, {"ハ", "ヒ", "フ", "ヘ", "ホ"}},
                {6, {"マ", "ミ", "ム", "メ", "モ"}}, {7, {"ヤ", "", "ユ", "", "ヨ"}},
                {8, {"ラ", "リ", "ル", "レ", "ロ"}}, {9, {"ワ", "", "", "", "ヲ"}},
                {1, {"ガ", "ギ", "グ", "ゲ", "ゴ"}}, {2, {"ザ", "ジ", "ズ", "ゼ", "ゾ"}},
                {3, {"ダ", "ヂ", "ヅ", "デ", "ド"}}, {5, {"バ", "ビ", "ブ", "ベ", "ボ"}},
                {5, {"パ", "ピ", "プ", "ペ", "ポ"}}, {0, {"ァ", "ィ", "ゥ", "ェ", "ォ"}},
                {7, {"ャ", "", "ュ", "", "ョ"}}, {3, {"", "", "ッ", "", ""}}, {0, {"", "", "ヴ", "", ""}},
        };
        std::map<std::string, KanaShape> result;
        for (const auto &row : rows) {
            for (int column = 0; column < 5; ++column) {
                const std::string &kana = row.second[static_cast<size_t>(column)];
                if (!kana.empty()) result[kana] = {row.first, column};
            }
        }
        result["ン"] = {4, 9};
        result["ー"] = {20, 9};
        return result;
    }();
    return shapes;
}

constexpr float RESTORE_MISSING = 5.0f; // 抜けた字を補う
constexpr float RESTORE_EXTRA = 6.0f;   // 余分な字を除く

float substitutionCost(const KanaShape &a, const KanaShape &b) {
    if (a.row == b.row && a.column == b.column) return 2.5f;
    return a.row == b.row || a.column == b.column ? 5.0f : 9.0f;
}

// 12キーのフリックの打ち間違い。キーの近さと、弾く向き（0 中央・1 左・2 上・3 右・4 下）で決める。
float flickCost(const std::string &typed, const std::string &intended) {
    struct Flick { int key; int direction; };
    auto locate = [](const std::string &kana) -> Flick {
        if (kana == "ヲ") return {9, 1};
        if (kana == "ン") return {9, 2};
        if (kana == "ー") return {9, 3};
        const KanaShape &shape = kanaShapes().at(kana);
        return {shape.row, shape.column};
    };
    const Flick a = locate(typed), b = locate(intended);
    // 濁点・半濁点・小書きの付け忘れ。
    if (a.key == b.key && a.direction == b.direction) return 2.5f;
    if (a.key == b.key) return a.direction == 0 || b.direction == 0 ? 4.0f : 5.0f;
    // わ行のキーは、最下段の中央にある。
    auto row = [](int key) { return key == 9 ? 3 : key / 3; };
    auto column = [](int key) { return key == 9 ? 1 : key % 3; };
    const int distance = std::abs(row(a.key) - row(b.key)) + std::abs(column(a.key) - column(b.key));
    if (a.direction != b.direction) return distance == 1 ? 8.0f : 10.0f;
    return distance == 1 ? 4.5f : distance == 2 ? 6.0f : 8.0f;
}

std::vector<std::string> splitUtf8(const std::string &text) {
    std::vector<std::string> out;
    for (size_t i = 0; i < text.size();) {
        const auto c = static_cast<unsigned char>(text[i]);
        const size_t length = c < 0x80 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : 4;
        out.push_back(text.substr(i, length));
        i += length;
    }
    return out;
}

// 字の抜け・余分・取り違えを含むカタカナの読み observed から、本来の読みの候補を推定する。
// 読みとしての自然さ（zenz が prefix に続けて読みを出す確率）から、崩れ方の重みを引いた点で探索する。
// かな以外の文字は変えない。返り値は runBeamCompletion と同じ形式で、元の読みは含めない。
// flick なら12キーの打ち間違い、そうでなければ聞き違いとして重みを付ける。
std::string runRestoreReading(
        LlamaSession *session, const std::string &prefix, const std::string &observed, jint beamWidth, bool flick) {
    std::lock_guard<std::mutex> lock(session->mu);
    const int width = std::min<int>(beamWidth, static_cast<int>(llama_n_seq_max(session->ctx)));
    const std::vector<std::string> input = splitUtf8(observed);
    const int length = static_cast<int>(input.size());
    if (prefix.empty() || length == 0 || width <= 0) return "";
    // 補った字の分だけ入力より長くなる。
    constexpr int MAX_GROWTH = 5;

    auto tokenize = [&](const std::string &text, bool special) {
        std::vector<llama_token> tokens(text.size() + 8);
        const int n = llama_tokenize(session->vocab, text.c_str(), static_cast<int32_t>(text.size()),
                                     tokens.data(), static_cast<int32_t>(tokens.size()), special, true);
        tokens.resize(static_cast<size_t>(std::max(n, 0)));
        return tokens;
    };
    std::vector<llama_token> head = tokenize(prefix, true);
    // 読みの終わりの記号は複数トークンになる。先頭が出れば残りは決まるため、先頭だけで測る。
    const std::vector<llama_token> tail = tokenize("\uEE01", false);
    if (head.empty() || tail.empty() ||
        static_cast<int>(head.size()) + width * (length + MAX_GROWTH) > session->n_ctx) return "";

    struct Kana { std::string text; KanaShape shape; llama_token token; };
    std::vector<Kana> kana;
    for (const auto &item : kanaShapes()) {
        const auto tokens = tokenize(item.first, false);
        if (tokens.size() == 1) kana.push_back({item.first, item.second, tokens[0]});
    }
    std::vector<llama_token> fixed(input.size(), -1);
    for (size_t i = 0; i < input.size(); ++i) {
        if (kanaShapes().count(input[i]) != 0) continue;
        const auto tokens = tokenize(input[i], false);
        // 1トークンで表せない字を含む読みは扱わない。
        if (tokens.size() != 1) return "";
        fixed[i] = tokens[0];
    }

    llama_memory_t mem = llama_get_memory(session->ctx);
    llama_memory_clear(mem, true);
    if (llama_decode(session->ctx, llama_batch_get_one(head.data(), static_cast<int32_t>(head.size()))) != 0) return "";

    // at は入力をどこまで読んだか。parent は展開元の番号。
    struct Path { std::string text; int at; float score; size_t parent; llama_token next; llama_seq_id seq; int logitIndex; };
    std::vector<Path> paths{{"", 0, 0.0f, 0, 0, 0, -1}};
    std::map<std::string, float> finished;
    const int32_t n_vocab = llama_vocab_n_tokens(session->vocab);
    llama_batch batch = llama_batch_init(width, 0, 1);
    int position = static_cast<int>(head.size());

    for (int step = 0; step < length + MAX_GROWTH; ++step) {
        std::map<std::pair<std::string, int>, Path> expanded;
        auto offer = [&](std::string text, int at, float score, size_t parent, llama_token token) {
            const auto key = std::make_pair(text, at);
            const auto found = expanded.find(key);
            if (found != expanded.end() && found->second.score >= score) return;
            expanded[key] = {std::move(text), at, score, parent, token, 0, -1};
        };
        for (size_t p = 0; p < paths.size(); ++p) {
            const Path &path = paths[p];
            const float *logits = llama_get_logits_ith(session->ctx, path.logitIndex);
            if (logits == nullptr) continue;
            const float top = *std::max_element(logits, logits + n_vocab);
            double sum = 0.0;
            for (int32_t t = 0; t < n_vocab; ++t) sum += std::exp(logits[t] - top);
            const float norm = top + static_cast<float>(std::log(sum));
            for (int skipped = 0; skipped <= 1 && path.at + skipped <= length; ++skipped) {
                // かな以外は読み飛ばさない。
                if (skipped == 1 && fixed[static_cast<size_t>(path.at)] >= 0) break;
                const int at = path.at + skipped;
                const float base = path.score - static_cast<float>(skipped) * RESTORE_EXTRA - norm;
                if (at == length) {
                    if (path.text.empty()) continue;
                    const float score = base + logits[tail[0]];
                    const auto found = finished.find(path.text);
                    if (found == finished.end() || found->second < score) finished[path.text] = score;
                } else if (fixed[static_cast<size_t>(at)] >= 0) {
                    const llama_token token = fixed[static_cast<size_t>(at)];
                    offer(path.text + input[static_cast<size_t>(at)], at + 1, base + logits[token], p, token);
                }
                const bool readable = at < length && fixed[static_cast<size_t>(at)] < 0;
                const KanaShape shape = readable ? kanaShapes().at(input[static_cast<size_t>(at)]) : KanaShape{};
                for (const auto &k : kana) {
                    const float score = base + logits[k.token];
                    if (readable) {
                        const std::string &seen = input[static_cast<size_t>(at)];
                        const float cost = k.text == seen ? 0.0f
                                : flick ? flickCost(seen, k.text) : substitutionCost(shape, k.shape);
                        offer(path.text + k.text, at + 1, score - cost, p, k.token);
                    }
                    if (skipped == 0) offer(path.text + k.text, at, score - RESTORE_MISSING, p, k.token);
                }
            }
        }

        std::vector<Path> ranked;
        ranked.reserve(expanded.size());
        for (auto &item : expanded) ranked.push_back(std::move(item.second));
        std::sort(ranked.begin(), ranked.end(), [](const Path &a, const Path &b) { return a.score > b.score; });
        // 入力をあまり読んでいない候補は点が高く出るため、読んだ位置ごとに残す数を限る。
        const int perPosition = std::max(1, width * 7 / 16);
        std::map<int, int> taken;
        std::vector<Path> next;
        for (auto &path : ranked) {
            if (static_cast<int>(next.size()) >= width) break;
            if (taken[path.at]++ < perPosition) next.push_back(std::move(path));
        }
        if (next.empty() || step + 1 == length + MAX_GROWTH) break;

        // KV の引き継ぎは runBeamCompletion と同じ。
        std::vector<bool> used(static_cast<size_t>(width), false);
        std::vector<bool> claimed(paths.size(), false);
        std::vector<llama_seq_id> assigned(next.size(), -1);
        for (size_t i = 0; i < next.size(); ++i) {
            if (claimed[next[i].parent]) continue;
            claimed[next[i].parent] = true;
            assigned[i] = paths[next[i].parent].seq;
            used[static_cast<size_t>(assigned[i])] = true;
        }
        for (size_t i = 0; i < next.size(); ++i) {
            if (assigned[i] >= 0) continue;
            llama_seq_id slot = 0;
            while (used[static_cast<size_t>(slot)]) ++slot;
            used[static_cast<size_t>(slot)] = true;
            llama_memory_seq_rm(mem, slot, -1, -1);
            llama_memory_seq_cp(mem, paths[next[i].parent].seq, slot, -1, -1);
            assigned[i] = slot;
        }
        for (int slot = 0; slot < width; ++slot) {
            if (!used[static_cast<size_t>(slot)]) llama_memory_seq_rm(mem, slot, -1, -1);
        }
        batch.n_tokens = static_cast<int32_t>(next.size());
        for (size_t i = 0; i < next.size(); ++i) {
            next[i].seq = assigned[i];
            next[i].logitIndex = static_cast<int>(i);
            batch.token[i] = next[i].next;
            batch.pos[i] = position;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = assigned[i];
            batch.logits[i] = 1;
        }
        ++position;
        paths = std::move(next);
        if (llama_decode(session->ctx, batch) != 0) break;
    }
    llama_batch_free(batch);

    finished.erase(observed);
    std::vector<std::pair<std::string, float>> results(finished.begin(), finished.end());
    std::sort(results.begin(), results.end(), [](const auto &a, const auto &b) { return a.second > b.second; });
    if (results.size() > 8) results.resize(8);
    std::string joined;
    for (const auto &item : results) {
        if (!joined.empty()) joined.push_back('\x1E');
        joined.append(std::to_string(item.second)).push_back('\x1F');
        joined.append(sanitizeUtf8(item.first));
    }
    return joined;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeInitBackend(JNIEnv *, jobject) {
    static std::once_flag init_flag;
    std::call_once(init_flag, []() {
        llama_backend_init();
        LOGI("llama.cpp backend initialized");
    });
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeGetLastError(JNIEnv *env, jobject) {
    const std::string err = sanitizeUtf8(getLastError());
    return env->NewStringUTF(err.c_str());
}

JNIEXPORT jlong JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeLoadModel(
        JNIEnv *env,
        jobject,
        jstring jModelPath,
        jint nCtx,
        jint nThreads,
        jint nSeqMax) {
    setLastError("");
    const std::string modelPath = jstringToStdString(env, jModelPath);
    if (modelPath.empty()) {
        setLastError("Empty model path");
        return 0;
    }

    auto *session = new LlamaSession();
    session->n_ctx = nCtx > 0 ? nCtx : 512;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    try {
        session->model = llama_model_load_from_file(modelPath.c_str(), mparams);
    } catch (const std::exception &ex) {
        setLastError(std::string("Model load exception: ") + ex.what());
        delete session;
        return 0;
    } catch (...) {
        setLastError("Unknown exception while loading model");
        delete session;
        return 0;
    }
    if (session->model == nullptr) {
        setLastError("Failed to load GGUF model: " + modelPath);
        delete session;
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(session->n_ctx);
    cparams.n_batch = cparams.n_ctx;
    cparams.n_threads = nThreads > 0 ? nThreads : 4;
    cparams.n_threads_batch = cparams.n_threads;
    if (nSeqMax > 1) {
        // ビーム間でプロンプトの KV を共有し、系列ごとに文脈長を分割しない。
        cparams.n_seq_max = static_cast<uint32_t>(nSeqMax);
        cparams.kv_unified = true;
    }

    cparams.abort_callback = [](void *data) { return static_cast<LlamaSession *>(data)->abort.load(); };
    cparams.abort_callback_data = session;

    session->ctx = llama_init_from_model(session->model, cparams);
    if (session->ctx == nullptr) {
        setLastError("Failed to create llama_context");
        delete session;
        return 0;
    }

    session->vocab = llama_model_get_vocab(session->model);
    LOGI("Loaded GGUF model: %s (n_ctx=%d, threads=%d)", modelPath.c_str(), session->n_ctx, cparams.n_threads);
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeComplete(
        JNIEnv *env,
        jobject,
        jlong handle,
        jstring jPrompt,
        jint maxTokens,
        jfloat temperature,
        jfloat repeatPenalty,
        jstring jStopSeq) {
    if (handle == 0) {
        return env->NewStringUTF("");
    }
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    const std::string output = runCompletion(
            session,
            jstringToStdString(env, jPrompt),
            maxTokens,
            temperature,
            repeatPenalty,
            jstringToStdString(env, jStopSeq),
            "");
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeCompleteWithGrammar(
        JNIEnv *env,
        jobject,
        jlong handle,
        jstring jPrompt,
        jint maxTokens,
        jfloat temperature,
        jstring jStopSeq,
        jstring jGrammar) {
    if (handle == 0) {
        return env->NewStringUTF("");
    }
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    const std::string output = runCompletion(
            session,
            jstringToStdString(env, jPrompt),
            maxTokens,
            temperature,
            1.0f,
            jstringToStdString(env, jStopSeq),
            jstringToStdString(env, jGrammar));
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeCompleteNBest(
        JNIEnv *env,
        jobject,
        jlong handle,
        jstring jPrompt,
        jint maxTokens,
        jstring jStopSeq,
        jint maxCandidates) {
    if (handle == 0) {
        return env->NewStringUTF("");
    }
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    const std::string output = runNBestCompletion(
            session,
            jstringToStdString(env, jPrompt),
            maxTokens,
            jstringToStdString(env, jStopSeq),
            maxCandidates);
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeCompleteBeam(
        JNIEnv *env,
        jobject,
        jlong handle,
        jstring jPrompt,
        jint maxTokens,
        jstring jStopSeq,
        jint beamWidth) {
    if (handle == 0) {
        return env->NewStringUTF("");
    }
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    const std::string output = runBeamCompletion(
            session,
            jstringToStdString(env, jPrompt),
            maxTokens,
            jstringToStdString(env, jStopSeq),
            beamWidth);
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeScoreTexts(
        JNIEnv *env, jobject, jlong handle, jstring jPrefix, jstring jTexts) {
    if (handle == 0) return env->NewStringUTF("");
    const std::string output = runScoreTexts(
            reinterpret_cast<LlamaSession *>(handle),
            jstringToStdString(env, jPrefix), jstringToStdString(env, jTexts));
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeScoreBatch(
        JNIEnv *env, jobject, jlong handle, jstring jPrefix, jstring jTexts) {
    if (handle == 0) return env->NewStringUTF("");
    const std::string output = runScoreBatch(
            reinterpret_cast<LlamaSession *>(handle),
            jstringToStdString(env, jPrefix), jstringToStdString(env, jTexts));
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeRestoreReading(
        JNIEnv *env, jobject, jlong handle, jstring jPrefix, jstring jReading, jint beamWidth, jboolean flick) {
    if (handle == 0) return env->NewStringUTF("");
    const std::string output = runRestoreReading(
            reinterpret_cast<LlamaSession *>(handle),
            jstringToStdString(env, jPrefix), jstringToStdString(env, jReading), beamWidth, flick == JNI_TRUE);
    return env->NewStringUTF(output.c_str());
}

JNIEXPORT void JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeSetAbort(JNIEnv *, jobject, jlong handle, jboolean abort) {
    if (handle != 0) reinterpret_cast<LlamaSession *>(handle)->abort.store(abort == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeFreeModel(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    delete session;
    LOGI("Freed llama.cpp session");
}

} // extern "C"
