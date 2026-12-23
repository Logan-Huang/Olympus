package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Test-only reconstruction of Iris' loaded climb on the trial seed. */
final class StairCreeperProbe {
    private static final BlockPos START = new BlockPos(33, 14, 143);
    private static final Agent IRIS = new Agent("Iris", "Iris");
    private final boolean fuse = "creeperFuse".equals(System.getProperty("olympus.test.shaftReturn"));
    private int ticks, guarded, started;
    private int steps, ignited;
    private boolean blocked;
    private Creeper creeper;
    private Tasks.Completion done;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("spawn Iris");
            return false;
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Iris") instanceof EntityPlayerMPFake p)) return false;
        var level = p.level();
        if (started == 0) {
            started = ticks;
            level.getChunkAt(START);
            command.accept("mode Iris manual");
            for (int step = -1; step <= 3; step++) {
                var base = START.north(step).above(step);
                for (int y = 0; y < 3; y++) {
                    var cell = base.above(y);
                    if (Excavate.stairRock(level.getBlockState(cell)))
                        level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                }
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            p.getFoodData().setFoodLevel(16);
            p.getInventory().add(new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().add(new ItemStack(Items.STONE_SWORD));
            p.getInventory().add(new ItemStack(Items.DIAMOND, 4));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            return false;
        }
        int elapsed = ticks - started;
        if (creeper == null) {
            var shelf = START.south(4).above(2);
            // The ledge and the first stair cross a chunk boundary. Wait
            // until both are simulating entities before introducing the mob.
            // Loading goes by the clock and not by ticks. Beside other servers it takes more than the three seconds of 400 ticks.
            HoleWatch.clear();
            if (elapsed > 2400) throw new AssertionError("Stair chunks did not start ticking");
            if (elapsed < 20 || !level.isPositionEntityTicking(START) || !level.isPositionEntityTicking(shelf)) return false;
            started = ticks;
            command.accept("combat Iris true");
            creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
            // Hold the mob on the natural shelf to isolate a persistent
            // standoff from ordinary movement or an exploding creeper.
            creeper.setNoAi(true);
            creeper.snapTo(Vec3.atBottomCenterOf(shelf));
            if (!level.addFreshEntity(creeper) || !p.hasLineOfSight(creeper)
                    || level.getBlockState(shelf.below()).isAir())
                throw new AssertionError("Missing ledge " + p.position() + " " + shelf);
            return false;
        }
        if (p.getUseItem().is(Items.SHIELD)) guarded++;
        if (elapsed == 18) nextStep(p);
        if (fuse && ignited == 0 && elapsed > 18 && !p.isUsingItem() && guarded >= 25 && p.hasLineOfSight(creeper)
                && StockProbe.tasks().assigned(IRIS, StockProbe.tasks().job(IRIS))) {
            ignited = elapsed;
            creeper.setNoAi(false);
            creeper.ignite();
        }
        if (ignited != 0 && !blocked && elapsed - ignited >= 12) {
            if (!p.isBlocking() || !p.getUseItem().is(Items.SHIELD) || creeper.getSwelling(1) <= 0)
                throw new AssertionError("Missed renewed fuse " + p.position() + " " + creeper.position());
            blocked = true;
            Olympus.LOG.info("IRIS_FUSE t={} reengaged=true", elapsed);
        }
        if (elapsed % 40 == 0)
            Olympus.LOG.info("IRIS_GUARD t={} pos={} creeper={} swell={} shield={} done={}",
                    elapsed, p.position(), creeper.position(), creeper.getSwelling(1), guarded, done);
        if (!p.isAlive() || p.getHealth() < 20 || elapsed > 360 || !creeper.isAlive() && !blocked
                || !p.getOffhandItem().is(Items.SHIELD) || p.getInventory().countItem(Items.DIAMOND) != 4
                || p.getInventory().countItem(Items.DIAMOND_PICKAXE) != 1
                || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
            throw new AssertionError("Failed climb t=" + elapsed + " at=" + p.position() + " health=" + p.getHealth()
                    + " guard=" + guarded + " held=" + p.getOffhandItem() + " diamonds=" + p.getInventory().countItem(Items.DIAMOND)
                    + " mob=" + creeper.position() + " removed=" + creeper.getRemovalReason());
        if (done == null) return false;
        if (!done.status().equals("succeeded") || guarded < 10 || p.getBlockY() < START.getY() + steps)
            throw new AssertionError("Failed to resume " + p.position() + " guard=" + guarded + " " + done);
        if (steps == 1) {
            nextStep(p);
            return false;
        }
        if (fuse && !blocked) throw new AssertionError("No renewed threat");
        Olympus.LOG.info("IRIS_CLIMB t={} guarded={} end={} mob={}", elapsed, guarded, p.position(), creeper.position());
        return true;
    }

    private void nextStep(EntityPlayerMPFake p) {
        done = null;
        steps++;
        StockProbe.tasks().start(IRIS, p, java.util.UUID.randomUUID(),
                new Walk(START.north(steps).above(steps), .28, true), result -> done = result);
    }
}
