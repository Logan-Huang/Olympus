package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * End stone for the builders at home, taken before leaving once the dragon is dead: two steps down and an open trench from there,
 * two blocks to a cell. The way back is the trench and the same two steps. Nobody has to come back to the End for it.
 */
final class EndStone extends JobSteps {
    /** What one traveller takes along, two stacks. */
    static final int LOAD = 128;
    private static final int LENGTH = 24, TRENCHES = 4;

    private final EndTrail trail = new EndTrail();
    /** Somebody may live here as well. No trench goes near them. */
    private final Handiwork others = Handiwork.end();
    private final int before;
    private BlockPos start;
    private Direction way;
    private int stage, trenches, cells, gathered;

    EndStone(EntityPlayerMPFake p) { before = p.getInventory().countItem(Items.END_STONE); }

    /** The dragon's bar tells everybody in the End whether it lives. While it does nobody digs. */
    static boolean quiet(EntityPlayerMPFake p) {
        return p.level().dimension() == Level.END && ((ServerLevel) p.level()).getDragons().isEmpty();
    }

    private static boolean ready(EntityPlayerMPFake p) {
        if (!quiet(p) || p.getHealth() < 14) return false;
        int free = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
        int pick = Excavate.pick(p, Blocks.END_STONE.defaultBlockState());
        // A stack in the pack already is enough.
        return p.getInventory().countItem(Items.END_STONE) < 64 && free >= 4 && pick >= 0 && FieldKit.usesLeft(p.getInventory().getItem(pick)) > LOAD + 40;
    }

    @Override String name() { return "collecting End stone (" + gathered + "/" + LOAD + "):"; }
    @Override public String skillName() { return "end_exit"; }

    @Override Skill next(EntityPlayerMPFake p) {
        gathered = p.getInventory().countItem(Items.END_STONE) - before;
        if (stage > 0 && stage < 6 && gathered >= LOAD) stage = 6;
        switch (stage) {
            case 0 -> {
                if (!others.ready(p)) return new LookRound(others);
                if (++trenches > TRENCHES) return fail("no End stone to dig here");
                start = p.blockPosition().immutable();
                way = side(p);
                if (way == null) return fail("no End stone to dig here");
                stage = 1;
                return cut(p, start.relative(way).below());
            }
            case 1 -> { stage = 2; return new EndMove(trail, start.relative(way).below(), false, 8); }
            case 2 -> { stage = 3; return cut(p, start.relative(way, 2).below()); }
            case 3 -> { stage = 4; return cut(p, start.relative(way, 2).below(2)); }
            case 4 -> { stage = 5; return new EndMove(trail, start.relative(way, 2).below(2), false, 8); }
            // One cell at a time, and only into rock that can be seen. An open cell ahead is the edge of the island or a cave.
            case 5 -> {
                var ahead = start.relative(way, 3 + cells).below(2);
                var view = new EndView(p, trail);
                if (cells++ < LENGTH && view.at(ahead.getX(), ahead.getY(), ahead.getZ()) == VoidSafety.Cell.SOLID
                        && !others.keeps(ahead) && !others.keeps(ahead.above())) return new EndMove(trail, ahead, true, 8);
                stage = 7;
                return new EndMove(trail, start, true, 4 * LENGTH);
            }
            case 6 -> { stage = 7; return new EndMove(trail, start, true, 4 * LENGTH); }
            default -> {
                if (gathered >= LOAD) return null;
                // Two cells to the side, so that the next trench has walls of its own.
                stage = 0;
                cells = 0;
                return new EndMove(trail, start.relative(way.getClockWise(), 3), false, 12, 1);
            }
        }
    }

    /** The trench may end at the edge of the island or at a pillar. What was cut until then counts. */
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (stage != 5 || !p.onGround()) return false;
        stage = 6;
        return true;
    }

    /** Four cells of plain End stone in a row, seen from here. */
    private Direction side(EntityPlayerMPFake p) {
        var view = new EndView(p, trail);
        trail.stand(EndView.point(start));
        for (var side : Direction.Plane.HORIZONTAL) {
            boolean sound = true;
            for (int i = 1; i <= 4 && sound; i++) {
                var cell = start.relative(side, i);
                sound = view.at(cell.getX(), cell.getY(), cell.getZ()) == VoidSafety.Cell.AIR
                        && view.at(cell.getX(), cell.getY() - 1, cell.getZ()) == VoidSafety.Cell.SOLID
                        && p.level().getBlockState(cell.below()).is(Blocks.END_STONE)
                        && !others.keeps(p, cell.below(), p.level().getBlockState(cell.below())) && !others.keeps(cell.below(2));
            }
            if (sound) return side;
        }
        return null;
    }

    private static EndCut cut(EntityPlayerMPFake p, BlockPos pos) { return new EndCut(pos, EndCut.face(pos, p.getEyePosition())); }

    /** For a resident who goes home by itself, never for one who was told to leave: End stone into the pack when there is room, then out. */
    static Skill home(EntityPlayerMPFake p) {
        return new JobSteps() {
            private boolean dug = !ready(p);
            private EndExit exit;
            @Override String name() { return dug ? "" : "before leaving:"; }
            @Override public String skillName() { return "end_exit"; }
            @Override public int step() { return exit == null ? 0 : exit.step(); }
            @Override public boolean canResumeAway() { return true; }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (!dug) {
                    dug = true;
                    return new EndStone(actor);
                }
                return exit == null ? exit = new EndExit() : null;
            }
            // Whatever went wrong with the digging, the way home stays open.
            @Override boolean recover(EntityPlayerMPFake actor, Skill failed) { return failed instanceof EndStone; }
        };
    }
}
