#include <jni.h>
#include <dlfcn.h>
#include <unistd.h>
#include <fcntl.h>
#include <android/log.h>
#include <fstream>
#include <string>
#include <vector>

#define LOG_TAG "LldBridge"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
void writeBridgeError(const std::string& dir, const std::string& msg) {
    if (dir.empty()) return;
    std::ofstream out(dir + "/lld_bridge_error.txt", std::ios::trunc);
    if (out.is_open()) {
        out << msg << "\n";
    }
}

void writeBridgeArgs(const std::string& dir, const std::vector<const char*>& argv) {
    if (dir.empty()) return;
    std::ofstream out(dir + "/lld_argv.txt", std::ios::trunc);
    if (!out.is_open()) return;
    for (size_t i = 0; i + 1 < argv.size(); ++i) {
        out << "argv[" << i << "]=" << (argv[i] ? argv[i] : "") << "\n";
    }
}

struct StderrCapture {
    int savedFd = -1;
    int targetFd = -1;
    bool active = false;

    explicit StderrCapture(const std::string& filePath) {
        if (filePath.empty()) return;
        fflush(stderr);
        savedFd = dup(STDERR_FILENO);
        if (savedFd < 0) return;
        targetFd = open(filePath.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (targetFd < 0) {
            close(savedFd);
            savedFd = -1;
            return;
        }
        if (dup2(targetFd, STDERR_FILENO) >= 0) {
            active = true;
        } else {
            close(targetFd);
            close(savedFd);
            targetFd = -1;
            savedFd = -1;
        }
    }

    ~StderrCapture() {
        if (!active) return;
        fflush(stderr);
        if (savedFd >= 0) {
            dup2(savedFd, STDERR_FILENO);
            close(savedFd);
        }
        if (targetFd >= 0) {
            close(targetFd);
        }
    }
};
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_example_cppeditor_languages_cpp_LldBridge_runLdLld(
    JNIEnv* env,
    jobject /* thiz */,
    jstring libPath,
    jobjectArray args,
    jstring logDir
) {
    if (!libPath || !args) {
        return 127;
    }

    std::string dirStr;
    if (logDir) {
        const char* dirChars = env->GetStringUTFChars(logDir, nullptr);
        if (dirChars) {
            dirStr = dirChars;
            env->ReleaseStringUTFChars(logDir, dirChars);
        }
    }

    const char* path = env->GetStringUTFChars(libPath, nullptr);
    if (!path) {
        writeBridgeError(dirStr, "GetStringUTFChars(libPath) failed");
        return 127;
    }

    void* handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        const char* err = dlerror();
        std::string msg = std::string("dlopen(") + path + ") failed: " + (err ? err : "unknown");
        LOGE("%s", msg.c_str());
        writeBridgeError(dirStr, msg);
        env->ReleaseStringUTFChars(libPath, path);
        return 127;
    }
    env->ReleaseStringUTFChars(libPath, path);

    using LldEntryFn = int (*)(int, const char* const*, bool);
    auto entry = reinterpret_cast<LldEntryFn>(dlsym(handle, "lldMain"));
    if (!entry) {
        const char* err = dlerror();
        std::string msg = std::string("dlsym(lldMain) failed: ") + (err ? err : "unknown");
        LOGE("%s", msg.c_str());
        writeBridgeError(dirStr, msg);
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

    writeBridgeArgs(dirStr, argv);

    int rc = 1;
    {
        StderrCapture capture(dirStr.empty() ? "" : dirStr + "/lld_stderr.txt");
        rc = entry(static_cast<int>(argv.size() - 1), argv.data(), false);
    }

    dlclose(handle);
    return rc;
}
