package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable flat arena only. All transfers, travel, pickups and milling use normal inputs. */
public final class WoodPoolProbe {
    private static final boolean MEADOW = Boolean.getBoolean("olympus.test.meadowDelivery");
    private final WoodPool pool = new WoodPool();
    private WoodPool.Request request;
    private Skill shift;
    private int ticks, stage;
    private boolean invited;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var crew = server.getPlayerList().getPlayers();
        if (!invited && crew.size() == 1) {
            invited = true;
            command.accept("spawn Hermes");
            command.accept("spawn Athena");
            command.accept("spawn Ares");
        }
        if (crew.size() != 4) return false;
        var builder = (EntityPlayerMPFake) crew.get(0);
        var logger = (EntityPlayerMPFake) crew.get(1);
        var sawyer = (EntityPlayerMPFake) crew.get(2);
        var spare = (EntityPlayerMPFake) crew.get(3);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(70);
            // Final approach on a meadow bank. A courier two blocks away on
            // the lower level must still take the last step onto the grass.
            var terrace = new BlockPos(-8, -60, 0);
            if (MEADOW) {
                for (var pos : BlockPos.betweenClosed(terrace.offset(-1, 0, -1), terrace.offset(1, 0, 1))) {
                    server.overworld().setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                }
                server.overworld().setBlock(terrace.above(), Blocks.SHORT_GRASS.defaultBlockState(), 2);
            }
            var stands = java.util.List.of(new Vec3(-7.5, MEADOW ? -59 : -60, 0.5), new Vec3(34.5, -60, 0.5),
                    new Vec3(-7.5, -60, 16.5), new Vec3(34.5, -60, 8.5));
            int n = 0;
            for (var player : crew) {
                check(player.getInventory().isEmpty(), "Expected empty fixture players");
                player.snapTo(stands.get(n++));
                player.connection.resetPosition();
            }
            logger.getInventory().add(new ItemStack(Items.OAK_LOG, 5));
            sawyer.getInventory().add(new ItemStack(Items.OAK_PLANKS, 8));
            spare.getInventory().add(new ItemStack(Items.OAK_LOG, 2));
        }
        if (ticks < 25) return false;
        if (ticks == 25) {
            check(WoodPool.rank(logger) == 16 && WoodPool.rank(sawyer) == 4 && WoodPool.rank(spare) == 4,
                    "Surplus ranking ignored usable boards or working reserves");
            request = pool.new Request(builder);
            request.post(3, 0, true);
            check(pool.offer(logger, () -> true) == null, "Long courier preempted local workers");
        }
        if (ticks < 60) return false;
        if (ticks == 60) {
            request.post(3, 0, true);
            check(pool.offer(spare, () -> true) == null, "Reserved one spare log from over forty blocks away");
            spare.snapTo(new Vec3(-7.5, -60, -7.5));
            spare.connection.resetPosition();
        }
        if (ticks < 66) return false;
        check(ticks < 780, "Timed out waiting for delivery " + stage);
        var donor = stage == 0 ? logger : stage == 1 ? sawyer : builder;
        if (shift == null) {
            if (stage == 2) shift = new Craft("planks", 3);
            else {
                if (stage == 1) request = pool.new Request(builder);
                request.post(stage == 0 ? 3 : 1, stage == 0 ? 0 : 4, true);
                check(pool.offer(donor, () -> false) == null, "Reserved inactive project");
                if (stage == 0) {
                    check(pool.offer(sawyer, () -> true) == null, "Replaced posts with boards");
                    var cancelled = pool.offer(spare, () -> true);
                    check(cancelled != null && request.holding(), "Missing first reservation");
                    cancelled.stop(spare);
                    check(!request.holding() && spare.getInventory().countItem(Items.OAK_LOG) == 2, "Lost cancelled logs");
                    check(pool.offer(spare, () -> true) == null, "Failed donor rebooked immediately");
                }
                shift = pool.offer(donor, () -> true);
                check(shift != null && request.holding() && pool.offer(donor, () -> true) == null, "Double reservation");
            }
        }
        var status = shift.tick(donor);
        if (status == Skill.Outcome.RUNNING) return false;
        shift.stop(donor);
        check(status == Skill.Outcome.SUCCESS, "Failed " + shift.detail() + " at " + donor.position()
                + " builder " + builder.position() + " logs " + builder.getInventory().countItem(Items.OAK_LOG)
                + " planks " + builder.getInventory().countItem(Items.OAK_PLANKS));
        if (stage < 2) {
            if (MEADOW) check(donor.getBlockY() == -59 && server.overworld().getBlockState(new BlockPos(-8, -59, 0)).is(Blocks.SHORT_GRASS),
                    "Handoff skipped the raised landing or changed the meadow");
            check(request.delivered(), "Unverified toss");
            request.close();
            shift = null;
            if (stage++ == 0) {
                check(logger.getInventory().countItem(Items.OAK_LOG) == 2
                        && builder.getInventory().countItem(Items.OAK_LOG) == 3, "Log count mismatch");
                logger.snapTo(new Vec3(0.5, -60, 8.5));
                logger.connection.resetPosition();
            }
            return false;
        }
        check(builder.getInventory().countItem(Items.OAK_LOG) == 0
                && builder.getInventory().countItem(Items.OAK_PLANKS) == 16
                && sawyer.getInventory().countItem(Items.OAK_PLANKS) == 4, "Failed physical ledger");
        Olympus.LOG.info("WOOD_POOL donors=2 logs=3 planks=4 milled=12 total=16 range=42 cooldown=true ticks={}", ticks);
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
