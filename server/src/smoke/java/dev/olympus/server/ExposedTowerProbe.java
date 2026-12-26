package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Retry the exposed post, or pay for two steps to a visible bank with -PlabCase=ledge. */
public final class ExposedTowerProbe implements SiteLab {
    private static final int HEIGHT = 10, STOCK = 32;
    private static final BlockPos TOP = new BlockPos(200, SiteStage.FLOOR + HEIGHT, 200);
    private final Agent hand = new Agent("Atlas", "Atlas");
    private final boolean ledge = switch (System.getProperty("olympus.test.labCase", "wall")) {
        case "wall" -> false;
        case "ledge" -> true;
        default -> throw new IllegalArgumentException("Use -PlabCase=wall or ledge");
    };
    private Tasks tasks;
    private HoleExit escape;
    private Tasks.Completion end;
    private int staged, started, tries;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, hand);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(hand, p), "Lost survival worker");
        int now = server.getTickCount();
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
            stage(p);
            staged = now;
            return false;
        }
        if (now - staged < 20) return false;
        if (escape == null) {
            started = now;
            attempt(p);
        }
        int age = now - started;
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.DIRT);
        var feet = HoleSight.feet(p);
        String trace = "try=" + tries + " ticks=" + age + " at=" + feet + " used=" + used
                + " placed=" + escape.placed() + " cuts=" + escape.cuts() + " detail=" + escape.detail();
        check(age <= (ledge ? 240 : 60) && p.getHealth() == p.getMaxHealth() && !p.isInLiquid()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0
                && escape.cuts() == 0 && p.getInventory().countItem(Items.SPRUCE_STAIRS) == 19, trace);
        check(used <= (ledge ? 2 : 0) && p.getInventory().countItem(Items.DIRT) == STOCK - used
                && (ledge || p.onGround() && feet.equals(TOP)), trace);
        if (end == null) {
            check(tasks.assigned(hand, escape), "Interrupted " + trace);
            return false;
        }
        check(TOP.equals(escape.start()) && p.onGround() && used == escape.placed(), trace);
        if (ledge) {
            check(end.status().equals("succeeded") && TOP.east().above(3).equals(feet) && feet.equals(escape.exit())
                    && used == 2 && p.level().getBlockState(TOP).is(Blocks.DIRT)
                    && p.level().getBlockState(TOP.above()).is(Blocks.DIRT), "Missing paid landing " + trace);
        } else {
            check(end.status().equals("failed") && HoleExit.SHUT.equals(end.detail()) && escape.exit() == null,
                    "Expected safe refusal " + trace);
            if (tries < 3) {
                attempt(p);
                return false;
            }
        }
        Olympus.LOG.info("LAB_RESULT exposedTower ledge={} {} damage=0 stairs=19", ledge, trace);
        return true;
    }

    // Test-only geometry and pack. The live log established just the last three samples on each side.
    private void stage(EntityPlayerMPFake p) {
        var level = p.level();
        level.getChunkAt(TOP);
        var stone = Blocks.COBBLESTONE.defaultBlockState();
        for (int y = -HEIGHT; y < 0; y++) level.setBlock(TOP.above(y), stone, 2);
        for (int y = -HEIGHT; y < (ledge ? 3 : 36); y++) level.setBlock(TOP.east().above(y), stone, 2);
        if (ledge) for (int x = 1; x <= 6; x++) for (int z = -3; z <= 3; z++)
            level.setBlock(TOP.offset(x, 2, z), stone, 2);
        SiteStage.put(p, TOP);
        SiteStage.give(p, "dirt", STOCK);
        SiteStage.give(p, "spruce_stairs", 19);
    }

    private void attempt(EntityPlayerMPFake p) {
        check(p.onGround() && TOP.equals(HoleSight.feet(p)) && !tasks.busy(hand), "Unsettled post");
        var rules = HoleExit.ordinary(tasks.claims());
        var sight = new HoleSight(p, tasks.claims(), rules, new HashMap<>(), Set.of(), Map.of());
        var feet = HoleSight.at(TOP);
        var pocket = HolePlan.pocket(sight, feet);
        check(pocket.cells().size() == 1 && HolePlan.edges(sight, feet) == 3 && sight.kind(TOP.below()) == Kind.FIRM
                && HoleSight.supply(p, rules::maySpend) == STOCK && sight.place(TOP) && sight.place(TOP.above()),
                "Expected a supported isolated cell with three drops and available stock");
        for (var side : Direction.Plane.HORIZONTAL) for (int up = 0; up <= 2; up++) {
            var pos = TOP.relative(side).above(up);
            check(sight.kind(pos) == (side == Direction.EAST ? Kind.FIRM : Kind.OPEN)
                    && sight.cut(pos) == HolePlan.NEVER, "Unexpected wall observation at " + pos);
        }
        for (int up = 3; up <= 4; up++)
            check(sight.kind(TOP.east().above(up)) == (ledge ? Kind.OPEN : Kind.FIRM), "Unseen rim at +" + up);
        // The observation above is diagnostic only. Each actual exit starts with its own empty memory.
        tries++;
        Olympus.LOG.info("LAB_PROGRESS exposedTower try={} cells={} edges=3 east={} rim={} stock={} rays={}",
                tries, pocket.cells().size(), sight.kind(TOP.east()), sight.kind(TOP.east().above(3)), STOCK, sight.rays());
        end = null;
        escape = new HoleExit(tasks.claims(), null);
        tasks.start(hand, p, UUID.randomUUID(), escape, result -> end = result);
    }
}
