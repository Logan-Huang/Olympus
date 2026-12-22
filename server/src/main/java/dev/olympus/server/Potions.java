package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Carried potions: name a plain vanilla bottle, drink one through an ordinary item use, and decide when.
 *
 * <p>Other jobs call {@link #prepare} before a planned danger. It returns a child step or null:
 * <pre>
 *   var drink = Potions.prepare(player, Potions.Purpose.FIRE);  // before a Nether or lava job
 *   if (drink != null) return drink;                             // JobSteps child; it never fails its job
 * </pre>
 * Null means no bottle is needed (the effect still has at least 30 seconds left), none is carried, the
 * worker cannot drink right now, or it already tried in the last 30 seconds. Check {@link #covered}
 * afterwards when the effect is required rather than merely helpful.
 */
final class Potions {
    private Potions() {}

    /** FIRE drinks fire resistance, BOSS drinks strength. */
    enum Purpose { FIRE, BOSS }

    /** A failed or skipped planned drink is not offered again for this long. */
    private static final int RETRY = 600;
    private static final Map<UUID, Integer> attempts = new HashMap<>();

    /** The vanilla potion id of a plain drinkable bottle, for example "long_fire_resistance" or "water". */
    static String kind(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.POTION) || stack.getComponentsPatch().size() != 1) return null;
        var contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null || !contents.customEffects().isEmpty() || contents.customColor().isPresent()
                || contents.customName().isPresent() || contents.potion().isEmpty()) return null;
        var key = contents.potion().get().unwrapKey();
        if (key.isEmpty() || !key.get().identifier().getNamespace().equals("minecraft")) return null;
        return key.get().identifier().getPath();
    }

    /** Distinct plain potions in the main inventory and hotbar. */
    static List<String> carried(EntityPlayerMPFake p) {
        var kinds = new ArrayList<String>();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var kind = kind(p.getInventory().getItem(i));
            if (kind != null && !kinds.contains(kind)) kinds.add(kind);
        }
        return kinds;
    }

    static int count(EntityPlayerMPFake p, String kind) {
        int total = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (kind.equals(kind(stack))) total += stack.getCount();
        }
        return total;
    }

    static int slot(EntityPlayerMPFake p, String kind) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (kind.equals(kind(p.getInventory().getItem(i)))) return i;
        return -1;
    }

    /** Ticks of an effect left, 0 when absent. */
    static int left(EntityPlayerMPFake p, Holder<MobEffect> effect) {
        var instance = p.getEffect(effect);
        if (instance == null) return 0;
        return instance.isInfiniteDuration() ? Integer.MAX_VALUE : instance.getDuration();
    }

    private static Holder<MobEffect> effect(Purpose purpose) {
        return purpose == Purpose.FIRE ? MobEffects.FIRE_RESISTANCE : MobEffects.STRENGTH;
    }

    /** The effect for this purpose will last at least another 30 seconds. */
    static boolean covered(EntityPlayerMPFake p, Purpose purpose) {
        return PotionPolicy.covered(left(p, effect(purpose)));
    }

    /** A step that drinks one carried bottle for this purpose, or null. See the class note. */
    static Skill prepare(EntityPlayerMPFake p, Purpose purpose) {
        if (covered(p, purpose) || p.containerMenu != p.inventoryMenu || p.isUsingItem()) return null;
        var kind = purpose == Purpose.FIRE ? PotionPolicy.plannedFire(carried(p)) : PotionPolicy.strength(carried(p));
        if (kind == null) return null;
        int now = p.level().getServer().getTickCount();
        var last = attempts.get(p.getUUID());
        if (last != null && now - last < RETRY) return null;
        attempts.put(p.getUUID(), now);
        return new Drink(kind, purpose);
    }

    /** Select the bottle and start drinking it. True once the server reports the use under way. */
    private static boolean start(EntityPlayerMPFake p, String kind) {
        int slot = slot(p, kind);
        if (slot < 0 || p.containerMenu != p.inventoryMenu || p.isUsingItem() || p.isSleeping()
                || !Craft.select(p, slot) || !kind.equals(kind(p.getMainHandItem()))) return false;
        p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
        return p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && kind.equals(kind(p.getUseItem()));
    }

    private static boolean sipping(EntityPlayerMPFake p, String kind) {
        return p.isUsingItem() && kind.equals(kind(p.getUseItem()));
    }

    private static void putDown(EntityPlayerMPFake p, String kind) {
        if (!p.isRemoved() && sipping(p, kind)) p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
    }

    /** A planned drink. It succeeds even when skipped, so the job it prepares goes on; the detail says which. */
    static final class Drink implements Skill {
        private final String kind;
        private final Purpose purpose;
        private boolean started;
        private int ticks;
        private int before;
        private String detail;

        private Drink(String kind, Purpose purpose) {
            this.kind = kind;
            this.purpose = purpose;
            detail = "drinking " + kind.replace('_', ' ');
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!started) {
                before = count(p, kind);
                if (!start(p, kind)) return skipped(p, "could not lift the bottle");
                started = true;
                Olympus.LOG.info("event=potion stage=start agent={} potion={} purpose={}", p.getScoreboardName(), kind, purpose);
                return Outcome.RUNNING;
            }
            if (sipping(p, kind)) {
                if (++ticks > 60) {
                    putDown(p, kind);
                    return skipped(p, "the drink did not finish");
                }
                return Outcome.RUNNING;
            }
            boolean drank = count(p, kind) == before - 1 && left(p, effect(purpose)) > 0;
            Olympus.LOG.info("event=potion stage=drank agent={} potion={} purpose={} consumed={} effectTicks={}",
                    p.getScoreboardName(), kind, purpose, count(p, kind) == before - 1, left(p, effect(purpose)));
            if (!drank) return skipped(p, "the effect did not start");
            detail = "drank " + kind.replace('_', ' ');
            return Outcome.SUCCESS;
        }

        private Outcome skipped(EntityPlayerMPFake p, String why) {
            detail = "went without " + kind.replace('_', ' ') + ": " + why;
            Olympus.LOG.info("event=potion stage=skipped agent={} potion={} purpose={} reason={}",
                    p.getScoreboardName(), kind, purpose, why);
            return Outcome.SUCCESS;
        }

        @Override public String detail() { return detail; }
        @Override public String skillName() { return "drink"; }
        @Override public void stop(EntityPlayerMPFake p) { if (started) putDown(p, kind); }
    }

    /**
     * Per-agent reflex state: fire resistance in flames or lava, instant health at low health in a fight.
     * Each check is a few field reads until it is needed. The inventory is scanned at most every few ticks.
     */
    static final class Reflex {
        private String drinking;
        private String reason;
        private int startedAt;
        private int before;
        private float health;
        private int nextFire;
        private int nextHeal;

        /** A draught this reflex started is still going. */
        boolean drinking(EntityPlayerMPFake p, int now) {
            if (drinking == null) return false;
            if (sipping(p, drinking) && now - startedAt <= 45) return true;
            finish(p, now);
            return false;
        }

        /** Burning or in lava. Starts a fire-resistance draught when it prevents real harm. The caller keeps steering out. */
        boolean fire(EntityPlayerMPFake p, int now) {
            if (drinking != null) return drinking(p, now);
            if (now < nextFire) return false;
            if (!PotionPolicy.fire(p.isInLava(), p.isInWater(), p.getRemainingFireTicks(), p.getHealth(),
                    left(p, MobEffects.FIRE_RESISTANCE))) {
                nextFire = now + 5;
                return false;
            }
            var kind = PotionPolicy.emergencyFire(carried(p));
            if (kind == null) {
                nextFire = now + 40;
                return false;
            }
            return begin(p, now, kind, p.isInLava() ? "lava" : "burning");
        }

        /** Health is low in a fight and a healing bottle is carried. Cheap until health is eight or lower. */
        boolean wantsHealing(EntityPlayerMPFake p, int now, boolean engaged) {
            if (drinking != null || p.getHealth() > 8 || now < nextHeal) return false;
            boolean fighting = engaged || p.getLastHurtByMob() != null
                    && p.tickCount - p.getLastHurtByMobTimestamp() < 100;
            var food = p.getFoodData();
            if (!PotionPolicy.heal(p.getHealth(), p.getMaxHealth(), fighting, food.getFoodLevel(), food.getSaturationLevel())) {
                nextHeal = now + 10;
                return false;
            }
            if (PotionPolicy.healing(carried(p), p.getMaxHealth() - p.getHealth()) == null) {
                nextHeal = now + 40;
                return false;
            }
            return true;
        }

        /** Start the healing draught chosen by {@link #wantsHealing}. */
        boolean heal(EntityPlayerMPFake p, int now) {
            var kind = PotionPolicy.healing(carried(p), p.getMaxHealth() - p.getHealth());
            return kind != null && begin(p, now, kind, "low health");
        }

        /** An owner stop or a lost agent puts the bottle down. */
        void cancel(EntityPlayerMPFake p) {
            if (drinking != null) putDown(p, drinking);
            drinking = null;
        }

        private boolean begin(EntityPlayerMPFake p, int now, String kind, String why) {
            before = count(p, kind);
            health = p.getHealth();
            if (!start(p, kind)) {
                // A menu or another item use is in the way. Look again shortly.
                nextFire = nextHeal = now + 20;
                return false;
            }
            drinking = kind;
            reason = why;
            startedAt = now;
            Olympus.LOG.info("event=potion stage=start agent={} potion={} reason={} health={} fireTicks={}",
                    p.getScoreboardName(), kind, why, p.getHealth(), p.getRemainingFireTicks());
            return true;
        }

        private void finish(EntityPlayerMPFake p, int now) {
            boolean consumed = count(p, drinking) == before - 1;
            Olympus.LOG.info("event=potion stage=drank agent={} potion={} reason={} consumed={} health={}->{} fireResistance={}",
                    p.getScoreboardName(), drinking, reason, consumed, health, p.getHealth(), left(p, MobEffects.FIRE_RESISTANCE));
            if (!consumed) putDown(p, drinking);
            drinking = null;
            nextFire = nextHeal = now + (consumed ? 10 : 40);
        }
    }
}
