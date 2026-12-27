package music.visualizer.client.mixin;

import com.mojang.renderpearl.api.textures.GpuTexture;
import music.visualizer.client.render.CircleRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.targets.RenderTargets", remap = false)
abstract class IrisDepthMixin {
    // At the same point Iris copies depthtex1, capture the same source for our own pass.
    @ModifyArg(
            method = "copyPreTranslucentDepth",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;copyTextureToTexture(Lcom/mojang/renderpearl/api/textures/GpuTexture;Lcom/mojang/renderpearl/api/textures/GpuTexture;IIIIIII)V"),
            index = 0, require = 0, remap = false)
    private GpuTexture musicVisualizer$captureDepth(GpuTexture source) {
        CircleRenderer.beforeWater(source);
        return source;
    }
}
