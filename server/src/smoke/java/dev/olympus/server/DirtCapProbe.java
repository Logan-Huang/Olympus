package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Local reconstruction of the blocked landing in the disposable 15-player run.
 * Rows run north to south from Y49 through Y55. The surrounding material is stone. */
final class DirtCapProbe {
    private static final BlockPos START = new BlockPos(94, 51, 100);
    private static final String[][] LANDING = {
        {"######.", "######.", "#####..", "#####..", "####...", "####...", "###v..#"},
        {"#####..", "#####..", "####...", "####..#", "###...#", "###...#", "###..##"},
        {"####...", "####..#", "###...#", "###..##", "##D..##", "##D..##", "###.D##"},
        {"####..#", "####.##", "####.##", "#DD.###", "#DD.D##", "#DDDD##", "##DDDD#"},
        {"#######", "#######", "#######", "#DDD###", "#DDDD##", "#DDDDuu", "#DDDDDD"},
        {"#######", "#######", "#######", "#######", "#DDDuu#", "ADDDDuu", "##DDDD#"},
        {"#######", "#######", "#######", "#######", "A###u##", "A######", "A##DD##"}
    };
    private final Agent worker = new Agent("Atlas", "Atlas");
    private int ticks, refusals;
    private boolean prepared;
    private CaveAscent climb;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            command.accept("spawn Atlas");
            server.tickRateManager().setTickRate(160);
            return false;
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(worker.id());
        if (p == null) return false;
        var inv = p.getInventory();
        if (!prepared) {
            if (!inv.isEmpty()) throw new AssertionError("Expected empty worker");
            prepared = true;
            command.accept("mode Atlas manual");
            var level = server.overworld();
            level.getChunkAt(START);
            for (var at : BlockPos.betweenClosed(START.offset(-6,-3,-6),START.offset(6,7,6))) {
                int x = at.getX() - START.getX() + 3, y = at.getY() - START.getY() + 2, z = at.getZ() - START.getZ() + 3;
                var cell = x >= 0 && y >= 0 && z >= 0 && x < 7 && y < 7 && z < 7 ? LANDING[y][z].charAt(x) : '#';
                var block = switch (cell) {
                    case '.' -> Blocks.AIR;
                    case 'v' -> Blocks.GRAVEL;
                    case 'u' -> Blocks.COPPER_ORE;
                    case 'A' -> Blocks.ANDESITE;
                    case 'D' -> Blocks.DIRT;
                    default -> Blocks.STONE;
                };
                level.setBlock(at, block.defaultBlockState(), 2);
            }
            p.snapTo(Vec3.atBottomCenterOf(START), 0, 0);
            p.connection.resetPosition();
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 142);
            var stone = new ItemStack(Items.STONE_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 16);
            inv.setItem(0, iron);
            inv.setItem(1, stone);
            inv.setItem(2, new ItemStack(Items.STONE_SHOVEL));
            inv.setItem(3, new ItemStack(Items.DIRT, 62));
            inv.setItem(4, new ItemStack(Items.COBBLESTONE, 15));
            inv.setItem(5, new ItemStack(Items.RAW_IRON, 19));
            inv.setItem(6, new ItemStack(Items.RAW_COPPER, 11));
            inv.setItem(7, new ItemStack(Items.OAK_PLANKS, 52));
            inv.setItem(8, new ItemStack(Items.STICK, 46));
            inv.setItem(9, new ItemStack(Items.ANDESITE, 12));
            for (int i = 10; i < 36; i++) inv.setItem(i, new ItemStack(i < 13 ? Items.COBBLESTONE : Items.LEAF_LITTER, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            return false;
        }
        if (ticks > 600 || p.getHealth() < 6.83f || !p.getOffhandItem().is(Items.SHIELD))
            throw new AssertionError("Lost the landing at " + p.position());
        if (climb == null) {
            if (!p.onGround()) return false;
            if (inv.getFreeSlot() >= 0 || !START.equals(p.blockPosition())) throw new AssertionError("Bad start");
            if (refusals < 2) {
                // A healthy rescue still needs drop space. So does an ordinary mining job at low health.
                var cap = START.above(2);
                var dirt = Blocks.DIRT.defaultBlockState();
                var point = Vec3.atBottomCenterOf(cap).add(0,.01,0);
                var claims = StockProbe.tasks().claims();
                var cut = refusals == 0 ? Excavate.rescue(claims, cap, dirt, point, Excavate.pick(p, Blocks.STONE.defaultBlockState()))
                        : new Excavate(claims, cap, dirt, point);
                var status = Solo.tick(cut, p);
                cut.stop(p);
                if (status != Skill.Outcome.FAILED || !cut.detail().equals("need inventory space")
                        || !p.level().getBlockState(cap).is(Blocks.DIRT)) throw new AssertionError("Unsafe cut " + cut.detail());
                if (++refusals == 1) p.setHealth(6.833332f);
                return false;
            }
            climb = CaveAscent.rescue(p, StockProbe.tasks(), 1);
            if (climb == null) throw new AssertionError("No exit from the dirt cap");
        }
        var result = Solo.tick(climb, p);
        if (result == Skill.Outcome.FAILED) throw new AssertionError(climb.detail() + " at " + p.position());
        if (p.getBlockY() < START.getY() + 3 || !p.onGround()) return false;
        climb.stop(p);
        int dirt = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int stone = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE);
        if (dirt < 3 || stone < 1 || inv.countItem(Items.DIRT) != 64
                || inv.countItem(Items.COBBLESTONE) < 207 || inv.countItem(Items.RAW_IRON) != 19
                || inv.countItem(Items.RAW_COPPER) != 11 || inv.countItem(Items.OAK_PLANKS) != 52
                || inv.countItem(Items.STICK) != 46 || inv.getFreeSlot() >= 0 || p.containerMenu != p.inventoryMenu)
            throw new AssertionError("Unexpected rescue stocks " + MenuActions.inventory(p));
        Olympus.LOG.info("DIRT_CAP refusals=2 ticks={} height={} hp={} dirtMined={} stoneMined={} dirtPacked={} shield=true", ticks,
                p.getBlockY(), p.getHealth(), dirt, stone, inv.countItem(Items.DIRT));
        return true;
    }
}
