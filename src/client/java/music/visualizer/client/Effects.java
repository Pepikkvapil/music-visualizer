package music.visualizer.client;

public record Effects(Style style, Title title, Facing facing, boolean progress, boolean bloom,
                      boolean shockwaves, boolean dust, boolean rainbow, Details details) {
    public enum Style { NCS, WAVEFORM, SPECTRUM, DOUBLE_RING }
    public enum Title { ABOVE, CENTER, BELOW, LEFT, RIGHT }
    public enum Facing { CAMERA, NORTH, EAST, SOUTH, WEST }
    public static final Effects DEFAULT = new Effects(Style.NCS, Title.ABOVE, Facing.CAMERA,
            false, false, false, false, false, Details.DEFAULT);
    public Effects {
        if (details == null) details = Details.DEFAULT;
        if (style == null || title == null || facing == null) throw new IllegalArgumentException("Invalid effects");
    }
}
