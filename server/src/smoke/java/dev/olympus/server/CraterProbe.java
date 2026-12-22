package dev.olympus.server;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Disposable geometry world only: a completed, paid shelter on the flat test plane.
 * Four real creeper explosions. Open ground near home (with a small stone outcrop) must be
 * refilled with matching dirt and cobblestone. A deliberate shaft and a cell a human changed
 * after the blast must stay open. A blast into the house wall leaves the wall to the exact paid
 * repair and the ground to the crater job. A crater far outside the settlement is ignored.
 * The fixture arranges blocks, spawns and lights the creepers, and stocks the starting pack.
 */
public final class CraterProbe {
    private static final int FEET = -60;
    private static final int GROUND = FEET - 1;
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");

    private final Map<BlockPos, BlockState> house = new HashMap<>();
    private final List<Creeper> creepers = new ArrayList<>();
    private final Map<String, Map<BlockPos, String>> craters = new LinkedHashMap<>();
    private final List<BlockPos> farHole = new ArrayList<>();
    private BlockPos corner, open, opening, wall, far, shaft, human;
    private int ticks, armed, started, finished, repaired, cobble;

    public boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        var level = server.overworld();
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (atlas == null || ticks == 0 && !atlas.onGround()) return false;
        check(++ticks < 20_000 && atlas.isAlive(), "Crater fill stalled at " + atlas.position() + " "
                + Craters.view(level).stream().map(c -> c.center.toShortString() + "=" + c.cells.size()).toList());
        if (ticks == 1) {
            arrange(server, level, atlas);
            return false;
        }
        if (armed == 0) {
            if (creepers.stream().anyMatch(Creeper::isAlive)) return false;
            armed = ticks;
            afterBlast(level, atlas, command);
            started = ticks;
            return false;
        }
        // The deliberate openings stay open throughout.
        check(level.getBlockState(shaft).isAir() && level.getBlockState(shaft.below()).isAir(),
                "Filled a deliberate shaft at " + shaft.toShortString());
        check(level.getBlockState(human).isAir(), "Filled a cell a player changed at " + human.toShortString());
        for (var hole : farHole) check(level.getBlockState(hole).isAir(), "Filled a crater outside the settlement at " + hole);
        check(Craters.view(level).stream().noneMatch(c -> c.center.closerThan(far, 8)), "Remembered a far crater");
        if (!level.getBlockState(wall).is(Blocks.OAK_PLANKS)) return false;
        if (repaired == 0) {
            // The paid wall is restored from the exact timber, as before.
            check(atlas.getInventory().countItem(Items.OAK_LOG) == 0, "Wall repair not paid from the exact timber");
            repaired = ticks;
            LOG.info("CRATER_WALL repaired=oak_planks ticks={}", repaired - started);
        }
        // Every job is done once no crater is remembered. Then the ground must be whole.
        if (!Craters.view(level).isEmpty()) return false;
        if (finished == 0) {
            finished = ticks;
            return false;
        }
        if (ticks < finished + 40) return false;
        report(level, atlas, command);
        return true;
    }

    private void arrange(MinecraftServer server, ServerLevel level, ServerPlayer atlas) throws IOException {
        var path = server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json");
        var entry = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        check(entry.get("state").getAsString().equals("built") && entry.getAsJsonArray("verified").size() == 32,
                "Lost completed project");
        corner = new BlockPos(entry.get("x").getAsInt(), entry.get("y").getAsInt(), entry.get("z").getAsInt());
        int width = entry.get("width").getAsInt();
        check(corner.getY() == FEET && level.getBlockState(corner).is(Blocks.OAK_PLANKS)
                && level.getBlockState(corner.above()).is(Blocks.OAK_PLANKS), "No paid corner");
        wall = corner;
        open = corner.offset(-12, 0, 1);
        opening = corner.offset(-12, 0, 15);
        far = corner.offset(width + 52, 0, 1);
        // Two exposed stones beside the blast. Stone right under it would shield the soil.
        level.setBlockAndUpdate(open.offset(1, -1, 1), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(open.offset(-1, -1, -1), Blocks.STONE.defaultBlockState());
        // A shaft a player dug earlier beside the second blast.
        shaft = opening.offset(2, -1, 0);
        level.setBlockAndUpdate(shaft, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(shaft.below(), Blocks.AIR.defaultBlockState());
        for (var pos : BlockPos.betweenClosed(wall.offset(-4, 0, -4), wall.offset(4, 4, 4))) {
            var state = level.getBlockState(pos);
            if (!state.isAir() && !CraterMaterials.natural(id(state))) house.put(pos.immutable(), state);
        }
        atlas.snapTo(Vec3.atBottomCenterOf(corner.offset(1, 0, -10)), 0, 0);
        atlas.connection.resetPosition();
        atlas.getInventory().clearContent();
        for (var center : List.of(open, opening, wall.west(), far)) {
            var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
            check(creeper != null, "No creeper");
            creeper.snapTo(Vec3.atBottomCenterOf(center).add(center.equals(wall.west()) ? .16 : 0, 0, 0));
            creeper.setNoAi(true);
            creeper.ignite();
            check(level.addFreshEntity(creeper), "Failed to prime a test blast");
            creepers.add(creeper);
        }
        server.tickRateManager().setTickRate(80);
    }

    private void afterBlast(ServerLevel level, ServerPlayer atlas, Consumer<String> command) {
        check(level.getBlockState(wall).isAir(), "Creeper did not break the paid wall");
        // A human repaired everything else in the house and swept up its loose parts.
        house.forEach((pos, state) -> { if (!pos.equals(wall)) level.setBlockAndUpdate(pos, state); });
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(wall).inflate(8)))
            if (!CraterMaterials.placeable().contains(id(drop))) drop.discard();
        var remembered = Craters.view(level);
        var names = Map.of("open", open, "opening", opening, "wall", wall.west());
        for (var name : names.entrySet()) {
            var crater = remembered.stream().filter(c -> c.center.closerThan(name.getValue(), 3)).findFirst().orElse(null);
            check(crater != null && crater.cells.size() >= 6, "No crater remembered for " + name.getKey() + " in "
                    + remembered.stream().map(c -> c.center.toShortString() + "=" + c.cells).toList());
            craters.put(name.getKey(), new LinkedHashMap<>(crater.cells));
        }
        check(remembered.size() == 3, "Expected three craters near home, got " + remembered.size());
        check(Craters.pending(level), "Blasts must be dispatchable before an idle turn");
        var retry = remembered.getFirst();
        for (int i = 0; i < 4; i++) {
            retry.worker = atlas.getUUID();
            Craters.release(level, retry, atlas.getUUID(), true);
            check(retry.retryAt > level.getGameTime() && Craters.remembered(level, retry),
                    "Transient failures lost the recorded terrain");
        }
        retry.retryAt = 0;
        for (int i = 0; i < 36; i++) atlas.getInventory().setItem(i, new ItemStack(Items.OAK_LOG));
        check(!Craters.hasSoil(atlas), "Full pack without fill material");
        atlas.getInventory().setItem(0, new ItemStack(Items.DIRT, 12));
        check(Craters.hasSoil(atlas), "Full pack with spendable soil");
        check(!Craters.recorded(level, shaft) && !Craters.recorded(level, shaft.below()), "Recorded an existing shaft");
        check(craters.get("open").values().stream().anyMatch(b -> b.equals("stone")), "No stone in the open crater");
        // A player later fills one rim cell by hand and digs it out again. It is theirs now.
        var cells = craters.get("opening");
        human = cells.keySet().stream().filter(p -> !cells.containsKey(p.above()) && !p.closerThan(shaft, 1.5))
                .max(java.util.Comparator.comparing((BlockPos p) -> !cells.containsKey(p.below()))
                        .thenComparingDouble(p -> p.distSqr(opening))).orElseThrow();
        level.setBlockAndUpdate(human, Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(human, Blocks.AIR.defaultBlockState());
        check(!Craters.recorded(level, human), "A player's change did not retire the cell");
        for (var pos : BlockPos.betweenClosed(far.offset(-3, -3, -3), far.offset(3, 0, 3)))
            if (pos.getY() < FEET && level.getBlockState(pos).isAir()) farHole.add(pos.immutable());
        check(farHole.size() >= 4, "The far creeper made no hole");
        atlas.getInventory().clearContent();
        atlas.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 12));
        atlas.getInventory().setItem(1, new ItemStack(Items.OAK_LOG));
        cobble = 12;
        int total = craters.values().stream().mapToInt(Map::size).sum();
        LOG.info("CRATER_BLAST open={} opening={} wall={} cells={} farHole={} human={} shaft={}",
                craters.get("open").size(), craters.get("opening").size(), craters.get("wall").size(), total,
                farHole.size(), human.toShortString(), shaft.toShortString());
        command.accept("mode Atlas civilization");
    }

    private void report(ServerLevel level, ServerPlayer atlas, Consumer<String> command) {
        var used = new TreeMap<String, Integer>();
        var voids = new ArrayList<BlockPos>();
        var blocked = new ArrayList<String>();
        int walkable = 0, columns = 0, covered = 0, stoneTops = 0, cobbleTops = 0;
        for (var crater : craters.values()) {
            for (var cell : crater.entrySet()) {
                if (cell.getKey().equals(human)) continue;
                if (!solid(level, cell.getKey())) voids.add(cell.getKey());
                used.merge(id(level.getBlockState(cell.getKey())), 1, Integer::sum);
            }
            for (var cell : crater.entrySet()) {
                var pos = cell.getKey();
                if (pos.equals(human) || crater.containsKey(pos.above())) continue;
                var above = level.getBlockState(pos.above());
                var now = id(level.getBlockState(pos));
                // A blast ray can take a block from under ground it left standing. That ground is
                // still the surface. Only the material of the cell below it is checked.
                if (!house.containsKey(pos.above()) && solid(level, pos.above())) covered++;
                else {
                    columns++;
                    if (solid(level, pos) && (above.getCollisionShape(level, pos.above()).isEmpty() || house.containsKey(pos.above())))
                        walkable++;
                    else blocked.add(pos.toShortString() + " under " + id(above));
                }
                if (cell.getValue().equals("grass_block") || cell.getValue().equals("dirt"))
                    check(now.equals("dirt") || now.equals("grass_block"), "Wrong top fill " + now + " at " + pos);
                if (cell.getValue().equals("stone")) {
                    stoneTops++;
                    if (now.equals("cobblestone")) cobbleTops++;
                }
            }
        }
        check(walkable == columns, "Surface not walkable: " + walkable + "/" + columns + " voids=" + voids + " blocked=" + blocked);
        // A buried cell sealed off by its neighbours may stay hollow. Keep that rare.
        check(voids.size() <= 3, "Too many buried voids: " + voids);
        check(stoneTops == 0 || cobbleTops > 0, "Stone outcrop not restored with cobblestone");
        int spent = cobble - atlas.getInventory().countItem(Items.COBBLESTONE);
        check(used.getOrDefault("cobblestone", 0) <= spent + 8, "Cobblestone appeared from nowhere");
        check(Craters.view(level).isEmpty(), "Craters still remembered after filling");
        // A door opened to reach the floor inside is shut again, as it was before the blast.
        int doors = 0;
        for (var pos : house.keySet()) {
            var state = level.getBlockState(pos);
            if (!state.is(BlockTags.WOODEN_DOORS)) continue;
            doors++;
            check(!state.getValue(DoorBlock.OPEN), "House door left open at " + pos);
        }
        command.accept("mode Atlas manual");
        LOG.info("CRATER_OK realCreepers=4 craters=3 cells={} materials={} walkable={}/{} covered={} voids={} stoneTops={} cobbleTops={} "
                        + "cobbleSpent={} doorsShut={} wallRepaired=true shaftOpen=true humanCellOpen=true farIgnored=true ticks={}",
                craters.values().stream().mapToInt(Map::size).sum(), used, walkable, columns, covered, voids.size(), stoneTops,
                cobbleTops, spent, doors, finished - started);
        command.accept("remove Atlas");
    }

    private static boolean solid(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(level, pos);
    }

    private static String id(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(); }

    private static String id(ItemEntity drop) { return BuiltInRegistries.ITEM.getKey(drop.getItem().getItem()).getPath(); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
