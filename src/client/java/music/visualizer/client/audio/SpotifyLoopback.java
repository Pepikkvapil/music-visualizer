package music.visualizer.client.audio;

import com.sun.jna.Callback;
import com.sun.jna.CallbackReference;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Tlhelp32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static music.visualizer.client.audio.SystemAudio.Com;
import static music.visualizer.client.audio.SystemAudio.check;

final class SpotifyLoopback {
    private interface Devices extends StdCallLibrary {
        Devices INSTANCE = Native.load("Mmdevapi", Devices.class);
        int ActivateAudioInterfaceAsync(WString path, GUID iid, Pointer parameters,
                                        Pointer handler, PointerByReference operation);
    }

    // Spotify renders from helper processes. Include the desktop client's entire tree.
    static int findRoot() {
        var kernel = Kernel32.INSTANCE;
        var snapshot = kernel.CreateToolhelp32Snapshot(Tlhelp32.TH32CS_SNAPPROCESS, new WinDef.DWORD(0));
        if (WinBase.INVALID_HANDLE_VALUE.equals(snapshot)) return 0;
        var parents = new HashMap<Integer, Integer>();
        try {
            var entry = new Tlhelp32.PROCESSENTRY32();
            for (boolean ok = kernel.Process32First(snapshot, entry); ok; ok = kernel.Process32Next(snapshot, entry)) {
                if (Native.toString(entry.szExeFile).equalsIgnoreCase("Spotify.exe")) {
                    parents.put(entry.th32ProcessID.intValue(), entry.th32ParentProcessID.intValue());
                }
            }
        } finally {
            kernel.CloseHandle(snapshot);
        }
        return parents.keySet().stream().filter(pid -> !parents.containsKey(parents.get(pid)))
                .max(java.util.Comparator.comparingLong(pid -> parents.values().stream().filter(pid::equals).count()))
                .orElse(0);
    }

    private interface Query extends StdCallLibrary.StdCallCallback {
        int invoke(Pointer self, Pointer iid, Pointer out);
    }
    private interface Ref extends StdCallLibrary.StdCallCallback {
        int invoke(Pointer self);
    }
    private interface Completed extends StdCallLibrary.StdCallCallback {
        int invoke(Pointer self, Pointer operation);
    }

    // COM owns callback references independently of the Java capture thread.
    private static final Set<SpotifyLoopback> LIVE = ConcurrentHashMap.newKeySet();
    private final AtomicInteger refs = new AtomicInteger(1);
    private final CountDownLatch ready = new CountDownLatch(1);
    private final Memory table = new Memory(4L * Native.POINTER_SIZE);
    private final Memory handler = new Memory(Native.POINTER_SIZE);
    private final Callback[] callbacks = {
            (Query) this::query, (Ref) self -> refs.incrementAndGet(),
            (Ref) self -> release(), (Completed) this::completed
    };
    private final PointerByReference client = new PointerByReference();
    private RuntimeException failure;

    private int query(Pointer self, Pointer iid, Pointer out) {
        String id = new GUID(iid).toGuidString();
        if (id.equalsIgnoreCase("{00000000-0000-0000-C000-000000000046}") // IUnknown
                || id.equalsIgnoreCase("{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}") // IAgileObject
                || id.equalsIgnoreCase("{41D949AB-9862-444A-80F6-C261334DA5EB}")) {
            out.setPointer(0, self);
            refs.incrementAndGet();
            return 0;
        }
        out.setPointer(0, null);
        return 0x80004002;
    }

    private int release() {
        int remaining = refs.decrementAndGet();
        if (remaining == 0) LIVE.remove(this);
        return remaining;
    }

    private int completed(Pointer self, Pointer operation) {
        try {
            var result = new IntByReference();
            new Com(operation).call(3, result, client); // GetActivateResult, borrowed operation
            check(result.getValue());
        } catch (RuntimeException e) {
            failure = e;
        } finally {
            ready.countDown();
        }
        return 0;
    }

    Com open(int pid) throws InterruptedException {
        if (pid == 0) throw new IllegalArgumentException("Missing Spotify PID");
        for (int i = 0; i < callbacks.length; i++) {
            table.setPointer((long) i * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(callbacks[i]));
        }
        handler.setPointer(0, table);
        LIVE.add(this);
        try (Memory params = new Memory(12); Memory variant = new Memory(24)) {
            params.setInt(0, 1); // AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK
            params.setInt(4, pid);
            params.setInt(8, 0); // INCLUDE_TARGET_PROCESS_TREE
            variant.clear();
            variant.setShort(0, (short) 65); // VT_BLOB
            variant.setInt(8, 12);
            variant.setPointer(8 + Native.POINTER_SIZE, params);
            var operation = new PointerByReference();
            check(Devices.INSTANCE.ActivateAudioInterfaceAsync(new WString("VAD\\Process_Loopback"),
                    new GUID("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"), variant, handler, operation));
            try (Com owned = new Com(operation.getValue())) {
                ready.await();
                if (failure != null) throw failure;
                if (client.getValue() == null) throw new IllegalStateException("No Spotify audio client");
                return new Com(client.getValue());
            }
        } finally {
            release();
        }
    }
}
