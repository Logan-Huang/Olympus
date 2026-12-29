package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A capped wet recess and a clear south step are hypotheses, not a terrain reconstruction. */
public final class HolePocketProbe implements SiteLab {
    private enum Scene { TWO_CELLS, DRY_STEP, ONE_CELL }
    private final List<Trial> trials = List.of(new Trial("Atlas", 200, Scene.TWO_CELLS),
            new Trial("Persephone", 232, Scene.DRY_STEP), new Trial("Hermes", 264, Scene.ONE_CELL));
    private final List<Agent> crew = trials.stream().map(t -> t.agent).toList();
    private Tasks tasks;
    private Reflexes reflexes;
    private int ticks, drop;

    @Override public int limit() { return 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var a : crew) command.accept("spawn " + a.alias());
            return false;
        }
        if (tasks == null) {
            if (!SiteStage.here(server, crew)) return false;
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            tasks = StockProbe.tasks();
            for (var t : trials) {
                command.accept("mode " + t.agent.alias() + " manual");
                command.accept("combat " + t.agent.alias() + " false");
                t.stage(SiteStage.player(server, t.agent));
            }
            return false;
        }
        if (drop == 0) {
            if (!SiteStage.here(server, crew)) return false;
            for (var t : trials) if (!NavigationTerrain.loaded(server.overworld(), t.start, t.step)) return false;
            for (var t : trials) t.enter(SiteStage.player(server, t.agent));
            drop = ticks;
            return false;
        }
        for (var t : trials) if (!t.done) t.observe(SiteStage.player(server, t.agent), ticks - drop);
        if (trials.stream().anyMatch(t -> !t.done)) return false;
        for (var t : trials) check(t.passed(), "Unexpected pocket outcome for " + t.agent.alias() + ", see POCKET_RESULT");
        return true;
    }

    private final class Trial {
        final Agent agent;
        final BlockPos start, step;
        final Scene scene;
        final boolean open;
        HoleExit attempt;
        int wet, surface, seen, held, refused, resumed, lastSwim, landing, dry;
        boolean viewed, matches, done;

        Trial(String name, int x, Scene scene) {
            agent = new Agent(name, name);
            start = new BlockPos(x, SiteStage.FLOOR - 1, 216);
            step = start.south().above();
            this.scene = scene;
            open = scene == Scene.DRY_STEP;
        }

        void stage(EntityPlayerMPFake p) {
            var level = p.level();
            level.getChunkAt(start);
            var wall = Blocks.COBBLESTONE.defaultBlockState();
            var water = Blocks.WATER.defaultBlockState();
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= (open ? 0 : 2); z++)
                for (int y = 0; y <= 2; y++) level.setBlock(start.offset(x, y, z), wall, 2);
            level.setBlock(start.below(), water, 2);
            level.setBlock(start, water, 2);
            level.setBlock(start.above(), Blocks.AIR.defaultBlockState(), 2);
            if (open) {
                level.setBlock(start.above(2), Blocks.AIR.defaultBlockState(), 2);
                level.setBlock(step.below(), wall, 2);
            } else if (scene == Scene.TWO_CELLS) {
                // A falling column beside the swimmer, with an air space under the cap.
                level.setBlock(step.below(), water, 2);
                level.setBlock(step, water.setValue(LiquidBlock.LEVEL, 8), 2);
                level.setBlock(step.above(), water, 2);
            } else {
                // The higher southern water feeds a shallow flow across the swimmer's column.
                // Its surface can hide low faces while the stair's south recess leaves an upward sight line.
                level.setBlock(start.above(2), SiteStage.state("cobblestone_stairs[facing=north,half=top,shape=straight]"), 2);
                for (int y = -1; y <= 1; y++) level.setBlock(step.above(y), water, 2);
                level.setBlock(start.above(), water.setValue(LiquidBlock.LEVEL, 1), 2);
                level.scheduleTick(start.above(), Fluids.WATER, 1);
            }
            SiteStage.put(p, start.north(5).above());
            SiteStage.kit(p, Map.of("cobblestone", 814, "diamond", 5, "diamond_pickaxe", 1));
            Olympus.LOG.info("POCKET_SETUP agent={} scene={} start={}", agent.alias(), scene, start);
        }

        void enter(EntityPlayerMPFake p) {
            if (scene != Scene.ONE_CELL) {
                SiteStage.put(p, start);
                return;
            }
            // At the north wall and under the cap, using the actual body dimensions for the
            // observed fractions Y .20000005 and Z .30000001. No pose or input changes thereafter.
            p.snapTo(new Vec3(start.getX() + 0.5, start.getY() + 2.0 - p.getBbHeight(), start.getZ() + p.getBbWidth() / 2.0));
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
        }

        // One fresh, resident-visible survey. No fixture cells are passed to the planner.
        void view(EntityPlayerMPFake p, int age) {
            var feet = HoleSight.feet(p);
            var sight = new HoleSight(p);
            var pocket = HolePlan.pocket(sight, HoleSight.at(feet));
            var walls = new StringBuilder();
            boolean unknownFeet = true;
            for (var side : Direction.Plane.HORIZONTAL) {
                var at = feet.relative(side);
                unknownFeet &= sight.kind(at) == HolePlan.Kind.UNKNOWN;
                walls.append(' ').append(side.getName()).append('=').append(sight.kind(at))
                        .append('/').append(sight.kind(at.above())).append('/').append(sight.kind(at.above(2)));
            }
            viewed = true;
            matches = switch (scene) {
                case ONE_CELL -> pocket.cells().size() == 1 && unknownFeet
                        && HoleSight.feet(p).equals(start);
                case TWO_CELLS -> pocket.cells().size() == 2 && pocket.doubt() && sight.kind(feet.south()) == HolePlan.Kind.WET;
                case DRY_STEP -> true;
            };
            Olympus.LOG.info("POCKET_VIEW agent={} tick={} at={} own={}/{}/{} cells={} doubt={}{}",
                    agent.alias(), age, p.position(), sight.kind(feet), sight.kind(feet.above()), sight.kind(feet.above(2)),
                    pocket.cells().size(), pocket.doubt(), walls);
        }

        // The displayed SURFACE state can persist throughout the climb. Read the actual
        // wet escape stamp to check whether the swimmer kept receiving control.
        int swimTick() {
            Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
            var state = states.get(agent);
            EmergencyExit exit = field(state.getClass(), state, "exit");
            EmergencyExit.WaterRecovery recovery = field(EmergencyExit.class, exit, "recovery");
            EmergencyExit.WaterRecovery.Window w = field(EmergencyExit.WaterRecovery.class, recovery, "current");
            return w == null ? -1 : w.last;
        }

        void observe(EntityPlayerMPFake p, int age) {
            var bag = p.getInventory();
            check(tasks.job(agent) == null && p.isAlive() && p.getHealth() == p.getMaxHealth() && p.hurtTime == 0
                    && p.getAirSupply() > 100 && bag.countItem(Items.COBBLESTONE) == 814
                    && bag.countItem(Items.DIAMOND) == 5 && bag.countItem(Items.DIAMOND_PICKAXE) == 1
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COBBLESTONE) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.COBBLESTONE) == 0,
                    "Unsafe swim or changed cargo at " + p.position());
            var delta = p.position().subtract(Vec3.atBottomCenterOf(start));
            // A swimmer under a lid feels about for a way out. It stays in its own cell, and what it sees and says from there is the same.
            check((open ? delta.horizontalDistance() <= 4 : p.getBlockX() == start.getX() && p.getBlockZ() == start.getZ()) && delta.y >= -1 && delta.y <= 2,
                    "Left the trial at " + p.position());
            String state = reflexes.state(agent);
            if (state.equals("survival SURFACE")) surface++;
            if (p.isInWater()) {
                wet++;
                if (!p.isUnderWater() && p.getEyePosition().y >= step.getY()) {
                    if (!viewed && (open || age >= 20)) view(p, age);
                    int top = WaterCrossing.waterTop(p);
                    if (seen == 0 && top == step.getY() - 1
                            && step.equals(WaterCrossing.bank(p, step.getX(), step.getZ(), top))) seen = age;
                }
            }
            if (tasks.climbsOut(agent) && attempt == null) {
                Map<UUID, ?> bodies = field(HoleWatch.class, null, "BODIES");
                var body = bodies.get(agent.id());
                attempt = field(body.getClass(), body, "exit");
                held = age;
                lastSwim = swimTick();
            }
            if (attempt != null && tasks.climbsOut(agent))
                check(lastSwim >= 0 && swimTick() == lastSwim, "Water escape ran while the climb was held");
            if (attempt != null && !tasks.climbsOut(agent) && refused == 0) {
                check(tasks.shutIn(p) && HoleExit.SHUT.equals(attempt.detail())
                        && attempt.cuts() == 0 && attempt.placed() == 0, "Unexpected exit " + attempt.detail());
                refused = age;
            }
            if (refused > 0 && age > refused && resumed == 0 && swimTick() > lastSwim) resumed = age;
            boolean grounded = wet > 0 && p.onGround() && !p.isInLiquid();
            if (grounded && landing == 0) {
                check(p.getBlockX() == step.getX() && p.getY() == step.getY()
                        && p.getBoundingBox().maxZ > step.getZ(), "Unexpected landing " + p.position());
                landing = age;
            }
            dry = grounded && state.isEmpty() ? dry + 1 : 0;
            done = age >= 480 || dry >= 4 || resumed > 0;
            if (done) Olympus.LOG.info("POCKET_RESULT agent={} scene={} viewMatch={} plannedCells={} ticks={} wet={} "
                            + "surface={} seen={} held={} refused={} resumed={} landing={} dry={} hp={} cargoIntact=true at={}",
                    agent.alias(), scene, matches, attempt == null ? 0 : attempt.hole().size(), age, wet, surface,
                    seen, held, refused, resumed, landing, dry, p.getHealth(), p.position());
        }

        boolean passed() {
            return viewed && matches && wet > 0 && surface > 0 && (open
                    ? seen > 0 && landing > seen && dry >= 4 && held == 0
                    : held > 0 && refused > held && resumed > refused && landing == 0 && seen == 0
                            && attempt.hole().size() == (scene == Scene.ONE_CELL ? 1 : 2));
        }
    }
}
