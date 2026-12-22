package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import java.nio.file.Path;

/** Isolated flat fixture. The observer gets no coordinates or pre-filled sightings. */
public final class SixChunksProbe {
    private Claims claims;
    private ProjectJournal journal;
    private Skill trip;

    public void check(ServerPlayer player, int tick, BlockPos root) {
        var p = (EntityPlayerMPFake) player;
        var ore = new BlockPos(-84, -59, 0);
        var copper = new BlockPos(11, -59, -11);
        if (tick == 1) {
            journal = new ProjectJournal(Path.of("sight", "project.json"));
            claims = new Claims(journal);
            p.level().setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
            p.level().setBlockAndUpdate(ore.west(), Blocks.DIAMOND_ORE.defaultBlockState());
            if (Boolean.getBoolean("olympus.test.sixOre"))
                p.level().setBlockAndUpdate(copper, Blocks.COPPER_ORE.defaultBlockState());
            p.level().setBlockAndUpdate(new BlockPos(0, -59, -99), Blocks.REDSTONE_ORE.defaultBlockState());
        }
        claims.vision.observe(p);
        if (tick != 105) return;
        var tree = claims.vision.locate(p, "oak_log", claims);
        if (Boolean.getBoolean("olympus.test.sixOre") && !copper.equals(claims.vision.locate(p, "copper_ore", claims)))
            throw new AssertionError("The competing copper ledge must be visible");
        if (tree == null || !tree.atY(root.getY()).equals(root)
                || !ore.equals(claims.vision.locate(p, PlayerChat.findBlock("Where can I find iron?"), claims))
                || claims.vision.locate(p, "diamond_ore", claims) != null
                || claims.vision.locate(p, "redstone_ore", claims) != null)
            throw new AssertionError("Incorrect distant timber, exposed, hidden or out-of-range sightings, tree=" + tree);
        if (!Boolean.getBoolean("olympus.test.sixOre")) journal.close();
        Olympus.LOG.info("SIX_CHUNKS iron=84 tree=86 hidden=0 beyond=0");
    }

    public boolean collect(ServerPlayer player, int tick) {
        var p = (EntityPlayerMPFake) player;
        if (tick == 106) {
            p.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_PICKAXE));
            trip = claims.vision.ledge(p, claims, true);
        }
        if (trip == null || tick > 1800) throw new AssertionError("Missed ore trip " + p.blockPosition());
        var status = trip.tick(p);
        if (status == Skill.Outcome.RUNNING) return false;
        trip.stop(p);
        journal.close();
        if (status != Skill.Outcome.SUCCESS || p.getInventory().countItem(net.minecraft.world.item.Items.RAW_IRON) != 1
                || !p.level().getBlockState(new BlockPos(11, -59, -11)).is(Blocks.COPPER_ORE)
                || !p.level().getBlockState(new BlockPos(-85, -59, 0)).is(Blocks.DIAMOND_ORE))
            throw new AssertionError("Failed visible ore collection " + trip.detail() + " at " + p.blockPosition());
        Olympus.LOG.info("SIX_ORE distance=84 iron=1 diamondIntact=true ticks={}", tick);
        return true;
    }
}
