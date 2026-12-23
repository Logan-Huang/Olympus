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

/** Last part of Ares's northbound stair on a new copy of the benchmark seed. */
final class MineLandingProbe {
    private static final BlockPos START = new BlockPos(152, 11, 134);
    private static final BlockPos GOAL = new BlockPos(30, 97, 67);
    private boolean invited;
    private int ticks;
    private int low = START.getY();
    private LoadedReturn returnTrip;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Ares");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Ares") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            var level = p.level();
            level.getChunkAt(START);
            for (int i=0; i<=12; i++) {
                var at = START.south(i).below(i);
                for (int y=0; y<3; y++) {
                    var cell = at.above(y);
                    var state = level.getBlockState(cell);
                    if (Excavate.stairRock(state) || Excavate.ore(state))
                        level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                }
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            p.setHealth(19.4f);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            var pack = p.getInventory();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 65);
            pack.setItem(0, pick);
            pack.setItem(1, new ItemStack(Items.OAK_PLANKS, 33));
            pack.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(3, new ItemStack(Items.DIAMOND));
            pack.setItem(4, new ItemStack(Items.COBBLESTONE, 20));
            pack.setItem(5, new ItemStack(Items.COBBLESTONE, 64));
            for (int slot=6; slot<36; slot++) pack.setItem(slot, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        if (ticks < 20) return false;
        if (returnTrip == null) {
            Olympus.LOG.info("MINE_LANDING from={} at={} view={} passage={}", START, p.position(),
                    CaveAscent.landingView(p), CaveAscent.minePassage(p));
            if (!p.blockPosition().equals(START) || !p.onGround() || !CaveAscent.minePassage(p)
                    || !p.level().getBlockState(START.above(3)).is(Blocks.IRON_ORE))
                throw new AssertionError("Missing generated ore landing");
            returnTrip = new LoadedReturn(StockProbe.tasks(), GOAL);
        }
        var result = Solo.tick(returnTrip, p);
        if (p.onGround()) low = Math.min(low, p.getBlockY());
        if (ticks > 1400 || low < START.getY() || !p.isAlive() || p.getHealth() < 19
                || p.getInventory().countItem(Items.DIAMOND) != 1
                || !p.getOffhandItem().is(Items.SHIELD)) throw new AssertionError("Injured or lost gear at " + p.position());
        if (p.onGround() && p.getBlockY() >= START.getY() + 5) {
            returnTrip.stop(p);
            if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.IRON_ORE) > 0
                    || p.getStats().getValue(Stats.ITEM_USED, Items.STONE_PICKAXE) <= 0)
                throw new AssertionError("Did not work around the vein");
            Olympus.LOG.info("MINE_LANDING escaped={} low={} ticks={}", p.position(), low, ticks);
            return true;
        }
        if (result != Skill.Outcome.RUNNING)
            throw new AssertionError("Haul ended " + returnTrip.detail() + " " + CaveAscent.landingView(p));
        return false;
    }
}
