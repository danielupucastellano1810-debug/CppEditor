#include <jni.h>
#include <string>
#include <memory>
#include <vector>
#include "editor_core.h"

// Instancia global del núcleo (una por proceso de app)
static std::unique_ptr<EditorCore> gEditor = std::make_unique<EditorCore>();

static jobjectArray packSuggestions(JNIEnv* env, const std::vector<std::string>& items) {
    jclass stringClass = env->FindClass("java/lang/String");
    if (!stringClass) return nullptr;

    jobjectArray out = env->NewObjectArray(
        static_cast<jsize>(items.size()), stringClass, nullptr
    );
    if (!out) return nullptr;

    for (size_t i = 0; i < items.size(); ++i) {
        jstring s = env->NewStringUTF(items[i].c_str());
        env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
        if (s) env->DeleteLocalRef(s);
    }
    return out;
}

static std::vector<std::string> readExternalSymbols(JNIEnv* env, jobjectArray jExternalSymbols) {
    std::vector<std::string> external;
    if (!jExternalSymbols) return external;

    jsize len = env->GetArrayLength(jExternalSymbols);
    external.reserve(static_cast<size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(jExternalSymbols, i));
        if (item) {
            const char* chars = env->GetStringUTFChars(item, nullptr);
            if (chars) {
                external.emplace_back(chars);
                env->ReleaseStringUTFChars(item, chars);
            }
            env->DeleteLocalRef(item);
        }
    }
    return external;
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_example_cppeditor_NativeBridge_nativeSetText(JNIEnv* env, jobject /* thiz */, jstring jText) {
    const char* text = jText ? env->GetStringUTFChars(jText, nullptr) : nullptr;
    if (text) {
        gEditor->setText(text);
        env->ReleaseStringUTFChars(jText, text);
    }
}

JNIEXPORT jstring JNICALL
Java_com_example_cppeditor_NativeBridge_nativeGetText(JNIEnv* env, jobject /* thiz */) {
    return env->NewStringUTF(gEditor->getText().c_str());
}

JNIEXPORT jint JNICALL
Java_com_example_cppeditor_NativeBridge_nativeGetLineCount(JNIEnv* /* env */, jobject /* thiz */) {
    return gEditor->getLineCount();
}

JNIEXPORT jstring JNICALL
Java_com_example_cppeditor_NativeBridge_nativeGetLine(JNIEnv* env, jobject /* thiz */, jint index) {
    return env->NewStringUTF(gEditor->getLine(index).c_str());
}

JNIEXPORT void JNICALL
Java_com_example_cppeditor_NativeBridge_nativeInsertText(JNIEnv* env, jobject /* thiz */, jint position, jstring jText) {
    const char* text = jText ? env->GetStringUTFChars(jText, nullptr) : nullptr;
    if (text) {
        gEditor->insertText(position, text);
        env->ReleaseStringUTFChars(jText, text);
    }
}

JNIEXPORT void JNICALL
Java_com_example_cppeditor_NativeBridge_nativeDeleteRange(JNIEnv* /* env */, jobject /* thiz */, jint start, jint length) {
    gEditor->deleteRange(start, length);
}

JNIEXPORT jint JNICALL
Java_com_example_cppeditor_NativeBridge_nativeLength(JNIEnv* /* env */, jobject /* thiz */) {
    return gEditor->length();
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_cppeditor_NativeBridge_nativeSuggest(
    JNIEnv* env, jobject /* thiz */, jstring jText, jint cursor
) {
    std::string text;
    if (jText) {
        const char* chars = env->GetStringUTFChars(jText, nullptr);
        if (chars) {
            text.assign(chars);
            env->ReleaseStringUTFChars(jText, chars);
        }
    } else {
        text = gEditor->getText();
    }
    return packSuggestions(env, gEditor->suggest(text, cursor));
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_cppeditor_NativeBridge_nativeSuggestWithExternal(
    JNIEnv* env, jobject /* thiz */, jstring jText, jint cursor, jobjectArray jExternalSymbols
) {
    std::string text;
    if (jText) {
        const char* chars = env->GetStringUTFChars(jText, nullptr);
        if (chars) {
            text.assign(chars);
            env->ReleaseStringUTFChars(jText, chars);
        }
    } else {
        text = gEditor->getText();
    }
    std::vector<std::string> external = readExternalSymbols(env, jExternalSymbols);
    return packSuggestions(env, gEditor->suggest(text, cursor, external));
}

} // extern "C"
