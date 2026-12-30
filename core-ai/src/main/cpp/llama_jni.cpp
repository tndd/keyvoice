#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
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
    llama_memory_clear(llama_get_memory(session->ctx), true);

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
    if (n_tokens >= 4) {
        LOGI("Prompt tokenized: n=%d, first=[%d,%d,%d,%d], last=[%d,%d]",
             n_tokens, tokens[0], tokens[1], tokens[2], tokens[3],
             tokens[n_tokens - 2], tokens[n_tokens - 1]);
    }

    llama_batch promptBatch = llama_batch_get_one(tokens.data(), n_tokens);
    if (llama_decode(session->ctx, promptBatch) != 0) {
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
    if (maxCandidates == 1) {
        return runCompletion(session, prompt, maxTokens, 0.0f, 1.0f, stopSeq, "");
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
    if (n_tokens >= 4) {
        LOGI("Prompt tokenized: n=%d, first=[%d,%d,%d,%d], last=[%d,%d]",
             n_tokens, tokens[0], tokens[1], tokens[2], tokens[3],
             tokens[n_tokens - 2], tokens[n_tokens - 1]);
    }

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
        jint nThreads) {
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

JNIEXPORT void JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeFreeModel(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    delete session;
    LOGI("Freed llama.cpp session");
}

} // extern "C"
