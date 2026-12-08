// Etherial Stage-1 — fully managed, never touches disk.
//
// Loaded straight from bytes by stage0.ps1 (Assembly.Load(byte[])), then does:
//   1. find the javaw.exe that owns a visible "Minecraft" window (or use a pid);
//   2. OpenProcess + build the payload image in a local byte[] (headers,
//      sections, base relocations, imports);
//   3. one WriteProcessMemory of the whole image, per-section protections;
//   4. NtCreateThreadEx (hidden-from-debugger) into a small DllMain stub;
//   5. wait for the payload's "Local\Etherial2Ready" event.
//
// C# 5 / .NET Framework 4.x so it compiles with the in-box csc.exe and loads
// under Windows PowerShell 5.1.

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

namespace Etherial
{
    public static class Stage1
    {
        private const uint PROCESS_ALL_ACCESS = 0x001F0FFF;

        private const uint MEM_COMMIT = 0x1000;
        private const uint MEM_RESERVE = 0x2000;
        private const uint MEM_RELEASE = 0x8000;

        private const uint PAGE_READONLY = 0x02;
        private const uint PAGE_READWRITE = 0x04;
        private const uint PAGE_EXECUTE_READ = 0x20;
        private const uint PAGE_EXECUTE_READWRITE = 0x40;

        private const uint SYNCHRONIZE = 0x00100000;
        private const uint EVENT_MODIFY_STATE = 0x0002;

        // ---------------------------------------------------------------- entry

        /// <summary>Optional sink for GUI hosts; receives every log line.</summary>
        public static Action<string> LogSink;

        public static bool Run()
        {
            return RunWith(new string[0]);
        }

        /// <summary>javaw.exe that owns a visible Minecraft window, or 0.</summary>
        public static int FindMinecraftPid()
        {
            return FindMinecraft();
        }

        public static bool RunWith(string[] args)
        {
            try
            {
                int pid = 0;
                if (args != null && args.Length > 0)
                    int.TryParse(args[0], out pid);

                if (pid == 0) pid = FindMinecraft();
                if (pid == 0)
                {
                    Log("no running Minecraft javaw.exe with a visible window");
                    return false;
                }

                byte[] payload = ReadPayload();
                if (payload == null || payload.Length < 0x200)
                {
                    Log("embedded payload missing");
                    return false;
                }

                IntPtr proc = OpenProcess(PROCESS_ALL_ACCESS, false, pid);
                if (proc == IntPtr.Zero)
                {
                    Log("OpenProcess(" + pid + ") failed: " + Marshal.GetLastWin32Error());
                    return false;
                }

                try
                {
                    IntPtr baseAddr = ManualMap(proc, payload);
                    if (baseAddr == IntPtr.Zero)
                    {
                        Log("manual map failed: " + Marshal.GetLastWin32Error());
                        return false;
                    }

                    Log("mapped payload at 0x" + baseAddr.ToInt64().ToString("X") + " in pid " + pid);

                    // The payload creates its events at the start of its own
                    // thread, which may not have run yet — retry briefly.
                    IntPtr ready = IntPtr.Zero;
                    for (int i = 0; i < 60 && ready == IntPtr.Zero; i++)
                    {
                        ready = OpenEvent(SYNCHRONIZE | EVENT_MODIFY_STATE, false, "Local\\Etherial2Ready");
                        if (ready == IntPtr.Zero) Thread.Sleep(100);
                    }

                    IntPtr failed = OpenEvent(SYNCHRONIZE | EVENT_MODIFY_STATE, false, "Local\\Etherial2Error");

                    // Reset events in case they were left signaled from a previous run
                    if (ready != IntPtr.Zero) ResetEvent(ready);
                    if (failed != IntPtr.Zero) ResetEvent(failed);

                    if (ready == IntPtr.Zero)
                    {
                        Log(failed != IntPtr.Zero
                            ? "payload reported an error (no DbgView set up; see OutputDebugString)"
                            : "payload events never appeared");
                        if (failed != IntPtr.Zero) CloseHandle(failed);
                        return false;
                    }

                    IntPtr[] handles = new IntPtr[] { ready, failed };
                    uint wait = WaitForMultipleObjects(2, handles, false, 20000);
                    CloseHandle(ready);
                    if (failed != IntPtr.Zero) CloseHandle(failed);

                    if (wait == 0)
                    {
                        Log("payload ready — mod is live");
                        return true;
                    }
                    if (wait == 1)
                    {
                        Log("payload failed to start (see DbgView / debug output)");
                        return false;
                    }

                    Log("payload did not become ready (wait=" + wait + ")");
                    return false;
                }
                finally
                {
                    CloseHandle(proc);
                }
            }
            catch (Exception e)
            {
                Log("fatal: " + e);
                return false;
            }
        }

        public static void Unload()
        {
            IntPtr ev = OpenEvent(EVENT_MODIFY_STATE, false, "Local\\Etherial2Unload");
            if (ev == IntPtr.Zero)
            {
                Log("not injected (unload event not found)");
                return;
            }

            SetEvent(ev);
            CloseHandle(ev);
            Log("unload signalled");
        }

        // ------------------------------------------------------------- target

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        private struct PROCESSENTRY32W
        {
            public uint dwSize;
            public uint cntUsage;
            public uint th32ProcessID;
            public IntPtr th32DefaultHeapID;
            public uint th32ModuleID;
            public uint cntThreads;
            public uint th32ParentProcessID;
            public int pcPriClassBase;
            public uint dwFlags;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 260)]
            public string szExeFile;
        }

        private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

        private static int FindMinecraft()
        {
            IntPtr snap = CreateToolhelp32Snapshot(0x2 /* TH32CS_SNAPPROCESS */, 0);
            if (snap == new IntPtr(-1)) return 0;

            try
            {
                PROCESSENTRY32W pe = new PROCESSENTRY32W();
                pe.dwSize = (uint)Marshal.SizeOf(typeof(PROCESSENTRY32W));

                if (!Process32FirstW(snap, ref pe)) return 0;
                do
                {
                    string name = pe.szExeFile ?? "";
                    if (!name.Equals("javaw.exe", StringComparison.OrdinalIgnoreCase) &&
                        !name.Equals("java.exe", StringComparison.OrdinalIgnoreCase))
                        continue;

                    if (HasMinecraftWindow(pe.th32ProcessID))
                        return (int)pe.th32ProcessID;
                }
                while (Process32NextW(snap, ref pe));
            }
            finally
            {
                CloseHandle(snap);
            }

            return 0;
        }

        private sealed class WindowProbe
        {
            public uint Pid;
            public bool Hit;
        }

        private static bool HasMinecraftWindow(uint pid)
        {
            WindowProbe probe = new WindowProbe();
            probe.Pid = pid;

            EnumWindowsProc cb = delegate(IntPtr hWnd, IntPtr lParam)
            {
                if (!IsWindowVisible(hWnd)) return true;

                uint owner;
                GetWindowThreadProcessId(hWnd, out owner);
                if (owner != probe.Pid) return true;

                StringBuilder title = new StringBuilder(512);
                GetWindowTextW(hWnd, title, title.Capacity);
                string t = title.ToString();
                if (t.IndexOf("Minecraft", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    probe.Hit = true;
                    return false;
                }
                return true;
            };

            EnumWindows(cb, IntPtr.Zero);
            GC.KeepAlive(cb);
            return probe.Hit;
        }

        // ------------------------------------------------------------ payload

        private static byte[] ReadPayload()
        {
            Assembly asm = Assembly.GetExecutingAssembly();
            using (Stream s = asm.GetManifestResourceStream("payload.bin"))
            {
                if (s == null) return null;
                using (MemoryStream ms = new MemoryStream())
                {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = s.Read(buf, 0, buf.Length)) > 0) ms.Write(buf, 0, n);
                    return ms.ToArray();
                }
            }
        }

        // --------------------------------------------------------- manual map

        private struct Section
        {
            public int Va;
            public int VSize;
            public int RawSize;
            public int RawPtr;
            public uint Chars;
        }

        private static IntPtr ManualMap(IntPtr proc, byte[] dll)
        {
            int e_lfanew = ReadI32(dll, 0x3C);
            int nt = e_lfanew;
            int fileHeader = nt + 4;
            int numSections = ReadU16(dll, fileHeader + 2);
            int optSize = ReadU16(dll, fileHeader + 16);
            int opt = fileHeader + 20;

            int entryRva = ReadI32(dll, opt + 16);
            ulong imageBase = ReadU64(dll, opt + 24);
            int sizeOfImage = ReadI32(dll, opt + 56);
            int sizeOfHeaders = ReadI32(dll, opt + 60);
            int dataDir = opt + 112;
            int relocRva = ReadI32(dll, dataDir + 5 * 8);
            int relocSize = ReadI32(dll, dataDir + 5 * 8 + 4);
            int importRva = ReadI32(dll, dataDir + 1 * 8);
            int importSize = ReadI32(dll, dataDir + 1 * 8 + 4);

            if (sizeOfImage <= 0 || numSections <= 0 || numSections > 96)
                return IntPtr.Zero;

            Section[] secs = new Section[numSections];
            int secOff = opt + optSize;
            for (int i = 0; i < numSections; i++)
            {
                Section s = new Section();
                s.VSize = ReadI32(dll, secOff + i * 40 + 8);
                s.Va = ReadI32(dll, secOff + i * 40 + 12);
                s.RawSize = ReadI32(dll, secOff + i * 40 + 16);
                s.RawPtr = ReadI32(dll, secOff + i * 40 + 20);
                s.Chars = ReadU32(dll, secOff + i * 40 + 36);
                secs[i] = s;
            }

            // One contiguous image, laid out by RVA.
            byte[] img = new byte[sizeOfImage];
            int headerCopy = Math.Min(sizeOfHeaders, dll.Length);
            Array.Copy(dll, 0, img, 0, headerCopy);

            for (int i = 0; i < numSections; i++)
            {
                Section s = secs[i];
                if (s.RawSize <= 0 || s.RawPtr <= 0) continue;
                int n = s.RawSize;
                if (s.VSize > 0 && n > s.VSize) n = s.VSize;
                if (s.Va < 0 || s.Va + n > img.Length) continue;
                if (s.RawPtr + n > dll.Length) n = dll.Length - s.RawPtr;
                if (n > 0) Array.Copy(dll, s.RawPtr, img, s.Va, n);
            }

            IntPtr remote = VirtualAllocEx(proc, IntPtr.Zero, (UIntPtr)sizeOfImage,
                MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE);
            if (remote == IntPtr.Zero) return IntPtr.Zero;

            try
            {
                ulong delta = unchecked((ulong)(remote.ToInt64() - (long)imageBase));

                // Base relocations (applied to the local image, laid out by RVA).
                if (relocRva > 0 && relocSize > 0)
                {
                    int off = relocRva;
                    int end = relocRva + relocSize;
                    while (off + 8 <= end && off + 8 <= img.Length)
                    {
                        int pageRva = ReadI32(img, off);
                        int blockSize = ReadI32(img, off + 4);
                        if (blockSize < 8) break;

                        int count = (blockSize - 8) / 2;
                        for (int i = 0; i < count; i++)
                        {
                            int entOff = off + 8 + i * 2;
                            if (entOff + 2 > img.Length) break;
                            ushort ent = ReadU16(img, entOff);
                            int type = ent >> 12;
                            int rva = pageRva + (ent & 0x0FFF);

                            if (type == 10) // IMAGE_REL_BASED_DIR64
                            {
                                if (rva + 8 > img.Length) continue;
                                ulong v = unchecked(ReadU64(img, rva) + delta);
                                WriteU64(img, rva, v);
                            }
                            else if (type == 3) // IMAGE_REL_BASED_HIGHLOW
                            {
                                if (rva + 4 > img.Length) continue;
                                uint v = unchecked(ReadU32(img, rva) + (uint)delta);
                                WriteU32(img, rva, v);
                            }
                        }

                        off += blockSize;
                    }
                }

                ResolveImports(img, importRva, importSize);

                UIntPtr written;
                if (!WriteProcessMemory(proc, remote, img, (UIntPtr)img.Length, out written) ||
                    written.ToUInt64() != (ulong)img.Length)
                {
                    VirtualFreeEx(proc, remote, UIntPtr.Zero, MEM_RELEASE);
                    return IntPtr.Zero;
                }

                // Section protections.
                for (int i = 0; i < numSections; i++)
                {
                    Section s = secs[i];
                    int size = s.VSize > 0 ? s.VSize : s.RawSize;
                    if (size <= 0) continue;

                    bool exec = (s.Chars & 0x20000000) != 0; // MEM_EXECUTE
                    bool write = (s.Chars & 0x80000000) != 0; // MEM_WRITE

                    uint prot = PAGE_READONLY;
                    if (exec && write) prot = PAGE_EXECUTE_READWRITE;
                    else if (exec) prot = PAGE_EXECUTE_READ;
                    else if (write) prot = PAGE_READWRITE;

                    uint old;
                    VirtualProtectEx(proc, Add(remote, s.Va), (UIntPtr)size, prot, out old);
                }

                // Fire DllMain(HMODULE, DLL_PROCESS_ATTACH, NULL).
                IntPtr entry = Add(remote, entryRva);
                if (!StartThread(proc, remote, entry))
                {
                    VirtualFreeEx(proc, remote, UIntPtr.Zero, MEM_RELEASE);
                    return IntPtr.Zero;
                }

                return remote;
            }
            catch
            {
                VirtualFreeEx(proc, remote, UIntPtr.Zero, MEM_RELEASE);
                throw;
            }
        }

        private static void ResolveImports(byte[] img, int importRva, int importSize)
        {
            if (importRva <= 0) return;

            int d = importRva;
            while (d + 20 <= img.Length)
            {
                int oft = ReadI32(img, d + 0);
                int nameRva = ReadI32(img, d + 12);
                int ft = ReadI32(img, d + 16);
                if (nameRva == 0 || ft == 0) break;

                string dllName = ReadAsciiZ(img, nameRva);
                IntPtr mod = GetModuleHandleA(dllName);
                if (mod == IntPtr.Zero) mod = LoadLibraryA(dllName);
                if (mod == IntPtr.Zero)
                {
                    d += 20;
                    continue;
                }

                int thunk = oft != 0 ? oft : ft;
                int i = 0;
                while (thunk + i * 8 + 8 <= img.Length)
                {
                    ulong val = ReadU64(img, thunk + i * 8);
                    if (val == 0) break;

                    IntPtr fn;
                    if ((val & 0x8000000000000000UL) != 0)
                    {
                        fn = GetProcAddress(mod, new IntPtr((long)(val & 0xFFFF)));
                    }
                    else
                    {
                        string byName = ReadAsciiZ(img, (int)val + 2);
                        fn = GetProcAddress(mod, byName);
                    }

                    if (ft + i * 8 + 8 <= img.Length)
                        WriteU64(img, ft + i * 8, unchecked((ulong)fn.ToInt64()));

                    i++;
                }

                d += 20;
            }
        }

        private static bool StartThread(IntPtr proc, IntPtr baseAddr, IntPtr entry)
        {
            // sub rsp,28 | mov rcx,base | mov edx,1 | xor r8d,r8d |
            // mov rax,entry | call rax | add rsp,28 | xor eax,eax | ret
            byte[] stub = new byte[41];
            int o = 0;

            stub[o++] = 0x48; stub[o++] = 0x83; stub[o++] = 0xEC; stub[o++] = 0x28;
            stub[o++] = 0x48; stub[o++] = 0xB9;
            WriteI64(stub, o, (long)baseAddr.ToInt64()); o += 8;
            stub[o++] = 0xBA; stub[o++] = 0x01; stub[o++] = 0x00; stub[o++] = 0x00; stub[o++] = 0x00;
            stub[o++] = 0x45; stub[o++] = 0x31; stub[o++] = 0xC0;
            stub[o++] = 0x48; stub[o++] = 0xB8;
            WriteI64(stub, o, (long)entry.ToInt64()); o += 8;
            stub[o++] = 0xFF; stub[o++] = 0xD0;
            stub[o++] = 0x48; stub[o++] = 0x83; stub[o++] = 0xC4; stub[o++] = 0x28;
            stub[o++] = 0x31; stub[o++] = 0xC0;
            stub[o++] = 0xC3;

            IntPtr mem = VirtualAllocEx(proc, IntPtr.Zero, (UIntPtr)stub.Length,
                MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE);
            if (mem == IntPtr.Zero) return false;

            UIntPtr written;
            if (!WriteProcessMemory(proc, mem, stub, (UIntPtr)stub.Length, out written))
                return false;

            IntPtr thread = IntPtr.Zero;

            IntPtr ntdll = GetModuleHandleA("ntdll.dll");
            if (ntdll != IntPtr.Zero)
            {
                IntPtr fn = GetProcAddress(ntdll, "NtCreateThreadEx");
                if (fn != IntPtr.Zero)
                {
                    NtCreateThreadExDel nt = (NtCreateThreadExDel)Marshal.GetDelegateForFunctionPointer(
                        fn, typeof(NtCreateThreadExDel));
                    // 0x4 = THREAD_CREATE_FLAGS_HIDE_FROM_DEBUGGER
                    int status = nt(out thread, 0x1FFFFF, IntPtr.Zero, proc, mem,
                        IntPtr.Zero, 0x4, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero);
                    if (status < 0) thread = IntPtr.Zero;
                    GC.KeepAlive(nt);
                }
            }

            if (thread == IntPtr.Zero)
            {
                uint tid;
                thread = CreateRemoteThread(proc, IntPtr.Zero, UIntPtr.Zero, mem,
                    IntPtr.Zero, 0, out tid);
            }

            if (thread == IntPtr.Zero) return false;

            WaitForSingleObject(thread, 8000);
            CloseHandle(thread);
            return true;
        }

        // ----------------------------------------------------------- byte math

        private static IntPtr Add(IntPtr p, int offset)
        {
            return new IntPtr(p.ToInt64() + offset);
        }

        private static int ReadI32(byte[] b, int o)
        {
            return BitConverter.ToInt32(b, o);
        }

        private static uint ReadU32(byte[] b, int o)
        {
            return BitConverter.ToUInt32(b, o);
        }

        private static ushort ReadU16(byte[] b, int o)
        {
            return BitConverter.ToUInt16(b, o);
        }

        private static ulong ReadU64(byte[] b, int o)
        {
            return BitConverter.ToUInt64(b, o);
        }

        private static void WriteU32(byte[] b, int o, uint v)
        {
            byte[] t = BitConverter.GetBytes(v);
            Array.Copy(t, 0, b, o, 4);
        }

        private static void WriteU64(byte[] b, int o, ulong v)
        {
            byte[] t = BitConverter.GetBytes(v);
            Array.Copy(t, 0, b, o, 8);
        }

        private static void WriteI64(byte[] b, int o, long v)
        {
            byte[] t = BitConverter.GetBytes(v);
            Array.Copy(t, 0, b, o, 8);
        }

        private static string ReadAsciiZ(byte[] b, int o)
        {
            StringBuilder sb = new StringBuilder();
            while (o < b.Length && b[o] != 0)
            {
                sb.Append((char)b[o]);
                o++;
            }
            return sb.ToString();
        }

        // --------------------------------------------------------------- win32

        private delegate int NtCreateThreadExDel(
            out IntPtr threadHandle,
            uint desiredAccess,
            IntPtr objectAttributes,
            IntPtr processHandle,
            IntPtr startRoutine,
            IntPtr argument,
            uint createFlags,
            IntPtr zeroBits,
            IntPtr stackSize,
            IntPtr maximumStackSize,
            IntPtr attributeList);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr OpenProcess(uint access, bool inherit, int pid);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr VirtualAllocEx(IntPtr proc, IntPtr addr, UIntPtr size,
            uint type, uint protect);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool VirtualFreeEx(IntPtr proc, IntPtr addr, UIntPtr size, uint type);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool VirtualProtectEx(IntPtr proc, IntPtr addr, UIntPtr size,
            uint newProtect, out uint oldProtect);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool WriteProcessMemory(IntPtr proc, IntPtr addr, byte[] data,
            UIntPtr size, out UIntPtr written);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr CreateRemoteThread(IntPtr proc, IntPtr attrs, UIntPtr stack,
            IntPtr start, IntPtr arg, uint flags, out uint tid);

        [DllImport("kernel32.dll", CharSet = CharSet.Ansi, SetLastError = true)]
        private static extern IntPtr GetModuleHandleA(string name);

        [DllImport("kernel32.dll", CharSet = CharSet.Ansi, SetLastError = true)]
        private static extern IntPtr LoadLibraryA(string name);

        [DllImport("kernel32.dll", CharSet = CharSet.Ansi, SetLastError = true)]
        private static extern IntPtr GetProcAddress(IntPtr mod, string name);

        [DllImport("kernel32.dll", EntryPoint = "GetProcAddress", SetLastError = true)]
        private static extern IntPtr GetProcAddressOrdinal(IntPtr mod, IntPtr ordinal);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern uint WaitForSingleObject(IntPtr handle, uint ms);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern uint WaitForMultipleObjects(uint count, IntPtr[] handles,
            bool waitAll, uint ms);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool CloseHandle(IntPtr handle);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr CreateEventW(IntPtr attrs, bool manual, bool initial, string name);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr OpenEvent(uint access, bool inherit, string name);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool SetEvent(IntPtr handle);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool ResetEvent(IntPtr handle);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern IntPtr CreateToolhelp32Snapshot(uint flags, uint pid);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool Process32FirstW(IntPtr snap, ref PROCESSENTRY32W pe);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool Process32NextW(IntPtr snap, ref PROCESSENTRY32W pe);

        [DllImport("user32.dll")]
        private static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);

        [DllImport("user32.dll")]
        private static extern bool IsWindowVisible(IntPtr hWnd);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern int GetWindowTextW(IntPtr hWnd, StringBuilder text, int max);

        [DllImport("user32.dll")]
        private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);

        // GetProcAddress by ordinal needs the EntryPoint overload.
        private static IntPtr GetProcAddress(IntPtr mod, IntPtr ordinal)
        {
            return GetProcAddressOrdinal(mod, ordinal);
        }

        private static void Log(string s)
        {
            string line = "[etherial] " + s;
            Action<string> sink = LogSink;
            if (sink != null)
            {
                try { sink(line); } catch { }
                return;
            }
            Console.WriteLine(line);
        }
    }
}
