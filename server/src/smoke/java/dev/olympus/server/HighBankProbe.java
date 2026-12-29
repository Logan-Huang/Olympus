package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Four fresh timber walks in a disposable world. Only the launch height and bank closure vary. */
public final class HighBankProbe implements SiteLab {
    private static final int WATER = 62, HALF = 7, END = 46, LIMIT = 1_200;
    private static final String SCENE = System.getProperty("olympus.test.labCase", "");
    private static final int FORWARD = SCENE.equals("offCenterWest") ? -1 : 1;
    private static final boolean OFF_CENTER = FORWARD < 0 || SCENE.equals("offCenter");
    private final List<Lane> lanes = List.of(new Lane("Atlas", 160, 1, false), new Lane("Hermes", 192, 2, false),
            new Lane("Athena", 224, 1, true), new Lane("Artemis", 256, 2, true));
    private int stage;

    @Override public int limit() { return LIMIT + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (stage == 0) {
            check(level.getSeed() == 20261217L && level.getOverworldClockTime() % 24000 < 12000, "Use daylight SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            server.tickRateManager().setTickRate(100);
            for (var lane : lanes) {
                command.accept("spawn " + lane.agent.alias());
                command.accept("mode " + lane.agent.alias() + " manual");
            }
            stage++;
            return false;
        }
        if (stage == 1 && !SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
        int x = stage - HALF - 1;
        for (var lane : lanes) {
            if (lane.done) continue;
            if (x <= END) {
                lane.row(level, x);
                continue;
            }
            var p = SiteStage.player(server, lane.agent);
            check(p != null && p.isAlive() && Survival.allowed(lane.agent, p), "Lost " + lane.agent);
            if (x == END + 1) {
                SiteStage.kit(p, Map.of());
                if (OFF_CENTER) {
                    // Disposable initial stance only. Keep the original settling time and inputs.
                    p.snapTo(lane.origin());
                    p.setDeltaMovement(Vec3.ZERO);
                    p.connection.resetPosition();
                } else SiteStage.put(p, lane.start);
            } else if (x > END + 30) {
                if (lane.walk != null) lane.observe(p);
                else if (p.onGround() && NavigationTerrain.loaded(level, lane.start, lane.goal)) lane.launch(p);
                else check(x < END + 300, "Unsettled start or unloaded lane " + lane.start);
            }
        }
        stage++;
        // Let the comparison and both refusals finish even if one open walk declined its crossing.
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        for (var lane : lanes) check(lane.passed, "Unexpected high bank result " + lane.agent + " at " + lane.start);
        return true;
    }

    private static final class Lane {
        final Agent agent;
        final boolean sealed;
        final BlockPos start, bank, goal;
        final UUID job = UUID.randomUUID();
        Walk walk;
        Swim swim;
        Tasks.Completion result;
        Vec3 previous;
        int age, damage, mined, launch, wet, landed, air;
        boolean midstream, done, passed, choiceSeen, moved;

        Lane(String name, int z, int rise, boolean sealed) {
            agent = new Agent(name, name);
            this.sealed = sealed;
            var surface = new BlockPos(192, WATER + 1, z);
            start = surface.above(rise);
            bank = surface.offset(12 * FORWARD, 0, 0);
            goal = surface.offset(40 * FORWARD, 0, 0); // An ordinary long walk with no water waypoint.
        }

        Vec3 origin() {
            // Mirror the channel only. The worker stays closer to the east edge of the post.
            return OFF_CENTER ? new Vec3(start.getX() + .758, start.getY(), start.getZ() + .531)
                    : Vec3.atBottomCenterOf(start);
        }

        // Record what actually stopped each lower look, including a hit on the launch post itself.
        void edges(EntityPlayerMPFake p) {
            for (var side : Direction.Plane.HORIZONTAL) {
                WaterCrossing.lowerHit(p.position(), start.relative(side), aim -> {
                    var hit = SkyView.clip(p, p.getEyePosition(), aim);
                    check(hit != null, "Unloaded edge " + side + " from " + p.position());
                    boolean block = hit.getType() == HitResult.Type.BLOCK;
                    boolean post = block && hit.getBlockPos().equals(start.below());
                    boolean water = block && p.level().getBlockState(hit.getBlockPos()).is(Blocks.WATER);
                    Olympus.LOG.info("HIGH_BANK_EDGE agent={} age={} feet={} side={} aim={} type={} at={} face={} "
                                    + "point={} post={} water={}", agent.alias(), age, p.position(), side, aim,
                            hit.getType(), hit.getBlockPos(), hit.getDirection(), hit.getLocation(), post, water);
                    return hit;
                });
            }
        }

        // Fixture only. Three source layers, a single dry post and no other low rim to walk around.
        void row(ServerLevel level, int x) {
            for (int z = -HALF; z <= HALF; z++) {
                var at = start.offset(x * FORWARD, 0, z);
                boolean wall = Math.abs(z) == HALF || x == -HALF || x == END || sealed && x == 12;
                boolean post = x == 0 && z == 0;
                int top = wall ? WATER + 7 : post ? start.getY() - 1 : WATER;
                for (int y = WATER - 3; y <= top; y++) {
                    boolean source = !wall && !post && x < 12 && y > WATER - 3;
                    level.setBlock(at.atY(y), (source ? Blocks.WATER : Blocks.STONE_BRICKS).defaultBlockState(), 2);
                }
            }
        }

        // Observe the original straight entry rays up to the first miss or water hit. No route is
        // requested here. The independent downward sight and dry bank observation never feed the walk.
        void launch(EntityPlayerMPFake p) {
            var feet = p.position();
            check(feet.equals(origin()) && !p.isInLiquid() && p.getInventory().isEmpty()
                    && p.getHealth() == p.getMaxHealth() && p.getAirSupply() == SwimPlan.MAX_AIR,
                    "Invalid empty launch at " + feet);
            if (OFF_CENTER) edges(p);
            var eye = p.getEyePosition();
            var bearing = Vec3.atBottomCenterOf(goal).subtract(feet).horizontal().normalize();
            for (int k = 1; k <= 4; k++) {
                var cell = BlockPos.containing(feet.add(bearing.scale(k)));
                var end = Vec3.atBottomCenterOf(cell).add(0, -1.6, 0);
                var ray = SkyView.clip(p, eye, end);
                check(ray != null, "Unloaded short look at " + feet);
                boolean hit = ray.getType() == HitResult.Type.BLOCK;
                boolean water = hit && p.level().getBlockState(ray.getBlockPos()).is(Blocks.WATER);
                Olympus.LOG.info("HIGH_BANK_SHORT agent={} feet={} k={} end={} type={} point={} water={} post={}",
                        agent.alias(), feet, k, end, ray.getType(), ray.getLocation(), water,
                        hit && ray.getBlockPos().equals(start.below()));
                if (!hit || water) break;
            }
            var seen = SkyView.clip(p, eye, feet.add(3 * FORWARD, -2.2, 0));
            check(seen != null && seen.getType() == HitResult.Type.BLOCK && !seen.isInside()
                    && seen.getBlockPos().getY() == WATER && (seen.getBlockPos().getX() - start.getX()) * FORWARD > 0,
                    "Missing visible water ahead from " + feet);
            var state = p.level().getBlockState(seen.getBlockPos());
            double drop = feet.y - seen.getLocation().y;
            var exit = WaterCrossing.bank(p, bank.getX(), bank.getZ(), WATER);
            Olympus.LOG.info("HIGH_BANK_SIGHT agent={} sealed={} feet={} eye={} water={} drop={} bank={} goal={}",
                    agent.alias(), sealed, feet, eye, seen.getLocation(), drop, exit, goal);
            check(state.is(Blocks.WATER) && state.getFluidState().isSource() && drop > 0 && drop <= 2.2
                    && !Protection.blocked(p.level(), seen.getBlockPos()) && (sealed ? exit == null : bank.equals(exit)),
                    "Unexpected source or bank from " + feet);
            previous = feet;
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
            mined = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS);
            air = p.getAirSupply();
            var tasks = StockProbe.tasks();
            walk = new Walk(goal, 2).timberTrip(start, tasks.claims());
            tasks.start(agent, p, job, walk, completion -> result = completion);
        }

        void observe(EntityPlayerMPFake p) {
            age++;
            var feet = p.blockPosition();
            boolean dry = p.onGround() && !p.isInLiquid();
            air = Math.min(air, p.getAirSupply());
            check(p.position().distanceToSqr(previous) < 4 && air >= SwimPlan.SAFE_FLOOR && !p.isInLava()
                    && p.getInventory().isEmpty() && p.getHealth() == p.getMaxHealth() && p.hurtTime == 0
                    && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.STONE_BRICKS) == mined,
                    "Unsafe timber walk " + agent + " at " + p.position());
            Swim current = field(Walk.class, walk, "swim");
            if (FORWARD < 0 && !moved && !previous.equals(p.position())) {
                moved = true;
                Olympus.LOG.info("HIGH_BANK_MOVE agent={} age={} from={} to={} dry={} swim={} detail={}",
                        agent.alias(), age, previous, p.position(), dry, current != null, walk.detail());
            }
            previous = p.position();
            if (OFF_CENTER && !choiceSeen && (current != null || result != null || field(Walk.class, walk, "shelf") != null)) {
                choiceSeen = true;
                Olympus.LOG.info("HIGH_BANK_CHOICE agent={} age={} feet={} detail={}",
                        agent.alias(), age, p.position(), walk.detail());
                if (dry && start.equals(feet) && !p.position().equals(origin())) edges(p);
            }
            if (current != null && current != swim) {
                check(swim == null && !sealed && dry && start.equals(feet) && bank.equals(current.exit()),
                        "Unexpected launch " + feet + " to " + current.exit());
                swim = current;
                launch = age;
                Olympus.LOG.info("HIGH_BANK_LAUNCH agent={} age={} feet={} exit={}", agent.alias(), age, feet, swim.exit());
            }
            if (swim == null) check(dry && start.equals(feet), "Unplanned descent " + agent + " at " + feet);
            if (p.isInWater()) {
                check(current != null && Swim.deliberate(p) && landed == 0, "Unplanned water entry at " + feet);
                if (++wet == 1) Olympus.LOG.info("HIGH_BANK_WET agent={} age={} feet={}", agent.alias(), age, p.position());
                if (Math.abs(feet.getX() - start.getX() - 6 * FORWARD) <= 1) midstream = true;
            }
            if (swim != null && current == null && landed == 0) {
                check(midstream && dry && bank.equals(feet) && bank.equals(swim.exit())
                        && swim.detail().startsWith("out of the water at ") && swim.lowestAir() >= SwimPlan.SAFE_FLOOR,
                        "No real dry arrival " + agent + " at " + feet + " " + swim.detail());
                landed = age;
                Olympus.LOG.info("HIGH_BANK_LAND agent={} age={} feet={} wet={} air={}", agent.alias(), age, feet, wet, air);
            }
            if (result == null) check(StockProbe.tasks().current(agent, job), "Lost walk for " + agent);
            if (result == null && age < LIMIT) return;
            done = true;
            // A failed peek can end on the same post with a different view over its lip.
            if (FORWARD < 0 && moved && swim == null && dry && start.equals(feet)) edges(p);
            passed = result != null && result.id().equals(job) && (sealed
                    ? swim == null && wet == 0 && dry && start.equals(feet) && result.status().equals("failed")
                            && walk.obstructed() && result.detail().contains("no visible route")
                    : launch > 0 && wet > 0 && midstream && landed > launch && result.status().equals("succeeded")
                            && Walk.arrived(p.position(), Vec3.atBottomCenterOf(goal), 2));
            Olympus.LOG.info("HIGH_BANK_RESULT agent={} sealed={} start={} age={} launch={} wet={} mid={} landed={} "
                            + "feet={} hp={} air={} passed={} result={}", agent.alias(), sealed, start, age, launch,
                    wet, midstream, landed, p.position(), p.getHealth(), air, passed, result);
        }
    }
}
