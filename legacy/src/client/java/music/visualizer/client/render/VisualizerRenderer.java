package music.visualizer.client.render;

import music.visualizer.block.ModBlocks;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;

public class VisualizerRenderer {

    private static final double RADIUS = 2.5;
    private static final int POINTS = 100;
    private static final int SEARCH_RADIUS = 12;

    public static void initialize() {

        ClientTickEvents.END_CLIENT_TICK.register(client -> {

            if (client.level == null || client.player == null) {
                return;
            }

            BlockPos playerPos = client.player.blockPosition();

            for (BlockPos pos : BlockPos.betweenClosed(
                    playerPos.offset(-SEARCH_RADIUS, -6, -SEARCH_RADIUS),
                    playerPos.offset(SEARCH_RADIUS, 6, SEARCH_RADIUS))) {

                if (!client.level.getBlockState(pos)
                        .is(ModBlocks.VISUALIZER)) {
                    continue;
                }

                double centerX = pos.getX() + 0.5;
                double centerY = pos.getY() + RADIUS + 1.2;
                double centerZ = pos.getZ() + 0.5;

                for (int i = 0; i < POINTS; i++) {

                    double angle = 2 * Math.PI * i / POINTS;

                    double time = System.nanoTime() / 1_000_000_000.0;

                    double bass = Math.pow(
                            (Math.sin(time * 5) + 1) / 2, 4
                    );

                    double wave1 = Math.sin(angle * 12 + time * 5) * 0.15;
                    double wave2 = Math.sin(angle * 25 - time * 7) * 0.08;
                    double wave3 = Math.sin(angle * 6 + time * 3) * 0.12;

                    double radius = RADIUS
                            + bass * 0.35
                            + (wave1 + wave2 + wave3) * (1 + bass * 2);

                    double x = centerX + Math.cos(angle) * radius;
                    double y = centerY + Math.sin(angle) * radius;

                    client.level.addParticle(
                            ParticleTypes.END_ROD,
                            x, y, centerZ,
                            0, 0, 0
                    );
                }
            }
        });
    }
}
