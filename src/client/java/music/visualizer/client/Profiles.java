package music.visualizer.client;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

public final class Profiles {
    private static final Gson JSON = new Gson();
    private static final Path FILE = TestConfig.file("music-visualizer-profiles.json");
    private record Data(Map<String, VisualizerSettings> blocks, Map<String, VisualizerSettings> presets, Map<String, List<Long>> anchors) {}
    private static Data data = new Data(new HashMap<>(), new TreeMap<>(), new HashMap<>());

    static void initialize() {
        if (!Files.exists(FILE)) return;
        try {
            var saved = JSON.fromJson(Files.readString(FILE), Data.class);
            data = new Data(new HashMap<>(saved.blocks()), new TreeMap<>(saved.presets()),
                    saved.anchors() == null ? new HashMap<>() : new HashMap<>(saved.anchors()));
        } catch (IOException | RuntimeException e) {
            System.getLogger("music-visualizer").log(System.Logger.Level.WARNING, "Cannot read profiles", e);
        }
    }

    public static String world(Minecraft client) {
        var local = client.getSingleplayerServer();
        var server = client.getCurrentServer();
        String id = local != null ? local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().toString()
                : server != null ? server.ip : "local";
        return UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "/" + client.level.dimension().identifier() + "/";
    }

    public static VisualizerSettings override(String world, BlockPos pos) {
        return data.blocks().get(world + pos.asLong());
    }

    public static List<Long> anchors(String world) {
        return data.anchors().getOrDefault(world, List.of());
    }

    // Commit a move and its override in the same file replacement. A missing
    // anchors field in a pre-1.1 profile leaves its presets and overrides intact.
    static boolean change(String world, BlockPos from, BlockPos to) {
        var positions = new ArrayList<>(anchors(world));
        if (to != null && positions.contains(to.asLong())) return false;
        var blocks = new HashMap<>(data.blocks());
        if (from != null) {
            int index = positions.indexOf(from.asLong());
            if (index < 0) return false;
            var settings = blocks.remove(world + from.asLong());
            if (to == null) positions.remove(index);
            else {
                positions.set(index, to.asLong());
                if (settings != null) blocks.put(world + to.asLong(), settings);
                else blocks.remove(world + to.asLong());
            }
        } else positions.add(to.asLong());
        var anchors = new HashMap<>(data.anchors());
        anchors.put(world, List.copyOf(positions));
        return write(new Data(blocks, data.presets(), anchors));
    }

    static List<String> names() { return List.copyOf(data.presets().keySet()); }
    static VisualizerSettings preset(String name) { return data.presets().get(name); }
    static boolean preset(String name, VisualizerSettings s) { return store(data.presets(), name, s); }
    static boolean block(String world, BlockPos pos, VisualizerSettings s) {
        return store(data.blocks(), world + pos.asLong(), s);
    }

    private static boolean store(Map<String, VisualizerSettings> map, String key, VisualizerSettings s) {
        var previous = map.get(key);
        if (s == null) map.remove(key); else map.put(key, s);
        if (write(data)) return true;
        if (previous == null) map.remove(key); else map.put(key, previous);
        return false;
    }

    private static boolean write(Data next) {
        try {
            Path temp = Files.createTempFile(FILE.getParent(), "visualizer", ".tmp");
            Files.writeString(temp, JSON.toJson(next));
            Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING);
            data = next;
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
