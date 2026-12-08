// Etherial fileless payload (x64).
//
// Manual-mapped into javaw.exe by Stage1. Nothing is written to disk:
//   * the mod jar and the memory-URL classes are embedded as RCDATA; the jar
//     is AES-256-GCM encrypted ("EGP1" container), so a plain `strings`/unzip
//     scan of the DLL does not expose the mod;
//   * the jar is decrypted in native memory and attached to Fabric's Knot
//     classloader as a "mem:/" URL whose handler streams class/resource bytes
//     straight out of RAM;
//   * Fabric then loads the mod through its own loader, so assets, shaders and
//     natives resolve exactly like a normal mod, but without a jar file.
//
// No JVMTI, no Mixin hosting, no retransform: the mod registers its own Fabric
// callbacks and installs its two reflection hooks at runtime, so all we need is
// classpath + entrypoint.
//
// Unload runs GhostClient.shutdown() and removes the two reflection hooks. The
// mod classes themselves stay in Knot until the game exits (a classloader can
// never be unloaded), which is fine: a re-inject just re-activates nothing.

#include <windows.h>
#include <bcrypt.h>
#include <jni.h>
#include <jvmti.h>
#include <cstdio>
#include <cstring>
#include <vector>

#pragma comment(lib, "bcrypt.lib")

// Generated at build time by native/inject/make_key_header.ps1 (XOR-obfuscated
// AES-256 key). build_payload.bat passes /I "%OUT%", so a missing header is a
// hard compile error instead of a silently broken zero key.
#include "payload_key.h"

#ifndef IDR_MODJAR
#define IDR_MODJAR   101
#endif
#ifndef IDR_MEM
#define IDR_MEM      102   // etherial/inject/EtherialMem.class
#endif
#ifndef IDR_HANDLER
#define IDR_HANDLER  103   // etherial/inject/MemHandler.class
#endif
#ifndef IDR_CONN
#define IDR_CONN     104   // etherial/inject/MemConn.class
#endif

namespace {

HINSTANCE g_self = nullptr;
JavaVM*   g_vm   = nullptr;

jobject g_knot    = nullptr;
jclass  g_client  = nullptr;
jclass  g_world   = nullptr;
jclass  g_hand    = nullptr;

void dbg(const wchar_t* s) {
    OutputDebugStringW(s);
}

bool res(int id, const void** data, DWORD* size) {
    HRSRC r = FindResourceW(g_self, MAKEINTRESOURCEW(id), MAKEINTRESOURCEW(10) /* RT_RCDATA */);
    if (!r) return false;
    *size = SizeofResource(g_self, r);
    *data = LockResource(LoadResource(g_self, r));
    return *data != nullptr && *size != 0;
}

static void payloadKey(BYTE key[32]) {
    for (int i = 0; i < 32; i++) key[i] = (BYTE)(kPayloadKeyXor[i] ^ 0x5A);
}

// AES-256-GCM decrypt of the container produced by tools/PayloadCipher.java:
//   "EGP1" | iv[12] | ciphertext | tag[16]
static bool aesGcmDecrypt(const BYTE* key, const BYTE* iv, const BYTE* tag,
                          const BYTE* cipher, DWORD cipherLen,
                          std::vector<unsigned char>& plain) {
    BCRYPT_ALG_HANDLE alg = nullptr;
    BCRYPT_KEY_HANDLE handle = nullptr;
    bool ok = false;
    if (BCryptOpenAlgorithmProvider(&alg, BCRYPT_AES_ALGORITHM, nullptr, 0) < 0) return false;
    if (BCryptSetProperty(alg, BCRYPT_CHAINING_MODE, (PUCHAR)BCRYPT_CHAIN_MODE_GCM,
                          sizeof(BCRYPT_CHAIN_MODE_GCM), 0) < 0) goto done;
    if (BCryptGenerateSymmetricKey(alg, &handle, nullptr, 0, (PUCHAR)key, 32, 0) < 0) goto done;
    {
        BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO info;
        BCRYPT_INIT_AUTH_MODE_INFO(info);
        info.pbNonce = (PUCHAR)iv;
        info.cbNonce = 12;
        info.pbTag = (PUCHAR)tag;
        info.cbTag = 16;
        plain.resize(cipherLen);
        ULONG written = 0;
        NTSTATUS status = BCryptDecrypt(handle, (PUCHAR)cipher, cipherLen, &info,
                                        nullptr, 0, plain.data(), cipherLen, &written, 0);
        if (status >= 0) { plain.resize(written); ok = true; }
    }
done:
    if (handle) BCryptDestroyKey(handle);
    if (alg) BCryptCloseAlgorithmProvider(alg, 0);
    return ok;
}

// Decrypt the embedded jar RCDATA in place (native memory only). The key never
// leaves this function; the plaintext buffer is zeroed by the caller.
static bool decryptResource(const void* data, DWORD size,
                            std::vector<unsigned char>& plain) {
    if (!data || size < 4 + 12 + 16) return false;
    const unsigned char* p = (const unsigned char*)data;
    if (p[0] != 'E' || p[1] != 'G' || p[2] != 'P' || p[3] != '1') return false;

    BYTE key[32];
    payloadKey(key);
    bool ok = aesGcmDecrypt(key, p + 4, p + size - 16, p + 16,
                            size - 4 - 12 - 16, plain);
    SecureZeroMemory(key, sizeof(key));
    return ok;
}

jclass define(JNIEnv* env, jobject loader, const char* name,
              const void* data, DWORD size) {
    jclass c = (jclass)env->DefineClass(name, loader, (const jbyte*)data, (jsize)size);
    if (!c && env->ExceptionCheck()) {
        dbg(L"[etherial2] DefineClass threw\n");
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    return c;
}

// Real game classloader (Knot). Primary route is the Fabric launcher singleton;
// the JVMTI scan is a fallback for odd loaders.
jobject findKnot(JNIEnv* env) {
    {
        jclass base = env->FindClass("net/fabricmc/loader/impl/launch/FabricLauncherBase");
        if (base && !env->ExceptionCheck()) {
            jmethodID getLauncher = env->GetStaticMethodID(base, "getLauncher",
                "()Lnet/fabricmc/loader/impl/launch/FabricLauncher;");
            if (getLauncher) {
                jobject launcher = env->CallStaticObjectMethod(base, getLauncher);
                if (launcher && !env->ExceptionCheck()) {
                    jclass iface = env->FindClass("net/fabricmc/loader/impl/launch/FabricLauncher");
                    if (iface) {
                        jmethodID getTcl = env->GetMethodID(iface, "getTargetClassLoader",
                            "()Ljava/lang/ClassLoader;");
                        if (getTcl) {
                            jobject knot = env->CallObjectMethod(launcher, getTcl);
                            if (knot && !env->ExceptionCheck())
                                return env->NewGlobalRef(knot);
                        }
                    }
                }
            }
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    jvmtiEnv* jv = nullptr;
    if (g_vm->GetEnv((void**)&jv, JVMTI_VERSION_21) != JNI_OK || !jv) {
        jv = nullptr;
        if (g_vm->GetEnv((void**)&jv, JVMTI_VERSION_1_2) != JNI_OK || !jv) return nullptr;
    }

    jint count = 0;
    jclass* classes = nullptr;
    if (jv->GetLoadedClasses(&count, &classes) != JVMTI_ERROR_NONE) return nullptr;

    jclass classCls = env->FindClass("java/lang/Class");
    jmethodID getLoader = classCls
        ? env->GetMethodID(classCls, "getClassLoader", "()Ljava/lang/ClassLoader;")
        : nullptr;

    jobject found = nullptr;
    if (getLoader) {
        for (jint i = 0; i < count && !found; ++i) {
            char* sig = nullptr;
            if (jv->GetClassSignature(classes[i], &sig, nullptr) != JVMTI_ERROR_NONE || !sig) continue;
            if (strstr(sig, "Lnet/minecraft/client/MinecraftClient;") ||
                strstr(sig, "Lnet/minecraft/class_310;")) {
                jobject l = env->CallObjectMethod(classes[i], getLoader);
                if (env->ExceptionCheck()) env->ExceptionClear();
                if (l) found = env->NewGlobalRef(l);
            }
            jv->Deallocate((unsigned char*)sig);
        }
    }
    jv->Deallocate((unsigned char*)classes);
    return found;
}

void callStatic(JNIEnv* env, jclass c, const char* name, const char* sig) {
    if (!c) return;
    jmethodID m = env->GetStaticMethodID(c, name, sig);
    if (!m) { env->ExceptionClear(); return; }
    env->CallStaticVoidMethod(c, m);
    if (env->ExceptionCheck()) {
        char line[256];
        sprintf_s(line, "[etherial2] %s threw\n", name);
        wchar_t w[256];
        MultiByteToWideChar(CP_UTF8, 0, line, -1, w, 256);
        dbg(w);
        env->ExceptionClear();
    }
}

int fail(HANDLE err) {
    if (g_vm) g_vm->DetachCurrentThread();
    if (err) SetEvent(err);
    return 1;
}

DWORD WINAPI bootstrap(LPVOID) {
    dbg(L"[etherial2] bootstrap enter\n");

    HANDLE ready = CreateEventW(nullptr, TRUE, FALSE, L"Local\\Etherial2Ready");
    HANDLE unload = CreateEventW(nullptr, TRUE, FALSE, L"Local\\Etherial2Unload");
    HANDLE err = CreateEventW(nullptr, TRUE, FALSE, L"Local\\Etherial2Error");
    CreateEventW(nullptr, TRUE, FALSE, L"Local\\Etherial2Unloaded");

    Sleep(150);

    JNIEnv* env = nullptr;
    if (g_vm->AttachCurrentThreadAsDaemon((void**)&env, nullptr) != JNI_OK || !env) {
        dbg(L"[etherial2] attach failed\n");
        return fail(err);
    }
    env->EnsureLocalCapacity(64);

    g_knot = findKnot(env);
    if (!g_knot) { dbg(L"[etherial2] Knot classloader not found\n"); return fail(err); }

    const void *memData = nullptr, *handlerData = nullptr, *connData = nullptr, *encData = nullptr;
    DWORD memSize = 0, handlerSize = 0, connSize = 0, encSize = 0;
    if (!res(IDR_MEM, &memData, &memSize) ||
        !res(IDR_HANDLER, &handlerData, &handlerSize) ||
        !res(IDR_CONN, &connData, &connSize) ||
        !res(IDR_MODJAR, &encData, &encSize)) {
        dbg(L"[etherial2] embedded resources missing\n");
        return fail(err);
    }

    // Throwaway loader for the three helper classes (JDK-only dependencies).
    jclass urlCls = env->FindClass("java/net/URLClassLoader");
    if (!urlCls) { env->ExceptionClear(); dbg(L"[etherial2] URLClassLoader missing\n"); return fail(err); }
    jclass urlType = env->FindClass("java/net/URL");
    jobjectArray emptyUrls = env->NewObjectArray(0, urlType, nullptr);
    jmethodID urlCtor = env->GetMethodID(urlCls, "<init>",
        "([Ljava/net/URL;Ljava/lang/ClassLoader;)V");
    jobject base = env->NewObject(urlCls, urlCtor, emptyUrls, (jclass)nullptr);

    jclass connCls = define(env, base, "etherial/inject/MemConn", connData, connSize);
    jclass handlerCls = define(env, base, "etherial/inject/MemHandler", handlerData, handlerSize);
    jclass memCls = define(env, base, "etherial/inject/EtherialMem", memData, memSize);
    if (!connCls || !handlerCls || !memCls) {
        dbg(L"[etherial2] helper define failed\n");
        return fail(err);
    }

    // Decrypt the mod jar in native memory; the resource itself is only the
    // AES-GCM container, never a readable class archive.
    std::vector<unsigned char> plain;
    if (!decryptResource(encData, encSize, plain)) {
        dbg(L"[etherial2] payload decrypt failed\n");
        return fail(err);
    }
    dbg(L"[etherial2] payload decrypted\n");

    jbyteArray jar = env->NewByteArray((jsize)plain.size());
    if (!jar) {
        dbg(L"[etherial2] jar allocation failed\n");
        SecureZeroMemory(plain.data(), plain.size());
        return fail(err);
    }
    env->SetByteArrayRegion(jar, 0, (jsize)plain.size(), (const jbyte*)plain.data());
    SecureZeroMemory(plain.data(), plain.size());
    std::vector<unsigned char>().swap(plain);

    jmethodID install = env->GetStaticMethodID(memCls, "installFor",
        "(Ljava/lang/ClassLoader;[B)Ljava/lang/Object;");
    if (!install) { env->ExceptionClear(); dbg(L"[etherial2] installFor missing\n"); return fail(err); }

    env->CallStaticObjectMethod(memCls, install, (jclass)g_knot, jar);
    env->DeleteLocalRef(jar);
    if (env->ExceptionCheck()) {
        dbg(L"[etherial2] attach URL threw\n");
        env->ExceptionDescribe();
        env->ExceptionClear();
        return fail(err);
    }
    dbg(L"[etherial2] mem jar attached to Knot\n");

    // Resolve the mod through Knot and run the Fabric entrypoint.
    jclass classCls = env->FindClass("java/lang/Class");
    jmethodID forName = env->GetStaticMethodID(classCls, "forName",
        "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;");
    if (!forName) { env->ExceptionClear(); dbg(L"[etherial2] Class.forName missing\n"); return fail(err); }

    jstring gcName = env->NewStringUTF("etherial.ghost.GhostClient");
    jclass gc = (jclass)env->CallStaticObjectMethod(classCls, forName, gcName, JNI_TRUE, (jclass)g_knot);
    env->DeleteLocalRef(gcName);
    if (!gc || env->ExceptionCheck()) {
        dbg(L"[etherial2] GhostClient not found\n");
        if (env->ExceptionCheck()) { env->ExceptionDescribe(); env->ExceptionClear(); }
        return fail(err);
    }
    g_client = (jclass)env->NewGlobalRef(gc);

    jmethodID ctor = env->GetMethodID(gc, "<init>", "()V");
    jobject entry = ctor ? env->NewObject(gc, ctor) : nullptr;
    if (!entry) { dbg(L"[etherial2] GhostClient init failed\n"); env->ExceptionClear(); return fail(err); }

    jmethodID init = env->GetMethodID(gc, "onInitializeClient", "()V");
    if (!init) { env->ExceptionClear(); dbg(L"[etherial2] entrypoint missing\n"); return fail(err); }
    env->CallVoidMethod(entry, init);
    env->DeleteLocalRef(entry);
    if (env->ExceptionCheck()) {
        dbg(L"[etherial2] entrypoint threw\n");
        env->ExceptionDescribe();
        env->ExceptionClear();
        return fail(err);
    }
    dbg(L"[etherial2] entrypoint ok\n");

    // Both reflection hooks are installed by the mod itself inside
    // GhostClientImpl.init(), which onInitializeClient() posts to the game
    // thread. Touching GameRenderer from this thread would race the renderer,
    // so we only keep class refs here and use them on unload.
    jstring wrName = env->NewStringUTF("etherial.ghost.WorldRenderHook");
    g_world = (jclass)env->CallStaticObjectMethod(classCls, forName, wrName, JNI_TRUE, (jclass)g_knot);
    env->DeleteLocalRef(wrName);
    if (env->ExceptionCheck()) env->ExceptionClear();

    jstring hsName = env->NewStringUTF("etherial.ghost.HandShaderHook");
    g_hand = (jclass)env->CallStaticObjectMethod(classCls, forName, hsName, JNI_TRUE, (jclass)g_knot);
    env->DeleteLocalRef(hsName);
    if (env->ExceptionCheck()) env->ExceptionClear();

    dbg(L"[etherial2] entrypoint posted to game thread, ready\n");
    if (ready) SetEvent(ready);

    if (unload) WaitForSingleObject(unload, INFINITE);

    callStatic(env, g_world, "uninstall", "()V");
    callStatic(env, g_hand, "uninstall", "()V");
    callStatic(env, g_client, "shutdown", "()V");

    if (g_client) { env->DeleteGlobalRef(g_client); g_client = nullptr; }
    if (g_world)  { env->DeleteGlobalRef(g_world);  g_world  = nullptr; }
    if (g_hand)   { env->DeleteGlobalRef(g_hand);   g_hand   = nullptr; }
    if (g_knot)   { env->DeleteGlobalRef(g_knot);   g_knot   = nullptr; }

    HANDLE done = OpenEventW(EVENT_MODIFY_STATE, FALSE, L"Local\\Etherial2Unloaded");
    if (done) { SetEvent(done); CloseHandle(done); }

    dbg(L"[etherial2] unloaded\n");
    if (unload) CloseHandle(unload);
    if (ready) CloseHandle(ready);
    if (err) CloseHandle(err);
    if (g_vm) g_vm->DetachCurrentThread();

    Sleep(100);

    // Manually mapped: the image is not in the loader list, so FreeLibrary
    // would only fail. Just end this thread; the image stays mapped (zeroing it
    // would need the executing code to be somewhere else).
    ExitThread(0);
    return 0;
}

} // namespace

BOOL APIENTRY DllMain(HMODULE h, DWORD reason, LPVOID) {
    if (reason != DLL_PROCESS_ATTACH) return TRUE;

    // P3-lite: do not initialise under a debugger. Build with
    // /DETHERIA_ALLOW_DEBUG for local debugging.
#ifndef ETHERIA_ALLOW_DEBUG
    if (IsDebuggerPresent()) return TRUE;
    {
        BOOL remote = FALSE;
        if (CheckRemoteDebuggerPresent(GetCurrentProcess(), &remote) && remote) return TRUE;
    }
#endif

    DisableThreadLibraryCalls(h);
    g_self = h;

    HMODULE jvm = GetModuleHandleW(L"jvm.dll");
    if (!jvm) { dbg(L"[etherial2] jvm.dll not loaded\n"); return TRUE; }

    typedef jint (JNICALL* GetVMs)(JavaVM**, jsize, jsize*);
    GetVMs getVMs = (GetVMs)GetProcAddress(jvm, "JNI_GetCreatedJavaVMs");
    if (!getVMs) return TRUE;

    jsize n = 0;
    if (getVMs(&g_vm, 1, &n) != JNI_OK || !g_vm) {
        dbg(L"[etherial2] no JavaVM yet\n");
        return TRUE;
    }

    HANDLE t = CreateThread(nullptr, 0, bootstrap, nullptr, 0, nullptr);
    if (t) CloseHandle(t);
    return TRUE;
}
