package music.visualizer.block;

import music.visualizer.MusicVisualizer;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;

public class ModBlocks {

    public static final ResourceKey<Block> VISUALIZER_KEY =
            ResourceKey.create(
                    Registries.BLOCK,
                    MusicVisualizer.id("visualizer")
            );

    public static final Block VISUALIZER = Registry.register(
            BuiltInRegistries.BLOCK,
            VISUALIZER_KEY,
            new VisualizerBlock(
                    BlockBehaviour.Properties.of()
                            .setId(VISUALIZER_KEY)
                            .strength(2.0f)
                            .lightLevel(state -> 15)
            )
    );

    public static void initialize() {

        ResourceKey<Item> itemKey = ResourceKey.create(
                Registries.ITEM,
                MusicVisualizer.id("visualizer")
        );

        Registry.register(
                BuiltInRegistries.ITEM,
                itemKey,
                new BlockItem(
                        VISUALIZER,
                        new Item.Properties().setId(itemKey)
                )
        );

        MusicVisualizer.LOGGER.info("Registering Music Visualizer blocks");
    }
}
