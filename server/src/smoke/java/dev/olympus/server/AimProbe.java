package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Single clicks with a known answer: a teammate in the line, a protected and an occupied cell, a cell without neighbours,
 * and a planned click that somebody builds in front of.
 */
public final class AimProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final BlockPos AT = new BlockPos(100, -51, 100);
    private static final BlockState STONE = Blocks.STONE.defaultBlockState(), GLASS = Blocks.GLASS.defaultBlockState();

    private EntityPlayerMPFake p, mate;
    private int ticks, ready, stage, at;
    private SchematicPlace.Aim aim;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var name : List.of("Atlas", "Hermes")) command.accept("spawn " + name);
            return false;
        }
        p = player(server, "Atlas");
        mate = player(server, "Hermes");
        if (p == null || mate == null) return false;
        if (ready == 0) {
            ready = ticks;
            for (var name : List.of("Atlas", "Hermes")) {
                command.accept("mode " + name + " manual");
                command.accept("combat " + name + " false");
            }
            var level = server.overworld();
            // A wall three blocks away. The open cell is in front of it, at eye height.
            for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++) level.setBlock(AT.offset(x, y, 3), STONE, 2);
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.GLASS, 8));
            stand(p, AT);
            stand(mate, AT.offset(4, 0, 0));
        }
        if (ticks < ready + 20) return false;
        // Two ticks between the steps, so that everybody has arrived.
        if (ticks % 2 == 0) step(server.overworld());
        return stage > 3;
    }

    private void step(ServerLevel level) {
        var cell = AT.offset(0, 1, 2);
        int glass = p.getInventory().countItem(Items.GLASS), rays = SchematicPlace.stats.rays(), placed = SchematicPlace.stats.placed();
        switch (stage) {
            case 0 -> {
                aim = plan(AT, cell);
                check(aim != null, "No click on a bare wall");
                stand(mate, AT.offset(0, 0, 1));
            }
            case 1 -> {
                if (at++ == 0) return;
                check(click(cell) == SchematicPlace.Click.MISSED && SchematicPlace.miss == ClickStats.Miss.MATE
                        && p.getInventory().countItem(Items.GLASS) == glass, "Clicked through a teammate: " + SchematicPlace.miss);
                check(plan(AT, cell) == null && SchematicPlace.miss == ClickStats.Miss.MATE, "Did not see who is in the way: " + SchematicPlace.miss);
                stand(mate, AT.offset(4, 0, 0));
                at = 0;
            }
            case 2 -> {
                if (at++ == 0) return;
                check(click(cell) == SchematicPlace.Click.PLACED && SchematicPlace.stats.placed() == placed + 1
                        && p.getInventory().countItem(Items.GLASS) == glass - 1 && level.getBlockState(cell).equals(GLASS),
                        "The same click fails once the teammate has passed: " + SchematicPlace.why);
                level.setBlock(cell, STONE, 2);
                check(plan(AT, cell) == null && SchematicPlace.miss == ClickStats.Miss.TAKEN && SchematicPlace.stats.rays() == rays,
                        "Looked for a click into an occupied cell: " + SchematicPlace.miss);
                level.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
                check(plan(AT, AT.offset(0, 1, 1)) == null && SchematicPlace.miss == ClickStats.Miss.BARE, "Clicked into the air: " + SchematicPlace.miss);
            }
            case 3 -> {
                var saved = Protection.areas();
                try {
                    var areas = new ArrayList<>(saved);
                    areas.add(area(level, cell));
                    Protection.configure(areas);
                    rays = SchematicPlace.stats.rays();
                    check(plan(AT, cell) == null && SchematicPlace.miss == ClickStats.Miss.FORBIDDEN && SchematicPlace.stats.rays() == rays,
                            "Looked for a click into a protected cell: " + SchematicPlace.miss);
                    // The wall behind the cell is free to click. Only the cell itself is protected.
                    var result = click(cell);
                    var there = level.getBlockState(cell);
                    check(there.isAir() && p.getInventory().countItem(Items.GLASS) == glass, "Placed into a protected cell: " + result + " " + there);
                    check(result == SchematicPlace.Click.REFUSED && SchematicPlace.miss == ClickStats.Miss.FORBIDDEN,
                            "Another reason than protection: " + result + " " + SchematicPlace.miss + " " + SchematicPlace.why);
                    areas.removeLast();
                    areas.add(area(level, cell.south()));
                    Protection.configure(areas);
                    check(plan(AT, cell) == null && SchematicPlace.miss == ClickStats.Miss.FORBIDDEN, "Clicked on a protected wall");
                } finally {
                    Protection.configure(saved);
                }
                // From another footing. A block goes up in front of it before anybody gets there, and comes down again.
                var other = AT.offset(2, 0, 0);
                aim = plan(other, cell);
                check(aim != null && SchematicPlace.holds(p, aim), "No click from the side");
                var between = BlockPos.containing(SchematicPlace.eye(level, other).lerp(aim.point(), 0.5));
                level.setBlock(between, STONE, 2);
                check(!SchematicPlace.holds(p, aim) && SchematicPlace.miss == ClickStats.Miss.STALE, "Kept a click behind a new wall");
                level.setBlock(between, Blocks.AIR.defaultBlockState(), 2);
                check(SchematicPlace.holds(p, aim), "Gave up a click that is there");
                LOG.info("LAB_RESULT case=aim passed=8 {}", SchematicPlace.stats.line());
            }
            default -> { }
        }
        stage++;
    }

    private SchematicPlace.Aim plan(BlockPos stance, BlockPos cell) {
        return SchematicPlace.plan(p, stance, cell, GLASS, new ItemStack(Items.GLASS), new int[]{400});
    }

    private SchematicPlace.Click click(BlockPos cell) {
        return SchematicPlace.click(p, cell, GLASS, SchematicBuild.slot(p, "glass"), aim);
    }

    private static ProtectedArea area(ServerLevel level, BlockPos at) {
        return new ProtectedArea(level.dimension().identifier().toString(), at.getX(), at.getY(), at.getZ(), at.getX(), at.getY(), at.getZ());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, String name) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(new Agent(name, name).id());
    }

    private static void stand(EntityPlayerMPFake body, BlockPos feet) {
        body.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        body.snapTo(Vec3.atBottomCenterOf(feet));
        body.setDeltaMovement(Vec3.ZERO);
        body.connection.resetPosition();
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
