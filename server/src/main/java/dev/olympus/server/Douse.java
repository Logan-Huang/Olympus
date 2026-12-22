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

/**
 * On fire with a bucket of water in the pack: pour it at the feet, then take it back. Fifteen seconds of burning kill.
 * Beside lava the current would carry the agent back in. It crouches in place until the water is gone, and leaves the
 * water long enough to cool the lava next to it.
 */
final class Douse {
    private static final int COOLING = 16, DRAINING = 30;
    private BlockPos poured, stand;
    private int ticks, drain;
    private boolean shore;

    boolean wanted(EntityPlayerMPFake p, Claims claims) {
        if (poured != null || drain > 0) return true;
        return p.isOnFire() && !p.isInLava() && !p.isInWater() && p.onGround() && p.level().dimension() != Level.NETHER
                && p.containerMenu == p.inventoryMenu && slot(p, Items.WATER_BUCKET) >= 0
                && p.level().getBlockState(p.blockPosition()).canBeReplaced() && !claims.building(p.blockPosition());
    }

    /** @return false when there is nothing more to do here */
    boolean tick(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p).stopMovement();
        inputs.setSprinting(false);
        if (drain > 0 || poured != null && shore) hold(p);
        if (drain > 0) {
            if (--drain > 0 && !p.isOnFire() && !p.isInLava() && p.isInWater()) return true;
            drain = 0;
            inputs.setSneaking(false);
            return false;
        }
        if (poured != null) {
            var state = p.level().getBlockState(poured);
            if (++ticks > 60 || !state.is(Blocks.WATER) || !state.getFluidState().isSource()) return done();
            if (p.isOnFire() || ticks < (shore ? COOLING : 3)) return true;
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
        stand = poured;
        shore = lava(p, feet);
        ticks = 0;
        Olympus.LOG.info("event=douse agent={} at={} health={}", p.getScoreboardName(), feet.toShortString(), p.getHealth());
        return true;
    }

    /** Crouched, a player does not leave an edge, and steps back to the middle of the block against the current. */
    private void hold(EntityPlayerMPFake p) {
        Survival.inputs(p).setSneaking(true);
        var way = Vec3.atBottomCenterOf(stand).subtract(p.position()).horizontal();
        if (way.length() > 0.15 && way.length() < 1.5) Navigator.steer(p, way.normalize(), true);
    }

    /** The glow of lava within two blocks is in plain view. */
    private static boolean lava(EntityPlayerMPFake p, BlockPos feet) {
        for (var pos : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 0, 2)))
            if (p.level().getBlockState(pos).is(Blocks.LAVA)) return true;
        return false;
    }

    private boolean done() {
        poured = null;
        if (shore) drain = DRAINING;
        shore = false;
        return drain > 0;
    }

    private static int slot(EntityPlayerMPFake p, Item item) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (p.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private static void use(EntityPlayerMPFake p) {
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
    }
}
