package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A teammate saw spruce leaves, but the only trunk is birch.
 * -PlabCase=vanished removes the crown after the sighting and before departure. */
public final class EmptyCrownProbe implements SiteLab {
    private static final Agent SCOUT = new Agent("Atlas", "Atlas"), MATE = new Agent("Hermes", "Hermes");
    private static final List<Agent> CREW = List.of(SCOUT, MATE);
    private static final String LOG = "spruce_log", LEAVES = "spruce_leaves";
    private static final BlockPos HOME = new BlockPos(244, SiteStage.FLOOR, 212), ROOT = HOME.south(160);
    private static final int WAIT = 2400;
    private final boolean vanished = "vanished".equals(System.getProperty("olympus.test.labCase"));
    private Claims claims;
    private ForageMap.Patch report;
    private MaterialTrip trip;
    private BlockPos leg;
    private int tick, staged, witnessed, started, guided, legs, completed, arrived, entries, exhausted, other;
    private int firstBare, retired, nextEligible;
    private boolean offeredAfterBare;

    @Override public int limit() { return 12_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        int now = server.getTickCount();
        if (++tick == 1) {
            check(level.getSeed() == 20261217L, "Requires the disposable flat SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var a : CREW) command.accept("spawn " + a.alias());
            return false;
        }
        if (trip == null) {
            check(tick < 1000, "Setup failed to witness the crown or settle the two players");
            if (!SiteStage.here(server, CREW)) return false;
            if (claims == null) {
                for (var a : CREW) command.accept("mode " + a.alias() + " manual");
                server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
                claims = StockProbe.tasks().claims();
                SiteStage.put(player(server, SCOUT), HOME);
                SiteStage.put(player(server, MATE), ROOT.east(6));
                for (var a : CREW) SiteStage.kit(player(server, a), Map.of("iron_axe", 1, "bread", 8));
                for (int y = 0; y < 3; y++) level.setBlockAndUpdate(ROOT.above(y), Blocks.BIRCH_LOG.defaultBlockState());
                crown(level, true);
                staged = now;
            } else if (report == null) {
                var mate = player(server, MATE);
                var seen = offer(mate, now);
                if (seen == null || now - staged < 20) return false;
                var at = new BlockPos(seen.x(), seen.y(), seen.z());
                check(leaf(seen) && seen.seen() >= staged && seen.distance(HOME.getX(), HOME.getZ()) > Sight.VIEW,
                        "Setup did not isolate the distant crown " + seen);
                // The normal shared report must exist before this independent sight check.
                if (!Sight.sees(mate, at)) return false;
                var state = level.getBlockState(at);
                check(state.is(Blocks.SPRUCE_LEAVES) && !state.getValue(BlockStateProperties.PERSISTENT), "Wrong crown");
                report = seen;
                witnessed = now;
                if (vanished) crown(level, false);
                // Finish staging both players at home. Only the travelling scout can refresh the report.
                SiteStage.put(mate, HOME.west(4));
                Olympus.LOG.info("CROWN_WITNESS vanished={} report={} from={}", vanished, report, HOME);
            } else if (now - witnessed >= 10) {
                var p = player(server, SCOUT);
                check(p.blockPosition().equals(HOME) && report.equals(offer(player(server, MATE), now)),
                        "Report changed before departure");
                trip = MaterialTrip.expedition(claims, p, LOG, 46, HOME.offset(-3, -1, -3), HOME.offset(3, 4, 3),
                        15 ^ (1 << Direction.WEST.get2DDataValue()));
                check(trip.heading() == Direction.WEST, "Wrong independent search heading");
                started = now;
            }
            return false;
        }

        var p = player(server, SCOUT);
        var mate = player(server, MATE);
        check(p != null && mate != null && p.isAlive() && p.getHealth() == p.getMaxHealth(), "Unsafe trial");
        check(now - started < 10_500, "No conclusive exhaustion at " + p.blockPosition() + " " + trip.detail()
                + " legs=" + completed + " entries=" + entries + " other=" + other);
        if (retired == 0) observe(p, mate, now);
        checkEmpty(p);
        if (retired == 0) {
            if (firstBare == 0 || now - firstBare < WAIT) return false;
            trip.stop(p);
            return result(mate, now);
        }
        // The solo trip has stopped. Sample actual session ticks without advancing the clock or marking a miss.
        var available = offer(mate, now);
        if (available != null && nextEligible == 0) nextEligible = now;
        if (now - retired < WAIT) return false;
        return result(mate, now);
    }

    private static void crown(ServerLevel level, boolean standing) {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
            level.setBlockAndUpdate(ROOT.offset(dx, 3, dz), standing ? Blocks.SPRUCE_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(dx) + Math.abs(dz)) : Blocks.AIR.defaultBlockState());
    }

    private static boolean leaf(ForageMap.Patch patch) {
        return patch != null && patch.item().equals(LEAVES) && patch.y() == ROOT.getY() + 3
                && (patch.x() >> 3) == (ROOT.getX() >> 3) && (patch.z() >> 3) == (ROOT.getZ() >> 3);
    }

    // A named lookup is read-only. Do not ask the generic timber chart or reserve a second trip.
    private ForageMap.Patch offer(EntityPlayerMPFake mate, int now) {
        return claims.vision.forage.lead(LOG, mate.getBlockX(), mate.getBlockZ(),
                HOME.getX(), HOME.getZ(), MaterialTrip.KNOWN, now);
    }

    private void observe(EntityPlayerMPFake p, EntityPlayerMPFake mate, int now) {
        Skill before = field(MaterialTrip.class, trip, "child");
        var outcome = Solo.tick(trip, p);
        Skill after = field(MaterialTrip.class, trip, "child");
        ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
        var feet = p.blockPosition();
        double gap = report.distance(feet.getX(), feet.getZ());
        if (lead != null && guided == 0) {
            check(report.equals(lead) && gap > Sight.VIEW, "Wrong report selected " + lead);
            guided = now;
            Olympus.LOG.info("CROWN_GUIDED age={} feet={} gap={} report={}", now - started, feet, gap, lead);
        }
        if (leg != null && before != after) {
            boolean reached = feet.atY(leg.getY()).distSqr(leg) <= 16;
            if (reached) completed++;
            if (legs <= 8) Olympus.LOG.info("CROWN_LEG n={} age={} goal={} reached={} feet={} gap={}",
                    legs, now - started, leg, reached, feet, gap);
            leg = null;
        }
        Enum<?> step = field(MaterialTrip.class, trip, "step");
        if (after instanceof Walk && after != before && lead != null && step.name().equals("OUT")) {
            leg = field(MaterialTrip.class, trip, "leg");
            legs++;
        }
        if (arrived == 0 && p.onGround() && !p.isInLiquid() && gap <= (vanished ? 3.5 : 16)) {
            arrived = now;
            Olympus.LOG.info("CROWN_ARRIVAL age={} feet={} gap={} completed={} legs={}", now - started, feet, gap, completed, legs);
        }
        var replacement = offer(mate, now);
        if (after instanceof Gather && after != before) {
            OutcropSight.Find target = field(MaterialTrip.class, trip, "target");
            check(!vanished && target != null && target.state().is(Blocks.SPRUCE_LEAVES)
                    && !target.state().getValue(BlockStateProperties.PERSISTENT), "Unexpected tree survey " + target);
            entries++;
            Olympus.LOG.info("CROWN_ENTER age={} n={} feet={} hit={} replacement={}", now - started, entries, feet,
                    target.pos(), replacement);
        }
        if (before instanceof Gather gather && before != after) {
            check(gather.collected() == 0, "Credited a nonexistent spruce");
            if (gather.bare()) {
                exhausted++;
                if (firstBare == 0) {
                    firstBare = now;
                    offeredAfterBare = leaf(replacement);
                }
            } else other++;
            Olympus.LOG.info("CROWN_EMPTY age={} n={} bare={} reason={} feet={} lead={} replacement={}", now - started,
                    entries, gather.bare(), gather.detail(), feet, lead, replacement);
        }
        if (replacement == null) {
            check(guided > 0 && completed > 0 && arrived > 0 && (vanished ? gap <= 3.5 : firstBare > 0),
                    "Lost report before an empty survey or close recheck at " + feet + " gap=" + gap + " other=" + other);
            retired = now;
            Olympus.LOG.info("CROWN_RETIRED age={} gap={} entries={} exhausted={} other={} replacement=none",
                    now - started, gap, entries, exhausted, other);
            trip.stop(p);
        } else {
            check(leaf(replacement), "Unexpected fresh source " + replacement);
            check(outcome == Skill.Outcome.RUNNING && !trip.homebound(), "Left before retirement at " + feet
                    + " surveys=" + entries + " bare=" + exhausted + " other=" + other + " " + trip.detail());
        }
    }

    private static void checkEmpty(EntityPlayerMPFake p) {
        var stats = p.getStats();
        for (var block : List.of(Blocks.SPRUCE_LOG, Blocks.BIRCH_LOG))
            check(stats.getValue(Stats.BLOCK_MINED, block) == 0 && stats.getValue(Stats.ITEM_PICKED_UP, block.asItem()) == 0
                    && p.getInventory().countItem(block.asItem()) == 0, "Cut or collected " + block);
    }

    private boolean result(EntityPlayerMPFake mate, int now) {
        var available = offer(mate, now);
        Olympus.LOG.info("CROWN_RESULT vanished={} legs={}/{} arrived={} entries={} exhausted={} other={} " +
                        "immediateAfterBare={} retired={} cooldown={} replacement={} age={}",
                vanished, completed, legs, arrived - started, entries, exhausted, other, offeredAfterBare,
                retired == 0 ? -1 : retired - started, nextEligible == 0 ? -1 : nextEligible - retired, available, now - started);
        check(guided > 0 && completed > 0 && arrived > 0, "Did not reach the reported area");
        check(vanished ? entries == 0 : exhausted > 0, "No conclusive empty check");
        check(retired > 0 && !offeredAfterBare, "Empty crown still offered to a teammate after an exhausted survey");
        check(nextEligible == retired + WAIT && leaf(available), "Wrong canopy cooldown");
        return true;
    }
}
