package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Replan between columns. Never replay the earlier survey, terrain changes or station placement. */
record GalleryReturn(BlockPos origin, BuildLayout layout, Set<Blueprint.Block> receipts,
                     Set<Integer> lamps, List<HouseTimber> kits, Set<Integer> finishedSides) {
    static GalleryReturn from(ProjectJournal.Entry entry, List<EntityPlayerMPFake> workers) {
        var layout = new BuildLayout(Blueprint.receipt(entry.width(), entry.depth(), entry.cells()), false,
                entry.lockedWood() || StudioMasonry.edition(entry.name()));
        var plan = layout.local();
        if (!plan.galleries() || plan.lodge() || entry.state().equals("built") || entry.verified().isEmpty())
            throw new IllegalArgumentException("Need a partially built 11 by 7 house");
        var done = new HashSet<Blueprint.Block>();
        for (int i : entry.verified()) done.add(entry.cells().get(i));
        var origin = new BlockPos(entry.x(), entry.y(), entry.z());
        var lamps = new HashSet<Integer>();
        var complete = new HashSet<Integer>();
        var kits = new java.util.ArrayList<HouseTimber>();
        for (int index = 0; index < 3; index++) {
            var worker = workers.get(index);
            var cost = new HashMap<String, Integer>();
            var columns = layout.columns(index);
            var upper = layout.upper(index);
            int roof = 0;
            for (var b : plan.blocks()) {
                boolean placed = done.contains(layout.world(b));
                if (b.y() < 0 || layout.lowerColumn(b) == layout.center() && b.y() <= 2) {
                    if (!placed) throw new IllegalArgumentException("Need finished foundations and entrance");
                    continue;
                }
                if (index == 0 || !(b.y() > 2 ? upper.contains(b) : columns.contains(layout.lowerColumn(b)))) continue;
                if (placed) {
                    if (b.y() > 2) roof++;
                    continue;
                }
                if (b.role() == Blueprint.Role.LIGHT && b.z() == 0) lamps.add(b.x());
                else cost.merge(b.item(), 1, Integer::sum);
            }
            if (roof > 0 && roof != upper.size() || index > 0 && roof > 0 && !cost.isEmpty())
                throw new IllegalArgumentException("A partial upper roof needs a separate access route");
            if (index > 0 && cost.isEmpty()) complete.add(index);
            var bag = MenuActions.inventory(worker);
            var kit = layout.reserve(cost, bag, false);
            if (!GalleryRoof.supplied(cost, bag))
                throw new IllegalArgumentException("Need more stone for sills or roof on " + entry.workers().get(index));
            if (kit.logs() > 0) throw new IllegalArgumentException(entry.workers().get(index) + " needs "
                    + (kit.exact() == null ? kit.logs() + " more logs" : kit.exact().shortage()));
            kits.add(kit);
        }
        if (workers.getFirst().getInventory().countItem(Items.TORCH) < lamps.size())
            throw new IllegalArgumentException("Give the foreman the remaining veranda torches");
        return new GalleryReturn(origin, layout, Set.copyOf(done), Set.copyOf(lamps), List.copyOf(kits), Set.copyOf(complete));
    }

    JobSteps arrive(Tasks tasks, int index) {
        var kit = kits.get(index);
        return new JobSteps() {
            int step;
            int mill;
            @Override String name() { return index == 0 ? "checking the existing entrance" : "returning with supplies"; }
            @Override Skill next(EntityPlayerMPFake player) {
                if (index == 0) {
                    return switch (step++) {
                        case 0 -> WorkYard.rejoin(tasks, origin, layout);
                        case 1 -> new Walk(SiteSurvey.at(origin, layout, layout.center(), 0, -1), 0.25);
                        case 2 -> new DoorCheck(tasks.claims(), SiteSurvey.at(origin, layout, layout.center(), 0, 0),
                                layout.local().door().item());
                        case 3 -> layout.local().raised()
                                ? new Walk(SiteSurvey.at(origin, layout, layout.center(), 0, -2), 0.24) : null;
                        default -> null;
                    };
                }
                if (step == 0) {
                    if (kit.exact() != null && mill < kit.exact().milling().size())
                        return tasks.craft(kit.exact().milling().get(mill++));
                    step++;
                    if (kit.exact() == null && kit.batches() > 0) return tasks.craft("planks", kit.batches());
                }
                if (step == 1) {
                    step++;
                    if (kit.sticks() > 0) return kit.exact() == null ? tasks.craft("sticks", kit.sticks())
                            : tasks.craft(kit.exact().assembly("sticks", kit.sticks()));
                }
                return null;
            }
        };
    }
}
