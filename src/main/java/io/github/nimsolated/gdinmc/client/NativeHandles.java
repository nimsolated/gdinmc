package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import java.io.IOException;

/** [P] Pulls a game's shared image handles into Minecraft's process, where its GL imports them. */
final class NativeHandles {

    /** jna-platform has no constant for it. */
    private static final int DUPLICATE_SAME_ACCESS = 2;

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
}
