package music.visualizer.client.audio;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;

public final class SpotifyMedia {
    public record Track(String title, String artist, int color, long position, long duration, long sampledAt, String image, String key) {
        public long elapsed() {
            return Math.clamp(position + (System.nanoTime() - sampledAt) / 1_000_000L, 0L, Math.max(0L, duration));
        }
        public double progress() {
            if (duration <= 0) return -1;
            return (double) elapsed() / duration;
        }
    }
    private static volatile Track current;
    private static volatile long pausedSince;
    public static double pausedSeconds() {
        long start = pausedSince;
        return start == 0 ? 0 : (System.nanoTime() - start) * 1e-9;
    }
    private static volatile boolean artwork;
    private static volatile Thread worker;
    private static volatile Process helper;
    private static long retryAfter;

    public static Track current() { return current; }

    public static synchronized void update(boolean enabled, boolean wantArtwork) {
        artwork = wantArtwork;
        if (!enabled) {
            pausedSince = 0;
            current = null;
            if (worker != null) {
                worker.interrupt();
                worker = null;
            }
            if (helper != null) helper.destroy();
            return;
        }
        if (worker != null || System.nanoTime() < retryAfter || System.getenv("SystemRoot") == null) return;
        worker = Thread.ofPlatform().daemon().name("Spotify metadata").unstarted(SpotifyMedia::poll);
        worker.start();
    }

    private static void poll() {
        Process process = null;
        try (var resource = SpotifyMedia.class.getResourceAsStream("/spotify-media.ps1")) {
            if (resource == null) throw new IOException("Missing media helper");
            String script = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            String executable = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell",
                    "v1.0", "powershell.exe").toString();
            process = new ProcessBuilder(executable, "-NoProfile", "-NonInteractive", "-WindowStyle",
                    "Hidden", "-Command", script).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            synchronized (SpotifyMedia.class) {
                if (worker != Thread.currentThread()) return;
                helper = process;
            }
            var input = process.inputReader(StandardCharsets.US_ASCII);
            var output = process.outputWriter(StandardCharsets.US_ASCII);
            Track prior = null;
            while (worker == Thread.currentThread()) {
                output.write(artwork ? "cover\n" : "text\n");
                output.flush();
                String line = input.readLine();
                if (line == null) throw new IOException("Windows media helper exited");
                prior = parse(line, prior);
                synchronized (SpotifyMedia.class) {
                    if (worker != Thread.currentThread()) return;
                    if ("paused".equals(line)) {
                        if (pausedSince == 0) pausedSince = System.nanoTime();
                    } else pausedSince = 0;
                    current = prior;
                }
                Thread.sleep(1000);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            if (worker == Thread.currentThread())
                System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Spotify metadata unavailable", e);
        } finally {
            if (process != null) process.destroy();
            synchronized (SpotifyMedia.class) {
                if (helper == process) helper = null;
                if (worker == Thread.currentThread()) {
                    current = null;
                    worker = null;
                    pausedSince = 0;
                    retryAfter = System.nanoTime() + 30_000_000_000L;
                }
            }
        }
    }

    static Track parse(String line, Track prior) {
        if (line.isEmpty()) return null;
        String[] parts = line.split(":", -1);
        if (parts.length != 6) return null;
        String image = null;
        int color = -1;
        if (parts[3].equals("=") && prior != null) { color = prior.color(); image = prior.image(); }
        else if (!parts[3].isEmpty()) {
            try (var data = new MemoryCacheImageInputStream(new ByteArrayInputStream(
                    Base64.getDecoder().decode(parts[3])))) {
                var readers = ImageIO.getImageReaders(data);
                if (readers.hasNext()) {
                    var reader = readers.next();
                    try {
                        reader.setInput(data);
                        var params = reader.getDefaultReadParam();
                        int step = Math.max(1, Math.max(reader.getWidth(0), reader.getHeight(0)) / 96);
                        params.setSourceSubsampling(step, step, 0, 0);
                        var thumbnail = reader.read(0, params);
                        color = dominant(thumbnail);
                        var bytes = new java.io.ByteArrayOutputStream();
                        try (var output = new javax.imageio.stream.MemoryCacheImageOutputStream(bytes)) {
                            if (ImageIO.write(thumbnail, "png", output)) {
                                output.flush();
                                image = Base64.getEncoder().encodeToString(bytes.toByteArray());
                            }
                        }
                    } finally {
                        reader.dispose();
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Keep the title available even if a cover cannot be decoded.
            }
        }
        return new Track(text(parts[0]), text(parts[1]), color, Long.parseLong(parts[4]),
                Long.parseLong(parts[5]), System.nanoTime(), image, parts[0] + ":" + parts[1] + ":" + parts[2]);
    }

    private static String text(String encoded) {
        return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8)
                .replaceAll("[\\p{Cntrl}\u00a7]", " ").strip();
    }

    static int dominant(BufferedImage image) {
        // Prefer a common vivid hue over black borders or white lettering.
        double[] weights = new double[36];
        float[] hsv = new float[3];
        int best = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                if ((rgb >>> 24) < 128) continue;
                Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, hsv);
                if (hsv[1] < 0.18 || hsv[2] < 0.15) continue;
                int bin = Math.round(hsv[0] * weights.length) % weights.length;
                weights[bin] += hsv[1] * hsv[1] * hsv[2];
                if (weights[bin] > weights[best]) best = bin;
            }
        }
        return weights[best] == 0 ? -1 : Color.HSBtoRGB(best / 36f, 0.92f, 1) & 0xFFFFFF;
    }
}
