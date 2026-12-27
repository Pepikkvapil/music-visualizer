package music.visualizer.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

final class Bloom {
    private static TextureTarget mask, scratch;
    private static boolean failed;
    private static final RenderPipeline HORIZONTAL = pipeline(false);
    private static final RenderPipeline VERTICAL = pipeline(true);

    private static RenderPipeline pipeline(boolean composite) {
        var builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("music-visualizer", composite ? "bloom_y" : "bloom_x"))
                .withVertexShader("core/screentriangle")
                .withFragmentShader(Identifier.fromNamespaceAndPath("music-visualizer", "core/bloom"))
                .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withColorTargetState(composite ? new ColorTargetState(Optional.of(BlendFunction.ADDITIVE), 7)
                        : ColorTargetState.DEFAULT);
        if (composite) builder.withShaderDefine("VERTICAL");
        return builder.build();
    }

    static void render(RenderTarget main, com.mojang.renderpearl.api.textures.GpuTextureView depth, Consumer<RenderPass> geometry) {
        if (failed) return;
        try {
            if (mask == null || mask.width != main.width || mask.height != main.height) {
                close();
                mask = new TextureTarget("Visualizer light", main.width, main.height, GpuFormat.RGBA8_UNORM, null);
                scratch = new TextureTarget("Visualizer blur", Math.max(1, main.width / 2),
                        Math.max(1, main.height / 2), GpuFormat.RGBA8_UNORM, null);
            }
            // Reuse the world's depth test without clearing or writing depth.
            try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "Visualizer emission", RenderPassLayouts.COLOR_DEPTH,
                    mask.getColorTextureView(), Optional.of(LevelRenderer.ZERO_CLEAR_COLOR),
                    depth, OptionalDouble.empty())) {
                geometry.accept(pass);
            }
            blur(mask, scratch, HORIZONTAL);
            blur(scratch, main, VERTICAL);
        } catch (RuntimeException error) {
            failed = true;
            System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Bloom disabled", error);
        }
    }

    private static void blur(RenderTarget from, RenderTarget to, RenderPipeline pipeline) {
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "Visualizer bloom", RenderPassLayouts.COLOR_ONLY, to.getColorTextureView())) {
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            pass.setUniform("InSampler", from.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
    }

    static void close() {
        if (scratch != null) scratch.destroyBuffers();
        if (mask != null) mask.destroyBuffers();
        mask = scratch = null;
    }
}
