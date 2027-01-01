// Runtime bypass for Torappu.DB.CrypticConverter_WithSign._CheckIfSignMatchOrThrow
// (resource manifest .idx flatbuffer signature check). Finds the method via il2cpp API
// once libil2cpp is loaded and patches its code to a `ret`.
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <stdio.h>
#include <unistd.h>
#include <fcntl.h>
#include <dlfcn.h>
#include <pthread.h>
#include <sys/mman.h>
#include <link.h>

extern int __android_log_print(int prio, const char* tag, const char* fmt, ...);
static int (*g_log)(int, const char*, const char*, ...) = NULL;
static void log_init(void) {
    if (g_log) return;
    void* lh = dlopen("liblog.so", RTLD_NOW | RTLD_GLOBAL);
    if (!lh) lh = dlopen("/system/lib64/liblog.so", RTLD_NOW | RTLD_GLOBAL);
    if (lh) g_log = (int (*)(int, const char*, const char*, ...))dlsym(lh, "__android_log_print");
}
#define LOGI(...) do { log_init(); if (g_log) g_log(4, "LgShim", __VA_ARGS__); } while (0)
#define LOGE(...) do { log_init(); if (g_log) g_log(6, "LgShim", __VA_ARGS__); } while (0)

typedef void* (*fn_domain_get)(void);
typedef const void* const* (*fn_get_assemblies)(void*, size_t*);
typedef void* (*fn_assembly_get_image)(const void*);
typedef const char* (*fn_image_get_name)(const void*);
typedef void* (*fn_class_from_name)(const void*, const char*, const char*);
typedef void* (*fn_class_get_methods)(void*, void**);
typedef const char* (*fn_method_get_name)(const void*);
typedef void* (*fn_thread_attach)(void*);

static fn_domain_get p_domain_get;
static fn_get_assemblies p_get_assemblies;
static fn_assembly_get_image p_assembly_get_image;
static fn_image_get_name p_image_get_name;
static fn_class_from_name p_class_from_name;
static fn_class_get_methods p_class_get_methods;
static fn_method_get_name p_method_get_name;
static fn_thread_attach p_thread_attach;

static uintptr_t g_base, g_end_base; // whole mapping [base, end)
static uintptr_t g_exec_lo, g_exec_hi;

static int phdr_cb(struct dl_phdr_info* info, size_t size, void* data) {
    (void)size; (void)data;
    if (!info->dlpi_name || !strstr(info->dlpi_name, "libil2cpp.so")) return 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr)* p = &info->dlpi_phdr[i];
        if (p->p_type != PT_LOAD) continue;
        uintptr_t a = info->dlpi_addr + p->p_vaddr;
        uintptr_t b = a + p->p_memsz;
        if (g_base == 0 || a < g_base) g_base = a;
        if (b > g_end_base) g_end_base = b;
        if (p->p_flags & PF_X) {
            if (g_exec_lo == 0 || a < g_exec_lo) g_exec_lo = a;
            if (b > g_exec_hi) g_exec_hi = b;
        }
    }
    return 1;
}

static int patch_ret(uintptr_t addr) {
    uint32_t insn = 0xD65F03C0u; // ret
    uintptr_t page = addr & ~(uintptr_t)0xfff;
    if (mprotect((void*)page, 0x2000, PROT_READ | PROT_WRITE | PROT_EXEC) == 0) {
        memcpy((void*)addr, &insn, 4);
        __builtin___clear_cache((char*)addr, (char*)addr + 4);
        mprotect((void*)page, 0x2000, PROT_READ | PROT_EXEC);
        uint32_t back = *(volatile uint32_t*)addr;
        if (back == insn) return 1;
    }
    int fd = open("/proc/self/mem", O_RDWR);
    if (fd >= 0) {
        ssize_t w = pwrite(fd, &insn, 4, (off_t)addr);
        close(fd);
        uint32_t back = *(volatile uint32_t*)addr;
        if (w == 4 && back == insn) return 2;
    }
    return 0;
}

static int patch_method(void* method, const char* mname) {
    uintptr_t* q = (uintptr_t*)method;
    // Only the first code pointer is the method body itself; other fields are shared
    // metadata/invoker pointers and must not be touched.
    uintptr_t v = q[0];
    if (v >= g_exec_lo && v < g_exec_hi) {
        uint32_t first = *(volatile uint32_t*)v;
        if (first == 0xD65F03C0u) { LOGI("method %s already patched at %p", mname, (void*)v); return 1; }
        int r = patch_ret(v);
        LOGI("method %s code=%p first=0x%08x patch=%d", mname, (void*)v, (unsigned)first, r);
        return r ? 1 : 0;
    }
    LOGI("method %s q0=%p not in exec range", mname, (void*)v);
    return 0;
}

static int try_once(void) {
    static int logged = 0;
    if (!p_domain_get) return 0;
    void* domain = p_domain_get();
    if (!domain) return 0;
    size_t n = 0;
    const void* const* asms = p_get_assemblies(domain, &n);
    if (!asms || n == 0) return 0;
    p_thread_attach(domain);
    int total = 0;
    for (size_t i = 0; i < n; i++) {
        if (!asms[i]) continue;
        void* img = p_assembly_get_image(asms[i]);
        if (!img) continue;
        void* klass = p_class_from_name(img, "Torappu.DB", "CrypticConverter_WithSign");
        if (!klass) continue;
        const char* iname = p_image_get_name(img);
        LOGI("found class in image %s", iname ? iname : "?");
        void* iter = NULL;
        void* m;
        int guard = 0;
        while ((m = p_class_get_methods(klass, &iter)) != NULL && guard++ < 200) {
            const char* nm = p_method_get_name(m);
            if (!nm) continue;
            if (!logged) LOGI("method: %s", nm);
            if (strstr(nm, "CheckIfSign") != NULL) {
                total += patch_method(m, nm);
            }
        }
        logged = 1;
    }
    return total;
}

static void* worker(void* arg) {
    (void)arg;
    for (int i = 0; i < 3000; i++) {
        void* h = dlopen("libil2cpp.so", RTLD_NOW | RTLD_NOLOAD);
        if (h) {
            p_domain_get = (fn_domain_get)dlsym(h, "il2cpp_domain_get");
            if (p_domain_get) {
                p_get_assemblies = (fn_get_assemblies)dlsym(h, "il2cpp_domain_get_assemblies");
                p_assembly_get_image = (fn_assembly_get_image)dlsym(h, "il2cpp_assembly_get_image");
                p_image_get_name = (fn_image_get_name)dlsym(h, "il2cpp_image_get_name");
                p_class_from_name = (fn_class_from_name)dlsym(h, "il2cpp_class_from_name");
                p_class_get_methods = (fn_class_get_methods)dlsym(h, "il2cpp_class_get_methods");
                p_method_get_name = (fn_method_get_name)dlsym(h, "il2cpp_method_get_name");
                p_thread_attach = (fn_thread_attach)dlsym(h, "il2cpp_thread_attach");
                LOGI("libil2cpp resolved (%p %p %p)", (void*)p_domain_get, (void*)p_class_from_name, (void*)p_thread_attach);
                break;
            }
        }
        usleep(20000);
    }
    if (!p_domain_get) { LOGE("libil2cpp not found"); return NULL; }
    dl_iterate_phdr(phdr_cb, NULL);
    LOGI("libil2cpp map base=%p exec=[%p,%p)", (void*)g_base, (void*)g_exec_lo, (void*)g_exec_hi);
    usleep(3000000);
    LOGI("start polling il2cpp api");
    for (int i = 0; i < 6000; i++) {
        int r = 0;
        // call in forked child? no: guard faults by checking domain availability first
        void* domain = p_domain_get();
        if (domain) {
            size_t n = 0;
            const void* const* asms = p_get_assemblies(domain, &n);
            if (asms && n > 0) {
                r = try_once();
                if (r > 0) {
                    LOGI("PATCHED %d pointer(s)", r);
                    return NULL;
                }
            }
        }
        usleep(10000);
    }
    LOGE("class/method not found or patch failed");
    return NULL;
}

__attribute__((visibility("default")))
int JNI_OnLoad(void* vm, void* reserved) {
    (void)vm; (void)reserved;
    pthread_t th;
    if (pthread_create(&th, NULL, worker, NULL) == 0) pthread_detach(th);
    return 0x00010006;
}
