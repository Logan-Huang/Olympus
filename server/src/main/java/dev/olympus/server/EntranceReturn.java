package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.HashSet;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.Set;

/** Resume at the verified entrance or after the entire left wing, before the right side starts. */
record EntranceReturn(ProjectJournal.Entry entry, BuildLayout layout, Set<Blueprint.Block> receipts,
                      Set<Blueprint.Block> temporary, boolean westComplete) {
    static EntranceReturn from(ProjectJournal.Entry entry) {
        var layout = new BuildLayout(Blueprint.receipt(entry.width(), entry.depth(), entry.cells()), false,
                entry.lockedWood() || StudioMasonry.edition(entry.name()));
        var local = layout.local();
        boolean studio = StudioMasonry.edition(entry.name()) && local.raised() && !StudioHouses.masonry(local).isEmpty();
        if (entry.state().equals("built") || !(entry.name().equals("Rustic house") || studio) || !local.house()
                || local.width() != 7 || local.depth() != 7 || local.tower())
            throw new IllegalArgumentException("Expected an unfinished 7 by 7 cottage");
        var expected = new HashSet<Blueprint.Block>();
        for (var b : local.blocks())
            if (b.y() < 0 || layout.lowerColumn(b) == layout.center() && b.y() <= 2) expected.add(layout.world(b));
        var done = new HashSet<Blueprint.Block>();
        for (int i : entry.verified()) done.add(entry.cells().get(i));
        // A previous upgrade may have retained the paid lintel normally placed by the west wing.
        if (local.raised()) {
            for (var b : local.blocks()) if (b.x() == layout.center() && b.z() == 0 && b.y() == 2
                    && done.contains(layout.world(b))) expected.add(layout.world(b));
        }
        // Classify local cells by their construction assignments before rotation.
        // A complete wing includes its lintel, deck and tiles. The ridge belongs
        // to the other worker even though it sits above the paid entrance.
        boolean west = local.raised() && !done.equals(expected);
        if (west) {
            var columns = layout.columns(1);
            for (var b : local.blocks())
                if (b.y() >= 0 && b.y() <= 2 && columns.contains(layout.lowerColumn(b))) expected.add(layout.world(b));
            for (var b : layout.upper(1)) expected.add(layout.world(b));
        }
        if (!done.equals(expected) || !done.contains(layout.plan().door()))
            throw new IllegalArgumentException("Need the complete entrance, foundations and either no wings or one complete west wing");
        if (local.raised()) return new EntranceReturn(entry, layout, Set.copyOf(done), Set.of(), west);
        var tall = layout.revised(layout.plan().raiseHome());
        var temporary = new HashSet<>(done);
        temporary.removeAll(tall.plan().blocks());
        // No foundation, post, trim, door or user building is an eligible removal target.
        if (temporary.size() != 5 || temporary.stream().anyMatch(b -> b.y() != 2
                || b.role() != Blueprint.Role.ROOF || !HouseEnvelope.family(b.item(), "_planks")
                || b.x() < 1 || b.x() > 5 || b.z() < 1 || b.z() > 5))
            throw new IllegalArgumentException("Cannot safely raise this entrance");
        done.removeAll(temporary);
        return new EntranceReturn(entry, tall, Set.copyOf(done), Set.copyOf(temporary), false);
    }

    int paidSide() {
        if (westComplete) return 1;
        return layout.local().galleries() ? GalleryWing.finished(layout, receipts) : 0;
    }

    BlockPos origin() { return new BlockPos(entry.x(), entry.y(), entry.z()); }

    boolean ownsPanel(BlockPos target, net.minecraft.world.level.block.state.BlockState state) {
        String item = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return temporary.stream().anyMatch(b -> origin().offset(b.x(), b.y(), b.z()).equals(target)
                && item.equals(b.item()) && b.role() == Blueprint.Role.ROOF && b.y() == 2
                && entry.receipt(target.getX(), target.getY(), target.getZ()).equals(b));
    }

    /** Work from below the old centerline while the side walls are still open. */
    private JobSteps lift(Claims claims) {
        return new JobSteps() {
            int z = 1;
            boolean approached;
            @Override String name() { return "raising the old ceiling"; }
            @Override Skill next(EntityPlayerMPFake p) {
                while (z <= 5) {
                    var floor = SiteSurvey.at(origin(), layout, layout.center(), 0, z);
                    if (!approached) {
                        approached = true;
                        return new Walk(floor, 0.25);
                    }
                    if (!p.onGround() || !floor.equals(p.blockPosition())) return fail("lost the floor under the beam");
                    var target = floor.above(2);
                    var hit = Sight.ray(p, Vec3.atCenterOf(target), Sight.RANGE);
                    approached = false;
                    z++;
                    // On a second attempt a panel may already be gone. Never replace or credit it twice.
                    if (hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(target).isAir()) continue;
                    if (!Sight.hits(hit, target)) return fail("can't see the old ceiling");
                    var state = p.level().getBlockState(target);
                    if (!ownsPanel(target, state)) return fail("the old ceiling changed");
                    return Excavate.panel(claims, target, state, EntranceReturn.this);
                }
                return null;
            }
        };
    }

    JobSteps check(Tasks tasks) {
        return new JobSteps() {
            int step;
            boolean yard;
            @Override String name() { return "checking the existing entrance"; }
            @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
                // The closed door was verified. An occupied retreat square can
                // be bypassed without repeating the door interaction.
                if (step != 4 || !failed.obstructed() || !temporary.isEmpty() || !Farm.ready(p)) return false;
                yard = true;
                step--;
                return true;
            }
            @Override Skill next(EntityPlayerMPFake p) {
                return switch (step++) {
                    case 0 -> WorkYard.rejoin(tasks, origin(), layout);
                    case 1 -> new Walk(SiteSurvey.at(origin(), layout, layout.center(), 0, -1), 0.25);
                    case 2 -> new DoorCheck(tasks.claims(), SiteSurvey.at(origin(), layout, layout.center(), 0, 0),
                            layout.local().door().item());
                    case 3 -> yard ? new WorkYard(tasks, origin(), layout, 0.45)
                            : new Walk(SiteSurvey.at(origin(), layout, layout.center(), 0, -2), 0.25);
                    case 4 -> temporary.isEmpty() ? null : lift(tasks.claims());
                    case 5 -> new WorkYard(tasks, origin(), layout, 0.45);
                    default -> null;
                };
            }
        };
    }
}
