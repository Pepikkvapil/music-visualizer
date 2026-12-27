package music.visualizer.client;

import net.minecraft.client.Minecraft;
import music.visualizer.client.audio.SpotifyMedia;
import music.visualizer.client.audio.SystemAudio;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

import net.minecraft.core.BlockPos;
import net.minecraft.client.gui.components.EditBox;
import java.util.Locale;
import java.util.EnumSet;
import static music.visualizer.client.Details.Option.*;
import music.visualizer.client.render.CircleRenderer;
import java.util.function.DoubleConsumer;

final class VisualizerScreen extends Screen {
    private static boolean pending;
    private static BlockPos target;
    private final BlockPos pos;
    private final String world;
    private boolean local, inherit;
    private int page;
    private Effects.Style style;
    private Effects.Title titlePosition;
    private Effects.Facing facing;
    private boolean progress, bloom, shockwaves, dust, rainbow;
    private String presetName = "", notice = "";
    private double intensity, scale, heightAbove;
    private int rgb, distance;
    private boolean sync, nowPlaying, autoColor, rightClick;
    private ColorMode mode;
    private int left, top;
    private boolean saveFailed;
    private AbstractSliderButton activeSlider;
    private static VisualizerSettings clipboard;
    private final EnumSet<Details.Option> options = EnumSet.noneOf(Details.Option.class);
    private int delay, ring, dots, glow;
    private static final String[] PAGES = {"Main", "Effects", "Motion", "Playback", "Presets", "Lighting"};

    static void initialize() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!level.isClientSide() || hand != InteractionHand.MAIN_HAND || !VisualizerSettings.rightClick()
                    || player.isSpectator() || player.isSecondaryUseActive()
                    || Anchors.hidden() || !Profiles.anchors(Profiles.world(Minecraft.getInstance())).contains(hit.getBlockPos().asLong())) {
                return InteractionResult.PASS;
            }
            requestOpen(hit.getBlockPos());
            // Consume locally without sending a block-use packet or using the held item.
            return InteractionResult.FAIL;
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!pending) return;
            pending = false;
            if (client.level != null && client.player != null && client.gui.screen() == null)
                client.gui.setScreen(new VisualizerScreen());
        });
    }

    static void requestOpen() { requestOpen(null); }
    static void requestOpen(BlockPos pos) { target = pos == null ? null : pos.immutable(); pending = true; }

    private VisualizerScreen() {
        super(Component.literal("Music Visualizer"));
        pos = target;
        world = Profiles.world(minecraft);
        local = pos != null && Profiles.override(world, pos) != null;
        reload();
    }

    private void reload() {
        var override = local ? Profiles.override(world, pos) : null;
        load(override == null ? VisualizerSettings.current() : override, VisualizerSettings.rightClick());
    }

    private void load(VisualizerSettings s, boolean click) {
        Effects e = s.effects();
        var details = e.details();
        options.clear();
        options.addAll(details.options());
        delay = details.delay();
        ring = details.ring();
        dots = details.dots();
        glow = details.glow();
        style = e.style();
        titlePosition = e.title();
        facing = e.facing();
        progress = e.progress();
        bloom = e.bloom();
        shockwaves = e.shockwaves();
        dust = e.dust();
        rainbow = e.rainbow();
        intensity = s.intensity();
        scale = s.scale();
        heightAbove = s.height();
        rgb = s.rgb();
        distance = s.distance();
        mode = s.mode();
        sync = s.sync();
        nowPlaying = s.nowPlaying();
        autoColor = s.autoColor();
        rightClick = click;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        CircleRenderer.preview(local ? pos : null, options.contains(PREVIEW) && !inherit ? draft() : null);
    }

    @Override public void removed() {
        CircleRenderer.preview(null, null);
        super.removed();
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics) {
        if (!options.contains(PREVIEW)) super.extractBackground(graphics);
    }

    private void page(int offset) {
        page = Math.floorMod(page + offset, PAGES.length);
        notice = "";
        rebuildWidgets();
    }

    @Override protected void init() {
        activeSlider = null;
        left = options.contains(PREVIEW) ? 10 : (width - 288) / 2;
        top = (height - 218) / 2;
        button(114, 0, 91, local ? "This anchor" : "Global", b -> {
            if (pos == null) { notice = "Right-click an anchor to edit just that block."; return; }
            inherit = false;
            local = !local;
            reload();
            notice = "";
            rebuildWidgets();
        });
        button(209, 0, 22, "<", b -> page(-1));
        button(235, 0, 53, "Next >", b -> page(1));
        switch (page) {
            case 0 -> mainControls();
            case 1 -> effectsControls();
            case 2 -> motionControls();
            case 3 -> playbackControls();
            case 4 -> presetControls();
            case 5 -> {
                option(0, 29, "Water reflections", REFLECTIONS);
                option(146, 29, "Light spill", SPILL);
                option(0, 54, "Glass reflections", GLASS);
                slider(0, 121, 288, "Glow %", glow, 0, 100, 1, n -> glow = (int) n);
            }
        }
        footer();
    }

    private void mainControls() {
        slider(0, 29, 142, "Intensity", intensity, 0, VisualizerSettings.MAX_INTENSITY, 0.1, n -> intensity = n);
        slider(146, 29, 142, "Scale", scale, 0.1, 5, 0.1, n -> scale = n);
        slider(0, 52, 142, "Height", heightAbove, 0, 20, 0.1, n -> heightAbove = n);
        slider(146, 52, 142, "Distance", distance, 16, 192, 1, n -> distance = (int) n);
        button(0, 78, 142, modeLabel(), b -> {
            ColorMode[] modes = ColorMode.values();
            mode = modes[(mode.ordinal() + 1) % modes.length];
            b.setMessage(Component.literal(modeLabel()));
        });
        for (int i = 0; i < 3; i++) {
            int shift = 16 - 8 * i;
            slider(i * 98, 101, 92, "RGB".substring(i, i + 1), rgb >> shift & 255,
                    0, 255, 1, n -> rgb = (rgb & ~(255 << shift)) | ((int) n << shift));
        }
        toggle(0, 128, "Now playing", nowPlaying, v -> nowPlaying = v);
        toggle(146, 128, "Album color", autoColor, v -> autoColor = v);
        toggle(0, 151, "Sync speaker", sync, v -> sync = v);
        if (!local) toggle(146, 151, "Right-click GUI", rightClick, v -> rightClick = v);
        else button(146, 151, 142, "Use global settings", b -> {
            inherit = !inherit;
            b.setMessage(Component.literal(inherit ? "Keep override" : "Use global settings"));
            notice = inherit ? "Save to remove this block's override." : "";
        });
    }

    private VisualizerSettings draft() {
        return new VisualizerSettings(intensity, rgb, scale, heightAbove, sync, distance, mode,
                nowPlaying, autoColor, new Effects(style, titlePosition, facing, progress, bloom, shockwaves, dust, rainbow,
                        new Details(options, delay, ring, dots, glow)));
    }

    private static String pretty(Enum<?> option) {
        return option.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private void effectsControls() {
        button(0, 29, 142, "Style: " + pretty(style), b -> {
            var list = Effects.Style.values();
            style = list[(style.ordinal() + 1) % list.length];
            b.setMessage(Component.literal("Style: " + pretty(style)));
        });
        button(146, 29, 142, "Facing: " + pretty(facing), b -> {
            var list = Effects.Facing.values();
            facing = list[(facing.ordinal() + 1) % list.length];
            b.setMessage(Component.literal("Facing: " + pretty(facing)));
        });
        toggle(0, 55, "Now playing", nowPlaying, v -> nowPlaying = v);
        button(146, 55, 142, "Title: " + pretty(titlePosition), b -> {
            var list = Effects.Title.values();
            titlePosition = list[(titlePosition.ordinal() + 1) % list.length];
            b.setMessage(Component.literal("Title: " + pretty(titlePosition)));
        });
        toggle(0, 81, "Progress ring", progress, v -> progress = v);
        toggle(146, 81, "Bloom", bloom, v -> bloom = v);
        toggle(0, 107, "Shockwaves", shockwaves, v -> shockwaves = v);
        toggle(146, 107, "Dust", dust, v -> dust = v);
        toggle(0, 133, "Rainbow", rainbow, v -> rainbow = v);
        toggle(146, 133, "Album color", autoColor, v -> autoColor = v);
    }

    private void option(int x, int y, String name, Details.Option key) {
        toggle(x, y, name, options.contains(key), enabled -> {
            if (enabled) options.add(key); else options.remove(key);
            if (key == PREVIEW) rebuildWidgets();
        });
    }

    private void motionControls() {
        option(0, 27, "Blend album colors", BLEND);
        option(146, 27, "Song transition", TRANSITION);
        option(0, 51, "Idle breathing", BREATH);
        option(146, 51, "Distance fade", FADE);
        option(0, 75, "Daylight brightness", ADAPTIVE);
        option(146, 75, "Progress dot", MARKER);
        slider(0, 101, 142, "Ring %", ring, 0, 100, 1, n -> ring = (int) n);
        slider(146, 101, 142, "Dots %", dots, 0, 100, 1, n -> dots = (int) n);
        slider(0, 126, 142, "Glow %", glow, 0, 100, 1, n -> glow = (int) n);
        option(146, 126, "Live preview", PREVIEW);
        option(0, 149, "Speaker skin", SPEAKER);
    }

    private void playbackControls() {
        option(0, 29, "Cover art", ART);
        option(146, 29, "Elapsed time", TIME);
        option(0, 54, "Scroll title", SCROLL);
        option(146, 54, "Auto sensitivity", AUTO_GAIN);
        option(0, 79, "Hide on pause", HIDE);
        slider(146, 79, 142, "Delay (s)", delay, 1, 120, 1, n -> delay = (int) n);
        option(0, 104, "Performance", PERFORMANCE);
        option(146, 104, "Live preview", PREVIEW);
        toggle(0, 129, "Now playing", nowPlaying, v -> nowPlaying = v);
        toggle(146, 129, "Progress ring", progress, v -> progress = v);
    }

    private void presetControls() {
        button(0, 141, 142, "Copy settings", b -> {
            clipboard = draft();
            notice = "Copied. Paste on another speaker.";
        });
        button(146, 141, 142, "Paste settings", b -> {
            if (clipboard == null) { notice = "Copy settings first."; return; }
            if (pos != null) local = true;
            inherit = false;
            load(clipboard, rightClick);
            notice = "Pasted. Save to apply.";
            rebuildWidgets();
        });
        EditBox name = new EditBox(font, left + 2, top + 50, 284, 20, Component.literal("Preset name"));
        name.setMaxLength(32);
        name.setValue(presetName);
        name.setResponder(value -> presetName = value);
        addRenderableWidget(name);
        button(0, 78, 142, "Browse presets", b -> {
            var names = Profiles.names();
            if (names.isEmpty()) { notice = "No saved presets yet."; return; }
            name.setValue(names.get((names.indexOf(presetName) + 1) % names.size()));
            notice = "";
        });
        button(146, 78, 142, "Load into editor", b -> {
            var preset = Profiles.preset(presetName.strip());
            if (preset == null) { notice = "Select a saved preset first."; return; }
            inherit = false;
            load(preset, rightClick);
            page = 0;
            notice = "Preset loaded. Save to apply.";
            rebuildWidgets();
        });
        button(0, 105, 288, "Save / replace named preset", b -> {
            if (presetName.isBlank()) { notice = "Enter a preset name."; return; }
            notice = Profiles.preset(presetName.strip(), draft()) ? "Preset saved." : "Could not save preset.";
        });
    }

    private void footer() {
        button(0, 195, 86, "Defaults", b -> {
            inherit = false;
            load(VisualizerSettings.DEFAULT, true);
            rebuildWidgets();
        });
        button(90, 195, 86, "Cancel", b -> onClose());
        button(180, 195, 108, "Save", b -> {
            saveFailed = local ? !Profiles.block(world, pos, inherit ? null : draft()) : !VisualizerSettings.save(draft(), rightClick);
            if (!saveFailed) onClose();
        });
    }

    private String modeLabel() { return "Color mode: " + mode.key(); }

    private void button(int x, int y, int w, String text, Button.OnPress press) {
        addRenderableWidget(Button.builder(Component.literal(text), press)
                .bounds(left + x, top + y, w, 20).build());
    }

    private void toggle(int x, int y, String name, boolean initial, java.util.function.Consumer<Boolean> setter) {
        button(x, y, 142, name + (initial ? ": ON" : ": OFF"), new Button.OnPress() {
            private boolean enabled = initial;
            @Override public void onPress(Button button) {
                enabled = !enabled;
                setter.accept(enabled);
                button.setMessage(Component.literal(name + (enabled ? ": ON" : ": OFF")));
            }
        });
    }

    private void slider(int x, int y, int w, String name, double start, double min, double max,
                        double step, DoubleConsumer setter) {
        var slider = new AbstractSliderButton(left + x, top + y, w, 20, Component.empty(),
                (start - min) / (max - min)) {
            @Override public void onClick(net.minecraft.client.input.MouseButtonEvent event, boolean twice) {
                super.onClick(event, twice);
                if (options.contains(PREVIEW)) activeSlider = this;
            }
            @Override public void onRelease(net.minecraft.client.input.MouseButtonEvent event) {
                super.onRelease(event);
                activeSlider = null;
            }
            private double number() { return Math.round((min + value * (max - min)) / step) * step; }
            @Override protected void updateMessage() {
                String text = step == 1 ? Integer.toString((int) number()) : String.format(Locale.ROOT, "%.1f", number());
                setMessage(Component.literal(name + ": " + text));
            }
            @Override protected void applyValue() { setter.accept(number()); }
        };
        slider.updateMessage();
        addRenderableWidget(slider);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        if (activeSlider != null && isDragging()) {
            activeSlider.extractRenderState(g);
            return;
        }
        var track = SpotifyMedia.current();
        boolean cover = autoColor && track != null && track.color() >= 0;
        int preview = cover ? track.color() : mode.color(rgb, System.nanoTime() * 1e-9, SystemAudio.levels().bass());
        g.fill(left - 8, top - 7, left + 296, top + 223, 0xEB10121B);
        g.fill(left - 8, top - 7, left + 296, top - 5, 0xFF000000 | preview);
        g.text(font, PAGES[page] + "  " + (page + 1) + "/" + PAGES.length, left, top + 7, 0xFFFFFFFF);
        if (page == 0) {
            g.fill(left + 147, top + 79, left + 188, top + 97, 0xFF000000 | preview);
            g.text(font, "Base #%06X".formatted(rgb), left + 196, top + 84, 0xFFFFFFFF);
        } else if (page == 4) {
            g.text(font, "Preset name", left, top + 33, 0xFFFFFFFF);
        } else if (page == 5) {
            g.text(font, "Use still water or a full glass block wall.", left, top + 84, 0xFFDDDDDD);
            g.text(font, "Glow also controls the light on nearby blocks.", left, top + 100, 0xFFDDDDDD);
        }
        String note = !rightClick ? "Reopen with /visualizer gui" :
                autoColor ? "Album colors override the mode when available." : "Shift + right-click to bypass this menu";
        if (page == 1) note = "Camera follows you. Directions lock rotation.";
        if (page == 2) note = "Blend needs album color. Dot needs progress ring.";
        if (page == 3) note = "Cover, time and scrolling need Now playing.";
        if (page == 4) note = "Copy and paste stay in this session.";
        if (page == 5) note = "Experimental effects are visible only to you.";
        if (!notice.isEmpty()) note = notice;
        if (inherit) note = "Save to remove this block\u0027s override.";
        if (saveFailed) note = "Could not save to disk.";
        g.centeredText(font, note, left + 144, top + 178, saveFailed ? 0xFFFF9189 : 0xFFBDC6D8);
        super.extractRenderState(g);
    }
}
