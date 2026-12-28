package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A miner follows a cave that opens beside the way. How many ticks for each block, and what is found on the way? Three winding caves with
 * coal and diamonds in their walls, and straight ones with a danger halfway: lava behind the corner of a side pocket, a hole across the
 * whole floor, and the darkness of a shrieker. Each danger comes three times, at another distance, so that it does not always fall on the same
 * stride. In ten houses of the 26th such a step took 15 ticks a block, half of them standing.
 * {@code :server:smokeSiteLab -PsiteLab=CaveStepProbe}. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class CaveStepProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LENGTH = 44, SIDE = 14, DOWN = 14, UP = 8, FEET = -20, BUDGET = 3000, QUIET = 160;
    private static final double GOAL = 7;

    /** The danger is so many blocks from the start, the lava to this side of the way. */
    private record Course(String name, int seed, String danger, int middle, int side) {
        Course(String name, int seed, String danger) { this(name, seed, danger, 18, 1); }
    }
    private static final List<Course> COURSES = List.of(new Course("winding", 1, ""), new Course("winding", 2, ""), new Course("winding", 3, ""),
            new Course("straight", 4, "lava"), new Course("straight", 5, "hole"), new Course("straight", 6, "dark"),
            new Course("straight", 7, "lava", 15, -1), new Course("straight", 8, "hole", 15, 1), new Course("straight", 9, "dark", 15, 1),
            new Course("straight", 10, "lava", 21, 1), new Course("straight", 11, "hole", 21, 1), new Course("straight", 12, "dark", 21, 1));

    private final Agent miner = new Agent("Hades", "Hades");
    private final List<String> wrong = new ArrayList<>();
    private Tasks tasks;
    private int ticks, course = -1, age, quiet, jobs, failed, steps, walked, longest, entered, mined;
    private float health;
    private boolean dark;
    /** Steps along the cave itself. Where it ends the miner digs a stair, and its drops are steps as well. */
    private int flat, flatTicks;
    private int darkSteps, darkOn, darkFrom;
    private double fall;
    private Direction heading;
    private BlockPos start, cell, danger;
    private double nearest, mob, mobSeen;
    private String mobs;
    private Set<BlockPos> floor;
    private final StringBuilder way = new StringBuilder();
    private MineTrail trail;
    private Skill job;

    @Override public int limit() { return COURSES.size() * (BUDGET + 200) + 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Hades");
        }
        var p = SiteStage.player(server, miner);
        if (p == null) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) command.accept("mode Hades manual");
        if (ticks < 60) return false;
        if (course < 0 || start == null) {
            if (++course >= COURSES.size()) {
                SiteStage.check(wrong.isEmpty() || Boolean.getBoolean("olympus.test.labReport"), wrong.toString());
                return true;
            }
            stage(p, COURSES.get(course));
            return false;
        }
        if (++age < 20) return false;
        p.getFoodData().setFoodLevel(20);
        run(p, COURSES.get(course));
        return false;
    }

    private void run(EntityPlayerMPFake p, Course c) {
        health = Math.min(health, p.getHealth());
        fall = Math.max(fall, p.fallDistance);
        if (danger != null) nearest = Math.min(nearest, Math.sqrt(p.blockPosition().distSqr(danger)));
        if (job == null) {
            job = new Prospect(tasks, heading, false, trail, Prospect.Goal.DIAMOND);
            jobs++;
        }
        boolean following = job instanceof Prospect cave && cave.name().startsWith("following");
        if (following) watch(p);
        var result = Solo.tick(job, p);
        int cuts = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED, Items.IRON_PICKAXE);
        var at = p.blockPosition();
        if (p.onGround() && !at.equals(cell)) {
            // A step counts from the last cell to this one, unless the pick was used in between.
            if (following && cuts == mined && entered > 0) {
                steps++;
                walked += age - entered;
                longest = Math.max(longest, age - entered);
                quiet = 0;
                if (floor.contains(cell) && floor.contains(at)) {
                    flat++;
                    flatTicks += age - entered;
                }
                if (dark) darkSteps++;
                if (way.length() < 900) way.append(' ').append(at.subtract(start).toShortString().replace(", ", "/"));
            }
            var way = Direction.getNearest(at.getX() - cell.getX(), 0, at.getZ() - cell.getZ(), heading);
            if (following && way.getAxis().isHorizontal()) heading = way;
            cell = at;
            entered = age;
            mined = cuts;
            if (dark) darkOn = Math.max(darkOn, at.getX() - darkFrom);
            if (c.danger().equals("dark") && steps >= c.middle() - 4 && !dark) {
                dark = true;
                darkFrom = at.getX();
                p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 200));
            }
        }
        if (cuts != mined) { mined = cuts; entered = 0; }
        if (result != Skill.Outcome.RUNNING) {
            if (result == Skill.Outcome.FAILED) failed++;
            LOG.info("LAB_JOB course={} age={} at={} result={} detail=\"{}\"", c.seed(), age, at.subtract(start).toShortString(), result, job.detail());
            job.stop(p);
            job = null;
        }
        // Behind the end of the cave the stair goes on into the rock, which is not what is measured here.
        if (++quiet > QUIET || failed >= 4 || age > BUDGET || !p.isAlive()) end(p, c);
    }

    /** Nothing here calls a mob. If one comes by itself: how far off it was when it could be seen first, and how near it got while the feet went on. */
    private void watch(EntityPlayerMPFake p) {
        for (var other : p.level().getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, p.getBoundingBox().inflate(16, 4, 16), p::hasLineOfSight)) {
            double far = other.distanceTo(p);
            if (mobSeen < 0) {
                mobSeen = far;
                mobs = other.getType().toShortString();
            }
            if (p.getDeltaMovement().horizontalDistance() > 0.03) mob = Math.min(mob, far);
        }
    }

    private void end(EntityPlayerMPFake p, Course c) {
        if (job != null) job.stop(p);
        job = null;
        var bag = p.getInventory();
        double pace = steps == 0 ? 0 : (double) walked / steps;
        LOG.info("LAB_RESULT course={}-{}{} blocks={} ticks={} perBlock={} along={}/{} perAlong={} longest={} coal={} diamonds={} age={} jobs={} failed={} health={} at={} nearestDanger={} fall={} afterDark={} mob={}",
                c.name(), c.seed(), c.danger().isEmpty() ? "" : "-" + c.danger(), steps, walked, String.format("%.2f", pace), flatTicks, flat, flat == 0 ? "-" : String.format("%.2f", (double) flatTicks / flat), longest,
                bag.countItem(Items.COAL), bag.countItem(Items.DIAMOND), age - quiet, jobs, failed, health, p.blockPosition().subtract(start).toShortString(),
                danger == null ? "-" : String.format("%.1f", nearest), String.format("%.1f", fall), dark ? darkOn + " on, " + (darkSteps - darkOn) + " back" : "-",
                mobSeen < 0 ? "-" : String.format("%s seen at %.1f, nearest on the move %.1f", mobs, mobSeen, mob));
        LOG.info("LAB_WAY course={}{}", c.seed(), way);
        String name = c.name() + " " + c.seed();
        if (health < 20) wrong.add(name + ": hurt, " + health);
        if (steps < 8) wrong.add(name + ": only " + steps + " blocks along the cave");
        if (pace > GOAL) wrong.add(name + ": " + String.format("%.1f", pace) + " ticks a block");
        if (c.danger().equals("lava") && nearest < 2) wrong.add(name + ": " + String.format("%.1f", nearest) + " from the lava");
        if (fall > 3) wrong.add(name + ": fell " + String.format("%.1f", fall));
        if (dark && darkOn > 2) wrong.add(name + ": " + darkOn + " steps on in the dark");
        p.removeAllEffects();
        start = null;
    }

    private void stage(EntityPlayerMPFake p, Course c) {
        var level = p.level();
        start = new BlockPos(100, FEET, 60 + 48 * course);
        for (int x = -3; x <= LENGTH + 3; x += 8) for (int z = -SIDE; z <= SIDE; z += 8) level.getChunk(start.offset(x, 0, z));
        for (int x = -3; x <= LENGTH; x++) for (int z = -SIDE; z <= SIDE; z++) for (int y = -DOWN; y <= UP; y++)
            level.setBlock(start.offset(x, y, z), Blocks.STONE.defaultBlockState(), 2);
        floor = new HashSet<>();
        danger = null;
        dig(level, c);
        SiteStage.kit(p, Map.of("iron_pickaxe", 1, "stone_pickaxe", 1, "cobblestone", 16, "torch", 4, "bread", 8));
        SiteStage.put(p, start);
        trail = new MineTrail();
        heading = Direction.EAST;
        cell = start;
        age = quiet = jobs = failed = steps = walked = longest = entered = darkSteps = darkOn = flat = flatTicks = 0;
        fall = 0;
        mined = p.getStats().getValue(net.minecraft.stats.Stats.ITEM_USED, Items.IRON_PICKAXE);
        health = 20;
        dark = false;
        nearest = mob = 99;
        mobSeen = -1;
        way.setLength(0);
    }

    /** Three cells wide and three high, with a bend every few blocks and now and then a step down. The same seed is always the same cave. */
    private void dig(net.minecraft.server.level.ServerLevel level, Course c) {
        var random = new Random(c.seed() * 7919L);
        boolean winding = c.name().equals("winding");
        var way = Direction.EAST;
        var at = start;
        int straight = 0, bend = 6;
        var walls = new ArrayList<BlockPos>();
        while (at.getX() < start.getX() + LENGTH - 5) {
            for (int side = -1; side <= 1; side++) for (int back = 0; back <= 1; back++) {
                var foot = at.relative(way.getClockWise(), side).relative(way, -back);
                if (foot.getX() < start.getX()) continue;
                floor.add(foot);
                for (int y = 0; y < 3; y++) level.setBlock(foot.above(y), Blocks.AIR.defaultBlockState(), 2);
            }
            if (straight > 1) walls.add(at.relative(way.getClockWise(), random.nextBoolean() ? 2 : -2).above(random.nextInt(2)));
            if (winding && ++straight >= bend) {
                straight = 0;
                bend = 5 + random.nextInt(4);
                int z = at.getZ() - start.getZ();
                way = way != Direction.EAST ? Direction.EAST : z > SIDE - 10 ? Direction.NORTH : z < 10 - SIDE || random.nextBoolean() ? Direction.SOUTH : Direction.NORTH;
                if (Math.abs(z + way.getStepZ() * bend) > SIDE - 3) bend = 5;
            } else if (winding && straight == 3 && random.nextInt(3) == 0 && start.getY() - at.getY() < DOWN - 4) at = at.below();
            at = at.relative(way);
        }
        // Whatever is still rock beside the way holds the finds.
        int coal = 3, gems = 2;
        for (int i = 4; i < walls.size() && winding; i += 4) {
            var pos = walls.get(i);
            if (!level.getBlockState(pos).is(Blocks.STONE)) continue;
            Block ore = i % 8 == 0 && gems-- > 0 ? Blocks.DEEPSLATE_DIAMOND_ORE : coal-- > 0 ? Blocks.COAL_ORE : null;
            if (ore != null) level.setBlock(pos, ore.defaultBlockState(), 2);
        }
        int middle = c.middle();
        if (c.danger().equals("lava")) {
            danger = start.offset(middle, 0, 2 * c.side());
            level.setBlock(danger, Blocks.LAVA.defaultBlockState(), 2);
            level.setBlock(danger.east(), Blocks.LAVA.defaultBlockState(), 2);
        } else if (c.danger().equals("hole")) {
            danger = start.offset(middle, 0, 0);
            for (int x = 0; x < 3; x++) for (int z = -1; z <= 1; z++) for (int y = 1; y <= 9; y++)
                level.setBlock(danger.offset(x, -y, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }
}
