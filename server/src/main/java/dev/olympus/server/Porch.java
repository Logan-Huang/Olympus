package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

/** Install two exterior lights when the crew had to skip lighting the starter. */
final class Porch {
    private boolean assigned;

    Civilization.Decision plan(EntityPlayerMPFake p, Tasks tasks, Settlement settlement, int logs, int boards) {
        if (assigned || settlement.completed().isEmpty()) return null;
        var inv = p.getInventory();
        boolean torches = inv.countItem(Items.TORCH) >= 2;
        boolean coal = inv.countItem(Items.COAL) + inv.countItem(Items.CHARCOAL) > 0;
        if (!torches && (inv.countItem(Items.STICK) < 1 || !coal
                && (inv.countItem(Items.COBBLESTONE) < 8 || logs < 1 || boards < 1))) return null;
        for (var home : settlement.completed()) {
            if (!home.name().equals("Starter base") || home.width() != 3 || home.depth() != 4
                    || home.cells().stream().anyMatch(b -> b.role() == Blueprint.Role.LIGHT)) continue;
            var yard = new BlockPos(home.x() + 1, home.y(), home.z() - 3);
            if (p.blockPosition().distSqr(yard) > 64 * 64 || tasks.claims().inYard(yard)) continue;
            assigned = true;
            return new Civilization.Decision(new Civilization.Goal("Light the shelter entrance",
                    List.of("Walk to the yard, prepare torches and light both sides"), 0,
                    torches ? "Carrying torches" : coal ? "Carrying fuel and sticks" : "Making charcoal from timber", ""),
                    new Lighting(tasks, yard, !torches && !coal));
        }
        return null;
    }

    private static final class Lighting extends JobSteps {
        private final Tasks tasks;
        private final BlockPos yard;
        private final BlockPos furnace;
        private final boolean kiln;
        private int step;
        private BlockEntity installed;

        Lighting(Tasks tasks, BlockPos yard, boolean kiln) {
            this.tasks = tasks;
            this.yard = yard;
            furnace = yard.east(2);
            this.kiln = kiln;
        }
        @Override String name() { return "lighting the shelter entrance"; }

        @Override Skill next(EntityPlayerMPFake p) {
            while (step < 9) {
                int stage = step++;
                switch (stage) {
                    case 0 -> { return new Walk(kiln ? yard.east() : yard, 0.38); }
                    case 1 -> {
                        if (kiln) {
                            if (tasks.claims().building(furnace) || Place.support(p, furnace, true) == null)
                                return fail("no furnace site");
                            return new Walk(yard, 0.4);
                        }
                    }
                    case 2 -> { if (kiln) return tasks.craft("furnace", 1); }
                    case 3 -> { if (kiln) return tasks.place("furnace", furnace).approachFrom(yard.east()); }
                    case 4 -> {
                        if (kiln) {
                            if (installed == null || installed.isRemoved() || !Sight.sees(p, furnace)
                                    || p.level().getBlockEntity(furnace) != installed) return fail("furnace changed");
                            return tasks.smelt("charcoal", 1, furnace);
                        }
                    }
                    case 5 -> { if (p.getInventory().countItem(Items.TORCH) < 2) return tasks.craft("torch", 1); }
                    case 6 -> { if (kiln) return new Walk(yard, 0.38); }
                    case 7, 8 -> {
                        int side = stage == 7 ? -1 : 1;
                        for (int distance : new int[]{1, 2}) {
                            var target = yard.offset(side * distance, 0, 2);
                            if (!tasks.claims().building(target) && !tasks.claims().inYard(target)
                                    && Place.support(p, target, true) != null && !Place.occupied(p, target))
                                return tasks.place("torch", target);
                        }
                        return fail("porch obstructed");
                    }
                }
            }
            return null;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (step == 4 && child instanceof Place && Sight.sees(p, furnace)
                    && p.level().getBlockState(furnace).is(Blocks.FURNACE))
                installed = p.level().getBlockEntity(furnace);
        }
    }
}
