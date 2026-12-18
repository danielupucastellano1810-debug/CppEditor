#include <jni.h>
#include <string>
#include <memory>
#include "editor_core.h"

// Instancia global del núcleo (una por proceso de app)
static std::unique_ptr<EditorCore> gEditor = std::make_unique<EditorCore>();

extern "C" {

JNIEXPORT void JNICALL
Java_com_example_cppeditor_NativeBridge_nativeSetText(JNIEnv* env, jobject /* thiz */, jstring jText) {
    const char* text = env->GetStringUTFChars(jText, nullptr);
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
    const char* text = env->GetStringUTFChars(jText, nullptr);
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

} // extern "C"
