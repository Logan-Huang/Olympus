package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Pick a new visible vantage point in small batches, then reach it before looking again. */
final class Scout {
    private static final int VISIT = 7;
    private final List<Vec3> visited = new ArrayList<>();
    private final double radius;
    private double reach;
    private final CanopyStep clearing;
    private final Claims claims;
    private final boolean timber;
    private final java.util.Map<NavigationRoute.Cell, NavigationRoute.Surface> survey;
    private SoilExit exit;
    private net.minecraft.core.BlockPos previousShelf;
    private ShoreHop shore;
    private CornerDescent corner;
    private net.minecraft.core.BlockPos checkedBank;
    private int banks;
    private boolean shortStep;
    private int probes;
    private int walks;
    private int ticks;
    private Vec3 choice;
    private double best;
    private Vec3 direction;
    private Vec3 bearing;
    private OutcropChart.Route prospect;
    private GroveChart.Crown mapped;
    private Vec3 firstCrown;
    private boolean secondLook;
    private boolean supply;
    private Recheck recheck;
    private final java.util.LinkedHashMap<NavigationRoute.Cell, Integer> rejected = new java.util.LinkedHashMap<>();
    private int nextMapCheck, mapTrips, stalled, lastMapWalk;
    private double closest;
    private Vec3 contour;
    private int sideSteps;

    boolean travelling() { return navigator != null; }

    void supply() { supply = true; }

    private EmptyGroves empty;
    private net.minecraft.core.BlockPos surveyedAt;

    void remember(EmptyGroves empty) {
        this.empty = empty;
        if (empty != null) empty.begin();
    }

    void surveyed(EntityPlayerMPFake player, boolean cut) {
        if (empty == null) return;
        if (cut) empty.disable();
        surveyedAt = !cut && mapped != null && player.onGround() && !player.isInLiquid() ? player.blockPosition() : null;
    }

    /** Try two more viewpoints after a paid harvest. Keep following a real lead under the
     * ordinary walk limit, even when it first appears on the last look. */
    record Recheck(Item log, int paidAt) {
        boolean done(int walks, boolean guided, ToIntFunction<Item> count) {
            return !guided && walks - paidAt >= 2 && count.applyAsInt(log) > 0;
        }
    }

    void pickedUp(Item log) { recheck = new Recheck(log, walks); }

    void reject(net.minecraft.core.BlockPos trunk) {
        // Do not reconsider every height of an inaccessible column after each
        // rescan. A different vantage several walks later can justify a retry.
        rejected.putLast(new NavigationRoute.Cell(trunk.getX(), trunk.getZ()), walks + 6);
        if (rejected.size() > 16) rejected.pollFirstEntry();
        if (mapped != null && Math.abs(mapped.x() - trunk.getX()) < 5 && Math.abs(mapped.z() - trunk.getZ()) < 5) {
            mapped = null;
            nextMapCheck = walks;
        }
    }

    boolean rejected(net.minecraft.core.BlockPos trunk) {
        return !rejected.isEmpty() && rejected.getOrDefault(new NavigationRoute.Cell(trunk.getX(), trunk.getZ()), 0) > walks;
    }

    void searchBearing(int degrees) { bearing = Vec3.directionFromRotation(0, degrees); }
    void prospect(OutcropChart.Route route) {
        prospect = route;
        searchBearing(route.bearing());
    }
    private Vec3 walkStart;
    private boolean canopy;
    private boolean underRock;
    private Navigator navigator;
    private Swim swim;
    private int crossings;

    Swim crossing() { return swim; }

    /** A visible trunk can be across a channel even when there is no dry vantage point nearby. */
    boolean crossToTimber(EntityPlayerMPFake player, Vec3 goal, boolean blocked) {
        if (crossings >= 3 || player.getAirSupply() < SwimPlan.MAX_AIR || player.getHealth() <= 6) return false;
        var route = WaterCrossing.find(player, goal, blocked, null);
        if (route == null) return false;
        var bank = Vec3.atBottomCenterOf(route.exit());
        if (!blocked && (visited.isEmpty() || bank.distanceToSqr(visited.getFirst()) > reach * reach)) return false;
        if (bank.subtract(goal).horizontalDistanceSqr() >= player.position().subtract(goal).horizontalDistanceSqr()) return false;
        crossings++;
        swim = Swim.cross(route);
        return true;
    }

    Skill.Outcome swimToBank(EntityPlayerMPFake player) {
        var result = swim.tick(player);
        if (result != Skill.Outcome.RUNNING) {
            swim.stop(player);
            swim = null;
        }
        return result;
    }

    Scout(double radius) { this(radius, null); }

    Scout(double radius, Claims claims) { this(radius, claims, false); }

    static Scout timber(double radius, Claims claims) { return new Scout(radius, claims, true); }

    static Scout clearing(java.util.Map<NavigationRoute.Cell, NavigationRoute.Surface> survey) {
        return new Scout(30, null, false, survey);
    }

    private Scout(double radius, Claims claims, boolean timber) {
        this(radius, claims, timber, null);
    }

    private Scout(double radius, Claims claims, boolean timber,
                  java.util.Map<NavigationRoute.Cell, NavigationRoute.Surface> survey) {
        this.survey = survey;
        this.radius = radius;
        this.reach = radius;
        this.claims = claims;
        this.timber = timber;
        clearing = claims == null ? null : new CanopyStep(claims);
    }

    // A failed leg also enters visited, even if it moved far enough to earn a rescan.
    void crownLanding(int walk, Navigator.Result result) {
        secondLook = walk == 1 && firstCrown != null && result == Navigator.Result.ARRIVED;
    }

    /** Give the opening walk and at most its next empty survey priority over a generic chart. */
    boolean tryCrown(Survey.TimberHint hint, Vec3 here, Vec3 origin, boolean carryingTarget) {
        boolean follow = secondLook;
        secondLook = false;
        if (!supply || hint == null || !hint.namedCrown()) return false;
        var at = Vec3.atCenterOf(hint.pos());
        if (here.distanceToSqr(at) > Sight.RANGE * Sight.RANGE || origin.distanceToSqr(at) > reach * reach) return false;
        // The visited filter excludes old stances. Keep the two crown search areas disjoint too.
        if (firstCrown != null) return follow && !carryingTarget && recheck == null && rejected.isEmpty()
                && at.subtract(firstCrown).horizontalDistanceSqr() >= 4 * VISIT * VISIT;
        firstCrown = at;
        return true;
    }

    static boolean carryingTarget(BlockState crown, ItemStack offhand, Iterable<ItemStack> pack) {
        var leaves = BuiltInRegistries.BLOCK.getKey(crown.getBlock());
        var log = BuiltInRegistries.ITEM.getValue(leaves.withPath(path -> path.replace("_leaves", "_log")));
        if (offhand.is(log)) return true;
        for (var stack : pack) if (stack.is(log)) return true;
        return false;
    }

    /** A chart mark changes only our bearing. Every step still needs a visible landing. */
    private Vec3 mappedDirection(EntityPlayerMPFake p, double limit, Survey.TimberHint hint) {
        if (mapped != null && !claims.permitted(p, mapped)) mapped = null;
        if (mapped == null && walks >= nextMapCheck && mapTrips < 3) {
            // Survey.timber just saw this exact leaf and verified it matches the requested species.
            boolean loaded = secondLook && hint != null && hint.namedCrown()
                    && carryingTarget(p.level().getBlockState(hint.pos()), p.getOffhandItem(), p.getInventory().getNonEquipmentItems());
            if (tryCrown(hint, p.position(), visited.getFirst(), loaded)) return null;
            nextMapCheck = walks + 3;
            mapped = claims.grove(p, net.minecraft.core.BlockPos.containing(visited.getFirst()), limit, empty);
            if (mapped != null) {
                mapTrips++;
                closest = Double.POSITIVE_INFINITY;
                stalled = 0;
                contour = null;
                sideSteps = 0;
                Olympus.LOG.info("event=charted_grove agent={} x={} z={} leaves={} logs={}",
                        p.getScoreboardName(), mapped.x(), mapped.z(), mapped.leaves(), mapped.logs());
            }
        }
        if (mapped == null) return null;
        var canopy = new Vec3(mapped.x() + .5, mapped.y(), mapped.z() + .5);
        var delta = canopy.subtract(p.position()).horizontal();
        double distance = delta.horizontalDistance();
        if (distance < 8) {
            mapped = null;
            return null;
        }
        if (distance + 1 < closest) {
            closest = distance;
            stalled = 0;
            contour = null;
        } else if (walks != lastMapWalk) {
            // A bluff can take several *sideways* walks to round. Keep the
            // first successful side instead of turning back toward the same
            // blocked approach. Grant extra walks only for real displacement.
            var moved = p.position().subtract(walkStart).horizontal();
            if (contour == null) {
                var across = new Vec3(-delta.z, 0, delta.x).normalize();
                double side = across.dot(moved);
                if (Math.abs(side) > 2) contour = side < 0 ? across.scale(-1) : across;
            }
            if (contour != null && moved.dot(contour) > 2 && sideSteps < 4) sideSteps++;
            else stalled++;
        }
        if (stalled >= 5) {
            // Count completed attempts, not probes or brief pauses for a look.
            claims.stalledGrove(p, mapped);
            Olympus.LOG.info("event=grove_stalled agent={} x={} z={} attempts={}",
                    p.getScoreboardName(), mapped.x(), mapped.z(), stalled);
            mapped = null;
            return null;
        }
        lastMapWalk = walks;
        reach = Math.max(reach, Math.min(limit, visited.getFirst().distanceTo(canopy) + 4));
        return delta.normalize();
    }

    /** A known grove on open ground needs no full turn of short, competing probes.
     * Verify a level landing now. The navigator still checks every tread and brakes
     * for obstacles, and a failed landing goes on the same visited list as a probe. */
    private Vec3 timberLeg(EntityPlayerMPFake player, NavigationTerrain terrain, double distance) {
        if (distance < 12) return null;
        var projected = player.position().add(direction.scale(Math.min(15, distance - 3)));
        var cell = new NavigationRoute.Cell(net.minecraft.util.Mth.floor(projected.x), net.minecraft.util.Mth.floor(projected.z));
        var surface = terrain.at(cell);
        if (!surface.usable() || Math.abs(surface.y() - player.getY()) > 0.1) return null;
        var point = new Vec3(cell.x() + 0.5, surface.y(), cell.z() + 0.5);
        if (point.distanceToSqr(visited.getFirst()) > reach * reach
                || visited.stream().anyMatch(p -> p.distanceToSqr(point) < 2.5 * 2.5)) return null;
        return point;
    }

    private void startWalk(EntityPlayerMPFake player) {
        navigator = new Navigator();
        if (prospect == null) navigator.surfaceTrip();
        walkStart = player.position();
        walks++;
        ticks = 0;
        probes = 0;
    }

    Skill.Outcome tick(EntityPlayerMPFake player, Survey survey) {
        if (swim != null) return swimToBank(player);
        if (corner != null) {
            var result = corner.tick(player);
            if (result != Skill.Outcome.RUNNING) {
                corner.stop(player);
                corner = null;
                Olympus.LOG.info("event=corner_descent agent={} result={} at={}", player.getScoreboardName(), result, player.blockPosition());
            }
            return result;
        }
        if (shore != null) {
            var result = shore.tick(player);
            if (result != Skill.Outcome.RUNNING) {
                shore.stop(player);
                shore = null;
                Olympus.LOG.info("event=shore_hop agent={} result={}", player.getScoreboardName(), result);
            }
            return result;
        }
        if (exit != null) {
            var result = exit.tick(player);
            if (result != Skill.Outcome.RUNNING) {
                Olympus.LOG.info("event=soil_exit agent={} result={} detail={}", player.getScoreboardName(), result, exit.detail());
                exit.stop(player);
                if (result == Skill.Outcome.SUCCESS) previousShelf = exit.start();
                exit = null;
            }
            return result;
        }
        if (clearing != null && clearing.active()) {
            var status = clearing.tick(player);
            if (status == Skill.Outcome.RUNNING) return status;
            clearing.stop(player);
            if (status == Skill.Outcome.SUCCESS && clearing.finishOpening(player, canopy)) return Skill.Outcome.RUNNING;
            if (status == Skill.Outcome.SUCCESS && canopy) {
                var step = clearing.landing(player, new NavigationTerrain(player, true).surfaceTrip());
                if (step != null) {
                    choice = new Vec3(step.cell().x() + 0.5, step.y(), step.cell().z() + 0.5);
                    shortStep = true;
                    startWalk(player);
                    return Skill.Outcome.RUNNING;
                }
            }
            return status == Skill.Outcome.SUCCESS ? status : Skill.Outcome.RUNNING;
        }
        if (navigator != null) {
            var result = navigator.tick(player, choice, shortStep ? 0.28 : 0.85);
            if (result == Navigator.Result.WALKING && ++ticks < 95) return Skill.Outcome.RUNNING;
            navigator.stop(player);
            navigator = null;
            if (result == Navigator.Result.UNSAFE && (player.isOnFire() || player.isInLiquid())) return Skill.Outcome.FAILED;
            visited.add(choice);
            crownLanding(walks, result);
            if (result == Navigator.Result.ARRIVED || player.position().distanceToSqr(walkStart) > 9) {
                return Skill.Outcome.SUCCESS;
            }
        }
        if (walks >= (reach > 20 ? 28 : 8)) return Skill.Outcome.FAILED;
        if (!player.onGround()) return Skill.Outcome.RUNNING;
        var ground = new NavigationTerrain(player, true);
        if (prospect == null) ground.surfaceTrip();
        // Ice supports a walk, never a shore jump, excavation or canopy step.
        var terrain = timber ? new NavigationTerrain(player, true).surfaceTrip().onFoot() : ground;
        if (probes == 0) {
            if (visited.isEmpty()) visited.add(player.position());
            if (!player.blockPosition().equals(checkedBank)) {
                checkedBank = player.blockPosition().immutable();
                shore = ShoreHop.find(player, ground);
                if (shore != null) return tick(player, survey);
            }
            canopy = terrain.leaves(new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ()));
            var hint = timber && !canopy ? survey.timber(player, claims,
                    pos -> rejected(pos) || visited.stream().anyMatch(v -> v.subtract(Vec3.atCenterOf(pos)).horizontalDistanceSqr() < VISIT * VISIT))
                    : null;
            var leaves = hint == null ? null : hint.pos();
            if (!timber && !canopy) {
                leaves = survey.nearestFoliage(player);
                if (leaves == null) leaves = survey.horizonTree();
            }
            boolean ranging = timber && (bearing != null || radius >= GroveChart.RANGE) && radius >= 16
                    && Math.floorMod(player.level().getOverworldClockTime(), 24000L) < 11000;
            // A miner below a surface grove has no evidence its trees are gone.
            underRock = timber && !canopy && !survey.directTrunk(leaves) && CaveAscent.rockAbove(player);
            if (timber && !canopy && !underRock) {
                if (surveyedAt != null && surveyedAt.equals(player.blockPosition()) && !survey.directTrunk(leaves))
                    empty.surveyed(mapped, surveyedAt.getX(), surveyedAt.getZ());
                claims.surveyedForWood(player);
                if (leaves != null && !survey.directTrunk(leaves) && claims.skipFoliage(player, leaves)) leaves = null;
            }
            surveyedAt = null;
            if (ranging && leaves != null) {
                // Extend a daytime wood survey only for a witnessed lead. Local
                // construction suppliers and night trips retain their explicit leash.
                double distance = visited.getFirst().distanceTo(Vec3.atCenterOf(leaves));
                reach = Math.max(reach, Math.min(Sight.VIEW, distance + 3));
            }
            var heading = bearing == null ? Vec3.directionFromRotation(0, Math.floorMod(player.getUUID().hashCode(), 360)) : bearing;
            if (timber && leaves == null && walks >= 7)
                heading = heading.yRot((float) Math.toRadians(108 * (walks / 7)));
            direction = leaves == null ? heading : Vec3.atCenterOf(leaves).subtract(player.position()).horizontal().normalize();
            double timberDistance = timber && leaves != null && survey.directTrunk(leaves)
                    ? Vec3.atCenterOf(leaves).subtract(player.position()).horizontalDistance() : 0;
            if (timberDistance > 0) contour = null;
            if (timberDistance > Sight.RANGE && !underRock && crossToTimber(player, Vec3.atCenterOf(leaves), false))
                return Skill.Outcome.RUNNING;
            // A grove on the surface can be straight ahead on the map and dozens of
            // blocks above a shaft. Find the way out before following that bearing.
            // Climbing away from a grove is not evidence that the tree is gone.
            if (!underRock && !canopy && timber && (ranging || supply || bearing != null && radius > 16)
                    && !survey.directTrunk(leaves)) {
                double limit = ranging ? GroveChart.RANGE : Math.min(radius, GroveChart.RANGE);
                var chart = mappedDirection(player, limit, leaves == null ? null : hint);
                if (chart != null) {
                    direction = chart;
                    timberDistance = Math.hypot(mapped.x() + .5 - player.getX(), mapped.z() + .5 - player.getZ());
                }
            }
            // Check only before a new directionless walk, after fresh, permitted sight and chart checks.
            if (recheck != null && !canopy && !underRock
                    && recheck.done(walks, leaves != null || timberDistance > 0, player.getInventory()::countItem))
                return Skill.Outcome.FAILED;
            best = Double.NEGATIVE_INFINITY;
            choice = null;
            shortStep = false;
            if (timber && !canopy && !underRock && timberDistance >= 12) {
                choice = timberLeg(player, terrain, timberDistance);
                if (choice != null) {
                    startWalk(player);
                    return Skill.Outcome.RUNNING;
                }
            }
        }
        int end = canopy ? 40 : 36;
        for (int i = 0; i < 3 && probes < end; i++, probes++) {
            int distance = switch (probes / 12) { case 0 -> 7; case 1 -> 5; case 2 -> 3; default -> 1; };
            var offset = Vec3.directionFromRotation(0, probes * (distance == 1 ? 90 : 30)).scale(distance);
            var cell = new NavigationRoute.Cell(player.getBlockX() + (int) Math.round(offset.x),
                    player.getBlockZ() + (int) Math.round(offset.z));
            var surface = terrain.at(cell);
            if (!surface.usable()) continue;
            var point = new Vec3(cell.x() + 0.5, surface.y(), cell.z() + 0.5);
            if (point.distanceToSqr(visited.getFirst()) > reach * reach) continue;
            double clearance = visited.stream().mapToDouble(point::distanceTo).min().orElse(0);
            double drop = player.getY() - surface.y();
            if (underRock && drop > 0.1) continue;
            if (drop > 1 && !surface.dropClear()) continue;
            if (clearance < (canopy ? 1.05 : 2.5)) continue;
            double preference = direction.dot(offset);
            if ((bearing != null || supply) && !canopy) {
                // Avoid contouring the same hill forever. Prefer a useful short advance to a long retreat.
                preference *= 3;
                preference += Math.min(2, drop) * 0.4;
            }
            if (mapped != null && contour != null && !canopy && !underRock)
                preference += contour.dot(offset) * 1.25;
            if (this.survey != null) {
                if (!canopy && terrain.leaves(cell)) continue;
                preference = Clearing.score(cell, surface, this.survey) + preference * 0.15;
            }
            double score = preference + Math.min(clearance, 7) - drop * 0.65;
            if (prospect != null) score -= prospect.penalty(cell.x(), cell.z());
            // A spawn on a crown can hide every trunk. Prefer observable steps toward the ground.
            if (canopy) {
                score += drop * 12;
                if (!terrain.leaves(cell)) score += 10;
                if (distance == 1 && drop > 0) score += 8;
            }
            if (score > best) {
                best = score;
                choice = point;
            }
        }
        if (probes == end) {
            if (timber && clearing != null && clearing.openSide(player, ground)) {
                probes = 0;
                return Skill.Outcome.RUNNING;
            }
            if (canopy && clearing != null && (choice == null || choice.y >= player.getY())
                    && clearing.begin(player, ground, direction)) {
                probes = 0;
                return Skill.Outcome.RUNNING;
            }
            // On a terraced hillside a level, sideways walk can score well
            // even though the only forward landing in sight is one step up.
            boolean across = timber && !canopy && (bearing != null || supply || mapped != null)
                    && choice != null && direction.dot(choice.subtract(player.position())) < 1.5;
            if ((choice == null || across || underRock) && (claims != null || this.survey != null) && (!canopy || timber)) {
                // A steep bank or a narrow grove may hide every point three blocks away.
                // Try a real adjacent tread before changing the terrain.
                var here = terrain.at(new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ()));
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var next = player.blockPosition().relative(side);
                    var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
                    if (!surface.reachableFrom(here, surface.y()) || surface.y() < here.y() - (timber ? 1 : 0)) continue;
                    var point = new Vec3(next.getX() + 0.5, surface.y(), next.getZ() + 0.5);
                    if (point.distanceToSqr(visited.getFirst()) > reach * reach
                            || visited.stream().anyMatch(p -> p.distanceToSqr(point) < 0.5)) continue;
                    double advance = direction.dot(side.getUnitVec3());
                    if (underRock ? surface.y() < here.y() - 0.1 : across && advance < 0.6) continue;
                    double score = across ? 12 + advance : bearing == null && !supply ? advance + (surface.y() - here.y()) * 3
                            : advance * 4 - Math.abs(surface.y() - here.y());
                    if (underRock && surface.y() > here.y() + 0.4) score = 40 + advance;
                    if (score > best) {
                        best = score;
                        choice = point;
                        shortStep = true;
                    }
                }
            }
            // Seeing a landing beyond the edge does not make it reachable. After
            // a failed walk, check for a single safe dirt tread even when another
            // distant landing is visible. SoilExit still checks nearby exits.
            if (timber && !canopy && !underRock && (choice == null || walks > 0 && walkStart.distanceToSqr(player.position()) < 1)
                    && banks < 2 && (exit = SoilExit.find(player, claims, ground, previousShelf)) != null) {
                probes = 0;
                banks++;
                return Skill.Outcome.RUNNING;
            }
            if (choice == null && timber && !canopy && !underRock && (corner = CornerDescent.find(player, ground)) != null) {
                probes = 0;
                return Skill.Outcome.RUNNING;
            }
            if (choice == null) return Skill.Outcome.FAILED;
            startWalk(player);
        }
        return Skill.Outcome.RUNNING;
    }

    void stop(EntityPlayerMPFake player) {
        if (swim != null) {
            swim.stop(player);
            swim = null;
        }
        if (corner != null) corner.stop(player);
        if (shore != null) shore.stop(player);
        if (exit != null) exit.stop(player);
        if (navigator != null) navigator.stop(player);
        if (clearing != null) clearing.stop(player);
    }
}
