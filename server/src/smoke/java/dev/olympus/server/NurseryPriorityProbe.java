package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Watch the real end-of-approach handoff between the schematic worker and crater dispatcher. */
public final class NurseryPriorityProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(200, SiteStage.FLOOR - 1, 200);
    private static final BlockPos START = ORIGIN.offset(-14, 1, 2);
    // Outside the yard but too close to its margin to qualify as a nursery patch.
    private static final BlockPos HOLE = ORIGIN.offset(-6, 0, 4);
    private static final Agent PLANTER = new Agent("Demeter", "Demeter");
    private final String scenario = System.getProperty("olympus.test.labCase", "plant");
    private final boolean early = scenario.equals("early");
    private final boolean replace = early || scenario.equals("replacement");
    private final boolean blocked = switch (scenario) {
        case "plant", "replacement", "early" -> false;
        case "protected" -> true;
        default -> throw new IllegalArgumentException("Use plant, protected, replacement or early");
    };
    private Agent hand = PLANTER;
    private UUID id = UUID.randomUUID();
    private Tasks tasks;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Skill worker;
    private Tasks.Completion end;
    private SiteTimber nursery;
    private SpruceNursery.Root receipt;
    private int due, inspected;
    private BlockPos patch, root;
    private List<ProtectedArea> saved;
    private int speed, staged, started, arrived, selected, planted, claimed, filled;
    private static final int SETTLE = 20;
    private boolean approaching;

    @Override public int limit() { return 3600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Demeter");
            command.accept("mode Demeter manual");
            return false;
        }
        var p = SiteStage.player(server, hand);
        if (p == null) return false;
        int now = server.getTickCount();
        if (site == null) {
            if (p.onGround()) stage(server, p, now);
            return false;
        }
        if (worker == null) {
            if (hand != PLANTER) {
                if (SiteStage.player(server, PLANTER) != null || !p.onGround()) return false;
                check(site.active() && tasks.claims().sites().contains(site) && !site.volunteers(PLANTER)
                        && !tasks.busy(PLANTER) && !tasks.busy(hand), "Failed to detach only the planter");
                if (staged == 0) {
                    check(p.getInventory().isEmpty(), "Expected a fresh replacement");
                    SiteStage.put(p, START);
                    SiteStage.kit(p, Map.of("spruce_stairs", 1, "dirt", 3));
                    staged = now;
                    return false;
                }
                if (!early && now < due) return false;
                checkReceipt(p, false);
            }
            check(now - staged < 800, "No witnessed grass by the graded site");
            // Wait for normal sampling. The nursery chooses its own patch after the walk.
            var soil = tasks.claims().sighted(START.getX() + 4, START.getZ());
            if (now - staged < 40 || soil == null || !soil.block().equals("grass_block") || !p.onGround()) return false;
            start(p, command, now);
            return false;
        }
        int age = now - started;
        if (age > 2400 || !p.isAlive() || !Survival.allowed(hand, p) || !tasks.current(hand, id)
                || !tasks.assigned(hand, worker) || !site.volunteers(hand) || end != null)
            throw failure("Lost the original volunteer or timed out", p, age);
        try {
            return observe(p, age, command);
        } catch (AssertionError error) {
            throw failure(error.getMessage(), p, age);
        }
    }

    private void stage(MinecraftServer server, EntityPlayerMPFake p, int now) {
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && !Craters.available(level)
                && tasks.activeCount() == 0 && p.getInventory().isEmpty(), "Expected fresh SiteLab");
        server.tickRateManager().setTickRate(100);
        speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, 0, server);
        saved = Protection.areas();
        // A level, prebuilt foundation. Two stairs and eight logs remain on the paid course, and each builder has one stair.
        // With the only one left it would be laid before the crater, see LastPaneProbe.
        int area = 13 * 5;
        var cells = new short[area * 2];
        Arrays.fill(cells, 0, area, (short) 1);
        Arrays.fill(cells, area + 4, area + 12, (short) 2);
        cells[area + 3 * 13 + 2] = cells[area + 3 * 13 + 4] = 3;
        var model = new SchematicFile.Model("schem", 13, 2, 5, List.of("minecraft:air", "minecraft:stone_bricks",
                "minecraft:spruce_log", "minecraft:spruce_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]"),
                cells, area + 10, 0, 0, 0, 1).withSections(null, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Nursery.schem", model, recipes, Map.of());
        check(plan.targets.size() == area + 10 && plan.report.unsupported() == 0 && plan.report.impossible() == 0,
                "Invalid grade or stair");
        SiteStage.put(p, START);
        SiteStage.kit(p, Map.of("spruce_sapling", 1, "spruce_stairs", 1, "dirt", 3));
        level.getChunkAt(ORIGIN);
        for (int x = 0; x < 13; x++) for (int z = 0; z < 5; z++)
            level.setBlock(ORIGIN.offset(x, 0, z), Blocks.STONE_BRICKS.defaultBlockState(), 18);
        archive = new SchematicArchive(Path.of("nursery-priority.json"));
        site = new SchematicBuild(plan, ORIGIN, List.of(new Agent("Atlas", "Atlas")), tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        staged = now;
    }

    private void start(EntityPlayerMPFake p, Consumer<String> command, int now) {
        var level = p.level();
        BlockPos hole = hand == PLANTER ? HOLE : HOLE.north(4);
        if (blocked) {
            // A five-wide legal lane to the entire project and hole. No seven-wide nursery buffer can fit.
            var areas = new ArrayList<>(saved);
            int x = START.getX(), y = START.getY(), z = START.getZ();
            for (int side : new int[]{-1, 1}) areas.add(new ProtectedArea(level.dimension().identifier().toString(),
                    x - 64, y - 14, z + (side < 0 ? -64 : 3), x + 80, y + 14, z + (side < 0 ? -3 : 64)));
            Protection.configure(areas);
        }
        check(p.blockPosition().equals(START) && site.needsApproach(START, 0) && Farm.ready(p)
                && level.getBlockState(hole).is(Blocks.GRASS_BLOCK) && !tasks.claims().inYard(hole),
                "Expected flat funded approach");
        // Test-only single-cell blast record. Let the normal dispatcher offer and lease it.
        Craters.lost(level, hole, level.getBlockState(hole), Vec3.atCenterOf(hole));
        level.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
        check(Craters.recorded(level, hole) && Craters.available(level) && !Craters.plot(level, hole)
                && SiteDamage.owner(level, hole) == SiteDamage.Owner.NONE && Protection.permits(p, hole)
                && CraterMaterials.spendable("dirt", 3, 3) == 1, "No competing outside repair");
        command.accept("mode " + hand.alias() + " civilization");
        worker = site.volunteer(hand, p);
        check(worker != null && site.volunteers(hand), "Volunteer refused");
        tasks.start(hand, p, id, worker, result -> end = result);
        started = now;
    }

    private boolean observe(EntityPlayerMPFake p, int age, Consumer<String> command) {
        var level = p.level();
        var bag = p.getInventory();
        boolean second = hand != PLANTER;
        BlockPos hole = second ? HOLE.north(4) : HOLE;
        int now = level.getServer().getTickCount();
        Skill child = field(worker.getClass(), worker, "child");
        Skill walk = field(worker.getClass(), worker, "siteApproach");
        Skill repair = field(worker.getClass(), worker, "repair");
        boolean leased = Craters.view(level).stream().anyMatch(c -> c.cells.containsKey(hole) && hand.id().equals(c.worker));
        approaching |= walk != null && walk == child;
        int uses = p.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_SAPLING);
        if (second) check(uses == 0 && bag.countItem(Items.SPRUCE_SAPLING) == 0
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_SAPLING) == 0, "Replacement acquired or used a seed");
        else check(uses + bag.countItem(Items.SPRUCE_SAPLING) == 1 && (!blocked || uses == 0), "Seed lost or duplicated");
        if (arrived == 0) {
            // Whoever runs may come in on a leap. The place is judged once the feet are down. The way there ends beside the floor as well.
            // The walk is over as soon as something else is done, its name stays for one turn more.
            boolean walking = walk != null && walk == child;
            if (approaching && !walking && !p.onGround()) return false;
            if (!p.onGround() || !(site.atSiteFloor(p.blockPosition()) || approaching && site.away(p.blockPosition()) <= 6) || walking) {
                check(!leased && repair == null && !(child instanceof SiteTimber), "Skipped the approach");
                return false;
            }
            arrived = age;
            check(approaching && site.due().getOrDefault("spruce_log", 0) >= 4
                    && site.due().getOrDefault("spruce_stairs", 0) == 2 && bag.countItem(Items.SPRUCE_STAIRS) == 1
                    && bag.countItem(Items.DIRT) == 3 && uses == 0 && Craters.hasSoil(p)
                    && Farm.ready(p) && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10
                    && p.blockPosition().closerThan(hole, 48) && Protection.permits(p, p.blockPosition())
                    && (Craters.available(level) || leased), "Missing useful stock or eligible repair at grade");
            if (second) check(early == (now < due), "Replacement arrived on the wrong side of the revisit deadline");
            Olympus.LOG.info("LAB_PROGRESS scene=nurseryPriority case={} hand={} arrived={} feet={} leased={} now={} due={}",
                    scenario, hand.alias(), age, p.blockPosition(), leased, now, due);
        }
        if (child instanceof SiteTimber trees) {
            check(!blocked && repair == null && !leased && claimed == 0, "Late or protected planting");
            if (nursery == null) {
                nursery = trees;
                selected = age;
                patch = field(SiteTimber.class, trees, "patch");
                if (second) {
                    check(!early && now >= due && root.equals(patch) && field(SiteTimber.class, trees, "visit") == receipt
                            && field(SiteTimber.class, trees, "plant") == null && (boolean) field(SpruceNursery.Root.class, receipt, "busy"),
                            "Expected only a due visit to the paid root");
                } else {
                    if (replace) receipt = field(SiteTimber.class, trees, "visit");
                    var seen = tasks.claims().sighted(patch.getX(), patch.getZ());
                    check(uses == 0 && seen != null && seen.y() + 1 == patch.getY() && seen.block().equals("grass_block")
                            && !tasks.claims().inYard(patch) && Protection.permits(p, patch)
                            && Craters.available(level) && bag.countItem(Items.SPRUCE_STAIRS) == 1, "Unwitnessed nursery dispatch");
                }
            }
            check(nursery == trees, "Repeated nursery shift");
        } else if (second && nursery != null && inspected == 0) {
            check(field(SiteTimber.class, nursery, "observed") == SpruceNursery.Check.SAPLING
                    && field(SiteTimber.class, nursery, "harvest") == null && Sight.spots(p, root)
                    && p.isWithinBlockInteractionRange(root, 0), "No actual young spruce inspection");
            checkReceipt(p, true);
            inspected = age;
        } else if (nursery != null && root == null) {
            Replant plant = field(SiteTimber.class, nursery, "plant");
            root = plant == null ? null : plant.plantedAt();
            check(root != null && uses == 1 && Sight.spots(p, root) && level.getBlockState(root).is(Blocks.SPRUCE_SAPLING)
                    && !tasks.claims().inYard(root) && !tasks.claims().inUse(p, root) && Protection.permits(p, root),
                    "No confirmed paid planting or claim release");
            planted = age;
            if (replace) {
                check(receipt != null, "Planting had no shared receipt");
                due = field(SpruceNursery.Root.class, receipt, "due");
                int since = field(SpruceNursery.Root.class, receipt, "since");
                check(due - since == 600 && since >= started, "Unexpected initial inspection deadline");
                checkReceipt(p, false);
            }
        }
        boolean skip = blocked || second && early;
        if (claimed == 0 && (leased || repair != null)) {
            check(leased && repair instanceof CraterFill && (skip ? selected == 0 && uses == 0 : (second ? inspected : planted) > selected)
                    && bag.countItem(Items.DIRT) == 3 && level.getBlockState(hole).isAir(), "Repair took priority or lacked a lease");
            claimed = age;
        }
        // One second to look round after a run.
        if (arrived > 0 && age == arrived + SETTLE) {
            int retry = field(worker.getClass(), worker, "nextPlant");
            if (!second) check(retry > now, "No planting attempt at the handoff");
            if (skip) check(claimed >= arrived, "Unavailable nursery delayed optional repair");
            else check(selected >= arrived, "No nursery dispatch at grade");
        }
        if (filled == 0 && !level.getBlockState(hole).isAir()) {
            check(claimed > 0 && level.getBlockState(hole).is(Blocks.DIRT)
                    && p.getStats().getValue(Stats.ITEM_USED, Items.DIRT) == 1 && bag.countItem(Items.DIRT) == 2,
                    "Missing paid crater fill");
            filled = age;
        }
        if (filled == 0 || repair != null) return false;
        boolean departing = replace && !second;
        if (!departing && child == null && field(worker.getClass(), worker, "job") == null) return false;
        check(!leased && !Craters.recorded(level, hole) && (blocked || second || root != null && uses == 1),
                "Unfinished repair or nursery");
        String resumed = worker.detail();
        tasks.cancel(hand, p);
        check(end != null && end.id().equals(id) && !site.volunteers(hand), "Volunteer not released");
        if (departing) {
            check(now < due, "Planter stayed until the inspection was due");
            checkReceipt(p, false);
            Olympus.LOG.info("LAB_PROGRESS scene=nurseryPriority planted={} uses={} root={} departed={} due={}",
                    planted, uses, root, now, due);
            command.accept("spawn Hermes");
            command.accept("mode Hermes manual");
            command.accept("remove Demeter");
            hand = new Agent("Hermes", "Hermes");
            id = UUID.randomUUID();
            worker = null;
            end = null;
            nursery = null;
            patch = null;
            staged = arrived = selected = claimed = filled = 0;
            approaching = false;
            return false;
        }
        if (second) checkReceipt(p, !early);
        tasks.claims().releaseYard(site);
        archive.close();
        Protection.configure(saved);
        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED, speed, level.getServer());
        Olympus.LOG.info("LAB_RESULT scene=nurseryPriority protected={} arrived={} selected={} planted={} root={} "
                        + "claimed={} filled={} resumed={} uses={} case={} hand={} inspected={} action={}",
                blocked, arrived, selected, planted, root, claimed, filled, age, uses, scenario, hand.alias(), inspected, resumed);
        return true;
    }

    // Observing the receipt must not call due(), which would reserve the inspection.
    private void checkReceipt(EntityPlayerMPFake p, boolean renewed) {
        SpruceNursery plots = field(SchematicBuild.class, site, "nursery");
        List<SpruceNursery.Root> roots = field(SpruceNursery.class, plots, "roots");
        int next = field(SpruceNursery.Root.class, receipt, "due");
        check(roots.equals(List.of(receipt)) && root.equals(receipt.pos()) && p.level().getBlockState(root).is(Blocks.SPRUCE_SAPLING)
                && !(boolean) field(SpruceNursery.Root.class, receipt, "busy") && (renewed ? next >= due + 600 : next == due),
                "Paid receipt lost, duplicated, held or wrongly rescheduled");
    }

    private AssertionError failure(String reason, EntityPlayerMPFake p, int age) {
        return new AssertionError(reason + " case=" + scenario + " hand=" + hand.alias() + " due=" + due
                + " inspected=" + inspected + " age=" + age + " feet=" + p.blockPosition()
                + " arrived=" + arrived + " selected=" + selected + " patch=" + patch + " planted=" + planted
                + " claimed=" + claimed + " filled=" + filled + " action=" + worker.detail() + " end=" + end);
    }
}
