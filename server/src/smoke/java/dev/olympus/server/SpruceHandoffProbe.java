package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Move the departure one block across the 16-block survey boundary. */
public final class SpruceHandoffProbe implements SiteLab {
    private static final BlockPos ROOT = new BlockPos(200, SiteStage.FLOOR + 10, 208);
    private static final int HEIGHT = 4;
    private final String scene = System.getProperty("olympus.test.labCase", "inside");
    private final int span = switch (scene) {
        case "inside" -> 12;
        case "outside" -> 13;
        default -> throw new IllegalArgumentException("Use -PlabCase=inside or outside");
    };
    private final BlockPos home = ROOT.north(span).below(10);
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private ForageMap.Patch report;
    private Walk approach;
    private Gather gather;
    private BlockPos violation;
    private int staged, started, trigger, walking, exit, inside, refreshed, handoff, claimed, cuts, pickup;
    private boolean skipped, surveyed;

    @Override public int limit() { return 2400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, scout);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost survival scout");
        int now = server.getTickCount();
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
            bank(p.level());
            SiteStage.put(p, home);
            staged = now;
            return false;
        }
        if (trip == null) {
            if (now - staged < 20 || !p.level().isPositionEntityTicking(ROOT)) return false;
            launch(p, now);
            return false;
        }
        int age = now - started;
        Skill child = field(MaterialTrip.class, trip, "child");
        OutcropSight sight = field(MaterialTrip.class, trip, "sight");
        Set<BlockPos> missed = field(OutcropSight.class, sight, "missed");
        skipped = missed.contains(ROOT);
        if (gather == null) observe(p, age, child);
        int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int paid = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        if (pickup == 0 && paid > 0 && held > 0) pickup = age;
        if (gather != null && claimed == 0) {
            Survey survey = field(Gather.class, gather, "survey");
            surveyed |= survey.directTrunk(ROOT);
            if (owns(p, ROOT)) {
                claimed = age;
                Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} claim={} feet={} surveyHit={} column={}",
                        scene, age, p.position(), surveyed, (BlockPos) field(Gather.class, gather, "column"));
            }
        }
        String evidence = "case=" + scene + " age=" + age + " feet=" + p.position() + " trigger=" + trigger
                + " walk=" + walking + " exit=" + exit + " inside=" + inside + " refreshed=" + refreshed
                + " skipped=" + skipped + " handoff=" + handoff + " surveyed=" + surveyed + " claim=" + claimed
                + " cuts=" + cuts + " mined=" + mined + " pickup=" + pickup + " picked=" + paid + " held=" + held
                + " detail=" + trip.detail() + " end=" + end;
        check(violation == null && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0,
                "Unsafe approach or invalid break at " + violation + " " + evidence);
        boolean covered = refreshed > 0 && (span == 12 ? walking == 0 : walking > 0 && inside >= walking);
        if (skipped || end != null || age > 1600 || trigger == 0 && age > 100 || trip.homebound()
                || !tasks.current(scout, id) || !tasks.assigned(scout, trip) || gather != null && child != gather)
            throw new AssertionError((!covered ? "Missing setup or visible crossing " : handoff > 0
                    ? "First Gather did not pay " : approach != null && exit == 0
                    ? "Approach unfinished " : "First handoff missed ") + evidence);
        if (pickup == 0 || gather == null || gather.collected() == 0) return false;
        check(covered && (span == 12 || exit >= inside && exit <= handoff)
                && handoff >= refreshed && claimed >= handoff && surveyed && pickup >= claimed
                && cuts == mined && mined >= paid && paid == held && held == gather.collected(), "Unproven pickup " + evidence);
        Olympus.LOG.info("LAB_RESULT spruceHandoff {}", evidence);
        return true;
    }

    // Three grass treads across. The flanks end beside the trunk on an open summit.
    private static void bank(ServerLevel level) {
        for (int z = -9; z <= 2; z++) for (int x = -1; x <= 1; x++) {
            var top = ROOT.offset(x, Math.min(0, z) - 1, z);
            level.getChunkAt(top);
            for (int y = SiteStage.FLOOR; y <= top.getY(); y++)
                level.setBlock(top.atY(y), (y == top.getY() ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), 2);
        }
    }

    private void launch(EntityPlayerMPFake p, int now) {
        var claims = tasks.claims();
        check(p.onGround() && p.position().distanceToSqr(Vec3.atBottomCenterOf(home)) < .0001
                && p.getInventory().isEmpty() && !tasks.busy(scout), "Bad departure " + p.position());
        // Finish disposable setup before the first observation. Logs trigger ordinary leaf distance updates.
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            p.level().setBlockAndUpdate(ROOT.offset(x, HEIGHT, z), Blocks.SPRUCE_LEAVES.defaultBlockState());
        for (int i = 0; i < HEIGHT; i++) p.level().setBlockAndUpdate(ROOT.above(i), Blocks.SPRUCE_LOG.defaultBlockState());
        // Same skyline ray in both scenes. Only its actual first hit reaches the crew map.
        var sky = p.getEyePosition().add(Vec3.directionFromRotation(-36.5f, 0).scale(18));
        var first = new OutcropSight(claims, "spruce_log", home, home).inspect(p, Sight.ray(p, sky));
        report = claims.vision.forage.lead("spruce_log", home.getX(), home.getZ(), home.getX(), home.getZ(), 96, now);
        Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} feet={} first={} report={}", scene, p.position(), first, report);
        check(stem(first) && report != null && report.item().equals("spruce_log") && report.seen() == now
                && ROOT.equals(new BlockPos(report.x(), report.y(), report.z())) && Sight.spots(p, ROOT)
                && !p.isWithinBlockInteractionRange(ROOT, 0), "Setup did not report the upright base");
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, entity) -> {
            if (player != p || !state.is(Blocks.SPRUCE_LOG)) return true;
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            if (!p.onGround() || !Protection.permits(p, pos) || !p.isWithinBlockInteractionRange(pos, 0)
                    || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos) || !owns(p, pos)
                    || !pos.atY(ROOT.getY()).equals(ROOT) || pos.getY() < ROOT.getY() || pos.getY() >= ROOT.getY() + HEIGHT)
                violation = pos.immutable();
            cuts++;
            return true;
        });
        started = now;
        trip = MaterialTrip.expedition(claims, p, "spruce_log", 46, home, home, 0);
        tasks.start(scout, p, id, trip, result -> end = result);
    }

    private boolean owns(EntityPlayerMPFake p, BlockPos pos) {
        Map<GlobalPos, Skill> holders = field(Claims.class, tasks.claims(), "holders");
        return gather != null && holders.get(GlobalPos.of(p.level().dimension(), pos)) == gather;
    }

    private static boolean stem(OutcropSight.Find found) {
        return found != null && found.pos().equals(ROOT) && found.state().is(Blocks.SPRUCE_LOG) && Survey.trunk(found.state());
    }

    // Observe the trip's own reacquisition and the first child. Never call recheck or modify the skip set.
    private void observe(EntityPlayerMPFake p, int age, Skill child) {
        OutcropSight.Find hit = field(MaterialTrip.class, trip, "target");
        var feet = p.blockPosition();
        double d2 = feet.distSqr(ROOT);
        if (trigger == 0) {
            if (hit == null && child == null) return;
            ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
            Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} age={} trigger={} active={} feet={} d2={}",
                    scene, age, hit, lead, feet, d2);
            check(stem(hit) && report.equals(lead) && home.equals(feet) && d2 == span * span + 100,
                    "Setup missed the report or another trigger won");
            trigger = age;
        }
        if (child instanceof Walk walk && approach == null) {
            Enum<?> step = field(MaterialTrip.class, trip, "step");
            check(span == 13 && step.name().equals("APPROACH") && stem(hit), "Unexpected first walk " + step);
            approach = walk;
            walking = age;
            Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} approach={} feet={} d2={} intent={}",
                    scene, walking, p.position(), d2, walk.detail());
        }
        boolean steady = p.onGround() && !p.isInLiquid();
        var state = Sight.sees(p, ROOT) ? p.level().getBlockState(ROOT) : null;
        boolean visible = state != null && state.is(Blocks.SPRUCE_LOG) && Survey.trunk(state);
        boolean leaving = approach != null && exit == 0 && child != approach;
        if (steady && d2 <= 256 && (stem(hit) || leaving)) {
            if (inside == 0) inside = age;
            if (visible && refreshed == 0) refreshed = age;
            if (inside == age || refreshed == age)
                Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} age={} steady={} d2={} visible={} feet={}",
                        scene, age, steady, d2, visible, p.position());
        }
        if (leaving) {
            exit = age;
            int failures = field(MaterialTrip.class, trip, "failures");
            String result = skipped ? "rejected" : approach.obstructed() ? "blocked" : d2 <= 100 ? "near" : "released";
            Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} exit={} result={} feet={} d2={} steady={} visible={} "
                            + "obstructed={} detail={} skipped={} failures={} retained={}",
                    scene, age, result, p.position(), d2, steady, visible, approach.obstructed(), approach.detail(),
                    skipped, failures, stem(hit));
        }
        if (child instanceof Gather current) {
            TimberCut cut = field(Gather.class, current, "cut");
            check(stem(hit) && !skipped && "spruce".equals(field(Gather.class, current, "species"))
                    && cut.minimum() == 46 && cut.finishColumn(), "Unexpected first Gather");
            handoff = age;
            gather = current;
            Olympus.LOG.info("LAB_PROGRESS spruceHandoff case={} handoff={} feet={} d2={} visible={} skipped={}",
                    scene, age, p.position(), d2, visible, skipped);
        }
    }
}
