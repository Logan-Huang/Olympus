package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gather a mixed load in the Nether the way a person with a good pickaxe does: look around, remember every wanted face in
 * view, empty each patch before the next, walk over open ground and dig a short passage through plain rock where the ground
 * does not lead there. Nothing is ever a reason to go anywhere unless an eye ray has met it.
 */
final class NetherHarvest implements Skill {
    /** Rays of one look all round, a row of pitches for every turn of the head, and how many of them in a tick. */
    private static final int[] PITCH = {-50, -34, -22, -13, -6, 0, 6, 13, 22, 36, 55};
    private static final int TURN = 3, RAYS = 360 / TURN * PITCH.length, PER_TICK = 72, FAR = 56;
    /** A look at what is within arm's reach. */
    private static final int[] NEAR = {-70, -48, -30, -14, 0, 14, 30, 48, 68};
    private static final int NEAR_TURN = 15;
    private static final double REACH = 4.3;
    private static final int MEMORY = 768, REFUSED = 2048;
    /** Walks without a find, and how far from the portal they may lead. */
    private static final int LEGS = 24;
    static final int RADIUS = 140;
    /** Steps of one passage toward something seen, and of one dug on the chance of meeting a vein. The budget of ticks ends most trips first. */
    private static final int DIG = 26, BLIND = 40, BLINDS = 48;
    /** Walks over open ground without a vein before a gallery is the better way, and walks to a rock face to begin one at. */
    private static final int DRY = 3, MOUTHS = 16;
    /** Faces in view that could not be got at, one after the other, before only what is near is worth another try. */
    private static final int VAIN = 3, NEARBY = 14, BESIDE = 8;
    /** Lava lakes lie below the first height, and closed caves under the roof above the second. */
    private static final int LAKES = 36, ROOF = 80;
    /** Pieces of a load that are worth a gallery. */
    private static final int BULK = 16;
    private static final EntityTypeTest<net.minecraft.world.entity.Entity, ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);

    private final Claims claims;
    private final NetherWalk walk;
    private final Map<NetherMaterial, Integer> wanted;
    private final Map<NetherMaterial, Integer> start = new EnumMap<>(NetherMaterial.class);
    /** What the pack should hold once everything already cut has been picked up. Forgotten when nothing is left to pick up. */
    private final Map<NetherMaterial, Integer> expected = new EnumMap<>(NetherMaterial.class);
    private final int budget;
    private final boolean bulk;
    private final NetherGuard guard = new NetherGuard();
    /** Somebody may live over there. Their walls are no find. */
    private final Handiwork others = new Handiwork();
    private final OwnSteps<BlockPos> steps = new OwnSteps<>();

    private final LinkedHashMap<BlockPos, NetherMaterial> seen = new LinkedHashMap<>();
    private final Set<BlockPos> refused = new HashSet<>();
    private final ArrayDeque<BlockPos> close = new ArrayDeque<>();
    private final List<BlockPos> stands = new ArrayList<>();
    /** Places an earlier traveller told of, nearest first. */
    private final ArrayDeque<BlockPos> hints = new ArrayDeque<>();
    private final Map<Integer, Integer> missed = new HashMap<>();

    private BlockPos home, target, scout, near;
    private Excavate cut;
    private NetherMaterial cutting;
    private NetherStep step;
    private DriftGoal drift;
    private ItemEntity drop;
    private Vec3 stance;
    private Vec3 progressAt;
    private double closest;
    private int ticks, rays, legs, blinds, turn, sinceProgress, dropTicks, broken, shed, dry, vain, mouths;
    private boolean looked, done, hinted, bare, mouth;
    private String detail = "looking around in the Nether";

    /** A passage under way: to a seen face, to a dropped load, or straight ahead when the goal is null. */
    private static final class DriftGoal {
        final BlockPos to;
        final Direction ahead;
        final int most;
        final boolean ore;
        /** Steps straight ahead that lead down before the gallery goes level. */
        int sink;
        int made, refusals, balks;
        DriftGoal(BlockPos to, Direction ahead, int most, boolean ore) { this.to = to; this.ahead = ahead; this.most = most; this.ore = ore; }
    }

    /** @param budget ticks after which the traveller goes home with what there is */
    NetherHarvest(Claims claims, NetherWalk walk, EntityPlayerMPFake p, Map<NetherMaterial, Integer> wanted, int budget) {
        this.claims = claims;
        this.walk = walk;
        this.wanted = new EnumMap<>(wanted);
        this.budget = budget;
        bulk = wanted.values().stream().mapToInt(Integer::intValue).sum() >= BULK;
        home = p.blockPosition().immutable();
        for (var material : wanted.keySet()) start.put(material, p.getInventory().countItem(material.drop));
    }

    NetherHarvest hinted(List<BlockPos> places) {
        hints.addAll(places);
        return this;
    }

    int gathered(EntityPlayerMPFake p, NetherMaterial material) {
        return Math.max(0, p.getInventory().countItem(material.drop) - start.getOrDefault(material, 0));
    }

    private int missing(EntityPlayerMPFake p, NetherMaterial material) {
        return Math.max(0, wanted.getOrDefault(material, 0) - Math.max(expected.getOrDefault(material, 0), gathered(p, material)));
    }

    private boolean met(EntityPlayerMPFake p) { return wanted.entrySet().stream().allMatch(e -> gathered(p, e.getKey()) >= e.getValue()); }

    /** Every cell stood on since the portal, without the loops, from here back to it. */
    List<BlockPos> back() { return steps.back(); }

    /** Faces seen and not cut, for whoever comes next. */
    Map<BlockPos, NetherMaterial> left() {
        seen.keySet().removeIf(others::keeps);
        return seen;
    }

    /** SUCCESS means that nothing more is to be done here, whatever is in the pack. {@link #detail} says why. */
    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        others.look(p);
        if (p.onGround()) {
            // Hanging over an edge the body is in a column without a floor. Nobody can walk back through that one.
            var here = p.blockPosition();
            if (!p.level().getBlockState(here.below()).getCollisionShape(p.level(), here.below()).isEmpty()) steps.mark(here.immutable());
            walk.mark(p);
        }
        if (guard.tick(p, () -> letGo(p))) {
            detail = guard.detail();
            return Outcome.RUNNING;
        }
        if (cut != null) return cutting(p);
        if (step != null) return stepping(p);
        if (done) return Outcome.SUCCESS;
        if (met(p)) return end("the load is complete");
        if (ticks > budget) return end("out of time");
        if (free(p) < 2 && shed(p)) return Outcome.RUNNING;
        if (free(p) < 1) return end("the pack is full");
        if (!p.onGround()) return Outcome.RUNNING;
        if (drop != null) return fetch(p);
        if (reach(p) || pickup(p)) return Outcome.RUNNING;
        if (!expected.isEmpty()) {
            // Whatever was cut and is not in the pack by now fell where nobody can follow.
            expected.clear();
            return Outcome.RUNNING;
        }
        if (drift != null) return drift(p);
        if (target != null) return approach(p);
        if (scout != null) return scouting(p);
        if (!looked) return look(p);
        if (choose(p) || dry >= DRY && blind(p) || scout(p) || blind(p)) return Outcome.RUNNING;
        if (!diggable(p)) return end("the pickaxes are worn out");
        bare = true;
        return end("nothing more to be found on a safe way");
    }

    private static int free(EntityPlayerMPFake p) {
        int free = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
        return free;
    }

    private Outcome end(String why) {
        done = true;
        detail = why;
        return Outcome.SUCCESS;
    }

    /** Nothing half done stays in the hands when a fight begins. */
    private boolean letGo(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        if (step != null) step.stop(p);
        cut = null;
        step = null;
        walk.stop(p);
        return true;
    }

    // ---- Cutting what is within reach ----

    private Outcome cutting(EntityPlayerMPFake p) {
        detail = cut.detail();
        // A door has come into view behind the first block.
        if (others.keeps(cut.target())) {
            refuse(cut.target());
            cut.stop(p);
            cut = null;
            return Outcome.RUNNING;
        }
        var result = cut.tick(p);
        if (result == Outcome.RUNNING) return result;
        var at = cut.target();
        cut.stop(p);
        cut = null;
        seen.remove(at);
        if (result == Outcome.FAILED) {
            refuse(at);
            return Outcome.RUNNING;
        }
        broken++;
        sinceProgress = 0;
        vain = 0;
        if (cutting == NetherMaterial.QUARTZ || cutting == NetherMaterial.GOLD) dry = 0;
        expected.merge(cutting, Math.max(expected.getOrDefault(cutting, 0), gathered(p, cutting)) + cutting.least(), (a, b) -> b);
        // Lava behind it runs seven blocks far here. The hole is shut again before it starts.
        if (LavaWatch.exposed(p, at) != null) {
            var stone = FacePlace.against(p, at);
            if (stone != null) for (int i = 0; i < 4 && stone.tick(p) == Outcome.RUNNING; i++);
            refuse(at);
            for (var side : Direction.values()) refuse(at.relative(side));
        }
        for (var side : Direction.values()) if (close.size() < 96) close.add(at.relative(side));
        return Outcome.RUNNING;
    }

    /** Cut the nearest wanted face that can be seen and touched from here. */
    private boolean reach(EntityPlayerMPFake p) {
        var here = p.blockPosition();
        if (!here.equals(near)) {
            near = here.immutable();
            glance(p);
        }
        // What the last cuts laid bare, six rays each.
        for (int i = 0; i < 24 && !close.isEmpty(); i++) {
            var pos = close.poll();
            var material = visible(p, pos);
            if (material != null) remember(pos, material);
        }
        var eye = p.getEyePosition();
        BlockPos best = null;
        double nearest = REACH * REACH;
        int looks = 0;
        for (var e : seen.entrySet()) {
            var pos = e.getKey();
            double d = pos.distToCenterSqr(eye);
            if (d >= nearest || missing(p, e.getValue()) == 0 || !takeable(p, pos, e.getValue())) continue;
            if (++looks > 40) break;
            if (visible(p, pos) == null) continue;
            best = pos;
            nearest = d;
        }
        if (best == null) return !close.isEmpty();
        if (!others.ready(p)) {
            detail = "looking whether somebody built here";
            return true;
        }
        cutting = seen.get(best);
        cut = Excavate.netherHarvest(claims, best, p.level().getBlockState(best), cutting);
        if (best.equals(target)) target = null;
        return true;
    }

    /** Never the floor under the own body or under a neighbour, and no gold in front of piglins. */
    private boolean takeable(EntityPlayerMPFake p, BlockPos pos, NetherMaterial material) {
        if (p.getBoundingBox().inflate(0.05, 0.1, 0.05).intersects(new net.minecraft.world.phys.AABB(pos))) return false;
        // The floor stays where it is, unless it is the floor that was asked for.
        if (pos.getY() < p.getBlockY() && (pos.equals(p.blockPosition().below()) || material == NetherMaterial.NETHERRACK
                || material == NetherMaterial.BLACKSTONE || material == NetherMaterial.BASALT)) return false;
        if (material.needsPick && Excavate.pick(p, material.block.defaultBlockState()) < 0) return false;
        return material != NetherMaterial.GOLD || p.level().getEntitiesOfClass(net.minecraft.world.entity.monster.piglin.AbstractPiglin.class,
                p.getBoundingBox().inflate(16)).stream().noneMatch(p::hasLineOfSight);
    }

    /** The wanted material of a block that the eye meets first, or null. */
    private NetherMaterial visible(EntityPlayerMPFake p, BlockPos pos) {
        if (refused.contains(pos)) return null;
        var hit = Sight.ray(p, Vec3.atCenterOf(pos), FAR, ClipContext.Fluid.ANY);
        return Sight.hits(hit, pos) ? wanted(p, pos) : null;
    }

    private NetherMaterial wanted(EntityPlayerMPFake p, BlockPos pos) {
        var material = NetherMaterial.of(p.level().getBlockState(pos));
        return material != null && missing(p, material) > 0 && !others.keeps(p, pos, p.level().getBlockState(pos)) ? material : null;
    }

    private void remember(BlockPos pos, NetherMaterial material) {
        if (refused.contains(pos)) return;
        if (seen.size() >= MEMORY && !seen.containsKey(pos)) {
            // Forget the farthest from here: the oldest are often still the nearest vein.
            BlockPos far = null;
            for (var at : seen.keySet()) if (far == null || at.distSqr(pos) > far.distSqr(pos)) far = at;
            seen.remove(far);
        }
        seen.put(pos.immutable(), material);
    }

    private void refuse(BlockPos pos) {
        if (refused.size() < REFUSED) refused.add(pos.immutable());
        seen.remove(pos);
        if (pos.equals(target)) target = null;
    }

    private void glance(EntityPlayerMPFake p) {
        var eye = p.getEyePosition();
        for (int pitch : NEAR) for (int yaw = 0; yaw < 360; yaw += NEAR_TURN)
            ray(p, eye, pitch, yaw, 5);
    }

    private void ray(EntityPlayerMPFake p, Vec3 eye, float pitch, float yaw, int range) {
        var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(range)), range, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return;
        var pos = hit.getBlockPos();
        others.seen(pos, p.level().getBlockState(pos));
        var material = wanted(p, pos);
        if (material == null || !Protection.permits(p, pos)) return;
        // Ground is everywhere. A few faces of it near by are enough to remember.
        if (material.ground() && range > 5 && (pos.distToCenterSqr(eye) > 32 * 32 || seen.size() > MEMORY / 2)) {
            if (seen.values().stream().filter(m -> m == material).limit(24).count() >= 24) return;
        }
        remember(pos, material);
    }

    // ---- Picking up ----

    private boolean pickup(EntityPlayerMPFake p) {
        var drops = new ArrayList<ItemEntity>();
        p.level().getEntities(ITEMS, p.getBoundingBox().inflate(7, 5, 7), item -> item.isAlive()
                && wanted.keySet().stream().anyMatch(m -> item.getItem().is(m.drop)) && missed.getOrDefault(item.getId(), 0) < 2, drops, 24);
        drops.sort(Comparator.comparingDouble(item -> item.distanceToSqr(p)));
        for (var item : drops) {
            if (item.isInvisibleTo(p) || !Salvage.unclaimed(item) || claims.salvage.protectedDrop(item) || !claims.salvage.safe(p, item)) continue;
            if (!MenuActions.hasRoom(p, item.getItem())) continue;
            var ray = Sight.ray(p, item.position().add(0, 0.12, 0), 12, ClipContext.Fluid.ANY);
            if (ray == null || ray.getType() != HitResult.Type.MISS) continue;
            drop = item;
            stance = NetherWalk.pickupStance(p, item.position());
            dropTicks = 0;
            return true;
        }
        return false;
    }

    private Outcome fetch(EntityPlayerMPFake p) {
        detail = "collecting what fell";
        if (!drop.isAlive() || ++dropTicks > 140) return leave(p, drop.isAlive());
        if (stance == null) {
            // It fell into the hole it was cut from. Dig after it, a few steps at most.
            if (drift == null && drop.distanceToSqr(p) < 6 * 6 && missed.getOrDefault(drop.getId(), 0) == 0 && drop.onGround())
                drift = new DriftGoal(drop.blockPosition().immutable(), null, 6, false);
            return leave(p, true);
        }
        var result = walk.toward(p, stance, 0.3);
        if (result == NetherWalk.Result.WALKING || result == NetherWalk.Result.ARRIVED && dropTicks < 50) return Outcome.RUNNING;
        return leave(p, true);
    }

    private Outcome leave(EntityPlayerMPFake p, boolean lost) {
        walk.stop(p);
        if (lost && missed.size() < 512) missed.merge(drop.getId(), 1, Integer::sum);
        drop = null;
        stance = null;
        return Outcome.RUNNING;
    }

    /** Netherrack nobody asked for goes back on the ground, a stack at a time. One stack stays for steps and leaks. */
    private boolean shed(EntityPlayerMPFake p) {
        if (wanted.containsKey(NetherMaterial.NETHERRACK) || shed > 64 || p.getInventory().countItem(Items.NETHERRACK) <= 64) return false;
        for (int i = 0; i < 36; i++) {
            if (!p.getInventory().getItem(i).is(Items.NETHERRACK)) continue;
            if (!Craft.select(p, i)) return false;
            shed++;
            // Behind the back, along the way it came.
            var way = steps.back();
            Navigator.face(p, Vec3.atCenterOf(way.get(Math.min(3, way.size() - 1))), 180);
            p.setYHeadRot(p.getYRot());
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
            return true;
        }
        return false;
    }

    // ---- Looking and choosing ----

    private Outcome look(EntityPlayerMPFake p) {
        detail = "looking for " + names(p);
        var eye = p.getEyePosition();
        for (int i = 0; i < PER_TICK && rays < RAYS; i++, rays++)
            ray(p, eye, PITCH[rays % PITCH.length], rays / PITCH.length * TURN, FAR);
        if (rays >= RAYS) {
            looked = true;
            rays = 0;
            stands.add(p.blockPosition().immutable());
        }
        return Outcome.RUNNING;
    }

    private String names(EntityPlayerMPFake p) {
        return String.join(", ", wanted.keySet().stream().filter(m -> missing(p, m) > 0).map(m -> m.id.replace('_', ' ')).toList());
    }

    /** The nearest seen face, counting height double, and veins before a single block. */
    private boolean choose(EntityPlayerMPFake p) {
        BlockPos best = null;
        double least = Double.MAX_VALUE;
        seen.keySet().removeIf(others::keeps);
        for (var e : seen.entrySet()) {
            var pos = e.getKey();
            if (missing(p, e.getValue()) == 0 || pos.distSqr(home) > (double) RADIUS * RADIUS) continue;
            double cost = Math.hypot(pos.getX() + 0.5 - p.getX(), pos.getZ() + 0.5 - p.getZ()) + 2.5 * Math.abs(pos.getY() - p.getY() - 1);
            if (cost < least) {
                least = cost;
                best = pos;
            }
        }
        // Across a lake of lava or high up on a wall: a whole cavern of faces is not worth a try each while there is rock to mine.
        if (best == null || vain >= VAIN && least > NEARBY && mining(p)) return false;
        target = best;
        closest = Double.MAX_VALUE;
        sinceProgress = 0;
        return true;
    }

    private Outcome approach(EntityPlayerMPFake p) {
        if (others.keeps(target)) refuse(target);
        var material = target == null ? null : seen.get(target);
        if (material == null || missing(p, material) == 0) {
            target = null;
            return Outcome.RUNNING;
        }
        detail = "walking to " + material.id.replace('_', ' ');
        double flat = Math.hypot(target.getX() + 0.5 - p.getX(), target.getZ() + 0.5 - p.getZ());
        // Walking to and fro on this side of a chasm is not getting there.
        if (flat < closest - 1.5) {
            closest = flat;
            sinceProgress = 0;
        }
        var result = flat < 2.2 || ++sinceProgress > 120 ? NetherWalk.Result.BLOCKED
                : walk.toward(p, new Vec3(target.getX() + 0.5, p.getY(), target.getZ() + 0.5), 2.0);
        if (result == NetherWalk.Result.WALKING) return Outcome.RUNNING;
        walk.stop(p);
        return digTo(p, target);
    }

    private Outcome digTo(EntityPlayerMPFake p, BlockPos to) {
        int far = Math.max(Math.abs(to.getX() - p.getBlockX()), Math.abs(to.getZ() - p.getBlockZ())) + Math.abs(to.getY() - p.getBlockY());
        if (far > DIG || !diggable(p)) {
            giveUp(to);
            return Outcome.RUNNING;
        }
        drift = new DriftGoal(to, null, DIG, true);
        turn = 0;
        return Outcome.RUNNING;
    }

    /** Not only this block: the rest of its vein is just as far out of reach. */
    private void giveUp(BlockPos pos) {
        for (var other : List.copyOf(seen.keySet())) if (other.distSqr(pos) <= 9) refuse(other);
        refuse(pos);
        target = null;
        near = null;
        vain++;
    }

    private static boolean diggable(EntityPlayerMPFake p) {
        // All of them together: the worn one is used up first.
        return QuartzTrip.uses(p) > 40;
    }

    // ---- Digging ----

    private Outcome drift(EntityPlayerMPFake p) {
        var goal = drift;
        if (goal.made >= goal.most || goal.refusals > 5 || goal.balks > 10) return arrive(p, false);
        detail = goal.to == null ? "digging along a new gallery" : "digging toward " + goal.to.toShortString();
        var here = p.blockPosition();
        if (goal.to == null) {
            // A vein beside the gallery is what it was dug for. The next one starts from there.
            if (seen.entrySet().stream().anyMatch(e -> !e.getValue().ground() && missing(p, e.getValue()) > 0 && e.getKey().distSqr(here) <= BESIDE * BESIDE)) {
                drift = null;
                dry = DRY;
                vain = 0;
                return Outcome.RUNNING;
            }
            step = new NetherStep(claims, here, goal.ahead, slope(p, goal)).beside(others);
            return Outcome.RUNNING;
        }
        if (goal.ore && !seen.containsKey(goal.to)) return arrive(p, true);
        int dx = goal.to.getX() - here.getX(), dy = goal.to.getY() - here.getY(), dz = goal.to.getZ() - here.getZ();
        var next = DriftPlan.next(dx, dy, dz, turn);
        if (next == null) return arrive(p, true);
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= 1) turn++;
        var side = next.side();
        if (goal.refusals > 0) {
            var others = DriftPlan.others(dx, dz, next.side());
            if (goal.refusals % 2 == 1) side = others.getFirst();
            else if (others.size() > 1) side = others.get(1);
        }
        step = new NetherStep(claims, here, NetherHome.toward(side), next.rise()).bridging().beside(others);
        return Outcome.RUNNING;
    }

    private Outcome stepping(EntityPlayerMPFake p) {
        var result = step.tick(p);
        if (result == Outcome.RUNNING) return result;
        var made = step;
        step = null;
        made.stop(p);
        if (drift == null) return Outcome.RUNNING;
        if (result == Outcome.SUCCESS) {
            drift.made++;
            if (drift.refusals > 0) drift.refusals--;
        } else {
            Olympus.LOG.info("event=nether_step agent={} at={} to={} detail={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                    made.to().toShortString(), made.detail());
            if (drift.to == null) return arrive(p, false);
            drift.refusals += made.lava() ? 2 : 1;
            drift.balks++;
        }
        return Outcome.RUNNING;
    }

    private Outcome arrive(EntityPlayerMPFake p, boolean there) {
        var goal = drift;
        drift = null;
        near = null;
        if (goal.to == null) {
            looked = false;
            // It came out somewhere: one look at what is there. Otherwise the next gallery goes on from the end of this one.
            dry = goal.made < goal.most ? DRY - 1 : DRY;
            return Outcome.RUNNING;
        }
        // Standing next to it and still not cut: covered by something that is not rock, or refused.
        if (goal.to.equals(target)) giveUp(target);
        else if (!there) looked = false;
        return Outcome.RUNNING;
    }

    // ---- Finding more ----

    /** The open bearing with the longest seen floor, away from every place already looked from. */
    private boolean scout(EntityPlayerMPFake p) {
        while (!hints.isEmpty()) {
            var place = hints.poll();
            if (place.distSqr(p.blockPosition()) < 8 * 8 || place.distSqr(home) > (double) RADIUS * RADIUS) continue;
            scout = place;
            hinted = true;
            progressAt = p.position();
            sinceProgress = 0;
            return true;
        }
        if (++legs > LEGS) return false;
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        BlockPos best = null;
        double score = 0;
        for (int yaw = 0; yaw < 360; yaw += 15) {
            var direction = Vec3.directionFromRotation(0, yaw);
            for (int reach = 20; reach >= 6; reach -= 2) {
                var cell = BlockPos.containing(p.position().add(direction.scale(reach)));
                var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 3) continue;
                var goal = BlockPos.containing(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
                if (refused.contains(goal) || goal.distSqr(home) > (double) RADIUS * RADIUS || !Protection.permits(p, goal)) continue;
                double fresh = 40;
                for (var stood : stands) fresh = Math.min(fresh, Math.sqrt(stood.distSqr(goal)));
                if (fresh < 7) continue;
                double s = reach + 1.5 * fresh;
                if (s > score) {
                    score = s;
                    best = goal;
                }
                break;
            }
        }
        if (best == null) return false;
        scout = best;
        progressAt = p.position();
        sinceProgress = 0;
        return true;
    }

    private Outcome scouting(EntityPlayerMPFake p) {
        detail = "exploring the Nether for " + names(p);
        if (p.position().distanceToSqr(progressAt) > 9) {
            progressAt = p.position();
            sinceProgress = 0;
        }
        // Another one's find may lie higher or lower than any floor. Near enough to see it is enough.
        boolean arrived = hinted && Math.hypot(scout.getX() - p.getX(), scout.getZ() - p.getZ()) < 6;
        var goal = hinted ? new Vec3(scout.getX() + 0.5, p.getY(), scout.getZ() + 0.5) : Vec3.atBottomCenterOf(scout);
        var result = arrived ? NetherWalk.Result.ARRIVED : ++sinceProgress > 200 ? NetherWalk.Result.BLOCKED : walk.toward(p, goal, mouth ? 0.4 : 1.5);
        if (result == NetherWalk.Result.WALKING) return Outcome.RUNNING;
        walk.stop(p);
        if (result == NetherWalk.Result.BLOCKED && !hinted) refuse(scout);
        if (!mouth) {
            dry++;
            looked = false;
        }
        hinted = mouth = false;
        scout = null;
        return Outcome.RUNNING;
    }

    private boolean veins(EntityPlayerMPFake p) {
        return missing(p, NetherMaterial.QUARTZ) > 0 || missing(p, NetherMaterial.GOLD) > 0 || missing(p, NetherMaterial.NETHERRACK) > 0;
    }

    /** Whether a mine is worth opening. For a handful of blocks nobody does. */
    private boolean mining(EntityPlayerMPFake p) { return bulk && veins(p) && blinds < BLINDS && diggable(p); }

    /**
     * Dig a gallery into rock in view, as any miner does. Veins of quartz and gold lie all through it. For what grows in the open
     * it is the way out of a closed cave, and leads toward the middle heights where the great caverns are.
     */
    private boolean blind(EntityPlayerMPFake p) {
        if (!bulk || blinds >= BLINDS || !diggable(p)) return false;
        var here = p.blockPosition();
        Direction best = null;
        double far = -1;
        for (var side : Direction.Plane.HORIZONTAL) {
            var face = here.relative(side).above();
            var hit = Sight.ray(p, Vec3.atCenterOf(face), 6, ClipContext.Fluid.ANY);
            if (!Sight.hits(hit, face) || !NetherStep.plain(p.level().getBlockState(face)) || refused.contains(face) || others.keeps(face)) continue;
            double d = fresh(here.relative(side, 20));
            if (d > far) {
                far = d;
                best = side;
            }
        }
        if (best != null) return gallery(here, best, 0);
        if (mouths < MOUTHS && mouth(p)) return true;
        // Open ground on all sides and no wall to walk to: down a stair first, then level.
        if (here.getY() <= LAKES + 8 || !NetherStep.plain(p.level().getBlockState(here.below()))) return false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var floor = here.relative(side).below();
            var hit = Sight.ray(p, Vec3.atCenterOf(floor).add(0, 0.45, 0), 6, ClipContext.Fluid.ANY);
            if (!Sight.hits(hit, floor) || !NetherStep.plain(p.level().getBlockState(floor)) || refused.contains(floor.above(2)) || others.keeps(floor)) continue;
            double d = fresh(here.relative(side, 20));
            if (d > far) {
                far = d;
                best = side;
            }
        }
        return best != null && gallery(here, best, 6);
    }

    /** How far that is from every place already looked from, or less than nothing when it is too far from the portal. */
    private double fresh(BlockPos pos) {
        if (pos.distSqr(home) > (double) RADIUS * RADIUS) return -1;
        double least = Double.MAX_VALUE;
        for (var stood : stands) least = Math.min(least, stood.distSqr(pos));
        return least;
    }

    private boolean gallery(BlockPos here, Direction side, int sink) {
        blinds++;
        refused.add(here.relative(side).above().immutable());
        drift = new DriftGoal(null, side, BLIND, false);
        drift.sink = sink;
        return true;
    }

    private int slope(EntityPlayerMPFake p, DriftGoal goal) {
        int y = p.getBlockY();
        if (y < LAKES) return 1;
        return goal.made < goal.sink || !veins(p) && y > ROOF ? -1 : 0;
    }

    /** The nearest rock face in view with a floor in front of it. */
    private boolean mouth(EntityPlayerMPFake p) {
        var terrain = new NavigationTerrain(p, true).lavaMargin();
        var eye = p.getEyePosition();
        BlockPos best = null;
        double least = Double.MAX_VALUE;
        for (int yaw = 0; yaw < 360; yaw += 8) {
            var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(0, yaw).scale(24)), 24, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection().getAxis().isVertical()
                    || others.keeps(hit.getBlockPos()) || !NetherStep.plain(p.level().getBlockState(hit.getBlockPos()))) continue;
            var cell = hit.getBlockPos().relative(hit.getDirection());
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!floor.usable() || Math.abs(floor.y() - p.getY()) > 1.1) continue;
            var stand = BlockPos.containing(cell.getX() + 0.5, floor.y(), cell.getZ() + 0.5);
            double d = stand.distSqr(p.blockPosition());
            if (d < 1 || d >= least || refused.contains(stand) || refused.contains(stand.relative(hit.getDirection().getOpposite()).above())
                    || !Protection.permits(p, stand)) continue;
            least = d;
            best = stand;
        }
        if (best == null) return false;
        mouths++;
        mouth = true;
        scout = best;
        progressAt = p.position();
        sinceProgress = 0;
        return true;
    }

    @Override public String detail() { return detail; }

    /** A meal pauses the work where it stands. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    int broken() { return broken; }

    boolean fighting() { return guard.busy(); }

    /** It looked everywhere it could. False for somebody hurt, called back, out of time or with a full pack. */
    boolean bare() { return bare; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        if (step != null) step.stop(p);
        cut = null;
        step = null;
        guard.stop(p);
        walk.stop(p);
    }
}
