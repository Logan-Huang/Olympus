package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable first leg only. The crew must dispatch, traverse the broken porch and pay for repairs. */
public final class MangrovePocketProbe implements SiteLab {
    private static final String LOG = "mangrove_log", SLAB = "mangrove_slab", PLANK = "spruce_planks";
    private static final List<Agent> CREW = List.of(new Agent("Atlas", "Atlas"), new Agent("Athena", "Athena"),
            new Agent("Hermes", "Hermes"));
    // Relative to the public order, bot11 started at 23,15,15 and fell to 18,13,18.
    // The next paid plank was at 18,14,19. Translate onto flat terrain with two blocks of relief.
    private static final BlockPos ORIGIN = new BlockPos(48, SiteStage.FLOOR - 13, 48);
    private static final BlockPos START = ORIGIN.offset(23, 15, 15);
    private static final BlockPos POCKET = ORIGIN.offset(18, 13, 18);
    private static final BlockPos GAP = POCKET.above();
    private static final String CASE = System.getProperty("olympus.test.labCase", "south");
    // Replay each observed bearing independently from the same interior approach.
    private static final int PRIOR = switch (CASE) {
        case "south" -> 22;
        case "west" -> 23;
        case "east" -> 25;
        default -> throw new IllegalArgumentException("Expected south, west or east");
    };
    private static final float YAW = PRIOR == 22 ? -11.25f : PRIOR == 23 ? 78.75f : 303.75f;
    private static final Vec3 AXIS = Vec3.directionFromRotation(0, YAW);

    private final Map<Agent, Skill> workers = new LinkedHashMap<>();
    private final Set<CrewGift> plankGifts = new HashSet<>();
    private final BitSet standing = new BitSet(), cut = new BitSet();
    private SchematicPlan plan;
    private SchematicBuild build;
    private Agent scout;
    private MaterialTrip first;
    private BitSet done, paid;
    private int age, gap = -1, dispatch, crossing, out, repaired, mined, picked, dropped, used, pocketTicks;
    private double forward;

    @Override public int limit() { return 4_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (scout == null) {
            check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && tasks.activeCount() == 0,
                    "Expected a fresh SiteLab");
            for (var a : CREW) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            scout = CREW.getLast();
            return false;
        }
        if (build == null) {
            if (SiteStage.here(server, CREW)) stage(server, level, tasks);
            return false;
        }
        if (workers.isEmpty()) {
            if (!SiteStage.here(server, CREW)) return false;
            tasks.claims().reserveYard(build, build.area());
            for (var a : CREW) {
                var worker = build.member(a);
                workers.put(a, worker);
                tasks.start(a, player(server, a), UUID.randomUUID(), worker, build::finished);
            }
            return false;
        }
        age++;
        if (age > 3_200 || !build.active()) throw new AssertionError("No paid departure " + report(server));
        if (age % 400 == 0) Olympus.LOG.info("LAB_PROGRESS scene=mangrovePocket {}", report(server));
        var p = player(server, scout);
        mined = picked = dropped = used = 0;
        int held = 0;
        for (var a : CREW) {
            var body = player(server, a);
            check(body != null && body.isAlive() && Survival.allowed(a, body), "Lost builder " + a.alias());
            mined += body.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_PLANKS);
            picked += body.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_PLANKS);
            dropped += body.getStats().getValue(Stats.ITEM_DROPPED, Items.SPRUCE_PLANKS);
            used += body.getStats().getValue(Stats.ITEM_USED, Items.SPRUCE_PLANKS);
            held += body.getInventory().countItem(Items.SPRUCE_PLANKS);
            var worker = workers.get(a);
            // The receiver retains the request across many ticks, then replaces it on its next ask.
            CrewGift gift = field(worker.getClass(), worker, "taking");
            if (gift != null && PLANK.equals(gift.item())) {
                check(gift.recipient() == body, "Wrong plank recipient " + a.alias());
                plankGifts.add(gift);
            }
            MaterialTrip trip = field(worker.getClass(), worker, "expedition");
            if (trip == null || !LOG.equals(trip.item()) || trip == first) continue;
            if (first != null) throw new AssertionError("Repeat mangrove dispatch by " + a.alias() + " at "
                    + body.blockPosition().subtract(ORIGIN) + " " + report(server));
            float yaw = field(MaterialTrip.class, trip, "yaw");
            int due = field(MaterialTrip.class, trip, "due");
            check(a.equals(scout) && p.blockPosition().equals(START) && yaw == YAW && due == 1
                    && done.equals(standing) && paid.isEmpty() && build.due().equals(Map.of(PLANK, 1, SLAB, 2))
                    && level.getBlockState(GAP).isAir(), "Unexpected first dispatch " + a.alias() + " " + report(server));
            first = trip;
            dispatch = age;
        }
        if (first == null) return false;
        var feet = p.blockPosition();
        if (feet.equals(POCKET)) pocketTicks++;
        var worker = workers.get(scout);
        if (out == 0 && first.homebound()) throw new AssertionError("Early turn " + report(server));
        // A short escape may take over. Only the original outbound child can earn departure.
        if (out == 0 && tasks.assigned(scout, worker) && field(worker.getClass(), worker, "child") == first) {
            if (crossing == 0 && feet.getZ() >= GAP.getZ()) {
                check(Math.abs(feet.getX() - GAP.getX()) <= 1 && level.getBlockState(GAP).isAir(),
                        "Bypassed or filled the pocket before crossing " + report(server));
                crossing = age;
            }
            forward = p.position().subtract(Vec3.atBottomCenterOf(START)).dot(AXIS);
            if (crossing > 0 && forward > 24 && build.away(feet) > 0 && p.onGround() && !p.isInLiquid()) {
                check(p.getHealth() == p.getMaxHealth(), "Unsafe exit " + report(server));
                out = age;
            }
        }
        var missing = (BitSet) standing.clone();
        missing.andNot(done);
        cut.or(missing);
        if (done.get(gap) && repaired == 0) repaired = age;
        if (out == 0 || repaired == 0 || !missing.isEmpty() || picked < mined + dropped) return false;
        var restored = (BitSet) cut.clone();
        restored.set(gap);
        for (int i = restored.nextSetBit(0); i >= 0; i = restored.nextSetBit(i + 1)) {
            var at = build.at(plan.targets.get(i));
            check(level.getBlockState(at).is(Blocks.SPRUCE_PLANKS) && paid.get(i), "Unpaid repair at " + at);
        }
        int delivered = deliveries(server);
        check(dropped == delivered && picked == mined + delivered
                && used == mined + 1 && held == 0 && mined == cut.cardinality()
                && paid.equals(restored) && build.stats().paid() == used && build.due().equals(Map.of(SLAB, 2))
                && build.verified() == build.total() - 2, "Plank accounting delivered=" + delivered + " " + report(server));
        check(level.getEntitiesOfClass(ItemEntity.class, new AABB(GAP).inflate(32),
                e -> e.getItem().is(Items.SPRUCE_PLANKS)).isEmpty(), "Loose plank at the site");
        Olympus.LOG.info("LAB_RESULT scene=mangrovePocket yaw={} worker={} dispatch={} crossing={} pocketTicks={} "
                        + "out={} forward={} repaired={} mined={} picked={} used={} dropped={} delivered={} dueSlabs=2",
                YAW, scout.alias(), dispatch, crossing, pocketTicks, out, forward, repaired, mined, picked, used, dropped, delivered);
        return true;
    }

    /** A handoff adds a vanilla pickup without mining. Require both sides of each completed gift. */
    private int deliveries(MinecraftServer server) {
        var sent = new HashMap<ServerPlayer, Integer>();
        var received = new HashMap<ServerPlayer, Integer>();
        int total = 0;
        for (var gift : plankGifts) {
            if (gift.ended() == 0 || gift.failed()) continue;
            ServerPlayer donor = field(CrewGift.class, gift, "donor");
            int count = field(CrewGift.class, gift, "thrown");
            check(donor != gift.recipient() && count > 0, "Invalid plank handoff");
            sent.merge(donor, count, Integer::sum);
            received.merge(gift.recipient(), count, Integer::sum);
            total += count;
        }
        for (var a : CREW) {
            var body = player(server, a);
            var stats = body.getStats();
            int initial = a.equals(CREW.getFirst()) ? 1 : 0;
            int took = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_PLANKS);
            int gave = stats.getValue(Stats.ITEM_DROPPED, Items.SPRUCE_PLANKS);
            int spent = stats.getValue(Stats.ITEM_USED, Items.SPRUCE_PLANKS);
            check(gave == sent.getOrDefault(body, 0) && took >= received.getOrDefault(body, 0)
                    && stats.getValue(Stats.ITEM_CRAFTED, Items.SPRUCE_PLANKS) == 0
                    && initial + took == gave + spent + body.getInventory().countItem(Items.SPRUCE_PLANKS),
                    "Unbalanced planks for " + a.alias() + " picked=" + took + " dropped=" + gave + " used=" + spent);
        }
        return total;
    }

    private void stage(MinecraftServer server, ServerLevel level, Tasks tasks) {
        server.tickRateManager().setTickRate(100);
        var recipes = SchematicRecipes.capture(server);
        plan = SchematicPlan.analyze("Studio-Site-MangrovePocket.schem", model(), recipes, Map.of());
        for (int i = 0; i < plan.targets.size(); i++) {
            var t = plan.targets.get(i);
            var at = ORIGIN.offset(t.x(), t.y(), t.z());
            if (at.equals(GAP)) { gap = i; continue; }
            if (SLAB.equals(t.item())) continue;
            level.getChunkAt(at);
            level.setBlock(at, plan.state(t), 2 | 16);
            standing.set(i);
        }
        check(gap >= 0 && standing.cardinality() == plan.targets.size() - 3 && level.getBlockState(POCKET).isAir()
                && level.getBlockState(GAP).isAir() && level.getBlockState(GAP.south()).is(Blocks.SPRUCE_PLANKS),
                "Expected a two-deep missing plank and two open slab cells");
        var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ(),
                plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(standing),
                List.of(), false, true);
        build = new SchematicBuild(plan, ORIGIN, CREW, tasks, new SchematicArchive(Path.of("mangrove-pocket.json")), recipes, receipt);
        SiteStage.looked(build, "mangrove_log");
        done = field(SchematicBuild.class, build, "done");
        paid = field(SchematicBuild.class, build, "paidHere");
        // At 16 blocks from the footprint the crew counts the board, but only the inside worker can scout.
        for (int i = 0; i < CREW.size(); i++) {
            var body = player(server, CREW.get(i));
            SiteStage.put(body, i == 2 ? START : ORIGIN.offset(12 + 12 * i, 13, 44));
            SiteStage.kit(body, Map.of("iron_axe", 1, "bread", 3));
            if (i == 0) SiteStage.give(body, PLANK, 1);
        }
        // Only the pre-run bearing history is staged. The crew chooses the worker, species and actual trip.
        var map = tasks.claims().vision.forage;
        for (int i = 0; i < PRIOR; i++) map.departed(LOG, (i + 2) % 4);
    }

    // Hypothetical room, three-wide south opening, flanking posts, lower landing and slab locations.
    // Only the relative start, pocket and adjacent plank are known from the activity log.
    private static SchematicFile.Model model() {
        var cells = new short[37 * 26 * 29];
        Arrays.fill(cells, (short) -1);
        var m = new SchematicFile.Model("schem", 37, 26, 29, List.of("minecraft:cobblestone",
                "minecraft:spruce_planks", "minecraft:spruce_log", "minecraft:cobblestone_stairs[facing=north]",
                "minecraft:dirt_path", "minecraft:mangrove_slab[type=bottom]"), cells, 0, 0, 0, 0, 1);
        for (int x = 11; x <= 25; x++) for (int z = 9; z <= 21; z++) {
            boolean lane = x >= 17 && x <= 19;
            if (z > 17 && !lane && x != 16 && x != 20) continue;
            if (x != 18 || z != 18) cells[m.index(x, 13, z)] = 0;
            cells[m.index(x, 14, z)] = (short) (z == 21 ? 3 : 1);
            if (z == 21) cells[m.index(x, 13, 22)] = 4;
            if (z == 9 || z <= 17 && (x == 11 || x == 25) || z >= 17 && z < 21 && !lane)
                for (int y = 15; y <= 17; y++) cells[m.index(x, y, z)] = 2;
        }
        for (int x : List.of(13, 14)) cells[m.index(x, 15, 11)] = 5;
        int count = 0;
        for (short cell : cells) if (cell >= 0) count++;
        return new SchematicFile.Model(m.format(), m.width(), m.height(), m.length(), m.palette(), cells, count,
                0, 0, 0, 1).withSections(null, 13);
    }

    private String report(MinecraftServer server) {
        return "age=" + age + " yaw=" + YAW + " feet=" + player(server, scout).blockPosition().subtract(ORIGIN)
                + " dispatch=" + dispatch + " crossing=" + crossing + " pocketTicks=" + pocketTicks + " out=" + out
                + " repaired=" + repaired + " mined=" + mined + " picked=" + picked + " dropped=" + dropped + " used=" + used
                + " cut=" + cut + " due=" + build.due() + " jobs=" + build.actions();
    }
}
