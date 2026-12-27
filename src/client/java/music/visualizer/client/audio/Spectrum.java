package music.visualizer.client.audio;

import java.util.Arrays;

final class Spectrum {
    private static final int FRAMES = SystemAudio.Levels.FRAMES;
    private static final int[] HZ = {25, 70, 120, 175, 240, 320, 420, 540, 690,
            870, 1100, 1380, 1740, 2200, 2800, 3500, 4400, 5500, 6900, 8600, 11000, 14000};
    private final double[][] history = new double[FRAMES][HZ.length - 1];
    private static final int N = 2048;
    private final double[] ring = new double[N], re = new double[N], im = new double[N];
    private final double[] window = new double[N];
    private final int rate;
    private int index, pending;
    private long beat;
    private double compensation = 1;
    private boolean armed = true;
    private double bass, mid, high, baseline, kick, phase;

    Spectrum(int rate) {
        this.rate = rate;
        for (int i = 0; i < N; i++) window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N);
    }

    void push(double sample) {
        ring[index] = sample;
        index = (index + 1) % N;
        if (++pending == N / 4) {
            pending = 0;
            analyze();
        }
    }

    private void analyze() {
        Arrays.fill(im, 0);
        for (int i = 0; i < N; i++) {
            int reversed = Integer.reverse(i) >>> (32 - Integer.numberOfTrailingZeros(N));
            re[reversed] = ring[(index + i) % N] * window[i];
        }
        // Radix-2 FFT, with a Hann window and 75% overlap.
        for (int size = 2; size <= N; size *= 2) {
            double c = Math.cos(-2 * Math.PI / size), s = Math.sin(-2 * Math.PI / size);
            double x = 1, y = 0;
            for (int k = 0; k < size / 2; k++) {
                for (int a = k; a < N; a += size) {
                    int b = a + size / 2;
                    double r = x * re[b] - y * im[b], t = y * re[b] + x * im[b];
                    re[b] = re[a] - r;
                    im[b] = im[a] - t;
                    re[a] += r;
                    im[a] += t;
                }
                double next = x * c - y * s;
                y = x * s + y * c;
                x = next;
            }
        }
        bass = band(30, 180, bass);
        // Emphasize attacks above the recent bass level, even on compressed tracks.
        double dt = (N / 4.0) / rate;
        baseline += (bass - baseline) * (1 - Math.exp(-dt / 0.32));
        kick = Math.max(kick * Math.exp(-dt / 0.095), Math.max(0, bass - baseline - 0.015));
        if (kick < 0.035) armed = true;
        if (armed && kick > 0.095 && bass > 0.24 && (beat == 0 || System.nanoTime() - beat > 240_000_000L)) {
            beat = System.nanoTime();
            armed = false;
        }
        mid = band(180, 2500, mid);
        high = band(2500, 14000, high);
        // Slow gain recovery keeps the envelope of each kick intact.
        double peak = Math.max(bass, Math.max(mid, high));
        double target = peak < 0.012 ? 1 : Math.clamp(0.55 / peak, 1, 6);
        compensation += (target - compensation) * (1 - Math.exp(-dt / (target < compensation ? 0.10 : 0.85)));
        // Integrate motion at audio rate so it stops in silence and is independent of FPS.
        phase += dt * (2.1 * mid + 1.4 * high + 1.1 * bass + 4 * kick);
        // Keep previous FFT slices immutable for the delayed strands.
        System.arraycopy(history, 0, history, 1, FRAMES - 1);
        double[] next = new double[HZ.length - 1];
        for (int i = 0; i < next.length; i++) {
            next[i] = band(HZ[i], HZ[i + 1], history[1][i]);
        }
        history[0] = next;
    }

    private double band(int low, int highHz, double old) {
        double energy = 0;
        for (int i = Math.ceilDiv(low * N, rate); i < N / 2 && i * rate < highHz * N; i++)
            energy += re[i] * re[i] + im[i] * im[i];
        double target = Math.clamp(Math.log10(1 + 400 * Math.sqrt(energy) / N) / 1.4, 0, 1);
        return old + (target - old) * (target > old ? 0.72 : 0.15);
    }

    SystemAudio.Levels levels() {
        double[] wave = new double[256];
        for (int i = 0; i < wave.length; i++) {
            for (int j = 0; j < 4; j++) wave[i] += ring[(index + N - 1024 + i * 4 + j) % N] * 0.25;
        }
        return new SystemAudio.Levels(Math.min(1, 0.65 * bass + 2.8 * kick), mid, high, phase, history.clone(), wave, beat, compensation, 1);
    }
}
