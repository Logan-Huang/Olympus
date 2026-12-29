package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a crew owns that has played for days, for {@link OrdinaryHouseProbe} only. Every lodge until the 26th of December began with 25 residents who owned
 * nothing. {@code -PhouseKit=iron} puts iron tools, a sword and bread into every pack before the first tick. With {@code -PhouseKit=mixed} one of three has
 * an iron axe, one an iron pickaxe, and one nothing. And {@code -PhouseStore=true} raises a finished
 * storehouse of the crew on open ground 24 to 60 blocks behind the owner, with 128 logs of the wood of the place, 192 cobblestone and 64 glass, with {@code full} every block of the lodge. Its receipts
 * say what a crew leaves behind that has built and filled it, see {@link MegabaseProbe#depot}. With {@code idle} there is nothing in it, and a house of the
 * settlement stands as well: the world of a crew that lives there and has no order. {@code -PhouseKit=suit} is for that one, iron armor and a shield besides
 * the tools. Whoever has none goes down for it first. See {@link IdleWatch}.
 */
final class CrewStart {
    private CrewStart() {}

    private static final String KITS = System.getProperty("olympus.test.houseKit", "");
    static final boolean KIT = !KITS.isEmpty(), IDLE = System.getProperty("olympus.test.houseStore", "").equals("idle"), STORE = IDLE || List.of("true", "full").contains(System.getProperty("olympus.test.houseStore", "")),
            ROOMS = IDLE || System.getProperty("olympus.test.houseStore", "").equals("rooms");
    /** Every block of the lodge in one piece, and stones to climb on: what is left is the ground, the way to the store and the laying. */
    private static final Map<String, Integer> LODGE = Map.ofEntries(Map.entry("oak_planks", 640), Map.entry("oak_log", 288), Map.entry("stone_bricks", 216), Map.entry("glass", 104),
            Map.entry("oak_stairs", 40), Map.entry("oak_slab", 12), Map.entry("chest", 4), Map.entry("oak_door", 4), Map.entry("furnace", 2), Map.entry("crafting_table", 1),
            Map.entry("cobblestone", 256));
    private static final int WIDTH = 11, DEPTH = 9, PORCH = 3;

    /** @param number of this one in the crew, from zero */
    static void kit(EntityPlayerMPFake p, int number) {
        SiteStage.check(List.of("iron", "mixed", "suit").contains(KITS), "Unknown kit " + KITS);
        if (KITS.equals("mixed")) {
            if (number % 3 < 2) SiteStage.give(p, number % 3 == 0 ? "iron_axe" : "iron_pickaxe", 1);
            return;
        }
        for (var id : List.of("iron_sword", "iron_axe", "iron_pickaxe", "iron_shovel")) SiteStage.give(p, id, 1);
        SiteStage.give(p, "bread", 16);
        if (!KITS.equals("suit")) return;
        wear(p, EquipmentSlot.HEAD, Items.IRON_HELMET);
        wear(p, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE);
        wear(p, EquipmentSlot.LEGS, Items.IRON_LEGGINGS);
        wear(p, EquipmentSlot.FEET, Items.IRON_BOOTS);
        wear(p, EquipmentSlot.OFFHAND, Items.SHIELD);
    }

    private static void wear(EntityPlayerMPFake p, EquipmentSlot slot, net.minecraft.world.item.Item item) { p.setItemSlot(slot, new net.minecraft.world.item.ItemStack(item)); }

    /** Corner of the storehouse, or null. */
    static BlockPos depot;

    /** Turf and earth under a storehouse with this corner, open ground before the door in the east, and nothing inside. */
    static BlockPos bed(ServerLevel level, BlockPos corner) {
        for (int x = 0; x < WIDTH + PORCH; x++) for (int z = 0; z < DEPTH; z++) for (int y = -2; y <= 5; y++)
            level.setBlock(corner.offset(x, y, z), (y > 0 ? Blocks.AIR : y == 0 && x >= WIDTH ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), 18);
        return corner;
    }

    static void store(MinecraftServer server, ServerLevel level, BlockPos owner) {
        var goods = System.getProperty("olympus.test.houseStore", "").equals("full") ? LODGE : IDLE ? Map.<String, Integer>of() : Map.of(wood(level, owner) + "_log", 128, "cobblestone", 192, "glass", 64);
        var at = MegabaseProbe.depot(server, level, goods, depth -> {
            SiteStage.check(depth == DEPTH, "The storehouse is " + depth + " deep");
            return bed(level, level(level, owner));
        });
        depot = at;
        Olympus.LOG.info("ORDINARY store at={} goods={}", at.toShortString(), goods);
    }

    /** The same goods in the two chests of a house of the settlement, close enough for its rooms to count. */
    static void rooms(ServerLevel level, BlockPos owner) {
        var goods = IDLE ? List.<HomeChest.Gift>of() : List.of(new HomeChest.Gift(wood(level, owner) + "_log", 128), new HomeChest.Gift("cobblestone", 192), new HomeChest.Gift("glass", 64));
        var plan = Blueprint.cottage("hearth", 7, 7, "oak", 3);
        // By the sea there may be no dry ground that close. Then the house stands where the store would, as far as the crew has to walk.
        var close = find(level, owner, 34, 24, 2);
        var corner = close != null ? close : level(level, owner, 59, 60, 24);
        var home = new ProjectJournal.Entry(1, "Hearth house", "built", corner.getX(), corner.getY() + 1, corner.getZ(), 7, 7, List.of("Atlas", "Hermes", "Athena"),
                plan.blocks(), java.util.stream.IntStream.range(0, plan.blocks().size()).boxed().toList());
        var tasks = StockProbe.tasks();
        tasks.settlement.record(home);
        var room = Interior.from(home);
        // Just as it was drawn. Whoever comes past a house with other blocks in it repairs it, and nobody else goes in meanwhile.
        for (var at : BlockPos.betweenClosed(corner.offset(-4, -1, -4), corner.offset(10, 12, 10))) {
            int y = at.getY() - corner.getY();
            level.setBlock(at, (y == 0 ? Blocks.GRASS_BLOCK : y < 0 ? Blocks.DIRT : Blocks.AIR).defaultBlockState(), 18);
        }
        for (var block : plan.blocks()) if (block.role() != Blueprint.Role.DOOR) level.setBlock(corner.offset(block.x(), block.y() + 1, block.z()),
                BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(block.item())).defaultBlockState(), 18);
        var panel = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, room.inward());
        level.setBlock(room.door(), panel, 2);
        level.setBlock(room.door().above(), panel.setValue(net.minecraft.world.level.block.DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 2);
        var boxes = java.util.stream.Stream.concat(room.pieces().stream(), room.additions(home).stream()).filter(piece -> piece.kind() == Interior.Kind.CHEST).limit(2).toList();
        for (int i = 0; i < boxes.size(); i++) {
            var pos = boxes.get(i).at();
            level.setBlock(pos, Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING, boxes.get(i).facing().getOpposite()), 2);
            var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(pos);
            var held = new HashMap<String, Integer>();
            int slot = 0;
            for (var gift : goods) for (int left = gift.count() / boxes.size(); left > 0; left -= 64) {
                int n = Math.min(64, left);
                chest.setItem(slot++, new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(gift.item())), n));
                held.merge(gift.item(), n, Integer::sum);
            }
            var mark = (StorageMark) chest;
            mark.olympus$placed(900_000 + i);
            var key = new StorageLedger.Location(level.dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
            StockArchive.of(level).put(new StorageLedger.Entry(key, "chest", mark.olympus$placement(), mark.olympus$revision(), System.currentTimeMillis(), true, held, held, Map.of(), ""), mark);
        }
        Olympus.LOG.info("ORDINARY rooms at={} door={} boxes={} goods={}", corner.toShortString(), room.door().toShortString(), boxes, goods);
    }

    private static BlockPos level(ServerLevel level, BlockPos owner) { return level(level, owner, 60, 60, 24); }

    /**
     * The place with the least steps in it. Its height is that of the turf. The house of the order comes before the owner, in the south.
     * Not where the game itself keeps everybody but the owner from opening a door, round the point where players start.
     * @param aside blocks to the west and to the east, @param back blocks to the north, @param near and at least so many
     */
    private static BlockPos level(ServerLevel level, BlockPos owner, int aside, int back, int near) {
        var best = find(level, owner, aside, back, near);
        SiteStage.check(best != null, "No open ground for the store near " + owner.toShortString());
        return best;
    }

    /** Null where there is no such place, or none with few enough steps. */
    private static BlockPos find(ServerLevel level, BlockPos owner, int aside, int back, int near) {
        var start = level.getRespawnData().pos();
        // As the settings of a server have it when nobody changes them.
        int closed = 16;
        BlockPos best = null;
        int steps = Integer.MAX_VALUE;
        for (int x = owner.getX() - aside; x <= owner.getX() + Math.min(48, aside); x += 2) for (int z = owner.getZ() - back; z <= owner.getZ() - near; z += 2) {
            if (x + WIDTH + PORCH >= start.getX() - closed && x <= start.getX() + closed && z + DEPTH >= start.getZ() - closed && z <= start.getZ() + closed) continue;
            if (depot != null && Math.max(Math.abs(depot.getX() - x), Math.abs(depot.getZ() - z)) < 20) continue;
            // A house of the settlement counts only near the building site, which lies before the owner.
            if (near < 24 && owner.south(24).distSqr(new BlockPos(x, owner.getY(), z)) > 40 * 40) continue;
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            boolean dry = true;
            for (int dx = 0; dx < WIDTH + PORCH && dry; dx += dx == WIDTH + PORCH - 2 ? 1 : 2) for (int dz = 0; dz < DEPTH && dry; dz += 2) {
                int top = height(level, x + dx, z + dz);
                low = Math.min(low, top);
                high = Math.max(high, top);
                dry = level.getFluidState(new BlockPos(x + dx, top - 1, z + dz)).isEmpty();
            }
            if (!dry || high - low >= steps) continue;
            steps = high - low;
            best = new BlockPos(x, high - 1, z);
        }
        if (best == null || steps > (aside < 60 ? 9 : 3)) return null;
        // The place is chosen as ever, but its height is that of the ground: a trunk counts in the heights above, and on seed 3 the home stood on turf with air under it.
        int turf = Integer.MIN_VALUE;
        for (int dx = 0; dx < WIDTH + PORCH; dx += dx == WIDTH + PORCH - 2 ? 1 : 2) for (int dz = 0; dz < DEPTH; dz += 2) turf = Math.max(turf, ground(level, best.getX() + dx, best.getZ() + dz).getY());
        // Read at the same columns, so nothing changes where no tree stands.
        if (turf != best.getY() + 1) Olympus.LOG.info("ORDINARY ground at={} height={} instead of {}", best.toShortString(), turf - 1, best.getY());
        return best.atY(turf - 1);
    }

    /** Feet on the ground and not on a trunk. The test's owner is only a place: on seed 3 that place stayed seven blocks up in the air when the crew had felled
     * the tree, and the house was built level with it. */
    static BlockPos ground(ServerLevel level, int x, int z) { return down(level, new BlockPos(x, height(level, x, z), z)); }

    /** Down from there through air and whatever a tree or a huge mushroom is made of, to the first firm block or to water. Never up: on seed 1 the home of the crew has its
     * roof over the owner's place. */
    static BlockPos down(ServerLevel level, BlockPos from) {
        var feet = from.mutable();
        while (feet.getY() > level.getMinY() + 1) {
            var under = level.getBlockState(feet.below());
            boolean tree = under.is(BlockTags.LOGS) || under.is(BlockTags.LEAVES) || under.is(Blocks.MUSHROOM_STEM) || under.is(Blocks.RED_MUSHROOM_BLOCK) || under.is(Blocks.BROWN_MUSHROOM_BLOCK);
            if (!under.getFluidState().isEmpty() || !tree && !under.getCollisionShape(level, feet.below()).isEmpty()) break;
            feet.move(net.minecraft.core.Direction.DOWN);
        }
        return feet.immutable();
    }

    private static int height(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    /** The commonest leaves round here. */
    private static String wood(ServerLevel level, BlockPos owner) {
        var counts = new HashMap<String, Integer>();
        for (int x = -48; x <= 48; x += 2) for (int z = -48; z <= 48; z += 2) {
            level.getChunk(owner.getX() + x >> 4, owner.getZ() + z >> 4);
            var top = level.getBlockState(new BlockPos(owner.getX() + x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, owner.getX() + x, owner.getZ() + z) - 1, owner.getZ() + z));
            if (top.is(BlockTags.LEAVES)) counts.merge(BuiltInRegistries.BLOCK.getKey(top.getBlock()).getPath().replace("_leaves", ""), 1, Integer::sum);
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).filter(kind -> !kind.contains("azalea")).orElse("oak");
    }
}
