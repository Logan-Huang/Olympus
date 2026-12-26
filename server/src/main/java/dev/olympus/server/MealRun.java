package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A teammate called for help. Follow their report, then check sight and verify the handoff. */
final class MealRun implements Skill {
    enum Source { SPARE, SCOUT, EMERGENCY }
    private final EntityPlayerMPFake teammate;
    private final BooleanSupplier requested;
    private final boolean relief;
    private final boolean emergency;
    private final Navigator navigator = new Navigator();
    private Walk approach;
    private BlockPos reported;
    private String obstacle = "";
    private RationMeeting meeting;
    private Consumer<RationMeeting> announce;
    private Walk rim;
    private Vec3 giveSpace;
    private int ticks, sent, waitingForSpace;
    private Receipt before;
    private boolean retried;
    private boolean closed;
    private net.minecraft.world.item.Item item;

    MealRun(EntityPlayerMPFake teammate, BooleanSupplier requested) {
        this(teammate, requested, false);
    }

    MealRun(EntityPlayerMPFake teammate, BooleanSupplier requested, boolean relief) {
        this(teammate, requested, relief, false);
    }

    private MealRun(EntityPlayerMPFake teammate, BooleanSupplier requested, boolean relief, boolean emergency) {
        this.teammate = teammate;
        this.requested = requested;
        this.relief = relief;
        this.emergency = emergency;
    }

    static MealRun emergency(EntityPlayerMPFake patient, BooleanSupplier requested) {
        return new MealRun(patient, requested, false, true);
    }

    RationMeeting coordinate() {
        if (meeting == null) meeting = new RationMeeting();
        return meeting;
    }

    static MealRun returning(EntityPlayerMPFake patient, BooleanSupplier requested, Consumer<RationMeeting> meet) {
        var run = new MealRun(patient, requested, true);
        run.announce = meet;
        return run;
    }

    // A field cook must bring food back. A critically ill recipient should
    // only move the last few steps to clear a crowd or catch up on a ledge.
    private static final double HANDOFF_REACH_SQR = 4.5 * 4.5;

    static RationMeeting shareWhenNear(RationMeeting current, Consumer<RationMeeting> announce, double distanceSqr) {
        if (current != null || announce == null || distanceSqr > HANDOFF_REACH_SQR) return current;
        var plan = new RationMeeting();
        announce.accept(plan);
        return plan;
    }

    /** A separate last resort. Never advertise risky food as a normal ration. */
    static boolean lastResort(EntityPlayerMPFake donor, EntityPlayerMPFake patient) {
        if (!MealPolicy.critical(patient.getFoodData().getFoodLevel(), patient.getHealth()) || portions(patient) > 0
                || patient.getInventory().countItem(Items.ROTTEN_FLESH) > 0
                || donor.getFoodData().getFoodLevel() < 13 || donor.getHealth() <= 6) return false;
        if (donor.getFoodData().getFoodLevel() >= 18 && donor.getHealth() >= 16 && portions(donor) > 0)
            return true;
        return donor.getInventory().getNonEquipmentItems().stream()
                .filter(s -> s.is(Items.ROTTEN_FLESH) && s.getComponentsPatch().isEmpty())
                .mapToInt(s -> s.getCount()).sum() >= 2;
    }

    static boolean spare(EntityPlayerMPFake p) {
        if (p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 16) return false;
        return portions(p) >= 2;
    }

    static boolean crowded(EntityPlayerMPFake patient, EntityPlayerMPFake donor) {
        return !patient.level().getEntities(patient, patient.getBoundingBox().inflate(1.8),
                other -> other != donor && other instanceof net.minecraft.server.level.ServerPlayer).isEmpty();
    }

    static int portions(EntityPlayerMPFake p) {
        int meals = Provisions.count(p);
        for (var stack : p.getInventory().getNonEquipmentItems())
            if (Provisions.rawValue(stack) >= 2) meals += stack.getCount();
        return meals;
    }

    /** A level throw aimed at the feet can stop inside both pickup boxes.
     * Use HandOver's pitch and keep the close pass and uneven-ground limits. */
    static Vec3 tossPoint(Vec3 feet, double eyeY, Vec3 goal, boolean retried) {
        if (Math.abs(feet.y - goal.y) >= 0.1) return goal.add(0, 0.18, 0);
        double range = feet.subtract(goal).horizontalDistance();
        if (range < 1.2) return goal.add(0, 1.08, 0);
        return goal.with(Direction.Axis.Y, Math.min(goal.y + 1.08, eyeY - range * (retried ? 0.40 : 0.46)));
    }

    record Receipt(int held, int received, int donorPickups, int patientPickups) {
        boolean delivered(Receipt now) {
            return now.held == held - 1 && now.received == received + 1
                    && now.donorPickups == donorPickups && now.patientPickups == patientPickups + 1;
        }

        boolean canRetry(Receipt now, boolean retried) {
            return !retried && now.held == held && now.received == received
                    && now.donorPickups == donorPickups + 1 && now.patientPickups == patientPickups;
        }
    }

    private Receipt receipt(EntityPlayerMPFake p) {
        return new Receipt(p.getInventory().countItem(item), teammate.getInventory().countItem(item),
                p.getStats().getValue(Stats.ITEM_PICKED_UP, item), teammate.getStats().getValue(Stats.ITEM_PICKED_UP, item));
    }

    /** Send the most filling ready portion that fits. Emergency food stays a separate last resort. */
    static int ration(List<ItemStack> pack, boolean ordinary, boolean emergency, Predicate<ItemStack> fits) {
        int slot = -1, best = -1;
        for (int i = 0; i < pack.size(); i++) {
            var stack = pack.get(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            int score;
            if (ordinary && Reflexes.edible(stack)) {
                var food = stack.get(DataComponents.FOOD);
                score = 10 + (food == null ? 1 : food.nutrition());
            } else if (ordinary && Provisions.rawValue(stack) >= 2) score = Provisions.rawValue(stack);
            else if (emergency && stack.is(Items.ROTTEN_FLESH)) score = 0;
            else continue;
            if (score > best && fits.test(stack.copyWithCount(1))) {
                slot = i;
                best = score;
            }
        }
        return slot;
    }

    /** Only an idle neighbour waits for a short, direct pass. Never freeze an active job. */
    Skill receive(EntityPlayerMPFake donor) {
        return new Skill() {
            private int waiting;
            @Override public String skillName() { return "mealrun"; }
            @Override public String detail() { return "meeting " + donor.getScoreboardName() + " for food"; }
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (p != teammate) return Outcome.FAILED;
                if (sent > 0 && before.delivered(receipt(donor))) return Outcome.SUCCESS;
                if (closed || ++waiting > 160 || !requested.getAsBoolean()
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
        if (++ticks > 900 && sent == 0 || !teammate.isAlive() || teammate.isRemoved() || p.level() != teammate.level()
                || p.distanceToSqr(teammate) > 70 * 70 || teammate.isInvisibleTo(p)
                || p.isInLiquid() || p.isOnFire() || p.isUsingItem() || !MenuActions.canUseMenu(p)
                || p.containerMenu != p.inventoryMenu || !Protection.permits(p, p.blockPosition())
                || !Protection.permits(p, teammate.blockPosition())) return Outcome.FAILED;
        if (sent > 0) {
            var now = receipt(p);
            if (before.delivered(now)) {
                Olympus.LOG.info("event=ration_delivery donor={} recipient={} item={} verified=true",
                        p.getScoreboardName(), teammate.getScoreboardName(), item);
                return Outcome.SUCCESS;
            }
            // Only a confirmed pickup back into our pack permits a second
            // pass. Re-enter the ordinary request, reserve and toss checks.
            if (before.canRetry(now, retried)) {
                retried = true;
                sent = 0;
                giveSpace = null;
                before = now;
                return Outcome.RUNNING;
            }
            if (giveSpace != null) {
                // Just one stride inside our own square. A full route can
                // reject such tiny adjustments beside a drop.
                if (ticks == sent + 1 && p.onGround() && p.getDeltaMovement().horizontalDistance() <= 0.04
                        && p.position().distanceToSqr(giveSpace) <= 0.25 * 0.25
                        && p.blockPosition().equals(BlockPos.containing(giveSpace))
                        && new NavigationTerrain(p).at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ())).level(p.getY())) {
                    Navigator.steer(p, giveSpace.subtract(p.position()), true);
                } else {
                    navigator.stop(p);
                    giveSpace = null;
                }
            }
            return ticks - sent > 65 ? fail("pickup unconfirmed") : Outcome.RUNNING;
        }
        // A dedicated relief worker may bring back a single catch while
        // fully fed. Ordinary deliveries still keep their own reserve.
        if (!requested.getAsBoolean() || !(emergency ? lastResort(p, teammate)
                : spare(p) || relief && p.getFoodData().getFoodLevel() >= 18
                && p.getHealth() >= 16 && portions(p) >= 1)) return Outcome.FAILED;
        if (meeting == null && announce != null) {
            double distance = p.distanceToSqr(teammate);
            if (distance <= HANDOFF_REACH_SQR && p.hasLineOfSight(teammate))
                meeting = shareWhenNear(null, announce, distance);
        }
        if (meeting != null) {
            if (ticks % 5 == 0) meeting.survey(p, teammate);
            var via = meeting.detour(p, p.distanceToSqr(teammate) <= 16 && p.hasLineOfSight(teammate));
            if (via != null) {
                if (rim == null) {
                    if (approach != null) approach.stop(p);
                    approach = null;
                    navigator.stop(p);
                    rim = Walk.toSafety(p, via, 4);
                }
                if (rim.tick(p) == Outcome.RUNNING) return Outcome.RUNNING;
            }
            if (rim != null) {
                rim.stop(p);
                rim = null;
                meeting.cancelDetour();
            }
        }
        // A roof, ravine or terrace can block even a nearby patient. Use
        // the ordinary walk's detours until a direct approach is in sight.
        if (p.distanceToSqr(teammate) > 4.5 * 4.5 || !p.hasLineOfSight(teammate)) {
            if (approach == null || reported.distSqr(teammate.blockPosition()) > 16) {
                if (approach != null) approach.stop(p);
                navigator.stop(p);
                reported = teammate.blockPosition();
                approach = new Walk(reported, 2).surfaceTrip(p.blockPosition());
            }
            var result = approach.tick(p);
            if (result == Outcome.RUNNING) return result;
            if (result == Outcome.FAILED) return fail(approach.detail());
            if (!p.hasLineOfSight(teammate)) return fail("recipient hidden");
        }
        if (approach != null) {
            approach.stop(p);
            approach = null;
        }
        // A patient in recovery can walk out of a crowd to meet us. Give
        // them space instead of charging into the same group at the door.
        if ((teammate.getHealth() <= 6 || teammate.getFoodData().getFoodLevel() == 0)
                && p.distanceToSqr(teammate) <= 4.5 * 4.5 && p.hasLineOfSight(teammate)
                && crowded(teammate, p)) {
            navigator.stop(p);
            return ++waitingForSpace > 100 ? Outcome.FAILED : Outcome.RUNNING;
        }
        var goal = teammate.position();
        boolean level = Math.abs(p.getY() - teammate.getY()) <= 0.5;
        if (meeting != null && meeting.waitForCatch(ticks, level && p.position().subtract(goal).horizontalDistanceSqr() <= 2.1 * 2.1))
            return Outcome.RUNNING;
        var move = navigator.rendezvous(p, goal, 2.1);
        if (move == Navigator.Result.WALKING) return Outcome.RUNNING;
        if (meeting != null && p.onGround() && teammate.onGround() && p.hasLineOfSight(teammate)
                && (move == Navigator.Result.UNREACHABLE || move == Navigator.Result.STUCK
                    || move == Navigator.Result.ARRIVED && !level) && meeting.offerCatchUp(ticks)) {
            navigator.stop(p);
            return Outcome.RUNNING;
        }
        if (move != Navigator.Result.ARRIVED || !p.onGround() || !teammate.onGround()
                || !level || teammate.isInvisibleTo(p)
                || !p.hasLineOfSight(teammate)) return fail("close approach " + move);
        if (p.getDeltaMovement().horizontalDistance() > 0.04
                || teammate.getDeltaMovement().horizontalDistance() > 0.04) return Outcome.RUNNING;
        var point = tossPoint(p.position(), p.getEyeY(), goal, retried);
        if (!Sight.clearToss(p, point)) return fail("toss blocked");
        var inv = p.getInventory();
        boolean ordinary = !emergency || spare(p) || p.getFoodData().getFoodLevel() >= 18 && p.getHealth() >= 16;
        int slot = ration(inv.getNonEquipmentItems(), ordinary, emergency, stack -> MenuActions.hasRoom(teammate, stack));
        if (slot < 0 && teammate.getInventory().getFreeSlot() < 0)
            return ++waitingForSpace <= 40 ? Outcome.RUNNING : fail("recipient pack full");
        if (slot >= 0) {
            if (retried && (!inv.getItem(slot).is(item) || !before.equals(receipt(p))))
                return fail("returned ration changed");
            item = inv.getItem(slot).getItem();
            if (!p.level().getEntities(p, teammate.getBoundingBox().inflate(1.8), other -> other != teammate
                    && (other instanceof net.minecraft.server.level.ServerPlayer
                    || other instanceof net.minecraft.world.entity.item.ItemEntity drop && drop.getItem().is(item))).isEmpty())
                return Outcome.FAILED;
            if (!Craft.select(p, slot) || !p.getMainHandItem().is(item)
                    || !p.getMainHandItem().getComponentsPatch().isEmpty())
                return Outcome.FAILED;
            Survival.inputs(p).lookAt(point);
            before = receipt(p);
            // When the catch is against a wall the drop can stop in both
            // pickup boxes. Make room on our own tread while it is in flight.
            if (p.distanceToSqr(teammate) < 1.2 * 1.2) {
                var away = p.position().subtract(goal).horizontal().normalize();
                var edge = Vec3.atBottomCenterOf(p.blockPosition()).add(away.scale(0.19));
                if (edge.distanceTo(goal) > p.distanceTo(teammate) + 0.1 && Math.abs(edge.y - p.getY()) < 0.01)
                    giveSpace = edge;
            }
            sent = ticks;
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN, 0));
            return inv.countItem(item) == before.held() - 1 ? Outcome.RUNNING : fail("drop rejected");
        }
        return Outcome.FAILED;
    }

    private Outcome fail(String reason) {
        obstacle = " · " + reason;
        return Outcome.FAILED;
    }
    @Override public String detail() {
        return (sent > 0 ? "handing a ration to " : "bringing food to ") + teammate.getGameProfile().name() + obstacle;
    }
    @Override public void stop(EntityPlayerMPFake p) {
        closed = true;
        announce = null;
        if (rim != null) rim.stop(p);
        if (approach != null) approach.stop(p);
        navigator.stop(p);
    }
}
