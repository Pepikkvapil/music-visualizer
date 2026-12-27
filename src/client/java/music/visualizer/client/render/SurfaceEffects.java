package music.visualizer.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.*;
import music.visualizer.client.Details;
import music.visualizer.client.Effects;
import music.visualizer.client.audio.SystemAudio;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

import java.util.*;

import static music.visualizer.client.Details.Option.*;

final class SurfaceEffects {
    private static final RenderPipeline LIGHT = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("music-visualizer", "surface_light"))
            .withVertexShader("core/position_color").withFragmentShader("core/position_color")
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS).withCull(false)
            .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.ADDITIVE), 7))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .build();

    static PreparedRenderType additive(PreparedRenderType base) {
        return new PreparedRenderType("visualizer_light", stage -> LIGHT, base.dynamicTransforms(), List.of());
    }

    // Iris extends world text while vertices are collected. The reflected panel is
    // drawn after the world, so use the same unlit layout for both upload and draw.
    private static final RenderPipeline COVER = panelPipeline(false);
    private static final RenderPipeline GLYPH = panelPipeline(true);

    private static RenderPipeline panelPipeline(boolean grayscale) {
        var builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("music-visualizer", grayscale ? "mirror_glyph" : "mirror_color"))
                .withVertexShader("core/text").withFragmentShader("core/text")
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS).withCull(false)
                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false));
        if (grayscale) builder.withShaderDefine("IS_GRAYSCALE");
        return builder.build();
    }

    static PreparedRenderType panel(PreparedRenderType base) {
        var pipeline = base.name().contains("grayscale") ? GLYPH : COVER;
        return new PreparedRenderType("visualizer_panel", stage -> pipeline, base.dynamicTransforms(),
                base.textures().stream().filter(t -> t.name().equals("Sampler0")).toList());
    }

    private static final Map<BlockPos, SurfaceEffects> CACHE = new HashMap<>();
    private static final Direction[] DIRECTIONS = Direction.values();
    private record Face(int x, int y, int z, Direction normal) {}
    private final List<Face> faces = new ArrayList<>();
    private final BlockPos anchor;
    private final boolean reflection, spill, glass;
    private final double expires;
    private record Plane(int axis, int offset) {}
    private final List<WaterMirror> mirrors = new ArrayList<>();
    private static double nextScan;

    static void clear() { CACHE.clear(); nextScan = 0; }
    static void retain(List<BlockPos> active) { CACHE.keySet().retainAll(active); }

    static SurfaceEffects near(ClientLevel level, BlockPos pos, Details details, double seconds) {
        if (level == null) return null;
        var cached = CACHE.get(pos);
        boolean water = details.has(REFLECTIONS), light = details.has(SPILL), walls = details.has(GLASS);
        if (cached == null || cached.reflection != water || cached.spill != light || cached.glass != walls || cached.expires < seconds) {
            // Stagger terrain reads across frames, even when many anchors share a preset.
            if (seconds >= nextScan) {
                nextScan = seconds + 0.045;
                cached = new SurfaceEffects(level, pos, water, light, walls, seconds);
                CACHE.put(pos, cached);
            }
        }
        return cached != null && (!cached.mirrors.isEmpty() || !cached.faces.isEmpty()) ? cached : null;
    }

    private SurfaceEffects(ClientLevel level, BlockPos pos, boolean water, boolean light, boolean walls, double seconds) {
        anchor = pos;
        reflection = water;
        spill = light;
        glass = walls;
        expires = seconds + 0.75;
        var planes = new HashMap<Integer, BitSet>();
        var panes = new HashMap<Plane, BitSet>();
        int radius = water || glass ? WaterMirror.RANGE : 6;
        var p = new BlockPos.MutableBlockPos();
        var neighbor = new BlockPos.MutableBlockPos();
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            int wx = pos.getX() + x, wz = pos.getZ() + z;
            if (level.getChunkSource().getChunkNow(wx >> 4, wz >> 4) == null) continue;
            boolean nearby = light && x*x + z*z <= 36;
            for (int y = glass ? 12 : nearby ? 9 : 2; y >= -5; y--) {
                p.set(wx, pos.getY() + y, wz);
                var state = level.getBlockState(p);
                if (state.isAir()) continue;
                if (glass && (state.is(Blocks.GLASS) || state.is(Blocks.TINTED_GLASS)
                        || state.getBlock() instanceof net.minecraft.world.level.block.StainedGlassBlock)) {
                    for (var dir : DIRECTIONS) {
                        if (dir.getStepY()!=0) continue;
                        neighbor.set(wx+dir.getStepX(),p.getY(),wz+dir.getStepZ());
                        if (level.getChunkSource().getChunkNow(neighbor.getX() >> 4,neighbor.getZ() >> 4)==null
                                || !level.getBlockState(neighbor).isAir()) continue;
                        boolean alongX=dir.getStepX()!=0;
                        int sign=dir.getStepX()+dir.getStepZ();
                        int offset=sign*(alongX ? x : z)+(sign>0 ? 1 : 0);
                        var plane=new Plane(sign*(alongX ? 1 : 2),offset);
                        panes.computeIfAbsent(plane,k -> new BitSet()).set(WaterMirror.index(alongX ? y : x,alongX ? z : y));
                    }
                }
                if (water && state.is(Blocks.WATER) && state.getFluidState().isSource()
                        && level.getBlockState(neighbor.set(wx, p.getY()+1, wz)).isAir()) {
                    planes.computeIfAbsent(y, k -> new BitSet()).set(WaterMirror.index(x, z));
                }
                if (!nearby || faces.size() >= 768 || !state.isSolidRender()) continue;
                for (var dir : DIRECTIONS) {
                    neighbor.set(wx + dir.getStepX(), p.getY() + dir.getStepY(), wz + dir.getStepZ());
                    if (level.getChunkSource().getChunkNow(neighbor.getX() >> 4, neighbor.getZ() >> 4) != null
                            && level.getBlockState(neighbor).isAir()) faces.add(new Face(x,y,z,dir));
                }
            }
        }
        planes.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().cardinality())).limit(2)
                .forEach(e -> mirrors.add(new WaterMirror(e.getKey()+8.0/9.0,e.getValue())));
        panes.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().cardinality())).limit(8)
                .forEach(e -> mirrors.add(new WaterMirror(e.getKey().offset,e.getValue(),e.getKey().axis)));
    }

    static int light(int rgb, double amount) {
        double f = Math.clamp(amount, 0, 1);
        return 0xFF000000 | (int)((rgb >> 16 & 255)*f) << 16 | (int)((rgb >> 8 & 255)*f) << 8 | (int)((rgb & 255)*f);
    }

    void reflect(PoseStack stack, Vec3 eye, Details details, double time, double power,
                 WaterMirror.Kind kind, net.minecraft.client.renderer.rendertype.RenderType type,
                 PoseStack.Pose local, net.minecraft.client.renderer.SubmitNodeCollector.CustomGeometryRenderer geometry,
                 boolean bloom) {
        if (power<=0 || mirrors.isEmpty()) return;
        Vec3 camera=eye.subtract(anchor.getX(),anchor.getY(),anchor.getZ());
        CircleRenderer.stage(stack,type,(pose,out)->{
            int reflected=0;
            for (var mirror : mirrors) {
                if (!details.has(mirror.axis == 0 ? REFLECTIONS : GLASS) || !mirror.visibleFrom(camera)) continue;
                if (reflected++ >= 4) break;
                mirror.begin(pose,out,camera,time,power,kind);
                try { geometry.render(local,mirror); }
                finally { mirror.end(); }
            }
        },bloom,false,kind==WaterMirror.Kind.RIBBON,kind==WaterMirror.Kind.TEXTURE);
    }

    void spill(PoseStack.Pose pose, VertexConsumer out, Vec3 eye, Vec3 center, Quaternionfc rotation,
                float scale, SystemAudio.Levels levels, int color, Effects fx, double power) {
        Vec3 camera = eye.subtract(anchor.getX(), anchor.getY(), anchor.getZ());
        double height = center.y - anchor.getY();
        if (!fx.details().has(SPILL) || faces.isEmpty() || fx.details().glow() == 0) return;
        // Approximate the emitting curve with a small set of moving area light samples.
        Vector3f[] sources = new Vector3f[16];
        for (int i=0; i<sources.length; i++) {
            double t = i / 16.0, a = Math.PI*2*t;
            double radius = CircleRenderer.rim(a, levels);
            if (fx.style() == Effects.Style.SPECTRUM)
                radius = 1.81 + 0.15*levels.bass() + 1.38*levels.sample(Math.acos(-Math.sin(a))/Math.PI,0);
            sources[i] = (fx.style() == Effects.Style.WAVEFORM
                    ? new Vector3f((float)(6*t-3), (float)(1.8*levels.wave(i*16)), 0)
                    : new Vector3f((float)(radius*Math.cos(a)), (float)(radius*Math.sin(a)), 0))
                    .mul(scale).rotate(rotation).add(0.5f,(float)height,0.5f);
        }
        double intensity = power * fx.details().glow()/100 * (0.36 + 0.48*levels.bass() + 0.16*levels.mid());
        for (Face face : faces) {
            int nx=face.normal.getStepX(), ny=face.normal.getStepY(), nz=face.normal.getStepZ();
            double cx=face.x+0.5+nx*0.504, cy=face.y+0.5+ny*0.504, cz=face.z+0.5+nz*0.504;
            if ((camera.x-cx)*nx+(camera.y-cy)*ny+(camera.z-cz)*nz <= 0) continue;
            for (int i=0;i<4;i++) {
                double u = (i==1 || i==2) ? 0.5 : -0.5, v=i<2 ? -0.5 : 0.5;
                double x=cx+(ny==0 ? nz*u : u), y=cy+(ny==0 ? v : 0), z=cz-nx*u-ny*v;
                double sum=0;
                for (Vector3f source : sources) {
                    double dx=source.x-x, dy=source.y-y, dz=source.z-z;
                    double d2=dx*dx+dy*dy+dz*dz, facing=dx*nx+dy*ny+dz*nz;
                    if (facing<=0 || d2>=25) continue;
                    double falloff=(1-d2/25)/(1+d2);
                    sum+=facing*falloff*falloff;
                }
                out.addVertex(pose,(float)(x-camera.x),(float)(y-camera.y),(float)(z-camera.z))
                        .setColor(light(color,intensity*(1-Math.exp(-sum*1.6))));
            }
        }
    }
}
