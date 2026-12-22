package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Four simultaneous patients, two full packs and one shared menu. */
public final class SharedPantryProbe {
    private final List<Agent> residents = List.of(new Agent("Demeter", "Demeter"), new Agent("Hermes", "Hermes"),
            new Agent("Atlas", "Atlas"), new Agent("Athena", "Athena"));
    private final BlockPos box = new BlockPos(0, -60, 0);
    private final boolean[] collected = new boolean[4];
    private final boolean[] done = new boolean[4];
    private int ticks;
    private boolean stocked, started;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            if (!Boolean.getBoolean("olympus.test.crowdedMeal")) command.accept("spawn Atlas");
            command.accept("spawn Athena");
            server.tickRateManager().setTickRate(100);
        }
        var players = residents.stream().map(a -> (EntityPlayerMPFake) server.getPlayerList().getPlayer(a.id())).toList();
        if (ticks > 2200) throw new AssertionError("Unresolved pantry requests " + java.util.Arrays.toString(done));
        if (players.stream().anyMatch(p -> p == null) || ticks < 15) return false;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        var donor = players.getFirst();
        if (!stocked) {
            if (players.stream().anyMatch(p -> !p.onGround())) return false;
            if (level.getSeed() != 20261217L || players.stream().anyMatch(p -> !p.getInventory().isEmpty()))
                throw new AssertionError("Use a fresh flat phase 32 world");
            for (int i = 0; i < players.size(); i++) {
                var p = players.get(i);
                command.accept("mode " + residents.get(i).slot() + " manual");
                p.snapTo(Vec3.atBottomCenterOf(box.relative(Direction.from2DDataValue(i), 2)), 0, 0);
                p.connection.resetPosition();
            }
            level.setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
            if (!tasks.storage().placed(donor, box)) throw new AssertionError("No crew placement");
            donor.getInventory().setItem(0, new ItemStack(Items.BREAD, 4));
            tasks.start(residents.getFirst(), donor, UUID.randomUUID(), new AtBlock(tasks.claims(), box,
                    new Transfer("bread", 4, true, box, tasks.storage()).shared()), r -> {
                if (!r.status().equals("succeeded")) throw new AssertionError("Donation failed " + r);
            });
            stocked = true;
            return false;
        }
        if (!started) {
            if (tasks.busy(residents.getFirst())) return false;
            for (int i = 0; i < players.size(); i++) {
                var p = players.get(i);
                var agent = residents.get(i);
                if (i < 2) {
                    for (int slot = 0; slot < 35; slot++)
                        p.getInventory().setItem(slot, new ItemStack(slot < 2 ? Items.COBBLESTONE : Items.GRAVEL, 64));
                    p.getInventory().setItem(35, new ItemStack(Items.DIAMOND_PICKAXE));
                }
                p.setHealth(4);
                p.getFoodData().setFoodLevel(16);
                p.getFoodData().setSaturation(0);
                command.accept("mode " + agent.slot() + " civilization");
                int index = i;
                var id = UUID.randomUUID();
                var exit = box.relative(Direction.from2DDataValue(i), 6);
                tasks.start(agent, p, id, new Walk(exit, .5), r -> {
                    if (!r.id().equals(id) || !r.status().equals("succeeded") || done[index] || !collected[index]
                            || p.getFoodData().getFoodLevel() <= 16 || p.getHealth() <= 6
                            || p.getInventory().countItem(Items.BREAD) != 0 || p.blockPosition().distSqr(exit) > 1
                            || index < 2 && (p.getInventory().countItem(Items.DIAMOND_PICKAXE) != 1
                                || p.getInventory().countItem(Items.COBBLESTONE) != 64))
                        throw new AssertionError("Unverified meal or work " + r);
                    done[index] = true;
                });
            }
            started = true;
        }
        boolean finished = true;
        for (int i = 0; i < players.size(); i++) {
            var p = players.get(i);
            collected[i] |= p.getInventory().countItem(Items.BREAD) == 1;
            finished &= done[i];
        }
        if (!finished) return false;
        var chest = (Container) level.getBlockEntity(box);
        if (chest.countItem(Items.BREAD) != 0 || chest.countItem(Items.COBBLESTONE) != 128)
            throw new AssertionError("Incorrect storage balance");
        Olympus.LOG.info("SHARED_PANTRY ticks={} meals=4 originalWalks=4 stored=128", ticks);
        return true;
    }

}
