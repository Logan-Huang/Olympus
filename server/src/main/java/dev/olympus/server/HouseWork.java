package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** Extra construction phases run in the existing exclusive builder order, with one physical action at a time. */
final class HouseWork extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final BlockPos origin;
    private final Consumer<Blueprint.Block> verified;
    private final List<Blueprint.Block> cells = new ArrayList<>();
    private final boolean roof;
    private final int step;
    private int fences;
    private int stairs;
    private int slabs;
    private int ladders;
    private boolean approached;
    private int index;
    private BlockPos stance;
    private Blueprint.Block pending;
    private boolean landing;
    private int descend;

    HouseWork(Tasks tasks, BuildLayout layout, BlockPos origin, Consumer<Blueprint.Block> verified,
              int worker, HouseTimber timber, boolean roof) {
        this.tasks = tasks;
        this.layout = layout;
        this.origin = origin;
        this.verified = verified;
        this.roof = roof;
        step = worker == 1 ? -1 : 1;
        if (roof) {
            // Advance across one strip at a time. Keep the next strip open as a level working platform.
            cells.addAll(layout.upper(worker).stream()
                    .sorted(Comparator.comparingInt(this::pass)
                            .thenComparingInt(b -> b.x() * step)
                            .thenComparingInt(b -> layout.local().lodge() && b.x() == 7 && b.y() >= 5
                                    ? Math.abs(4 - b.z()) : b.x() % 2 == 1 ? b.z() : -b.z())
                            .thenComparingInt(Blueprint.Block::y)).toList());
        } else {
            fences = timber.fences();
            stairs = timber.stairs();
            slabs = timber.slabs();
            ladders = timber.ladders();
        }
        if (!roof && worker == 0) {
            // Fill from the yard toward the back so the previous row is a stable work platform.
            cells.addAll(layout.local().blocks().stream().filter(b -> b.y() == -1)
                    .sorted(Comparator.comparingInt(Blueprint.Block::z).thenComparingInt(Blueprint.Block::x)).toList());
        }
    }

    /** Complete both supporting steps before climbing the central roof. Leave the wings open for descent. */
    private int pass(Blueprint.Block b) {
        if (!layout.local().lodge()) return 0;
        if (Math.abs(b.x() - 7) > 3) return 2;
        return b.y() >= 5 ? 1 : 0;
    }

    @Override String name() {
        return !roof && cells.isEmpty() ? "crafting architectural details"
                : (roof ? "raising ridge " : "laying footings ") + index + "/" + cells.size();
    }

    @Override Skill next(EntityPlayerMPFake player) {
        if (landing) {
            landing = false;
            return new BuildRow.Settle();
        }
        if (fences + stairs + slabs + ladders > 0) {
            if (!approached) {
                approached = true;
                return new WorkYard(origin, layout, 0.28);
            }
            if (stairs > 0) {
                var craft = tasks.craft("stairs", stairs);
                stairs = 0;
                return craft;
            }
            if (ladders > 0) {
                var craft = tasks.craft("ladder", ladders);
                ladders = 0;
                return craft;
            }
            if (fences > 0) {
                var craft = tasks.craft("fence", fences);
                fences = 0;
                return craft;
            }
            var craft = tasks.craft("slab", slabs);
            slabs = 0;
            return craft;
        }
        if (index == cells.size()) {
            if (roof && !cells.isEmpty()) {
                if (layout.local().tower()) {
                    // The open shaft separates this corner from the front edge. Circle the lookout
                    // on the completed deck and approach the lip from the side.
                    return switch (descend++) {
                        case 0 -> walk(5, 3, 5);
                        case 1 -> walk(1, 3, 5);
                        case 2 -> walk(1, 3, 0);
                        case 3 -> walk(5, 3, 0);
                        case 4 -> walk(5, 0, -1);
                        default -> null;
                    };
                }
                int edge = step < 0 ? 0 : layout.local().width() - 1;
                if (descend++ == 0) return walk(edge, 3, 0);
                if (descend == 2) return walk(edge, 0, -1);
            }
            return null;
        }
        var block = cells.get(index);
        int roofLevel = pass(block) == 1 ? (Math.abs(block.x() - 7) == 2 ? 4 : 5) : 3;
        var vantage = roof ? SiteSurvey.at(origin, layout, block.x() + step, roofLevel, block.z())
                : SiteSurvey.at(origin, layout, block.x(), 0, block.z() - 1);
        if (!vantage.equals(stance)) {
            stance = vantage;
            return new Walk(stance, 0.23);
        }
        String material = HouseTimber.choose(block, MenuActions.inventory(player));
        if (material == null) return fail("missing boards for " + block.role());
        pending = layout.world(new Blueprint.Block(block.x(), block.y(), block.z(), material, block.role()));
        var target = origin.offset(pending.x(), pending.y(), pending.z());
        var placement = tasks.place(material, target).timber(false);
        if (material.endsWith("_stairs")) {
            placement.slope(Direction.getApproximateNearest(target.getX() - stance.getX(), 0, target.getZ() - stance.getZ()));
        }
        return placement;
    }

    private Walk walk(int x, int y, int z) { return new Walk(SiteSurvey.at(origin, layout, x, y, z), 0.28); }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) {
            verified.accept(pending);
            landing = !player.onGround();
            index++;
        }
    }
}
