package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Staging shared by the scenes that check restarts: drawings, standing blocks, packs and places. Only before play begins. */
final class SiteStage {
    private SiteStage() {}

    /** Residents stand here on the deep flat ground of the SiteLab scenes. */
    static final int FLOOR = -51;
    /** How far to the south the ground of this scene lies, see {@link LabRow}. */
    static int shift;

    /** The drawing goes through a file, as an owner's does. */
    static SchematicPlan plan(MinecraftServer server, SchematicProbe.Spec spec) {
        try {
            var file = Files.createTempDirectory("site-stage").resolve(spec.name() + ".schem");
            SchematicProbe.write(file, spec);
            var model = SchematicFile.read(file);
            Files.delete(file);
            Files.delete(file.getParent());
            return SchematicPlan.analyze(spec.name() + ".schem", model, SchematicRecipes.capture(server), Map.of());
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    static BlockState state(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException error) {
            throw new AssertionError(error);
        }
    }

    /** Without neighbour updates, so that both halves of a door can go in one after the other. */
    static void stand(ServerLevel level, BlockPos origin, Map<BlockPos, String> blocks) {
        blocks.forEach((at, text) -> {
            var pos = origin.offset(at);
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            level.setBlock(pos, state(text), 2 | 16);
        });
    }

    static EntityPlayerMPFake player(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    /** Everybody has joined and stands. On a busy machine a join can take many ticks. */
    static boolean here(MinecraftServer server, List<Agent> crew) {
        return crew.stream().map(a -> player(server, a)).allMatch(p -> p != null && p.onGround());
    }

    static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    static void kit(EntityPlayerMPFake p, Map<String, Integer> pack) {
        p.getInventory().clearContent();
        pack.forEach((id, count) -> give(p, id, count));
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    static void give(EntityPlayerMPFake p, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        for (int left = count; left > 0; ) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            left -= stack.getCount();
            check(p.getInventory().add(stack) && stack.isEmpty(), "Cannot carry " + id);
        }
    }

    /**
     * Nobody remembers the yards, groves, furnaces and places of a scene or a turn before. All of a server share that memory, and trees and furnaces that stood
     * 400 to 2,500 blocks away in an older scene called people away from the next one.
     */
    static void forget(Tasks tasks) {
        var claims = tasks.claims();
        forget(claims, "yards", "groves", "chart");
        forget(claims.loads, "kilns", "hurries", "permits", "stirred");
        forget(claims.vision.forage, "seen", "missed", "spent", "bearings", "departures");
    }

    /** Empties the fields of these names, one level deeper where one is an object of its own. */
    private static void forget(Object memory, String... names) {
        try {
            for (var name : names) {
                var field = memory.getClass().getDeclaredField(name);
                field.setAccessible(true);
                var value = field.get(memory);
                if (value instanceof Map<?, ?> map) map.clear();
                else if (value instanceof java.util.Collection<?> list) list.clear();
                else forget(value, java.util.Arrays.stream(value.getClass().getDeclaredFields()).filter(inner -> !java.lang.reflect.Modifier.isStatic(inner.getModifiers())
                        && (Map.class.isAssignableFrom(inner.getType()) || java.util.Collection.class.isAssignableFrom(inner.getType()))).map(java.lang.reflect.Field::getName).toArray(String[]::new));
            }
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    /** The crew has looked all round the site already and found none of these, see {@link Scouts}. What follows is one trip with a pack for a whole load, and a scene for that begins here. */
    static void looked(SchematicBuild site, String... unseen) {
        try {
            var field = SchematicBuild.class.getDeclaredField("scouts");
            field.setAccessible(true);
            var scouts = (Scouts) field.get(site);
            forget(scouts, "inner", "near", "far", "last");
            scouts.look(List.of(unseen), true, true);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
