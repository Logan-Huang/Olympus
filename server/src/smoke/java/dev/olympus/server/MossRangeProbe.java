package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** The ninth ordinary crew search, without a sighting. Stop measuring at its first real turn. */
public final class MossRangeProbe implements SiteLab {
    private static final String MOSS = "moss_block";
    private static final Agent SCOUT = new Agent("Demeter", "Demeter");
    private static final BlockPos START = new BlockPos(200, SiteStage.FLOOR, 200);
    private Tasks tasks;
    private MaterialTrip trip;
    private Tasks.Completion end;
    private Vec3 origin, axis, previous;
    private BlockPos lastLeg;
    private int settle, age, legs, band, patience;
    private double peakForward, peakHorizontal, longestStep;

    @Override public int limit() { return 22_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(server.overworld().getSeed() == 20261217L, "Expected disposable flat SiteLab");
            server.tickRateManager().setTickRate(100);
            tasks = StockProbe.tasks();
            command.accept("spawn " + SCOUT.alias());
            return false;
        }
        var p = SiteStage.player(server, SCOUT);
        if (trip != null) return observe(p);
        if (p == null || !p.onGround()) return false;
        if (++settle == 1) {
            command.accept("mode " + SCOUT.alias() + " manual");
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of());
        } else if (settle == 20) {
            depart(server, p);
        }
        return false;
    }

    private void depart(MinecraftServer server, EntityPlayerMPFake p) {
        var map = tasks.claims().vision.forage;
        check(tasks.activeCount() == 0 && p.blockPosition().equals(START) && p.getHealth() == p.getMaxHealth()
                && p.getFoodData().getFoodLevel() == 20 && p.getInventory().isEmpty() && SchematicSupply.fieldReady(p)
                && map.localFirst(MOSS) && !map.sighted(MOSS, p.getBlockX(), p.getBlockZ(), MaterialTrip.KNOWN,
                server.getTickCount()), "Expected fresh, healthy scout without a lead");
        // Only prior departure history is staged. No observations, waypoints or search radius are supplied.
        int initial = p.getUUID().hashCode() ^ MOSS.hashCode();
        for (int i = 0; i < 8; i++) map.localDeparture(MOSS, map.heading(MOSS, initial));
        var site = START.offset(-1, 0, 6);
        var action = SchematicSupply.next(tasks, SCOUT, p, MOSS, 8, 0, SchematicRecipes.capture(server),
                site, site.offset(4, 3, 3));
        check(action instanceof MaterialTrip, "Expected a crew search, got " + action);
        trip = (MaterialTrip) action;
        BlockPos home = read("home");
        float yaw = read("yaw");
        int reach = read("reach");
        check(MOSS.equals(trip.item()) && home.equals(START) && !(boolean) read("wide")
                && (boolean) read("crew") && reach == 1024, "Unexpected crew search at " + home + " range=" + reach);
        origin = previous = p.position();
        axis = Vec3.directionFromRotation(0, yaw).normalize();
        try {
            var budget = MaterialTrip.class.getDeclaredMethod("patience");
            budget.setAccessible(true);
            patience = (int) budget.invoke(trip);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Cannot observe search patience", error);
        }
        Olympus.LOG.info("LAB_MOSS_RANGE_START origin={} home={} heading={} offset={} yaw={} axis={} reach={} patience={} hp={} food={}",
                origin, home.toShortString(), trip.heading(), map.offset(MOSS), yaw, axis, reach, patience,
                p.getHealth(), p.getFoodData().getFoodLevel());
        tasks.start(SCOUT, p, UUID.randomUUID(), trip, result -> end = result);
    }

    private <T> T read(String name) { return field(MaterialTrip.class, trip, name); }

    private boolean observe(EntityPlayerMPFake p) {
        if (p == null) throw new AssertionError("Lost scout at " + previous + " completion=" + end);
        age++;
        var at = p.position();
        var delta = at.subtract(origin);
        double forward = delta.dot(axis), horizontal = Math.hypot(delta.x, delta.z);
        peakForward = Math.max(peakForward, forward);
        peakHorizontal = Math.max(peakHorizontal, horizontal);
        longestStep = Math.max(longestStep, at.distanceTo(previous));
        previous = at;
        // A new compass leg may retry exactly the same cell.
        BlockPos leg = read("leg");
        if (leg != null && leg != lastLeg) {
            lastLeg = leg;
            legs++;
        }
        boolean stopped = trip.homebound() || end != null || age >= 20_000 || !p.isAlive() || p.isCreative() || p.isSpectator();
        if (!stopped && peakForward < (band + 1) * 256) return false;
        band = (int) peakForward / 256;
        // The crew report retains the first turn even after homeward resets the leg's stalls.
        Object report = read("moss");
        MaterialTrip.Turn turn = report == null ? null : field(report.getClass(), report, "turn");
        String lead = report == null ? "unknown" : field(report.getClass(), report, "lead");
        boolean seen = report != null && (boolean) field(report.getClass(), report, "seen");
        Olympus.LOG.info("LAB_MOSS_RANGE age={} ticks={} at={} forward={} horizontal={} peakForward={} peakHorizontal={} maxStep={} "
                        + "hp={} food={} legs={} leg={} step={} stalls={} failures={} vain={} patience={} spent={} "
                        + "lead={} seen={} turn={} stopped={} detail={} completion={}",
                age, read("ticks"), at, forward, horizontal, peakForward, peakHorizontal, longestStep,
                p.getHealth(), p.getFoodData().getFoodLevel(), legs, lastLeg, read("step"), read("stalls"), read("failures"),
                read("vain"), patience, read("spent"), lead, seen, turn, stopped, trip.detail(), end);
        check(report != null, "No crew search recorded, completion=" + end);
        check("none".equals(lead) && !seen && p.getInventory().countItem(Items.MOSS_BLOCK) == 0,
                "Unexpected lead or moss during open search at " + at);
        if (!stopped) return false;
        check(p.isAlive() && !p.isCreative() && !p.isSpectator() && trip.homebound() && turn != null
                && legs > 0 && (boolean) read("departed") && peakForward >= 1000 && longestStep < 2,
                "Unverified thousand-block walk, turn=" + turn
                + " forward=" + peakForward + " maxStep=" + longestStep + " detail=" + trip.detail() + " end=" + end);
        return true;
    }
}
