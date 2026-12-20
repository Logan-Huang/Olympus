package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Pay for and install one lower wall column before the full roof kit is available. */
final class FrameWork extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final BlockPos origin;
    private final GalleryFrame frame;
    private final GalleryFrame.Section section;
    private final Consumer<Blueprint.Block> verify;
    private int step;
    private int count;
    private int mill;
    private int cut;

    FrameWork(Tasks tasks, BuildLayout layout, BlockPos origin, GalleryFrame frame,
              GalleryFrame.Section section, Consumer<Blueprint.Block> verify) {
        this.tasks = tasks;
        this.layout = layout;
        this.origin = origin;
        this.frame = frame;
        this.section = section;
        this.verify = verify;
    }

    int logsMissing() { return section.logsMissing(); }
    String missingSpecies() { return section.missingSpecies(); }

    @Override String name() { return "framing the entrance · " + count + "/" + section.cells().size(); }

    @Override Skill next(EntityPlayerMPFake p) {
        var kit = section.kit();
        while (true) {
            switch (step++) {
                case 0 -> { return new WorkYard(tasks, origin, layout, 0.28, kit.fences() > 0); }
                case 1 -> {
                    if (kit.exact() != null) {
                        if (mill < kit.exact().milling().size()) {
                            step--;
                            return tasks.craft(kit.exact().milling().get(mill++));
                        }
                    } else if (kit.batches() > 0) return tasks.craft("planks", kit.batches());
                }
                case 2 -> {
                    if (kit.sticks() > 0) return kit.exact() == null ? tasks.craft("sticks", kit.sticks())
                            : tasks.craft(kit.exact().assembly("sticks", kit.sticks()));
                }
                case 3 -> {
                    if (kit.exact() != null) {
                        if (cut < kit.exact().cuts().size()) {
                            step--;
                            return tasks.craft(kit.exact().cuts().get(cut++));
                        }
                        step++;
                        continue;
                    }
                    if (kit.fences() > 0 && CraftPlan.prepare("fence", kit.fences(), 3, MenuActions.inventory(p)).isEmpty())
                        return tasks.craft("planks", 1);
                }
                case 4 -> { if (kit.fences() > 0) return tasks.craft("fence", kit.fences()); }
                case 5 -> {
                    var palette = HousePalette.plan(layout.local(), List.of(section.column()), MenuActions.inventory(p));
                    var row = new BuildRow(tasks, origin, section.column(), layout, palette, actual -> {
                        frame.verify(section.cells().get(count++), actual);
                        verify.accept(actual);
                    }, Set.of(section.column()));
                    row.skipReceipts(frame.receipts());
                    row.funded(section.cells(), section.panes());
                    return row;
                }
                default -> { return count == section.cells().size() ? null : fail("missing column receipts"); }
            }
        }
    }
}
