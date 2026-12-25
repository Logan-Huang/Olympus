package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.HeldKeys;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A long walk at a run lets go at once: when a mob takes over, when it is stopped, when the resident is starving or badly hurt,
 * and when night falls. Four residents run the same way at once, each is interrupted at another place of it: on the level,
 * going up, on top and going down. Afterwards the walk goes on and arrives. The scene lays the ground and sets the hunger, the
 * wounds and the clock, the shipped {@link Trek} does the rest.
 */
public final class TrekStopProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Apollo");
    /** More than the last stretch that a resident still walks in the dark. */
    private static final int FEET = -51, LENGTH = 64, LIMIT = 1_500;
    /** Blocks from the start at which each of them is interrupted. */
    private static final double[] AT = {9, 12.2, 15.5, 18.4};
    /** The longest a sprint jump may still be in the air, and the farthest it and the slide after it may carry the body. */
    private static final int AIR = 14;
    private static final double SLIDE = 4.5;

    private enum Case { RETREAT, STOP, STARVING, HURT, HUNGRY, NIGHT }

    private static final class Lane {
        String alias;
        BlockPos mark;
        Trek trek;
        int ticks, since;
        Vec3 cut;
        boolean ran, over;
        float health;
    }

    private final List<Lane> lanes = new ArrayList<>();
    private int waited, at, settle, turn;
    private boolean called;

    @Override public int limit() { return 30_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            for (var alias : CREW) command.accept("spawn " + alias);
            return false;
        }
        if (lanes.isEmpty()) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (list.getPlayerCount() < CREW.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            for (int i = 0; i < CREW.size(); i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
                var lane = new Lane();
                lane.alias = CREW.get(i);
                lane.mark = new BlockPos(-30 + 20 * i, FEET, -20);
                lanes.add(lane);
            }
            clock(server, false);
            stage(server);
            return false;
        }
        if (settle > 0) {
            settle--;
            return false;
        }
        turn++;
        for (int i = 0; i < lanes.size(); i++) if (!lanes.get(i).over) step(server, lanes.get(i), Case.values()[at], AT[i]);
        if (!lanes.stream().allMatch(l -> l.over)) return false;
        if (++at == Case.values().length) return true;
        stage(server);
        return false;
    }

    private void step(MinecraftServer server, Lane lane, Case scene, double where) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
        TwinStage.check(p != null, lane.alias + " has left");
        String who = scene + " " + lane.alias + " ";
        // Night falls for all at once. Whoever is to be farthest by then sets out first.
        if (scene == Case.NIGHT && lane.cut == null && turn <= 4 * (AT[AT.length - 1] - where)) return;
        var goal = lane.mark.offset(0, 0, LENGTH);
        if (lane.trek == null) lane.trek = Trek.to(goal, 2).wild(StockProbe.tasks().claims());
        TwinStage.check(++lane.ticks < LIMIT, who + "did not arrive, at " + p.position() + " " + lane.trek.detail());
        lane.ran |= p.isSprinting();
        if (lane.cut == null) {
            if (p.getZ() - lane.mark.getZ() - 0.5 < where) {
                TwinStage.check(lane.trek.tick(p) == Skill.Outcome.RUNNING, who + "ended before it was interrupted: " + lane.trek.detail());
                return;
            }
            TwinStage.check(lane.ran, who + "never ran");
            lane.cut = p.position();
            lane.health = p.getHealth();
            switch (scene) {
                case RETREAT -> TwinStage.check(lane.trek.yieldForRetreat(p), who + "did not let go");
                case STOP -> {
                    lane.trek.stop(p);
                    lane.trek = Trek.to(goal, 2).wild(StockProbe.tasks().claims());
                }
                case STARVING -> p.getFoodData().setFoodLevel(0);
                case HURT -> {
                    // Fed enough to walk and too little to heal, else it is well again after a second and rightly walks on.
                    p.getFoodData().setFoodLevel(17);
                    p.setHealth(lane.health = 5);
                }
                case HUNGRY -> p.getFoodData().setFoodLevel(6);
                case NIGHT -> {
                    clock(server, true);
                    for (var other : lanes) if (other.cut == null) {
                        other.cut = server.getPlayerList().getPlayerByName("AI." + other.alias).position();
                        other.health = 20;
                    }
                }
            }
            if (scene == Case.RETREAT || scene == Case.STOP) {
                released(p, who);
                return;
            }
        }
        lane.since++;
        double slid = p.position().subtract(lane.cut).horizontalDistance();
        switch (scene) {
            case RETREAT, STOP -> {
                // Whoever took over has the feet now. The walk does not get a tick.
                if (lane.since <= 40) {
                    released(p, who);
                    if (lane.since == 40) rested(p, who, slid);
                    return;
                }
            }
            case STARVING, HURT -> {
                if (lane.since <= 60) {
                    TwinStage.check(lane.trek.tick(p) == Skill.Outcome.RUNNING, who + "gave up: " + lane.trek.detail());
                    if (lane.since > AIR) released(p, who);
                    if (lane.since == 60) {
                        rested(p, who, slid);
                        p.getFoodData().setFoodLevel(20);
                        p.setHealth(20);
                    }
                    return;
                }
            }
            case HUNGRY -> {
                if (lane.since > AIR) TwinStage.check(!p.isSprinting(), who + "still runs with six food");
            }
            case NIGHT -> {
                var result = lane.trek.tick(p);
                TwinStage.check(result == Skill.Outcome.RUNNING, who + "gave up: " + lane.trek.detail());
                if (lane.since == AIR + 2) TwinStage.check(lane.trek.resting(), who + "walks on in the dark at " + p.position());
                // Longer would test the scene and not the walk: whoever sits in a hole without an order for 100 ticks is helped out of it.
                if (lane.since < 80) return;
                TwinStage.check(lane.trek.resting() && slid <= SLIDE, who + "left the place where it digs in, by " + slid);
                end(p, lane, who);
                return;
            }
        }
        var result = lane.trek.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        TwinStage.check(result == Skill.Outcome.SUCCESS, who + "did not go on: " + lane.trek.detail());
        end(p, lane, who);
    }

    private static void released(EntityPlayerMPFake p, String who) {
        var keys = (HeldKeys) Survival.inputs(p);
        TwinStage.check(keys.olympus$forward() == 0 && keys.olympus$strafing() == 0 && !p.isSprinting(), who + "still holds the keys at " + p.position());
    }

    private static void rested(EntityPlayerMPFake p, String who, double slid) {
        TwinStage.check(slid <= SLIDE && p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.01, who + "went on for " + slid + " blocks");
    }

    private static void end(EntityPlayerMPFake p, Lane lane, String who) {
        TwinStage.check(p.getHealth() >= lane.health, who + "was hurt on the way");
        LOG.info("LAB_RESULT scene=trekstop case={} ticks={} cutAt={}", who.trim(), lane.ticks, Math.round((lane.cut.z - lane.mark.getZ()) * 10) / 10.0);
        lane.trek.stop(p);
        lane.over = true;
    }

    private static void clock(MinecraftServer server, boolean night) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set " + (night ? 14000 : 1000));
    }

    /** Test staging only: a hill of two steps on the way, and everybody healthy and fed on the mark. */
    private void stage(MinecraftServer server) {
        settle = 20;
        turn = 0;
        for (var lane : lanes) {
            var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
            ServerLevel level = p.level();
            for (int x = -9; x <= 9; x++) for (int z = 11; z <= 19; z++) for (int y = 0; y < 2; y++)
                if (z >= 11 + 2 * y && z <= 19 - 2 * y) level.setBlock(lane.mark.offset(x, y, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(lane.mark), 0, 0);
            p.setDeltaMovement(Vec3.ZERO);
            p.setHealth(20);
            p.getFoodData().setFoodLevel(20);
            lane.trek = null;
            lane.cut = null;
            lane.ticks = lane.since = 0;
            lane.ran = lane.over = false;
        }
    }
}
