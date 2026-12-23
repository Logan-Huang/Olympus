package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** One project's live shortages. A reservation pauses the recipient at a safe checkpoint only. */
final class WoodPool {
    private static final int MAX_ATTEMPTS = 18;
    private static final int COOLDOWN = 360;
    private final Set<Request> waiting = new LinkedHashSet<>();
    // A failed route should not keep locking out other volunteers, even after a recount.
    private final Map<UUID, Integer> retryAfter = new HashMap<>();
    private final Map<UUID, Integer> localOnlyUntil = new HashMap<>();

    /** Sort surplus stock in plank equivalents. A helper keeps a working reserve. */
    static int rank(EntityPlayerMPFake helper) {
        return rank(helper, null);
    }

    static int rank(EntityPlayerMPFake helper, String species) {
        int score = 0;
        for (var item : helper.getInventory().getNonEquipmentItems()) {
            if (item.isEmpty()) continue;
            var stack = MenuActions.read(item);
            if (!StudioTimber.accepts(stack.id(), species)) continue;
            if (WoodGift.amount(stack.id(), stack.count(), 4, 12) == 0) continue;
            score += stack.id().endsWith("_log") ? (stack.count() - 1) * 4 : stack.count() - 4;
        }
        return score;
    }

    final class Request {
        private final EntityPlayerMPFake builder;
        private final String species;
        private String shell;
        private final int since;
        private int logs, boards, seen, attempts;
        private Delivery courier;
        private boolean delivered;

        Request(EntityPlayerMPFake builder) {
            this(builder, null);
        }

        Request(EntityPlayerMPFake builder, String species) {
            this.builder = builder;
            this.species = species;
            since = builder.level().getServer().getTickCount();
        }

        void release(Delivery delivery) {
            if (courier != delivery) return;
            if (!delivered) {
                int tick = builder.level().getServer().getTickCount();
                retryAfter.put(delivery.donor.getUUID(), tick + COOLDOWN);
                // Rotating donors on the same bad approach was freezing the
                // carpenter for minutes. Give them time to fell their own trees.
                if (delivery.ticks >= 40) localOnlyUntil.put(builder.getUUID(), tick + COOLDOWN * 2);
            }
            courier = null;
        }

        boolean holding() {
            int tick = builder.level().getServer().getTickCount();
            if (courier != null && tick - courier.last > 30) release(courier);
            return courier != null;
        }

        void post(int missing, int usableBoards, boolean checkpoint) {
            logs = missing;
            boards = usableBoards;
            seen = builder.level().getServer().getTickCount();
            if (checkpoint && !delivered && missing > 0 && attempts < MAX_ATTEMPTS && builder.onGround()) waiting.add(this);
            else waiting.remove(this);
        }

        void stone(String block, int missing) {
            if (!SandHouse.stone(block)) throw new IllegalArgumentException("Not a sand house material");
            shell = block;
            post(missing, 0, true);
        }

        int amount(String id, int stock) {
            if (shell != null) return id.equals(shell) ? Math.min(16, Math.min(stock, logs)) : 0;
            return StudioTimber.accepts(id, species) ? WoodGift.amount(id, stock, logs, boards) : 0;
        }

        boolean delivered() { return delivered; }
        void close() {
            waiting.remove(this);
            if (courier != null) release(courier);
        }
    }

    Skill offer(EntityPlayerMPFake helper, BooleanSupplier active) {
        return offerFromYard(helper, active, null, recipient -> true);
    }

    Skill offerFromYard(EntityPlayerMPFake helper, BooleanSupplier active, BlockPos yard,
                        java.util.function.Predicate<EntityPlayerMPFake> eligible) {
        if (waiting.isEmpty() || !active.getAsBoolean() || !available(helper) || !helper.onGround()
                || helper.getFoodData().getFoodLevel() < 10 || CaveAscent.underBank(helper)) return null;
        boolean local = helper.getHealth() < 12;
        if (local && (yard == null || helper.blockPosition().distSqr(yard) > 16 * 16)) return null;
        int tick = helper.level().getServer().getTickCount();
        if (tick < retryAfter.getOrDefault(helper.getUUID(), 0)) return null;
        var stock = MenuActions.inventory(helper);
        Delivery best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (var need : waiting) {
            var builder = need.builder;
            if (need.courier != null || need.delivered || need.attempts >= MAX_ATTEMPTS
                    || tick - need.seen > 1 || helper == builder
                    || helper.level() != builder.level() || !available(builder) || !builder.onGround()
                    || builder.isInvisibleTo(helper)) continue;
            double range = helper.distanceToSqr(builder);
            if (range > 12 * 12 && tick < localOnlyUntil.getOrDefault(builder.getUUID(), 0)) continue;
            double height = Math.abs(helper.getY() - builder.getY());
            double cost = range + 36 * height * height;
            if (range > 64 * 64 || height > 6 || cost >= bestCost) continue;
            // A wounded carpenter can pass materials in the yard but should never
            // chase someone into the forest. Keep the normal health floor for travel.
            if (local && (range > 12 * 12 || height > 1 || builder.blockPosition().distSqr(yard) > 16 * 16)) continue;
            if (!eligible.test(builder) || CaveAscent.underBank(builder)) continue;
            // Allow a nearby worker the first decision round before asking someone
            // across town or on the opposite side of a bank to interrupt their work.
            if (tick - need.since < 30 && (range > 24 * 24 || height > 1)) continue;
            WoodGift gift = null;
            int value = 0;
            for (int slot = 0; slot < stock.size(); slot++) {
                var stack = stock.get(slot);
                int count = need.amount(stack.id(), stack.count());
                int worth = stack.id().endsWith("_log") ? 4 * count : count;
                if (worth <= value || !MenuActions.hasRoom(builder, helper.getInventory().getItem(slot).copyWithCount(count)))
                    continue;
                value = worth;
                gift = new WoodGift(slot, count);
            }
            if (gift != null && (range <= 24 * 24 || value >= 8)) {
                best = new Delivery(need, helper, gift, active, tick);
                bestCost = cost;
            }
        }
        if (best != null && active.getAsBoolean()) {
            best.need.courier = best;
            best.need.attempts++;
            return best;
        }
        return null;
    }

    private static boolean available(EntityPlayerMPFake p) {
        return travelling(p) && Protection.permits(p, p.blockPosition());
    }

    private static boolean travelling(EntityPlayerMPFake p) {
        return MenuActions.canUseMenu(p) && p.containerMenu == p.inventoryMenu && p.getHealth() > 6
                && !p.isInLiquid() && !p.isOnFire() && !p.isPassenger() && !Protection.blocked(p.level(), p.blockPosition());
    }

    private static final class Delivery implements Skill {
        private final Request need;
        private final EntityPlayerMPFake donor;
        private final BooleanSupplier active;
        private final Navigator navigator = new Navigator().surfaceTrip();
        private Walk approach;
        private final WoodGift gift;
        private final Item item;
        private int last, ticks, sent, given, received, thrown;

        Delivery(Request need, EntityPlayerMPFake donor, WoodGift gift, BooleanSupplier active, int tick) {
            this.need = need;
            this.donor = donor;
            this.gift = gift;
            this.active = active;
            item = donor.getInventory().getItem(gift.slot()).getItem();
            last = tick;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var builder = need.builder;
            last = p.level().getServer().getTickCount();
            if (p != donor || need.courier != this || !active.getAsBoolean() || ++ticks > 540
                    || p.level() != builder.level() || !travelling(p) || !available(builder)
                    || p.distanceToSqr(builder) > 66 * 66 || builder.isInvisibleTo(p)) return Outcome.FAILED;
            var inv = p.getInventory();
            var recipient = builder.getInventory();
            if (sent > 0 && inv.countItem(item) != given - sent) return Outcome.FAILED;
            if (sent == gift.count()) {
                if (recipient.countItem(item) != received + sent) return ticks - thrown > 85 ? Outcome.FAILED : Outcome.RUNNING;
                need.delivered = true;
                Olympus.LOG.info("event={} donor={} recipient={} count={} item={} verified=true",
                        need.shell == null ? "wood_delivery" : "sandstone_delivery",
                        p.getScoreboardName(), builder.getScoreboardName(), sent, item);
                return Outcome.SUCCESS;
            }
            var goal = builder.position();
            if (sent == 0) {
                // The local navigator refuses any goal more than 32 blocks away.
                // Follow observed waypoints first, then approach the actual player.
                if (approach == null && p.distanceToSqr(builder) > 30 * 30)
                    approach = new Walk(builder.blockPosition(), 2.1).surfaceTrip(p.blockPosition());
                if (approach != null) {
                    if (p.distanceToSqr(builder) > 16 * 16) return approach.tick(p) == Outcome.RUNNING
                            ? Outcome.RUNNING : Outcome.FAILED;
                    approach.stop(p);
                    approach = null;
                }
                var status = navigator.rendezvous(p, goal, 2.1);
                if (status == Navigator.Result.WALKING) return Outcome.RUNNING;
                if (status != Navigator.Result.ARRIVED) return Outcome.FAILED;
            }
            // Crossing spawn is legal. Only hand over items on permitted ground.
            if (!Protection.permits(p, p.blockPosition()) || !p.onGround() || !builder.onGround() || Math.abs(p.getY() - builder.getY()) > 0.5
                    || p.distanceToSqr(builder) > 2.3 * 2.3 || !p.hasLineOfSight(builder)) return Outcome.FAILED;
            if (p.getDeltaMovement().horizontalDistance() > 0.04 || builder.getDeltaMovement().horizontalDistance() > 0.04)
                return Outcome.RUNNING;
            var point = goal.add(0, 0.18, 0);
            if (!Sight.clearToss(p, point)) return Outcome.FAILED;
            // Never route to dropped items. Reject an ambiguous exchange or another player in the catch area.
            if (!p.level().getEntities(p, builder.getBoundingBox().inflate(1.8), e -> e != builder
                    && (e instanceof ServerPlayer || e instanceof ItemEntity drop && drop.getItem().is(item)
                    && drop.getOwner() != p)).isEmpty()) return Outcome.FAILED;
            if (sent == 0) {
                var stack = inv.getItem(gift.slot());
                if (!stack.is(item) || need.amount(MenuActions.read(stack).id(), stack.getCount()) < gift.count()
                        || !MenuActions.hasRoom(builder, stack.copyWithCount(gift.count())) || !Craft.select(p, gift.slot()))
                    return Outcome.FAILED;
                given = inv.countItem(item);
                received = recipient.countItem(item);
            }
            var held = p.getMainHandItem();
            if (!held.is(item) || !held.getComponentsPatch().isEmpty()) return Outcome.FAILED;
            Survival.inputs(p).lookAt(point);
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN, 0));
            thrown = ticks;
            sent++;
            return inv.countItem(item) == given - sent ? Outcome.RUNNING : Outcome.FAILED;
        }

        @Override public String detail() {
            if (need.shell != null) return "delivering " + need.shell + " to " + need.builder.getScoreboardName();
            return "delivering " + (need.species == null ? "" : need.species.replace('_', ' ') + " ")
                    + "timber to " + need.builder.getScoreboardName();
        }
        @Override public void stop(EntityPlayerMPFake p) {
            if (approach != null) approach.stop(p);
            navigator.stop(p);
            need.release(this);
        }
    }
}
