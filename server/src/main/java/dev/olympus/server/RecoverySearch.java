package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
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
    private PackPayment payment;
    private EntityPlayerMPFake helper;
    private Walk meeting;
    private int retryMeeting;
    private int waitingForHelper;
    private RationMeeting plan;
    private boolean followingRim;
    private int nextSpace, nextField, packing;
    private final RecoveryProgress progress = new RecoveryProgress();
    private final java.util.LinkedHashMap<BlockPos, MealPolicy.Miss> delayed = new java.util.LinkedHashMap<>();
    private int nextPantry, nextCache, nextPackedMeal;
    private RecoveryPantry pantry;
    private GradedReturn graded;
    private final CarriedRock rationHand = new CarriedRock();
    private int foodBefore;
    private String waitingFor = "";
    private final ForageCircuit circuit = new ForageCircuit();
    private final Stranded stranded = new Stranded();
    private YardStep step;
    private final java.util.Set<NavigationRoute.Cell> missed = new java.util.LinkedHashSet<>();
    private boolean foraging;
    private BlockPos forageFrom;
    private NavigationRoute.Cell forageGoal;
    private BlockPos lastDoor, start, around, checkedCrown;
    private BlockPos lostLanding;
    private int turns, lastGain;
    private double closest;

    void meeting(EntityPlayerMPFake donor, RationMeeting plan) {
        helper = donor;
        this.plan = plan;
        retryMeeting = 0;
        waitingForHelper = 0;
    }

    String detail() {
        if (helper != null && (meeting != null || waitingForHelper > 0)) return "meeting " + helper.getScoreboardName() + " for food";
        if (pantry != null && action instanceof Walk) return "walking to the crew pantry for food";
        if (graded != null) return "walking down to the crew for help";
        if (step != null) return "taking one safe step toward the crew";
        if (action instanceof Walk) return foraging ? "looking for food in the nearby grove" : "walking back to the house for help";
        if (action instanceof Hunt) return action.detail();
        return action == null ? waitingFor : action.detail();
    }

    boolean preparing(int now) {
        return now <= settle || action instanceof AtBlock || action instanceof Hunt hunt && hunt.awaitingPickup();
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
        tick(p, tasks, town, combat, now, waiting, null, () -> null);
    }

    void tick(EntityPlayerMPFake p, Tasks tasks, Settlement town, boolean combat, int now, int waiting,
              Agent idle, java.util.function.Supplier<Skill> fieldMeal) {
        var claims = tasks.claims();
        int searching = progress.observe(now, p.getFoodData().getFoodLevel(), p.getHealth());
        waitingFor = "";
        boolean starving = p.getFoodData().getFoodLevel() <= 6;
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
            if (now >= nextDrop || step != null) {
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
                } else if ((starving || overdue) && waiting >= 40) {
                    keepRationSlot(p, now);
                    if (starving && p.getInventory().getFreeSlot() < 0) makeRoom(p, tasks, idle, searching, now);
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
        boolean canSearch = daylight && helper == null && waiting >= (starving ? 60 : 400)
                && (starving || overdue || p.getHealth() >= 4 && p.getFoodData().getFoodLevel() >= 8 && !town.completed().isEmpty())
                && p.level() == p.level().getServer().overworld() && !p.isInLiquid() && !p.isOnFire();
        stranded.observe(p.blockPosition(), canSearch && p.getFoodData().getFoodLevel() == 0);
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
                // A failed trip can end far below its starting point. Remember
                // the top too, or the next approach marches down the same cut.
                boolean repeated = lostLanding != null && lostLanding.closerThan(p.blockPosition(),6)
                        && lastDoor != null && lastDoor.getY() > p.getBlockY() + 2;
                if (repeated) action = CaveAscent.slipped(p,tasks,escapeAttempts,lastDoor);
                if (action == null) action = CaveAscent.rescue(p, tasks, escapeAttempts, repeated || missed.contains(landing));
                if (action != null && repeated)
                    Olympus.LOG.info("event=meal_rim agent={} at={} {}",p.getScoreboardName(),
                            p.blockPosition().toShortString(),CaveAscent.landingView(p));
                escapeAttempts++;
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
                    // Use an active yard only as a bearing for nearby grass. Never start a longer return here.
                    var yard = goal == null && !nearHome && town.completed().isEmpty()
                            && favorCrew(searching, p.getFoodData().getFoodLevel(), p.getHealth())
                            ? claims.crewApproach(p.blockPosition()) : null;
                    if (yard != null && (!ready(yard, now) || Protection.blocked(p.level(), yard))) yard = null;
                    circuit.reconsider(p.blockPosition(), now, () -> forageExits(p));
                    var next = claims.vision.forageSpot(p, claims, circuit, yard);
                    if (next != null) {
                        goal = next;
                        forageFrom = p.blockPosition();
                        forageGoal = new NavigationRoute.Cell(goal.getX(), goal.getZ());
                        circuit.remember(forageGoal);
                        foraging = true;
                    }
                }
                if (goal != null) {
                    if (!foraging) around = contour(p, goal);
                    lastGain = now;
                    closest = Math.sqrt(p.blockPosition().distSqr(goal));
                    var walk = around != null ? approach(p, around, descending() ? 1.2 : 3.5) : approach(p, goal, 2.25);
                    if (!foraging && around == null) walk.foodReturn(p.blockPosition(), claims);
                    // foodReturn normally allows a valley crossing. After a
                    // failed descent at this landing, retain the height gained.
                    if (!foraging && lostLanding != null && lostLanding.closerThan(p.blockPosition(),6)
                            && goal.getY() > p.getBlockY()+2)
                        walk.mineApproach(p.getBlockY());
                    action = walk;
                    Olympus.LOG.info("event={} agent={} destination={}",foraging ? "search_for_fruit"
                            : around != null ? "food_detour" : "return_for_food", p.getScoreboardName(),
                            (around == null ? goal : around).toShortString());
                } else if (canSearch && overdue && !nearHome && town.completed().isEmpty()
                        && GradedReturn.eligible(searching, p.getFoodData().getFoodLevel(), p.getHealth())) {
                    // No food, helper, door or forage lead. Stay inside this yard on a witnessed descent.
                    graded = GradedReturn.find(p, claims, pos -> ready(pos, now));
                    if (graded != null) {
                        lastGain = now;
                        action = Walk.toSafety(p, graded.goal(), .45);
                        Olympus.LOG.info("event=meal_floor agent={} destination={}", p.getScoreboardName(), graded.goal().toShortString());
                    }
                } else if (canSearch && checkedGround && !nearHome && town.completed().isEmpty()
                        && p.getFoodData().getFoodLevel() == 0
                        && idle != null && !tasks.busy(idle)) {
                    switch (stranded.afterSearch(now, searching, overdue, p.getInventory().getFreeSlot() >= 0)) {
                        case WAIT -> {}
                        case RECHECK -> checkedGround = false; // Let the ordinary berry and drop check go first.
                        case STEP -> {
                            step = YardStep.find(p, claims, now);
                            if (step != null) {
                                lastDoor = null;
                                action = Walk.toSafety(p, step.goal(), .18);
                            }
                        }
                    }
                }
            }
        }
        if (action == null) {
            waitingFor = p.getInventory().getFreeSlot() < 0 ? "waiting for space for a ration"
                    : daylight ? "looking for a safe meal or a delivery" : "waiting for a safe meal";
            if (progress.report()) Olympus.LOG.info("event=meal_wait agent={} searchTicks={} packed={} daylight={} {}",
                    p.getScoreboardName(), searching, p.getInventory().getFreeSlot() < 0, daylight, CaveAscent.landingView(p));
            return;
        }
        if (graded == null && pantry == null && starving && action instanceof Walk && !foraging && lastDoor != null && p.onGround()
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
        if (graded == null && pantry == null && action instanceof Walk && !foraging && around == null && lastDoor != null && p.onGround()) {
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
        boolean unsafe = graded != null && (!canSearch || starving || !graded.valid(p, claims, now - lastGain))
                || step != null && (!canSearch || idle == null || tasks.busy(idle) || !town.completed().isEmpty()
                        || !step.valid(p, claims, now));
        var result = unsafe ? Skill.Outcome.FAILED : action.tick(p);
        // The first ground scan can fail before it ever checks a bush. Wait for the
        // fletching job to finish taking back its table before allowing one more scan.
        if (payment != null && result != Skill.Outcome.RUNNING && payment.freedRoom(action, result,
                p.getStats().getValue(Stats.ITEM_CRAFTED, Items.ARROW), p.getInventory().getFreeSlot())) {
            checkedGround = false;
            stranded.paidRoom(now);
        }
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
            if (action instanceof Hunt) nextHunt = now + (starving ? 32 : 160);
            if ((action instanceof Hunt || action instanceof Provisions) && result == Skill.Outcome.SUCCESS) {
                // Let loose items finish landing before transferring an ingredient to a real furnace.
                settle = now + 10;
                nextCook = settle;
            }
            if (step != null) {
                checkedGround = false;
                nextWalk = now + 90;
                Olympus.LOG.info("event=meal_step agent={} from={} goal={} at={} result={}", p.getScoreboardName(),
                        step.from().toShortString(), step.goal().toShortString(), p.blockPosition().toShortString(), result);
            } else if (graded != null) {
                if (result == Skill.Outcome.FAILED) defer(graded.goal(), now);
                else delayed.remove(graded.goal());
                nextWalk = now + 120;
                checkedGround = false;
            } else if (pantry == null && action instanceof Walk walk) {
                if (foraging && result == Skill.Outcome.FAILED && walk.obstructed() && p.onGround()) {
                    circuit.obstructed(forageFrom, forageGoal, p.blockPosition(), lastGain, now, () -> forageExits(p));
                    if (p.getFoodData().getFoodLevel() == 0)
                        stranded.blocked(forageFrom, p.blockPosition(), lastGain, now);
                }
                markLanding(p, walk, result);
                nextWalk = now + (around != null ? 8 : starving ? 40 : 120);
                // An exposed tread can belong to the mine we just escaped.
                // Do not select that same downward detour on every retry.
                if (!foraging && around != null && result == Skill.Outcome.FAILED && descending()
                        && lastDoor != null && lastDoor.getY() > start.getY() + 2) {
                    lostLanding = start;
                    nextWalk = now + 40;
                }
                if (!foraging && around == null && lastDoor != null) {
                    double distance = Math.sqrt(p.blockPosition().distSqr(lastDoor));
                    if (result == Skill.Outcome.FAILED && start != null && start.getY() > 50
                            && start.getY()-p.getBlockY() >= 4 && lastDoor.getY()>start.getY()+2)
                        lostLanding = start;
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
        if (here.getY() >= door.getY() - 3 && here.getY() <= door.getY() + 3
                && (lostLanding == null || !lostLanding.closerThan(here,6))) {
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

    /** One real obstruction and two later empty forage decisions at the same landing. */
    static final class Stranded {
        enum Decision { WAIT, RECHECK, STEP }
        private BlockPos landing;
        private int since, emptyAt, retry, packedAt, paidAt;

        void observe(BlockPos feet, boolean searching) {
            if (!searching || !feet.equals(landing)) landing = null;
        }

        void blocked(BlockPos from, BlockPos feet, int start, int now) {
            if (now < retry || now < start || now - start > 1 || !feet.equals(from)) return;
            if (!feet.equals(landing) || now - since >= 3600) since = now;
            landing = feet.immutable();
            emptyAt = packedAt = paidAt = 0;
        }

        void paidRoom(int now) {
            if (landing != null && packedAt != 0) paidAt = now;
        }

        // Fletching already forces a fresh ground search. Count the earlier empty
        // forage turn only for the next ordinary decision after that search.
        Decision afterSearch(int now, int searching, boolean overdue, boolean room) {
            if (landing == null) return Decision.WAIT;
            if (!room) {
                if (packedAt == 0 || paidAt != 0) packedAt = now;
                paidAt = 0;
                return Decision.WAIT;
            }
            boolean fresh = paidAt != 0 && now > paidAt && now - paidAt <= 90 && now - packedAt >= 90;
            packedAt = paidAt = 0;
            if (fresh && now - since < 3600 && searching >= now - since) return step(now);
            return overdue ? empty(now, searching) : Decision.WAIT;
        }

        Decision empty(int now, int searching) {
            if (landing == null || !MealPolicy.endured(searching) || !MealPolicy.endured(now - since)) return Decision.WAIT;
            if (now - since >= 3600) {
                landing = null;
                return Decision.WAIT;
            }
            if (emptyAt == 0) {
                emptyAt = now;
                return Decision.RECHECK;
            }
            if (now - emptyAt < 90) return Decision.WAIT;
            return step(now);
        }

        private Decision step(int now) {
            landing = null;
            retry = now + 3600;
            return Decision.STEP;
        }
    }

    /** Never relay this local step into a trip. Witness the start, the destination and braking room anew. */
    record YardStep(SchematicBuild site, BlockPos from, BlockPos yard, Direction side, int started) {
        static YardStep find(EntityPlayerMPFake p, Claims claims, int now) {
            var from = p.blockPosition();
            if (claims.sites().size() != 1 || !(claims.sites().iterator().next() instanceof SchematicBuild site)
                    || !site.active() || p.getDeltaMovement().horizontalDistance() > .025
                    || Vec3.atBottomCenterOf(from).distanceToSqr(p.position()) > .15 * .15) return null;
            var yard = claims.crewApproach(from);
            var side = bearing(from, yard);
            if (side == null || Provisions.witnessedMeal(p) != null) return null;
            return new YardStep(site, from.immutable(), yard, side, now);
        }

        static Direction bearing(BlockPos from, BlockPos yard) {
            if (yard == null || from.getY() < 48 || Math.abs(yard.getY() - from.getY()) > 16
                    || from.closerThan(yard, 256) || !from.closerThan(yard, 1024)) return null;
            return Direction.getApproximateNearest(yard.getX() - from.getX(), 0, yard.getZ() - from.getZ());
        }

        BlockPos goal() { return from.relative(side); }

        boolean valid(EntityPlayerMPFake p, Claims claims, int now) {
            if (!inLane(p.blockPosition(), now) || !site.active() || claims.sites().size() != 1 || !claims.sites().contains(site)
                    || !yard.equals(claims.crewApproach(from)) || Protection.blocked(p.level(), yard)
                    || !p.onGround() || p.getY() != from.getY() || p.hurtTime != 0 || p.isSprinting() || p.horizontalCollision
                    || !Farm.ready(p, true) || p.getFoodData().getFoodLevel() != 0 || p.getInventory().getFreeSlot() < 0
                    || MealRun.portions(p) != 0 || p.getInventory().countItem(net.minecraft.world.item.Items.WHEAT) >= 3) return false;
            var terrain = new NavigationTerrain(p);
            var target = new NavigationRoute.Step(new NavigationRoute.Cell(goal().getX(), goal().getZ()), goal().getY());
            return Navigator.straightRun(p, terrain, target, .025)
                    && claims.salvage.safePath(p, Vec3.atBottomCenterOf(goal()))
                    && clear(from, side, at -> {
                        for (int y = -1; y <= 1; y++) {
                            var cell = at.above(y);
                            if (!Protection.permits(p, cell) || claims.building(cell) || claims.inYard(cell)
                                    || !claims.availableStation(p, cell)) return false;
                        }
                        return terrain.landing(at, side, 2) && p.level().getBlockState(at).isAir()
                                && p.level().getBlockState(at.above()).isAir();
                    });
        }

        boolean inLane(BlockPos feet, int now) {
            return now >= started && now - started < 24 && (feet.equals(from) || feet.equals(goal()));
        }

        static boolean clear(BlockPos from, Direction side, java.util.function.Predicate<BlockPos> safe) {
            return safe.test(from) && safe.test(from.relative(side)) && safe.test(from.relative(side, 2));
        }
    }

    // Only a retry hint. Any new walk still plans and validates its own route.
    private static int forageExits(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, false).onFoot();
        var here = terrain.at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        int exits = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var step = new NavigationRoute.Cell(p.getBlockX() + side.getStepX(), p.getBlockZ() + side.getStepZ());
            if (terrain.at(step).reachableFrom(here, p.getY())) exits |= 1 << side.get2DDataValue();
        }
        return exits;
    }

    private void markLanding(EntityPlayerMPFake p, Walk walk, Skill.Outcome result) {
        if (result == Skill.Outcome.SUCCESS) missed.clear();
        else if (walk.obstructed() && p.onGround()) {
            if (missed.size() >= 8) missed.remove(missed.iterator().next());
            missed.add(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ()));
        }
    }

    record PackPayment(Skill job, int arrowsBefore) {
        boolean freedRoom(Skill current, Skill.Outcome result, int arrowsCrafted, int freeSlot) {
            return current == job && result == Skill.Outcome.SUCCESS && arrowsCrafted > arrowsBefore && freeSlot >= 0;
        }
    }

    private void makeRoom(EntityPlayerMPFake p, Tasks tasks, Agent idle, int searching, int now) {
        boolean due = now >= nextCache;
        if (due) {
            nextCache = now + 200;
            var cache = tasks.mineStore.rationSpace(p, tasks);
            if (cache != null) {
                stop(p);
                action = cache;
                nextCache = now + 1200;
                return;
            }
        }
        if (idle == null || !PackedRation.eligible(p.getFoodData().getFoodLevel(), searching, action, foraging)) return;
        boolean ordinary = due && action == null;
        if (!ordinary && (now < nextPackedMeal || p.getOffhandItem().isEmpty()
                || !PackedRation.nearby(p, tasks.claims()))) return;
        var job = RecoveryPack.prepare(idle, p, tasks);
        if (job == null) return;
        if (foraging) {
            // Only yield a speculative walk for a payable option. Let motion settle, then recheck from scratch.
            stop(p);
            nextPantry = now + 12;
            nextWalk = now + 20;
            return;
        }
        nextPackedMeal = now + 200;
        nextDrop = now;
        payment = new PackPayment(job, p.getStats().getValue(Stats.ITEM_CRAFTED, Items.ARROW));
        action = job;
    }

    // With no reachable shelf, keep an ordinary stack in an empty
    // offhand so a real ration can land. Never displace a shield or totem.
    private void keepRationSlot(EntityPlayerMPFake p, int now) {
        if (now < nextSpace || p.getInventory().getFreeSlot() >= 0 || !rationHand.isEmpty()
                || !p.getOffhandItem().isEmpty() || !p.onGround() || !Farm.ready(p, true)
                || p.getInventory().countItem(net.minecraft.world.item.Items.SHIELD) != 0) return;
        var cargo = RationSpace.carry(MenuActions.inventory(p));
        if (cargo.count() == 0 || !rationHand.hold(p, cargo.id(), cargo.count())) return;
        foodBefore = p.getFoodData().getFoodLevel();
        nextDrop = now;
        Olympus.LOG.info("event=ration_hand agent={} item={} count={}", p.getScoreboardName(), cargo.id(), cargo.count());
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
        if (!close && meeting == null && p.distanceToSqr(helper) <= 24 * 24 && waitingForHelper++ < 320
                && !clearMeetingLane(p, helper)) {
            if (action != null) stop(p);
            Survival.inputs(p).stopMovement();
            return true;
        }
        boolean catchingUp = plan != null && plan.catchingUp();
        if (close && !crowded && !catchingUp && p.distanceToSqr(helper) <= 16) {
            if (meeting != null || action != null) stop(p);
            keepRationSlot(p, now);
            if (now >= nextSpace && RationSpace.clear(p, helper)) nextSpace = now + 1200;
            return true;
        }
        if (meeting == null) {
            if (now < retryMeeting || !p.onGround()) return false;
            stop(p);
            meeting = approach(p, helper.blockPosition(), catchingUp ? .82 : crowded ? 1.55 : 3);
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

    // On a flat, visible route a patient can meet the donor halfway. Unknown
    // footing, a drop or a flooded path still leaves the donor in charge.
    private static boolean clearMeetingLane(EntityPlayerMPFake p, EntityPlayerMPFake helper) {
        if (!p.onGround() || !helper.onGround() || Math.abs(p.getY()-helper.getY()) > .5
                || !p.hasLineOfSight(helper)) return false;
        var step = helper.position().subtract(p.position()).horizontal();
        int samples = (int) Math.ceil(step.length()/2);
        for (int i = 1; i <= samples/2; i++) {
            var at = p.position().add(step.scale((double)i/samples));
            var hit = Sight.soil(p, at.add(0,-.06,0));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP
                    || hit.getLocation().distanceToSqr(at) > .25
                    || !p.level().getFluidState(hit.getBlockPos()).isEmpty()) return false;
        }
        return true;
    }

    static boolean favorCrew(int searching, int food, float health) {
        return food > 6 && MealPolicy.critical(food, health) && MealPolicy.endured(searching);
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
        // A Studio site may be the only occupied place on this save.
        // Regroup there in daylight instead of waiting beyond meal range.
        if (chosen == null && range > 96 && p.getBlockY() >= 48 && p.getFoodData().getFoodLevel() > 6
                && p.getHealth() > 3 && Math.floorMod(p.level().getOverworldClockTime(),24000L)<12000L) {
            var here = p.blockPosition();
            var yard = claims.crewApproach(here);
            if (yard != null && ready(yard, now) && !Protection.blocked(p.level(), yard)) {
                var leg = yardLeg(here, yard, clearAbove);
                if (leg != null && ready(leg, now) && Protection.permits(p, leg)) return leg;
            }
        }
        return chosen;
    }

    /** A hurt scout outside local delivery range can still follow the active crew's
     * bearing in daylight. A waypoint is only a direction for a cautious foodReturn walk. */
    static BlockPos yardLeg(BlockPos here, BlockPos yard, boolean open) {
        if (Math.abs(yard.getY() - here.getY()) > 16) return null;
        if (here.closerThan(yard, 256)) return yard;
        if (!open || !here.closerThan(yard, 1024)) return null;
        var direction = Vec3.atCenterOf(yard).subtract(Vec3.atCenterOf(here)).horizontal().normalize();
        return here.offset((int) Math.round(direction.x * 48), 0, (int) Math.round(direction.z * 48));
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
        payment = null;
        pantry = null;
        graded = null;
        step = null;
        waitingFor = "";
        packing = 0;
        followingRim = false;
        foraging = false;
        forageFrom = null;
        forageGoal = null;
        around = null;
        if (meeting != null) meeting.stop(p);
        meeting = null;
        if (action != null) action.stop(p);
        action = null;
        if (!rationHand.isEmpty() && p.getFoodData().getFoodLevel() > foodBefore) rationHand.restore(p);
    }
}
