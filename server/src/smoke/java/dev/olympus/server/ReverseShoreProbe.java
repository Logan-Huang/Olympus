package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable return. Observe two real round trips for one waypoint, or a legitimate reverse to the next one. */
public final class ReverseShoreProbe implements SiteLab {
    private static final BlockPos NORTH = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos WEST = NORTH.offset(-18, 1, 42), SOUTH = NORTH.offset(11, 0, 41);
    private static final Field CHILD = field(MaterialTrip.class, "child"), STALLS = field(MaterialTrip.class, "stalls");
    private static final Field GOAL = field(Walk.class, "goal"), SKIRT = field(Walk.class, "skirt"), SWIM = field(Walk.class, "swim");
    private static final int START = 170;
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final boolean control = switch (System.getProperty("olympus.test.labCase", "cycle")) {
        case "cycle" -> false;
        case "newGoal" -> true;
        default -> throw new IllegalArgumentException("Use -PlabCase=cycle or newGoal");
    };
    private final BlockPos home = control ? NORTH.offset(17, 0, -3) : NORTH.offset(-62, 0, -6);
    private final BlockPos waypoint = control ? SOUTH : WEST;
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private SchematicBuild site;
    private List<BlockPos> trail;
    private Walk parent, skirt;
    private Vec3 previous;
    private int age, walks, crossings, pairs, wet, lowestAir = SwimPlan.MAX_AIR;
    private Leg active, south;
    private boolean midstream, reachedSouth, changedGoal;

    private record Leg(Swim swim, int walk, BlockPos parent, int depth, BlockPos detour, BlockPos from, BlockPos exit) {}

    @Override public int limit() { return 7_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
        }
        var p = SiteStage.player(server, scout);
        if (p == null && age == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost survival scout");
        if (++age == 40) command.accept("mode Atlas manual");
        if (age == 60) {
            SiteStage.put(p, home);
            SiteStage.kit(p, Map.of());
        }
        if (age >= 61 && age <= 137) row(p.level(), age - 78);
        try {
            if (age == 150) stage(p);
            if (age < START) return false;
            if (age == START) {
                check(p.onGround() && !p.isInLiquid() && NORTH.equals(p.blockPosition()), "Unsettled launch");
                tasks.start(scout, p, UUID.randomUUID(), trip, result -> end = result);
            }
            lowestAir = Math.min(lowestAir, p.getAirSupply());
            check(trip.homebound() && p.getInventory().countItem(Items.MANGROVE_LOG) == 0
                    && p.getHealth() == p.getMaxHealth() && lowestAir >= SwimPlan.SAFE_FLOOR
                    && (previous == null || previous.distanceToSqr(p.position()) < 1), "Unsafe return at " + p.position());
            previous = p.position();
            observe(p);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
        if (end != null) {
            check(!end.status().equals("succeeded"), "False empty return credit " + end);
            if (end.detail().startsWith("returned without "))
                check(dry(p) && home.distSqr(p.blockPosition()) <= 9, "False arrival " + p.position());
        }
        if (control ? end == null : pairs < 2) {
            if (end == null && age < limit() - 100) return false;
            throw new AssertionError("SHORE_SETUP_MISS control=" + control + " walks=" + walks + " crossings="
                    + crossings + " sameGoalPairs=" + pairs + " feet=" + p.position() + " end=" + end);
        }
        if (control) check(changedGoal && pairs == 0 && end.status().equals("failed")
                        && end.detail().startsWith("returned without mangrove_log from "),
                "SHORE_SETUP_MISS missing dry waypoint transition " + end);
        else if (end == null) tasks.cancel(scout, p); // Stop the disposable run after the second dry reversal.
        tasks.claims().releaseYard(site);
        Olympus.LOG.info("LAB_RESULT reverse-shore control={} sameGoalPairs={} changedGoal={} walks={} crossings={} wet={} lowestAir={} at={} ticks={}",
                control, pairs, changedGoal, walks, crossings, wet, lowestAir, p.blockPosition(), age - START);
        return true;
    }

    // TEST ONLY. Three-deep still channel. The direct western bank is one step too high for a swim.
    // In the cycle scene the western headland continues along the south rim. Leave the east
    // end and northern mainland open, without a short flush landing behind the shelf.
    private void row(ServerLevel level, int z) {
        // A short north spit lets ordinary recovery notice pacing after a reversal. A second
        // short skirt needs a fresh Walk. Keep the original wide home bank for newGoal.
        int northEnd = control ? 19 : 8;
        for (int x = -58; x <= 58; x++) {
            var at = NORTH.offset(x, 0, z);
            if (x <= -15 && z >= 41 || !control && z >= 58 && x <= 12) {
                level.setBlock(at, Blocks.STONE.defaultBlockState(), 2);
                continue;
            }
            if (x >= 0 && x <= northEnd && z >= -6 && z <= -3 || x >= 0 && x <= 3 && z >= -2 && z <= 0
                    || x >= 2 && x <= 16 && z >= 41 && z <= 44) continue;
            for (int d = 1; d <= 3; d++) level.setBlock(at.below(d), Blocks.WATER.defaultBlockState(), 2);
        }
    }

    @SuppressWarnings("unchecked")
    private void stage(EntityPlayerMPFake p) throws IllegalAccessException {
        check(dry(p) && home.equals(p.blockPosition()), "Unsettled departure");
        var corner = home.north(20).below(2);
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:mangrove_log"),
                new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-reverse.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, corner, List.of(scout), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        trip = MaterialTrip.expedition(tasks.claims(), p, "mangrove_log", 1, corner, corner.above(2), 0);
        // As in SpruceShoreProbe, only the outbound history and turn are staged, before Tasks.start.
        trail = (List<BlockPos>) field(MaterialTrip.class, "path").get(trip);
        check(trail.equals(List.of(home)) && STALLS.getInt(trip) == 0, "Unexpected departure");
        trail.addAll(List.of(waypoint, NORTH));
        field(MaterialTrip.class, "returning").setBoolean(trip, true);
        SiteStage.put(p, NORTH);
        Olympus.LOG.info("REVERSE_SETUP stagedTrail=true stagedFailures=0 control={} trail={}", control, trail);
    }

    private void observe(EntityPlayerMPFake p) throws IllegalAccessException {
        var child = CHILD.get(trip);
        var walk = child instanceof Walk w ? w : null;
        var side = walk == null ? null : (Walk) SKIRT.get(walk);
        if (walk != parent || side != skirt) {
            if (walk != null && walk != parent) walks++;
            parent = walk;
            skirt = side;
            Olympus.LOG.info("REVERSE_WALK age={} walk={} goal={} via={} misses={} depth={} feet={}",
                    age, walks, goal(parent), goal(skirt), STALLS.getInt(trip), trail.size(), p.blockPosition());
        }
        var swim = parent == null ? null : (Swim) SWIM.get(skirt == null ? parent : skirt);
        if (active != null && swim != active.swim()) {
            finishCrossing(p);
            active = null;
        }
        if (swim != null && active == null) {
            check(dry(p) && swim.exit() != null, "Missing dry departure or sighted bank");
            active = new Leg(swim, walks, goal(parent), trail.size(), goal(skirt), p.blockPosition(), swim.exit());
            midstream = false;
            Olympus.LOG.info("REVERSE_SWIM age={} walk={} goal={} via={} from={} exit={} air={}",
                    age, walks, active.parent(), active.detour(), active.from(), active.exit(), p.getAirSupply());
        }
        if (p.isInWater()) {
            check(active != null && Swim.deliberate(p), "Unplanned water entry at " + p.position());
            wet++;
            if (Math.abs(p.getBlockZ() - NORTH.getZ() - 20) <= 2) midstream = true;
        }
        if (control && south != null && dry(p) && SOUTH.distSqr(p.blockPosition()) <= 9) reachedSouth = true;
    }

    private void finishCrossing(EntityPlayerMPFake p) {
        var at = p.blockPosition();
        // A skirt can rejoin on dry ground before Swim's settling ticks finish. Count physical landings only.
        boolean landed = midstream && dry(p) && at.distSqr(active.exit()) <= 16 && active.exit().equals(active.swim().exit());
        Olympus.LOG.info("REVERSE_LAND age={} walk={} goal={} via={} at={} landed={} goalRange={} homeRange={} detail={}",
                age, active.walk(), active.parent(), active.detour(), at, landed, Math.sqrt(at.distSqr(active.parent())),
                Math.sqrt(at.distSqr(home)), active.swim().detail());
        if (!landed) {
            if (midstream) south = null;
            return;
        }
        crossings++;
        if (active.from().getZ() <= NORTH.getZ() && at.getZ() >= SOUTH.getZ()) {
            south = active.detour() == null && active.parent().equals(waypoint) && active.depth() == 2 ? active : null;
            return;
        }
        if (south == null || active.from().getZ() < SOUTH.getZ() || at.getZ() > NORTH.getZ()) return;
        // A real reversal must give back the progress to the parent within its four-block trail tolerance.
        // Only pair a main crossing with the detour of that very Walk, never with another return leg.
        if (active.walk() == south.walk() && active.parent().equals(south.parent()) && active.depth() == south.depth()
                && active.detour() != null && active.detour().getZ() < NORTH.getZ() + 10
                && Math.sqrt(at.distSqr(waypoint)) + 4 >= Math.sqrt(south.from().distSqr(waypoint))) {
            pairs++;
            Olympus.LOG.info("REVERSE_PAIR count={} age={} walk={} goal={} depth={} from={} via={} back={} home={}",
                    pairs, age, walks, active.parent(), active.depth(), south.from(), active.detour(), at, home);
        } else if (reachedSouth && active.walk() > south.walk() && active.parent().equals(home)
                && active.detour() == null && active.depth() == 1) changedGoal = true;
        south = null;
    }

    private static boolean dry(EntityPlayerMPFake p) { return p.onGround() && !p.isInLiquid(); }

    private static BlockPos goal(Walk walk) throws IllegalAccessException {
        return walk == null ? null : BlockPos.containing((Vec3) GOAL.get(walk));
    }

    private static Field field(Class<?> type, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
