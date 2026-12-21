package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Fetch blaze rods: wear gold, ready the shield, cross a lit portal, find a fortress by sight, fight blazes at
 * their spawner and bring the rods home along the recorded trail. Every step keeps a cell from seen lava.
 * At low health, or with the rods in hand, the agent walks its own trail back to the portal it came through.
 */
final class BlazeRods implements Skill {
    private enum Stage { GEAR, OUTBOUND, SEARCH, APPROACH, FIGHT, HOMEWARD, INBOUND, DONE }

    private static final int[] PITCHES = {-30, -15, -6, -2, 3, 10, 22};
    private static final int LIMIT = 20 * 60 * 20;
    /** Rods are looked for this far around the agent: a standoff sits about twelve blocks short of the spawner. */
    private static final double FETCH = 26;

    private final Tasks tasks;
    private final int wanted;
    private final NetherWalk walk = new NetherWalk();
    private final NetherFight fight = new NetherFight();
    private final Set<BlockPos> refused = new HashSet<>();
    private Stage stage = Stage.GEAR;
    private Skill child;
    private final Agent agent;
    private BlockPos arrival, fortress, spawner, explore, nest;
    private Vec3 standoff;
    private List<BlockPos> route;
    private ItemEntity fetching;
    private Vec3 pickup, pickupFor;
    private int arrivedTicks;
    private int start = -1, ticks, stageTicks, sweep, legs, quiet, fetchTicks, trailIndex;
    private boolean equipped, wore, returning, shielded;
    private float lowest = Float.MAX_VALUE;
    private String reason;
    private String detail = "readying gear for the Nether";

    BlazeRods(Tasks tasks, int wanted) { this(tasks, wanted, null); }

    /** With an agent, a missing portal is walked to or built first instead of ending the job. */
    BlazeRods(Tasks tasks, int wanted, Agent agent) {
        this.tasks = tasks;
        this.agent = agent;
        this.wanted = NetherRules.rods(wanted);
    }

    @Override public String skillName() { return "blaze_rods"; }

    @Override public int step() {
        return switch (stage) {
            case GEAR -> 0;
            case OUTBOUND -> 1;
            case SEARCH, APPROACH -> 2;
            case FIGHT -> 3;
            case HOMEWARD, INBOUND, DONE -> 4;
        };
    }

    /** The portal trip inside this job has carried the agent across. */
    @Override public boolean crossed(EntityPlayerMPFake p) { return child != null && child.crossed(p); }

    private int rods(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.BLAZE_ROD) - start; }

    private boolean nether(EntityPlayerMPFake p) { return p.level().dimension() == Level.NETHER; }

    /** The best carried shield's remaining durability, from 0 to 1, or -1 with none. */
    private static double shield(EntityPlayerMPFake p) {
        double best = -1;
        var inventory = p.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.is(Items.SHIELD)) continue;
            best = Math.max(best, stack.isDamageableItem()
                    ? (stack.getMaxDamage() - stack.getDamageValue()) / (double) stack.getMaxDamage() : 1);
        }
        return best;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (start < 0) start = p.getInventory().countItem(Items.BLAZE_ROD);
        ++stageTicks;
        // Reaching the Nether has its own limits. This clock is for the hunt.
        if (stage == Stage.OUTBOUND) ticks = 0;
        if (++ticks > LIMIT && stage != Stage.HOMEWARD && stage != Stage.INBOUND && stage != Stage.DONE)
            return home(p, "ran out of time");
        if (nether(p)) lowest = Math.min(lowest, p.getHealth());
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return Outcome.RUNNING;
            var done = child;
            child = null;
            done.stop(p);
            return finished(p, done, result);
        }
        // Low health turns the agent around anywhere in the Nether.
        if (nether(p) && stage.ordinal() >= Stage.SEARCH.ordinal() && stage.ordinal() < Stage.HOMEWARD.ordinal()) {
            if (p.getHealth() <= NetherRules.RETURN_HEALTH) return home(p, "came home hurt");
            if (shielded && shield(p) < 0.25) return home(p, "came home with a worn shield");
        }
        if (nether(p) && ticks % 400 == 0)
            Olympus.LOG.info("event=blaze_rods stage=status agent={} at={} rods={} health={} arrows={} shield={} shots={} strikes={} blocks={}",
                    p.getScoreboardName(), p.blockPosition().toShortString(), rods(p), p.getHealth(),
                    p.getInventory().countItem(Items.ARROW), Math.round(shield(p) * 100), fight.shots(), fight.strikes(), fight.blocks());
        return switch (stage) {
            case GEAR -> gear(p);
            case OUTBOUND -> {
                child = agent == null ? new PortalTrip(tasks, true) : new NetherJourney(tasks, agent, true);
                detail = "walking through the portal";
                yield Outcome.RUNNING;
            }
            case SEARCH -> search(p);
            case APPROACH -> approach(p);
            case FIGHT -> fight(p);
            case HOMEWARD -> homeward(p);
            case INBOUND -> {
                // Hurt or burning, the agent still crosses: waiting by the portal under fire is worse.
                child = new PortalTrip(tasks, false).escape();
                detail = "stepping back through the portal";
                yield Outcome.RUNNING;
            }
            case DONE -> done(p);
        };
    }

    private Outcome finished(EntityPlayerMPFake p, Skill done, Outcome result) {
        if (done instanceof Equipment) return Outcome.RUNNING;
        if (stage == Stage.OUTBOUND) {
            if (result == Outcome.FAILED) return fail(done.detail());
            arrival = p.blockPosition().immutable();
            walk.mark(p);
            Olympus.LOG.info("event=blaze_rods stage=arrived agent={} at={}", p.getScoreboardName(), arrival.toShortString());
            to(Stage.SEARCH);
            return Outcome.RUNNING;
        }
        if (stage == Stage.INBOUND) {
            if (result == Outcome.FAILED) return fail("rods " + rods(p) + "/" + wanted + ", but " + done.detail());
            to(Stage.DONE);
            return Outcome.RUNNING;
        }
        return Outcome.RUNNING;
    }

    private void to(Stage next) {
        stage = next;
        stageTicks = 0;
        sweep = 0;
    }

    // ---- Gear ----

    private Outcome gear(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        if (NetherFight.weapon(p) < 0 && p.getInventory().countItem(Items.BOW) == 0)
            return fail("need a sword or a bow to fight blazes");
        if (!equipped) {
            equipped = true;
            if (Equipment.ready(p)) {
                child = new Equipment();
                return Outcome.RUNNING;
            }
        }
        if (!wore) {
            wore = true;
            if (NetherSafety.carriesGold(p) && !NetherSafety.wearGold(p)) return fail("could not put on gold armor");
        }
        shielded = shield(p) >= 0;
        if (!Equipment.guardHand(p)) Olympus.LOG.info("event=blaze_rods stage=gear agent={} shield=false", p.getScoreboardName());
        Olympus.LOG.info("event=blaze_rods stage=gear agent={} gold={} shield={} rods={} wanted={}", p.getScoreboardName(),
                NetherSafety.gold(p), p.getOffhandItem().is(Items.SHIELD), rods(p), wanted);
        if (nether(p)) {
            arrival = p.blockPosition().immutable();
            walk.mark(p);
            to(Stage.SEARCH);
        } else to(Stage.OUTBOUND);
        return Outcome.RUNNING;
    }

    // ---- Finding the fortress ----

    private static boolean fortressBlock(BlockState state) {
        return state.is(Blocks.NETHER_BRICKS) || state.is(Blocks.NETHER_BRICK_FENCE) || state.is(Blocks.NETHER_BRICK_STAIRS)
                || state.is(Blocks.NETHER_BRICK_SLAB) || state.is(Blocks.NETHER_BRICK_WALL)
                || state.is(Blocks.CRACKED_NETHER_BRICKS) || state.is(Blocks.CHISELED_NETHER_BRICKS);
    }

    /** One bounded slice of a full look around: rays to the horizon, blocks only, lava and walls block the view. */
    private boolean look(EntityPlayerMPFake p, int yawStep, int perTick) {
        int rays = 360 / yawStep * PITCHES.length;
        if (sweep >= rays) sweep = 0;
        var eye = p.getEyePosition();
        for (int i = 0; i < perTick && sweep < rays; i++, sweep++) {
            float yaw = (sweep / PITCHES.length) * yawStep;
            float pitch = PITCHES[sweep % PITCHES.length];
            // Full view range: a ray past loaded terrain is shortened, and only a real hit counts.
            var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(64)), Sight.VIEW, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos().immutable();
            if (!Protection.permits(p, pos)) continue;
            var state = p.level().getBlockState(pos);
            if (state.is(Blocks.SPAWNER)) {
                if (spawner == null) standoff = null;
                spawner = pos;
                fortress = pos;
            } else if (fortressBlock(state) && (fortress == null || spawner == null
                    && pos.distSqr(p.blockPosition()) < fortress.distSqr(p.blockPosition()))) fortress = pos;
        }
        // Blazes in sight mean a spawner or a fortress is near.
        if (nest == null || fortress == null) for (var mob : NetherFight.hostiles(p, 40)) {
            if (!(mob instanceof Blaze)) continue;
            if (fortress == null) fortress = mob.blockPosition();
            if (nest == null && spawner == null) nest = mob.blockPosition();
        }
        return sweep >= rays;
    }

    /** Fight what is in sight. True while the fight holds the controls; the job's status shows the fight. */
    private boolean engaged(EntityPlayerMPFake p, boolean leaving) {
        if (!fight.tick(p, leaving)) return false;
        walk.stop(p);
        detail = fight.detail() + " (" + rods(p) + "/" + wanted + " rods)";
        return true;
    }

    private Outcome search(EntityPlayerMPFake p) {
        boolean engaged = engaged(p, false);
        // The eyes keep looking during a fight: blocks are read by rays, not by turning the head.
        boolean swept = look(p, 10, 14);
        if (fortress != null) {
            Olympus.LOG.info("event=blaze_rods stage=fortress agent={} seen={} spawner={}", p.getScoreboardName(),
                    fortress.toShortString(), spawner != null);
            walk.stop(p);
            explore = null;
            to(Stage.APPROACH);
            return Outcome.RUNNING;
        }
        if (engaged) return Outcome.RUNNING;
        detail = "looking for a fortress";
        if (explore != null) {
            var result = walk.toward(p, Vec3.atBottomCenterOf(explore), 1.5);
            if (result == NetherWalk.Result.WALKING) return Outcome.RUNNING;
            if (result == NetherWalk.Result.BLOCKED) refused.add(explore);
            explore = null;
            sweep = 0;
            return Outcome.RUNNING;
        }
        if (!p.onGround() || !swept) return Outcome.RUNNING;
        if (++legs > 14 || arrival != null && p.blockPosition().distSqr(arrival) > 140 * 140)
            return home(p, "found no fortress in sight");
        explore = frontier(p);
        if (explore == null) return home(p, "found no open way to explore");
        sweep = 0;
        return Outcome.RUNNING;
    }

    /** The open bearing with the longest seen floor, away from the portal, where the walk has not been refused. */
    private BlockPos frontier(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        BlockPos best = null;
        double score = -1;
        for (int yaw = 0; yaw < 360; yaw += 15) {
            var direction = Vec3.directionFromRotation(0, yaw);
            for (int reach = 20; reach >= 6; reach -= 2) {
                var cell = BlockPos.containing(p.position().add(direction.scale(reach)));
                var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 3) continue;
                var goal = BlockPos.containing(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
                if (refused.stream().anyMatch(r -> r.distSqr(goal) < 25)) continue;
                double s = reach + (arrival == null ? 0 : Math.sqrt(goal.distSqr(arrival)) * 0.5);
                if (s > score) {
                    score = s;
                    best = goal;
                }
                break;
            }
        }
        return best;
    }

    /**
     * A seen, lava-safe floor cell about twelve blocks from the spawner, or from where blazes were first seen, on
     * the agent's side: inside the spawner's sixteen-block wake range, but far enough that blaze fireballs scatter
     * and new blazes appear at bow range. Nether brick is preferred, where a missed fireball's fire burns out.
     */
    private Vec3 standoff(EntityPlayerMPFake p) {
        var center = spawner != null ? spawner : nest;
        if (center == null) return null;
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        double bearing = Math.atan2(p.getZ() - center.getZ() - 0.5, p.getX() - center.getX() - 0.5);
        Vec3 fallback = null;
        for (int distance : new int[]{12, 11, 13, 10, 9, 8})
            for (int turn : new int[]{0, 15, -15, 30, -30, 50, -50, 75, -75}) {
                double angle = bearing + Math.toRadians(turn);
                int x = (int) Math.floor(center.getX() + 0.5 + Math.cos(angle) * distance);
                int z = (int) Math.floor(center.getZ() + 0.5 + Math.sin(angle) * distance);
                var floor = terrain.at(new NavigationRoute.Cell(x, z));
                double level = spawner != null ? spawner.getY() : p.getY();
                if (!floor.usable() || Math.abs(floor.y() - level) > (spawner != null ? 2.01 : 3.01)) continue;
                var cell = new BlockPos(x, (int) Math.floor(floor.y()), z);
                if (refused.stream().anyMatch(r -> r.distManhattan(cell) <= 1)) continue;
                var point = new Vec3(x + 0.5, floor.y(), z + 0.5);
                // The floor's top was seen by the terrain rays; netherrack keeps any fire lit on it.
                if (!p.level().getBlockState(cell.below()).is(Blocks.NETHERRACK)) return point;
                if (fallback == null) fallback = point;
            }
        return fallback;
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if (engaged(p, false)) {
            // Close enough for the spawner: hold here. Otherwise fight and then keep walking.
            if (spawner == null || spawner.distToCenterSqr(p.position()) < 14 * 14) to(Stage.FIGHT);
            return Outcome.RUNNING;
        }
        if (stageTicks % 60 == 1) sweep = 0;
        look(p, 5, 6);
        var goal = spawner != null ? spawner : fortress;
        if (standoff == null) standoff = standoff(p);
        var target = standoff != null ? standoff : new Vec3(goal.getX() + 0.5, p.getY(), goal.getZ() + 0.5);
        double radius = standoff != null ? 0.8 : spawner != null ? 8.5 : 9.5;
        double distance = Math.sqrt(goal.distToCenterSqr(p.position()));
        detail = "walking to the fortress";
        var result = walk.toward(p, target, radius);
        if (result == NetherWalk.Result.ARRIVED || standoff == null && distance <= (spawner != null ? 9 : 10)) {
            walk.stop(p);
            Olympus.LOG.info("event=blaze_rods stage=standoff agent={} at={} distance={}", p.getScoreboardName(),
                    p.blockPosition().toShortString(), Math.round(distance));
            to(Stage.FIGHT);
            return Outcome.RUNNING;
        }
        if (result == NetherWalk.Result.BLOCKED) {
            if (standoff != null) {
                refused.add(BlockPos.containing(standoff));
                standoff = null;
                if (++legs < 30) return Outcome.RUNNING;
            }
            if (distance <= 16) {
                to(Stage.FIGHT);
                return Outcome.RUNNING;
            }
            return home(p, "found no safe way to the fortress");
        }
        return Outcome.RUNNING;
    }

    // ---- Fighting and collecting ----

    private Outcome fight(EntityPlayerMPFake p) {
        if (rods(p) >= wanted && fetching == null) return home(p, null);
        if (engaged(p, false)) {
            fetching = null;
            quiet = 0;
            return Outcome.RUNNING;
        }
        var fetched = fetch(p, Items.BLAZE_ROD);
        if (fetched != null) return fetched;
        if (stageTicks > 20 * 60 * 12) return home(p, "the spawner went quiet");
        look(p, 5, 8);
        // Between fights, back to the standoff: the spawner wakes for a player within sixteen blocks,
        // and new blazes should appear at bow range, not beside the agent.
        if (standoff == null) standoff = standoff(p);
        if (standoff != null && (returning || standoff.distanceToSqr(p.position()) > 3 * 3)) {
            detail = "walking back to the standoff (" + rods(p) + "/" + wanted + " rods)";
            var result = walk.toward(p, standoff, 1.0);
            returning = result == NetherWalk.Result.WALKING;
            if (result == NetherWalk.Result.BLOCKED) {
                refused.add(BlockPos.containing(standoff));
                standoff = null;
                var center = spawner != null ? spawner : nest;
                if (center != null && center.distToCenterSqr(p.position()) > 15 * 15 && ++legs > 30)
                    return home(p, "found no safe way back to the spawner");
            }
            return Outcome.RUNNING;
        }
        // Without a seen spawner, edge closer to the fortress so a hidden spawner can wake.
        if (++quiet > 600 && spawner == null && fortress != null && fortress.distToCenterSqr(p.position()) > 36) {
            detail = "moving closer to the fortress";
            var result = walk.toward(p, Vec3.atBottomCenterOf(fortress).add(0, 1, 0), 5);
            if (result != NetherWalk.Result.WALKING) quiet = 0;
            return Outcome.RUNNING;
        }
        detail = "waiting for blazes (" + rods(p) + "/" + wanted + " rods)";
        return Outcome.RUNNING;
    }

    /**
     * Walk to a seen rod and let vanilla pickup take it. Arrows knock blazes back, so rods often land against
     * the far fence: the agent stands on the nearest seen safe floor cell within pickup reach of the rod.
     */
    private Outcome fetch(EntityPlayerMPFake p, Item item) {
        if (fetching == null) {
            var drops = p.level().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(FETCH, 6, FETCH),
                    drop -> drop.isAlive() && drop.getItem().is(item) && !refused.contains(drop.blockPosition())
                            && visible(p, drop.position().add(0, 0.15, 0)));
            if (drops.isEmpty()) return null;
            drops.sort(Comparator.comparingDouble(drop -> drop.distanceToSqr(p)));
            fetching = drops.getFirst();
            fetchTicks = 0;
            pickup = null;
        }
        if (!fetching.isAlive()) {
            fetching = null;
            walk.stop(p);
            return Outcome.RUNNING;
        }
        detail = "picking up a blaze rod (" + rods(p) + "/" + wanted + ")";
        if (pickup == null || fetching.position().distanceToSqr(pickupFor) > 0.25) {
            pickupFor = fetching.position();
            pickup = pickupStance(p, pickupFor);
        }
        var result = pickup == null ? NetherWalk.Result.BLOCKED : walk.toward(p, pickup, 0.35);
        // Standing at the stance, vanilla pickup takes the rod within a few ticks or never.
        if (result == NetherWalk.Result.ARRIVED && ++arrivedTicks > 40) result = NetherWalk.Result.BLOCKED;
        if (result != NetherWalk.Result.ARRIVED) arrivedTicks = 0;
        if (++fetchTicks > 400 || result == NetherWalk.Result.BLOCKED) {
            refused.add(fetching.blockPosition());
            fetching = null;
            walk.stop(p);
        }
        return Outcome.RUNNING;
    }

    /** The rod's own cell, or the seen safe floor cell beside it whose centre is nearest the rod and in pickup reach. */
    private static Vec3 pickupStance(EntityPlayerMPFake p, Vec3 drop) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        int x = (int) Math.floor(drop.x), z = (int) Math.floor(drop.z);
        Vec3 best = null;
        double nearest = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var floor = terrain.at(new NavigationRoute.Cell(x + dx, z + dz));
            if (!floor.usable() || Math.abs(floor.y() - drop.y) > 1.01) continue;
            var stance = new Vec3(x + dx + 0.5, floor.y(), z + dz + 0.5);
            // Vanilla pickup reaches one block past the body on each side.
            if (Math.abs(stance.x - drop.x) > 1.2 || Math.abs(stance.z - drop.z) > 1.2) continue;
            double d = stance.distanceToSqr(drop);
            if (d < nearest) {
                nearest = d;
                best = stance;
            }
        }
        return best;
    }

    private static boolean visible(EntityPlayerMPFake p, Vec3 point) {
        var hit = Sight.ray(p, point, (int) FETCH + 8, ClipContext.Fluid.ANY);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    // ---- Going home ----

    private Outcome home(EntityPlayerMPFake p, String why) {
        reason = why;
        fight.stand(p);
        walk.stop(p);
        if (!nether(p)) {
            to(Stage.DONE);
            return Outcome.RUNNING;
        }
        route = new ArrayList<>(walk.trail());
        java.util.Collections.reverse(route);
        if (arrival != null) route.add(arrival);
        trailIndex = 0;
        Olympus.LOG.info("event=blaze_rods stage=homeward agent={} rods={} wanted={} health={} reason={} trail={}",
                p.getScoreboardName(), rods(p), wanted, p.getHealth(), why == null ? "done" : why, route.size());
        to(Stage.HOMEWARD);
        return Outcome.RUNNING;
    }

    private Outcome homeward(EntityPlayerMPFake p) {
        // Leaving: block what is coming, but do not stop to shoot or strike.
        if (engaged(p, true)) return Outcome.RUNNING;
        // Rods lying in reach on the way are still worth a short detour while healthy.
        if (p.getHealth() > NetherRules.RETURN_HEALTH && rods(p) < wanted && fetching != null) {
            var fetched = fetch(p, Items.BLAZE_ROD);
            if (fetched != null) return fetched;
        }
        while (trailIndex < route.size() && route.get(trailIndex).distToCenterSqr(p.position()) < 2.5 * 2.5) trailIndex++;
        if (trailIndex >= route.size()) {
            walk.stop(p);
            to(Stage.INBOUND);
            return Outcome.RUNNING;
        }
        detail = "walking the trail home (" + rods(p) + "/" + wanted + " rods)";
        var next = route.get(trailIndex);
        var result = walk.toward(p, Vec3.atBottomCenterOf(next), trailIndex == route.size() - 1 ? 0.6 : 1.6);
        if (result == NetherWalk.Result.ARRIVED) trailIndex++;
        else if (result == NetherWalk.Result.BLOCKED) {
            if (++legs > 40) return fail("lost the trail home with " + rods(p) + " rods");
            trailIndex++;
        }
        return Outcome.RUNNING;
    }

    private Outcome done(EntityPlayerMPFake p) {
        int got = rods(p);
        Olympus.LOG.info("event=blaze_rods stage=home agent={} rods={} wanted={} lowest_health={} shots={} strikes={} shields={}",
                p.getScoreboardName(), got, wanted, lowest == Float.MAX_VALUE ? p.getHealth() : lowest,
                fight.shots(), fight.strikes(), fight.blocks());
        if (got >= wanted) {
            detail = "brought home " + got + " blaze rods";
            return Outcome.SUCCESS;
        }
        return fail((reason == null ? "came home" : reason) + " with " + got + " of " + wanted + " blaze rods");
    }

    private Outcome fail(String why) {
        detail = why;
        return Outcome.FAILED;
    }

    @Override public String detail() {
        return stage == Stage.OUTBOUND && child instanceof NetherJourney ? "on the way: " + child.detail() : detail;
    }

    /** A meal or another reflex may pause the job anywhere: the fight and the walk resume from where it stands. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        fight.stand(p);
        walk.stop(p);
        fetching = null;
        return true;
    }

    @Override public boolean canResumeAway() { return !(child instanceof NetherJourney journey) || journey.canResumeAway(); }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        fight.stand(p);
        walk.stop(p);
    }
}
