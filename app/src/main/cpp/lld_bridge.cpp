#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <string>
#include <vector>

#define LOG_TAG "LldBridge"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" JNIEXPORT jint JNICALL
Java_com_example_cppeditor_languages_cpp_LldBridge_runLdLld(
    JNIEnv* env,
    jobject /* thiz */,
    jstring libPath,
    jobjectArray args
) {
    if (!libPath || !args) {
        return 127;
    }

    const char* path = env->GetStringUTFChars(libPath, nullptr);
    if (!path) {
        return 127;
    }

    void* handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        LOGE("dlopen(%s) failed: %s", path, dlerror());
        env->ReleaseStringUTFChars(libPath, path);
        return 127;
    }
    env->ReleaseStringUTFChars(libPath, path);

    using LldEntryFn = int (*)(int, const char* const*, bool);
    auto entry = reinterpret_cast<LldEntryFn>(dlsym(handle, "lldMain"));
    if (!entry) {
        LOGE("dlsym(lldMain) failed: %s", dlerror());
        dlclose(handle);
        return 127;
    }

    jsize n = env->GetArrayLength(args);
    std::vector<std::string> storage;
    std::vector<const char*> argv;
    storage.reserve(static_cast<size_t>(n) + 1);
    argv.reserve(static_cast<size_t>(n) + 2);

    storage.push_back("ld.lld");
    argv.push_back(storage.back().c_str());

    for (jsize i = 0; i < n; ++i) {
        auto jstr = static_cast<jstring>(env->GetObjectArrayElement(args, i));
        const char* chars = jstr ? env->GetStringUTFChars(jstr, nullptr) : nullptr;
        storage.emplace_back(chars ? chars : "");
        if (jstr && chars) {
            env->ReleaseStringUTFChars(jstr, chars);
        }
        argv.push_back(storage.back().c_str());
        if (jstr) {
            env->DeleteLocalRef(jstr);
        }
    }
    argv.push_back(nullptr);

    int rc = entry(static_cast<int>(argv.size() - 1), argv.data(), false);
    dlclose(handle);
    return rc;
}
