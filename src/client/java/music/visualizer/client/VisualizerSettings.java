package music.visualizer.client;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public record VisualizerSettings(double intensity, int rgb, double scale, double height, boolean sync, int distance, ColorMode mode, boolean nowPlaying, boolean autoColor, Effects effects) {
    static final int MAX_INTENSITY = 10;
    private static final com.google.gson.Gson JSON = new com.google.gson.Gson();

    VisualizerSettings(double intensity, int rgb, double scale, double height, boolean sync, int distance,
                       ColorMode mode, boolean nowPlaying, boolean autoColor) {
        this(intensity, rgb, scale, height, sync, distance, mode, nowPlaying, autoColor, current.effects);
    }
    private static final Map<String, Integer> COLORS = Map.of(
            "yellow", 0xFFE600, "cyan", 0x00EFFF, "blue", 0x2870FF, "purple", 0xA040FF,
            "pink", 0xFF3090, "red", 0xFF2020, "orange", 0xFF8000, "green", 0x34FF55,
            "white", 0xFFFFFF, "lime", 0xBFFF00);
    static final VisualizerSettings DEFAULT = new VisualizerSettings(1.7, COLORS.get("yellow"), 1.0, 2.7, true, 96, ColorMode.SOLID, false, false, Effects.DEFAULT);
    private static boolean rightClick = true;
    static boolean rightClick() { return rightClick; }

    private static volatile VisualizerSettings current = DEFAULT;

    public VisualizerSettings {
        if (effects == null) effects = Effects.DEFAULT;
        if (mode == null) mode = ColorMode.SOLID;
        if (distance < 16 || distance > 192) throw new IllegalArgumentException("Distance must be 16 to 192");
        if (!Double.isFinite(scale) || scale < 0.1 || scale > 5)
            throw new IllegalArgumentException("Scale must be between 0.1 and 5");
        if (!Double.isFinite(height) || height < 0 || height > 20)
            throw new IllegalArgumentException("Height must be between 0 and 20");
        if (!Double.isFinite(intensity) || intensity < 0 || intensity > MAX_INTENSITY)
            throw new IllegalArgumentException("Intensity must be between 0 and " + MAX_INTENSITY);
    }

    public static VisualizerSettings current() { return current; }

    public int speakerColor() {
        return 0xFF000000 | (sync ? rgb : DEFAULT.rgb);
    }

    private static final Path TEST_FILE = TestConfig.file("music-visualizer.properties");
    private static Path file() { return TEST_FILE; }

    private static int parseColor(String input) {
        String name = input.toLowerCase(Locale.ROOT);
        if (COLORS.containsKey(name)) return COLORS.get(name);
        if (!name.matches("#?[0-9a-f]{6}"))
            throw new IllegalArgumentException("Use a color name (Tab) or #RRGGBB, e.g. #00EFFF");
        return Integer.parseInt(name.replace("#", ""), 16);
    }

    public static void initialize() {
        Profiles.initialize();
        if (Files.exists(file())) {
            try (var reader = Files.newBufferedReader(file())) {
                Properties p = new Properties();
                p.load(reader);
                rightClick = Boolean.parseBoolean(p.getProperty("rightClick", "true"));
                current = new VisualizerSettings(Double.parseDouble(p.getProperty("intensity", "1.7")),
                        parseColor(p.getProperty("color", "yellow")),
                        Double.parseDouble(p.getProperty("scale", "1.0")),
                        Double.parseDouble(p.getProperty("height", "2.7")),
                        Boolean.parseBoolean(p.getProperty("sync", "true")),
                        Integer.parseInt(p.getProperty("distance", "96")),
                        ColorMode.valueOf(p.getProperty("mode", "SOLID")),
                        Boolean.parseBoolean(p.getProperty("nowPlaying", "false")),
                        Boolean.parseBoolean(p.getProperty("autoColor", "false")),
                        JSON.fromJson(p.getProperty("effects", "null"), Effects.class));
            } catch (IOException | RuntimeException e) {
                System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Cannot read settings", e);
            }
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(Anchors.commands(literal("visualizer"))
                        .executes(c -> show(c.getSource()))
                        .then(literal("gui").executes(c -> {
                            VisualizerScreen.requestOpen();
                            return 1;
                        }))
                        .then(literal("rightclick").then(argument("enabled", BoolArgumentType.bool())
                                .executes(c -> apply(c.getSource(), current, BoolArgumentType.getBool(c, "enabled")))))
                        .then(literal("reset").executes(c -> apply(c.getSource(), DEFAULT, true)))
                        .then(literal("nowplaying").then(argument("enabled", BoolArgumentType.bool())
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, current.scale, current.height, current.sync,
                                        current.distance, current.mode, BoolArgumentType.getBool(c, "enabled"), current.autoColor)))))
                        .then(literal("autocolor").then(argument("enabled", BoolArgumentType.bool())
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, current.scale, current.height, current.sync,
                                        current.distance, current.mode, current.nowPlaying, BoolArgumentType.getBool(c, "enabled"))))))
                        .then(literal("sync").then(argument("enabled", BoolArgumentType.bool())
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, current.scale, current.height,
                                        BoolArgumentType.getBool(c, "enabled"), current.distance, current.mode, current.nowPlaying, current.autoColor)))))
                        .then(literal("distance").then(argument("range", IntegerArgumentType.integer(16, 192))
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, current.scale, current.height,
                                        current.sync, IntegerArgumentType.getInteger(c, "range"), current.mode, current.nowPlaying, current.autoColor)))))
                        .then(literal("intensity").then(argument("value", DoubleArgumentType.doubleArg(0, MAX_INTENSITY))
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        DoubleArgumentType.getDouble(c, "value"), current.rgb, current.scale, current.height, current.sync, current.distance, current.mode, current.nowPlaying, current.autoColor)))))
                        .then(literal("scale").then(argument("factor", DoubleArgumentType.doubleArg(0.1, 5))
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, DoubleArgumentType.getDouble(c, "factor"), current.height, current.sync, current.distance, current.mode, current.nowPlaying, current.autoColor)))))
                        .then(literal("height").then(argument("blocks", DoubleArgumentType.doubleArg(0, 20))
                                .executes(c -> apply(c.getSource(), new VisualizerSettings(
                                        current.intensity, current.rgb, current.scale, DoubleArgumentType.getDouble(c, "blocks"), current.sync, current.distance, current.mode, current.nowPlaying, current.autoColor)))))
                        .then(literal("color").then(argument("color", StringArgumentType.greedyString())
                                .suggests((c, builder) -> {
                                    java.util.stream.Stream.concat(COLORS.keySet().stream(),
                                            java.util.Arrays.stream(ColorMode.values()).map(ColorMode::key)).filter(n -> n.startsWith(builder.getRemainingLowerCase()))
                                            .forEach(builder::suggest);
                                    return builder.buildFuture();
                                })
                                .executes(c -> {
                                    try {
                                        String input = StringArgumentType.getString(c, "color").trim();
                                        ColorMode mode = ColorMode.from(input);
                                        int color = mode == null ? parseColor(input) : current.rgb;
                                        return apply(c.getSource(), new VisualizerSettings(current.intensity, color, current.scale, current.height,
                                                current.sync, current.distance, mode == null ? ColorMode.SOLID : mode, current.nowPlaying, current.autoColor));
                                    } catch (IllegalArgumentException e) {
                                        c.getSource().sendError(Component.literal(e.getMessage()));
                                        return 0;
                                    }
                                })))));
    }

    private static int apply(FabricClientCommandSource source, VisualizerSettings settings) {
        return apply(source, settings, rightClick);
    }

    private static int apply(FabricClientCommandSource source, VisualizerSettings settings, boolean openOnClick) {
        if (!save(settings, openOnClick)) {
            source.sendError(Component.literal("Settings applied for this session only. Could not save " + file()));
        }
        return show(source);
    }

    static boolean save(VisualizerSettings settings, boolean openOnClick) {
        rightClick = openOnClick;
        current = settings;

        Properties p = new Properties();
        p.setProperty("effects", JSON.toJson(settings.effects));
        p.setProperty("rightClick", Boolean.toString(rightClick));
        p.setProperty("intensity", Double.toString(settings.intensity));
        p.setProperty("nowPlaying", Boolean.toString(settings.nowPlaying));
        p.setProperty("autoColor", Boolean.toString(settings.autoColor));
        p.setProperty("sync", Boolean.toString(settings.sync));
        p.setProperty("distance", Integer.toString(settings.distance));
        p.setProperty("scale", Double.toString(settings.scale));
        p.setProperty("height", Double.toString(settings.height));
        p.setProperty("mode", settings.mode.name());
        p.setProperty("color", "%06X".formatted(settings.rgb));
        try (var writer = Files.newBufferedWriter(file())) {
            p.store(writer, "Music Visualizer");
        } catch (IOException e) {
            return false;
        }
        return true;
    }

    private static int show(FabricClientCommandSource source) {
        source.sendFeedback(Component.literal("Visualizer | intensity " + current.intensity
                + " | scale " + current.scale + " | height " + current.height + " | distance " + current.distance + " | sync " + current.sync + " | nowplaying " + current.nowPlaying + " | autocolor " + current.autoColor
                + " | rightclick " + rightClick + " | mode " + current.mode.key() + " | base ")
                .append(Component.literal("#%06X".formatted(current.rgb)).withColor(current.rgb)));
        return 1;
    }
}
