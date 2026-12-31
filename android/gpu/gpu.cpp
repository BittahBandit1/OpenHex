// The Vulkan library SDL loads for the game (SDL_HINT_VULKAN_LIBRARY): Android's own, with every presented frame counted for
// the frame rate display, and with Mesa's Turnip in place of the phone's Adreno driver when the game's Options menu says so
// (libadrenotools, in adrenotools/). The game library knows nothing about it.
#include <jni.h>
#include <dlfcn.h>
#include <string.h>
#include <atomic>
#include <string>
#include <android/log.h>
#include <vulkan/vulkan.h>
#include <SDL3/SDL_hints.h>
#include <adrenotools/driver.h>

static void *loader;
static std::atomic<int> frames;
static PFN_vkGetInstanceProcAddr real_gipa;
static PFN_vkGetDeviceProcAddr real_gdpa;
static PFN_vkQueuePresentKHR real_present;

static VKAPI_ATTR VkResult VKAPI_CALL present(VkQueue q, const VkPresentInfoKHR *i) { frames.fetch_add(1, std::memory_order_relaxed); return real_present(q, i); }
static VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL device_proc(VkDevice d, const char *name) {
    PFN_vkVoidFunction f = real_gdpa(d, name);
    if (f && !strcmp(name, "vkQueuePresentKHR")) { real_present = (PFN_vkQueuePresentKHR)f; return (PFN_vkVoidFunction)present; }
    return f;
}
extern "C" JNIEXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char *name) {
    if (!real_gipa) return nullptr;
    PFN_vkVoidFunction f = real_gipa(i, name);
    if (!f) return f;
    if (!strcmp(name, "vkGetInstanceProcAddr")) return (PFN_vkVoidFunction)vkGetInstanceProcAddr;
    if (!strcmp(name, "vkGetDeviceProcAddr")) { real_gdpa = (PFN_vkGetDeviceProcAddr)f; return (PFN_vkVoidFunction)device_proc; }
    if (!strcmp(name, "vkQueuePresentKHR")) { real_present = (PFN_vkQueuePresentKHR)f; return (PFN_vkVoidFunction)present; }
    return f;
}
// before SDL starts; true when Turnip was asked for and loaded
extern "C" JNIEXPORT jboolean JNICALL Java_io_github_bittahbandit1_openhex_Gpu_start(JNIEnv *e, jclass, jstring libs, jboolean turnip) {
    bool custom = false;
    if (turnip) {
        const char *s = e->GetStringUTFChars(libs, nullptr); std::string dir = std::string(s) + "/"; e->ReleaseStringUTFChars(libs, s);
        loader = adrenotools_open_libvulkan(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM, nullptr, dir.c_str(), dir.c_str(), "libvulkan_freedreno.so", nullptr, nullptr);
        custom = loader != nullptr;
        if (!custom) __android_log_print(ANDROID_LOG_ERROR, "OpenHex", "Turnip could not be loaded: %s", dlerror());
    }
    if (!loader) loader = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    real_gipa = loader ? (PFN_vkGetInstanceProcAddr)dlsym(loader, "vkGetInstanceProcAddr") : nullptr;
    if (real_gipa) SDL_SetHint(SDL_HINT_VULKAN_LIBRARY, "libopenhex_gpu.so");
    return custom;
}
extern "C" JNIEXPORT jint JNICALL Java_io_github_bittahbandit1_openhex_Gpu_frames(JNIEnv *, jclass) { return frames.load(std::memory_order_relaxed); }
