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

/** Disposable return only. Stage the outbound trail and turn, never a failed walk, bank or swim. */
public final class SpruceShoreProbe implements SiteLab {
    private static final BlockPos TURN = new BlockPos(200, SiteStage.FLOOR, 200);
    private static final BlockPos SLOPE = TURN.offset(7, 4, 19), RIDGE = TURN.offset(6, 9, 22);
    private static final BlockPos BANK = TURN.south(27), HOME = TURN.south(44);
    private static final List<BlockPos> GOALS = List.of(SLOPE, SLOPE, RIDGE, HOME);
    private static final Field CHILD = field(MaterialTrip.class, "child"), STALLS = field(MaterialTrip.class, "stalls");
    private static final Field SWIM = field(Walk.class, "swim");
    private final Agent scout = new Agent("Atlas", "Atlas");
    private Tasks tasks;
    private SchematicBuild site;
    private MaterialTrip trip;
    private Tasks.Completion end;
    private Walk walk;
    private Swim crossing;
    private int age, walks, wet;
    private boolean midstream, landed;

    @Override public int limit() { return 2_000; }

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
            SiteStage.put(p, HOME);
            SiteStage.kit(p, Map.of());
        }
        if (age >= 61 && age <= 91) channelRow(p.level(), age - 65);
        try {
            if (age == 95) stageReturn(p);
            if (age == 115) {
                check(p.onGround() && !p.isInLiquid() && TURN.equals(p.blockPosition()), "Unsettled shore");
                tasks.start(scout, p, UUID.randomUUID(), trip, result -> end = result);
            }
            if (age < 115) return false;
            check(p.getInventory().countItem(Items.SPRUCE_LOG) == 0 && p.getAirSupply() >= SwimPlan.SAFE_FLOOR
                    && p.getHealth() == p.getMaxHealth(), "Unexpected cargo, damage or low air at " + p.blockPosition());
            if (end == null) {
                observe(p);
                return false;
            }
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
        tasks.claims().releaseYard(site);
        check(walks == 4 && midstream && landed && p.onGround() && !p.isInLiquid() && HOME.distSqr(p.blockPosition()) <= 9
                && !site.atSiteFloor(p.blockPosition()) && end.status().equals("failed")
                && end.detail().startsWith("returned without spruce_log from "),
                "Expected a dry, empty return at departure, got " + end + " walks=" + walks + " at=" + p.blockPosition());
        Olympus.LOG.info("LAB_RESULT spruce-shore stagedTrail=true stagedFailures=0 missed=3 walks={} wetTicks={} lowestAir={} bank={} at={} gained=0 ticks={}",
                walks, wet, crossing.lowestAir(), crossing.exit(), p.blockPosition(), age - 115);
        return true;
    }

    // One row per setup tick. Two raised, unapproachable footfalls to the side
    // of the clear channel. Only the longer bearing can see as far as the flush bank.
    private static void channelRow(ServerLevel level, int z) {
        for (int x = -26; x <= 26; x++) {
            var at = TURN.offset(x, 0, z);
            if (at.equals(TURN)) continue;
            var top = at.equals(SLOPE.atY(at.getY())) ? SLOPE : at.equals(RIDGE.atY(at.getY())) ? RIDGE : null;
            for (int y = -3; y < (top == null ? 0 : top.getY() - at.getY()); y++)
                level.setBlock(at.above(y), (top == null ? Blocks.WATER : Blocks.STONE).defaultBlockState(), 2);
        }
    }

    @SuppressWarnings("unchecked")
    private void stageReturn(EntityPlayerMPFake p) throws IllegalAccessException {
        check(p.onGround() && HOME.equals(p.blockPosition()), "Missing departure");
        var corner = HOME.east(8).below(2);
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-shore.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, corner, List.of(scout), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 47, corner, corner.above(2), 0);
        // TEST ONLY. No outbound journey is claimed. All writes precede Tasks.start.
        var trail = (List<BlockPos>) field(MaterialTrip.class, "path").get(trip);
        check(trail.equals(List.of(HOME)) && STALLS.getInt(trip) == 0, "Unexpected initial route");
        trail.addAll(List.of(RIDGE, SLOPE, TURN));
        field(MaterialTrip.class, "returning").setBoolean(trip, true);
        SiteStage.put(p, TURN);
        Olympus.LOG.info("SHORE_SETUP stagedOutbound=true stagedFailures=0 from={} departure={} site={}", TURN, HOME, site.arrival(TURN));
    }

    private void observe(EntityPlayerMPFake p) throws IllegalAccessException {
        var child = CHILD.get(trip);
        if (child == null) return;
        check(child instanceof Walk, "Unexpected return child " + child);
        if (child != walk) {
            walk = (Walk) child;
            int misses = STALLS.getInt(trip);
            check(walks < GOALS.size() && misses == walks && TURN.equals(p.blockPosition())
                    && walk.distance(Vec3.atBottomCenterOf(GOALS.get(walks))) == 0,
                    "Wrong walk " + (walks + 1) + " misses=" + misses + " " + walk.detail());
            Olympus.LOG.info("SHORE_WALK attempt={} observedMisses={} goal={}", walks + 1, misses, GOALS.get(walks));
            walks++;
        }
        var swim = (Swim) SWIM.get(walk);
        if (swim != null && swim != crossing) {
            check(walks == 4 && crossing == null && p.onGround() && TURN.equals(p.blockPosition())
                    && p.getAirSupply() == SwimPlan.MAX_AIR && BANK.equals(swim.exit())
                    && BANK.equals(WaterCrossing.bank(p, BANK.getX(), BANK.getZ(), BANK.getY() - 1)),
                    "No fresh visible fourth-walk bank at " + p.blockPosition() + " exit=" + swim.exit());
            crossing = swim;
        }
        if (p.isInWater()) {
            check(swim != null && Swim.deliberate(p), "Unplanned water entry");
            wet++;
            if (Math.abs(p.getBlockZ() - TURN.getZ() - 13) <= 2) midstream = true;
        }
        if (crossing != null && swim == null && !landed) {
            check(midstream && p.onGround() && !p.isInLiquid() && BANK.distSqr(p.blockPosition()) <= 16
                    && crossing.detail().startsWith("out of the water at ") && crossing.lowestAir() >= SwimPlan.SAFE_FLOOR,
                    "Unsafe swim finish " + crossing.detail() + " at " + p.blockPosition());
            landed = true;
        }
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
