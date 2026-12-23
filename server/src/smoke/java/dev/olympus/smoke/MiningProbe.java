package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Isolated resource hillside. Only the terrain is supplied. No equipment, no manual jobs. */
final class MiningProbe {
    static int limit() {
        if (Integer.getInteger("olympus.test.materialRoute", 0) > 0) return 92000;
        return "natural".equals(System.getProperty("olympus.test.ironRoute")) ? 30000 : 8500;
    }
    private final dev.olympus.server.MineStoreProbe store = new dev.olympus.server.MineStoreProbe();
    private final dev.olympus.server.RavineProbe ravine = new dev.olympus.server.RavineProbe();
    private final dev.olympus.server.CavernProbe cavern = new dev.olympus.server.CavernProbe();
    private final dev.olympus.server.MaterialTripProbe field = new dev.olympus.server.MaterialTripProbe();
    private final dev.olympus.server.StudioHarvestProbe harvest = new dev.olympus.server.StudioHarvestProbe();
    private final dev.olympus.server.BranchProbe branch = new dev.olympus.server.BranchProbe();
    private final dev.olympus.server.UnloadProbe unload = new dev.olympus.server.UnloadProbe();
    private final dev.olympus.server.IronStockProbe stock = new dev.olympus.server.IronStockProbe();
    private final dev.olympus.server.DeepHazardProbe hazard = new dev.olympus.server.DeepHazardProbe();
    private final dev.olympus.server.RenewPickProbe renewal = new dev.olympus.server.RenewPickProbe();
    private int ticks;
    private int found;
    private boolean timber, wooden, stone, raw, ingot, iron;
    private boolean secondInlet;
    private BlockPos start;
    private ItemStack fortune, silk, plain;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (Boolean.getBoolean("olympus.test.studioHarvest")) return harvest.tick(server, command);
        if ("cavernBank".equals(System.getProperty("olympus.test.ironRoute"))) return cavern.tick(server, command);
        if (Integer.getInteger("olympus.test.materialRoute", 0) > 0) return field.tick(server, command);
        if ("unload".equals(System.getProperty("olympus.test.ironRoute"))
                || "unloadMixed".equals(System.getProperty("olympus.test.ironRoute"))) return unload.tick(server, command);
        if ("stock".equals(System.getProperty("olympus.test.ironRoute"))) return stock.tick(server, command);
        if ("renew".equals(System.getProperty("olympus.test.ironRoute"))) return renewal.tick(server, command);
        if ("lake".equals(System.getProperty("olympus.test.ironRoute"))
                || "sculk".equals(System.getProperty("olympus.test.ironRoute"))) return hazard.tick(server, command);
        if ("branch".equals(System.getProperty("olympus.test.ironRoute"))
                || "side".equals(System.getProperty("olympus.test.ironRoute"))
                || "deepSample".equals(System.getProperty("olympus.test.ironRoute"))
                || "farSample".equals(System.getProperty("olympus.test.ironRoute"))
                || "highSeam".equals(System.getProperty("olympus.test.ironRoute"))
                || "ledgeDrop".equals(System.getProperty("olympus.test.ironRoute"))
                || "offsetSeam".equals(System.getProperty("olympus.test.ironRoute"))
                || "wall".equals(System.getProperty("olympus.test.ironRoute"))
                || "sampleIron".equals(System.getProperty("olympus.test.ironRoute"))) return branch.tick(server, command);
        if (!System.getProperty("olympus.test.ironRoute", "").isEmpty()) return ravine.tick(server, command);
        if (Integer.getInteger("olympus.test.mineStore", 0) > 0) return store.tick(server, command);
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            check(inv.isEmpty(), "Miner needs to start with an empty inventory");
            start = new BlockPos(p.getBlockX(), -41, p.getBlockZ());
            var level = p.level();
            for (int x = -7; x <= 26; x++) for (int z = -7; z <= 7; z++) {
                for (int y = -9; y <= (x < 4 ? -1 : 3); y++) {
                    var block = x >= 13 && x <= 15 && y == 0 ? Blocks.IRON_ORE
                            : x == 18 && y <= 0 ? Blocks.DIAMOND_ORE : Blocks.STONE;
                    level.setBlockAndUpdate(start.offset(x, y, z), block.defaultBlockState());
                }
            }
            for (var base : new BlockPos[]{start.west(2), start.west(2).north(3), start.west(2).south(3)}) {
                for (int i = 0; i < 4; i++) level.setBlockAndUpdate(base.above(i), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(base.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            }
            if (Boolean.getBoolean("olympus.test.caveRoute")) {
                for (int z = 1; z <= 7; z++) for (int x = -1; x <= 1; x++)
                    level.setBlockAndUpdate(start.offset(x, 3, -z), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(start.north(6).above(), Blocks.DIAMOND_ORE.defaultBlockState());
                if (Boolean.getBoolean("olympus.test.oreTools")) {
                    var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                    silk = new ItemStack(Items.NETHERITE_PICKAXE);
                    silk.enchant(enchantments.getOrThrow(Enchantments.SILK_TOUCH), 1);
                    plain = new ItemStack(Items.DIAMOND_PICKAXE);
                    fortune = new ItemStack(Items.IRON_PICKAXE);
                    fortune.enchant(enchantments.getOrThrow(Enchantments.FORTUNE), 2);
                    inv.setItem(0, silk);
                    inv.setItem(1, plain);
                    inv.setItem(2, fortune);
                } else inv.add(new ItemStack(Items.IRON_PICKAXE));
                inv.add(new net.minecraft.world.item.ItemStack(Items.OAK_PLANKS, 32));
                inv.add(new net.minecraft.world.item.ItemStack(Items.STICK, 8));
                inv.add(new net.minecraft.world.item.ItemStack(Items.CRAFTING_TABLE));
            }
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            server.tickRateManager().setTickRate(80);
        }
        if ("stair".equals(System.getProperty("olympus.test.mineFlood"))) return floodedStair(server);
        if (Boolean.getBoolean("olympus.test.mineFlood") || trapped()) return flood(server);
        if (ticks == 15) command.accept("mode Hades civilization");
        boolean column = "column".equals(System.getProperty("olympus.test.gravelBurial"));
        boolean packed = column || "packed".equals(System.getProperty("olympus.test.gravelBurial"));
        if (packed || Boolean.getBoolean("olympus.test.gravelBurial")) {
            if (ticks < 8) return false;
            if (ticks == 8) {
                check(p.onGround() && p.blockPosition().equals(start), "Miner moved before burial");
                if (packed) {
                    // Hermes's last healthy sample before the suffocation alert.
                    p.setHealth(9.75f);
                    p.getFoodData().setFoodLevel(15);
                    p.getFoodData().setSaturation(0);
                    p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                    p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
                    p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                    var pick = new ItemStack(Items.DIAMOND_PICKAXE);
                    pick.setDamageValue(pick.getMaxDamage() - 1371);
                    inv.setItem(0, pick);
                    for (int i = 1; i < 36; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                    check(inv.getFreeSlot() < 0, "Expected a full pack");
                }
                p.level().setBlockAndUpdate(start, Blocks.GRAVEL.defaultBlockState());
                p.level().setBlockAndUpdate(start.above(), Blocks.GRAVEL.defaultBlockState());
                if (column) {
                    // One dry path out of the falling column. Do not force the target
                    // player to move or clear any obstruction after this point.
                    for (int i = 2; i <= 8; i++)
                        p.level().setBlockAndUpdate(start.above(i), Blocks.GRAVEL.defaultBlockState());
                    for (var side : new BlockPos[]{ start.west(), start.east(), start.north() })
                        for (int y = 0; y < 3; y++)
                            p.level().setBlockAndUpdate(side.above(y), Blocks.STONE.defaultBlockState());
                    for (int y = 0; y < 2; y++)
                        p.level().setBlockAndUpdate(start.south().above(y), Blocks.AIR.defaultBlockState());
                    p.level().setBlockAndUpdate(start.south().above(2), Blocks.STONE.defaultBlockState());
                }
                check(p.isInWall(), "Expected gravel over the eyes");
            }
            check(ticks < 180 && p.isAlive(), "Failed to dig out of loose gravel");
            check(p.level().getBlockState(start.below()).is(Blocks.STONE), "Undermined the floor");
            if (column) {
                if (ticks < 65) return false;
                check(!p.isInWall() && p.blockPosition().equals(start.south()) && p.onGround()
                        && p.level().getBlockState(start.above()).is(Blocks.GRAVEL),
                        "Did not leave the collapsing column at " + p.blockPosition() + " hp " + p.getHealth());
            } else if (!p.level().getBlockState(start.above()).isAir()
                    || !p.level().getBlockState(start).isAir() || p.isInWall()) return false;
            if (packed) {
                var pick = inv.getItem(0);
                check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.GRAVEL) == (column ? 1 : 2),
                        "Incorrect number of survival cuts");
                check(inv.countItem(Items.COBBLED_DEEPSLATE) == 35 * 64 && pick.is(Items.DIAMOND_PICKAXE)
                        && pick.getMaxDamage() - pick.getDamageValue() == 1371
                        && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                        && p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                        && p.getOffhandItem().is(Items.SHIELD), "Lost equipment or spent a pick on gravel");
            }
            LoggerFactory.getLogger("olympus-test").info("BURIAL cleared ticks={} health={}", ticks, p.getHealth());
            return true;
        }
        if (Boolean.getBoolean("olympus.test.caveRoute")) {
            check(ticks < 520, "Failed to visit the exposed northern vein");
            if (inv.countItem(Items.DIAMOND) == 0) return false;
            if (fortune != null) check(fortune.getDamageValue() == 1 && silk.getDamageValue() == 0
                    && plain.getDamageValue() == 0, "Expected Fortune for the exposed diamond");
            check(p.getBlockZ() <= start.getZ() - 4 && inv.countItem(Items.COBBLESTONE) == 0,
                    "Miner dug a tunnel instead of following a visible cave");
            LoggerFactory.getLogger("olympus-test").info("CAVE verified ticks={} steps={} diamond={} stone=0", ticks,
                    start.getZ() - p.getBlockZ(), inv.countItem(Items.DIAMOND));
            return true;
        }
        timber |= inv.countItem(Items.OAK_LOG) > 0;
        wooden |= inv.countItem(Items.WOODEN_PICKAXE) > 0;
        stone |= inv.countItem(Items.STONE_PICKAXE) > 0;
        raw |= inv.countItem(Items.RAW_IRON) >= 3;
        ingot |= inv.countItem(Items.IRON_INGOT) >= 3;
        iron |= inv.countItem(Items.IRON_PICKAXE) > 0;
        if (ticks % 300 == 0 || found == 0 && inv.countItem(Items.DIAMOND) > 0)
            LoggerFactory.getLogger("olympus-test").info("MINE tick={} offset={} pack={}", ticks,
                    p.blockPosition().subtract(start).toShortString(), inv.getNonEquipmentItems().stream()
                            .filter(s -> !s.isEmpty()).map(Object::toString).toList());
        if (inv.countItem(Items.DIAMOND) == 0) return false;
        check(timber && wooden && stone && raw && ingot && iron, "Skipped a mining prerequisite");
        if (found == 0) {
            check(p.getHealth() > 6 && p.getBlockY() < start.getY(), "Expected a safe descent");
            found = ticks;
        }
        return p.onGround() && p.getHealth() > 6 && p.getBlockY() == start.getY() && p.getBlockX() < start.getX() + 4;
    }

    private boolean lowRoof() { return "low".equals(System.getProperty("olympus.test.mineFlood")); }
    private boolean trapped() { return lowRoof() || "trapped".equals(System.getProperty("olympus.test.mineFlood")); }

    /** Test fixture only. A stair cut into a spring: once the sheet at the feet is stopped, the water comes over it at head height. */
    private boolean floodedStair(MinecraftServer server) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        var level = p.level();
        var source = start.offset(-3, 3, 0);
        if (ticks < 8) return false;
        if (ticks == 8) {
            for (int x = -5; x <= 7; x++) for (int y = -7; y <= 6; y++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.STONE.defaultBlockState());
            for (int x = -2; x <= 5; x++) for (int up = 0; up <= 2; up++)
                level.setBlockAndUpdate(start.offset(x, up - x, 0), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(source, Blocks.WATER.defaultBlockState());
            p.getInventory().add(new ItemStack(Items.COBBLESTONE, 4));
        }
        if (p.isInWater()) { wet++; dry = 0; }
        else if (p.onGround()) dry++;
        int left = p.getInventory().countItem(Items.COBBLESTONE);
        if (ticks % 40 == 0) LoggerFactory.getLogger("olympus-test").info("MINEFLOOD stair tick={} wet={} feet={} cobblestone={}",
                ticks, p.isInWater(), p.position(), left);
        check(ticks < 900 && p.isAlive(), "Afloat under a spring at head height");
        check(level.getFluidState(source).isSource(), "Dam must preserve the source");
        if (wet < 60 || dry < 40) return false;
        check(p.getHealth() == 20 && left == 2, "Expected two paid seals, " + left + " stones left");
        LoggerFactory.getLogger("olympus-test").info("MINEFLOOD stair dry ticks={} wetTicks={} at={}", ticks, wet, p.position());
        return true;
    }
    private int wet, dry;

    /** Test fixture only. Flow runs from a preserved upstream source into a blind two-high cut. */
    private boolean flood(MinecraftServer server) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        var level = p.level();
        var source = start.west(3);
        if (ticks < 8) return false;
        if (ticks == 8) {
            for (int x = -4; x <= 1; x++) for (int y = 0; y <= 2; y++) for (int z = -1; z <= 1; z++) {
                var solid = x == -4 || x == 1 || z != 0 || y == 2;
                level.setBlockAndUpdate(start.offset(x, y, z), (solid ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
            level.setBlockAndUpdate(source, Blocks.WATER.defaultBlockState());
        }
        if (ticks == 135) {
            check(found >= 60 && p.getInventory().isEmpty() && level.getBlockState(start.west()).is(Blocks.WATER),
                    "No escape blocks before the miner holds stone");
            p.getInventory().add(new ItemStack(Items.COBBLESTONE, 4));
        }
        if (trapped() && ticks == 250) {
            check(secondInlet && p.isInWater() && level.getBlockState(start.above(2)).is(Blocks.STONE)
                    && p.getInventory().countItem(Items.COBBLESTONE) == 3, "No excavation without a suitable pick");
            p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
        }
        if (trapped() && !secondInlet && level.getBlockState(start.west()).is(Blocks.COBBLESTONE)) {
            // The paid dam stops one sheet, but an adjacent spring still feeds the pocket.
            secondInlet = true;
            level.setBlockAndUpdate(start.north(), Blocks.WATER.defaultBlockState());
            if (lowRoof()) level.setBlockAndUpdate(start.south().above(), Blocks.AIR.defaultBlockState());
        }
        if (ticks % 40 == 0) LoggerFactory.getLogger("olympus-test").info(
                "MINEFLOOD tick={} wet={} feet={} cobblestone={} grounded={} wear={}", ticks, p.isInWater(), p.position(),
                p.getInventory().countItem(Items.COBBLESTONE), p.onGround(), p.getInventory().getNonEquipmentItems().stream()
                        .filter(stack -> stack.is(Items.STONE_PICKAXE)).mapToInt(ItemStack::getDamageValue).sum());
        check(ticks < (trapped() ? 850 : 525) && p.isAlive(), "Trapped by shallow mine current");
        check(level.getFluidState(source).isSource(), "Dam must preserve the source");
        if (secondInlet) check(level.getFluidState(start.north()).isSource(), "Spring was destroyed");
        if (p.isInWater()) found++;
        if (found < 30 || p.isInWater() || !p.onGround()) return false;
        if (trapped()) {
            check(secondInlet && p.getHealth() == 20 && p.blockPosition().distManhattan(start.above()) == 1
                    && p.getBlockY() == start.getY() + 1 && level.getBlockState(p.blockPosition().below()).is(Blocks.STONE),
                    "Miner did not climb onto the preserved rock ledge");
            int expected = lowRoof() ? 2 : 3;
            if (lowRoof()) check(p.blockPosition().equals(start.south().above()), "Did not prefer the existing tread");
            check(p.getInventory().getNonEquipmentItems().stream().anyMatch(stack ->
                    stack.is(Items.STONE_PICKAXE) && stack.getDamageValue() == expected), "Wrong number of paid cuts");
            check(p.getInventory().countItem(Items.COBBLESTONE) >= 3, "Overspent dam supply");
            LoggerFactory.getLogger("olympus-test").info("MINEFLOOD step ticks={} wetTicks={} paid=1 cuts={}", ticks, found, expected);
            return true;
        }
        check(p.getInventory().countItem(Items.COBBLESTONE) == 3, "Expected one paid seal");
        check(level.getBlockState(start.west()).is(Blocks.COBBLESTONE), "Expected upstream cobblestone");
        LoggerFactory.getLogger("olympus-test").info("MINEFLOOD dry ticks={} wetTicks={} paid=1", ticks, found);
        return true;
    }
}
