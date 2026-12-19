package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import java.io.IOException;
import java.util.Arrays;

/** [P] Pulls a game's shared image handles into Minecraft's process, where its GL imports them. */
final class NativeHandles {

    /** jna-platform has no constant for it. */
    private static final int DUPLICATE_SAME_ACCESS = 2;
    /** Linux's syscall numbers, the same on every architecture since 5.6, which glibc 2.35 has no wrappers for. */
    private static final long PIDFD_OPEN = 434;
    private static final long PIDFD_GETFD = 438;

    /** Loaded on Linux only, the first time a game's descriptors are pulled. */
    private interface LibC extends Library {
        LibC INSTANCE = Native.load("c", LibC.class);

        long syscall(long number, Object... arguments);

        int close(int fd);
    }

    private NativeHandles() {
    }

    /** Copies each of {@code handles}, numbers in the Windows process {@code pid}, into this process; the caller closes them. */
    static long[] pullWindows(long pid, long[] handles) throws IOException {
        Kernel32 kernel = Kernel32.INSTANCE;
        WinNT.HANDLE process = kernel.OpenProcess(WinNT.PROCESS_DUP_HANDLE, false, (int) pid);
        if (process == null) {
            throw new IOException("OpenProcess failed with error " + kernel.GetLastError());
        }
        long[] pulled = new long[handles.length];
        try {
            for (int i = 0; i < handles.length; i++) {
                WinNT.HANDLEByReference local = new WinNT.HANDLEByReference();
                if (!kernel.DuplicateHandle(process, new WinNT.HANDLE(new Pointer(handles[i])), kernel.GetCurrentProcess(), local, 0, false,
                        DUPLICATE_SAME_ACCESS)) {
                    int error = kernel.GetLastError();
                    closeWindows(pulled);
                    throw new IOException("DuplicateHandle failed with error " + error);
                }
                pulled[i] = Pointer.nativeValue(local.getValue().getPointer());
            }
            return pulled;
        } finally {
            kernel.CloseHandle(process);
        }
    }

    /** Closes each pulled handle that is not 0. */
    static void closeWindows(long[] pulled) {
        for (long handle : pulled) {
            if (handle != 0) {
                Kernel32.INSTANCE.CloseHandle(new WinNT.HANDLE(new Pointer(handle)));
            }
        }
    }

    /**
     * Copies each of {@code fds}, file descriptors in the Linux process {@code pid}, into this process; the caller closes them. The
     * kernel allows it for Minecraft's descendants under Yama's default ptrace_scope of 1, and the game is one.
     */
    static long[] pullLinux(long pid, long[] fds) throws IOException {
        LibC libc = LibC.INSTANCE;
        int process = (int) libc.syscall(PIDFD_OPEN, (int) pid, 0);
        if (process < 0) {
            throw new IOException("pidfd_open failed with errno " + Native.getLastError());
        }
        long[] pulled = new long[fds.length];
        Arrays.fill(pulled, -1);
        try {
            for (int i = 0; i < fds.length; i++) {
                long fd = libc.syscall(PIDFD_GETFD, process, (int) fds[i], 0);
                if (fd < 0) {
                    int error = Native.getLastError();
                    closeLinux(pulled);
                    throw new IOException("pidfd_getfd failed with errno " + error);
                }
                pulled[i] = fd;
            }
            return pulled;
        } finally {
            libc.close(process);
        }
    }

    /** Closes each pulled descriptor that is not -1. */
    static void closeLinux(long[] pulled) {
        for (long fd : pulled) {
            if (fd >= 0) {
                LibC.INSTANCE.close((int) fd);
            }
        }
    }
}
