package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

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
    private int waitingForHelper;
    private RationMeeting plan;
    private boolean followingRim;
    private int nextSpace, nextField, packing;
    private final RecoveryProgress progress = new RecoveryProgress();
    private final java.util.LinkedHashMap<BlockPos, MealPolicy.Miss> delayed = new java.util.LinkedHashMap<>();
    private int nextPantry, nextCache, nextTrip;
    /** Kept across a short alarm, so the half-dug hole is finished instead of started again. */
    private NightHole hole;
    private int nextHole, dugAt;
    private RecoveryPantry pantry;
    private final CarriedRock rationHand = new CarriedRock();
    private int foodBefore;
    private String waitingFor = "";
    private final ForageCircuit circuit = new ForageCircuit();
    private final java.util.Set<NavigationRoute.Cell> missed = new java.util.LinkedHashSet<>();
    private boolean foraging;
    private BlockPos lastDoor, start, around, checkedCrown;
    private int turns, lastGain;
    private double closest;

    void meeting(EntityPlayerMPFake donor, RationMeeting plan) {
        helper = donor;
        this.plan = plan;
        retryMeeting = 0;
        waitingForHelper = 0;
    }

    String detail() {
        if (hole != null && action == null) return hole.detail();
        if (helper != null && (meeting != null || waitingForHelper > 0)) return "meeting " + helper.getScoreboardName() + " for food";
        if (pantry != null && action instanceof Walk) return "walking to the crew pantry for food";
        if (action instanceof Walk) return foraging ? "looking for food in the nearby grove" : "walking back to the house for help";
        if (action instanceof Hunt) return action.detail();
        return action == null ? waitingFor : action.detail();
    }

    /** Under the lid or on the way out. The player must not go back to work from down there. */
    boolean sheltered(EntityPlayerMPFake p, int now) {
        return hole != null && now - dugAt <= 200 && hole.inside(p);
    }

    void wake() { if (hole != null) hole.wake(); }

    /** Something this search could do for a hurt worker who still stands: dig in at night, look for an animal by day. */
    boolean canHelp(EntityPlayerMPFake p, Claims claims, Settlement town, int now, int hungry) {
        if (TrekPlan.dark(MobDrops.dayTime(p.level().getOverworldClockTime()))) return canDig(p, claims, town, now);
        return now >= nextTrip && hungry >= 300;
    }

    private static boolean homeNear(EntityPlayerMPFake p, Settlement town) {
        for (var home : town.completed())
            if (new BlockPos(home.x() + home.width() / 2, p.getBlockY(), home.z() + home.depth() / 2)
                    .distSqr(p.blockPosition()) <= 32 * 32) return true;
        return false;
    }

    boolean busy(int now) { return hole != null && now - dugAt <= 200 || action != null; }

    private boolean canDig(EntityPlayerMPFake p, Claims claims, Settlement town, int now) {
        return now >= nextHole && NightHole.wanted(p, claims) && !CaveAscent.underBank(p) && !homeNear(p, town);
    }

    /**
     * Nobody carries a meal through the dark and no wound closes meanwhile. Waiting in the open is what kills:
     * dig in, close the lid and come out at dawn.
     */
    private boolean shelter(EntityPlayerMPFake p, Claims claims, Settlement town, boolean starving, int now) {
        if (hole != null && now - dugAt > 200 && !hole.inside(p)) hole = null;
        if (hole == null) {
            if (starving || helper != null || pantry != null || action != null && !(action instanceof Walk)
                    || !canDig(p, claims, town, now)) return false;
            stop(p);
            hole = new NightHole(claims);
            Olympus.LOG.info("event=night_shelter agent={} at={} health={} food={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), p.getHealth(), p.getFoodData().getFoodLevel());
        }
        dugAt = now;
        var result = hole.tick(p);
        if (result == Skill.Outcome.RUNNING) return true;
        Olympus.LOG.info("event=night_shelter_end agent={} at={} outcome={} detail={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), result, hole.detail());
        hole.stop(p);
        hole = null;
        nextHole = now + 600;
        return false;
    }

    boolean preparing(int now) {
        return now <= settle || action instanceof AtBlock || action instanceof FoodTrip trip && trip.cooking() || action instanceof Hunt hunt && hunt.awaitingPickup();
    }

    /** Bread lands in the pack before the portable table is recovered.
     * Finish only that meal, bounded by four seconds and subject to danger. */
    boolean packAfterBaking(EntityPlayerMPFake p) {
        if (!(action instanceof FieldHelp field && field.baking() || action instanceof Workshop.BenchJob)
                || p.getInventory().countItem(net.minecraft.world.item.Items.BREAD) == 0
                || p.getHealth() <= 2 && p.getFoodData().getFoodLevel() == 0 || ++packing > 80) return false;
        if (action.tick(p) == Skill.Outcome.RUNNING) return true;
        stop(p);
        return false;
    }

    void tick(EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat, int now, int waiting) {
        tick(p, tasks, town, combat, now, waiting, () -> null, waited -> null);
    }

    void tick(EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat, int now, int waiting,
              java.util.function.Supplier<Skill> fieldMeal, java.util.function.IntFunction<Skill> journey) {
        var claims = tasks.claims();
        int searching = progress.observe(now, p.getFoodData().getFoodLevel(), p.getHealth());
        waitingFor = "";
        boolean starving = p.getFoodData().getFoodLevel() <= 6;
        if (shelter(p, claims, town, starving, now)) return;
        boolean overdue = MealPolicy.stranded(p.getFoodData().getFoodLevel(), p.getHealth(), waiting);
        // Preserve the uninterrupted wait required for last-resort foods.
        // Search and delivery retries can carry across safety interruptions.
        waiting = Math.max(waiting, searching);
        if (!rationHand.isEmpty() && p.getFoodData().getFoodLevel() > foodBefore) rationHand.restore(p);
        if (!combat && action instanceof Hunt) stop(p);
        // A furnace costs ~10 seconds. Don't delay a safe raw meal if starvation could kill us.
        if (now < settle) return;
        // A narrow aisle may have no open cell for the table. Retry as
        // soon as the walk finds dry ground, before the long trip home.
        if (now >= nextCook && p.onGround() && (action == null || action instanceof Walk
                && p.getInventory().countItem(net.minecraft.world.item.Items.WHEAT) >= 3)) {
            var cook = Workshop.rescueBread(tasks, p);
            if (cook == null && action == null && (!starving || p.getHealth() > 5)) cook = MealRequests.cooking(tasks, p);
            nextCook = now + (action instanceof Walk && cook == null ? 10 : 60);
            if (cook != null) {
                stop(p);
                action = cook;
            }
        }
        // The next use-item check may be a few ticks away. Keep the meal in hand instead
        // of walking off in search of another one while the player can already eat.
        if ((action == null || action instanceof Walk || action instanceof CaveAscent) && (starving || overdue)
                && (Provisions.emergencySlot(p) >= 0 || Provisions.lastChicken(p, overdue) >= 0)) {
            stop(p);
            return;
        }
        // A fresh food delivery interrupts the homeward trip. Check the ground before risking an outing.
        if (action == null || action instanceof Walk || action instanceof CaveAscent) {
            if (now >= nextDrop) {
                nextDrop = now + 36;
                var drop = Provisions.rescueDrop(p, claims, overdue);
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
        // Normal pantry work is suspended along with the job. Recheck
        // after approaching a crew menu, without restarting the walk.
        if (helper == null && pantry == null && (action == null || action instanceof Walk) && now >= nextPantry
                && p.onGround() && p.containerMenu == p.inventoryMenu && MenuActions.canUseMenu(p)
                && p.level() == p.level().getServer().overworld() && !p.isInLiquid() && !p.isOnFire()) {
            nextPantry = now + 40;
            var room = MineStore.makeRoom(p, tasks, false);
            if (room != null) {
                stop(p);
                action = room;
                nextPantry = now + 1;
            } else {
                var visit = RecoveryPantry.find(p, tasks, searching >= 200, pos -> ready(pos, now));
                if (visit != null) {
                    stop(p);
                    pantry = visit;
                    action = visit.use();
                } else if (starving && waiting >= 40) {
                    keepRationSlot(p, now);
                    if (p.getInventory().getFreeSlot() < 0 && now >= nextCache) {
                        nextCache = now + 200;
                        var cache = tasks.mineStore.rationSpace(p, tasks);
                        if (cache != null) {
                            stop(p);
                            action = cache;
                            nextCache = now + 1200;
                        }
                    }
                }
            }
        }
        boolean daylight = Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
        // A patient in RECOVER never reaches ordinary field decisions. Look for a
        // nearby crew plot after ground food and helpers, before a longer hunt.
        if (daylight && helper == null && waiting >= 60 && now >= nextField && p.onGround()
                && (action == null || action instanceof Walk)) {
            nextField = now + 100;
            var harvest = fieldMeal.get();
            if (harvest != null) {
                stop(p);
                action = harvest;
            }
        }
        // Nobody came and nothing edible is in sight. Waiting cannot close a wound, a walk to an animal can.
        if (daylight && helper == null && pantry == null && now >= nextTrip && (action == null || action instanceof Walk)) {
            // A worker who can still stand goes back to the job in between.
            nextTrip = now + (p.getHealth() > 6 ? 600 : 40);
            var trip = journey.apply(waiting);
            if (trip != null) {
                stop(p);
                action = trip;
                nextTrip = now + 200;
            }
        }
        boolean canSearch = daylight && helper == null && waiting >= (starving ? 60 : 400)
                && (starving || overdue || p.getHealth() >= 4 && p.getFoodData().getFoodLevel() >= 8 && !town.completed().isEmpty())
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
                nextWalk = now + (starving || overdue ? 90 : 600);
                // A hillside can leave the patient a few blocks outside the normal
                // meeting radius after a successful escape. Use the recorded door.
                var goal = rendezvous(p, town, claims, daylight || waiting >= 400 ? 160 : 64, now);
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
                    if (!foraging) around = contour(p, goal);
                    lastGain = now;
                    closest = Math.sqrt(p.blockPosition().distSqr(goal));
                    var walk = around != null ? approach(p, around, descending() ? 1.2 : 3.5) : approach(p, goal, 2.25);
                    if (!foraging && around == null) walk.foodReturn(p.blockPosition(), claims);
                    action = walk;
                    Olympus.LOG.info("event={} agent={} destination={}",foraging ? "search_for_fruit"
                            : around != null ? "food_detour" : "return_for_food", p.getScoreboardName(),
                            (around == null ? goal : around).toShortString());
                }
            }
        }
        if (action == null) {
            waitingFor = p.getInventory().getFreeSlot() < 0 ? "waiting for space for a ration"
                    : daylight ? "looking for a safe meal or a delivery" : "waiting for a safe meal";
            if (progress.report()) Olympus.LOG.info("event=meal_wait agent={} searchTicks={} packed={} daylight={}",
                    p.getScoreboardName(), searching, p.getInventory().getFreeSlot() < 0, daylight);
            return;
        }
        if (pantry == null && starving && action instanceof Walk && !foraging && lastDoor != null && p.onGround()
                && !p.blockPosition().equals(checkedCrown) && p.blockPosition().distSqr(lastDoor) >= 32 * 32) {
            checkedCrown = p.blockPosition().immutable();
            var down = ShelfDescent.fromCrown(p);
            if (down != null) {
                stop(p);
                action = down;
                nextWalk = now + 8;
            }
        }
        // A sequence of valid short legs may be carrying the patient back
        // down the same slope, or even out of range of their own home.
        if (pantry == null && action instanceof Walk && !foraging && around == null && lastDoor != null && p.onGround()) {
            double distance = Math.sqrt(p.blockPosition().distSqr(lastDoor));
            if (distance + (distance < 32 ? 2 : 5) < closest) {
                closest = distance;
                lastGain = now;
            } else if (distance < 32 && distance > 4 && now - lastGain > 140) {
                // Repeated valid steps around the same landing need never
                // trip the walker's per-leg obstruction check.
                deferDoor(p, now, "no closer landing");
                stop(p);
                return;
            } else if (distance > 32 && (distance > closest + 8 || now - lastGain > 190)
                    && openApproach(p, 160)) {
                stop(p);
                nextWalk = now + 5;
                return;
            }
        }
        var result = action.tick(p);
        // A lateral bearing is only a search direction. Resume the real
        // route as soon as we reach its neighbourhood on stable footing.
        if (around != null && p.onGround() && (!descending() || p.getY() <= around.getY() + 1)
                && around.atY(p.getBlockY()).distSqr(p.blockPosition()) <= 25)
            result = Skill.Outcome.SUCCESS;
        if (result != Skill.Outcome.RUNNING) {
            if (action instanceof RecoveryPantry.Cache) {
                nextDrop = now;
                nextHunt = now;
                checkedGround = false;
                if (result == Skill.Outcome.FAILED && p.getInventory().getFreeSlot() < 0) nextCache = now + 120;
                Olympus.LOG.info("event=recovery_cache agent={} outcome={} detail={}", p.getScoreboardName(), result, action.detail());
            }
            if (pantry != null) {
                if (result == Skill.Outcome.FAILED) defer(pantry.pos(), now);
                else delayed.remove(pantry.pos());
                nextPantry = now + (result == Skill.Outcome.SUCCESS ? 1 : 20);
                Olympus.LOG.info("event=recovery_pantry agent={} outcome={} at={} detail={}",
                        p.getScoreboardName(), result, pantry.pos().toShortString(), action.detail());
            }
            if (action instanceof FieldHelp && result == Skill.Outcome.FAILED) {
                nextCook = now;
                Olympus.LOG.info("event=field_meal_failed agent={} at={} detail={}",
                        p.getScoreboardName(), p.blockPosition().toShortString(), action.detail());
            }
            if (action instanceof CaveAscent && (result == Skill.Outcome.SUCCESS || escapeAttempts % 10 == 1))
                Olympus.LOG.info("event=escape_end agent={} at={} outcome={} detail={}",
                        p.getScoreboardName(), p.blockPosition().toShortString(), result, action.detail());
            if (action instanceof FoodTrip) nextTrip = now + 1200;
            if (action instanceof Hunt) nextHunt = now + (starving ? 32 : 160);
            if ((action instanceof Hunt || action instanceof Provisions) && result == Skill.Outcome.SUCCESS) {
                // Let loose items finish landing before transferring an ingredient to a real furnace.
                settle = now + 10;
                nextCook = settle;
            }
            if (pantry == null && action instanceof Walk walk) {
                markLanding(p, walk, result);
                nextWalk = now + (around != null ? 8 : starving ? 40 : 120);
                if (!foraging && around == null && lastDoor != null) {
                    double distance = Math.sqrt(p.blockPosition().distSqr(lastDoor));
                    if (result == Skill.Outcome.SUCCESS || distance <= 4) delayed.remove(lastDoor);
                    else if (distance < 32 && distance + 2 > Math.sqrt(start.distSqr(lastDoor))) {
                        deferDoor(p, now, walk.detail());
                    }
                }
                checkedGround = false;
            }
            stop(p);
        }
    }

    /** A straight return can walk down into the cut that the patient has
     * just climbed out of. On a repeated approach try the high bank instead.
     * Keep the same cautious one-step walking and line-of-sight rules. */
    private BlockPos contour(EntityPlayerMPFake p, BlockPos door) {
        var here = p.blockPosition().immutable();
        double distance = Math.sqrt(here.distSqr(door));
        boolean progress = !door.equals(lastDoor) || Math.sqrt(start.distSqr(door)) - distance >= 10;
        lastDoor = door;
        start = here;
        if (progress) turns = 0;
        if (progress || distance < 32 || here.getY() < 50 || !openApproach(p, 160))
            return null;
        var direction = Vec3.atCenterOf(door).subtract(p.position()).horizontal().normalize();
        if (here.getY() <= door.getY() + 3) {
            var lower = downslope(p, door, direction);
            if (lower != null) return lower;
        }
        if (here.getY() < door.getY() - 8) return null;
        int side = switch (++turns % 4) { case 1 -> 26; case 3 -> -26; default -> 0; };
        if (side == 0) return null;
        var target = BlockPos.containing(p.position().add(direction.scale(16))
                .add(direction.z * side, Math.max(-2, Math.min(0, door.getY() - here.getY())), -direction.x * side));
        return Protection.canWalk(p, target) ? target : null;
    }

    private boolean descending() { return around.getY() < start.getY() - 2; }

    // On the far side of a valley, aiming only at the door can lead
    // sideways forever because every downhill step loses height. Pick
    // an exposed patch of ground as the next short destination instead.
    private static BlockPos downslope(EntityPlayerMPFake p, BlockPos door, Vec3 direction) {
        var here = p.blockPosition();
        BlockPos nearest = null;
        double best = here.distSqr(door);
        for (int side : new int[]{0, 4, -4, 8, -8}) {
            var ahead = p.getEyePosition().add(direction.scale(14)).add(direction.z * side, 0, -direction.x * side);
            for (int down : new int[]{6, 10, 15, 20}) {
                var hit = Sight.ray(p, ahead.add(0, -down, 0), Sight.VIEW, net.minecraft.world.level.ClipContext.Fluid.ANY);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) continue;
                var at = hit.getBlockPos();
                var end = at.above();
                if (end.getY() > here.getY() - 3 || end.getY() < door.getY() - 16 || end.distSqr(door) >= best
                        || !Protection.canWalk(p, at) || !Protection.canWalk(p, end)) continue;
                var floor = p.level().getBlockState(at);
                if (!floor.is(Blocks.DIRT) && !floor.is(Blocks.GRASS_BLOCK) && !floor.is(Blocks.STONE)) continue;
                best = end.distSqr(door);
                nearest = end;
            }
        }
        return nearest;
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

    // With no reachable shelf, keep an ordinary spare stack in an empty
    // offhand so a real ration can land. Never displace a shield or totem.
    private void keepRationSlot(EntityPlayerMPFake p, int now) {
        if (now < nextSpace || p.getInventory().getFreeSlot() >= 0 || !rationHand.isEmpty()
                || !p.getOffhandItem().isEmpty() || !p.onGround() || !Farm.ready(p, true)
                || p.getInventory().countItem(net.minecraft.world.item.Items.SHIELD) != 0) return;
        var cargo = BuildCargo.next(MenuActions.inventory(p), BuildCargo.RESERVED);
        if (cargo == null || !rationHand.hold(p, cargo.item())) return;
        foodBefore = p.getFoodData().getFoodLevel();
        nextDrop = now;
        Olympus.LOG.info("event=ration_hand agent={} item={}", p.getScoreboardName(), cargo.item());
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
        boolean close = p.distanceToSqr(helper) <= 4.5 * 4.5 && p.hasLineOfSight(helper);
        boolean crowded = close && MealRun.crowded(p, helper);
        var via = plan == null ? null : plan.detour(p, close);
        if (via != null) {
            if (!followingRim) {
                stop(p);
                meeting = Walk.toSafety(p, via, 4);
                followingRim = true;
            }
            if (meeting.tick(p) == Skill.Outcome.RUNNING) return true;
            plan.cancelDetour();
        }
        if (followingRim) stop(p);
        // On a hillside, marching both halves towards each other's old
        // positions can make the two repeatedly trade places across a ravine.
        if (!close && meeting == null && p.distanceToSqr(helper) <= 24 * 24 && waitingForHelper++ < 320) {
            if (action != null) stop(p);
            Survival.inputs(p).stopMovement();
            return true;
        }
        if (close && !crowded && p.distanceToSqr(helper) <= 16) {
            if (meeting != null || action != null) stop(p);
            keepRationSlot(p, now);
            if (now >= nextSpace && RationSpace.clear(p, helper)) nextSpace = now + 1200;
            return true;
        }
        if (meeting == null) {
            if (now < retryMeeting || !p.onGround()) return false;
            stop(p);
            meeting = approach(p, helper.blockPosition(), crowded ? 1.55 : 3);
            Olympus.LOG.info("event=meet_for_food agent={} donor={}", p.getScoreboardName(), helper.getScoreboardName());
        }
        var result = meeting.tick(p);
        if (result != Skill.Outcome.RUNNING) {
            markLanding(p, meeting, result);
            stop(p);
            retryMeeting = now + (result == Skill.Outcome.SUCCESS ? 5 : 60);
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

    private boolean ready(BlockPos pos, int now) {
        var miss = delayed.get(pos);
        return miss == null || miss.ready(now);
    }

    private void defer(BlockPos pos, int now) {
        delayed.putLast(pos.immutable(), MealPolicy.Miss.after(delayed.get(pos), now));
        if (delayed.size() > 12) delayed.pollFirstEntry();
    }

    private void deferDoor(EntityPlayerMPFake p, int now, String detail) {
        defer(lastDoor, now);
        // Try a different known local entrance before treating a failed
        // walk beside a wall as evidence that we need to dig up a bank.
        nextWalk = now + 20;
        nextEscape = Math.max(nextEscape, nextWalk + 1);
        Olympus.LOG.info("event=meal_approach_failed agent={} door={} retryTicks={} detail={}",
                p.getScoreboardName(), lastDoor.toShortString(), delayed.get(lastDoor).delay(), detail);
    }

    /** The entrance is a meeting place, not authority to use a resident's chest. */
    private BlockPos rendezvous(EntityPlayerMPFake p, Settlement town, Claims claims, int range, int now) {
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
            if (!ready(door, now)) {
                // A blocked final approach is no reason to cross the valley.
                if (distance < 32 * 32) {
                    best = Math.min(best, 32 * 32);
                    if (chosen != null && here.distSqr(chosen) >= best) chosen = null;
                }
                continue;
            }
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
        // The last step on a forested mountain can emerge under branches.
        // This only selects a known door for an ordinary recovery walk.
        return sky != null && (sky.getType() == HitResult.Type.MISS
                || sky.getType() == HitResult.Type.BLOCK && sky.getBlockPos().getY() >= p.getBlockY() + 2
                    && CanopyStep.natural(p.level().getBlockState(sky.getBlockPos())) && !CaveAscent.enclosed(p));
    }

    void stop(EntityPlayerMPFake p) {
        pantry = null;
        waitingFor = "";
        packing = 0;
        followingRim = false;
        foraging = false;
        around = null;
        if (meeting != null) meeting.stop(p);
        meeting = null;
        if (action != null) action.stop(p);
        action = null;
        if (hole != null) hole.stop(p);
        if (!rationHand.isEmpty() && p.getFoodData().getFoodLevel() > foodBefore) rationHand.restore(p);
    }
}
