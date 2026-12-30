#include <jni.h>
#include <android/log.h>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

#define LOG_TAG "KeyVoiceLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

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

    llama_batch promptBatch = llama_batch_get_one(tokens.data(), n_tokens);
    if (llama_decode(session->ctx, promptBatch) != 0) {
        LOGE("llama_decode failed for prompt");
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
    return output;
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

JNIEXPORT jlong JNICALL
Java_com_keyvoice_ai_llm_LlamaNative_nativeLoadModel(
        JNIEnv *env,
        jobject,
        jstring jModelPath,
        jint nCtx,
        jint nThreads) {
    const std::string modelPath = jstringToStdString(env, jModelPath);
    if (modelPath.empty()) {
        LOGE("Empty model path");
        return 0;
    }

    auto *session = new LlamaSession();
    session->n_ctx = nCtx > 0 ? nCtx : 512;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    session->model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (session->model == nullptr) {
        LOGE("Failed to load model from %s", modelPath.c_str());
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
        LOGE("Failed to create llama_context");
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
            jstringToStdString(env, jStopSeq),
            jstringToStdString(env, jGrammar));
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
