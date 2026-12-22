package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** On fire with a bucket of water in the pack: pour it at the feet, then take it back. Fifteen seconds of burning kill. */
final class Douse {
    private BlockPos poured;
    private int ticks;

    boolean wanted(EntityPlayerMPFake p, Claims claims) {
        if (poured != null) return true;
        return p.isOnFire() && !p.isInLava() && !p.isInWater() && p.onGround() && p.level().dimension() != Level.NETHER
                && p.containerMenu == p.inventoryMenu && slot(p, Items.WATER_BUCKET) >= 0
                && p.level().getBlockState(p.blockPosition()).canBeReplaced() && !claims.building(p.blockPosition());
    }

    /** @return false when there is nothing more to do here */
    boolean tick(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p).stopMovement();
        inputs.setSprinting(false);
        if (poured != null) {
            var state = p.level().getBlockState(poured);
            if (++ticks > 60 || !state.is(Blocks.WATER) || !state.getFluidState().isSource()) return done();
            if (p.isOnFire() || ticks < 3) return true;
            int slot = slot(p, Items.BUCKET);
            if (slot < 0 || !Craft.select(p, slot)) return done();
            for (double up : new double[]{0.8, 0.5, 0.2}) {
                if (Sight.aim(p, poured, Vec3.atBottomCenterOf(poured).add(0, up, 0), ClipContext.Fluid.SOURCE_ONLY) == null) continue;
                use(p);
                if (p.getMainHandItem().is(Items.WATER_BUCKET)) return done();
            }
            return true;
        }
        var feet = p.blockPosition();
        int slot = slot(p, Items.WATER_BUCKET);
        if (slot < 0 || !Craft.select(p, slot) || FacePlace.aimFace(p, feet.below(), Direction.UP) == null
                || !p.mayUseItemAt(feet, Direction.UP, p.getMainHandItem()) || !Protection.permits(p, feet)) return false;
        use(p);
        if (!p.level().getBlockState(feet).is(Blocks.WATER)) return false;
        poured = feet.immutable();
        ticks = 0;
        Olympus.LOG.info("event=douse agent={} at={} health={}", p.getScoreboardName(), feet.toShortString(), p.getHealth());
        return true;
    }

    private boolean done() {
        poured = null;
        return false;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }
}
