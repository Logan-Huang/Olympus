package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Skill.Outcome;
import net.minecraft.core.BlockPos;

import java.util.List;

/** Two ordinary single-chest transactions sharing one reservation and one terminal result. */
final class Handoff {
    private final Claims claims;
    private final String item;
    private final int count;
    private final BlockPos chest;
    private final Member donor;
    private final Member recipient;
    private Outcome result = Outcome.RUNNING;
    private List<Stack> offer;
    private int stackLimit;
    private boolean ready;
    private boolean deposited;
    private String reason;

    Handoff(Claims claims, StorageLedger ledger, String item, int count, BlockPos chest) {
        this.claims = claims;
        this.item = item;
        this.count = count;
        this.chest = chest.immutable();
        donor = new Member(new Transfer(item, count, true, chest, ledger));
        recipient = new Member(new Transfer(item, count, false, chest, ledger));
    }

    Skill donor() { return donor; }
    Skill recipient() { return recipient; }

    private Outcome abort(String cause) {
        if (result == Outcome.RUNNING) {
            result = Outcome.FAILED;
            reason = cause + (deposited ? " after deposit" : "");
            try {
                donor.release();
            } finally {
                try {
                    recipient.release();
                } finally {
                    claims.release(donor);
                }
            }
        }
        return result;
    }

    private final class Member implements Skill {
        private final Transfer transfer;
        private EntityPlayerMPFake actor;
        private AtBlock action;
        private int elapsed;

        private Member(Transfer transfer) { this.transfer = transfer; }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (result != Outcome.RUNNING) return result;
            if (++elapsed > 900) return abort("handoff timed out");
            if (actor == null) actor = player;
            if (actor != player || !MenuActions.canUseMenu(player) || player.isPassenger() || player.isInLiquid()
                    || player.isOnFire() || !Protection.permits(player, chest)
                    || (action == null && (player.containerMenu != player.inventoryMenu || !Sight.sees(player, chest)))) {
                return abort("handoff participant unavailable");
            }
            if (donor.actor != null && recipient.actor != null
                    && (donor.actor.getUUID().equals(recipient.actor.getUUID())
                    || donor.actor.level() != recipient.actor.level())) return abort("incompatible participants");

            // Each participant checks only its own inventory. Confirm room before committing the deposit.
            if (this == donor && offer == null) {
                if (!claims.acquire(player, chest, donor)) return abort("chest reserved");
                offer = MenuActions.inventory(player).stream().filter(stack -> item.equals(stack.id())).toList();
                stackLimit = player.getInventory().getNonEquipmentItems().stream()
                        .filter(stack -> item.equals(MenuActions.read(stack).id()))
                        .mapToInt(stack -> stack.getMaxStackSize()).findFirst().orElse(0);
            }
            if (this == recipient && !ready && offer != null) {
                if (TransferPlan.prepare(item, count, stackLimit, offer, MenuActions.inventory(player)).isEmpty()) {
                    return abort("insufficient items or recipient space");
                }
                ready = true;
                offer = List.of();
            }
            Member active = deposited ? recipient : donor;
            if (!ready || this != active) return Outcome.RUNNING;

            if (action == null) action = new AtBlock(claims, chest, transfer, donor);
            var status = action.tick(player);
            if (status == Outcome.RUNNING) return status;
            if (status == Outcome.FAILED) return abort(action.detail());
            release();
            if (this == donor) {
                recipient.transfer.requireDeposit(transfer.receipt());
                deposited = true;
                return Outcome.RUNNING;
            }
            result = Outcome.SUCCESS;
            claims.release(donor);
            return result;
        }

        private void release() {
            if (action == null) return;
            var active = action;
            action = null;
            active.stop(actor);
        }

        @Override public void stop(EntityPlayerMPFake player) {
            abort("handoff interrupted");
        }

        @Override public String skillName() { return "share"; }

        @Override public String detail() {
            if (reason != null) return reason;
            if (result == Outcome.SUCCESS) return "shared " + count + " " + item;
            if (action != null) return "share " + action.detail();
            return (this == donor ? "sharing " : "receiving ") + count + " " + item;
        }
    }
}
