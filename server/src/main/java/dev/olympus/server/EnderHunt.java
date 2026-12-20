package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hunt endermen for pearls. Stand under a two-high roof three blocks square, which a 2.9-tall enderman cannot
 * get under or reach across, provoke one by meeting its eyes from a distance, then look away and strike its body
 * from cover. Collect only pearls dropped where this worker's own kill died. Waits for the dark in the Overworld.
 */
final class EnderHunt implements Skill {
    static final int DEFAULT = 12;
    /** Eleven blocks: a two-block post and a nine-block roof at head height plus one. */
    static final int ROOF = 11;
    private static final Map<UUID, Long> ACTIVE = new HashMap<>();
    private static final int SIGHT = 40;

    /**
     * For {@link Combat}, {@link MeleeDefense} and {@link Reflexes}: while this hunt is running, endermen are
     * its own business. The general fight looks at a target's eyes, which makes an angry enderman teleport.
     */
    static boolean owns(ServerPlayer player, Mob mob) {
        if (!(mob instanceof Enderman)) return false;
        Long until = ACTIVE.get(player.getUUID());
        return until != null && until >= player.level().getGameTime();
    }

    private enum Stage { CHECK, ROOF, HOME, WAIT, PROVOKE, FIGHT, COLLECT }

    private record Op(BlockPos stand, BlockPos block) {}

    private final Claims claims;
    private final int goal;
    private Stage stage = Stage.CHECK;
    private BlockPos center;
    private final List<Op> roof = new ArrayList<>();
    private Skill child;
    private Enderman target, struck;
    private Vec3 site;
    private long siteAt;
    private ItemEntity pickup;
    private final MobDrops.Nights nights = new MobDrops.Nights();
    private int start = -1, kills, strikes, ticks, stageTicks, unseen, collectTicks, provokes;
    private float lowest = Float.MAX_VALUE;
    private String detail = "checking gear for an enderman hunt";

    EnderHunt(Claims claims, int goal) {
        if (goal < 1 || goal > 64) throw new IllegalArgumentException("Request 1 to 64 ender pearls.");
        this.claims = claims;
        this.goal = goal;
    }

    private int held(EntityPlayerMPFake p) { return Progression.count(p, Items.ENDER_PEARL) - start; }

    private int nightLimit() { return Math.max(2, (goal + 3) / 4); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        ticks++;
        stageTicks++;
        if (start < 0) start = Progression.count(p, Items.ENDER_PEARL);
        ACTIVE.put(p.getUUID(), p.level().getGameTime() + 40);
        lowest = Math.min(lowest, p.getHealth());
        if (held(p) >= goal) return finish(p, Outcome.SUCCESS, "collected " + held(p) + "/" + goal + " ender pearls");
        if (!p.isAlive()) return finish(p, Outcome.FAILED, "died hunting");
        boolean overworld = p.level().dimension() == Level.OVERWORLD;
        if (overworld && nights.observe(p.level().getOverworldClockTime()) && nights.ended() >= nightLimit())
            return finish(p, Outcome.FAILED, "only " + held(p) + "/" + goal + " pearls after " + nights.ended() + " nights");
        if (ticks > 24000 * (nightLimit() + 1)) return finish(p, Outcome.FAILED, "hunt timed out at " + held(p) + "/" + goal);
        if (p.getHealth() <= 6 && stage != Stage.WAIT && stage != Stage.HOME)
            return finish(p, Outcome.FAILED, "too hurt to keep hunting");
        if (child != null) {
            var result = child.tick(p);
            if (result == Outcome.RUNNING) return result;
            child.stop(p);
            var done = child;
            child = null;
            if (result == Outcome.FAILED) {
                if (stage == Stage.ROOF) return finish(p, Outcome.FAILED, "could not roof the stance: " + done.detail());
                if (stage == Stage.HOME && stageTicks > 400) return finish(p, Outcome.FAILED, "could not get back under the roof");
                if (stage == Stage.COLLECT) {
                    pickup = null;
                    stage(Stage.HOME);
                }
            }
            return Outcome.RUNNING;
        }
        return switch (stage) {
            case CHECK -> check(p);
            case ROOF -> roof(p);
            case HOME -> home(p);
            case WAIT -> await(p);
            case PROVOKE -> provoke(p);
            case FIGHT -> fight(p);
            case COLLECT -> collect(p);
        };
    }

    private void stage(Stage next) {
        stage = next;
        stageTicks = 0;
    }

    private Outcome check(EntityPlayerMPFake p) {
        if (!p.onGround()) return Outcome.RUNNING;
        if (weapon(p) < 0) return finish(p, Outcome.FAILED, "need a sword or an axe to fight endermen");
        if (p.getHealth() < 14) return finish(p, Outcome.FAILED, "too hurt to start a hunt");
        if (p.level().dimension() == Level.NETHER) return finish(p, Outcome.FAILED, "hunt in the Overworld or the End");
        center = p.blockPosition().immutable();
        // Prefer a seen natural ceiling two above the feet over the whole stance.
        if (covered(p)) {
            Olympus.LOG.info("event=ender_hunt stage=stance agent={} at={} roof=natural", p.getScoreboardName(), center.toShortString());
            stage(Stage.HOME);
            return Outcome.RUNNING;
        }
        String why = stanceProblem(p);
        if (why != null) return finish(p, Outcome.FAILED, "no safe stance here: " + why);
        if (blocks(p) < ROOF) return finish(p, Outcome.FAILED, "need " + ROOF + " cobblestone or dirt to roof a stance");
        int x = center.getX(), y = center.getY(), z = center.getZ();
        // Every block has a seen face to click from the cell below it. The post supports the first roof block.
        roof.add(new Op(center, new BlockPos(x + 1, y, z)));
        roof.add(new Op(center, new BlockPos(x + 1, y + 1, z)));
        roof.add(new Op(center, new BlockPos(x + 1, y + 2, z)));
        roof.add(new Op(center, new BlockPos(x, y + 2, z)));
        roof.add(new Op(new BlockPos(x - 1, y, z), new BlockPos(x - 1, y + 2, z)));
        for (int dz : new int[]{1, -1})
            for (int dx = -1; dx <= 1; dx++) roof.add(new Op(new BlockPos(x + dx, y, z + dz), new BlockPos(x + dx, y + 2, z + dz)));
        Olympus.LOG.info("event=ender_hunt stage=stance agent={} at={} roof=build blocks={}", p.getScoreboardName(),
                center.toShortString(), blocks(p));
        stage(Stage.ROOF);
        detail = "roofing a stance before the hunt";
        return Outcome.RUNNING;
    }

    /** A 3x3 of seen floor with open space at feet and head height, apart from where the post goes. */
    private String stanceProblem(EntityPlayerMPFake p) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var feet = center.offset(dx, 0, dz);
            if (!Protection.permits(p, feet) || claims.building(feet) || claims.inYard(feet)) return "protected ground";
            var floor = feet.below();
            var hit = Sight.ray(p, Vec3.atCenterOf(floor).add(0, 0.45, 0), Sight.RANGE, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) return "floor unseen at " + floor.toShortString();
            var seen = hit.getBlockPos();
            var state = p.level().getBlockState(seen);
            boolean cover = seen.equals(feet) && NavigationTerrain.cover(state);
            if (!cover && (!seen.equals(floor) || hit.getDirection() != Direction.UP
                    || !state.isFaceSturdy(p.level(), floor, Direction.UP) || !state.getFluidState().isEmpty()))
                return "uneven floor at " + floor.toShortString();
            if (dx == 0 && dz == 0 || dx == 1 && dz == 0) continue;
            // Head height must be open too, or the roof could not be reached from below.
            var head = feet.above();
            var look = Sight.ray(p, Vec3.atCenterOf(head), Sight.RANGE, ClipContext.Fluid.ANY);
            if (look != null && look.getType() == HitResult.Type.BLOCK && look.getBlockPos().equals(head))
                return "blocked at " + head.toShortString();
        }
        return null;
    }

    /** All nine cells two above the feet already hold seen solid blocks. */
    private boolean covered(EntityPlayerMPFake p) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var cell = center.offset(dx, 2, dz);
            var hit = Sight.ray(p, Vec3.atCenterOf(cell), Sight.RANGE);
            if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(cell)
                    || !p.level().getBlockState(cell).isFaceSturdy(p.level(), cell, Direction.DOWN)) return false;
            if (dx == 0 && dz == 0) continue;
            var below = Sight.ray(p, Vec3.atCenterOf(cell.below()), Sight.RANGE);
            if (below != null && below.getType() == HitResult.Type.BLOCK && below.getBlockPos().equals(cell.below())) return false;
        }
        return true;
    }

    private static int blocks(EntityPlayerMPFake p) {
        return Progression.count(p, Items.COBBLESTONE) + Progression.count(p, Items.COBBLED_DEEPSLATE) + Progression.count(p, Items.DIRT);
    }

    private static String material(EntityPlayerMPFake p) {
        return Progression.count(p, Items.COBBLESTONE) > 0 ? "cobblestone"
                : Progression.count(p, Items.COBBLED_DEEPSLATE) > 0 ? "cobbled_deepslate" : "dirt";
    }

    private Outcome roof(EntityPlayerMPFake p) {
        while (!roof.isEmpty() && !p.level().getBlockState(roof.getFirst().block()).isAir()) roof.removeFirst();
        if (roof.isEmpty()) {
            Olympus.LOG.info("event=ender_hunt stage=roofed agent={} at={} ticks={}", p.getScoreboardName(), center.toShortString(), ticks);
            stage(Stage.HOME);
            return Outcome.RUNNING;
        }
        var op = roof.getFirst();
        if (EnderGaze.avert(p)) {
            detail = "keeping my eyes down while roofing";
            return Outcome.RUNNING;
        }
        if (!centered(p, op.stand(), 0.2)) {
            child = new Walk(op.stand(), 0.18);
            return Outcome.RUNNING;
        }
        child = new Place(claims, material(p), op.block());
        detail = "roofing the stance " + (ROOF - roof.size() + 1) + "/" + ROOF;
        return Outcome.RUNNING;
    }

    private static boolean centered(EntityPlayerMPFake p, BlockPos cell, double radius) {
        return p.onGround() && p.getBlockY() == cell.getY()
                && Math.hypot(p.getX() - cell.getX() - 0.5, p.getZ() - cell.getZ() - 0.5) <= radius;
    }

    private Outcome home(EntityPlayerMPFake p) {
        if (centered(p, center, 0.16)) {
            Survival.inputs(p).stopMovement();
            stage(Stage.WAIT);
            return Outcome.RUNNING;
        }
        detail = "stepping back under the roof";
        child = new Walk(center, 0.14);
        return Outcome.RUNNING;
    }

    private Outcome await(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        if (!centered(p, center, 0.25)) {
            stage(Stage.HOME);
            return Outcome.RUNNING;
        }
        if (site != null && p.level().getGameTime() - siteAt >= 10 && stageTicks % 5 == 0 && angry(p, 12) == null) {
            pickup = pearl(p);
            if (pickup != null) {
                collectTicks = 0;
                stage(Stage.COLLECT);
                return Outcome.RUNNING;
            }
            if (p.level().getGameTime() - siteAt > 200) site = null;
        }
        if (stageTicks % 5 != 0) return Outcome.RUNNING;
        var angry = angry(p, SIGHT);
        if (angry != null) {
            target = angry;
            unseen = 0;
            stage(Stage.FIGHT);
            return Outcome.RUNNING;
        }
        boolean dark = p.level().dimension() != Level.OVERWORLD || MobDrops.night(p.level().getOverworldClockTime());
        var calm = calm(p);
        if (calm != null && (dark || p.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, calm.blockPosition()) < 8)) {
            target = calm;
            provokes++;
            stage(Stage.PROVOKE);
            return Outcome.RUNNING;
        }
        EnderGaze.avert(p);
        detail = (dark ? "watching for endermen under my roof" : "waiting under my roof for dark") + " · "
                + held(p) + "/" + goal + " pearls";
        return Outcome.RUNNING;
    }

    /** Meet its eyes from out of teleport range until its mouth opens, then look away. */
    private Outcome provoke(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        if (target == null || !target.isAlive() || target.isRemoved() || !p.hasLineOfSight(target)
                || p.distanceTo(target) > SIGHT || stageTicks > 80) {
            target = null;
            stage(Stage.WAIT);
            return Outcome.RUNNING;
        }
        if (target.isCreepy()) {
            EnderGaze.avert(p);
            Olympus.LOG.info("event=ender_hunt stage=provoked agent={} id={} distance={} ticks={}", p.getScoreboardName(),
                    target.getId(), Math.round(p.distanceTo(target)), stageTicks);
            unseen = 0;
            stage(Stage.FIGHT);
            return Outcome.RUNNING;
        }
        if (p.distanceTo(target) < 7) {
            // Too close to stare: vanilla teleports a stared-at enderman within four blocks.
            EnderGaze.avert(p);
            detail = "letting an enderman wander out before meeting its eyes";
            return Outcome.RUNNING;
        }
        Survival.inputs(p).lookAt(target.getEyePosition());
        p.setYHeadRot(p.getYRot());
        detail = "meeting an enderman's eyes from " + Math.round(p.distanceTo(target)) + " blocks";
        return Outcome.RUNNING;
    }

    private Outcome fight(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        if (target == null || target.isRemoved() || !target.isAlive()) {
            if (target != null && target == struck && target.isDeadOrDying()) {
                kills++;
                site = target.position();
                siteAt = p.level().getGameTime();
                Olympus.LOG.info("event=ender_hunt stage=kill agent={} id={} kills={} strikes={} health={} at={}",
                        p.getScoreboardName(), target.getId(), kills, strikes, p.getHealth(), target.blockPosition().toShortString());
            }
            target = null;
            stage(Stage.WAIT);
            return Outcome.RUNNING;
        }
        if (!centered(p, center, 0.22)) {
            stage(Stage.HOME);
            return Outcome.RUNNING;
        }
        input.stopMovement();
        boolean seen = p.distanceTo(target) <= SIGHT && visible(p, target);
        unseen = seen ? 0 : unseen + 1;
        if (unseen > 200 || !target.isCreepy() && stageTicks > 200) {
            target = null;
            stage(Stage.WAIT);
            return Outcome.RUNNING;
        }
        detail = "fighting an enderman from under the roof · " + held(p) + "/" + goal + " pearls";
        if (seen && p.isWithinEntityInteractionRange(target, 0)) {
            int slot = weapon(p);
            if (slot >= 0 && p.getInventory().getSelectedSlot() != slot) Craft.select(p, slot);
            var contact = body(p, target);
            if (contact != null && !EnderGaze.risky(p) && p.getAttackStrengthScale(0.5f) >= 0.95f) {
                if (MeleeDefense.strike(p, target)) {
                    strikes++;
                    struck = target;
                }
                return Outcome.RUNNING;
            }
            if (contact != null && !EnderGaze.risky(p)) return Outcome.RUNNING;
        }
        // Watch its feet: never its eyes while it closes in.
        if (seen) {
            input.lookAt(target.position());
            p.setYHeadRot(p.getYRot());
        }
        EnderGaze.avert(p);
        return Outcome.RUNNING;
    }

    private Outcome collect(EntityPlayerMPFake p) {
        if (pickup == null || pickup.isRemoved() || !pickup.isAlive() || ++collectTicks > 240 || angry(p, 10) != null) {
            if (pickup != null && pickup.isRemoved())
                Olympus.LOG.info("event=ender_hunt stage=pickup agent={} held={} goal={}", p.getScoreboardName(), held(p), goal);
            pickup = null;
            site = null;
            stage(Stage.HOME);
            return Outcome.RUNNING;
        }
        detail = "picking up an ender pearl";
        if (p.getBoundingBox().inflate(1, 0.5, 1).intersects(pickup.getBoundingBox())) {
            Survival.inputs(p).stopMovement();
            return Outcome.RUNNING;
        }
        child = new Walk(pickup.blockPosition(), 0.6);
        return Outcome.RUNNING;
    }

    private ItemEntity pearl(EntityPlayerMPFake p) {
        for (var drop : p.level().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(site, 10, 8, 10),
                e -> e.isAlive() && e.getItem().is(Items.ENDER_PEARL) && e.getItem().getComponentsPatch().isEmpty()))
            if (Salvage.unclaimed(drop) && claims.salvage.safe(p, drop) && p.hasLineOfSight(drop)
                    && MenuActions.hasRoom(p, drop.getItem().copyWithCount(1))) return drop;
        return null;
    }

    private static Enderman angry(EntityPlayerMPFake p, double range) {
        Enderman best = null;
        for (var e : p.level().getEntitiesOfClass(Enderman.class, p.getBoundingBox().inflate(range),
                e -> e.isAlive() && e.isCreepy() && !e.isInvisibleTo(p) && visible(p, e)))
            if (best == null || p.distanceToSqr(e) < p.distanceToSqr(best)) best = e;
        return best;
    }

    /**
     * Eye to eye, or a clear ray to the middle or lower body. Beside the roof an enderman's head is above the roof's
     * underside, so the eye-to-eye line crosses the roof edge while the body stays in plain view.
     */
    static boolean visible(EntityPlayerMPFake p, Enderman e) {
        if (p.hasLineOfSight(e)) return true;
        var box = e.getBoundingBox();
        for (double f : new double[]{0.5, 0.3}) {
            var ray = Sight.ray(p, new Vec3(box.getCenter().x, box.minY + box.getYsize() * f, box.getCenter().z));
            if (ray != null && ray.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    /**
     * Turn to a body point the crosshair can reach without a block or another entity in the way, and return where the
     * look ray meets the hitbox. Tries the middle of the body, then lower, never the head.
     */
    private static Vec3 body(EntityPlayerMPFake p, Enderman e) {
        if (!e.isAlive() || !e.isPickable() || e.isInvisibleTo(p) || !p.isWithinEntityInteractionRange(e, 0)
                || !Protection.permits(p, e.blockPosition())) return null;
        var box = e.getBoundingBox();
        for (double f : new double[]{0.5, 0.35, 0.2}) {
            Survival.inputs(p).lookAt(new Vec3(box.getCenter().x, box.minY + box.getYsize() * f, box.getCenter().z));
            p.setYHeadRot(p.getYRot());
            var eye = p.getEyePosition();
            var end = eye.add(p.getViewVector(1).scale(Math.min(3, p.entityInteractionRange())));
            var contact = box.clip(eye, end).orElse(null);
            if (contact == null) continue;
            var ray = Sight.ray(p, contact);
            if (ray == null || ray.getType() != HitResult.Type.MISS) continue;
            var blockers = p.level().getEntities(p, new AABB(eye, contact).inflate(0.5),
                    other -> other != e && other.isPickable() && other.getBoundingBox().inflate(other.getPickRadius()).clip(eye, contact).isPresent());
            if (blockers.isEmpty()) return contact;
        }
        return null;
    }

    private static Enderman calm(EntityPlayerMPFake p) {
        Enderman best = null;
        for (var e : p.level().getEntitiesOfClass(Enderman.class, p.getBoundingBox().inflate(SIGHT),
                e -> e.isAlive() && !e.isCreepy() && !e.isInvisibleTo(p) && !e.isInWater() && p.distanceTo(e) >= 7
                        && p.hasLineOfSight(e)))
            if (best == null || p.distanceToSqr(e) < p.distanceToSqr(best)) best = e;
        return best;
    }

    private static int weapon(EntityPlayerMPFake p) {
        int best = -1;
        double damage = 0;
        for (int i = 0; i < 36; i++) {
            var stack = p.getInventory().getItem(i);
            if (!(stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) || !FieldTools.usable(stack)) continue;
            double value = stack.is(ItemTags.SWORDS) ? 10 + i * 1e-3 : 5 + i * 1e-3;
            if (stack.is(Items.NETHERITE_SWORD) || stack.is(Items.DIAMOND_SWORD)) value += 3;
            else if (stack.is(Items.IRON_SWORD)) value += 2;
            else if (stack.is(Items.STONE_SWORD)) value += 1;
            if (value > damage) {
                damage = value;
                best = i;
            }
        }
        return best;
    }

    private Outcome finish(EntityPlayerMPFake p, Outcome outcome, String why) {
        detail = why;
        ACTIVE.remove(p.getUUID());
        Olympus.LOG.info("event=ender_hunt stage=done agent={} outcome={} held={} goal={} kills={} strikes={} provokes={} nights={} ticks={} lowest={} reason=\"{}\"",
                p.getScoreboardName(), outcome, Math.max(0, held(p)), goal, kills, strikes, provokes, nights.ended(), ticks, lowest, why);
        return outcome;
    }

    int kills() { return kills; }

    @Override public String detail() { return detail; }

    @Override public int step() { return stage == Stage.CHECK || stage == Stage.ROOF ? 0 : stage == Stage.COLLECT ? 2 : 1; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (child != null && !child.yieldForRetreat(p)) return false;
        if (child != null) child.stop(p);
        child = null;
        pickup = null;
        if (stage != Stage.CHECK && stage != Stage.ROOF) stage(Stage.HOME);
        return true;
    }

    @Override public boolean canResumeAway() { return true; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        ACTIVE.remove(p.getUUID());
        Survival.inputs(p).stopMovement();
    }
}
