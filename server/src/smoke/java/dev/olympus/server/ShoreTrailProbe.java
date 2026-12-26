package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** A dry switchback on a shore. The crew learns every link by walking down it. */
public final class ShoreTrailProbe implements SiteLab {
    private static final BlockPos TOE = new BlockPos(168, SiteStage.FLOOR, 104);
    private static final BlockPos SIDE = TOE.west(), LIP = TOE.north().above(), TOP = LIP.north().above();
    private static final BlockPos CORNER = TOP.east(2), HOME = CORNER.south(16);
    private static final List<BlockPos> OUT = List.of(HOME, CORNER, TOP, LIP, LIP.west(), SIDE, TOE);
    private final boolean control = switch (System.getProperty("olympus.test.labCase", "trail")) {
        case "trail" -> false;
        case "treads" -> true;
        default -> throw new IllegalArgumentException("Choose trail or treads");
    };
    private final Agent scout = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private Tasks.Completion end;
    private TrailWalk trail;
    private Vec3 previous;
    private int age, index, turn, lastAt = -1, lastTarget = -1;
    private boolean side, raised;

    @Override public int limit() { return 2400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
            return false;
        }
        if (age == 0 && !SiteStage.here(server, List.of(scout))) return false;
        var p = SiteStage.player(server, scout);
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Missing survival scout");
        if (++age == 1) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            server.tickRateManager().setTickRate(100);
        }
        if (age <= 29) row(server.overworld(), age - 9);
        if (age == 30) {
            SiteStage.put(p, HOME);
            SiteStage.kit(p, Map.of());
        }
        if (age < 55) return false;
        var feet = p.blockPosition();
        check(age < limit() - 5 && p.getHealth() == p.getMaxHealth() && p.getInventory().isEmpty()
                && !p.isInLiquid() && (previous == null || previous.distanceToSqr(p.position()) < 1),
                "Unsafe or stalled at " + p.position() + " leg=" + index);
        previous = p.position();
        if (turn > 0) {
            if (p.onGround() && SIDE.equals(feet)) side = true;
            if (p.onGround() && TOP.equals(feet)) raised = true;
            if (trail != null) observe(p);
        }
        if (age != 55 && end == null) return false;
        if (end != null) check(end.status().equals("succeeded"), "Failed at " + previous + " leg=" + index
                + " at=" + lastAt + " target=" + lastTarget + " side=" + side + " top=" + raised + " " + end);
        if (trail != null) {
            check(lastAt > 0 && side && raised && p.onGround() && HOME.distSqr(feet) <= 25,
                    "Trail ended short at " + previous);
            trail = null;
            index = 0;
        } else {
            check(p.onGround() && OUT.get(index).equals(feet), "Missed tread " + OUT.get(index) + " at " + previous);
            if (turn > 0 && index == 0) {
                Olympus.LOG.info("SHORE_TRAIL_HOME control={} elapsed={} feet={} side={} top={}",
                        control, age - turn, previous, side, raised);
                check(side && raised, "Missed the side step or crest");
                return true;
            }
            if (feet.equals(TOE)) {
                turn = age;
                Olympus.LOG.info("SHORE_TRAIL_TURN control={} age={} feet={} home={}", control, age, previous, HOME);
                if (!control) {
                    trail = TrailWalk.toward(p, Vec3.atBottomCenterOf(HOME), 2.5);
                    check(trail != null, "No return search");
                    return start(p, trail);
                }
            }
            index += turn == 0 ? 1 : -1;
        }
        return start(p, new Walk(OUT.get(index), .22));
    }

    private boolean start(EntityPlayerMPFake p, Skill action) {
        end = null;
        tasks.start(scout, p, UUID.randomUUID(), action, result -> end = result);
        return false;
    }

    private void observe(EntityPlayerMPFake p) {
        List<Footpaths.Stand> route = field(TrailWalk.class, trail, "route");
        if (route == null) return;
        int at = field(TrailWalk.class, trail, "at"), target = field(TrailWalk.class, trail, "target");
        if (lastAt < 0) {
            Olympus.LOG.info("SHORE_TRAIL_ROUTE stands={}", route);
            check(route.size() > 10 && route.getFirst().equals(new Footpaths.Stand(TOE.getX(), TOE.getY(), TOE.getZ())),
                    "Missing physical outbound history");
        }
        if (lastAt == at && lastTarget == target) return;
        Olympus.LOG.info("SHORE_TRAIL_LEG age={} feet={} ground={} at={} stand={} target={} next={} side={} top={}",
                age, previous, p.onGround(), at, route.get(at), target, route.get(target), side, raised);
        lastAt = at;
        lastTarget = target;
    }

    // Setup only. Two blocks of clearance over TOE prevent a jump straight up to LIP.
    // Walk west at grade first, then climb twice. Water isolates the parallel upper path.
    private static void row(ServerLevel level, int z) {
        for (int x = -8; x <= 9; x++) {
            var column = TOE.offset(x, 0, z);
            level.getChunk(column.getX() >> 4, column.getZ() >> 4);
            int rise = -2;
            if (z == 0 && (x == -1 || x == 0)) rise = 0;
            // A settled descent onto SIDE can leave the heels just over its south edge.
            // Support that footprint with a dead end. TOE still opens only to the west.
            if (column.equals(SIDE.south())) rise = 0;
            if (z == -1 && (x == -1 || x == 0)) rise = 1;
            if (z == -2 && x >= 0 && x <= 2 || x == 2 && z >= -2 && z <= 15) rise = 2;
            for (int y = Math.min(rise, 0); y < Math.max(rise, 0); y++)
                level.setBlock(column.above(y), (rise < 0 ? Blocks.WATER : Blocks.STONE).defaultBlockState(), 2 | 16);
            if (column.equals(TOE)) level.setBlock(column.above(2), Blocks.STONE.defaultBlockState(), 2 | 16);
        }
    }
}
