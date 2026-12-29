package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable high posts. No scaffold list or known way down. A normal walk gets the
 * same adjacent goal each time. Only -PlabCase=paid attempts a placement. */
public final class PerchDescentProbe implements SiteLab {
    private enum Scene { TREAD, BLOCKED, MISSING, PAID }
    private static final boolean PAY = "paid".equals(System.getProperty("olympus.test.labCase"));
    private static final float HEALTH = 13.866663f;
    private final Agent worker = new Agent("Atlas", "Atlas");
    private Scene scene;
    private BlockPos start, landing;
    private int ticks, staged, damage, age, done, peekTicks;
    private Walk walk;
    private StrongholdDescent.EdgePeek peek;
    private boolean sampled, reached;
    private boolean denied, placed;
    private double out;

    @Override public int limit() { return 1_500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
            return false;
        }
        var p = SiteStage.player(server, worker);
        if (scene == null) {
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            check(p.getInventory().isEmpty(), "Expected fresh worker");
            SiteStage.give(p, "cobbled_deepslate_stairs", 19);
            if (PAY) SiteStage.give(p, "cobblestone", 1);
            p.setHealth(HEALTH);
            p.getFoodData().setFoodLevel(10);
            p.getFoodData().setSaturation(0);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            stage(p, PAY ? Scene.MISSING : Scene.TREAD);
            return false;
        }
        check(p != null && Survival.allowed(worker, p) && p.isAlive() && !p.isInLiquid() && !p.isOnFire()
                && p.getHealth() == HEALTH && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                && p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == 19
                && p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS) == 0
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLED_DEEPSLATE) == 0,
                "Lost health, stairs or part of the post in " + scene);
        boolean step = scene == Scene.TREAD || scene == Scene.PAID;
        if (PAY) {
            checkCost(p);
            if (peek != null || scene == Scene.PAID && walk == null)
                check(p.onGround() && p.getY() == start.getY() && p.getBoundingBox().intersects(new AABB(start))
                        && Sight.sees(p, start.below()), "Lost the original support before walking");
        }
        if (walk == null) {
            check(ticks - staged < 160, "Post did not settle");
            if (ticks - staged < 10 || !p.onGround() || !p.level().isPositionEntityTicking(start)) return false;
            check(p.blockPosition().equals(start) && Sight.sees(p, start.below())
                    && Sight.sees(p, start.east().above()) && Protection.permits(p, landing.below()),
                    "Missing visible footing, east wall or permitted test cell");
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(landing).add(0, -.005, 0), Sight.RANGE, ClipContext.Fluid.ANY);
            boolean top = Sight.hits(hit, landing.below()) && hit.getDirection() == Direction.UP;
            var view = new NavigationTerrain(p, true).surfaceTrip();
            var floor = view.at(new NavigationRoute.Cell(landing.getX(), landing.getZ()));
            Olympus.LOG.info("PERCH_START scene={} feet={} topSeen={} surface={} stairs=19",
                    scene, p.position(), top, floor);
            check(top == step, "Unexpected view of the lower tread");
            if (scene == Scene.PAID) check(placed && denied && floor.level(landing.getY())
                    && p.level().getBlockState(landing.below()).is(Blocks.COBBLESTONE), "Missing fresh paid footing");
            walk = new Walk(landing, .25).surfaceTrip(start);
        }
        check(p.getY() >= landing.getY() && p.getY() <= start.getY(), "Left safe height at " + p.position());
        if (!step)
            check(p.onGround() && p.getY() == start.getY(), "Lost support in " + scene);
        if (peek != null) return look(p);
        if (done == 0) {
            check(++age <= 180, "Unbounded approach " + scene);
            var result = Solo.tick(walk, p);
            if (result == Skill.Outcome.RUNNING) return false;
            walk.stop(p);
            Olympus.LOG.info("PERCH_WALK scene={} ticks={} outcome={} at={} detail={}", scene, age, result, p.position(), walk.detail());
            check(result == (step ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED),
                    "Unexpected walk outcome " + scene);
            done = ticks;
        }
        var expected = step ? landing : start;
        check(p.onGround() && p.blockPosition().equals(expected) && p.getY() == expected.getY(),
                "Wrong landing " + scene + " at " + p.position());
        if (ticks - done < 8) return false;
        check(p.getDeltaMovement().horizontalDistance() < .025, "Still sliding");
        Olympus.LOG.info("PERCH_SETTLED scene={} feet={} hp={} stairs=19 cuts=0", scene, p.position(), p.getHealth());
        if (scene == Scene.PAID) return true;
        if (scene == Scene.TREAD) stage(p, Scene.BLOCKED);
        else if (scene == Scene.BLOCKED) stage(p, Scene.MISSING);
        else {
            check(!lowerFace(p), "Lower side already exposed at center");
            peek = new StrongholdDescent.EdgePeek(start, 0, -1, start.north());
        }
        return false;
    }

    /** Setup only, once per independent case and after verifying the previous landing. */
    private void stage(EntityPlayerMPFake p, Scene next) {
        scene = next;
        start = new BlockPos(104 + 16 * scene.ordinal(), 189, 104);
        landing = start.north().below();
        var level = p.level();
        level.getChunkAt(start);
        var stone = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
        for (int y = SiteStage.FLOOR; y <= start.getY() + 2; y++) {
            if (y < start.getY()) level.setBlock(start.atY(y), stone, 2 | 16);
            level.setBlock(start.east().atY(y), stone, 2 | 16);
        }
        if (scene != Scene.MISSING) level.setBlock(landing.below(), stone, 2 | 16);
        if (scene == Scene.BLOCKED) {
            level.setBlock(landing.above(), stone, 2 | 16);
            level.setBlock(landing.above(2), stone, 2 | 16);
        }
        SiteStage.put(p, start);
        staged = ticks;
        age = done = 0;
        walk = null;
    }

    /** A separate sight measurement after the failed walk has stopped. Aim only
     * while the peek has stopped advancing, before it steers back to center. */
    private boolean look(EntityPlayerMPFake p) {
        check(++peekTicks <= 125, "Edge look timed out");
        var result = Solo.tick(peek, p);
        out = Math.max(out, start.getZ() + .5 - p.getZ());
        if (!sampled && peek.seen().drop() >= 0 && p.isCrouching() && p.getZ() < start.getZ()) {
            sampled = true;
            reached = lowerFace(p);
            Olympus.LOG.info("PERCH_FACE at={} grounded={} northHit={} verticalView={}",
                    p.position(), p.onGround(), reached, peek.seen());
            if (PAY) support(p);
        }
        if (result == Skill.Outcome.RUNNING) return false;
        peek.stop(p);
        Olympus.LOG.info("PERCH_PEEK ticks={} out={} sampled={} reachable={} returned={} stairs=19",
                peekTicks, out, sampled, reached, p.position());
        check(result == Skill.Outcome.SUCCESS && sampled && p.position().distanceTo(Vec3.atBottomCenterOf(start)) <= .16,
                "No grounded observation and return");
        if (!PAY) return true;
        check(denied && reached && p.blockPosition().equals(start), "Missing grounded return after attempt");
        if (!placed) {
            // Reacquire from scratch. The protected attempt must not supply the next aim.
            check(!lowerFace(p), "Lower side still visible from center");
            peek = new StrongholdDescent.EdgePeek(start, 0, -1, start.north());
            peekTicks = 0;
            sampled = reached = false;
            out = 0;
        } else {
            // Same player, same post. Only the real placement has changed the landing.
            scene = Scene.PAID;
            peek = null;
            walk = null;
            staged = ticks;
            age = done = 0;
        }
        return false;
    }

    private void checkCost(EntityPlayerMPFake p) {
        check(p.getInventory().countItem(Items.COBBLESTONE) == (placed ? 0 : 1)
                && p.getStats().getValue(Stats.ITEM_USED, Items.COBBLESTONE) == (placed ? 1 : 0)
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) == 0,
                "Unexpected cobblestone cost");
    }

    /** Test-only denial on the first visit. Both visits use the ordinary placement skill. */
    private void support(EntityPlayerMPFake p) {
        var anchor = start.below(2);
        var target = landing.below();
        var tasks = StockProbe.tasks();
        var claims = tasks.claims();
        var ray = Sight.ray(p, Vec3.atCenterOf(target), Sight.RANGE, ClipContext.Fluid.ANY);
        check(reached && !placed && p.isCrouching() && p.onGround() && Protection.permits(p, anchor)
                && Protection.permits(p, target) && ray != null && ray.getType() == HitResult.Type.MISS
                && p.level().getBlockState(target).isAir() && !Place.occupied(p, target)
                && !claims.building(target) && !claims.building(anchor) && !claims.inYard(target) && !claims.inYard(anchor)
                && !claims.inUse(p, target) && !claims.inUse(p, anchor), "No free visible support cell");
        var hit = Place.support(p, target, false);
        check(Sight.hits(hit, anchor) && hit.getDirection() == Direction.NORTH, "Wrong support face");
        var place = tasks.place("cobblestone", target);
        var saved = Protection.areas();
        boolean deny = !denied;
        Skill.Outcome result;
        try {
            if (deny) {
                int x = target.getX(), y = target.getY(), z = target.getZ();
                var areas = new ArrayList<>(saved);
                areas.add(new ProtectedArea(p.level().dimension().identifier().toString(), x, y, z, x, y, z));
                Protection.configure(areas);
            }
            check(Protection.permits(p, target) != deny && Protection.permits(p, anchor)
                    && claims.acquire(p, anchor, place), "Incorrect test permissions or occupied anchor");
            result = place.tick(p);
        } finally {
            Protection.configure(saved);
            place.stop(p);
            // Place releases crouch after clicking. Keep it until EdgePeek has returned.
            Survival.inputs(p).stopMovement().setSneaking(true);
        }
        check(saved.equals(Protection.areas()) && Protection.permits(p, target)
                && !claims.inUse(p, target) && !claims.inUse(p, anchor), "Permission or claim leaked");
        Olympus.LOG.info("PERCH_SUPPORT denied={} result={} target={} held={} used={} detail={}", deny, result,
                target, p.getInventory().countItem(Items.COBBLESTONE), p.getStats().getValue(Stats.ITEM_USED, Items.COBBLESTONE),
                place.detail());
        if (deny) {
            check(result == Skill.Outcome.FAILED && p.level().getBlockState(target).isAir(), "Protected cell changed");
            denied = true;
        } else {
            check(result == Skill.Outcome.SUCCESS && p.level().getBlockState(target).is(Blocks.COBBLESTONE),
                    "No paid support");
            placed = true;
        }
        checkCost(p);
    }

    private boolean lowerFace(EntityPlayerMPFake p) {
        var anchor = start.below(2);
        var hit = Sight.aim(p, anchor, Vec3.atCenterOf(anchor).add(0, 0, -.499), ClipContext.Fluid.ANY);
        return hit != null && hit.getDirection() == Direction.NORTH;
    }
}
