package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Generated-world stair landings. Rebuild the measured treads in this
 * disposable world only and leave the approach beyond them untouched. */
final class BlockedMineProbe {
    private final String scenario = System.getProperty("olympus.test.shaftReturn", "");
    private final boolean broken = scenario.equals("hurtBay");
    private final boolean drip = scenario.equals("dripBay");
    private final boolean under = scenario.equals("underTown");
    private final boolean rise = scenario.equals("fullRise");
    private final boolean packed = scenario.equals("fullExit");
    private final boolean haul = packed || rise || under || broken || drip || scenario.equals("haulBay");
    private final boolean hungry = haul || scenario.equals("hungryBay") || scenario.equals("reserveBay");
    private final String alias = packed ? "Orion" : under || rise ? "Hephaestus" : drip ? "Hades" : broken ? "Iris" : haul ? "Ares" : hungry ? "Poseidon" : "Daedalus";
    private final BlockPos start = packed ? new BlockPos(175,7,168) : rise ? new BlockPos(-43, 50, 77) : under ? new BlockPos(10, 10, -25) : drip ? new BlockPos(66,14,138) : broken ? new BlockPos(-26,19,-106) : haul ? new BlockPos(-19,54,-5)
            : hungry ? new BlockPos(34,57,-46) : new BlockPos(368,-50,266);
    private final MineTrail trail = new MineTrail();
    private int ticks, attempts;
    private boolean invited, climbing;
    private Skill work;

    boolean enabled() { return hungry || scenario.equals("spent"); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + alias);
        }
        if (!(server.getPlayerList().getPlayerByName("AI." + alias) instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            level.getChunkAt(start);
            for (int n=packed || broken || drip || under ? 0 : -1; n<=8; n++) for (int dy=0;dy<3;dy++) {
                var at = (rise ? start.south(n) : haul && !under ? start.north(n) : start.west(n)).below(n).above(dy);
                if (drip) {
                    level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                    continue;
                }
                var state = level.getBlockState(at);
                if (Excavate.stairRock(state) || Excavate.ore(state) || Excavate.soil(state))
                    level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
            if (drip) {
                level.setBlockAndUpdate(start.above(3), Blocks.DRIPSTONE_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(start.below(), Blocks.STONE.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.setHealth(broken ? 6.0667f : haul ? 12.13f : hungry ? 18 : 20);
            p.getFoodData().setFoodLevel(broken ? 16 : haul ? 2 : !hungry ? 18 : scenario.equals("reserveBay") ? 7 : 3);
            p.getFoodData().setSaturation(0);
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            if (haul) {
                var pick = new ItemStack(Items.DIAMOND_PICKAXE);
                pick.setDamageValue(pick.getMaxDamage() - 255);
                var inv = p.getInventory();
                inv.setItem(0,pick);
                inv.setItem(1,new ItemStack(Items.OAK_PLANKS));
                inv.setItem(2,new ItemStack(Items.STICK,3));
                inv.setItem(3,new ItemStack(Items.DIAMOND));
                for (int i=4;i<36;i++) inv.setItem(i,new ItemStack(i<20 ? Items.COBBLESTONE : Items.COBBLED_DEEPSLATE,64));
                if (packed) {
                    p.setHealth(19.62f);
                    p.getFoodData().setFoodLevel(16);
                    pick.setDamageValue(pick.getMaxDamage() - 51);
                    var iron = new ItemStack(Items.IRON_PICKAXE);
                    iron.setDamageValue(iron.getMaxDamage() - 84);
                    inv.setItem(2, iron);
                    inv.setItem(3, new ItemStack(Items.DIAMOND, 7));
                    inv.setItem(4, new ItemStack(Items.CRAFTING_TABLE));
                    level.setBlockAndUpdate(start.above(2), Blocks.GRANITE.defaultBlockState());
                }
                if (rise) {
                    p.setHealth(13.54f);
                    p.getFoodData().setFoodLevel(14);
                    pick.setDamageValue(pick.getMaxDamage() - 662);
                    inv.setItem(3, new ItemStack(Items.DIAMOND, 13));
                    level.setBlockAndUpdate(start.north(2).above(2), Blocks.GRANITE.defaultBlockState());
                }
                if (under) {
                    p.setHealth(12.7f);
                    p.getFoodData().setFoodLevel(15);
                    pick.setDamageValue(pick.getMaxDamage() - 185);
                    var iron = new ItemStack(Items.IRON_PICKAXE);
                    iron.setDamageValue(iron.getMaxDamage() - 134);
                    inv.setItem(2, iron);
                    inv.setItem(3, new ItemStack(Items.DIAMOND, 5));
                    inv.setItem(4, new ItemStack(Items.CRAFTING_TABLE));
                }
                if (drip) {
                    p.setHealth(18.7f);
                    p.getFoodData().setFoodLevel(16);
                    inv.setItem(3, new ItemStack(Items.DIAMOND, 5));
                    inv.setItem(4, new ItemStack(Items.COBBLESTONE, 32));
                    for (int i = 5; i < 20; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                    inv.getItem(0).setDamageValue(pick.getMaxDamage() - 23);
                }
                if (broken) {
                    inv.setItem(0,new ItemStack(Items.CRAFTING_TABLE));
                    inv.setItem(1,new ItemStack(Items.OAK_PLANKS,15));
                    inv.setItem(3,new ItemStack(Items.GRANITE,3));
                }
            } else if (hungry) {
                pack(p);
                if (scenario.equals("reserveBay")) p.getInventory().getItem(3).shrink(1);
            } else {
                var pick = new ItemStack(Items.DIAMOND_PICKAXE);
                pick.setDamageValue(pick.getMaxDamage() - 151);
                var inv = p.getInventory();
                inv.setItem(0,pick);
                inv.setItem(1,new ItemStack(Items.OAK_PLANKS,2));
                inv.setItem(2,new ItemStack(Items.STICK,5));
                inv.setItem(3,new ItemStack(Items.CRAFTING_TABLE));
                inv.setItem(4,new ItemStack(Items.DIAMOND,2));
                for (int i=5;i<28;i++) inv.setItem(i,new ItemStack(Items.COBBLED_DEEPSLATE,64));
            }
        }
        if (ticks < 20) return false;
        if (work == null && attempts == 0 && !climbing) {
            if (ticks < 400 && (Sight.ray(p,p.getEyePosition().add(5,0,0)) == null
                    || Sight.ray(p,p.getEyePosition().add(-5,0,0)) == null)) return false;
            if (!p.onGround() || !p.blockPosition().equals(start))
                throw new AssertionError("Invalid starting tread " + p.position());
            if (haul && !packed) {
                work = new LoadedReturn(tasks, rise ? new BlockPos(-13,91,41) : under ? new BlockPos(-3, 104, -27) : new BlockPos(-10,103,-37));
            } else if (!hungry) {
                trail.record(start);
                trail.retrace(tasks,p,false,true);
                if (!trail.restock() || trail.active()) throw new AssertionError("Did not spend the trail");
                work = LoadedReturn.passage(tasks, new BlockPos(18,95,68), false);
            }
        }
        if (work == null) {
            work = CaveAscent.rescue(p,tasks,attempts++,true);
            climbing = true;
            if (work == null) throw new AssertionError("No ascent from " + p.position());
        }
        var outcome = Solo.tick(work, p);
        if (p.getHealth() < (broken ? 6 : haul ? 12 : hungry ? 16 : 18) || !p.getOffhandItem().is(Items.SHIELD)
                || !broken && p.getInventory().countItem(Items.DIAMOND) < (hungry ? 1 : 2))
            throw new AssertionError("Lost health or gear at " + p.position());
        if (p.onGround() && p.getBlockY() >= start.getY()+(under ? 12 : drip ? 5 : 8)) {
            work.stop(p);
            var mined = net.minecraft.stats.Stats.BLOCK_MINED;
            if (packed && (p.getInventory().countItem(Items.DIAMOND) != 7 || p.getHealth() < 19.6f
                    || p.getStats().getValue(mined, Blocks.GRANITE) < 1))
                throw new AssertionError("Lost diamonds or failed to clear the new rock above the landing");
            if (rise && (p.getInventory().countItem(Items.DIAMOND) != 13 || p.getHealth() < 13.54f
                    || p.getStats().getValue(mined, Blocks.GRANITE) < 1))
                throw new AssertionError("Failed full-pack rock transition");
            if (under && (p.getInventory().countItem(Items.DIAMOND) != 5 || p.getHealth() < 12.7f))
                throw new AssertionError("Lost gear or health under town");
            if (drip && (p.getInventory().countItem(Items.DIAMOND) != 5 || p.getHealth() < 18
                    || p.getStats().getValue(mined, Blocks.POINTED_DRIPSTONE) != 0))
                throw new AssertionError("Damaged or lost diamonds in the dripstone passage");
            if (broken && (p.getInventory().countItem(Items.CRAFTING_TABLE) != 1
                    || p.getInventory().countItem(Items.STONE_PICKAXE) != 1
                    || p.getInventory().countItem(Items.OAK_PLANKS) != 15
                    || p.getInventory().countItem(Items.STICK) != 1
                    || p.getStats().getValue(net.minecraft.stats.Stats.ITEM_DROPPED, Items.GRANITE) != 3
                    || p.getStats().getValue(net.minecraft.stats.Stats.ITEM_DROPPED, Items.COBBLESTONE) != 0
                    || p.getInventory().countItem(Items.COBBLED_DEEPSLATE) != 16 * 64))
                throw new AssertionError("Check the rescue pick recipe, bench recovery and three granite dropped");
            if (p.getStats().getValue(mined, Blocks.SCULK) != 0 || p.getStats().getValue(mined, Blocks.SCULK_VEIN) != 0)
                throw new AssertionError("Excavated sculk");
            Olympus.LOG.info("BLOCKED_MINE scenario={} tick={} reached={} attempts={}", scenario,ticks,p.position(),attempts);
            return true;
        }
        if (ticks > 3500) throw new AssertionError("Stalled " + work.detail());
        if (outcome == Skill.Outcome.RUNNING) return false;
        var why = work.detail();
        work.stop(p);
        if (under) {
            // A haul is bounded to 24 cuts. Replan from the new landing
            // only after gaining height, as the next crew decision would.
            if (++attempts > 2 || p.getBlockY() < start.getY() + 4 * attempts)
                throw new AssertionError("Could not leave the passage under town " + why + " at " + p.position());
            work = new LoadedReturn(tasks, new BlockPos(-3, 104, -27));
            return false;
        }
        if (!climbing && outcome == Skill.Outcome.FAILED && trail.blockedReturn(1,why)) {
            work = null;
            attempts = 1;
            return false;
        }
        if (!hungry && climbing && attempts < 4) {
            work = null;
            return false;
        }
        throw new AssertionError("Blocked at " + p.position() + " " + why);
    }

    private static void pack(EntityPlayerMPFake p) {
        Item[] items = {Items.OAK_LOG,Items.BIRCH_LOG,Items.STICK,Items.ROTTEN_FLESH,Items.COBBLESTONE,
                Items.STONE_AXE,Items.RAW_IRON,Items.WOODEN_PICKAXE,Items.IRON_PICKAXE,Items.DIORITE,
                Items.GRANITE,Items.ANDESITE,Items.CRAFTING_TABLE,Items.STONE_PICKAXE,Items.COBBLESTONE,
                Items.COBBLED_DEEPSLATE,Items.DIAMOND,Items.GRAVEL,Items.COBBLED_DEEPSLATE,Items.TUFF,
                Items.COBBLED_DEEPSLATE,Items.COBBLED_DEEPSLATE,Items.REDSTONE,Items.COBBLED_DEEPSLATE,
                Items.COBBLED_DEEPSLATE,Items.LAPIS_LAZULI,Items.COBBLED_DEEPSLATE,Items.RAW_GOLD,Items.FLINT,
                Items.COBBLED_DEEPSLATE,Items.FURNACE,Items.SPIDER_EYE,Items.STRING,Items.IRON_AXE,
                Items.LEAF_LITTER,Items.COBBLESTONE};
        int[] counts = {1,5,3,2,64,1,3,1,1,20,20,21,1,1,64,64,1,11,64,34,64,64,39,64,64,12,64,3,1,37,1,1,1,1,28,17};
        for (int i=0;i<36;i++) p.getInventory().setItem(i,new ItemStack(items[i],counts[i]));
    }
}
