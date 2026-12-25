package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The yardstick itself. A server player on physical inputs walks, sprints, sneaks, jumps, climbs a pillar, drops, lays a row
 * walking backwards and breaks blocks, and the scene compares that with the numbers {@link PlayerPace} counts with. Then it
 * prints for the houses of {@link PaceProbe} and {@link CrewPaceProbe} what one player and a team of players would need.
 * There is no crew in here. Those two scenes print theirs beside the same yardstick.
 */
public final class HumanPaceProbe implements SiteLab {
    private static final int FEET = SiteStage.FLOOR, ROW = 24, RISES = 12, DEEP = 4;

    /** One thing measured by one player on a lane of its own. {@code step} returns the result once it has one. */
    private interface Step { Double tick(EntityPlayerMPFake p, int age); }
    private record Trial(String name, Map<String, Integer> pack, Consumer<ServerLevel> stage, Vec3 from, float yaw, float pitch, Step step) {}
    private static final class Turn {
        final Trial trial;
        int age = -30;
        Turn(Trial trial) { this.trial = trial; }
    }

    private final ArrayDeque<Trial> waiting = new ArrayDeque<>();
    private final Map<Agent, Turn> running = new HashMap<>();
    private final Map<String, Double> found = new LinkedHashMap<>();
    private final List<Agent> crew = Roster.SLOTS.subList(0, 8).stream().map(slot -> new Agent(slot, slot)).toList();
    private boolean ready;
    private int ticks;

    @Override public int limit() { return 8_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(200);
            for (var agent : crew) command.accept("spawn " + agent.alias());
            trials();
            return false;
        }
        if (!ready) {
            if (!SiteStage.here(server, crew)) return false;
            ready = true;
            for (var agent : crew) {
                command.accept("mode " + agent.alias() + " manual");
                command.accept("combat " + agent.alias() + " false");
            }
        }
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            var turn = running.get(agent);
            if (turn == null) {
                if (waiting.isEmpty()) continue;
                running.put(agent, turn = new Turn(waiting.removeFirst()));
            }
            var trial = turn.trial;
            var input = Survival.inputs(p);
            if (++turn.age < 0) {
                if (turn.age == -29) {
                    for (int x = -48; x <= 48; x += 16) p.level().getChunkAt(BlockPos.containing(trial.from).offset(x, 0, 0));
                    trial.stage.accept(p.level());
                    SiteStage.kit(p, trial.pack);
                    p.getInventory().setSelectedSlot(0);
                    input.stopAll();
                    p.snapTo(trial.from.x, trial.from.y, trial.from.z, trial.yaw, trial.pitch);
                    p.setDeltaMovement(Vec3.ZERO);
                    p.connection.resetPosition();
                }
                continue;
            }
            input.look(trial.yaw, trial.pitch);
            var result = trial.step.tick(p, turn.age);
            SiteStage.check(turn.age < 900, "No result for " + trial.name + " at " + p.position());
            if (result == null) continue;
            input.stopAll();
            found.put(trial.name, result);
            Olympus.LOG.info("LAB_LIMIT {}={}", trial.name, String.format(Locale.ROOT, "%.2f", result));
            running.remove(agent);
        }
        if (!running.isEmpty() || !waiting.isEmpty()) return false;
        var p = SiteStage.player(server, crew.getFirst());
        Olympus.LOG.info("LAB_LIMIT reach={} eyes={} safeFall={} step={}", p.blockInteractionRange(), p.getEyeHeight(), p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE),
                p.getAttributeValue(Attributes.STEP_HEIGHT));
        near("walk", PlayerPace.WALK, 0.05);
        near("pillar", PlayerPace.UP, 0.5);
        near("down", PlayerPace.DOWN, 1);
        near("held", PlayerPace.CLICK, 0.01);
        // Laying a row must not cost more than walking along it. PlayerPace counts on that.
        SiteStage.check(found.get("row") <= Math.max(PlayerPace.CLICK, PlayerPace.WALK) + 0.1, "A row laid on the way takes " + found.get("row") + " ticks a block");
        houses();
        return true;
    }

    private void near(String name, double expected, double slack) {
        SiteStage.check(Math.abs(found.get(name) - expected) <= slack, "PlayerPace counts " + expected + " ticks for " + name + ", the server says " + found.get(name));
    }

    /** What the yardstick says for every house of the two pace scenes. */
    private static void houses() {
        var all = new LinkedHashMap<String, Map<BlockPos, String>>();
        all.put("cottage", TwinPlans.cottage().blocks());
        all.put("pace-lodge", PaceProbe.lodge().blocks());
        for (var name : List.of("hut", "lodge", "keep")) all.put(name, CrewPaceProbe.house(name));
        all.forEach((name, blocks) -> {
            long count = blocks.values().stream().filter(TwinPlans::target).count();
            var line = new ArrayList<String>();
            for (int players : new int[]{1, 4, 8, 16}) {
                int needed = PlayerPace.ticks(blocks, players);
                line.add(players + ":" + needed + "t/" + Math.round(1000.0 * count / needed) + "per1000");
            }
            Olympus.LOG.info("LAB_RESULT player house={} blocks={} players:ticks/pace={} calmAlone={}-{}t", name, count, line, count * 1000 / PlayerPace.CALM_HIGH, count * 1000 / PlayerPace.CALM_LOW);
        });
    }

    // ---- What is measured ----

    private Vec3 lane() { return new Vec3(200.5, FEET, 8 * waiting.size() + 0.5); }

    private void trials() {
        // Ticks a cell over eighty ticks at full speed, eastwards.
        walk("walk", p -> Survival.inputs(p).setForward(1));
        walk("sprint", p -> Survival.inputs(p).setForward(1).setSprinting(true));
        walk("sneak", p -> Survival.inputs(p).setSneaking(true).setForward(1));
        walk("sprintjump", p -> Survival.inputs(p).setForward(1).setSprinting(true).start(ActionType.JUMP, Action.continuous()));

        // Up on one's own blocks: jump key held, a click as soon as the feet are a block higher.
        var foot = lane();
        var began = new int[2];
        waiting.add(new Trial("pillar", Map.of("dirt", 64), level -> {}, foot, 0, 90, (p, age) -> {
            if (age == 0) Survival.inputs(p).start(ActionType.JUMP, Action.continuous());
            var at = BlockPos.containing(foot).above(began[0]);
            if (p.getY() < at.getY() + 1) return null;
            if (!click(p, at.below(), Direction.UP, at)) return null;
            if (began[0]++ == 0) began[1] = age;
            return began[0] <= RISES ? null : (age - began[1]) / (double) RISES;
        }));

        // Down through a pillar with an iron shovel, attack key held. Carpet copies the client's pause after a block.
        var top = lane();
        waiting.add(new Trial("down", Map.of("iron_shovel", 1), level -> column(level, BlockPos.containing(top), 9), top.add(0, 9, 0), 0, 90, (p, age) -> {
            if (age == 0) Survival.inputs(p).start(ActionType.ATTACK, Action.continuous());
            return p.getY() > top.y + 0.01 || !p.onGround() ? null : age / 9.0;
        }));

        for (int high = 1; high <= 4; high++) {
            var ground = lane();
            int cells = high;
            waiting.add(new Trial("drop" + high, Map.of(), level -> {}, ground, 0, 0, (p, age) -> {
                // Set down in the air only now, so that the fall starts from rest.
                if (age == 0) { p.snapTo(ground.x, ground.y + cells, ground.z); p.setDeltaMovement(Vec3.ZERO); p.setOnGround(false); p.fallDistance = 0; return null; }
                if (!p.onGround() || p.getY() > ground.y + 0.01) return null;
                Olympus.LOG.info("LAB_LIMIT drop{} health lost={}", cells, p.getMaxHealth() - p.getHealth());
                return (double) age;
            }));
        }

        // Use key held on one spot of a wall that grows toward the player: only the pause between two blocks counts.
        var held = lane();
        var holding = new int[]{0, -1};
        waiting.add(new Trial("held", Map.of("cobblestone", 64), level -> level.setBlockAndUpdate(BlockPos.containing(held).offset(4, 1, 0), Blocks.STONE.defaultBlockState()), held, -90, 0, (p, age) -> {
            if (age == 0) Survival.inputs(p).start(ActionType.USE, Action.continuous());
            int left = p.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE), laid = 64 - left;
            if (laid > 0 && holding[1] < 0) holding[1] = age;
            return laid < 3 ? null : (age - holding[1]) / 2.0;
        }));

        // A row on the ground, walking backwards with the crosshair on the end of the row. Never faster than a held key.
        var row = lane();
        var laid = new int[]{0, 0, -PlayerPace.CLICK};
        waiting.add(new Trial("row", Map.of("cobblestone", 64), level -> level.setBlockAndUpdate(BlockPos.containing(row).offset(3, 0, 0), Blocks.STONE.defaultBlockState()), row, -90, 32, (p, age) -> {
            var end = BlockPos.containing(row).offset(3 - laid[0], 0, 0);
            // Back away from the end of the row while it is close, and wait for it when it is not.
            Survival.inputs(p).setForward(end.getX() - p.getX() < 2.4 ? -1 : 0);
            if (age - laid[2] < PlayerPace.CLICK || !click(p, end, Direction.WEST, end.west())) return null;
            laid[2] = age;
            if (laid[0]++ == 0) laid[1] = age;
            return laid[0] <= ROW ? null : (age - laid[1]) / (double) ROW;
        }));

        // From one break to the next with the key held, the client's pause included, and the first block alone.
        for (var cut : List.of("oak_log iron_axe", "oak_log stone_axe", "oak_log air", "stone iron_pickaxe", "stone stone_pickaxe", "cobblestone iron_pickaxe",
                "sand iron_shovel", "sand air", "dirt iron_shovel", "dirt stone_shovel", "sandstone iron_pickaxe")) {
            var part = cut.split(" ");
            var stand = lane();
            var broken = new int[2];
            // Four in a row behind each other, at the height of the eyes. Sand rests on stone.
            waiting.add(new Trial(part[0] + "/" + part[1], part[1].equals("air") ? Map.of() : Map.of(part[1], 1), level -> {
                for (int i = 1; i <= DEEP; i++) {
                    level.setBlockAndUpdate(BlockPos.containing(stand).offset(i, 0, 0), Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(BlockPos.containing(stand).offset(i, 1, 0), SiteStage.state("minecraft:" + part[0]));
                }
            }, stand, -90, 0, (p, age) -> {
                if (age == 0) Survival.inputs(p).start(ActionType.ATTACK, Action.continuous());
                if (!p.level().getBlockState(BlockPos.containing(stand).offset(broken[0] + 1, 1, 0)).isAir()) return null;
                if (broken[0]++ == 0) { broken[1] = age; Olympus.LOG.info("LAB_LIMIT first {} ticks={}", cut.replace(' ', '/'), age + 1); }
                return broken[0] < DEEP ? null : (age - broken[1]) / (double) (DEEP - 1);
            }));
        }
    }

    private void walk(String name, Consumer<EntityPlayerMPFake> keys) {
        var from = lane();
        var mark = new double[1];
        waiting.add(new Trial(name, Map.of(), level -> {}, from, -90, 0, (p, age) -> {
            if (age == 0) keys.accept(p);
            if (age == 20) mark[0] = p.getX();
            return age < 100 ? null : 80 / (p.getX() - mark[0]);
        }));
    }

    private static void column(ServerLevel level, BlockPos foot, int high) {
        for (int y = 0; y < high; y++) level.setBlockAndUpdate(foot.above(y), Blocks.DIRT.defaultBlockState());
    }

    /** A click counts only when the crosshair really is on that face, and only when the block then stands. */
    private static boolean click(EntityPlayerMPFake p, BlockPos on, Direction face, BlockPos made) {
        if (!(p.pick(p.blockInteractionRange(), 1, false) instanceof BlockHitResult hit) || !hit.getBlockPos().equals(on) || hit.getDirection() != face) return false;
        UseBlock.click(p, hit);
        return !p.level().getBlockState(made).isAir();
    }
}
