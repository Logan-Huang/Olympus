package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Return worn gear to circulation and finish nearby residents' recipes
 * through a physical handoff. Only spare diamond armor may have wear. */
final class ArmorShare implements Skill {
    private final EntityPlayerMPFake miner, wearer;
    private final int initial, stock, amount;
    private final Item item;
    private final String name;
    private final HandOver delivery;
    private final Exchange exchange;
    private int elapsed;
    private boolean stopped, received;

    private ArmorShare(EntityPlayerMPFake miner, EntityPlayerMPFake wearer, Item item, int amount) {
        this(miner, wearer, item, amount, null);
    }

    private ArmorShare(EntityPlayerMPFake miner, EntityPlayerMPFake wearer, Item item, int amount, Exchange exchange) {
        this.miner = miner;
        this.wearer = wearer;
        this.item = item;
        name = BuiltInRegistries.ITEM.getKey(item).getPath();
        initial = miner.getInventory().countItem(item);
        stock = wearer.getInventory().countItem(item);
        this.amount = amount;
        this.exchange = exchange;
        delivery = exchange == null ? new HandOver(wearer, name, amount) : new HandOver(wearer, exchange.piece());
    }

    /** A dropped stack may pass through several ticks between the offer
     * and the pickup. Keep both outfits in place until a confirmed pickup. */
    private record Exchange(EquipmentSlot slot, ItemStack piece, ItemStack kept, ItemStack previous) {
        boolean ready(EntityPlayerMPFake miner, EntityPlayerMPFake wearer) {
            return ItemStack.matches(kept, miner.getItemBySlot(slot))
                    && ItemStack.matches(previous, wearer.getItemBySlot(slot))
                    && wearer.getInventory().countItem(piece.getItem()) == 0 && MenuActions.hasRoom(wearer, piece);
        }

        boolean arrived(EntityPlayerMPFake wearer) {
            return wearer.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> ItemStack.matches(piece, stack));
        }

        boolean equip(EntityPlayerMPFake wearer) {
            if (ItemStack.matches(wearer.getItemBySlot(slot), piece)) return true;
            if (!QuarryShare.available(wearer) || !ItemStack.matches(previous, wearer.getItemBySlot(slot))
                    || !arrived(wearer)) return false;
            // Equipment uses one shift-click into an empty slot or a hotbar
            // swap that keeps the replaced iron piece in the recipient's pack.
            Skill action = previous.isEmpty() ? new Equipment() : Equipment.upgrade(wearer);
            if (action == null) return false;
            var result = action.tick(wearer);
            action.stop(wearer);
            return result == Outcome.SUCCESS && ItemStack.matches(wearer.getItemBySlot(slot), piece);
        }
    }

    private static int plain(EntityPlayerMPFake p, Item item) {
        int n = 0;
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (stack.is(item) && stack.getComponentsPatch().isEmpty()) n += stack.getCount();
        return n;
    }

    static int surplus(EntityPlayerMPFake p) {
        int held = plain(p, Items.DIAMOND);
        if (held == 0) return 0;
        // Finish outfitting a miner who has only emergency cuts left.
        // A fully equipped donor can spare everything above a replacement.
        var missing = FieldKit.missing(p, true);
        if (!missing.isEmpty() && !FieldKit.diamondPick(p)) return 0;
        return ArmorPlan.surplus(missing, held, FieldKit.pickFund(p) + GemPlan.toolFund(FieldKit.gemKit(p)));
    }

    /** For somebody's first pickaxe a donor goes without more armor, though not without tools of its own. */
    static int forPick(EntityPlayerMPFake p) {
        return FieldKit.diamondPick(p) ? Math.max(0, plain(p, Items.DIAMOND) - FieldKit.pickFund(p)
                - GemPlan.toolFund(FieldKit.gemKit(p))) : 0;
    }

    private static int iron(EntityPlayerMPFake p) {
        int held = plain(p, Items.IRON_INGOT);
        if (held == 0 || !FieldKit.advancedPick(p)) return 0;
        int keep = FieldKit.diamondPick(p) ? 0 : 3;
        if (!p.getOffhandItem().is(Items.SHIELD) && p.getInventory().countItem(Items.SHIELD) == 0) keep++;
        return ArmorPlan.surplus(FieldKit.missing(p, false), held, keep);
    }

    private static boolean bow(EntityPlayerMPFake p) {
        for (var stack : p.getInventory().getNonEquipmentItems())
            if ((stack.is(Items.BOW) || stack.is(Items.CROSSBOW)) && FieldTools.usable(stack)) return true;
        return false;
    }

    private static ItemStack spareGear(EntityPlayerMPFake donor, EntityPlayerMPFake recipient) {
        var basic = ItemStack.EMPTY;
        for (var stack : donor.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            boolean diamond = HandOver.diamondArmor(stack);
            boolean shield = stack.is(Items.SHIELD);
            if (!diamond && (!stack.getComponentsPatch().isEmpty() || !shield && !Equipment.replaceable(stack))) continue;
            var slot = shield ? EquipmentSlot.OFFHAND : donor.getEquipmentSlotForItem(stack);
            var worn = donor.getItemBySlot(slot);
            // The donor must already be wearing a sound diamond piece or
            // shield in this slot. Never offer an equipped item.
            if (!FieldTools.usable(worn) || worn.getMaxDamage() - worn.getDamageValue() < 24
                    || (shield ? !worn.is(Items.SHIELD) : !FieldTools.id(worn).startsWith("diamond_"))) continue;
            if (recipient != null) {
                var current = recipient.getItemBySlot(slot);
                if (recipient.getInventory().countItem(stack.getItem()) > 0
                        || !current.isEmpty() && !(diamond && Equipment.below(current, true))) continue;
            }
            if (diamond) return stack;
            if (basic.isEmpty()) basic = stack;
        }
        return basic;
    }

    static boolean hasOffer(EntityPlayerMPFake p) {
        return surplus(p) > 0 || forPick(p) > 0 || iron(p) > 0 || !spareGear(p, null).isEmpty()
                || plain(p, Items.ARROW) > 0 && !bow(p);
    }

    static ArmorShare offer(EntityPlayerMPFake miner, EntityPlayerMPFake wearer, boolean needsPick) {
        // Invitations may cross a small rise. HandOver still requires a
        // level, stationary and uncrowded handoff after walking into reach.
        if (wearer == null || miner == wearer || miner.level() != wearer.level() || miner.distanceToSqr(wearer) > 16 * 16
                || !miner.onGround() || !wearer.onGround() || Math.abs(miner.getY() - wearer.getY()) > 2
                || !QuarryShare.available(miner) || !QuarryShare.available(wearer)
                || wearer.getInventory().getFreeSlot() < 0 || !miner.hasLineOfSight(wearer)
                || !wearer.hasLineOfSight(miner) || wearer.isInvisibleTo(miner) || miner.isInvisibleTo(wearer)
                || miner.hurtTime > 0 || wearer.hurtTime > 0) return null;
        if (!Equipment.ready(wearer) && Equipment.upgrade(wearer) == null) {
            var piece = spareGear(miner, wearer);
            if (HandOver.diamondArmor(piece)) {
                var slot = miner.getEquipmentSlotForItem(piece);
                return new ArmorShare(miner, wearer, piece.getItem(), 1, new Exchange(slot, piece.copy(),
                        miner.getItemBySlot(slot).copy(), wearer.getItemBySlot(slot).copy()));
            }
            int count = GemPlan.topUp(FieldKit.gemKit(wearer), true, plain(wearer, Items.DIAMOND),
                    FieldKit.diamondPick(wearer) ? surplus(miner) : Math.max(surplus(miner), forPick(miner)));
            if (count > 0) return new ArmorShare(miner, wearer, Items.DIAMOND, count);
            if (!piece.isEmpty()) return new ArmorShare(miner, wearer, piece.getItem(), 1);
            if (iron(miner) > 0 && (!needsPick || FieldKit.advancedPick(wearer))
                    && plain(wearer, Items.IRON_INGOT) == 0 && FieldKit.readyForShield(wearer))
                return new ArmorShare(miner, wearer, Items.IRON_INGOT, 1);
        }
        if (plain(wearer, Items.ARROW) == 0 && bow(wearer) && !bow(miner)) {
            int n = Math.min(8, plain(miner, Items.ARROW));
            if (n > 0) return new ArmorShare(miner, wearer, Items.ARROW, n);
        }
        return null;
    }

    Skill receive() {
        return new Skill() {
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (p != wearer) return Outcome.FAILED;
                if (received) return exchange == null || exchange.equip(p) ? Outcome.SUCCESS : Outcome.FAILED;
                if (stopped || !QuarryShare.available(p)) return Outcome.FAILED;
                Survival.inputs(p).stopMovement();
                return Outcome.RUNNING;
            }
            @Override public String detail() { return "receiving " + name.replace('_', ' '); }
            @Override public void stop(EntityPlayerMPFake p) { stopped = true; }
        };
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (stopped || p != miner || ++elapsed > 220 || !QuarryShare.available(p)
                || !QuarryShare.available(wearer) || miner.hurtTime > 0 || wearer.hurtTime > 0)
            return Outcome.FAILED;
        if (exchange != null && !delivery.thrown() && !exchange.ready(miner, wearer)) return Outcome.FAILED;
        var result = delivery.tick(p);
        if (result != Outcome.SUCCESS) return result;
        received = delivery.confirmed() == amount && miner.getInventory().countItem(item) == initial - amount
                && wearer.getInventory().countItem(item) == stock + amount && (exchange == null || exchange.arrived(wearer));
        if (!received) return Outcome.FAILED;
        Olympus.LOG.info("event=armor_delivery donor={} recipient={} item={} count={}",
                miner.getScoreboardName(), wearer.getScoreboardName(), name, amount);
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return delivery.detail(); }
    @Override public void stop(EntityPlayerMPFake p) { stopped = true; delivery.stop(p); }
}
