package music.visualizer.client.mixin;

import music.visualizer.client.render.CircleRenderer;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    // LevelRenderer has returned and the world projection and depth are still available.
    @Inject(method = "render3dHud", at = @At("HEAD"))
    private void musicVisualizer$afterWorld(CallbackInfo ci) {
        CircleRenderer.afterShaderWorld((GameRenderer) (Object) this);
    }
}
