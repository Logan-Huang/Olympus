package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** Emergency foraging is subordinate to defense, cover and eating. It owns no paused job's inputs. */
final class RecoverySearch {
    private Skill action;
    private int nextDrop, nextHunt, nextWalk, nextCook, settle;
    private int nextEscape, escapeAttempts;
    private int nextSupport;
    private boolean checkedGround;
    private EntityPlayerMPFake helper;
    private Walk meeting;
    private int retryMeeting;
    private final ForageCircuit circuit = new ForageCircuit();
    private final java.util.Set<NavigationRoute.Cell> missed = new java.util.LinkedHashSet<>();
    private boolean foraging;

    void meeting(EntityPlayerMPFake donor) {
        helper = donor;
        retryMeeting = 0;
    }

    String detail() {
        if (meeting != null && helper != null) return "meeting " + helper.getScoreboardName() + " for food";
        if (action instanceof Walk) return foraging ? "looking for food in the nearby grove" : "walking back to the house for help";
        if (action instanceof Hunt) return action.detail();
        return action == null ? "" : action.detail();
    }

    boolean preparing(int now) {
        return now <= settle || action instanceof AtBlock || action instanceof Hunt hunt && hunt.awaitingPickup();
    }

    void tick(EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat, int now, int waiting) {
        var claims = tasks.claims();
        boolean starving = p.getFoodData().getFoodLevel() <= 6;
        if (!combat && action instanceof Hunt) stop(p);
        // A furnace costs ~10 seconds. Don't delay a safe raw meal if starvation could kill us.
        if (now < settle) return;
        if (action == null && now >= nextCook && p.onGround() && (!starving || p.getHealth() > 5)) {
            nextCook = now + 60;
            var cook = MealRequests.cooking(tasks, p);
            if (cook != null) action = cook;
        }
        // The next use-item check may be a few ticks away. Keep the meal in hand instead
        // of walking off in search of another one while the player can already eat.
        if ((action == null || action instanceof Walk || action instanceof CaveAscent) && starving
                && (Provisions.emergencySlot(p) >= 0 || Provisions.lastChicken(p) >= 0)) {
            stop(p);
            return;
        }
        // A fresh food delivery interrupts the homeward trip. Check the ground before risking an outing.
        if (action == null || action instanceof Walk || action instanceof CaveAscent) {
            if (now >= nextDrop) {
                nextDrop = now + 36;
                var drop = Provisions.rescueDrop(p, claims);
                if (drop != null) {
                    stop(p);
                    action = drop;
                }
            }
            if (action == null && !checkedGround && helper == null) {
                action = new Provisions(claims, true);
                checkedGround = true;
            }
        }
        if (action == null || action instanceof Walk) {
            if (meet(p, now)) return;
        }
        boolean daylight = Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        boolean canSearch = daylight && helper == null && waiting >= (starving ? 60 : 400)
                && (starving || p.getHealth() >= 4 && p.getFoodData().getFoodLevel() >= 8 && !town.completed().isEmpty())
                && p.level() == p.level().getServer().overworld() && !p.isInLiquid() && !p.isOnFire();
        if (canSearch && (action == null || action instanceof Walk) && now % 12 == 0) claims.vision.observe(p);
        if (foraging && !canSearch) stop(p);
        if (waiting >= (starving ? 12 : daylight ? 200 : 40) && (action == null || action instanceof Walk)
                && p.level() == p.level().getServer().overworld() && p.onGround()) {
            if (combat && (daylight || starving) && now >= nextHunt && MealRun.portions(p) == 0
                    && Provisions.lastChicken(p) < 0) {
                nextHunt = now + (starving ? 32 : 64);
                var target = Hunt.forMeal(p, claims, town);
                if (target != null) {
                    stop(p);
                    action = target;
                }
            }
            if (action == null && now >= nextSupport && waiting >= 25 && closeToHome(p, town)) {
                nextSupport = now + 20;
                for (var home : town.completed()) {
                    if (home.y() <= p.getBlockY() || !home.cells().stream().anyMatch(b -> b.role() == Blueprint.Role.DOOR))
                        continue;
                    var room = Interior.from(home);
                    if (room.outside().distSqr(p.blockPosition()) <= 25) {
                        action = Doorstep.support(p, tasks, room);
                        break;
                    }
                }
            }
            if (action == null && now >= nextEscape && waiting >= 25) {
                nextEscape = now + 40;
                var landing = new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ());
                action = CaveAscent.rescue(p, tasks, escapeAttempts++, missed.contains(landing));
                if (action != null && escapeAttempts % 10 == 1) Olympus.LOG.info("event=food_escape agent={} y={} attempt={}",
                        p.getScoreboardName(), p.getBlockY(), escapeAttempts);
            }
            if (action == null && now >= nextWalk) {
                nextWalk = now + (starving ? 90 : 600);
                // A hillside can leave the patient a few blocks outside the normal
                // meeting radius after a successful escape. Use the recorded door.
                var goal = rendezvous(p, town, claims, daylight || waiting >= 400 ? 160 : 64);
                boolean nearHome = closeToHome(p, town);
                boolean exploring = canSearch && circuit.exploring(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()), now, nearHome);
                if ((goal == null || exploring) && canSearch && (starving || waiting >= 600 || nearHome)) {
                    var next = claims.vision.forageSpot(p, claims, circuit);
                    if (next != null) {
                        goal = next;
                        circuit.remember(new NavigationRoute.Cell(goal.getX(), goal.getZ()));
                        foraging = true;
                    }
                }
                if (goal != null) {
                    action = approach(p, goal, 2.25);
                    Olympus.LOG.info("event={} agent={} destination={}",foraging ? "search_for_fruit" : "return_for_food",
                            p.getScoreboardName(),goal.toShortString());
                }
            }
        }
        if (action == null) return;
        var result = action.tick(p);
        if (result != Skill.Outcome.RUNNING) {
            if (action instanceof CaveAscent && (result == Skill.Outcome.SUCCESS || escapeAttempts % 10 == 1))
                Olympus.LOG.info("event=escape_end agent={} at={} outcome={} detail={}",
                        p.getScoreboardName(), p.blockPosition().toShortString(), result, action.detail());
            if (action instanceof Hunt) nextHunt = now + (starving ? 32 : 160);
            if ((action instanceof Hunt || action instanceof Provisions) && result == Skill.Outcome.SUCCESS) {
                // Let loose items finish landing before transferring an ingredient to a real furnace.
                settle = now + 10;
                nextCook = settle;
            }
            if (action instanceof Walk walk) {
                markLanding(p, walk, result);
                nextWalk = now + (starving ? 40 : 120);
                checkedGround = false;
            }
            stop(p);
        }
    }

    // A patient can descend the very stairs they just escaped in search of
    // the meeting point. Keep failed landings only during this recovery.
    private Walk approach(EntityPlayerMPFake p, BlockPos goal, double radius) {
        var walk = Walk.toSafety(p, goal, radius);
        var avoided = new java.util.HashSet<>(missed);
        avoided.remove(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        avoided.remove(new NavigationRoute.Cell(goal.getX(), goal.getZ()));
        walk.skirtBank(p.blockPosition(), avoided);
        return walk;
    }

    private void markLanding(EntityPlayerMPFake p, Walk walk, Skill.Outcome result) {
        if (result == Skill.Outcome.SUCCESS) missed.clear();
        else if (walk.obstructed() && p.onGround()) {
            if (missed.size() >= 8) missed.remove(missed.iterator().next());
            missed.add(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        }
    }

    // A confirmed donor's report gives the patient somewhere to go even before
    // the first house is finished. Stop a few blocks short so the thrower can
    // line up the catch. Defense, falling, fresh food and cancellation all win.
    private boolean meet(EntityPlayerMPFake p, int now) {
        if (helper == null || !helper.isAlive() || helper.isRemoved() || helper.level() != p.level()
                || p.distanceToSqr(helper) > 64 * 64 || !Protection.permits(p, helper.blockPosition())) {
            if (meeting != null) stop(p);
            helper = null;
            return false;
        }
        if (p.distanceToSqr(helper) <= 16 && p.hasLineOfSight(helper)) {
            if (meeting != null || action != null) stop(p);
            return true;
        }
        if (meeting == null) {
            if (now < retryMeeting || !p.onGround()) return false;
            stop(p);
            meeting = approach(p, helper.blockPosition(), 3);
            Olympus.LOG.info("event=meet_for_food agent={} donor={}", p.getScoreboardName(), helper.getScoreboardName());
        }
        var result = meeting.tick(p);
        if (result != Skill.Outcome.RUNNING) {
            markLanding(p, meeting, result);
            stop(p);
            retryMeeting = now + 60;
        }
        return true;
    }

    private static boolean closeToHome(EntityPlayerMPFake p, Settlement town) {
        for (var h : town.buildings()) {
            if (h.doorX() != null && h.doorZ() != null
                    && new BlockPos(h.doorX(),h.y(),h.doorZ()).distSqr(p.blockPosition()) <= 36) return true;
        }
        return false;
    }

    /** The entrance is a meeting place, not authority to use a resident's chest. */
    private static BlockPos rendezvous(EntityPlayerMPFake p, Settlement town, Claims claims, int range) {
        double best = range * range;
        BlockPos chosen = null;
        boolean clearAbove = openApproach(p, range);
        for (var home : town.completed()) {
            var here = p.blockPosition();
            if (home.covers(here.getX(), here.getY(), here.getZ())) return null;
            if ((!clearAbove && Math.abs(here.getY() - home.y()) > (range > 96 ? 28 : 10))
                    || home.cells().stream().noneMatch(
                    b -> b.role() == Blueprint.Role.DOOR)) continue;
            var door = Interior.from(home).outside();
            double distance = here.distSqr(door);
            if (distance <= 4 * 4) return null;
            if (distance < best && !claims.inYard(door) && Protection.permits(p, door)) {
                best = distance;
                chosen = door;
            }
        }
        return chosen;
    }

    private static boolean openApproach(EntityPlayerMPFake p, int range) {
        if (range <= 96) return false;
        var sky = Sight.ray(p, p.getEyePosition().add(0, Sight.VIEW, 0), Sight.VIEW,
                net.minecraft.world.level.ClipContext.Fluid.ANY);
        return sky != null && sky.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    void stop(EntityPlayerMPFake p) {
        foraging = false;
        if (meeting != null) meeting.stop(p);
        meeting = null;
        if (action != null) action.stop(p);
        action = null;
    }
}
