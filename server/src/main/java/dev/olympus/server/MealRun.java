package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;

import java.util.function.BooleanSupplier;

/** A teammate called for help. Follow their report, then check sight and verify the handoff. */
final class MealRun implements Skill {
    private final EntityPlayerMPFake teammate;
    private final BooleanSupplier requested;
    private final boolean relief;
    private final Navigator navigator = new Navigator();
    private Walk approach;
    private int ticks, sent, received;
    private boolean closed;
    private net.minecraft.world.item.Item item;

    MealRun(EntityPlayerMPFake teammate, BooleanSupplier requested) {
        this(teammate, requested, false);
    }

    MealRun(EntityPlayerMPFake teammate, BooleanSupplier requested, boolean relief) {
        this.teammate = teammate;
        this.requested = requested;
        this.relief = relief;
    }

    static boolean spare(EntityPlayerMPFake p) {
        if (p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 16) return false;
        return portions(p) >= 2;
    }

    static int portions(EntityPlayerMPFake p) {
        int meals = Provisions.count(p);
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (Provisions.rawValue(stack) >= 2) meals += stack.getCount();
        return meals;
    }

    /** Only an idle neighbour waits for a short, direct pass. Never freeze an active job. */
    Skill receive(EntityPlayerMPFake donor) {
        return new Skill() {
            private int waiting;
            @Override public String skillName() { return "mealrun"; }
            @Override public String detail() { return "meeting " + donor.getScoreboardName() + " for food"; }
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (sent > 0 && p.getInventory().countItem(item) > received) return Outcome.SUCCESS;
                if (p != teammate || closed || ++waiting > 160 || !requested.getAsBoolean()
                        || p.level() != donor.level() || !donor.isAlive() || !p.onGround()
                        || !p.hasLineOfSight(donor) && p.distanceToSqr(donor) > 12*12) return Outcome.FAILED;
                Survival.inputs(p).stopMovement();
                if (p.hasLineOfSight(donor)) Navigator.face(p, donor.getEyePosition(), 24f);
                return Outcome.RUNNING;
            }
            @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
        };
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 900 || !teammate.isAlive() || teammate.isRemoved() || p.level() != teammate.level()
                || p.distanceToSqr(teammate) > 70 * 70 || teammate.isInvisibleTo(p)
                || p.isInLiquid() || p.isOnFire() || p.isUsingItem() || !MenuActions.canUseMenu(p)
                || p.containerMenu != p.inventoryMenu || !Protection.permits(p, p.blockPosition())
                || !Protection.permits(p, teammate.blockPosition())) return Outcome.FAILED;
        if (sent > 0) {
            if (teammate.getInventory().countItem(item) == received + 1) {
                Olympus.LOG.info("event=ration_delivery donor={} recipient={} item={} verified=true",
                        p.getScoreboardName(), teammate.getScoreboardName(), item);
                return Outcome.SUCCESS;
            }
            return ticks - sent > 65 ? Outcome.FAILED : Outcome.RUNNING;
        }
        // A dedicated relief worker may bring back a single catch while
        // fully fed. Ordinary deliveries still keep their own reserve.
        if (!requested.getAsBoolean() || !(spare(p) || relief && p.getFoodData().getFoodLevel() >= 18
                && p.getHealth() >= 16 && portions(p) >= 1)) return Outcome.FAILED;
        if (approach == null && p.distanceToSqr(teammate) > 28 * 28)
            approach = new Walk(teammate.blockPosition(), 2).surfaceTrip(p.blockPosition());
        if (approach != null) {
            if (p.distanceToSqr(teammate) > 14 * 14)
                return approach.tick(p) == Outcome.RUNNING ? Outcome.RUNNING : Outcome.FAILED;
            approach.stop(p);
            approach = null;
        }
        var goal = teammate.position();
        var move = navigator.rendezvous(p, goal, 2.1);
        if (move == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (move != Navigator.Result.ARRIVED || !p.onGround() || !teammate.onGround()
                || Math.abs(p.getY() - teammate.getY()) > 0.5 || teammate.isInvisibleTo(p)
                || !p.hasLineOfSight(teammate)) return Outcome.FAILED;
        if (p.getDeltaMovement().horizontalDistance() > 0.04
                || teammate.getDeltaMovement().horizontalDistance() > 0.04) return Outcome.RUNNING;
        // An ankle-height aim at two blocks can land back inside the
        // thrower's own pickup radius. Aim a little higher on level ground.
        var point = goal.add(0, Math.abs(p.getY() - teammate.getY()) < 0.1 ? 0.6 : 0.18, 0);
        if (!Sight.clearToss(p, point)) return Outcome.FAILED;
        var inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; i++) {
            var stack = inv.getItem(i);
            if (!MenuActions.hasRoom(teammate, stack.copyWithCount(1))) continue;
            if (Reflexes.edible(stack)) { slot = i; break; }
            if (Provisions.rawValue(stack) >= 2) slot = i;
        }
        if (slot >= 0) {
            item = inv.getItem(slot).getItem();
            if (!p.level().getEntities(p, teammate.getBoundingBox().inflate(1.8), other -> other != teammate
                    && (other instanceof net.minecraft.server.level.ServerPlayer
                    || other instanceof net.minecraft.world.entity.item.ItemEntity drop && drop.getItem().is(item))).isEmpty())
                return Outcome.FAILED;
            int before = inv.countItem(item);
            if (!Craft.select(p, slot) || !p.getMainHandItem().is(item)
                    || !p.getMainHandItem().getComponentsPatch().isEmpty())
                return Outcome.FAILED;
            Survival.inputs(p).lookAt(point);
            received = teammate.getInventory().countItem(item);
            sent = ticks;
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN, 0));
            return inv.countItem(item) == before - 1 ? Outcome.RUNNING : Outcome.FAILED;
        }
        return Outcome.FAILED;
    }

    @Override public String detail() {
        return (sent > 0 ? "handing a ration to " : "bringing food to ") + teammate.getGameProfile().name();
    }
    @Override public void stop(EntityPlayerMPFake p) {
        closed = true;
        if (approach != null) approach.stop(p);
        navigator.stop(p);
    }
}
