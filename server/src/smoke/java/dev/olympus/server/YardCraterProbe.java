package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The owner's picture: two finished houses six blocks apart in the snow, a double creeper crater between them that reaches
 * under the sandstone base of one, dirt, sand, stone and copper ore laid open, and small holes somebody dug for earth.
 * Both creepers are real. Everything after {@code LAB_YARD start} is the shipped server with two residents at leisure.
 * {@code -PlabCase}:
 * <ul>
 * <li>{@code blast}: the server saw the explosions.</li>
 * <li>{@code old}: the craters are from before there was a record, and the loose blocks have long gone.</li>
 * <li>{@code human}: as {@code old}, with a pit and a marked shaft of the owner that have to stay as they are.</li>
 * </ul>
 * {@code -PlabZone=true} adds a yard near by, so that the ground counts as home even for a server that knows only settlement houses.
 */
public final class YardCraterProbe implements SiteLab {
    private static final String CASE = System.getProperty("olympus.test.labCase", "blast");
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 14_000);
    private static final List<String> CREW = List.of("Atlas", "Hermes");
    private static final BlockPos HALL = new BlockPos(200, SiteStage.FLOOR, 200), ANNEX = HALL.offset(15, 0, 0);
    private static final int WIDE = 9, AROUND = 12, DEEP = 6;
    /** Column beside the hall's corner, and how deep. */
    private static final int[][] HOLES = {{-3, 2, 1}, {-4, 2, 1}, {-3, 7, 2}, {4, 12, 1}, {5, 12, 1}, {11, 13, 2}, {17, -4, 2}, {27, 3, 1}, {27, 4, 1}, {20, 12, 1}};
    /** The owner's own: an open pit of three by two, and a shaft with a torch at its rim. */
    private static final int[][] PIT = {{-9, 10}, {-8, 10}, {-9, 11}, {-8, 11}, {-9, 12}, {-8, 12}}, SHAFT = {{8, -8}};

    private final Map<BlockPos, String> ground = new LinkedHashMap<>();
    private final Set<BlockPos> crater = new LinkedHashSet<>(), holes = new LinkedHashSet<>(), kept = new LinkedHashSet<>();
    private final Map<BlockPos, String> houses = new LinkedHashMap<>();
    private Creeper creeper;
    private int age = -400, blasts, quiet, lost, first, seen;

    @Override public int limit() { return BUDGET + 1500; }

    private static SchematicProbe.Spec house(String name, String base, String wall) {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < WIDE; x++) for (int z = 0; z < WIDE; z++) {
            boolean edge = x == 0 || z == 0 || x == WIDE - 1 || z == WIDE - 1;
            b.put(new BlockPos(x, 0, z), edge ? base : wall);
            b.put(new BlockPos(x, 4, z), wall);
            if (edge && !(x == 4 && z == 0)) for (int y = 1; y < 4; y++) b.put(new BlockPos(x, y, z), wall);
        }
        return new SchematicProbe.Spec(name, WIDE, 5, WIDE, b);
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        age++;
        if (age == -399) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            for (var name : CREW) command.accept("spawn " + name);
        }
        if (age == -300 && CREW.stream().anyMatch(n -> server.getPlayerList().getPlayer(new Agent(n, n).id()) == null)) age--;
        if (age == -299) for (var name : CREW) command.accept("mode " + name + " manual");
        if (age == -290) stage(server, level);
        if (age == -280) blast(level, HALL.offset(12, 0, 4));
        if (age > -280 && blasts < 2) {
            if (creeper.isAlive()) { age--; return false; }
            // The second one stands on the rim of the first hole, against the annex.
            if (++blasts == 1) blast(level, HALL.offset(12, 0, 6));
        }
        if (age == -200) settle(server, level);
        if (age == -100) {
            for (int i = 0; i < CREW.size(); i++) {
                var p = player(server, i);
                SiteStage.kit(p, Map.of("iron_pickaxe", 1, "stone_shovel", 1, "stone_axe", 1, "iron_sword", 1, "bread", 24, "spruce_log", 16));
                SiteStage.put(p, HALL.offset(3 + 4 * i, 0, -3));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
        }
        if (age < 0) return false;
        if (age == 0) {
            first = open(level, ground.keySet());
            Olympus.LOG.info("LAB_YARD start case={} open={} crater={} holes={} houseLost={} recorded={}", CASE, first, crater.size(), holes.size(),
                    open(level, houses.keySet()), record(level));
            for (var name : CREW) command.accept("mode " + name + " civilization");
        }
        if (age % 500 == 0) Olympus.LOG.info("LAB_YARD case={} age={} open={} crater={} holes={} recorded={} doing={}", CASE, age,
                open(level, ground.keySet()), open(level, crater), open(level, holes), record(level), doing(server));
        for (var at : kept) if (level.getBlockState(at).isCollisionShapeFullBlock(level, at))
            throw new AssertionError("Filled the owner's own pit at " + at.toShortString());
        int now = open(level, ground.keySet());
        quiet = now == seen && Craters.view(level).isEmpty() ? quiet + 1 : 0;
        seen = now;
        if (age < BUDGET && !(now == 0 || quiet > 3000)) return false;
        result(server, level, now);
        return true;
    }

    private void result(MinecraftServer server, ServerLevel level, int now) {
        var tops = new TreeMap<String, Integer>();
        var fresh = new ArrayList<String>();
        int steps = 0;
        for (var at : ground.keySet()) {
            var state = level.getBlockState(at);
            if (at.getY() == SiteStage.FLOOR - 1 && (crater.contains(at) || holes.contains(at))) tops.merge(id(state), 1, Integer::sum);
            if (state.isAir() && !crater.contains(at) && !holes.contains(at)) fresh.add(at.subtract(HALL).toShortString());
        }
        for (var at : houses.keySet()) if (level.getBlockState(at).isAir()) lost++;
        for (var at : crater) if (at.getY() == SiteStage.FLOOR - 1 && !level.getBlockState(at).isCollisionShapeFullBlock(level, at)) steps++;
        Olympus.LOG.info("LAB_RESULT case={} before={} after={} crater={}/{} holes={}/{} freshHoles={} notLevel={} tops={} houseLost={} age={} left={} doing={}",
                CASE, first, now, open(level, crater), crater.size(), open(level, holes), holes.size(), fresh, steps, tops, lost, age,
                record(level), doing(server));
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        for (int x = -32; x <= 56; x += 8) for (int z = -32; z <= 48; z += 8) level.getChunkAt(HALL.offset(x, 0, z));
        for (int i = 0; i < CREW.size(); i++) {
            var p = player(server, i);
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, HALL.offset(-30, 0, 4 * i));
        }
        var archive = archive();
        for (var place : Map.of(HALL, house("Yard-hall", "minecraft:stone_bricks", "minecraft:spruce_planks"),
                ANNEX, house("Yard-annex", "minecraft:sandstone", "minecraft:spruce_planks")).entrySet()) {
            var origin = place.getKey();
            var plan = SiteStage.plan(server, place.getValue());
            SiteStage.stand(level, origin, place.getValue().blocks());
            var done = new BitSet();
            done.set(0, plan.targets.size());
            archive.record(new SchematicArchive.Site(plan.fingerprint, plan.name, origin.getX(), origin.getY(), origin.getZ(), plan.width(),
                    plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(done), List.of(), true));
            for (var at : place.getValue().blocks().keySet()) houses.put(origin.offset(at), id(level.getBlockState(origin.offset(at))));
        }
        // Sand over sandstone at the north end of the gap, stone and copper close under the turf in its middle.
        for (int x = 9; x < 15; x++) for (int z = -5; z <= 2; z++) for (int y = 1; y <= 3; y++)
            level.setBlock(HALL.offset(x, -y, z), (y < 3 ? Blocks.SAND : Blocks.SANDSTONE).defaultBlockState(), 2);
        for (int x = 9; x < 12; x++) for (int z = 3; z < 7; z++) level.setBlock(HALL.offset(x, -3, z),
                (x == 10 && z > 3 ? Blocks.COPPER_ORE : Blocks.STONE).defaultBlockState(), 2);
        for (int x = -AROUND; x < 24 + AROUND; x++) for (int z = -AROUND; z < WIDE + AROUND; z++) for (int y = 1; y <= DEEP; y++) {
            var at = HALL.offset(x, -y, z);
            ground.put(at, id(level.getBlockState(at)));
        }
        if (Boolean.getBoolean("olympus.test.labZone"))
            StockProbe.tasks().claims().reserveYard(new AABB(HALL.offset(34, 0, 4)));
    }

    /** What the two explosions and the diggers left, under fresh snow. */
    private void settle(MinecraftServer server, ServerLevel level) {
        for (var at : ground.keySet()) if (!level.getBlockState(at).isCollisionShapeFullBlock(level, at)) crater.add(at);
        SiteStage.check(crater.size() >= 25, "Small crater: " + crater.size());
        SiteStage.check(crater.stream().anyMatch(at -> at.getX() >= ANNEX.getX()), "The crater does not reach under the annex");
        for (var hole : HOLES) for (int y = 1; y <= hole[2]; y++) dig(level, holes, hole, y);
        if (CASE.equals("human")) {
            for (var column : PIT) for (int y = 1; y <= 2; y++) dig(level, kept, column, y);
            for (var column : SHAFT) for (int y = 1; y <= 5; y++) dig(level, kept, column, y);
            level.setBlock(HALL.offset(SHAFT[0][0] + 1, 0, SHAFT[0][1]), Blocks.TORCH.defaultBlockState(), 2);
        }
        kept.forEach(ground::remove);
        if (!CASE.equals("blast")) {
            forget(level);
            for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(HALL).inflate(40))) drop.discard();
        }
        var random = new Random(7);
        for (int x = -20; x < 44; x++) for (int z = -20; z < 30; z++) {
            if (random.nextInt(8) == 0) continue;
            var at = HALL.offset(x, 8, z);
            while (at.getY() > SiteStage.FLOOR - DEEP && level.getBlockState(at).isAir()) at = at.below();
            var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, random.nextInt(5) == 0 ? 2 : 1);
            if (level.getBlockState(at.above()).isAir() && snow.canSurvive(level, at.above())) level.setBlock(at.above(), snow, 3);
        }
    }

    private static void dig(ServerLevel level, Set<BlockPos> into, int[] column, int y) {
        var at = HALL.offset(column[0], -y, column[1]);
        level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
        into.add(at);
    }

    private void blast(ServerLevel level, BlockPos feet) {
        while (level.getBlockState(feet.below()).isAir()) feet = feet.below();
        creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
        SiteStage.check(creeper != null, "No creeper");
        creeper.snapTo(Vec3.atBottomCenterOf(feet));
        creeper.setNoAi(true);
        creeper.ignite();
        SiteStage.check(level.addFreshEntity(creeper), "No room for a creeper");
    }

    private static int open(ServerLevel level, Iterable<BlockPos> cells) {
        int open = 0;
        for (var at : cells) if (!level.getBlockState(at).isCollisionShapeFullBlock(level, at)) open++;
        return open;
    }

    private static String record(ServerLevel level) {
        return Craters.view(level).stream().map(c -> c.center.subtract(HALL).toShortString() + "=" + c.cells.size()).toList().toString();
    }

    private static String doing(MinecraftServer server) {
        var tasks = StockProbe.tasks();
        var all = new ArrayList<String>();
        for (int i = 0; i < CREW.size(); i++) {
            var job = tasks.job(new Agent(CREW.get(i), CREW.get(i)));
            var p = player(server, i);
            all.add(CREW.get(i) + ":" + (job == null ? "idle" : job.detail()) + (p == null ? "" : "@" + p.blockPosition().subtract(HALL).toShortString()));
        }
        return all.toString();
    }

    /** As in a world where the explosions happened before anybody kept a record. */
    private static void forget(ServerLevel level) {
        try {
            var field = Craters.class.getDeclaredField("MEMORY");
            field.setAccessible(true);
            var memory = ((Map<?, ?>) field.get(null)).get(level);
            for (var name : List.of("craters", "index", "marks")) {
                var part = memory.getClass().getDeclaredField(name);
                part.setAccessible(true);
                if (part.get(memory) instanceof Map<?, ?> map) map.clear();
                else ((java.util.Collection<?>) part.get(memory)).clear();
            }
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    static SchematicArchive archive() {
        try {
            Field manager = Olympus.class.getDeclaredField("manager");
            manager.setAccessible(true);
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(manager.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static EntityPlayerMPFake player(MinecraftServer server, int i) { return SiteStage.player(server, new Agent(CREW.get(i), CREW.get(i))); }

    private static String id(net.minecraft.world.level.block.state.BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }
}
