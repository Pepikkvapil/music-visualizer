package music.visualizer.client;

import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

// Keep experimental enum values out of the stable build's profiles.
final class TestConfig {
    static Path file(String name) {
        var root = FabricLoader.getInstance().getConfigDir();
        var stable = root.resolve(name);
        var test = root.resolve("music-visualizer-test").resolve(name);
        try {
            Files.createDirectories(test.getParent());
            if (!Files.exists(test) && Files.isRegularFile(stable)) Files.copy(stable, test);
        } catch (IOException e) {
            System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Cannot initialize test settings", e);
        }
        return test;
    }
}
