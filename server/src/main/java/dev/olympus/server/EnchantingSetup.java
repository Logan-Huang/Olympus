package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static dev.olympus.server.Progression.count;

/**
 * The enchanting_table job. Make a table from a book, two diamonds and four obsidian (the book from
 * paper and leather), then set it two blocks ahead on a clear, level five-by-five patch. Carried
 * bookshelves go on the outer ring first, placed from where the table will stand, with the one-block
 * gap vanilla needs and an opening toward the worker.
 */
final class EnchantingSetup extends JobSteps {
    private final Tasks tasks;
    private BlockPos origin;
    private Direction forward;
    private boolean noSite;
    private BlockPos table;
    private List<BlockPos> shelves = List.of();
    private int shelf;
    private int placedShelves;
    private int skippedShelves;
    private boolean found;
    private boolean placed;
    private boolean inside;
    private boolean front;
    private boolean crafting;
    private int stage;
    private int rounds;
    private int ticks;
    private String progress = "checking enchanting table supplies";

    EnchantingSetup(Tasks tasks) { this.tasks = tasks; }

    /** Automatic setup uses existing shelves only. Keep books and timber for homes and tools. */
    static EnchantingSetup shared(Tasks tasks) {
        var setup = new EnchantingSetup(tasks);
        setup.crafting = true;
        return setup;
    }

    static int score(EntityPlayerMPFake p) {
        if (count(p, Items.ENCHANTING_TABLE) > 0) return 100;
        return Math.min(2, count(p, Items.DIAMOND)) * 20 + Math.min(4, count(p, Items.OBSIDIAN)) * 8
                + Math.min(1, count(p, Items.BOOK)) * 20 + Math.min(15, count(p, Items.BOOKSHELF));
    }

    @Override public int step() { return stage; }
    @Override String name() { return progress; }
    @Override public String skillName() { return "enchanting_table"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 6000) {
            fail("setup timed out");
            return Outcome.FAILED;
        }
        return super.tick(p);
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (found || placed) return null;
        if (++rounds > 80) return fail("too many steps");
        if (!Farm.ready(p) || !p.onGround()) return fail("need safe footing and a free hand");
        if (origin == null) {
            origin = p.blockPosition().immutable();
            var seen = Stations.visible(p, Blocks.ENCHANTING_TABLE);
            if (seen != null) {
                found = true;
                table = seen;
                Stations.remember(p, Blocks.ENCHANTING_TABLE, seen, p.blockPosition());
                progress = "already have an enchanting table at " + seen.toShortString() + " with " + power(p, seen)
                        + " bookshelves in range";
                return null;
            }
        }
        if (count(p, Items.ENCHANTING_TABLE) == 0) {
            stage = 0;
            String missing = EnchantPlan.tableShortfall(count(p, Items.DIAMOND), count(p, Items.OBSIDIAN),
                    count(p, Items.BOOK), count(p, Items.PAPER), count(p, Items.SUGAR_CANE), count(p, Items.LEATHER));
            if (!missing.isEmpty()) return fail(missing);
            stage = 1;
            var heading = p.getDirection();
            if (count(p, Items.BOOK) == 0) {
                progress = "making a book";
                if (count(p, Items.PAPER) < 3) return Workshop.craft(tasks, p, heading, "paper", 1);
                return tasks.craft("book", 1);
            }
            progress = "crafting an enchanting table";
            return Workshop.craft(tasks, p, heading, "enchanting_table", 1);
        }
        // Spare books and planks become more shelves, up to the fifteen vanilla counts.
        if (!crafting) {
            crafting = true;
            int extra = 0;
            for (int n = EnchantPlan.MAX_SHELVES - count(p, Items.BOOKSHELF); n > 0 && extra == 0; n--)
                if (CraftPlan.prepare("bookshelf", n, 3, MenuActions.inventory(p)).isPresent()) extra = n;
            if (extra > 0) {
                progress = "crafting " + extra + " bookshelves";
                return Workshop.craft(tasks, p, p.getDirection(), "bookshelf", extra);
            }
        }
        stage = 2;
        if (forward == null && !noSite) {
            if (p.blockPosition().distSqr(origin) > 2) return new Walk(origin, 0.3);
            for (var dir : Direction.Plane.HORIZONTAL) {
                if (site(p, dir)) {
                    forward = dir;
                    break;
                }
            }
            if (forward == null) noSite = true;
            else {
                table = at(EnchantPlan.Offset.of(0, 0));
                var cells = new ArrayList<BlockPos>();
                for (var cell : EnchantPlan.shelves(Math.min(EnchantPlan.MAX_SHELVES, count(p, Items.BOOKSHELF))))
                    cells.add(at(cell));
                shelves = List.copyOf(cells);
                Olympus.LOG.info("event=enchanting_site agent={} table={} facing={} shelves={}", p.getScoreboardName(),
                        table.toShortString(), forward, shelves.size());
            }
        }
        if (noSite) {
            // Somewhere to enchant still beats nothing. Shelves need the full patch.
            for (var dir : Direction.Plane.HORIZONTAL) {
                var pos = p.blockPosition().relative(dir);
                // Packing the crafting table can leave a shoulder over the next cell.
                if (!p.getBoundingBox().inflate(0.06).intersects(new net.minecraft.world.phys.AABB(pos))
                        && Progression.open(tasks, p, pos)) {
                    table = pos.immutable();
                    progress = "placing the enchanting table";
                    return tasks.place("enchanting_table", pos).station();
                }
            }
            return fail("no open spot beside me for an enchanting table");
        }
        if (shelf < shelves.size()) {
            // Every outer-ring cell is within reach from the table's own cell, before the table is there.
            if (!inside) {
                inside = true;
                progress = "placing bookshelves";
                return new Walk(table, 0.2);
            }
            var target = shelves.get(shelf);
            return new Attempt(tasks.place("bookshelf", target).station());
        }
        if (!front) {
            front = true;
            return new Walk(at(EnchantPlan.FRONT), 0.2);
        }
        progress = "placing the enchanting table";
        return tasks.place("enchanting_table", table).station();
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Attempt attempt) {
            if (attempt.succeeded()) placedShelves++;
            else {
                skippedShelves++;
                Olympus.LOG.info("event=enchanting_shelf_skipped agent={} at={} detail={}", p.getScoreboardName(),
                        shelves.get(shelf).toShortString(), attempt.detail());
            }
            shelf++;
        } else if (child instanceof Place && table != null && p.level().getBlockState(table).is(Blocks.ENCHANTING_TABLE)) {
            placed = true;
            Stations.remember(p, Blocks.ENCHANTING_TABLE, table, p.blockPosition());
            int power = power(p, table);
            progress = "set up an enchanting table at " + table.toShortString() + " with " + power + " bookshelves in range"
                    + (noSite ? "; no clear level five by five patch for bookshelves" : "")
                    + (skippedShelves > 0 ? "; " + skippedShelves + " shelves could not be placed" : "");
            Olympus.LOG.info("event=enchanting_table agent={} table={} shelves={} power={} skipped={} site={}",
                    p.getScoreboardName(), table.toShortString(), placedShelves, power, skippedShelves, !noSite);
        }
    }

    private BlockPos at(EnchantPlan.Offset cell) {
        int fx = forward.getStepX();
        int fz = forward.getStepZ();
        return origin.relative(forward, 2).offset(cell.dx(fx, fz), 0, cell.dz(fx, fz));
    }

    /** Count the shelves vanilla will use: the same rule the menu applies. */
    static int power(EntityPlayerMPFake p, BlockPos table) {
        int power = 0;
        for (var offset : EnchantingTableBlock.BOOKSHELF_OFFSETS)
            if (EnchantingTableBlock.isValidBookShelf(p.level(), table, offset)) power++;
        return Math.min(EnchantPlan.MAX_SHELVES, power);
    }

    /**
     * A clear, level patch two blocks ahead. Each cell must be open to the eye and its floor face in view.
     * The worker's own cell is the entrance. Plants that a placement replaces are fine.
     */
    private boolean site(EntityPlayerMPFake p, Direction dir) {
        var level = p.level();
        int fx = dir.getStepX();
        int fz = dir.getStepZ();
        var center = origin.relative(dir, 2);
        for (var cell : EnchantPlan.site()) {
            var pos = center.offset(cell.dx(fx, fz), 0, cell.dz(fx, fz));
            if (cell.equals(EnchantPlan.ENTRANCE)) continue;
            var floor = pos.below();
            if (!Protection.permits(p, pos) || !Protection.permits(p, pos.above()) || tasks.claims().building(pos)
                    || tasks.claims().inYard(pos) || Place.occupied(p, pos)) return false;
            // Only what the eye reaches: the cell itself is empty or a tuft, and its floor face shows.
            var look = Sight.ray(p, Vec3.atCenterOf(pos));
            if (look == null || look.getType() != HitResult.Type.MISS && !Sight.hits(look, pos)) return false;
            var state = level.getBlockState(pos);
            if (!state.isAir() && !NavigationTerrain.cover(state)) return false;
            var top = Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, -0.05, 0));
            if (!Sight.hits(top, floor) && !(NavigationTerrain.cover(state) && Sight.hits(top, pos))
                    || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return false;
            // The worker walks through the front cell to the table cell, so both need headroom.
            if (cell.equals(EnchantPlan.FRONT) || cell.ring() == 0) {
                var head = Sight.ray(p, Vec3.atCenterOf(pos.above()));
                if (head == null || head.getType() != HitResult.Type.MISS || !Protection.permits(p, pos.above(2))) return false;
            }
        }
        return true;
    }

    /** Run one placement and record a miss instead of failing the whole setup. */
    private static final class Attempt implements Skill {
        private final Skill inner;
        private boolean succeeded;
        private String detail;

        Attempt(Skill inner) {
            this.inner = inner;
            detail = inner.detail();
        }

        boolean succeeded() { return succeeded; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var result = inner.tick(p);
            detail = inner.detail();
            if (result == Outcome.RUNNING) return result;
            succeeded = result == Outcome.SUCCESS;
            return Outcome.SUCCESS;
        }

        @Override public String detail() { return detail; }
        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return inner.yieldForRetreat(p); }
        @Override public void stop(EntityPlayerMPFake p) { inner.stop(p); }
    }
}
