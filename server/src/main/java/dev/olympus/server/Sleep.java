package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;

/** Enter a visible, unoccupied overworld bed and wait for vanilla to end the sleep period. */
final class Sleep implements Skill {
    private final BlockPos bed;
    private BlockPos head;
    private BedRule rule;
    private boolean entered;
    private int ticks;
    private String detail = "approaching bed";
    private Outcome outcome = Outcome.RUNNING;

    Sleep(BlockPos bed) {
        this.bed = bed.immutable();
    }

    @Override public String detail() { return detail; }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        var level = player.level();
        if (level.dimension() != Level.OVERWORLD || !player.isAlive() || player.isRemoved()
                || player.isPassenger() || player.isOnFire()) return fail("unsafe to sleep");
        if (!entered) return enter(player);
        if (!player.isSleeping()) {
            if (rule.canSleep(level)) return fail("sleep interrupted");
            detail = "woke after sleep";
            return outcome = Outcome.SUCCESS;
        }
        if (!player.getSleepingPos().filter(head::equals).isPresent()) return fail("sleep location changed");
        if (++ticks > 12_500) return fail("sleep timeout");
        return Outcome.RUNNING;
    }

    private Outcome enter(EntityPlayerMPFake player) {
        if (player.containerMenu != player.inventoryMenu || !MenuActions.canUseMenu(player)
                || player.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                || !player.onGround() || player.isShiftKeyDown()) return fail("busy");
        var hit = Sight.aim(player, bed, Vec3.atCenterOf(bed));
        if (hit == null) return fail("bed unreachable");
        var level = player.level();
        var state = level.getBlockState(bed);
        if (!(state.getBlock() instanceof BedBlock block)) return fail("expected bed");
        var part = state.getValue(BedBlock.PART);
        var facing = state.getValue(BedBlock.FACING);
        var other = bed.relative(part == BedPart.HEAD ? facing.getOpposite() : facing);
        if (!Protection.permits(player, other) || !Sight.sees(player, other)) return fail("bed obstructed");
        var mate = level.getBlockState(other);
        if (!mate.is(block) || mate.getValue(BedBlock.PART) == part || mate.getValue(BedBlock.FACING) != facing
                || state.getValue(BedBlock.OCCUPIED) || mate.getValue(BedBlock.OCCUPIED)) {
            return fail("bed damaged or occupied");
        }
        head = part == BedPart.HEAD ? bed : other;
        rule = block.getBedRule(level, head);
        if (rule.destroyOnUse() || rule.destroyOnLeave() || !rule.canSleep(level)) return fail("cannot sleep now");
        if (!player.getMainHandItem().isEmpty()) {
            int free = player.getInventory().getFreeSlot();
            if (free < 0 || free >= Inventory.INVENTORY_SIZE || !Craft.select(player, free)) return fail("no free hand");
        }
        UseBlock.click(player, hit);
        entered = player.isSleeping() && player.getSleepingPos().filter(head::equals).isPresent();
        if (!entered) return fail("sleep rejected");
        detail = "sleeping";
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return outcome = Outcome.FAILED;
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail("sleep cancelled");
        if (entered && !player.isRemoved() && player.isAlive() && player.isSleeping()
                && player.getSleepingPos().filter(head::equals).isPresent()) {
            player.connection.handlePlayerCommand(new ServerboundPlayerCommandPacket(player,
                    ServerboundPlayerCommandPacket.Action.STOP_SLEEPING));
        }
        entered = false;
    }
}
