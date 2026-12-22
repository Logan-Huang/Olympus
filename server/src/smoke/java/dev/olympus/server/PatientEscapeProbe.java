package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstruct only the approach to an injured miner's last foothold, in a disposable world. */
final class PatientEscapeProbe {
    private final String trial = System.getProperty("olympus.test.valleyReturn", "");
    private final boolean packed = trial.equals("packed");
    private final String alias = packed ? "Artemis" : "Daedalus";
    private final BlockPos start = packed ? new BlockPos(-74,83,46) : new BlockPos(-261,-46,407);
    private int ticks;
    private boolean invited;

    boolean enabled() { return packed || trial.equals("patient"); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + alias);
        }
        if (!(server.getPlayerList().getPlayerByName("AI." + alias) instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(90);
            var level = p.level();
            level.getChunkAt(start);
            if (!level.getBlockState(start.below()).isSolidRender()) throw new AssertionError("No generated footing");
            var trail = packed ? new BlockPos[]{start, start.north().below(), start.north(2).below(2)}
                    : new BlockPos[]{start, start.south().below(), start.south().west().below(2),
                            start.south().west(2).below(3), start.south().west(3).below(4),
                            start.south().west(4).below(5), start.south().west(5).below(6),
                            start.south().west(6).below(7)};
            for (var at : trail) for (int i = 0; i < 3; i++) {
                var cell = at.above(i);
                if (Excavate.stairRock(level.getBlockState(cell)) || Excavate.soil(level.getBlockState(cell)))
                    level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            var inv = p.getInventory();
            int[] uses = {packed ? 133 : 207, packed ? 52 : 113, packed ? 86 : 90};
            var tools = new net.minecraft.world.item.Item[]{Items.DIAMOND_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE};
            for (int i=0; i<3; i++) {
                var pick = new ItemStack(tools[i]);
                pick.setDamageValue(pick.getMaxDamage() - uses[i]);
                inv.setItem(i, pick);
            }
            inv.setItem(3, new ItemStack(Items.DIAMOND, 2));
            inv.setItem(4, new ItemStack(Items.STICK, packed ? 2 : 3));
            inv.setItem(5, new ItemStack(Items.CRAFTING_TABLE));
            if (packed) inv.setItem(6, new ItemStack(Items.OAK_PLANKS, 2));
            for (int i = packed ? 7 : 6; i < (packed ? 36 : 28); i++)
                inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            if (packed) {
                p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            }
            p.getFoodData().setFoodLevel(packed ? 16 : 17);
            p.getFoodData().setSaturation(0);
            p.setHealth(packed ? 5.98f : 5.87f);
        }
        if (ticks == 20) {
            if (!start.equals(p.blockPosition()) || !p.onGround()) throw new AssertionError("Unstable starting tread");
            var cap = Sight.ray(p, p.getEyePosition().add(0, Sight.VIEW, 0), Sight.VIEW, ClipContext.Fluid.ANY);
            if (cap == null || cap.getType() != HitResult.Type.BLOCK
                    || !packed && !p.level().getBlockState(cap.getBlockPos()).is(Blocks.SCULK))
                throw new AssertionError("Missing generated ceiling");
            Olympus.LOG.info("PATIENT start={} hp={} cap={} free={}", start, p.getHealth(),
                    p.level().getBlockState(cap.getBlockPos()), p.getInventory().getFreeSlot());
            command.accept("mode " + alias + " civilization");
        }
        if (ticks > (packed ? 1450 : 5100) || !p.isAlive() || p.getHealth() < 5.85f || p.isInLava() || p.isOnFire())
            throw new AssertionError("Patient stranded at " + p.position() + " health=" + p.getHealth());
        if (!p.onGround() || p.getY() < (packed ? start.getY() + 16 : 0)) return false;
        if (!p.getOffhandItem().is(Items.SHIELD) || p.getInventory().countItem(Items.DIAMOND) != 2
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE))
            throw new AssertionError("Lost shield, chestplate or diamonds");
        var stats = p.getStats();
        if (stats.getValue(Stats.BLOCK_MINED, Blocks.SCULK) != 0
                || stats.getValue(Stats.BLOCK_MINED, Blocks.SCULK_VEIN) != 0)
            throw new AssertionError("Excavated sculk");
        if (packed && (p.getInventory().countItem(Items.STICK) != 6 || stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0))
            throw new AssertionError("Did not compact the full pack and dig through the dirt");
        if (!packed && stats.getValue(Stats.BLOCK_MINED, Blocks.DEEPSLATE) == 0)
            throw new AssertionError("Did not open a new route through deepslate");
        Olympus.LOG.info("PATIENT survived={} at={} ticks={} hp={} food={}", alias, p.blockPosition(), ticks,
                p.getHealth(), p.getFoodData().getFoodLevel());
        return true;
    }
}
