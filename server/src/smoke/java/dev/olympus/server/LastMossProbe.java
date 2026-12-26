package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** One remaining masonry input and one unpaid shrub. Only run the field trip, not the placement crew. */
public final class LastMossProbe implements SiteLab {
    private static final String MOSS = "moss_block", SHRUB = "flowering_azalea";
    private static final BlockPos SOURCE = new BlockPos(200, SiteStage.FLOOR - 1, 200);
    private static final BlockPos FEET = SOURCE.above().west(2), SITE = FEET.west(40);
    private final Agent worker = new Agent("Demeter", "Demeter");
    private final String scene = System.getProperty("olympus.test.labCase", "grow");
    private final boolean grow = scene.equals("grow");
    private final Set<BlockPos> grown = new HashSet<>();
    private Tasks tasks;
    private SchematicBuild build;
    private Tasks.Completion end;
    private Skill trip;
    private int settle, age, shrubs;
    private int lastCut = -100, breaks, receipts, traces;
    private boolean lost;

    @Override public int limit() { return 2400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(List.of("grow", "noMeal", "protected").contains(scene), "Unknown last moss case " + scene);
            tasks = StockProbe.tasks();
            command.accept("spawn " + worker.alias());
            return false;
        }
        var p = player(server, worker);
        if (build != null) return observe(p);
        if (p == null || !p.onGround()) return false;
        if (++settle == 1) {
            command.accept("mode " + worker.alias() + " manual");
            var level = server.overworld();
            for (int x : new int[]{-8, 8}) for (int z : new int[]{-8, 8}) level.getChunkAt(SOURCE.offset(x, 0, z));
            // The disposable flat world's entire pad starts bare, with one natural spread surface.
            for (var at : pad()) {
                level.setBlock(at.above(2), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(at.above(), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(at, (at.equals(SOURCE) ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
            }
            SiteStage.put(p, FEET);
            SiteStage.kit(p, scene.equals("noMeal") ? Map.of() : Map.of("bone", 1));
            return false;
        }
        if (settle < 20) return false;
        return begin(server, p);
    }

    private static Iterable<BlockPos> pad() {
        return BlockPos.betweenClosed(SOURCE.offset(-4, 0, -4), SOURCE.offset(4, 0, 4));
    }

    private boolean begin(MinecraftServer server, EntityPlayerMPFake p) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("last-moss", 1, 2, 1,
                Map.of(BlockPos.ZERO, "minecraft:" + MOSS, BlockPos.ZERO.above(), "minecraft:" + SHRUB)));
        var recipes = SchematicPlan.executable(SchematicRecipes.capture(server));
        build = new SchematicBuild(plan, SITE, List.of(worker), tasks, new SchematicArchive(Path.of("last-moss.json")), recipes, null);
        var claims = tasks.claims();
        claims.reserveYard(build, build.area());
        check(build.active() && build.due().equals(Map.of(MOSS, 1, SHRUB, 1)), "Unexpected bill " + build.due());
        var bill = SchematicMaterials.plan(build.due(), SchematicSupply.held(p), recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var wants = WayWant.of(bill.gather(), MOSS, item -> StudioHarvest.slot(p, item) >= 0);
        check(wants.equals(List.of(new WayWant(SHRUB, 1))) && bill.gather().getOrDefault(MOSS, 0) == 1,
                "Expected a single moss trip with a shrub still wanted " + bill.gather());
        var upper = SITE.offset(plan.width(), plan.height() + 2, plan.length());
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(SOURCE).add(0, .98, 0));
        var sight = new OutcropSight(claims, MOSS, SITE, upper);
        check(p.blockPosition().equals(FEET) && SchematicSupply.fieldReady(p) && Sight.hits(hit, SOURCE)
                && sight.inspect(p, hit) != null, "Expected a visible source outside the yard");
        var patch = SeedPatch.moss(p, claims, SOURCE);
        check((patch == null) == scene.equals("noMeal"), "Unexpected fertilizer eligibility");
        if (scene.equals("protected")) {
            // A newly protected neighbour inside the spread must veto even an already selected action.
            var saved = Protection.areas();
            var areas = new ArrayList<>(saved);
            try {
                for (var cell : List.of(SOURCE.east(2), SOURCE)) {
                    int x = cell.getX(), y = cell.getY(), z = cell.getZ();
                    areas.add(new ProtectedArea(p.level().dimension().identifier().toString(), x, y, z, x, y, z));
                    Protection.configure(areas);
                    if (cell.equals(SOURCE)) check(sight.inspect(p, hit) == null, "Protected moss eligible for cutting");
                    else check(Protection.permits(p, SOURCE) && SeedPatch.moss(p, claims, SOURCE) == null
                            && patch.tick(p) == Skill.Outcome.FAILED, "Growth reached protected ground");
                }
            } finally {
                Protection.configure(saved);
                patch.stop(p);
                claims.releaseYard(build);
            }
            check(p.getInventory().countItem(Items.BONE) == 1 && p.getStats().getValue(Stats.ITEM_USED, Items.BONE_MEAL) == 0
                    && p.level().getBlockState(SOURCE).is(Blocks.MOSS_BLOCK), "Protection cost the source or fertilizer");
            Olympus.LOG.info("LAB_LAST_MOSS protected spread and direct cut vetoed");
            return true;
        }
        var skill = SchematicSupply.next(tasks, worker, p, MOSS, 1, 0, recipes, SITE, upper);
        check(skill instanceof MaterialTrip trip && trip.item().equals(MOSS), "Expected field search " + skill);
        ((MaterialTrip) skill).also(new Wayside(claims, wants, SITE, upper));
        trip = skill;
        tasks.start(worker, p, UUID.randomUUID(), skill, result -> end = result);
        return false;
    }

    /** Observe the staged pad at the break, around pickup delay and on receipt. Never feed it to the worker. */
    private void trace(EntityPlayerMPFake p, int mined, int picked) {
        if (traces >= 12) return;
        if (breaks != mined) lastCut = age;
        int elapsed = age - lastCut;
        if (elapsed != 0 && elapsed != 8 && elapsed != 12 && elapsed != 28 && picked == receipts && end == null) return;
        breaks = mined;
        receipts = picked;
        traces++;
        var items = new ArrayList<ItemEntity>();
        p.level().getEntities(EntityTypeTest.forClass(ItemEntity.class), new AABB(SOURCE).inflate(6),
                e -> e.isAlive() && e.getItem().is(Items.MOSS_BLOCK), items, 4);
        var feet = p.blockPosition();
        var stance = new NavigationTerrain(p, false).overDrifts().lavaMargin()
                .at(new NavigationRoute.Cell(feet.getX(), feet.getZ()));
        var holes = grown.stream().filter(at -> !p.level().getBlockState(at).is(Blocks.MOSS_BLOCK))
                .limit(4).map(BlockPos::toShortString).toList();
        Olympus.LOG.info("LAB_MOSS_PICKUP t={} sinceCut={} at={} cover={} stance={} holes={} mined={} picked={} drops={} action={}",
                age + 1, elapsed, p.position(), p.level().getBlockState(feet), stance, holes, mined, picked,
                items.stream().map(e -> e.position() + " visible=" + Recovery.visible(p, e)
                        + " landed=" + e.onGround() + " delayed=" + e.hasPickUpDelay()).toList(), trip.detail());
    }

    private boolean observe(EntityPlayerMPFake p) {
        check(p != null && p.isAlive() && Survival.allowed(worker, p), "Lost moss worker");
        var stats = p.getStats();
        int used = stats.getValue(Stats.ITEM_USED, Items.BONE_MEAL);
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK);
        int flowers = stats.getValue(Stats.ITEM_PICKED_UP, Items.FLOWERING_AZALEA);
        lost |= !p.level().getBlockState(SOURCE).is(Blocks.MOSS_BLOCK);
        if (used == 1 && grown.isEmpty()) {
            // Snapshot only the staged pad immediately after vanilla's use, before the first cut.
            for (var at : pad()) {
                if (!at.equals(SOURCE) && p.level().getBlockState(at).is(Blocks.MOSS_BLOCK)) grown.add(at.immutable());
                if (p.level().getBlockState(at.above()).is(Blocks.FLOWERING_AZALEA)) shrubs++;
            }
            check(!grown.isEmpty() && mined == 0, "No new moss before the first cut");
        }
        trace(p, mined, picked);
        if (++age < 900 && end == null) return false;
        tasks.claims().releaseYard(build);
        long taken = grown.stream().filter(at -> !p.level().getBlockState(at).is(Blocks.MOSS_BLOCK)).count();
        var bag = p.getInventory();
        Olympus.LOG.info("LAB_LAST_MOSS case={} tick={} lostSource={} used={} meal={} newMoss={} newCuts={} mined={} picked={} shrubs={} pickedShrubs={} end={}",
                scene, age, lost, used, bag.countItem(Items.BONE_MEAL), grown.size(), taken, mined, picked, shrubs, flowers, end);
        check(end != null && end.status().equals("succeeded") && mined == 1 && picked == 1 && bag.countItem(Items.MOSS_BLOCK) == 1,
                "Expected a real moss pickup and return " + end);
        check(used == (grow ? 1 : 0) && stats.getValue(Stats.ITEM_CRAFTED, Items.BONE_MEAL) == 3 * used
                && bag.countItem(Items.BONE) == 0 && bag.countItem(Items.BONE_MEAL) == 2 * used
                && lost != grow && taken == used, "Expected the original moss intact only after paid growth");
        check(flowers <= shrubs && bag.countItem(Items.FLOWERING_AZALEA) == flowers, "Unearned shrub credit");
        return true;
    }
}
