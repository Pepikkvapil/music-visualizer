package music.visualizer.client;

import java.util.Set;

public record Details(Set<Option> options, int delay, int ring, int dots, int glow) {
    public enum Option {
        BLEND, BREATH, TRANSITION, FADE, ADAPTIVE, MARKER, ART, TIME, SCROLL,
        AUTO_GAIN, PREVIEW, HIDE, PERFORMANCE, SPEAKER, REFLECTIONS, SPILL, GLASS
    }
    public static final Details DEFAULT = new Details(Set.of(), 10, 100, 100, 100);

    public Details {
        options = options == null ? Set.of() : Set.copyOf(options);
        delay = Math.clamp(delay, 1, 120);
        ring = Math.clamp(ring, 0, 100);
        dots = Math.clamp(dots, 0, 100);
        glow = Math.clamp(glow, 0, 100);
    }

    public boolean has(Option option) { return options.contains(option); }
    public boolean needsPlayback() {
        return has(Option.BREATH) || has(Option.TRANSITION) || has(Option.HIDE);
    }
}
