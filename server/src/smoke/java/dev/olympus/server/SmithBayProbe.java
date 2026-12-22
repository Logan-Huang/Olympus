package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstruct only the final southbound treads of the observed full-pack
 * return. The generated rock to the sides and above is left untouched. */
final class SmithBayProbe {
    private static final BlockPos AT = new BlockPos(-19, 68, 76);
    private boolean invited, stored;
    private int ticks;
    private Skill work;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hephaestus");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Hephaestus") instanceof EntityPlayerMPFake p)) return false;
        var tasks = StockProbe.tasks();
        var bag = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = server.overworld();
            level.getChunkAt(AT);
            for (int step = -1; step <= 12; step++) for (int y = 0; y < 3; y++) {
                var cell = AT.north(step).below(step).above(y);
                var block = level.getBlockState(cell);
                if (Excavate.stairRock(block) || Excavate.soil(block) || Excavate.ore(block))
                    level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(AT));
            p.connection.resetPosition();
            p.getFoodData().setFoodLevel(14);
            bag.setItem(0, pick(Items.STONE_PICKAXE, 16));
            bag.setItem(1, pick(Items.IRON_PICKAXE, 88));
            bag.setItem(2, pick(Items.DIAMOND_PICKAXE, 521));
            bag.setItem(3, new ItemStack(Items.STICK, 2));
            bag.setItem(4, new ItemStack(Items.OAK_PLANKS, 15));
            bag.setItem(5, new ItemStack(Items.CRAFTING_TABLE));
            bag.setItem(6, new ItemStack(Items.DIAMOND, 3));
            for (int i = 7; i < 36; i++) bag.setItem(i, new ItemStack(i < 27 ? Items.COBBLESTONE : Items.GRAVEL, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        // The east look ray crosses the chunk boundary at X -16.
        if (ticks < 20 || (ticks < 400 && work == null && Sight.ray(p, p.getEyePosition().add(5,0,0)) == null))
            return false;
        if (work == null) {
            work = MineCache.exit(tasks, p, Direction.EAST);
            if (work == null) throw new AssertionError("No bay at " + p.position() + " " + CaveAscent.landingView(p));
        }
        var result = Solo.tick(work, p);
        if (p.getHealth() < 18 || !p.getOffhandItem().is(Items.SHIELD) || bag.countItem(Items.DIAMOND) != 3)
            throw new AssertionError("Unsafe return " + p.position());
        if (stored && p.onGround() && p.getBlockY() >= AT.getY() + 5) {
            work.stop(p);
            Olympus.LOG.info("SMITH_BAY reached={} ticks={}", p.position(), ticks);
            return true;
        }
        if (ticks >= 2500 || result == Skill.Outcome.FAILED || stored && result == Skill.Outcome.SUCCESS)
            throw new AssertionError(work.detail() + " at " + p.position() + " " + CaveAscent.landingView(p));
        if (result == Skill.Outcome.SUCCESS) {
            work.stop(p);
            var entry = tasks.storage().entries().getFirst();
            if (!tasks.storage().fresh(entry) || entry.credited().getOrDefault("cobblestone", 0) != 19 * 64
                    || entry.at().x() == AT.getX() || bag.countItem(Items.CRAFTING_TABLE) != 1
                    || !tasks.mineStore.leavingCache(p) || !p.level().getBlockState(AT.below()).is(Blocks.COAL_ORE)
                    || bag.countItem(Items.OAK_PLANKS) != 7 || Prospect.packHeavy(p))
                throw new AssertionError("Incorrect paid storage " + entry);
            stored = true;
            work = new LoadedReturn(tasks, new BlockPos(30, 97, 67));
        }
        return false;
    }

    private static ItemStack pick(Item item, int uses) {
        var result = new ItemStack(item);
        result.setDamageValue(result.getMaxDamage() - uses);
        return result;
    }
}
