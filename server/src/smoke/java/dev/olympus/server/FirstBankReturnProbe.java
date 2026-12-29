package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable site return. The first Walk must itself swim before facing either of the two high footfalls. */
public final class FirstBankReturnProbe implements SiteLab {
    private static final int LIMIT = 1_600;
    private static final float HEALTH = 11.33f;
    private static final Field CHILD = field(MaterialTrip.class, "child"), STALLS = field(MaterialTrip.class, "stalls");
    private static final Field GOAL = field(Walk.class, "goal"), SWIM = field(Walk.class, "swim");
    private final List<Lane> lanes = List.of(new Lane("Atlas", 136, false), new Lane("Hermes", 200, true));
    private int stage;

    @Override public int limit() { return LIMIT + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (stage == 0) {
            for (var lane : lanes) command.accept("spawn " + lane.agent.alias());
            stage++;
            return false;
        }
        if (stage == 1 && !SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
        try {
            for (var lane : lanes) {
                if (lane.done) continue;
                var p = SiteStage.player(server, lane.agent);
                check(p != null && p.isAlive() && Survival.allowed(lane.agent, p), "Lost " + lane.agent);
                if (stage == 1) {
                    command.accept("mode " + lane.agent.alias() + " manual");
                    command.accept("combat " + lane.agent.alias() + " false");
                }
                if (stage <= 32) lane.row(p.level(), stage - 6);
                if (stage == 33) {
                    SiteStage.kit(p, Map.of());
                    SiteStage.put(p, lane.home);
                }
                if (stage == 55) lane.stageReturn(p);
                if (stage >= 75) lane.tick(p);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        stage++;
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        for (var lane : lanes) check(lane.passed, "Unexpected first bank outcome, sealed=" + lane.sealed);
        return true;
    }

    private static final class Lane {
        final Agent agent;
        final boolean sealed;
        final BlockPos bank, turn, slope, ridge, home;
        SchematicBuild site;
        MaterialTrip trip;
        Walk walk;
        Swim swim;
        int age, damage, mined, walks, wet, landed, rise;
        boolean midstream, climbed, triedRidge, triedHome, passed, done;

        Lane(String name, int z, boolean sealed) {
            agent = new Agent(name, name);
            this.sealed = sealed;
            bank = new BlockPos(200, 63, z);
            turn = bank.offset(-18, 0, 3);
            slope = bank.offset(2, 5, 1);
            ridge = bank.offset(1, 10, 6);
            home = ridge.south(16);
        }

        // Synthetic geometry only. The first five steps run south. Turn back along the shelf
        // to reach the second flight farther east. Close only the first rise in the control.
        void row(ServerLevel level, int z) {
            for (int x = -21; x <= 11; x++) {
                var at = bank.offset(x, 0, z);
                boolean rim = x == -21 || x == 11 || z == -5 || z == 26;
                boolean water = !rim && x < 0 && !at.equals(turn);
                int height;
                if (rim) height = 14;
                else if (x < 0) height = 0;
                else if (z >= 6) height = 10;
                else if (x < 2) height = sealed && z == 1 ? 5 : Math.max(0, z);
                else if (x < 4) height = 5;
                else height = 5 + Math.max(0, z - 1);
                for (int y = -4; y < height; y++) {
                    var block = water && y > -4 ? Blocks.WATER : Blocks.STONE_BRICKS;
                    level.setBlock(at.above(y), block.defaultBlockState(), 2);
                }
            }
        }

        // Test-only outbound history. No failures, crossing, bank choice or movement are injected.
        @SuppressWarnings("unchecked")
        void stageReturn(EntityPlayerMPFake p) throws ReflectiveOperationException {
            check(p.onGround() && home.equals(p.blockPosition()), "Missing departure " + home);
            var tasks = StockProbe.tasks();
            var corner = home.east(8).below(2);
            var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                    new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
            var plan = SchematicPlan.analyze("Studio-Site-first-bank.schem", model, List.of(), Map.of());
            site = new SchematicBuild(plan, corner, List.of(agent), tasks, null, List.of(), null);
            tasks.claims().reserveYard(site, site.area());
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 45, corner, corner.above(2), 0);
            var trail = (List<BlockPos>) field(MaterialTrip.class, "path").get(trip);
            check(field(MaterialTrip.class, "site").get(trip) == site && trail.equals(List.of(home))
                    && STALLS.getInt(trip) == 0, "Missing empty site expedition");
            trail.addAll(List.of(ridge, slope, turn));
            field(MaterialTrip.class, "returning").setBoolean(trip, true);
            SiteStage.put(p, turn);
            p.setHealth(HEALTH);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS);
        }

        void tick(EntityPlayerMPFake p) throws IllegalAccessException {
            var feet = p.blockPosition();
            boolean dry = p.onGround() && !p.isInLiquid();
            int logs = p.getInventory().countItem(Items.SPRUCE_LOG);
            check(p.getHealth() == HEALTH && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS) == mined
                    && p.getAirSupply() >= SwimPlan.SAFE_FLOOR && p.getInventory().isEmpty(), "Unsafe return at " + feet);
            if (++age == 1) check(dry && turn.equals(feet) && bank.equals(WaterCrossing.bank(p,
                    bank.getX(), bank.getZ(), bank.getY() - 1)), "Setup lacks a visible dry bank from " + feet);
            var result = Solo.tick(trip, p);
            var child = CHILD.get(trip);
            check(child == null || child instanceof Walk, "Unexpected return action " + child);
            if (child instanceof Walk next && next != walk) {
                walk = next;
                var goal = BlockPos.containing((Vec3) GOAL.get(walk));
                triedRidge |= ridge.equals(goal);
                triedHome |= home.equals(goal);
                Olympus.LOG.info("FIRST_BANK_WALK sealed={} age={} n={} at={} goal={} misses={} hp={} logs={}",
                        sealed, age, ++walks, feet, goal, STALLS.getInt(trip), p.getHealth(), logs);
                check(walks == 1 ? slope.equals(goal) : landed > 0, "Wrong initial goal or retry before landing");
            }
            var current = child == null ? null : (Swim) SWIM.get(child);
            if (current != null && current != swim) {
                check(walks == 1 && swim == null && dry && turn.equals(feet) && bank.equals(current.exit()),
                        "Missing first bank or repeated crossing from " + feet + " to " + current.exit());
                swim = current;
            }
            if (p.isInWater()) {
                check(current != null && Swim.deliberate(p) && landed == 0, "Unplanned swim at " + feet);
                wet++;
                if (Math.abs(feet.getX() - bank.getX() + 9) <= 2) midstream = true;
            }
            if (swim != null && current == null && landed == 0) {
                check(walks == 1 && midstream && dry && bank.equals(feet) && bank.equals(swim.exit())
                        && swim.detail().startsWith("out of the water at ") && swim.lowestAir() >= SwimPlan.SAFE_FLOOR,
                        "No actual dry arrival at first bank " + feet + " " + swim.detail());
                landed = age;
                var step = bank.south().above();
                boolean tread = step.equals(WaterCrossing.bank(p, step.getX(), step.getZ(), bank.getY()));
                Olympus.LOG.info("FIRST_BANK_LANDED sealed={} age={} at={} wet={} air={} hp={} visibleTread={}",
                        sealed, age, feet, wet, swim.lowestAir(), p.getHealth(), tread);
                check(tread != sealed, "Unexpected side tread from " + feet + " sealed=" + sealed);
            }
            if (landed > 0 && dry && feet.getY() > bank.getY()) {
                if (rise == 0) {
                    rise = age;
                    Olympus.LOG.info("FIRST_BANK_RISE sealed={} age={} at={} hp={}", sealed, age, feet, p.getHealth());
                }
                if (feet.getY() >= ridge.getY()) climbed = true;
            }
            if (result == Skill.Outcome.RUNNING && age < LIMIT) return;
            trip.stop(p);
            StockProbe.tasks().claims().releaseYard(site);
            check(landed > 0, "First-leg swim not demonstrated " + trip.detail());
            boolean arrived = home.distSqr(feet) <= 9;
            int misses = STALLS.getInt(trip);
            passed = dry && trip.homebound() && result == Skill.Outcome.FAILED && logs == 0 && (sealed
                    ? !arrived && rise == 0 && misses >= 2 && misses <= 5
                    && trip.detail().equals("return route blocked without spruce_log")
                    : arrived && climbed && trip.detail().startsWith("returned without spruce_log from "));
            done = true;
            Olympus.LOG.info("LAB_RESULT first-bank sealed={} age={} landed={} rise={} walks={} misses={} ridgeGoal={} "
                            + "homeGoal={} at={} hp={} gained={} arrived={} result={} passed={} detail={}",
                    sealed, age, landed, rise, walks, misses, triedRidge, triedHome, feet, p.getHealth(), logs,
                    arrived, result, passed, trip.detail());
        }
    }

    private static Field field(Class<?> type, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
