package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Only the witness starts near the spruce. Neither trip gets a target. */
public final class CanopyHandoffProbe implements SiteLab {
    private static final Agent FIRST = new Agent("Atlas", "Atlas"), NEXT = new Agent("Apollo", "Apollo"),
            WITNESS = new Agent("Hermes", "Hermes");
    private static final List<Agent> CREW = List.of(FIRST, NEXT, WITNESS);
    private static final String LOG = "spruce_log";
    private static final int HEIGHT = 4;
    private static final BlockPos ROOT = new BlockPos(244, SiteStage.FLOOR, 372),
            SHELF = ROOT.south(169).above(7), RIDGE = SHELF.east(18).above(5), WEST = ROOT.west(144),
            GAP = ROOT.east(7).above();
    private final boolean returnHome = "return".equals(System.getProperty("olympus.test.labCase"));
    private final UUID firstId = UUID.randomUUID(), nextId = UUID.randomUUID();
    private Tasks tasks;
    private MaterialTrip first, next;
    private Tasks.Completion firstEnd, nextEnd, witnessEnd;
    private ForageMap.Patch report, witnessedStem, followedStem;
    private ForageMap.Dispatch owner;
    private Walk leg;
    private Gather gather;
    private BlockPos violation;
    private int staged, departed, witnessed, started, expires, stalls, blocked, released, fallback, guided, advanced, entered, cuts, mined;
    private int paid, back, halfway;
    private double legRange, closest = Double.POSITIVE_INFINITY;

    @Override public int limit() { return 6500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty(),
                    "Expected a fresh disposable SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(100);
            for (var a : CREW) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, CREW)) return false;
            terrain(level);
            SiteStage.put(player(server, FIRST), RIDGE);
            SiteStage.put(player(server, NEXT), WEST);
            SiteStage.put(player(server, WITNESS), GAP.south(7));
            SiteStage.kit(player(server, NEXT), Map.of("iron_axe", 1, "bread", 8));
            staged = now;
            return false;
        }
        var a = player(server, FIRST);
        var b = player(server, NEXT);
        if (first == null) {
            check(now - staged < 600, "Setup miss, unsettled before launch");
            if (!SiteStage.here(server, CREW) || now - staged < 20) return false;
            check(RIDGE.equals(a.blockPosition()) && WEST.equals(b.blockPosition()) && a.getInventory().isEmpty()
                    && GAP.south(7).equals(player(server, WITNESS).blockPosition())
                    && tasks.activeCount() == 0 && offer(now) == null, "Setup changed before launch " + offer(now));
            auditCuts(b);
            started = now;
            first = launch(FIRST, a, Direction.WEST, firstId, result -> firstEnd = result);
            return false;
        }
        check(a != null && b != null && safe(FIRST, a) && safe(NEXT, b) && violation == null,
                "Lost survival or invalid break at " + violation);
        check(mined(a) == 0 && picked(a) == 0 && held(a) == 0, "First scout received timber");
        if (owner == null) crossing(a, player(server, WITNESS), now);
        if (advanced > 0) observeStem(b, now);
        observeFirst(a, now);
        if (next == null) {
            check(now - started < 1800 && firstEnd == null && !first.homebound()
                    && tasks.current(FIRST, firstId) && tasks.assigned(FIRST, first),
                    "Missing three remote failures and fallback " + a.position() + " stalls=" + stalls
                            + " closest=" + closest + " released=" + released + " action=" + first.detail() + " end=" + firstEnd);
            if (fallback == 0) return false;
            check(witnessEnd != null && witnessEnd.status().equals("succeeded"), "Witness did not finish crossing " + witnessEnd);
            check(WEST.equals(b.blockPosition()) && b.onGround() && !tasks.busy(NEXT) && held(b) == 0
                    && mined(b) == 0 && picked(b) == 0 && report.equals(offer(now)), "Missing free second scout or report");
            next = launch(NEXT, b, Direction.NORTH, nextId, result -> nextEnd = result);
            return false;
        }
        return observeNext(b, now);
    }

    // Setup only. Go west down the same 1, 2, 2 bank before the first northward report walk.
    // The last two-block lip prevents walking back up. Across the entire 25-by-3 dry shelf the
    // range to any leaf in this crown varies by less than three, even from opposite corners.
    // A snow screen hides the trunk from the eastern witness. The west approach is flat and open.
    private static void terrain(ServerLevel level) {
        for (int n = -2; n < 6; n++) for (int z = -1; z <= 1; z++) {
            int drop = n < 2 ? 0 : n < 4 ? 1 : 3;
            column(level, RIDGE.offset(-n, -drop, z), Blocks.STONE);
        }
        for (int x = -12; x <= 12; x++) for (int z = -2; z <= 1; z++) {
            var top = SHELF.offset(x, 0, z);
            column(level, z == -2 ? top.above(5) : top, Blocks.STONE);
            level.setBlock(top.above(5), Blocks.STONE.defaultBlockState(), 2);
        }
        // The witness walks past a gap at crown height. Snow hides the stem throughout,
        // and both ends of the path are screened so the report cannot be refreshed there.
        for (int z = -9; z <= 9; z++) {
            if (Math.abs(z) <= 4) column(level, ROOT.offset(2, HEIGHT, z), Blocks.SNOW_BLOCK);
            if (Math.abs(z) >= 3) column(level, GAP.offset(-1, HEIGHT, z), Blocks.SNOW_BLOCK);
            for (int x = 0; x <= 1; x++) column(level, GAP.offset(x, 0, z), Blocks.SNOW_BLOCK);
        }
        level.getChunkAt(ROOT);
        for (int y = 0; y < HEIGHT; y++) {
            level.setBlockAndUpdate(ROOT.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
            level.setBlockAndUpdate(ROOT.east().above(y), Blocks.SNOW_BLOCK.defaultBlockState());
        }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            level.setBlockAndUpdate(ROOT.offset(x, HEIGHT, z), Blocks.SPRUCE_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(x) + Math.abs(z)));
    }

    private static void column(ServerLevel level, BlockPos top, Block material) {
        level.getChunkAt(top);
        for (int y = SiteStage.FLOOR; y < top.getY(); y++) level.setBlock(top.atY(y), material.defaultBlockState(), 2);
    }

    // Read-only named lookup. No Dispatch is created or advanced by the probe.
    private ForageMap.Patch offer(int now) {
        return tasks.claims().vision.forage.lead(LOG, WEST.getX(), WEST.getZ(), WEST.getX(), WEST.getZ(),
                MaterialTrip.KNOWN, now);
    }

    // An independent walk exposes the crown only after Atlas has missed the initial lookup.
    // The normal trail checkpoint must reopen that lookup. Neither scout gets a target.
    private void crossing(EntityPlayerMPFake a, EntityPlayerMPFake p, int now) {
        check(p != null && safe(WITNESS, p), "Lost witness");
        if (departed == 0) {
            check(offer(now) == null && assignments().isEmpty(), "Premature sighting " + offer(now));
            if (!(field(MaterialTrip.class, first, "child") instanceof Walk)) return;
            BlockPos goal = field(MaterialTrip.class, first, "leg");
            int retry = field(MaterialTrip.class, first, "nextReport");
            check(goal.equals(RIDGE.west(44)) && retry > (int) field(MaterialTrip.class, first, "ticks")
                    && !tasks.busy(WITNESS), "Missing ordinary west departure " + goal);
            departed = now;
            var walk = new Walk(GAP.north(7), 0.6);
            walk.conserveFood();
            tasks.start(WITNESS, p, UUID.randomUUID(), walk, end -> witnessEnd = end);
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff departed={} feet={} goal={} retry={}", now, a.position(), goal, retry);
            return;
        }
        check(now - departed < 240 && (witnessEnd == null || witnessEnd.status().equals("succeeded") && report != null),
                "Setup miss during crossing feet=" + p.position() + " scout=" + a.position()
                        + " seen=" + offer(now) + " end=" + witnessEnd);
        if (report != null) return;
        var seen = offer(now);
        if (seen == null) return;
        var at = new BlockPos(seen.x(), seen.y(), seen.z());
        check(seen.item().equals("spruce_leaves") && seen.seen() >= departed && at.getY() == ROOT.getY() + HEIGHT
                && at.atY(ROOT.getY()).distSqr(ROOT) <= 8, "Setup miss, wrong first report " + seen);
        if (!Sight.sees(p, at)) return;
        var state = p.level().getBlockState(at);
        check(state.is(Blocks.SPRUCE_LEAVES) && CanopyStep.natural(state), "Detached or artificial foliage");
        for (int y = 0; y < HEIGHT; y++)
            check(!Treetops.Tree.visible(p, ROOT.above(y)), "Setup miss, exposed stem");
        report = seen;
        witnessed = now;
        Olympus.LOG.info("LAB_PROGRESS canopyHandoff witness={} feet={} report={}", now, p.position(), report);
    }

    private MaterialTrip launch(Agent agent, EntityPlayerMPFake p, Direction bearing, UUID id,
                                Consumer<Tasks.Completion> end) {
        check(!tasks.busy(agent), "Busy at departure " + agent.alias());
        // Only Apollo's opt-in trip requests one tree. Its departure is the flat west camp.
        boolean returningScout = returnHome && agent.equals(NEXT);
        var origin = returningScout ? WEST : RIDGE;
        var trip = MaterialTrip.expedition(tasks.claims(), p, LOG, returningScout ? HEIGHT : 46, origin, origin.offset(1, 1, 1),
                15 ^ (1 << bearing.get2DDataValue()));
        check(trip.heading() == bearing, "Unexpected fallback bearing");
        if (returningScout) check(WEST.equals(field(MaterialTrip.class, trip, "home"))
                && field(MaterialTrip.class, trip, "site") == null && tasks.claims().sites().isEmpty(),
                "Expected an independent return to the west departure");
        tasks.start(agent, p, id, trip, end);
        return trip;
    }

    private Map<?, ForageMap.Dispatch> assignments() {
        return field(ForageMap.class, tasks.claims().vision.forage, "scouting");
    }

    // A new direct stem is independent of the deferred canopy. Verify the report while
    // Apollo sees it, before a later cut can remove the block or a refresh replace it.
    private void observeStem(EntityPlayerMPFake p, int now) {
        var seen = offer(now);
        if (seen == null || !LOG.equals(seen.item()) || seen.seen() != now) return;
        var at = new BlockPos(seen.x(), seen.y(), seen.z());
        check(now > advanced && at.atY(ROOT.getY()).equals(ROOT)
                && at.getY() >= ROOT.getY() && at.getY() < ROOT.getY() + HEIGHT
                && seen.distance(p.getBlockX(), p.getBlockZ()) <= Sight.VIEW,
                "Unrelated or distant stem " + seen + " feet=" + p.position() + " now=" + now);
        var leads = new HashMap<BlockPos, Boolean>();
        tasks.claims().vision.contribute(p, leads, StudioTimber.species(LOG));
        if (!Boolean.TRUE.equals(leads.get(at)) || !Treetops.Tree.visible(p, at)
                || !p.level().getBlockState(at).is(Blocks.SPRUCE_LOG)) return;
        witnessedStem = seen;
        Olympus.LOG.info("LAB_PROGRESS canopyHandoff stem={} feet={} report={}", now, p.position(), seen);
    }

    private void observeFirst(EntityPlayerMPFake p, int now) {
        ForageMap.Patch lead = field(MaterialTrip.class, first, "lead");
        if (fallback > 0) {
            if (lead != null && !lead.equals(followedStem)) {
                check(lead.equals(witnessedStem), "First scout reacquired canopy or unrelated lead " + lead);
                Olympus.LOG.info("LAB_PROGRESS canopyHandoff directFollow={} report={}", now, lead);
            }
            followedStem = lead;
            return;
        }
        Skill child = field(MaterialTrip.class, first, "child");
        int count = field(MaterialTrip.class, first, "stalls");
        if (report == null) {
            check(lead == null && field(MaterialTrip.class, first, "target") == null && !(child instanceof Gather)
                    && p.getZ() - ROOT.getZ() > Sight.VIEW + 2, "Contact before witnessed report " + lead);
            return;
        }
        double gap = report.distance(p.getBlockX(), p.getBlockZ());
        closest = Math.min(closest, gap);
        check(gap > Sight.VIEW && field(MaterialTrip.class, first, "target") == null && !(child instanceof Gather),
                "Setup miss, first scout made contact");
        if (owner == null && lead != null) {
            check(now - witnessed >= 20 && report.equals(offer(now)) && report.equals(lead) && assignments().size() == 1
                    && (boolean) field(MaterialTrip.class, first, "outside") && p.getBlockY() == SHELF.getY(),
                    "Missing stable first assignment on shelf " + lead + " at " + p.position() + " witnessed=" + witnessed);
            owner = assignments().values().iterator().next();
            expires = field(ForageMap.Dispatch.class, owner, "until");
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff assigned={} gap={} expires={} feet={} westTicks={}",
                    now, gap, expires, p.position(), now - departed);
        }
        if (owner == null) return;
        if (leg != null && child != leg) {
            double gain = legRange - gap;
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff legEnd={} feet={} gap={} gain={} blocked={} stalls={} reason={}",
                    now, p.position(), gap, gain, leg.obstructed(), count, leg.detail());
            if (count > 0) {
                blocked++;
                check(leg.obstructed() && gain < 3 && count == stalls + 1 && (boolean) field(MaterialTrip.class, first, "outside")
                        && report.equals(lead), "Unproven OUT failure " + count + " " + leg.detail());
                stalls = count;
            } else stalls = 0;
            leg = null;
        }
        if (lead != null) {
            check(released == 0 && report.equals(lead), "Reassigned or changed report " + lead);
            if (child instanceof Walk walk && leg == null) {
                Enum<?> step = field(MaterialTrip.class, first, "step");
                check(step.name().equals("OUT"), "Unexpected first leg " + step);
                leg = walk;
                legRange = gap;
            }
        } else if (released == 0) {
            released = now;
            var offered = offer(now);
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff release={} stalls={} gap={} expires={} offered={} leases={}",
                    now, stalls, gap, expires, offered, assignments().size());
            // A trip that has come no nearer for long enough gives the report back before its third blocked leg, see MaterialTrip.heading.
            check(blocked >= 2 && count == 0 && now < expires && assignments().isEmpty(),
                    "Missing release before expiry after two remote failures");
            check(report.equals(offered), "Remote route suppressed the shared report " + offered);
            // The next lookup is due now, or has been made in this very tick without finding another place.
            int due = (int) field(MaterialTrip.class, first, "nextReport") - (int) field(MaterialTrip.class, first, "ticks");
            check(due <= 0 || due == 400, "Next report lookup already delayed at release by " + due);
        } else if (child instanceof Walk) {
            BlockPos goal = field(MaterialTrip.class, first, "leg");
            int retry = field(MaterialTrip.class, first, "nextReport");
            int ticks = field(MaterialTrip.class, first, "ticks");
            check(goal.equals(p.blockPosition().west(44)) && retry > ticks && assignments().isEmpty(),
                    "First scout did not check again and fall back independently " + goal);
            fallback = now;
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff fallback={} feet={} goal={} retry={}", now, p.position(), goal, retry);
        }
    }

    private boolean observeNext(EntityPlayerMPFake p, int now) {
        ForageMap.Patch lead = field(MaterialTrip.class, next, "lead");
        Skill child = field(MaterialTrip.class, next, "child");
        // Gather may finish and clear its child on the very tick that credits the last drop.
        if (returnHome && next.homebound()) return observeReturn(p, now, child);
        double gap = report.distance(p.getBlockX(), p.getBlockZ());
        if (nextEnd != null || next.homebound() || !tasks.current(NEXT, nextId) || !tasks.assigned(NEXT, next)
                || now - fallback > 3600 || guided == 0 && now >= expires)
            throw new AssertionError("Incomplete handoff at " + p.position() + " guided=" + guided + " advanced=" + advanced
                    + " entered=" + entered + " gap=" + gap + " lead=" + lead + " " + next.detail() + " end=" + nextEnd);
        if (guided == 0 && child instanceof Walk) {
            BlockPos goal = field(MaterialTrip.class, next, "leg");
            check(report.equals(lead) && gap > Sight.VIEW && goal.getX() > p.getBlockX() + 20
                    && assignments().size() == 1 && !assignments().containsValue(owner),
                    "Second scout missed the original lease handoff " + lead + " goal=" + goal);
            guided = now;
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff next={} feet={} goal={} gap={} lead={}", now, p.position(), goal, gap, lead);
        }
        if (advanced == 0 && p.getBlockX() >= WEST.getX() + 16) {
            check(guided > 0 && report.equals(lead) && gap > Sight.VIEW && field(MaterialTrip.class, next, "target") == null,
                    "Missing physical progress before fresh contact");
            advanced = now;
        }
        if (child instanceof Gather current && gather == null) {
            OutcropSight.Find hit = field(MaterialTrip.class, next, "target");
            check(advanced > 0 && hit != null && hit.pos().atY(ROOT.getY()).distSqr(ROOT) <= 8 && gap <= 20
                    && (hit.state().is(Blocks.SPRUCE_LOG) || hit.state().is(Blocks.SPRUCE_LEAVES)),
                    "Unrelated tree survey " + hit);
            gather = current;
            entered = now;
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff gather={} hit={} feet={} gap={}", now, hit.pos(), p.position(), gap);
        }
        check(gather == null || child == gather, "First tree survey ended without payment");
        if (mined == 0 && mined(p) > 0) mined = now;
        if (gather == null || gather.collected() == 0 || held(p) == 0) return false;
        verifyReceipt(p, now);
        if (returnHome) return false;
        Olympus.LOG.info("LAB_RESULT canopyHandoff age={} report={} stalls={} closest={} released={} fallback={} next={} advanced={} gather={} mined={} receipt={} cuts={} picked={} held={} credited={} firstEnd={}",
                now - started, report, stalls, closest, released, fallback, guided, advanced, entered, mined, now,
                cuts, picked(p), held(p), gather.collected(), firstEnd);
        return true;
    }

    private void verifyReceipt(EntityPlayerMPFake p, int now) {
        check(gather != null && entered > 0 && mined >= entered && cuts == mined(p) && cuts >= picked(p)
                && picked(p) == held(p) && held(p) == gather.collected(), "Unverified spruce receipt");
        if (returnHome && paid == 0 && held(p) == HEIGHT) {
            paid = now;
            Olympus.LOG.info("LAB_PROGRESS canopyHandoff paid={} feet={} cuts={} picked={} held={} credited={}",
                    now, p.position(), cuts, picked(p), held(p), gather.collected());
        }
    }

    // This is a return to the actual departure, with no site or project delivery involved.
    private boolean observeReturn(EntityPlayerMPFake p, int now, Skill child) {
        verifyReceipt(p, now);
        var feet = p.blockPosition();
        double distance = feet.distSqr(WEST);
        check(paid > 0 && cuts == HEIGHT && held(p) == HEIGHT && !(boolean) field(MaterialTrip.class, next, "recalled")
                && now - fallback <= 3600 && tasks.claims().sites().isEmpty(), "Incomplete or recalled load at " + feet);
        if (nextEnd == null) {
            check(tasks.current(NEXT, nextId) && tasks.assigned(NEXT, next), "Lost loaded assignment at " + feet);
            Enum<?> step = field(MaterialTrip.class, next, "step");
            if (child instanceof Walk && step.name().equals("BACK")) {
                if (back == 0) {
                    check(distance > Sight.VIEW * Sight.VIEW, "Missing distant loaded departure " + feet);
                    back = now;
                    Olympus.LOG.info("LAB_PROGRESS canopyHandoff back={} feet={} home={} held={}", now, feet, WEST, held(p));
                }
                if (halfway == 0 && distance <= ROOT.distSqr(WEST) / 4 && distance > 9
                        && p.onGround() && !p.isInLiquid()) halfway = now;
            }
            return false;
        }
        check(back >= paid && halfway > back && now > halfway && nextEnd.id().equals(nextId)
                && nextEnd.agent().equals(NEXT) && nextEnd.status().equals("succeeded")
                && p.onGround() && !p.isInLiquid() && !p.isPassenger() && distance <= 9
                && !tasks.claims().harvesting(p, ROOT), "Missing paid return at " + feet
                        + " back=" + back + " halfway=" + halfway + " end=" + nextEnd);
        Olympus.LOG.info("LAB_RESULT canopyHandoff case=return age={} stalls={} released={} next={} gather={} paid={} back={} halfway={} arrived={} feet={} home={} cuts={} picked={} held={} credited={} end={}",
                now - started, stalls, released, guided, entered, paid, back, halfway, now, feet, WEST,
                cuts, picked(p), held(p), gather.collected(), nextEnd);
        return true;
    }

    private void auditCuts(EntityPlayerMPFake p) {
        PlayerBlockBreakEvents.BEFORE.register((world, actor, pos, state, entity) -> {
            if (actor != p || !state.is(Blocks.SPRUCE_LOG)) return true;
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            if (gather == null || !pos.atY(ROOT.getY()).equals(ROOT) || pos.getY() < ROOT.getY()
                    || pos.getY() >= ROOT.getY() + HEIGHT || !p.onGround() || !Protection.permits(p, pos)
                    || !p.isWithinBlockInteractionRange(pos, 0) || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos)
                    || !tasks.claims().harvesting(p, pos)) violation = pos.immutable();
            cuts++;
            return true;
        });
    }

    private static boolean safe(Agent a, EntityPlayerMPFake p) {
        return Survival.allowed(a, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0;
    }

    private static int mined(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG); }
    private static int picked(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG); }
    private static int held(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.SPRUCE_LOG); }
}
