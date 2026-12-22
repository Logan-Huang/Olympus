package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstruct a worker trapped beneath a row of crops in run 12. */
final class FieldCellarProbe {
    private final BlockPos start = new BlockPos(2, 98, 87);
    private int ticks;
    private int lastHeight = start.getY();
    private boolean spawned;
    private Skill exit;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!spawned) { spawned = true; command.accept("spawn Demeter"); }
        if (!(server.getPlayerList().getPlayerByName("AI.Demeter") instanceof EntityPlayerMPFake p)) return false;
        var world = server.overworld();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            for (int x=-3; x<=3; x++) for (int z=-3; z<=3; z++) {
                for (int y=-1; y<=8; y++) {
                    var block = y > 3 || x == 0 && z == 0 && y >= 0 && y < 3 ? Blocks.AIR : Blocks.DIRT;
                    world.setBlockAndUpdate(start.offset(x,y,z), block.defaultBlockState());
                }
            }
            world.setBlockAndUpdate(start.above(3), Blocks.FARMLAND.defaultBlockState());
            world.setBlockAndUpdate(start.above(4), Blocks.WHEAT.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.setHealth(6.924f);
            p.getFoodData().setFoodLevel(15);
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            var inv = p.getInventory();
            inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            inv.setItem(1, new ItemStack(Items.DIRT, 21));
            for (int i=2; i<36; i++) inv.setItem(i, new ItemStack(Items.OAK_PLANKS, 64));
        }
        if (ticks < 30) return false;
        if (exit == null) {
            if (!p.onGround() || !p.blockPosition().equals(start)) throw new AssertionError("Incorrect start");
            exit = CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
            if (exit == null) throw new AssertionError("No exit");
        }
        var result = Solo.tick(exit, p);
        if (!p.getOffhandItem().is(Items.SHIELD) || p.getHealth() < 6.92f
                || !world.getBlockState(start.above(3)).is(Blocks.FARMLAND)
                || !world.getBlockState(start.above(4)).is(Blocks.WHEAT))
            throw new AssertionError("Lost health, shield or crops");
        if (p.onGround() && p.getBlockY() >= start.getY() + 4) {
            exit.stop(p);
            Olympus.LOG.info("CELLAR_SAFE tick={} feet={}", ticks, p.position());
            return true;
        }
        // The bank skill stops after a single gained tread. Recheck the
        // new landing as an independent decision, never retry a failure.
        if (result == Skill.Outcome.SUCCESS && ticks <= 1400 && p.onGround() && p.getBlockY() > lastHeight) {
            lastHeight = p.getBlockY();
            exit.stop(p);
            exit = CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
            if (exit == null) throw new AssertionError("No exit after first tread at " + p.position());
            return false;
        }
        if (ticks > 1400 || result != Skill.Outcome.RUNNING) {
            for (var face : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var at = p.blockPosition().relative(face);
                Olympus.LOG.info("CELLAR_SIDE {} foot={} head={} above={} roof={}", face,
                        world.getBlockState(at), world.getBlockState(at.above()),
                        world.getBlockState(at.above(2)), world.getBlockState(at.above(3)));
            }
            throw new AssertionError("Stalled t=" + ticks + " at " + p.position() + " " + exit.detail());
        }
        return false;
    }
}
