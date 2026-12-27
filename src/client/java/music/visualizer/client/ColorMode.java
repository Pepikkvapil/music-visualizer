package music.visualizer.client;

import java.awt.Color;
import java.util.Locale;

public enum ColorMode {
    SOLID, FLASH, PULSE, RGB, FADE;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    static ColorMode from(String input) {
        for (ColorMode mode : values()) if (mode.name().equalsIgnoreCase(input)) return mode;
        return null;
    }

    public int color(int base, double seconds, double bass) {
        return switch (this) {
            case SOLID -> base;
            case FLASH -> {
                // Short bright accents on strong bass attacks, without black frames.
                double hit = Math.clamp((bass - 0.65) / 0.35, 0, 1);
                yield mix(base, 0xFFFFFF, 0.72 * hit * hit);
            }
            case PULSE -> mix(base, 0, 0.30 * (1 - Math.cos(seconds * Math.PI)));
            case RGB -> switch (Math.floorMod((long) Math.floor(seconds), 3)) {
                case 0 -> 0xFF0000;
                case 1 -> 0x00FF00;
                default -> 0x0000FF;
            };
            case FADE -> Color.HSBtoRGB((float) ((seconds % 10) / 10), 1, 1) & 0xFFFFFF;
        };
    }

    private static int mix(int base, int target, double amount) {
        int result = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int channel = (base >> shift) & 255;
            int end = (target >> shift) & 255;
            result |= (int) Math.round(channel + (end - channel) * amount) << shift;
        }
        return result;
    }
}
