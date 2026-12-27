package music.visualizer.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.RenderPassLayouts;
import java.util.Optional;
import java.util.OptionalDouble;
import music.visualizer.client.Anchors;
import net.minecraft.world.phys.AABB;
import music.visualizer.client.audio.SystemAudio;
import music.visualizer.client.audio.SpotifyMedia;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import music.visualizer.client.VisualizerSettings;
import music.visualizer.client.ColorMode;
import music.visualizer.client.Effects;
import music.visualizer.client.Details;
import static music.visualizer.client.Details.Option.*;
import music.visualizer.client.Profiles;
import org.joml.Quaternionf;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public final class CircleRenderer {
    // Classic transparency needs a late draw, after clouds and water have blended.
    private record LateDraw(PreparedRenderType type, StagedVertexBuffer.Draw draw, boolean bloom, boolean oit) {}
    private static final List<LateDraw> pending = new ArrayList<>();
    private static StagedVertexBuffer vertices;

    private static void stage(PoseStack stack, RenderType type, SubmitNodeCollector.CustomGeometryRenderer geometry, boolean bloom, boolean oit) {
        stage(stack, type, geometry, bloom, oit, false);
    }

    static void stage(PoseStack stack, RenderType type, SubmitNodeCollector.CustomGeometryRenderer geometry, boolean bloom, boolean oit, boolean additive) {
        stage(stack,type,geometry,bloom,oit,additive,false);
    }

    static void stage(PoseStack stack, RenderType type, SubmitNodeCollector.CustomGeometryRenderer geometry,
                      boolean bloom, boolean oit, boolean additive, boolean panel) {
        if (vertices == null) vertices = new StagedVertexBuffer(() -> "Music visualizer", 256 * 1024);
        var format = panel ? com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX_COLOR : type.format();
        var draw = vertices.appendDraw(format, type.primitiveTopology());
        geometry.render(stack.last(), vertices.getVertexBuilder(draw));
        var prepared = type.prepare();
        if (panel) prepared = SurfaceEffects.panel(prepared);
        pending.add(new LateDraw(additive ? SurfaceEffects.additive(prepared) : prepared, draw, bloom, oit));
    }

    private static boolean shaderFrame;
    private static boolean useSeparatePass;

    private static void drawLate(RenderPass pass) {
        for (LateDraw batch : pending) {
            if (batch.oit()) continue;
            var info = vertices.getExecuteInfo(batch.draw());
            if (info != null) batch.type().drawFromBuffer(info, pass);
        }
    }

    private static void finishFrame() {
        IrisCompat.resetFrame();
        if (pending.isEmpty()) return;
        pending.clear();
        vertices.endFrame();
    }

    private static final int GRID = 64;
    private static final int SEGMENTS = 256;
    private static int highlight(int rgb, int amount) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        return (r + (255 - r) * amount / 255) << 16
                | (g + (255 - g) * amount / 255) << 8
                | (b + (255 - b) * amount / 255);
    }

    private static int[] palette(int rgb, int strength) {
        int core = 0xFF000000 | highlight(rgb, 48);
        return new int[]{rgb, (50 * strength / 100 << 24) | rgb, (138 * strength / 100 << 24) | rgb, core, core, 0xE6000000 | rgb,
                0x82000000 | rgb, 0xD0000000 | highlight(rgb, 32), rgb};
    }

    private static final double RADIUS = 2.5;
    private static int refreshTicks;
    private static String world;
    public static void refresh() { refreshTicks = 0; }
    private static net.minecraft.client.multiplayer.ClientLevel scannedLevel;

    private record Preview(BlockPos pos, VisualizerSettings settings) {}
    private static volatile Preview preview;
    private static volatile double daylight = 1;
    private static SystemAudio.Levels beatFrame;
    private static final double PULSE_SECONDS = 0.72;

    public static void preview(BlockPos pos, VisualizerSettings draft) {
        Preview next = draft == null ? null : new Preview(pos, draft);
        if (!java.util.Objects.equals(preview, next)) {
            if (preview == null || next == null || preview.settings.distance() != next.settings.distance())
                refreshTicks = 0;
            preview = next;
        }
    }

    private record Speaker(BlockPos pos, VisualizerSettings override, boolean solid) {
        VisualizerSettings settings() {
            Preview p = preview;
            return p != null && (p.pos == null ? override == null : p.pos.equals(pos))
                    ? p.settings : override == null ? VisualizerSettings.current() : override;
        }
    }
    private static volatile List<Speaker> blocks = List.of();

    public static void initialize() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            SystemAudio.enable(false);
            SpotifyMedia.update(false, false);
            Bloom.close();
            if (vertices != null) vertices.close();
            IrisCompat.releaseDepth();
        });
        ClientTickEvents.END_CLIENT_TICK.register(CircleRenderer::findBlocks);
        LevelRenderEvents.COLLECT_SUBMITS.register(CircleRenderer::submit);
        LevelRenderEvents.END_MAIN.register(context -> {
            if (!useSeparatePass && !pending.isEmpty()) drawLate(context.renderPass());
        });
        LevelRenderEvents.AFTER_RENDER_PASS.register(context -> {
            if (!shaderFrame) composite(context.gameRenderer().mainRenderTarget());
        });
    }

    public static void beforeWater(com.mojang.renderpearl.api.textures.GpuTexture depth) {
        if (shaderFrame && !pending.isEmpty() && depth != null) IrisCompat.capture(depth);
    }

    public static void afterShaderWorld(net.minecraft.client.renderer.GameRenderer renderer) {
        if (shaderFrame) composite(renderer.mainRenderTarget());
    }

    private static void composite(com.mojang.blaze3d.pipeline.RenderTarget target) {
        try {
            if (!shaderFrame || pending.isEmpty()) IrisCompat.releaseDepth();
            var depth = shaderFrame && !pending.isEmpty()
                    ? IrisCompat.opaqueDepth(target.getDepthTextureView()) : target.getDepthTextureView();
            if (useSeparatePass && pending.stream().anyMatch(batch -> !batch.oit())) {
                try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                        () -> "Visualizer after Iris", RenderPassLayouts.COLOR_DEPTH,
                        target.getColorTextureView(), Optional.empty(),
                        depth, OptionalDouble.empty())) {
                    drawLate(pass);
                }
            }
            if (pending.stream().noneMatch(LateDraw::bloom)) Bloom.close();
            else Bloom.render(target, depth, pass -> {
                for (var batch : pending) {
                    if (!batch.bloom()) continue;
                    var info = vertices.getExecuteInfo(batch.draw());
                    if (info != null) batch.type().drawFromBuffer(info, pass);
                }
            });
        } finally { finishFrame(); }
    }

    private static void findBlocks(Minecraft client) {
        if (client.level != scannedLevel) SurfaceEffects.clear();
        if (client.level == null || client.player == null) {
            world = null;
            scannedLevel = null;
            SystemAudio.enable(false);
            SpotifyMedia.update(false, false);
            blocks = List.of();
            return;
        }

        if (scannedLevel == client.level && --refreshTicks > 0) return;
        if (scannedLevel != client.level) world = Profiles.world(client);
        scannedLevel = client.level;
        refreshTicks = 5;
        BlockPos player = client.player.blockPosition();
        daylight = 1 - 0.37 * Math.clamp(client.level.getSkyDarken() / 11.0, 0, 1);
        List<Speaker> found = new ArrayList<>();
        if (!Anchors.hidden()) {
            for (long packed : Profiles.anchors(world)) {
                BlockPos pos = BlockPos.of(packed);
                var speaker = new Speaker(pos, Profiles.override(world, pos), false);
                int distance = speaker.settings().distance();
                if (pos.distSqr(player) > distance * distance) continue;
                if (client.level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
                boolean solid = speaker.settings().effects().details().has(SPEAKER)
                        && client.level.getBlockState(pos).isCollisionShapeFullBlock(client.level, pos);
                found.add(solid ? new Speaker(pos, speaker.override(), true) : speaker);
            }
        }
        blocks = List.copyOf(found);
        SurfaceEffects.retain(found.stream().map(Speaker::pos).toList());
        SystemAudio.enable(!found.isEmpty());
        boolean art = found.stream().anyMatch(b -> b.settings().autoColor()
                || b.settings().nowPlaying() && b.settings().effects().details().has(ART));
        SpotifyMedia.update(art || found.stream().anyMatch(b -> b.settings().nowPlaying()
                || b.settings().effects().progress() || b.settings().effects().details().needsPlayback()), art);
    }

    private static void submit(LevelSubmitContext context) {
        finishFrame();
        boolean shaders = IrisCompat.active();
        shaderFrame = shaders;
        if (shaders && IrisCompat.shadowPass()) return;
        // Iris handles translucency itself. Keep ring quads in their original order
        // and draw after water with depth testing enabled and depth writes disabled.
        boolean oit = !shaders && context.gameRenderer().useImprovedTransparency();
        useSeparatePass = shaders || oit;
        Vec3 camera = context.levelState().cameraRenderState.pos;
        PoseStack stack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();

        if (blocks.isEmpty()) {
            beatFrame = null;
            Playback.update(null, 0, false);
            return;
        }
        SystemAudio.Levels raw = SystemAudio.levels();
        // Freeze the first visible frame of each beat. All speakers share this immutable
        // snapshot but apply their own intensity, style and automatic gain.
        double age = raw.beatAge();
        if (age >= PULSE_SECONDS || age < 0) beatFrame = null;
        else if (beatFrame == null || beatFrame.beatTime() != raw.beatTime()) beatFrame = raw;
        SystemAudio.Levels frozen = beatFrame;
        float expansion = (float) (1 + 0.82 * age / PULSE_SECONDS);
        double fadeOut = Math.pow(1 - age / PULSE_SECONDS, 2);
        var track = SpotifyMedia.current();
        double seconds = System.nanoTime() * 1.0e-9;
        Playback.update(track, seconds, blocks.stream().anyMatch(b -> b.settings().nowPlaying()
                && b.settings().effects().details().has(ART)));
        double paused = SpotifyMedia.pausedSeconds();
        for (var speaker : blocks) {
            BlockPos pos = speaker.pos();
            var settings = speaker.settings();
            var fx = settings.effects();
            var details = fx.details();
            double extent = (settings.nowPlaying() ? 9 : fx.shockwaves() ? 7 : 5) * settings.scale();
            var center = new Vec3(pos.getX() + 0.5, pos.getY() + 1 + settings.height(), pos.getZ() + 0.5);
            var frustum = context.levelState().cameraRenderState.cullFrustum;
            boolean visible = frustum.isVisible(new AABB(center, center).inflate(extent));
            boolean skin = speaker.solid() && details.has(SPEAKER) && frustum.isVisible(new AABB(pos));
            if (!visible && !skin) continue;
            boolean bloom = fx.bloom();
            double distance = camera.distanceTo(Vec3.atCenterOf(pos));
            double fade = details.has(FADE) ? Playback.smooth((settings.distance() - distance)
                    / Math.min(12.0, settings.distance() * 0.22)) : 1;
            double visibility = fade * (details.has(HIDE) && paused > 0
                    ? Playback.smooth((details.delay() - paused) / 0.6) : 1);
            double brightness = details.has(ADAPTIVE) ? daylight : 1;
            var levels = scaled(raw, settings);
            int step = details.has(PERFORMANCE) ? distance > 64 ? 4 : distance > 32 ? 2 : 1 : 1;
            boolean cover = settings.autoColor() && track != null && track.color() >= 0;
            int color = cover ? (details.has(BLEND) ? Playback.blended(seconds) : track.color()) : settings.mode().color(settings.rgb(), seconds, raw.bass());
            int accent = settings.sync() ? color : settings.speakerColor();
            if (skin) {
                stack.pushPose();
                try {
                    stack.translate(pos.getX() + 0.5 - camera.x, pos.getY() + 0.5 - camera.y,
                            pos.getZ() + 0.5 - camera.z);
                    collector.submitCustomGeometry(stack, RenderTypes.entityCutoutCull(BODY),
                            (pose, buffer) -> drawFaceLayer(pose, buffer, 0xFFFFFF, 0.501f));
                    collector.submitCustomGeometry(stack, RenderTypes.entityCutoutCull(ACCENT),
                            (pose, buffer) -> drawFaceLayer(pose, buffer, accent, 0.502f));
                } finally {
                    stack.popPose();
                }
            }
            if (!visible || visibility <= 0.001) continue;
            var rotation = fx.facing() == Effects.Facing.CAMERA
                    ? context.levelState().cameraRenderState.orientation
                    : new Quaternionf().rotationY((float) Math.toRadians(switch (fx.facing()) {
                        case NORTH -> 180;
                        case EAST -> 90;
                        case WEST -> -90;
                        default -> 0;
                    }));
            double breath = details.has(BREATH) && paused > 0 ? 1 + 0.026 * Math.sin(paused * 1.65) : 1;
            float motion = (float) (breath * (details.has(TRANSITION) ? Playback.transition(seconds) : 1));
            double progress = fx.progress() && track != null ? track.progress() : -1;
            var pulse = fx.shockwaves() && frozen != null && settings.intensity() > 0
                    ? scaled(frozen, settings) : null;
            SubmitNodeCollector.CustomGeometryRenderer ribbon = (pose, buffer) -> {
                if (pulse != null) {
                    shape(expanded(pose, expansion), new LayerColor(buffer, 0.72 * fadeOut, 1),
                            pulse, color, fx);
                }
                shape(pose, buffer, levels, color, fx);
                if (progress >= 0) {
                    arc(pose, buffer, 3.55, 0.034, 1, color, 55, false);
                    arc(pose, buffer, 3.55, 0.051, progress, color, 255, fx.rainbow());
                }
            };
            SubmitNodeCollector.CustomGeometryRenderer points = (pose, buffer) -> {
                if (pulse != null && fx.style() == Effects.Style.NCS) {
                    draw(expanded(pose, expansion), new LayerColor(buffer, 0.38 * fadeOut, 1),
                            pulse, highlight(color, 42), fx.rainbow(), step);
                }
                if (fx.style() == Effects.Style.NCS)
                    draw(pose, buffer, levels, highlight(color, 42), fx.rainbow(), step);
                if (fx.dust()) dust(pose, buffer, levels, color, fx.rainbow(), step);
            };
            SubmitNodeCollector.CustomGeometryRenderer indicator =
                    (pose, buffer) -> marker(pose, buffer, progress, color, details.glow());
            boolean hasPoints = fx.style() == Effects.Style.NCS || fx.dust();
            boolean hasMarker = progress >= 0 && details.has(MARKER);
            if ((details.has(REFLECTIONS) || details.has(GLASS) || details.has(SPILL)) && distance < 40) {
                double power = visibility * Math.min(1, (40 - distance) / 8);
                var surface = SurfaceEffects.near(scannedLevel, pos, details, seconds);
                if (surface != null) {
                    float base = (float) settings.scale();
                    double ringPower = power * details.ring() / 100;
                    if (details.has(SPILL) && motion > 0.01 && ringPower > 0)
                        stage(stack, RenderTypes.debugQuads(), (pose, buffer) ->
                                surface.spill(pose, buffer, camera, center, rotation, base * motion,
                                        levels, color, fx, ringPower), false, false, true);
                    if (details.has(REFLECTIONS) || details.has(GLASS)) {
                        PoseStack local = new PoseStack();
                        local.translate(0.5, center.y - pos.getY(), 0.5);
                        local.rotate(rotation);
                        local.scale(base, base, base);
                        if (settings.nowPlaying() && track != null)
                            label(local, null, track, color, fx.title(), details, seconds, 1,
                                    (type, pose, geometry) -> surface.reflect(stack, camera, details, seconds, power,
                                            WaterMirror.Kind.TEXTURE, type, pose, geometry, false));
                        local.scale(motion, motion, motion);
                        if (motion > 0.01) {
                            boolean reflectedGlow = bloom && details.glow() > 0;
                            surface.reflect(stack, camera, details, seconds, ringPower * brightness, WaterMirror.Kind.RIBBON,
                                    RenderTypes.debugQuads(), local.last(), ribbon, reflectedGlow);
                            if (hasPoints) surface.reflect(stack, camera, details, seconds,
                                    power * brightness * details.dots() / 100, WaterMirror.Kind.POINT,
                                    RenderTypes.debugPoint(), local.last(), points, reflectedGlow);
                            if (hasMarker) surface.reflect(stack, camera, details, seconds, ringPower * brightness,
                                    WaterMirror.Kind.POINT, RenderTypes.debugPoint(), local.last(), indicator, reflectedGlow);
                        }
                    }
                }
            }
            stack.pushPose();
            try {
                stack.translate(pos.getX() + 0.5 - camera.x,
                        pos.getY() + 1.0 + settings.height() - camera.y,
                        pos.getZ() + 0.5 - camera.z);
                stack.rotate(rotation);
                float scale = (float) settings.scale();
                stack.scale(scale, scale, scale);
                if (settings.nowPlaying() && track != null) label(stack, collector, track, color, fx.title(), details, seconds, visibility, null);
                stack.scale(motion, motion, motion);
                submitLayer(collector, stack, RenderTypes.debugQuads(), ribbon,
                        bloom, oit, visibility * details.ring() / 100, brightness, details.glow());
                if (hasPoints) submitLayer(collector, stack, RenderTypes.debugPoint(), points,
                        bloom, oit, visibility * details.dots() / 100, brightness, details.glow());
                if (hasMarker) submitLayer(collector, stack, RenderTypes.debugPoint(), indicator,
                        bloom, oit, visibility * details.ring() / 100, brightness, details.glow());
            } finally {
                stack.popPose();
            }
        }
        if (!pending.isEmpty()) {
            vertices.upload();
            // Reserve indices before LevelRenderer resizes the shared buffers.
            for (LateDraw batch : pending) vertices.requestIndexCount(batch.draw());
        }
    }

    private static SystemAudio.Levels scaled(SystemAudio.Levels raw, VisualizerSettings settings) {
        double gain = settings.intensity();
        if (settings.effects().details().has(AUTO_GAIN)) gain *= raw.compensation();
        return raw.scaled(Math.min(10, gain));
    }

    private static PoseStack.Pose expanded(PoseStack.Pose pose, float factor) {
        var copy = pose.copy();
        copy.scale(factor, factor, factor);
        return copy;
    }

    static void shape(PoseStack.Pose pose, VertexConsumer buffer, SystemAudio.Levels levels,
                              int color, Effects fx) {
        switch (fx.style()) {
            case NCS, DOUBLE_RING -> {
                drawRibbon(pose, buffer, levels, color, fx.rainbow(), fx.details().glow());
                if (fx.style() == Effects.Style.DOUBLE_RING)
                    arc(pose, buffer, 1.75 + 0.26 * levels.mid(), 0.045, 1, color, 240, fx.rainbow());
            }
            case WAVEFORM -> waveform(pose, buffer, levels, color, fx.rainbow());
            case SPECTRUM -> bars(pose, buffer, levels, color, fx.rainbow());
        }
    }

    private static void submitLayer(SubmitNodeCollector collector, PoseStack stack, RenderType type,
                                    SubmitNodeCollector.CustomGeometryRenderer geometry, boolean bloom, boolean oit,
                                    double alpha, double brightness, int glow) {
        if (alpha <= 0) return;
        SubmitNodeCollector.CustomGeometryRenderer visible = (pose, b) ->
                geometry.render(pose, alpha == 1 && brightness == 1 ? b : new LayerColor(b, alpha, brightness));
        if (oit) collector.submitCustomGeometry(stack, type, visible);
        if (!oit) stage(stack, type, visible, bloom && glow == 100, false);
        if (bloom && glow > 0 && (oit || glow < 100)) {
            stage(stack, type, (pose, b) -> visible.render(pose, new LayerColor(b, 1, glow / 100.0)), true, true);
        }
    }

    private static void marker(PoseStack.Pose pose, VertexConsumer b, double progress, int color, int glow) {
        double angle = Math.PI / 2 - progress * Math.PI * 2;
        float x = (float) (3.575 * Math.cos(angle)), y = (float) (3.575 * Math.sin(angle));
        for (int i = 3; i >= 0; i--) {
            int alpha = i == 0 ? 255 : (4 - i) * glow / 5;
            b.addVertex(pose, x, y, 0).setColor(alpha << 24 | highlight(color, i == 0 ? 200 : 20))
                    .setLineWidth(4 + 3 * i);
        }
    }

    private interface PanelSink {
        void draw(RenderType type, PoseStack.Pose pose, SubmitNodeCollector.CustomGeometryRenderer geometry);
    }

    private static void label(PoseStack stack, SubmitNodeCollector collector, SpotifyMedia.Track track, int color, Effects.Title title,
                              Details details, double seconds, double visibility, PanelSink mirror) {
        Font font = Minecraft.getInstance().font;
        stack.pushPose();
        try {
            switch (title) {
                case ABOVE -> stack.translate(0, 4.23, 0);
                case BELOW -> stack.translate(0, -3.76, 0);
                case LEFT -> stack.translate(-6.25, 0.22, 0);
                case RIGHT -> stack.translate(6.25, 0.22, 0);
                case CENTER -> stack.translate(0, 0.22, 0.025);
            }
            stack.scale(0.022f, -0.022f, 0.022f);
            boolean showTime = details.has(TIME) && track.duration() > 0;
            boolean art = details.has(ART) && track.image() != null;
            int limit = art ? 190 : 225;
            String name = details.has(SCROLL) ? Playback.scroll(track.title(), limit, seconds, font::width) : track.title();
            name = trim(font, name, limit);
            String artist = trim(font, track.artist(), limit);
            String elapsed = showTime ? Playback.clock(track.elapsed()) + " / " + Playback.clock(track.duration()) : "";
            int alpha = Math.max(4, (int) (visibility * 255)) << 24;
            if (art) {
                int size = showTime ? 30 : 20;
                float left = -(Math.max(font.width(elapsed), Math.max(font.width(name), font.width(artist))) + size + 5) / 2f;
                SubmitNodeCollector.CustomGeometryRenderer artwork = (pose, b) -> {
                    for (int i = 0; i < 4; i++) {
                        int u = i >= 2 ? 1 : 0;
                        int v = i == 1 || i == 2 ? 1 : 0;
                        b.addVertex(pose, left + u * size, v * size, 0).setColor(alpha | 0xFFFFFF)
                                .setUv(u, v).setLight(LightCoordsUtil.FULL_BRIGHT);
                    }
                };
                if (mirror == null) collector.submitCustomGeometry(stack, RenderTypes.text(Playback.COVER), artwork);
                else mirror.draw(RenderTypes.text(Playback.COVER), stack.last(), artwork);
                stack.translate((size + 5) / 2f, 0, 0);
            }
            line(stack, collector, mirror, font, name, 0, alpha | 0xFFFFFF);
            line(stack, collector, mirror, font, artist, 11, alpha | highlight(color, 115));
            if (showTime) line(stack, collector, mirror, font, elapsed, 22, alpha | 0xD4DBE8);
        } finally {
            stack.popPose();
        }
    }

    private static String trim(Font font, String text, int limit) {
        return font.width(text) > limit ? font.plainSubstrByWidth(text, limit - font.width("...")) + "..." : text;
    }

    private static void line(PoseStack stack, SubmitNodeCollector collector, PanelSink mirror, Font font, String text, int y, int color) {
        if (text.isBlank()) return;
        String display = font.width(text) > 225 ? font.plainSubstrByWidth(text, 215) + "..." : text;
        var line = Component.literal(display).getVisualOrderText();
        if (mirror != null) {
            var batches = new java.util.LinkedHashMap<RenderType, List<net.minecraft.client.gui.font.TextRenderable>>();
            font.prepareText(line, -font.width(line)/2f, y, color, false, false, 0).visit(new Font.GlyphVisitor() {
                @Override public void acceptRenderable(net.minecraft.client.gui.font.TextRenderable glyph) {
                    batches.computeIfAbsent(glyph.renderType(Font.DisplayMode.NORMAL), key -> new ArrayList<>()).add(glyph);
                }
            });
            batches.forEach((type, glyphs) -> mirror.draw(type, stack.last(), (pose, buffer) -> {
                for (var glyph : glyphs) glyph.render(pose.pose(), buffer, LightCoordsUtil.FULL_BRIGHT, true);
            }));
            return;
        }
        collector.submitText(stack, -font.width(line) / 2f, y, line, true, Font.DisplayMode.NORMAL,
                LightCoordsUtil.FULL_BRIGHT, color, ((color >>> 24) / 3) << 24, 0);
    }

    private static final Identifier BODY = Identifier.fromNamespaceAndPath(
            "music-visualizer", "textures/block/visualizer_body.png");
    private static final Identifier ACCENT = Identifier.fromNamespaceAndPath(
            "music-visualizer", "textures/block/visualizer_accent.png");
    private static final Direction[] FACES = Direction.values();

    private static void drawFaceLayer(PoseStack.Pose pose, VertexConsumer buffer, int color, float offset) {
        for (Direction face : FACES) {
            int x = face.getStepX(), y = face.getStepY(), z = face.getStepZ();
            for (int i = 0; i < 4; i++) {
                int u = i == 1 || i == 2 ? 1 : 0;
                int v = i < 2 ? 1 : 0;
                float right = u - 0.5f, up = 0.5f - v;
                float px = x * offset + (y == 0 ? z * right : right);
                float py = y == 0 ? up : y * offset;
                float pz = z * offset - x * right - y * up;
                buffer.addVertex(pose, px, py, pz).setColor(0xFF000000 | color).setUv(u, v)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
                        .setNormal(pose, x, y, z);
            }
        }
    }

    // Mirror the spectrum around the vertical axis, with lows at the bottom.
    private static double frequency(double angle) {
        return Math.acos(Math.clamp(-Math.sin(angle), -1, 1)) / Math.PI;
    }

    // Blend nearby frequency bands so individual FFT bins never form sharp teeth.
    private static double contour(double a, int age, SystemAudio.Levels levels) {
        double f = frequency(a);
        return 0.5 * levels.sample(f, age)
                + 0.25 * (levels.sample(f - 0.055, age) + levels.sample(f + 0.055, age));
    }

    static double rim(double a, SystemAudio.Levels levels) {
        double local = contour(a, 0, levels);
        double p = levels.phase();
        double ripple = 0.055 * levels.mid() * Math.sin(4 * a + p)
                + 0.038 * levels.high() * Math.cos(7 * a - 0.6 * p);
        return RADIUS + levels.movement() * (0.28 * levels.bass() + 0.09 * local * local + ripple);
    }

    private static double fold(double a, SystemAudio.Levels levels) {
        double p = levels.phase();
        double delayed = contour(a, 9, levels);
        double wave = 0.46 + 0.23 * Math.sin(2 * a - p)
                + 0.17 * Math.cos(5 * a + 0.7 * p) + 0.10 * Math.sin(8 * a - 1.3 * p);
        return 0.060 + levels.movement() * (0.095 * levels.bass() + 0.15 * levels.mid()
                + 0.16 * delayed) * (0.22 + wave * wave);
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer buffer, SystemAudio.Levels levels, int dotColor, boolean rainbow, int step) {
        double p = levels.phase();
        double energy = Math.min(1, 0.65 * levels.mid() + 0.55 * levels.bass() + 0.35 * levels.high());
        double depth = energy * (0.5 + 0.5 * Math.sin(1.35 * p + 1.2 * levels.bass()));
        double tension = 0.94 + 1.95 * (1 - depth);
        // Keep adjacent rows continuous as a wave crosses the sheet.
        for (int row = 0; row < GRID; row += step) {
            double fraction = (row + 0.5 * step) / GRID;
            double v = Math.PI * (fraction - 0.5);
            double age = fraction * (SystemAudio.Levels.FRAMES - 1);
            int k = Math.min((int) age, SystemAudio.Levels.FRAMES - 2);
            double delayed = levels.sample(fraction, k) * (1 - (age - k))
                    + levels.sample(fraction, k + 1) * (age - k);
            double bend = (0.42 * levels.mid() + 0.16 * delayed) * Math.sin(2.2 * v + p);
            double pleat = (0.22 * levels.bass() + 0.19 * delayed) * Math.sin(4 * v - p);
            for (int col = 0; col < GRID; col += step) {
                double u = Math.PI * ((col + 0.5 * step) / GRID - 0.5);
                double longitude = u + Math.cos(u) * (bend + 0.18 * levels.high() * Math.cos(3 * u - p));
                double latitude = v + Math.cos(v) * (0.68 * energy * Math.sin(2 * u - p)
                        + pleat + 0.16 * levels.high() * Math.sin(3 * u + 2 * v + p));
                double x = Math.sin(longitude);
                double y = Math.cos(longitude) * Math.sin(latitude);
                double r2 = x * x + y * y;
                double a = Math.atan2(y, x);
                double scale = tension / Math.sqrt(1 + (tension * tension - 1) * r2);
                double edge = r2 * scale * scale;
                double boundary = rim(a, levels) - 0.045 - 0.32 * fold(a, levels);
                double brightness = energy * (0.35 + 0.33 * depth + 0.32 * edge);
                int alpha = (int) (brightness * (175 + 75 * delayed));
                float size = (float) (2.05 + 0.8 * levels.high() + 0.45 * edge);
                buffer.addVertex(pose, (float) (x * scale * boundary), (float) (y * scale * boundary), 0)
                        .setColor((alpha << 24) | tint(dotColor, a, rainbow))
                        .setLineWidth(size);
            }
        }
    }

    private static void drawRibbon(PoseStack.Pose pose, VertexConsumer buffer, SystemAudio.Levels levels, int color, boolean rainbow, int glowStrength) {
        int[] glow = palette(color, glowStrength);
        int[] priorGlow = glow;
        double bass = levels.bass();

        double[] previous = new double[glow.length];
        double[] current = new double[glow.length];
        double lastX = 0, lastY = 0;
        for (int i = 0; i <= SEGMENTS; i++) {
            double a = 2 * Math.PI * i / SEGMENTS;
            double x = Math.cos(a), y = Math.sin(a);
            if (rainbow) glow = palette(tint(color, a, true), glowStrength);
            double rim = rim(a, levels);
            double fold = fold(a, levels);
            // Outer halo, narrow luminous core and a moving inner crest.
            double halo = 0.21 + 0.23 * bass;
            current[0] = rim + halo;
            current[1] = rim + halo * 0.44;
            current[2] = rim + 0.045;
            current[3] = rim + 0.018;
            current[4] = rim - 0.020;
            current[5] = rim - fold * 0.48;
            current[6] = rim - fold * 0.80;
            current[7] = rim - fold;
            current[8] = rim - fold - 0.075;
            if (i > 0) {
                for (int j = 0; j < glow.length - 1; j++) {
                    vertex(pose, buffer, priorGlow, lastX, lastY, previous, j);
                    vertex(pose, buffer, glow, x, y, current, j);
                    vertex(pose, buffer, glow, x, y, current, j + 1);
                    vertex(pose, buffer, priorGlow, lastX, lastY, previous, j + 1);
                }
            }
            double[] swap = previous;
            previous = current;
            current = swap;
            priorGlow = glow;
            lastX = x;
            lastY = y;
        }
    }

    private static int tint(int rgb, double angle, boolean rainbow) {
        if (!rainbow) return rgb;
        return java.awt.Color.HSBtoRGB((float) (angle / (2 * Math.PI)), 0.94f, 1) & 0xFFFFFF;
    }

    private static void point(PoseStack.Pose pose, VertexConsumer b, double x, double y, int argb) {
        b.addVertex(pose, (float) x, (float) y, 0).setColor(argb);
    }

    private static void radial(PoseStack.Pose pose, VertexConsumer b, double a, double radius, int argb) {
        point(pose, b, Math.cos(a) * radius, Math.sin(a) * radius, argb);
    }

    private static void arc(PoseStack.Pose pose, VertexConsumer b, double radius, double width,
                            double fraction, int color, int alpha, boolean rainbow) {
        double start = Math.PI / 2;
        for (int i = 0; i < SEGMENTS * fraction; i++) {
            double a = start - i * 2 * Math.PI / SEGMENTS;
            double end = start - Math.min(fraction, (i + 1.0) / SEGMENTS) * 2 * Math.PI;
            int c = alpha << 24 | tint(color, a, rainbow);
            int next = alpha << 24 | tint(color, end, rainbow);
            radial(pose, b, a, radius, c);
            radial(pose, b, end, radius, next);
            radial(pose, b, end, radius + width, next);
            radial(pose, b, a, radius + width, c);
        }
    }

    private static void bars(PoseStack.Pose pose, VertexConsumer b, SystemAudio.Levels levels, int color, boolean rainbow) {
        for (int i = 0; i < 96; i++) {
            double a = Math.PI * 2 * i / 96;
            double end = a + 0.047;
            double inner = 1.72 + 0.15 * levels.bass();
            double outer = inner + 0.09 + 1.38 * levels.sample(frequency(a), 0);
            int rgb = tint(color, a, rainbow);
            radial(pose, b, a, inner, 0x99000000 | rgb);
            radial(pose, b, end, inner, 0x99000000 | rgb);
            radial(pose, b, end, outer, 0xFF000000 | highlight(rgb, 60));
            radial(pose, b, a, outer, 0xFF000000 | highlight(rgb, 60));
        }
    }

    private static void waveform(PoseStack.Pose pose, VertexConsumer b, SystemAudio.Levels levels, int color, boolean rainbow) {
        double previous = levels.wave(0) * 1.8;
        for (int i = 1; i < 256; i++) {
            double x = 6.0 * i / 255 - 3;
            double y = levels.wave(i) * 1.8;
            double w = 0.034 + 0.035 * levels.bass();
            int c = 0xFF000000 | tint(color, 2 * Math.PI * i / 255, rainbow);
            point(pose, b, x - 6.0 / 255, previous - w, c);
            point(pose, b, x, y - w, c);
            point(pose, b, x, y + w, c);
            point(pose, b, x - 6.0 / 255, previous + w, c);
            previous = y;
        }
    }

    private static void dust(PoseStack.Pose pose, VertexConsumer b, SystemAudio.Levels levels, int color, boolean rainbow, int step) {
        for (int i = 0; i < 144; i += step) {
            double a = i * 2.399963;
            double life = i * 0.618034 + levels.phase() * (0.055 + 0.01 * (i % 5));
            life -= Math.floor(life);
            double radius = 2.7 + life * 1.85 + levels.bass() * 0.28;
            int alpha = (int) (Math.sin(Math.PI * life) * (110 * levels.mid() + 135 * levels.high()));
            b.addVertex(pose, (float) (Math.cos(a) * radius), (float) (Math.sin(a) * radius), 0)
                    .setColor(alpha << 24 | tint(color, a, rainbow)).setLineWidth((float) (1.3 + levels.high() * 2));
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, int[] glow,
                               double x, double y, double[] radii, int band) {
        buffer.addVertex(pose, (float) (x * radii[band]), (float) (y * radii[band]), 0)
                .setColor(glow[band]);
    }
}
