package music.visualizer.client.render;

import music.visualizer.client.audio.SpotifyMedia;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.Base64TextureProvider2d;
import net.minecraft.resources.Identifier;

final class Playback {
    static final Identifier COVER = Identifier.fromNamespaceAndPath("music-visualizer", "spotify/cover");
    private static String key, texture;
    private static int from = -1, to = -1;
    private static double changed = Double.NEGATIVE_INFINITY, blendStart, started;

    static void update(SpotifyMedia.Track track, double now, boolean showArt) {
        String image = track != null && showArt ? track.image() : null;
        if (!java.util.Objects.equals(image, texture)) {
            var manager = Minecraft.getInstance().getTextureManager();
            if (image == null) manager.release(COVER);
            else manager.registerProvider(COVER, new Base64TextureProvider2d(image));
            texture = image;
        }
        if (track == null) {
            if (SpotifyMedia.pausedSeconds() == 0) {
                key = null;
                from = to = -1;
            }
            return;
        }
        if (!track.key().equals(key)) {
            if (key != null) changed = now;
            key = track.key();
            started = now;
        }
        if (track.color() != to) {
            from = to == -1 ? track.color() : blended(now);
            to = track.color();
            blendStart = now;
        }
    }

    static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    static int blended(double now) {
        double t = smooth((now - blendStart) / 1.6);
        int color = 0;
        for (int shift = 0; shift < 24; shift += 8)
            color |= (int) Math.round((from >> shift & 255) * (1 - t) + (to >> shift & 255) * t) << shift;
        return color;
    }

    static double transition(double now) {
        double t = (now - changed) / 0.65;
        return t >= 1 ? 1 : 0.25 + 0.75 * smooth(Math.abs(2 * t - 1));
    }

    static String scroll(String text, int limit, double now, java.util.function.ToIntFunction<String> width) {
        if (width.applyAsInt(text) <= limit) return text;
        String loop = text + "     " + text;
        int period = text.codePointCount(0, text.length()) + 5;
        int start = (int) (Math.max(0, now - started) * 4) % period;
        int index = loop.offsetByCodePoints(0, start);
        int end = index;
        while (end < loop.length()) {
            int next = loop.offsetByCodePoints(end, 1);
            if (width.applyAsInt(loop.substring(index, next)) > limit) break;
            end = next;
        }
        return loop.substring(index, end);
    }

    static String clock(long millis) {
        return String.format(java.util.Locale.ROOT, "%d:%02d",
                millis / 60000, millis / 1000 % 60);
    }
}
