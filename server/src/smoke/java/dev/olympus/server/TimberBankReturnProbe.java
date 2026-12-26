package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Replay only the empty return from a bank, with and without a side stair. */
public final class TimberBankReturnProbe implements SiteLab {
    private static final int LIMIT = 1_200;
    private final List<Lane> lanes = List.of(new Lane("Atlas", 200, false), new Lane("Hermes", 264, true));
    private int ticks;

    @Override public int limit() { return LIMIT + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var lane : lanes) command.accept("spawn " + lane.agent.alias());
            return false;
        }
        if (lanes.getFirst().trip == null) {
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                lane.start(SiteStage.player(server, lane.agent));
            }
            return false;
        }
        for (var lane : lanes) if (!lane.done) lane.tick(SiteStage.player(server, lane.agent));
        return lanes.stream().allMatch(l -> l.done);
    }

    private static final class Lane {
        final Agent agent;
        final BlockPos low, bank, home;
        final boolean sealed;
        MaterialTrip trip;
        int age = -10, damage, crossings;
        boolean far, climbed, done;

        Lane(String name, int x, boolean sealed) {
            agent = new Agent(name, name);
            low = new BlockPos(x, 63, 136);
            bank = low.offset(2, 5, 1);
            home = bank.east(16);
            this.sealed = sealed;
        }

        void start(EntityPlayerMPFake p) {
            build(p.level());
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, home);
            trip = MaterialTrip.expedition(StockProbe.tasks().claims(), p, "mangrove_log", 1,
                    home.offset(-2, 0, -2), home.offset(2, 3, 2), 15 ^ (1 << Direction.NORTH.get2DDataValue()));
            stageHistory();
            SiteStage.put(p, low);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        }

        /** Before the first tick, supply the last recorded footing and six stalled outbound legs.
         * The real trip decides to turn, chooses its own return walks and records its own result. */
        @SuppressWarnings("unchecked")
        private void stageHistory() {
            try {
                var path = MaterialTrip.class.getDeclaredField("path");
                var stalls = MaterialTrip.class.getDeclaredField("stalls");
                path.setAccessible(true);
                stalls.setAccessible(true);
                var trail = (List<BlockPos>) path.get(trip);
                trail.add(bank);
                stalls.setInt(trip, 6);
                check(bank.equals(MaterialTrip.returnGoal(new ArrayList<>(trail), low, null, 0, 0)),
                        "Return did not target the five-block bank");
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }

        /** A dry pocket on each side of the channel. Five single rises south lead onto the eastern shelf.
         * Close only the first rise in the control. No natural blocks are available to cut a shortcut. */
        private void build(ServerLevel level) {
            for (int dx = -7; dx <= 22; dx++) for (int dz = -2; dz <= 7; dz++) {
                var column = low.offset(dx, 0, dz);
                boolean rim = dx == -7 || dx == 22 || dz == -2 || dz == 7;
                boolean water = dx >= -4 && dx <= -2 && dz <= 1 && !rim;
                int rise;
                if (rim) rise = 8;
                else if (dx >= 2 || dx < -1 && dz >= 2) rise = 5;
                else if (dx < -1) rise = 0;
                else rise = sealed && dz == 1 ? 5 : Math.clamp(dz, 0, 5);
                for (int y = -3; y < rise; y++) {
                    var block = water && y >= -2 ? Blocks.WATER : Blocks.STONE_BRICKS;
                    level.setBlock(column.above(y), block.defaultBlockState(), 2);
                }
            }
        }

        void tick(EntityPlayerMPFake p) {
            check(p != null && p.isAlive() && p.getHealth() == p.getMaxHealth()
                    && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage, "Damage in " + agent);
            var feet = p.blockPosition();
            check(p.getInventory().countItem(Items.MANGROVE_LOG) == 0, "Unexpected cargo in " + agent);
            if (++age <= 0) return;
            if (age == 1) {
                check(feet.equals(low) && p.onGround(), "Lost start " + feet);
                check(sealed || Sight.sees(p, low.south()), "Side stair is not visible from " + feet);
            }
            if (p.onGround() && !p.isInLiquid()) {
                int x = feet.getX() - low.getX();
                if (feet.getY() == low.getY() && (far ? x >= -1 : x <= -5)) {
                    far = !far;
                    check(++crossings <= 1, "Shuttled back across the same channel " + agent);
                }
                if (feet.getZ() >= low.getZ() + 3 && feet.getY() >= low.getY() + 3) climbed = true;
            }
            var result = Solo.tick(trip, p);
            if (result == Skill.Outcome.RUNNING && age < LIMIT) return;
            trip.stop(p);
            boolean arrived = p.onGround() && !p.isInLiquid() && feet.distSqr(home) <= 9;
            Olympus.LOG.info("LAB_RESULT scene=timberBank sealed={} ticks={} crossings={} climbed={} end={} feet={} detail={}",
                    sealed, age, crossings, climbed, result, feet, trip.detail());
            check(trip.homebound() && result == Skill.Outcome.FAILED, "Empty return timed out or credited " + agent);
            check(sealed ? !arrived && !climbed && trip.detail().equals("return route blocked without mangrove_log")
                    : arrived && climbed && trip.detail().startsWith("returned without mangrove_log from "),
                    "Incorrect empty return " + agent + " at " + feet + " " + trip.detail());
            done = true;
        }
    }
}
