package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Two independent, identical one-step exits. Only the second pair of openings has vines. */
public final class VineExitProbe implements SiteLab {
    private static final List<Agent> PAIR = List.of(new Agent("Atlas", "Atlas"), new Agent("Athena", "Athena"));
    private final Trial clear = new Trial(PAIR.getFirst(), 200, false), vines = new Trial(PAIR.getLast(), 232, true);
    private int staged;

    @Override public int limit() { return 1000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (staged == 0) {
            check(server.overworld().getSeed() == 20261217L, "Expected disposable flat SiteLab");
            var rules = server.overworld().getGameRules();
            rules.set(GameRules.NATURAL_HEALTH_REGENERATION, false, server);
            rules.set(GameRules.SPAWN_MOBS, false, server);
            rules.set(GameRules.RANDOM_TICK_SPEED, 0, server); // Keep the two vine openings fixed.
            for (var a : PAIR) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            staged = -1;
        } else if (staged < 0) {
            if (!SiteStage.here(server, PAIR)) return false;
            check(StockProbe.tasks().activeCount() == 0, "Unexpected job");
            clear.stage(server);
            vines.stage(server);
            staged = server.getTickCount();
        } else if (server.getTickCount() - staged >= 15) {
            clear.tick(server);
            vines.tick(server);
            if (clear.end != null && vines.end != null) {
                Olympus.LOG.info("VINE_EXIT_PAIR clear={} vines={}", clear.end, vines.end);
                check(clear.landed, "Control did not complete a real one-step exit");
                check(vines.landed, "Only the supported vine openings failed");
                return true;
            }
        }
        return false;
    }

    private static final class Trial {
        private final Agent agent;
        private final BlockPos perch;
        private final boolean vine;
        private TreeDescent descent;
        private int age, damage;
        private String end;
        private boolean landed;

        Trial(Agent agent, int x, boolean vine) {
            this.agent = agent;
            this.perch = new BlockPos(x, SiteStage.FLOOR + 7, 200);
            this.vine = vine;
        }

        void stage(MinecraftServer server) {
            var p = player(server, agent);
            var level = server.overworld();
            SiteStage.put(p, perch);
            // Solid oak shelves one step below the leaf. Log faces supply vine backing
            // without qualifying as a viewed soil floor for a blind underfoot cut.
            for (int x = -2; x <= 2; x++) for (int z = -1; z <= 1; z++)
                for (int y = -7; y <= (z == 0 ? -2 : 2); y++)
                    level.setBlockAndUpdate(perch.offset(x, y, z), Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(perch.below(), Blocks.OAK_LEAVES.defaultBlockState());
            if (vine) for (var gap : List.of(perch.east(), perch.west()))
                level.setBlockAndUpdate(gap, SiteStage.state("minecraft:vine[north=true]"));
            SiteStage.kit(p, Map.of("dirt", 34));
            p.setHealth(7.5F);
            p.getFoodData().setFoodLevel(12);
            damage = p.getStats().getValue(Stats.CUSTOM.get(Stats.DAMAGE_TAKEN));
        }

        void tick(MinecraftServer server) {
            if (end != null) return;
            var p = player(server, agent);
            check(p != null && p.isAlive() && Survival.allowed(agent, p) && p.getHealth() == 7.5F
                    && p.getStats().getValue(Stats.CUSTOM.get(Stats.DAMAGE_TAKEN)) == damage
                    && !p.isInLiquid() && !p.isOnFire(), "Unsafe vine trial " + agent);
            if (descent == null) {
                check(p.blockPosition().equals(perch) && TreeDescent.stranded(p) && p.getFoodData().getFoodLevel() == 12,
                        "Missing leaf start " + p.position());
                var terrain = new NavigationTerrain(p, true).surfaceTrip();
                for (var gap : List.of(perch.east(), perch.west())) {
                    var floor = gap.below(2);
                    var state = p.level().getBlockState(gap);
                    var pad = Vec3.atBottomCenterOf(gap.below());
                    var hit = Sight.soil(p, pad.add(0, -.01, 0));
                    check((vine ? state.is(Blocks.VINE) && state.canSurvive(p.level(), gap) : state.isAir())
                            && state.getCollisionShape(p.level(), gap).isEmpty() && state.getFluidState().isEmpty()
                            && Sight.hits(hit, floor) && p.level().getBlockState(floor).is(Blocks.OAK_LOG)
                            && Protection.permits(p, floor) && Protection.permits(p, gap)
                            && p.level().noCollision(p, p.getBoundingBox().move(pad.subtract(p.position()))),
                            "Missing legal dry tread at " + gap);
                    var cell = new NavigationRoute.Cell(gap.getX(), gap.getZ());
                    Olympus.LOG.info("VINE_EXIT_START vine={} gap={} dryFloor={} surface={}", vine, gap, floor, terrain.at(cell));
                }
                descent = new TreeDescent(StockProbe.tasks().claims());
            }
            var outcome = Solo.tick(descent, p);
            if (++age < 400 && outcome == Skill.Outcome.RUNNING) return;
            descent.stop(p);
            var feet = p.blockPosition();
            landed = outcome == Skill.Outcome.SUCCESS && p.onGround() && !TreeDescent.stranded(p)
                    && (feet.equals(perch.east().below()) || feet.equals(perch.west().below()))
                    && Math.abs(p.getY() - feet.getY()) < .01 && p.level().getBlockState(feet.below()).is(Blocks.OAK_LOG)
                    && p.level().getBlockState(perch.below()).is(Blocks.OAK_LEAVES)
                    && p.getInventory().countItem(Items.DIRT) == 34;
            end = outcome + " feet=" + p.position() + " landed=" + landed + " ticks=" + age + " " + descent.detail();
            Olympus.LOG.info("VINE_EXIT_END vine={} {}", vine, end);
        }
    }
}
