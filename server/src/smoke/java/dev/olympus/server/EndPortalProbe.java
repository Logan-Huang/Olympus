package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdPieces;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Test-only: a vanilla stronghold portal room, placed by its own generator piece on a flat world, behind a short
 * stone-brick corridor with a closed oak door and a dead-end branch. Three frames are preset with eyes. The
 * worker starts in the corridor, out of sight of the room, explores to it and fills the rest with its own eyes.
 * Phase 192 first proves the shortfall refusal, then lights the portal. Phase 193 lights it and steps through.
 */
public final class EndPortalProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent HADES = new Agent("Hades", "Hades");
    /** Room origin: relative (0,0,0) of the vanilla piece. Relative y=1 is the walkable floor at y=-60. */
    static final BlockPos ROOM = new BlockPos(20, -61, 20);
    static final BlockPos START = new BlockPos(25, -60, 10);
    static final int[][] PRESET = {{4, 3, 8}, {7, 3, 10}, {5, 3, 12}};
    private int ticks, stage, mark;
    private Tasks tasks;
    private float lowest = 20;

    public boolean tick(MinecraftServer server, Consumer<String> command, boolean enter) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        check(p != null, "missing worker");
        check(p.isAlive(), "worker died at " + p.position() + ": " + (tasks == null ? "" : tasks.report(HADES)));
        check(++ticks < 60000, "portal work stalled: " + (tasks == null ? "" : tasks.state(HADES)) + " at " + p.position());
        var level = server.overworld();
        if (p.level() == level) lowest = Math.min(lowest, p.getHealth());
        switch (stage) {
            case 0 -> {
                server.tickRateManager().setTickRate(60);
                level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
                level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                        .getOrThrow(WorldClocks.OVERWORLD), 6000);
                build(level);
                check(p.teleportTo(level, START.getX() + 0.5, START.getY(), START.getZ() + 0.5, Set.of(), 0, 0, true), "move failed");
                p.connection.resetPosition();
                var inv = p.getInventory();
                inv.clearContent();
                inv.add(new ItemStack(Items.IRON_SWORD));
                inv.add(new ItemStack(Items.IRON_PICKAXE));
                inv.add(new ItemStack(Items.ENDER_EYE, enter ? 9 : 5));
                inv.add(new ItemStack(Items.COBBLESTONE, 32));
                inv.add(new ItemStack(Items.COOKED_BEEF, 16));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                tasks = StockProbe.tasks();
                stage = 1;
                mark = ticks;
            }
            case 1 -> {
                if (ticks - mark < 40 || !p.onGround()) return false;
                command.accept("combat Hades true");
                command.accept("work Hades " + (enter ? "enter_end" : "end_portal"));
                check(tasks.busy(HADES), "portal job did not start: " + tasks.report(HADES));
                stage = enter ? 4 : 2;
                mark = ticks;
            }
            case 2 -> {
                // Five eyes for nine empty frames: the job must refuse without spending any.
                if (tasks.busy(HADES)) return progress(p);
                String report = tasks.report(HADES);
                int eyes = p.getInventory().countItem(Items.ENDER_EYE);
                LOG.info("END_PORTAL_SHORT ticks={} eyes={} result={}", ticks - mark, eyes, report);
                check(report.startsWith("failed") && report.contains("need 4 more eyes of ender") && report.contains("3 of 12"),
                        "shortfall not reported: " + report);
                check(eyes == 5, "spent eyes while short: " + eyes);
                check(filled(level) == 3, "frames changed while short");
                // Test-only: the requester hands over five more eyes.
                p.getInventory().add(new ItemStack(Items.ENDER_EYE, 5));
                command.accept("work Hades end_portal");
                check(tasks.busy(HADES), "second portal job did not start: " + tasks.report(HADES));
                stage = 3;
                mark = ticks;
            }
            case 3 -> {
                if (tasks.busy(HADES)) return progress(p);
                String report = tasks.report(HADES);
                int eyes = p.getInventory().countItem(Items.ENDER_EYE), portal = portal(level), frames = filled(level);
                LOG.info("END_PORTAL ticks={} frames={} portal={} eyesLeft={} spawner={} health={} lowest={} result={}", ticks - mark,
                        frames, portal, eyes, level.getBlockState(world(5, 3, 6)).is(Blocks.SPAWNER), p.getHealth(), lowest, report);
                check(report.startsWith("succeeded"), "portal job failed: " + report);
                check(frames == 12 && portal == 9, "portal not lit: frames=" + frames + " portal=" + portal);
                check(eyes == 1, "expected one spare eye, have " + eyes);
                stage = 9;
                mark = ticks;
            }
            case 4 -> {
                if (tasks.busy(HADES)) return progress(p);
                String report = tasks.report(HADES);
                int portal = portal(level), frames = filled(level);
                boolean end = p.level().dimension() == Level.END;
                LOG.info("ENTER_END ticks={} frames={} portal={} eyesLeft={} dimension={} at={} health={} lowest={} result={}",
                        ticks - mark, frames, portal, p.getInventory().countItem(Items.ENDER_EYE), p.level().dimension().identifier(),
                        p.blockPosition().toShortString(), p.getHealth(), lowest, report);
                check(report.startsWith("succeeded"), "enter_end failed: " + report);
                check(frames == 12 && portal == 9, "portal not lit");
                check(end, "not in the End");
                stage = 9;
                mark = ticks;
            }
            default -> {
                return ticks > mark + 5;
            }
        }
        return false;
    }

    private boolean progress(net.minecraft.server.level.ServerPlayer p) {
        if ((ticks - mark) % 200 == 0)
            LOG.info("END_PORTAL_PROGRESS ticks={} state={} health={} at={} exact={} ground={} collide={} below={} silverfish={}",
                    ticks - mark, tasks.state(HADES), p.getHealth(), p.blockPosition().toShortString(), p.position(), p.onGround(),
                    p.horizontalCollision, p.level().getBlockState(p.blockPosition().below()).getBlock(),
                    p.level().getEntitiesOfClass(net.minecraft.world.entity.monster.Silverfish.class, p.getBoundingBox().inflate(16)).size());
        return false;
    }

    private static BlockPos world(int x, int y, int z) { return ROOM.offset(x, y, z); }

    private static int filled(ServerLevel level) {
        int n = 0;
        for (var frame : FramePlan.slots(5, 3, 10)) {
            var state = level.getBlockState(world(frame.x(), frame.y(), frame.z()));
            if (state.is(Blocks.END_PORTAL_FRAME) && state.getValue(EndPortalFrameBlock.HAS_EYE)) n++;
        }
        return n;
    }

    private static int portal(ServerLevel level) {
        int n = 0;
        for (int x = 4; x <= 6; x++) for (int z = 9; z <= 11; z++) if (level.getBlockState(world(x, 3, z)).is(Blocks.END_PORTAL)) n++;
        return n;
    }

    /** Test-only world setup: the vanilla room piece, then a corridor with a door and a branch leading to it. */
    private static void build(ServerLevel level) {
        for (int cx = 0; cx <= 2; cx++) for (int cz = 0; cz <= 2; cz++) level.getChunk(cx, cz);
        var box = new BoundingBox(ROOM.getX(), ROOM.getY(), ROOM.getZ(), ROOM.getX() + 10, ROOM.getY() + 7, ROOM.getZ() + 15);
        var room = new StrongholdPieces.PortalRoom(0, box, Direction.SOUTH);
        room.postProcess(level, level.structureManager(), level.getChunkSource().getGenerator(), RandomSource.create(191),
                box, ChunkPos.containing(ROOM), ROOM);
        for (var frame : FramePlan.slots(5, 3, 10)) {
            var pos = world(frame.x(), frame.y(), frame.z());
            var state = level.getBlockState(pos);
            check(state.is(Blocks.END_PORTAL_FRAME), "vanilla room has no frame at " + pos.toShortString());
            boolean eye = false;
            for (int[] preset : PRESET) eye |= preset[0] == frame.x() && preset[1] == frame.y() && preset[2] == frame.z();
            level.setBlock(pos, state.setValue(EndPortalFrameBlock.HAS_EYE, eye), 2);
        }
        for (int x = 4; x <= 6; x++) for (int z = 9; z <= 11; z++)
            if (level.getBlockState(world(x, 3, z)).is(Blocks.END_PORTAL)) level.setBlock(world(x, 3, z), Blocks.AIR.defaultBlockState(), 2);
        check(level.getBlockState(world(5, 3, 6)).is(Blocks.SPAWNER), "vanilla room has no spawner");
        var bricks = Blocks.STONE_BRICKS.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        // Main corridor from the room's grated door north to z=8.
        fill(level, 23, -61, 8, 27, -57, 19, bricks);
        fill(level, 24, -60, 9, 26, -58, 19, air);
        // A closed oak door across it.
        fill(level, 24, -60, 14, 26, -58, 14, bricks);
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
        level.setBlock(new BlockPos(25, -60, 14), door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 2);
        level.setBlock(new BlockPos(25, -59, 14), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
        // A dead-end branch to the west.
        fill(level, 16, -61, 9, 23, -57, 13, bricks);
        fill(level, 17, -60, 10, 23, -58, 12, air);
        fill(level, 24, -60, 10, 24, -58, 12, air);
        LOG.info("END_PORTAL_FIXTURE room={} start={} preset={} frames={} spawner={}", box, START.toShortString(), PRESET.length,
                filled(level), world(5, 3, 6).toShortString());
    }

    private static void fill(ServerLevel level, int x0, int y0, int z0, int x1, int y1, int z1,
                             net.minecraft.world.level.block.state.BlockState state) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
            level.setBlock(new BlockPos(x, y, z), state, 2);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
