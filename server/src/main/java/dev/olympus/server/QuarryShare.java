package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;

/** Free a slot in a returning miner's full pack by supplying a nearby housemate with tool stone. */
final class QuarryShare implements Skill {
    private final EntityPlayerMPFake recipient;
    private final EntityPlayerMPFake donor;
    private final boolean pickup;
    private final Navigator navigator = new Navigator();
    private int ticks, sent, before, stock;
    private boolean stopped, verified, arrived;

    QuarryShare(EntityPlayerMPFake donor, EntityPlayerMPFake recipient) {
        this.donor = donor;
        this.recipient = recipient;
        // The hungry worker stays put. Do not transfer control mid-trip.
        pickup = donor.getFoodData().getFoodLevel() <= 9;
    }

    static boolean available(EntityPlayerMPFake p) {
        return p.isAlive() && !p.isRemoved() && !p.isOnFire() && !p.isInLiquid() && !p.isPassenger()
                && p.getHealth() >= 10 && p.getFoodData().getFoodLevel() >= 7
                && MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu
                && Protection.permits(p, p.blockPosition());
    }

    static boolean accepts(EntityPlayerMPFake donor, EntityPlayerMPFake p) {
        return p != donor && p.level() == donor.level() && p.onGround() && available(p) && available(donor)
                && p.getFoodData().getFoodLevel() >= 9
                && !p.isInvisibleTo(donor) && donor.distanceToSqr(p) <= 16 * 16
                && Math.abs(p.getY() - donor.getY()) <= 2 && donor.hasLineOfSight(p) && p.hasLineOfSight(donor)
                && PackRoom.acceptsStone(p.getInventory().countItem(Items.COBBLESTONE),
                    MenuActions.inventory(p).stream().filter(s -> s.count() == 0).count());
    }

    // Both sides are real jobs. Losing either reservation before the throw cancels it.
    Skill receive() {
        return new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (verified) return Outcome.SUCCESS;
                if (p != recipient || stopped || !available(p)) return Outcome.FAILED;
                if (pickup && sent == 0) {
                    if (p.level() != donor.level() || !available(donor) || donor.isInvisibleTo(p)
                            || !p.hasLineOfSight(donor) || p.getFoodData().getFoodLevel() < 9) return Outcome.FAILED;
                    var move = navigator.rendezvous(p, donor.position(), 1.5);
                    arrived = move == Navigator.Result.ARRIVED;
                    if (!arrived) return move == Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.FAILED;
                }
                Survival.inputs(p).stopMovement();
                return Outcome.RUNNING;
            }
            @Override public String detail() { return "receiving stone for tools and furnaces"; }
            @Override public void stop(EntityPlayerMPFake p) {
                if (pickup) navigator.stop(p);
                stopped = true;
            }
        };
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (p != donor || stopped || ++ticks > 240 || p.level() != recipient.level() || !available(p)
                || !available(recipient) || recipient.isInvisibleTo(p)) return Outcome.FAILED;
        var inv = p.getInventory();
        var bag = recipient.getInventory();
        if (sent > 0) {
            if (inv.countItem(Items.COBBLESTONE) != before - 64) return Outcome.FAILED;
            if (bag.countItem(Items.COBBLESTONE) != stock + 64)
                return ticks - sent > 65 ? Outcome.FAILED : Outcome.RUNNING;
            verified = true;
            Olympus.LOG.info("event=stone_delivery donor={} recipient={} count=64 verified=true",
                    p.getScoreboardName(), recipient.getScoreboardName());
            return Outcome.SUCCESS;
        }
        if (pickup) {
            Survival.inputs(p).stopMovement();
            if (!arrived) return Outcome.RUNNING;
        } else {
            if (p.getFoodData().getFoodLevel() < 9) return Outcome.FAILED;
            var move = navigator.rendezvous(p, recipient.position(), 1.5);
            if (move == Navigator.Result.WALKING) return Outcome.RUNNING;
            if (move != Navigator.Result.ARRIVED) return Outcome.FAILED;
        }
        if (!p.onGround() || !accepts(p, recipient)
                || Math.abs(p.getY() - recipient.getY()) > 0.5 || p.distanceToSqr(recipient) > 2.2 * 2.2)
            return Outcome.FAILED;
        if (p.getDeltaMovement().horizontalDistance() > 0.04
                || recipient.getDeltaMovement().horizontalDistance() > 0.04) return Outcome.RUNNING;
        var target = recipient.position().add(0, 0.18, 0);
        if (!Sight.clearToss(p, target) || !p.level().getEntities(p,
                recipient.getBoundingBox().inflate(2), e -> e != recipient && (e instanceof ServerPlayer
                        || e instanceof ItemEntity drop && drop.getItem().is(Items.COBBLESTONE))).isEmpty())
            return Outcome.FAILED;
        int index = HomeChest.stoneForCrew(MenuActions.inventory(p));
        if (index < 0 || !Craft.select(p, index)) return Outcome.FAILED;
        var held = p.getMainHandItem();
        if (!held.is(Items.COBBLESTONE) || held.getCount() != 64 || !held.getComponentsPatch().isEmpty()
                || !MenuActions.hasRoom(recipient, held)) return Outcome.FAILED;
        before = inv.countItem(Items.COBBLESTONE);
        stock = bag.countItem(Items.COBBLESTONE);
        Survival.inputs(p).lookAt(target);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
        sent = ticks;
        return inv.countItem(Items.COBBLESTONE) == before - 64 ? Outcome.RUNNING : Outcome.FAILED;
    }

    @Override public String detail() {
        return (pickup ? "holding spare stone for " : "bringing spare stone to ") + recipient.getScoreboardName();
    }
    @Override public void stop(EntityPlayerMPFake p) {
        if (!pickup) navigator.stop(p);
        stopped = true;
    }
}
