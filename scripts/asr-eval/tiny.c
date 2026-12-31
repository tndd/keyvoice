// 音声認識と計装テスト用。呼び出し側で直列化し、モデルを録音間で共有する。
#include <jni.h>
#include <string.h>
#include "tinyasr.h"

#ifdef TINY_RUNTIME
#define API(name) Java_com_keyvoice_ai_asr_TinyAsr_##name
#else
#define API(name) Java_com_keyvoice_ime_AsrComparisonTest_##name
#endif
static tinyasr_models *model;

JNIEXPORT void JNICALL API(loadTiny)(JNIEnv *env, jobject self, jstring path, jstring vad) {
    char error[512] = {0};
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    const char *v = (*env)->GetStringUTFChars(env, vad, NULL);
    model = tinyasr_load_file(p, v, error, sizeof(error));
    (*env)->ReleaseStringUTFChars(env, path, p);
    (*env)->ReleaseStringUTFChars(env, vad, v);
    if (!model) {
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), error);
        return;
    }
    tinyasr_set_threads(model, 4);
}

JNIEXPORT void JNICALL API(freeTiny)(JNIEnv *env, jobject self) {
    tinyasr_free(model);
    model = NULL;
}

JNIEXPORT void JNICALL API(decodeTiny)(JNIEnv *env, jobject self, jfloatArray samples, jboolean live, jboolean batch) {
    char error[512] = {0};
    tinyasr_session *s = live ? tinyasr_session_new(model, "ja", NULL, 4, 0, error, sizeof(error)) : NULL;
    tinyasr_file *f = live ? NULL : tinyasr_file_new(model, "ja", 4, error, sizeof(error));
    if (!s && !f) {
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/IllegalStateException"), error);
        return;
    }
    jmethodID receive = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, self), "receive", "([B)V");
    jsize total = (*env)->GetArrayLength(env, samples);
    for (jsize i = 0; ;) {
        float chunk[512];
        jsize n = total - i < 512 ? total - i : 512;
        if (n) (*env)->GetFloatArrayRegion(env, samples, i, n, chunk);
        const char *json;
        if (live) {
            json = n ? tinyasr_session_push(s, chunk, n) : tinyasr_session_finish(s);
        } else {
            if (n) tinyasr_file_push(f, chunk, n);
            else tinyasr_file_finish(f);
            // 録音全体が揃うまで next を呼ばない条件。push 自体の分割幅は固定。
            if (batch && n && i + n < total) {
                i += n;
                continue;
            }
            json = tinyasr_file_next(f);
        }
        while (json) {
            jsize size = strlen(json);
            jbyteArray bytes = (*env)->NewByteArray(env, size);
            if (!bytes) goto done;
            (*env)->SetByteArrayRegion(env, bytes, 0, size, (const jbyte *)json);
            (*env)->CallVoidMethod(env, self, receive, bytes);
            (*env)->DeleteLocalRef(env, bytes);
            if ((*env)->ExceptionCheck(env)) goto done;
            json = live ? NULL : tinyasr_file_next(f);
        }
        if (!n) break;
        i += n;
    }
done:
    if (s) tinyasr_session_free(s);
    if (f) tinyasr_file_free(f);
}
