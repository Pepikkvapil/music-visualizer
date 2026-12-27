package music.visualizer.client.render;

import net.fabricmc.loader.api.FabricLoader;
import java.lang.reflect.Method;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

// Keep Iris optional. Query its public API once per frame, never per vertex.
final class IrisCompat {
    private static final boolean PRESENT = FabricLoader.getInstance().isModLoaded("iris");
    private static Method shaders, shadows;
    private static Object api;
    private static boolean failed;
    private static GpuTexture terrain;
    private static GpuTextureView view;
    private static boolean captured;

    static void releaseDepth() {
        captured = false;
        if (view != null) view.close();
        if (terrain != null) terrain.close();
        view = null;
        terrain = null;
    }

    static void capture(GpuTexture source) {
        int w = source.getWidth(0), h = source.getHeight(0);
        var gpu = RenderSystem.getDevice();
        if (terrain == null || terrain.getWidth(0) != w || terrain.getHeight(0) != h
                || terrain.getFormat() != source.getFormat()) {
            releaseDepth();
            terrain = gpu.createTexture("Visualizer terrain depth",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_RENDER_ATTACHMENT,
                    source.getFormat(), w, h, 1, 1);
            view = gpu.createTextureView(terrain);
        }
        gpu.createCommandEncoder().copyTextureToTexture(source, terrain, 0, 0, 0, 0, 0, w, h);
        captured = true;
    }

    static void resetFrame() { captured = false; }

    static GpuTextureView opaqueDepth(GpuTextureView fallback) {
        return captured && fallback != null && view.getWidth(0) == fallback.getWidth(0)
                && view.getHeight(0) == fallback.getHeight(0)
                && view.texture().getFormat() == fallback.texture().getFormat() ? view : fallback;
    }

    static boolean active() {
        if (!PRESENT) return false;
        if (failed) return true;
        try {
            if (api == null) {
                var type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                shaders = type.getMethod("isShaderPackInUse");
                shadows = type.getMethod("isRenderingShadowPass");
                api = type.getMethod("getInstance").invoke(null);
            }
            return (boolean) shaders.invoke(api);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Using conservative Iris rendering", e);
            return true;
        }
    }

    static boolean shadowPass() {
        if (api == null || failed) return false;
        try {
            return (boolean) shadows.invoke(api);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            return false;
        }
    }
}
