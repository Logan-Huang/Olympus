package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.function.Consumer;

/** A single paid eave click after walking away from and back to a known planted bed. */
public final class WrenstepStairProbe implements SiteLab {
    private static final BlockPos ROOF = new BlockPos(104, -47, 100), BED = ROOF.offset(-1, -5, 3);
    private static final BlockPos BARE = ROOF.west(2);
    private static final BlockState WANT = TwinStage.state("cobbled_deepslate_stairs[facing=north,half=bottom]");
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final Navigator walk = new Navigator();
    private final SchematicSight sight = new SchematicSight(BED.offset(-3, -1, -5), BED.offset(3, 7, 1));
    private int ticks, ready, used;
    private boolean returning;

    @Override public int limit() { return 600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) { command.accept("spawn Atlas"); return false; }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
        if (p == null) return false;
        var level = server.overworld();
        if (ready == 0) {
            command.accept("mode Atlas manual");
            command.accept("combat Atlas false");
            setup(level, p);
            ready = ticks + 20;
            used = uses(p);
            walk.overFields();
        }
        if (ticks < ready) return false;
        check(p.level() == level && Survival.allowed(agent, p) && p.isAlive(), "Invalid survival builder");
        if (ticks == ready) {
            check(p.onGround() && p.blockPosition().equals(BED), "Not standing on the bed");
            sight.look(p);
        }
        var goal = returning ? BED : BED.west(2);
        var result = walk.tick(p, surface(goal), 0.14);
        if (result == Navigator.Result.WALKING) return false;
        check(result == Navigator.Result.ARRIVED && p.blockPosition().equals(goal) && p.onGround(),
                "Bed walk " + result + " at " + p.position());
        if (!returning) {
            var view = new ClickSurvey(37, 29).inset(new Cell(24, 18, 18), Direction.NORTH, 13, ticks,
                    c -> c.equals(new Cell(23, 13, 21)) && sight.known(BED) && Protection.permits(p, BED));
            check(view != null && SchematicBuild.candidateStance(-1, -5, 3), "Skipped the known diagonal stance");
            var aim = plan(p, ROOF);
            check(aim != null && aim.support().equals(ROOF.east()) && SchematicPlace.holds(p, aim),
                    "Missed the eave from the planned bed height: " + SchematicPlace.miss);
            returning = true;
            return false;
        }

        check(plan(p, BARE) == null && SchematicPlace.miss == ClickStats.Miss.BARE, "Accepted unsupported click");
        var aim = plan(p, ROOF);
        check(aim != null && aim.support().equals(ROOF.east()), "No real crosshair: " + SchematicPlace.miss);
        var saved = Protection.areas();
        try {
            var areas = new ArrayList<>(saved);
            areas.add(new ProtectedArea(level.dimension().identifier().toString(), ROOF.getX(), ROOF.getY(),
                    ROOF.getZ(), ROOF.getX(), ROOF.getY(), ROOF.getZ()));
            Protection.configure(areas);
            check(SchematicPlace.click(p, ROOF, WANT, 0, aim) == SchematicPlace.Click.REFUSED
                    && SchematicPlace.miss == ClickStats.Miss.FORBIDDEN, "Protected target accepted");
        } finally {
            Protection.configure(saved);
        }
        check(level.getBlockState(ROOF).isAir() && uses(p) == used && count(p) == 1, "Spent on a refused click");
        check(SchematicPlace.click(p, ROOF, WANT, 0, aim) == SchematicPlace.Click.PLACED,
                "Eave placement failed: " + SchematicPlace.why);
        check(level.getBlockState(ROOF) == WANT && level.getBlockState(BARE).isAir()
                && uses(p) == used + 1 && count(p) == 0, "Wrong orientation, receipt or cost");
        for (int i = -2; i <= 1; i++) {
            var at = BED.east(i);
            check(level.getBlockState(at).is(Blocks.FARMLAND) && level.getBlockState(at.above()).is(Blocks.WHEAT),
                    "Damaged planted bed at " + at);
        }
        Olympus.LOG.info("LAB_RESULT case=wrenstepStair ticks={} feet={} state={} paid=1 unsupported=refused protected=refused",
                ticks, p.position(), level.getBlockState(ROOF));
        return true;
    }

    private static void setup(ServerLevel level, EntityPlayerMPFake p) {
        level.getChunk(BED.getX() >> 4, BED.getZ() >> 4);
        for (int x = -3; x <= 0; x++) for (int z = 2; z <= 3; z++) {
            var bed = ROOF.offset(x, -5, z);
            level.setBlock(bed, Blocks.FARMLAND.defaultBlockState(), 2);
            level.setBlock(bed.above(), Blocks.WHEAT.defaultBlockState(), 2);
        }
        level.setBlock(ROOF.below(), Blocks.SPRUCE_LOG.defaultBlockState(), 2);
        level.setBlock(ROOF.north(), Blocks.SPRUCE_LOG.defaultBlockState(), 2);
        level.setBlock(ROOF.east(), TwinStage.state("spruce_stairs[facing=north]"), 2);
        level.setBlock(ROOF.offset(0, -4, 1), Blocks.COMPOSTER.defaultBlockState(), 2);
        level.setBlock(ROOF.offset(-1, -3, 1), TwinStage.state("spruce_trapdoor[facing=south,open=true]"), 2);
        p.getInventory().clearContent();
        p.getInventory().setItem(0, new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS));
        p.snapTo(surface(BED));
        p.connection.resetPosition();
    }

    private static Vec3 surface(BlockPos at) { return Vec3.atBottomCenterOf(at).add(0, 15.0 / 16, 0); }
    private static int uses(EntityPlayerMPFake p) { return p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS); }
    private static int count(EntityPlayerMPFake p) { return p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS); }
    private static SchematicPlace.Aim plan(EntityPlayerMPFake p, BlockPos target) {
        return SchematicPlace.plan(p, BED, target, WANT, p.getInventory().getItem(0), new int[]{400});
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
