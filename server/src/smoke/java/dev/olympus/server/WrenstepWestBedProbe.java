package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** The west arrival before the porch turn. One stale planting in the same 155-target eave slice. */
public final class WrenstepWestBedProbe implements SiteLab {
    private static final BlockPos ORIGIN = new BlockPos(80, SiteStage.FLOOR - 13, 80);
    // Translate the logged feet and bed together from the original ce938aedd7f6a5d3 order.
    private static final BlockPos LIVE = new BlockPos(-65, 94, -2);
    private static final BlockPos WEST = ORIGIN.offset(new BlockPos(-50, 108, 17).subtract(LIVE));
    private static final BlockPos BED = ORIGIN.offset(new BlockPos(-42, 107, 18).subtract(LIVE));
    private final String scene = System.getProperty("olympus.test.labCase", "equipped");
    private final boolean split = scene.equals("split");
    private final List<Agent> crew = Roster.SLOTS.stream().limit(split ? 2 : 1).map(n -> new Agent(n, n)).toList();
    private final int budget = Integer.getInteger("olympus.test.labTicks", 1800);
    private final Set<String> fetching = new HashSet<>();
    private int settle, age, trips, tilled = -1, planted = -1;
    private Tasks tasks;
    private SchematicBuild build;
    private final Skill[] workers = new Skill[crew.size()];
    private record Planting(BlockState soil, BlockState crop) {}
    private final Planting[] previous = new Planting[8];
    private record Motion(int tick, String agent, Vec3 feet, Vec3 velocity, boolean grounded, double fall, int jumps,
                          BlockPos on, BlockState footing, BlockPos heading, BlockPos stance, String approach) {}
    private final java.util.ArrayDeque<Motion> history = new java.util.ArrayDeque<>();

    @Override public int limit() { return budget + 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(split || scene.equals("equipped"), "Use equipped or split");
            tasks = StockProbe.tasks();
            crew.forEach(a -> command.accept("spawn " + a.alias()));
            server.tickRateManager().setTickRate(80);
            return false;
        }
        var level = server.overworld();
        if (build == null) {
            if (!SiteStage.here(server, crew)) return false;
            for (var a : crew) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            setup(server);
        }
        if (age > 0) remember(server);
        for (int x = 21; x <= 24; x++) for (int z = 20; z <= 21; z++) {
            var at = ORIGIN.offset(x, 13, z);
            int index = (x - 21) * 2 + z - 20;
            var now = new Planting(level.getBlockState(at), level.getBlockState(at.above()));
            var before = previous[index];
            previous[index] = now;
            if (at.equals(BED) && age > 0 && planted < 0) continue;
            boolean intact = now.soil().is(Blocks.FARMLAND) && now.crop().is(Blocks.WHEAT);
            if (!intact) {
                Olympus.LOG.info("LAB_WEST_LOSS case={} tick={} soil={} crop={} before={} after={} actions={}",
                        scene, age + 1, at, at.above(), before, now, build.actions());
                for (var sample : history) Olympus.LOG.info("LAB_WEST_STEP {}", sample);
            }
            check(intact, "Lost planting at " + at);
        }
        if (++settle < 30) return false;
        if (age == 0) {
            for (var a : crew) {
                var p = player(server, a);
                var feet = a.equals(crew.getFirst()) ? WEST : WEST.north(2);
                check(p != null && p.onGround() && p.blockPosition().equals(feet) && build.atSiteFloor(feet)
                        && level.noCollision(p, p.getBoundingBox()) && Protection.canWalk(p, feet) && Protection.permits(p, BED)
                        && Protection.permits(p, BED.above()) && !p.isWithinBlockInteractionRange(BED, 0)
                        && !p.isWithinBlockInteractionRange(BED.above(), 0), "Invalid west arrival for " + a.alias());
                check(p.getInventory().countItem(Items.WOODEN_HOE) == (a.equals(crew.getFirst()) ? 1 : 0)
                        && p.getInventory().countItem(Items.WHEAT_SEEDS) == (a.equals(crew.getLast()) ? 1 : 0)
                        && p.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE) == 0
                        && p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == 0, "Invalid starting kit for " + a.alias());
            }
            level.setBlock(BED.above(), Blocks.AIR.defaultBlockState(), 18);
            level.setBlock(BED, Blocks.DIRT.defaultBlockState(), 18);
            check(level.getBlockState(BED).is(Blocks.DIRT) && level.getBlockState(BED.above()).isAir(), "Bad trample");
            Olympus.LOG.info("LAB_WEST_START case={} from={} soil={} hoe={} seed={}", scene, WEST.subtract(ORIGIN),
                    BED.subtract(ORIGIN), crew.getFirst().alias(), crew.getLast().alias());
            for (int i = 0; i < crew.size(); i++) {
                var a = crew.get(i);
                workers[i] = build.member(a);
                tasks.start(a, player(server, a), UUID.randomUUID(), workers[i], build::finished);
            }
        }
        return observe(server, level);
    }

    /** Both bodies through takeoff and landing. Only a failed planting check prints these samples. */
    private void remember(MinecraftServer server) {
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            if (p == null) continue;
            var on = p.getOnPos();
            var worker = workers[i];
            SchematicPlace.Aim aim = field(worker.getClass(), worker, "aim");
            BlockPos heading = field(worker.getClass(), worker, "heading");
            Skill leg = field(worker.getClass(), worker, "child");
            if (history.size() >= 16 * crew.size()) history.removeFirst();
            history.addLast(new Motion(age + 1, crew.get(i).alias(), p.position(), p.getDeltaMovement(), p.onGround(),
                    p.fallDistance, p.getStats().getValue(Stats.CUSTOM, Stats.JUMP), on, p.level().getBlockState(on),
                    heading, aim == null ? null : aim.stance(), leg == null ? worker.detail() : approach(leg)));
        }
    }

    private static String approach(Skill leg) {
        var type = leg.getClass();
        if (type.getEnclosingClass() != SchematicBuild.class || !leg.skillName().equals("follow")) return leg.detail();
        List<SchematicRoute.Step> steps = field(type, leg, "steps");
        int index = field(type, leg, "index");
        int far = field(type, leg, "far");
        boolean direct = field(type, leg, "direct");
        if (index < 1 || index >= steps.size()) return leg.detail();
        return "yard direct=" + direct + " from=" + steps.get(index - 1) + " next=" + steps.get(index)
                + (far > index && far < steps.size() ? " stride=" + steps.get(far) : "");
    }

    private void setup(MinecraftServer server) {
        var level = server.overworld();
        // X15..18 are outside the recorded slice. Stage a level approach without adding stairs or supports by the bed.
        for (int x = 15; x <= 25; x++) for (int z = 17; z <= 22; z++) {
            var at = ORIGIN.offset(x, 13, z);
            level.getChunkAt(at);
            check(level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK), "Expected the flat lab floor");
            if (x < 19) level.setBlock(at, Blocks.COBBLESTONE.defaultBlockState(), 18);
        }
        var model = WrenstepEaveProbe.drawing(false);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-West-Bed.schem", model, recipes, Map.of(),
                (x, y, z) -> y == 12 && x >= 19 && x <= 25 && z >= 17 && z <= 22 ? Blocks.GRASS_BLOCK.defaultBlockState() : null);
        check(model.specified() == 155 && plan.targets.size() == 155 && BED.equals(ORIGIN.offset(23, 13, 20))
                && WEST.equals(ORIGIN.offset(15, 14, 19)), "Different Wrenstep slice or grade");
        for (var target : plan.targets)
            level.setBlock(ORIGIN.offset(target.x(), target.y(), target.z()), plan.state(target), 18);
        var done = new BitSet();
        done.set(0, plan.targets.size());
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                model.width(), model.height(), model.length(), plan.targets.size(), SchematicArchive.encode(done), List.of(), false, true);
        build = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of("west-bed.json")), recipes, receipt);
        tasks.claims().reserveYard(build, build.area());
        for (var a : crew) {
            var p = player(server, a);
            SiteStage.put(p, a.equals(crew.getFirst()) ? WEST : WEST.north(2));
            SiteStage.kit(p, a.equals(crew.getFirst()) ? Map.of("wooden_hoe", 1) : Map.of());
            if (a.equals(crew.getLast())) SiteStage.give(p, "wheat_seeds", 1);
        }
    }

    private boolean observe(MinecraftServer server, ServerLevel level) {
        age++;
        int hoes = 0, wear = 0, seeds = 0, used = 0, sown = 0;
        for (var a : crew) {
            var p = player(server, a);
            check(p != null && p.level() == level && p.isAlive() && Survival.allowed(a, p), "Lost " + a.alias());
            var bag = p.getInventory();
            var stats = p.getStats();
            hoes += bag.countItem(Items.WOODEN_HOE);
            seeds += bag.countItem(Items.WHEAT_SEEDS);
            for (var stack : bag.getNonEquipmentItems()) if (stack.is(Items.WOODEN_HOE)) wear += stack.getDamageValue();
            used += stats.getValue(Stats.ITEM_USED, Items.WOODEN_HOE);
            sown += stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS);
            check(stats.getValue(Stats.BLOCK_MINED, Blocks.WHEAT) == 0 && stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0
                    && stats.getValue(Stats.ITEM_USED, Items.DIRT) == 0 && stats.getValue(Stats.ITEM_CRAFTED, Items.WOODEN_HOE) == 0,
                    "Unexpected harvest, soil replacement or tool craft");
        }
        // A local handoff can count as FETCH. Count actual supply outings, including the preliminary descent.
        for (var action : build.actions()) {
            int at = action.indexOf('@');
            var name = action.substring(0, at >= 0 ? at : action.indexOf('['));
            if (action.contains("] climbing down to fetch ") || action.contains("] leaving the protected area to fetch ")
                    || action.contains("] fetching ") || action.contains("[materialtrip]") || action.contains("[siteerrand]")) {
                if (fetching.add(name)) {
                    trips++;
                    Olympus.LOG.info("LAB_WEST_TRIP tick={} trips={} action={}", age, trips, action);
                }
            } else fetching.remove(name);
        }
        boolean farm = level.getBlockState(BED).is(Blocks.FARMLAND);
        boolean crop = level.getBlockState(BED.above()).is(Blocks.WHEAT);
        if (farm && tilled < 0) {
            check(used == 1 && wear == 1, "No paid till");
            tilled = age;
        }
        if (crop && planted < 0) {
            check(tilled > 0 && age > tilled && sown == 1 && seeds == 0, "No paid sowing after till");
            planted = age;
        }
        boolean end = !build.active() || age >= budget;
        if (end || age == tilled || age == planted || age % 300 == 0)
            Olympus.LOG.info("LAB_WEST_BED case={} ticks={} tilled={} planted={} trips={} verified={} paid={} open={} actions={} reasons={}",
                    scene, age, tilled, planted, trips, build.verified(), build.stats().paid(), build.open(4), build.actions(), build.stats().reasons(4));
        if (!end) return false;
        for (var a : crew) {
            var p = player(server, a);
            var stats = p.getStats();
            Olympus.LOG.info("LAB_WEST_WORKER agent={} hoe={} seed={}", a.alias(), stats.getValue(Stats.ITEM_USED, Items.WOODEN_HOE),
                    stats.getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS));
            for (var item : List.of(Items.WOODEN_HOE, Items.WHEAT_SEEDS)) {
                int initial = a.equals(item == Items.WOODEN_HOE ? crew.getFirst() : crew.getLast()) ? 1 : 0;
                int spent = item == Items.WHEAT_SEEDS ? stats.getValue(Stats.ITEM_USED, item) : 0;
                check(p.getInventory().countItem(item) + spent + stats.getValue(Stats.ITEM_DROPPED, item)
                        == initial + stats.getValue(Stats.ITEM_PICKED_UP, item), "Unpaid transfer for " + a.alias());
            }
        }
        check(build.built() && build.verified() == 155 && build.stats().paid() == 2 && build.outstandingTemporary() == 0
                && farm && crop && planted > tilled && hoes == 1 && wear == 1 && seeds == 0 && used == 1 && sown == 1,
                "Unfinished or unpaid west planting");
        check(trips <= 1 && build.stats().deferrals("wooden_hoe") <= 1 && build.stats().deferrals("wheat_seeds") <= 1,
                "Repeated supply trip or sourcing wait");
        return true;
    }
}
