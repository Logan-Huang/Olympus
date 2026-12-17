package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** World memories persist. Permission to work unattended must be granted for the current server session. */
final class Initiative implements AutoCloseable {
    static final List<String> MODES = List.of("manual", "assisted", "autonomous", "civilization");
    static final List<String> PRIORITIES = List.of("balanced", "wood", "stone", "tools");
    record Home(String dimension, int x, int y, int z) {
        Home {
            if (dimension == null || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || Math.abs((long) x) >= 30000000
                    || Math.abs((long) z) >= 30000000 || Math.abs((long) y) > 2048) {
                throw new IllegalArgumentException("Invalid home location");
            }
        }
        BlockPos position() { return new BlockPos(x, y, z); }
    }

    private final Map<UUID, Home> homes = new HashMap<>();
    private final Map<Agent, String> modes = new HashMap<>();
    private final Map<Agent, String> priorities = new HashMap<>();
    private final Map<Agent, Integer> next = new HashMap<>();
    private final Map<Agent, String> triggers = new HashMap<>();
    private final Map<Agent, Integer> lastReview = new HashMap<>();
    private final Map<Agent, Integer> reviews = new HashMap<>();
    private final Map<Agent, Integer> failures = new HashMap<>();
    private final LiveSnapshotWriter<Map<UUID, Home>> writer;

    Initiative(MinecraftServer server) {
        var file = server.getWorldPath(LevelResource.ROOT).resolve("olympus-homes.json");
        try {
            if (Files.exists(file)) {
                if (Files.size(file) > 16384) throw new IOException("Home file too large");
                var parser = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                var records = parser.fromJson(Files.readString(file), new TypeToken<Map<UUID, Home>>() {});
                if (records == null || records.size() > 10) throw new IOException("Invalid homes");
                homes.putAll(Map.copyOf(records));
            }
        } catch (RuntimeException | IOException failure) {
            throw new IllegalStateException("Cannot validate olympus-homes.json. Preserve the file for recovery.", failure);
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    String mode(Agent agent) { return modes.getOrDefault(agent, "manual"); }
    String priority(Agent agent) { return priorities.getOrDefault(agent, "balanced"); }
    Home home(Agent agent) { return homes.get(agent.id()); }
    boolean independent(Agent agent) {
        return mode(agent).equals("autonomous") || mode(agent).equals("civilization");
    }

    void mode(Agent agent, String value, int tick) {
        if (!MODES.contains(value)) throw new IllegalArgumentException("Unknown autonomy level");
        modes.put(agent, value);
        triggers.remove(agent);
        if (independent(agent)) triggers.put(agent, "opportunity");
        failures.remove(agent);
        next.put(agent, tick + 40);
    }

    void priority(Agent agent, String value) {
        if (!PRIORITIES.contains(value)) throw new IllegalArgumentException("Unknown priority");
        priorities.put(agent, value);
        failures.remove(agent);
        next.remove(agent);
    }

    String remember(Agent agent, EntityPlayerMPFake player) {
        var pos = player.blockPosition();
        if (!player.onGround() || player.isInLiquid() || !Protection.permits(player, pos)
                || !new NavigationTerrain(player).at(new NavigationRoute.Cell(pos.getX(), pos.getZ())).usable()) {
            throw new IllegalStateException("Choose safe ground outside protected areas");
        }
        homes.put(agent.id(), new Home(player.level().dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ()));
        writer.publish(Map.copyOf(homes));
        return agent.alias() + " home set at " + pos.toShortString();
    }

    Skill returnHome(Agent agent, EntityPlayerMPFake player) {
        var home = home(agent);
        if (home == null || !home.dimension().equals(player.level().dimension().identifier().toString())) {
            throw new IllegalStateException("No home in this dimension");
        }
        return new Walk(home.position(), 1.35);
    }

    boolean due(Agent agent, int tick) {
        return independent(agent) && failures.getOrDefault(agent, 0) < 3 && tick >= next.getOrDefault(agent, 0);
    }

    void delay(Agent agent, int tick) { next.put(agent, tick + 400); }

    String review(Agent agent, int tick) {
        if (reviews.getOrDefault(agent, 0) >= 3 || tick - lastReview.getOrDefault(agent, -1200) < 1200) return null;
        var trigger = triggers.remove(agent);
        if (trigger != null) {
            reviews.merge(agent, 1, Integer::sum);
            lastReview.put(agent, tick);
        }
        return trigger;
    }

    void outcome(Tasks.Completion result, int tick) {
        if (independent(result.agent()) && !result.status().equals("cancelled")) {
            triggers.put(result.agent(), result.status().equals("failed") ? "task_failed" : "task_completed");
        }
        boolean failed = result.status().equals("failed");
        int attempts = failed ? failures.merge(result.agent(), 1, Integer::sum) : 0;
        if (!failed) failures.remove(result.agent());
        next.put(result.agent(), tick + (failed ? 400 * attempts : 100));
    }

    /** One low-cost decision per idle opportunity. Goals are inventory thresholds, never endless gathering. */
    Skill choose(Agent agent, EntityPlayerMPFake player, Tasks tasks) {
        var inv = player.getInventory();
        int logs = 0;
        int boards = 0;
        boolean pick = false;
        for (var stack : inv.getNonEquipmentItems()) {
            if (stack.is(net.minecraft.tags.ItemTags.LOGS)) logs += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) boards += stack.getCount();
            if (stack.is(net.minecraft.tags.ItemTags.PICKAXES)) pick = true;
        }
        var preference = priority(agent);
        int retries = failures.getOrDefault(agent, 0);
        if (preference.equals("wood")) return logs < 8 ? tasks.forage(agent, player, 8 - logs, retries) : null;
        if (pick && inv.countItem(Items.COBBLESTONE) < 8 && (preference.equals("stone")
                || preference.equals("balanced") && agent.slot().equals("Hades"))) {
            return tasks.quarry(8 - inv.countItem(Items.COBBLESTONE));
        }
        if (!pick && (preference.equals("tools") || preference.equals("stone"))) {
            if (boards + logs * 4 < 9) return tasks.forage(agent, player, Math.ceilDiv(9 - boards - logs * 4, 4), retries);
            if (boards < 9) return tasks.craft("planks", Math.ceilDiv(9 - boards, 4));
            return new ToolWork(tasks);
        }
        if (preference.equals("balanced")) {
            if (boards + logs * 4 < 12) return tasks.forage(agent, player, Math.ceilDiv(12 - boards - logs * 4, 4), retries);
            if (boards < 8) return tasks.craft("planks", Math.ceilDiv(8 - boards, 4));
        }
        return null;
    }

    @Override public void close() { writer.finish(Map.copyOf(homes)); }

    private static final class ToolWork extends JobSteps {
        private final Tasks tasks;
        private int step;
        ToolWork(Tasks tasks) { this.tasks = tasks; }
        @Override String name() { return "making a wooden pickaxe"; }
        @Override Skill next(EntityPlayerMPFake player) {
            return switch (step++) {
                case 0 -> tasks.craft("crafting_table", 1);
                case 1 -> tasks.craft("sticks", 1);
                case 2 -> tasks.place("crafting_table", player.blockPosition().south(2));
                case 3 -> tasks.craft("wooden_pickaxe", 1);
                default -> null;
            };
        }
    }
}
