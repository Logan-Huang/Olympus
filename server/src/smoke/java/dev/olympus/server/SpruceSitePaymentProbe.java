package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. One builder must pay the entire schematic from an independently reported tree. */
public final class SpruceSitePaymentProbe implements SiteLab {
    private static final Agent BUILDER = new Agent("Apollo", "Apollo"), WITNESS = new Agent("Hermes", "Hermes");
    private static final List<Agent> PLAYERS = List.of(BUILDER, WITNESS);
    private static final String LOG = "spruce_log";
    private static final BlockPos ROOT = new BlockPos(244, SiteStage.FLOOR, 372), START = ROOT.west(144),
            CORNER = START.offset(-3, -1, -3);
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private ForageMap.Patch report;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Skill worker;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private Gather gather;
    private int staged, witnessed, started, guided, advanced, back, arrived, cutMask;
    private BlockPos violation;

    @Override public int limit() { return 6000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        var level = server.overworld();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty(),
                    "Expected a fresh disposable SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(100);
            for (var a : PLAYERS) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (worker == null) {
            check(staged == 0 || now - staged < 600, "Setup miss, no stable witnessed foliage " + report);
            if (SiteStage.here(server, PLAYERS)) stage(server, now);
            return false;
        }
        var p = player(server, BUILDER);
        check(p != null && Survival.allowed(BUILDER, p) && p.isAlive() && p.getHealth() == p.getMaxHealth()
                && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0 && violation == null,
                "Lost survival or illegal cut at " + violation);
        if (now - started > 5400 || end != null && !end.status().equals("succeeded"))
            throw new AssertionError("Incomplete site at " + p.position() + " guided=" + guided + " back=" + back
                    + " arrived=" + arrived + " due=" + site.due() + " actions=" + site.actions() + " end=" + end);
        if (end == null) check(tasks.current(BUILDER, id) && tasks.assigned(BUILDER, worker), "Replaced builder");
        int mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        int used = p.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_LOG);
        int held = p.getInventory().countItem(Items.SPRUCE_LOG);
        check(mined == Integer.bitCount(cutMask) && picked <= mined && picked == held + used
                && site.prefilled() == 0 && site.stats().paid() <= used, "Spruce imbalance at " + now
                + " cuts=" + cutMask + " mined=" + mined + " picked=" + picked + " held=" + held + " used=" + used);
        if (arrived == 0) {
            check(end == null && used == 0 && site.verified() == 0, "Site advanced before return");
            excursion(p, now, held);
            return false;
        }
        if (end == null) return false;
        archive.close();
        check(end.agent().equals(BUILDER) && end.id().equals(id) && site.built() && site.verified() == 4
                && site.stats().paid() == 4 && used == 4 && held == 0 && site.due().isEmpty(),
                "Unpaid or unfinished site " + end + " due=" + site.due());
        for (int x = 1; x <= 4; x++) {
            var cell = CORNER.offset(x, 1, 1);
            check(level.isLoaded(cell) && level.getBlockState(cell).equals(Blocks.SPRUCE_LOG.defaultBlockState()),
                    "Missing verified upright log at " + cell);
        }
        Olympus.LOG.info("LAB_RESULT spruceSitePayment age={} witnessed={} guided={} advanced={} back={} arrived={} mined={} picked={} used={} held={} paid={} verified={}",
                now - started, witnessed, guided, advanced, back, arrived, mined, picked, used, held, site.stats().paid(), site.verified());
        return true;
    }

    // Setup only. Snow screens the stem from the east. The ordinary vision pass must publish the attached crown.
    private void stage(MinecraftServer server, int now) {
        var p = player(server, BUILDER);
        var eye = player(server, WITNESS);
        var level = server.overworld();
        if (staged == 0) {
            SiteStage.put(p, START);
            SiteStage.kit(p, Map.of("iron_axe", 1, "bread", 8));
            SiteStage.put(eye, ROOT.east(6));
            level.getChunkAt(ROOT);
            for (int y = 0; y < 4; y++) {
                level.setBlockAndUpdate(ROOT.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
                level.setBlockAndUpdate(ROOT.east().above(y), Blocks.SNOW_BLOCK.defaultBlockState());
            }
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(ROOT.offset(x, 4, z), Blocks.SPRUCE_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(x) + Math.abs(z)));
            staged = now;
            return;
        }
        if (now - staged < 20) return;
        var seen = tasks.claims().vision.forage.lead(LOG, START.getX(), START.getZ(), START.getX(), START.getZ(),
                MaterialTrip.KNOWN, now);
        if (report == null) {
            if (seen == null) return;
            var at = new BlockPos(seen.x(), seen.y(), seen.z());
            check(seen.item().equals("spruce_leaves") && seen.seen() >= staged && at.getY() == ROOT.getY() + 4
                    && at.atY(ROOT.getY()).distSqr(ROOT) <= 8, "Wrong report " + seen);
            if (!Sight.sees(eye, at)) return;
            check(CanopyStep.natural(level.getBlockState(at)), "Unattached crown");
            for (int y = 0; y < 4; y++) check(!Treetops.Tree.visible(eye, ROOT.above(y)), "Exposed stem");
            report = seen;
            witnessed = now;
            SiteStage.put(eye, ROOT.east(144)); // No witness left to refresh the lead or intercept drops.
            return;
        }
        if (now - witnessed < 20) return;
        check(report.equals(seen) && p.blockPosition().equals(START) && tasks.activeCount() == 0
                && p.getInventory().countItem(Items.SPRUCE_LOG) == 0 && eye.getInventory().isEmpty(), "Unexpected setup");
        // Leave the existing grass foundation intact. The four upright wall cells are the only targets.
        var cells = new short[7 * 7 * 2];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", 7, 2, 7, List.of("minecraft:spruce_log[axis=y]"),
                cells, 4, 0, 0, 0, 1).withSections(null, 1);
        for (int x = 1; x <= 4; x++) {
            var cell = CORNER.offset(x, 1, 1);
            check(level.getBlockState(cell).isAir() && level.getBlockState(cell.below()).is(Blocks.GRASS_BLOCK),
                    "Expected empty supported wall cell " + cell);
            cells[model.index(x, 1, 1)] = 0;
        }
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-SprucePayment.schem", model, recipes, Map.of());
        check(plan.targets.size() == 4 && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Invalid plan");
        archive = new SchematicArchive(Path.of("spruce-site-payment.json"));
        site = new SchematicBuild(plan, CORNER, List.of(BUILDER), tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        check(site.due().equals(Map.of(LOG, 4)) && site.atSiteFloor(START), "Wrong site bill or floor " + site.due());
        auditCuts(p);
        started = now;
        worker = site.member(BUILDER);
        tasks.start(BUILDER, p, id, worker, result -> { end = result; site.finished(result); });
        Olympus.LOG.info("LAB_PROGRESS spruceSitePayment start={} site={} report={}", now, START, report);
    }

    /** The report itself is what guides the trip, or the crown that the crew has drawn on its chart from it. */
    private boolean led(MaterialTrip trip) {
        GroveChart.Crown grove = field(MaterialTrip.class, trip, "grove");
        return report.equals(field(MaterialTrip.class, trip, "lead"))
                || grove != null && Math.abs(grove.x() - ROOT.getX()) <= 4 && Math.abs(grove.z() - ROOT.getZ()) <= 4;
    }

    private void excursion(EntityPlayerMPFake p, int now, int held) {
        Skill job = field(worker.getClass(), worker, "child");
        // An errand knows its site itself, and a short trip only the corner that it left from.
        boolean errand = job instanceof SiteErrand;
        if (errand) job = field(SiteErrand.class, job, "child");
        var feet = p.blockPosition();
        if (job instanceof MaterialTrip current) {
            if (trip == null) {
                trip = current;
                check(trip.item().equals(LOG) && (errand || field(MaterialTrip.class, trip, "site") == site
                                || site.corner().equals(field(MaterialTrip.class, trip, "from"))),
                        "Unrelated trip " + trip.detail());
            }
            check(current == trip, "Replaced expedition");
            Skill child = field(MaterialTrip.class, trip, "child");
            if (advanced == 0 && child instanceof Walk) {
                BlockPos leg = field(MaterialTrip.class, trip, "leg");
                check(led(trip) && leg.getX() > feet.getX()
                        && report.distance(feet.getX(), feet.getZ()) > Sight.VIEW, "No distant guidance " + trip.detail());
                if (guided == 0) {
                    guided = now;
                    Olympus.LOG.info("LAB_PROGRESS spruceSitePayment guided={} feet={} goal={} report={}", now, feet, leg, report);
                }
                if (feet.getX() >= START.getX() + 16) advanced = now;
            }
            if (child instanceof Gather collecting && gather == null) {
                OutcropSight.Find hit = field(MaterialTrip.class, trip, "target");
                // Whoever goes by the chart arrives under the crown and has the tree itself looked for from there.
                check(advanced > 0 && (hit == null ? feet.distSqr(ROOT) <= 12 * 12 : hit.pos().atY(ROOT.getY()).distSqr(ROOT) <= 8)
                        && feet.distSqr(START) > Sight.VIEW * Sight.VIEW, "Unrelated survey " + hit + " led=" + led(trip) + " advanced=" + advanced + " feet=" + feet.toShortString());
                gather = collecting;
                Olympus.LOG.info("LAB_PROGRESS spruceSitePayment gather={} feet={} hit={}", now, feet, hit == null ? null : hit.pos());
            }
            if (back == 0 && trip.homebound() && child instanceof Walk) {
                check(gather != null && gather.collected() == 4 && held == 4 && feet.distSqr(START) > Sight.VIEW * Sight.VIEW,
                        "Missing distant paid return " + trip.detail());
                back = now;
                Olympus.LOG.info("LAB_PROGRESS spruceSitePayment back={} feet={} held={}", now, feet, held);
            }
        }
        // The walls are laid from beside the floor as well.
        if (back > 0 && site.away(feet) <= 6 && p.onGround() && !p.isInLiquid() && !p.isPassenger()) {
            check(held == 4 && !tasks.claims().harvesting(p, ROOT), "Lost logs or retained claim");
            arrived = now;
            Olympus.LOG.info("LAB_PROGRESS spruceSitePayment arrived={} feet={} held={}", now, feet, held);
        }
    }

    private void auditCuts(EntityPlayerMPFake p) {
        PlayerBlockBreakEvents.BEFORE.register((world, actor, pos, state, entity) -> {
            if (actor != p || !state.is(Blocks.SPRUCE_LOG)) return true;
            int y = pos.getY() - ROOT.getY();
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            if (gather == null || !pos.atY(ROOT.getY()).equals(ROOT) || y < 0 || y >= 4 || (cutMask & 1 << y) != 0
                    || !p.onGround() || !Protection.permits(p, pos) || !p.isWithinBlockInteractionRange(pos, 0)
                    || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos) || !tasks.claims().harvesting(p, pos))
                violation = pos.immutable();
            else cutMask |= 1 << y;
            return true;
        });
    }
}
