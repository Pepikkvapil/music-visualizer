package music.visualizer.client.audio;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

public final class SystemAudio {
    // Each published snapshot owns its history. The render thread only reads it.
    public static final class Levels {
        public static final int FRAMES = 16;
        private final double bass, mid, high, phase;
        private final double[][] history;
        private final double gain;
        private final double[] wave;
        private final long beat;

        public double wave(int index) { return Math.tanh(wave[index] * gain * 4); }
        public long beatTime() { return beat; }
        public double beatAge() { return beat == 0 ? 10 : (System.nanoTime() - beat) * 1e-9; }

        private final double compensation;
        public double compensation() { return compensation; }

        Levels(double bass, double mid, double high, double phase, double[][] history, double[] wave,
               long beat, double compensation, double gain) {
            this.compensation = compensation;
            this.wave = wave;
            this.beat = beat;
            this.gain = gain;
            this.bass = bass;
            this.mid = mid;
            this.high = high;
            this.phase = phase;
            this.history = history;
        }

        // Keep loud peaks distinct instead of clipping the whole spectrum at high gain.
        private static double amplify(double value, double gain) {
            return gain <= 1 ? value * gain : gain * value / (1 + (gain - 1) * value);
        }

        public Levels scaled(double gain) {
            if (gain == 1) return this;
            return new Levels(amplify(bass, gain), amplify(mid, gain), amplify(high, gain), phase, history, wave, beat, compensation, gain);
        }

        // Above 5, boost quiet signals without increasing the maximum ring excursion.
        public double movement() { return Math.sqrt(Math.min(5, gain)); }

        public double phase() { return phase; }
        public double bass() { return bass; }
        public double mid() { return mid; }
        public double high() { return high; }

        public double sample(double position, int age) {
            double[] bands = history[age];
            double index = Math.clamp(position, 0, 1) * (bands.length - 1);
            int i = Math.min((int) index, bands.length - 2);
            double f = index - i;
            return amplify(bands[i] + (bands[i + 1] - bands[i]) * f * f * (3 - 2 * f), gain);
        }
    }
    private static final Levels SILENCE = new Levels(0, 0, 0, 0, new double[Levels.FRAMES][2], new double[256], 0, 1, 1);
    private static volatile Levels levels = SILENCE;
    private static volatile boolean active;
    private static Thread worker;
    private static long retryAfter;

    public static Levels levels() {
        return levels;
    }

    public static synchronized void enable(boolean requested) {
        active = requested && Platform.isWindows();
        if (!active || (worker != null && worker.isAlive()) || System.nanoTime() < retryAfter) return;
        worker = Thread.ofPlatform().daemon().name("Visualizer WASAPI").start(() -> {
            try {
                capture();
            } catch (RuntimeException | LinkageError e) {
                System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Spotify process capture unavailable", e);
                synchronized (SystemAudio.class) {
                    retryAfter = System.nanoTime() + 10_000_000_000L;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                levels = SILENCE;
            }
        });
    }

    static void check(int result) {
        if (result < 0) throw new IllegalStateException("WASAPI HRESULT 0x" + Integer.toHexString(result));
    }

    // COM vtable slots include IUnknown (0..2). All calls stay on the capture thread.
    record Com(Pointer ptr) implements AutoCloseable {
        int call(int slot, Object... args) {
            Object[] params = new Object[args.length + 1];
            params[0] = ptr;
            System.arraycopy(args, 0, params, 1, args.length);
            Pointer method = ptr.getPointer(0).getPointer((long) slot * Native.POINTER_SIZE);
            int result = Function.getFunction(method, Function.ALT_CONVENTION).invokeInt(params);
            check(result);
            return result;
        }

        public void close() { call(2); }
    }

    private static void capture() throws InterruptedException {
        Ole32 ole = Ole32.INSTANCE;
        check(ole.CoInitializeEx(null, 0).intValue());
        try {
            while (active) {
                int pid = SpotifyLoopback.findRoot();
                if (pid == 0) {
                    Thread.sleep(1000);
                    continue;
                }
                try (Com audio = new SpotifyLoopback().open(pid)) {
                    captureSpotify(audio, pid);
                } finally {
                    levels = SILENCE;
                }
            }
        } finally {
            ole.CoUninitialize();
        }
    }

    private static void captureSpotify(Com audio, int pid) throws InterruptedException {
        // Process loopback has no physical endpoint mix format. Use stereo PCM16.
        int rate = 44100;
        try (Memory format = new Memory(18)) {
            format.clear();
            format.setShort(0, (short) 1);
            format.setShort(2, (short) 2);
            format.setInt(4, rate);
            format.setInt(8, rate * 4);
            format.setShort(12, (short) 4);
            format.setShort(14, (short) 16);
            audio.call(3, 0, 0x20000, 1_000_000L, 0L, format, null);
        }
        var out = new PointerByReference();
        audio.call(14, new GUID("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}"), out);
        try (Com stream = new Com(out.getValue())) {
            audio.call(10);
            try {
                read(stream, rate, pid);
            } finally {
                audio.call(11);
            }
        }
    }

    private static void read(Com stream, int rate, int pid) throws InterruptedException {
        Spectrum spectrum = new Spectrum(rate);
        PointerByReference data = new PointerByReference();
        IntByReference count = new IntByReference(), flags = new IntByReference();
        long last = System.nanoTime();
        long nextCheck = last + 1_000_000_000L;
        while (active) {
            if (System.nanoTime() >= nextCheck) {
                if (SpotifyLoopback.findRoot() != pid) return;
                nextCheck = System.nanoTime() + 1_000_000_000L;
            }
            stream.call(5, count); // GetNextPacketSize
            if (count.getValue() == 0) {
                if (System.nanoTime() - last > 50_000_000L) {
                    for (int i = 0; i < rate / 100; i++) spectrum.push(0);
                    levels = spectrum.levels();
                }
                Thread.sleep(10);
                continue;
            }
            stream.call(3, data, count, flags, null, null); // GetBuffer
            int frames = count.getValue();
            if (frames == 0) continue;
            try {
                Pointer pcm = data.getValue();
                boolean silent = (flags.getValue() & 2) != 0;
                for (int i = 0; i < frames; i++) {
                    long offset = 4L * i;
                    int sum = silent ? 0 : pcm.getShort(offset) + pcm.getShort(offset + 2);
                    // Ignore PCM rounding noise while Spotify is paused.
                    spectrum.push(Math.abs(sum) <= 4 ? 0 : sum / 65536.0);
                }
                levels = spectrum.levels();
                last = System.nanoTime();
            } finally {
                stream.call(4, frames); // ReleaseBuffer
            }
        }
    }
}
