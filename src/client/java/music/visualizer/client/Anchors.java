package music.visualizer.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import music.visualizer.client.render.CircleRenderer;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class Anchors {
    private static volatile boolean hidden;

    public static boolean hidden() { return hidden; }

    static LiteralArgumentBuilder<FabricClientCommandSource> commands(LiteralArgumentBuilder<FabricClientCommandSource> root) {
        for (String action : new String[]{"create", "list", "show", "hide", "edit", "move", "remove"}) {
            var command = literal(action).executes(c -> run(c.getSource(), action, 0));
            if (action.equals("move") || action.equals("remove") || action.equals("edit")) {
                command.then(argument("number", IntegerArgumentType.integer(1))
                        .executes(c -> run(c.getSource(), action, IntegerArgumentType.getInteger(c, "number"))));
            }
            root.then(command);
        }
        return root;
    }

    private static int run(FabricClientCommandSource source, String action, int number) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return error(source, "Join a world first.");
        String world = Profiles.world(client);
        var positions = Profiles.anchors(world);
        if (action.equals("hide") || action.equals("show")) {
            hidden = action.equals("hide");
            CircleRenderer.refresh();
            return message(source, hidden ? "Visualizers hidden. Use /visualizer show to restore." : "Visualizers visible.");
        }
        if (action.equals("list")) {
            message(source, positions.size() + " anchors in this dimension" + (hidden ? " (hidden)" : ""));
            for (int i = 0; i < positions.size(); i++)
                message(source, "#" + (i + 1) + "  " + BlockPos.of(positions.get(i)).toShortString());
            return 1;
        }
        BlockPos target = client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos() : null;
        if (number > positions.size()) return error(source, "Unknown number. Check /visualizer list.");
        boolean create = action.equals("create");
        boolean move = action.equals("move");
        if ((create || move) && target == null) return error(source, "Look at a block within reach first.");
        if ((create || move) && positions.contains(target.asLong())) return error(source, "Already anchored here.");
        if (move && number == 0 && positions.size() != 1)
            return error(source, "Look at the destination and use /visualizer move <number> from /visualizer list.");
        BlockPos from = move || number > 0 ? BlockPos.of(positions.get(Math.max(0, number - 1))) : target;
        if (!create && (from == null || !positions.contains(from.asLong())))
            return error(source, "Look at an anchor or use its number from /visualizer list.");
        if (action.equals("edit")) {
            VisualizerScreen.requestOpen(from);
            return 1;
        }
        if (!Profiles.change(world, create ? null : from, move || create ? target : null))
            return error(source, "Could not save anchor changes.");
        CircleRenderer.refresh();
        return message(source, (create ? "Created" : move ? "Moved" : "Removed") + " local anchor at "
                + (create || move ? target : from).toShortString() + (hidden ? " (hidden)" : ""));
    }

    private static int message(FabricClientCommandSource source, String message) {
        source.sendFeedback(Component.literal(message));
        return 1;
    }

    private static int error(FabricClientCommandSource source, String message) {
        source.sendError(Component.literal(message));
        return 0;
    }
}
