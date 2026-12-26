package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Only the setup knows the pond layout. No destination or sight is passed to the escape. */
public final class WetPocketProbe implements SiteLab {
    private static final BlockPos PAD = new BlockPos(200, SiteStage.FLOOR, 198);
    private static final BlockPos LIP = PAD.north().above(2);
    private final Agent worker = new Agent("Atlas", "Atlas");
    private final String scene = System.getProperty("olympus.test.labCase", "pond");
    private final int rows = switch (scene) {
        case "pond", "fence" -> 5;
        case "open" -> 11;
        default -> throw new IllegalArgumentException("Use -PlabCase=pond, fence or open");
    };
    private final boolean open = scene.equals("open");
    private Tasks tasks;
    private HoleExit escape;
    private Tasks.Completion end;
    private int row = -6, staged, started;
    private boolean coverage, deferred;
    private String observed;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, worker);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(worker, p), "Lost survival worker");
        int now = server.getTickCount();
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
            if (row <= rows + 1) {
                stage(p.level(), row++);
                return false;
            }
            SiteStage.put(p, PAD);
            SiteStage.give(p, "dirt", 1);
            staged = now;
            return false;
        }
        if (now - staged < 20) return false;
        if (escape == null) {
            check(p.onGround() && PAD.equals(HoleSight.feet(p)) && !tasks.busy(worker), "Unsettled pad");
            observe(p);
            escape = new HoleExit(tasks.claims(), null).stroll();
            started = now;
            tasks.start(worker, p, UUID.randomUUID(), escape, result -> end = result);
            return false;
        }
        int age = now - started;
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.DIRT);
        var feet = HoleSight.feet(p);
        String trace = "case=" + scene + " age=" + age + " at=" + feet + " used=" + used + " placed=" + escape.placed()
                + " cuts=" + escape.cuts() + " detail=" + escape.detail() + " " + observed;
        check(age <= 240 && !p.isInLiquid() && p.getAirSupply() == SwimPlan.MAX_AIR && p.getHealth() == p.getMaxHealth()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0 && escape.cuts() == 0
                && p.getInventory().countItem(Items.DIRT) == 1 - used && used <= (open ? 0 : 1), trace);
        if (end == null) {
            check(tasks.assigned(worker, escape), "Lost assignment " + trace);
            if (age == 1 && PAD.equals(escape.start()) && PAD.equals(feet) && used == 0) deferred = true;
            return false;
        }
        check(coverage && deferred && PAD.equals(escape.start()) && p.onGround() && escape.placed() == used,
                "Missing first-stroll coverage " + trace);
        if (open) {
            check(end.status().equals("failed") && end.detail().equals("nowhere to step to")
                    && PAD.equals(feet) && escape.exit() == null && escape.hole().isEmpty(), "Expected refusal " + trace);
        } else {
            check(end.status().equals("succeeded") && LIP.equals(escape.exit()) && LIP.equals(feet)
                    && used == 1 && p.level().getBlockState(PAD).is(Blocks.DIRT)
                    && p.level().getBlockState(feet.below()).is(Blocks.COBBLESTONE), "Missing paid exit " + trace);
        }
        Olympus.LOG.info("LAB_RESULT wetPocket {} damage=0 dry=true", trace);
        return true;
    }

    // One setup row per tick. Fences match the unit geometry. Cobwebs block ordinary walking
    // without putting a solid rail between the observer and the pond's retaining blocks.
    private void stage(ServerLevel level, int z) {
        level.getChunkAt(PAD.south(z));
        if (z < 0) {
            for (int x = -5; x <= 5; x++) for (int y = 0; y < 2; y++)
                level.setBlock(PAD.offset(x, y, z), Blocks.COBBLESTONE.defaultBlockState(), 2);
            return;
        }
        var rim = scene.equals("fence") ? Blocks.OAK_FENCE : Blocks.COBWEB;
        for (int x = -4; x <= 4; x++) {
            var at = PAD.offset(x, 0, z);
            if (at.equals(PAD)) continue;
            if (Math.abs(x) <= 3 && z > 0 && z <= rows)
                level.setBlockAndUpdate(at.below(), Blocks.WATER.defaultBlockState());
            else level.setBlockAndUpdate(at, rim.defaultBlockState());
        }
    }

    /** A separate bounded observation for diagnostics. The production skill starts with empty memory. */
    private void observe(EntityPlayerMPFake p) {
        var rules = HoleExit.ordinary(tasks.claims());
        var sight = new HoleSight(p, tasks.claims(), rules, new HashMap<>(), Set.of(), Map.of());
        var feet = HoleSight.at(HoleSight.feet(p));
        var support = sight.kind(PAD.below());
        var wide = HolePlan.pocket(sight, feet, HolePlan.WIDE);
        boolean enclosed = HolePlan.enclosedShore(sight, feet, wide);
        var first = HolePlan.pocket(sight, feet);
        var walk = HolePlan.away(sight, feet, 0, 0);
        int wet = 0;
        HolePlan.At missing = null;
        for (var cell : wide.cells()) if (sight.kind(cell) == Kind.WET) {
            wet++;
            for (var side : HolePlan.Side.values()) {
                var edge = cell.relative(side);
                if (missing == null && sight.kind(edge) == Kind.UNKNOWN) missing = edge;
            }
        }
        boolean bank = sight.kind(LIP.below()) == Kind.FIRM && sight.kind(LIP) == Kind.OPEN
                && sight.kind(LIP.above()) == Kind.OPEN;
        observed = "first=" + first.cells().size() + " wide=" + wide.cells().size() + " wet=" + wet
                + " room=" + wide.room() + " doubt=" + wide.doubt() + " brink=" + wide.brink() + " unseenEdge=" + missing
                + " walk=" + walk.size() + " enclosed=" + enclosed + " bank=" + bank + " rays=" + sight.rays();
        Olympus.LOG.info("LAB_PROGRESS wetPocket case={} {}", scene, observed);
        coverage = support == Kind.FIRM && bank && first.room() && walk.isEmpty() && HolePlan.besideWater(sight, feet)
                && sight.place(PAD) && HoleSight.supply(p, rules::maySpend) == 1
                && (open ? wide.room() && !enclosed : enclosed && wet == 35 && wide.cells().size() == 36);
    }
}
