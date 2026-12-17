package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** The foreman carries surplus torches to completed posts. No inventory is transferred remotely. */
final class VerandaLights extends JobSteps {
    private final Tasks tasks;
    private final BuildLayout layout;
    private final BlockPos origin;
    private final List<Blueprint.Block> lamps;
    private final Consumer<Blueprint.Block> verify;
    private int index;
    private boolean walked;

    VerandaLights(Tasks tasks, BuildLayout layout, BlockPos origin, Set<Integer> columns, Consumer<Blueprint.Block> verify) {
        this.tasks = tasks;
        this.layout = layout;
        this.origin = origin;
        this.verify = verify;
        lamps = layout.local().blocks().stream().filter(b -> b.role() == Blueprint.Role.LIGHT
                && columns.contains(b.x()) && b.z() == 0).sorted(Comparator.comparingInt(Blueprint.Block::x)).toList();
    }

    @Override String name() { return "lighting veranda " + index + "/" + lamps.size(); }

    @Override Skill next(EntityPlayerMPFake player) {
        if (index == lamps.size()) return null;
        var lamp = lamps.get(index);
        if (!walked) {
            walked = true;
            return new Walk(SiteSurvey.at(origin, layout, lamp.x(), 0, -2), 0.28);
        }
        return tasks.place("torch", SiteSurvey.at(origin, layout, lamp.x(), lamp.y(), lamp.z()));
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) {
            verify.accept(layout.world(lamps.get(index++)));
            walked = false;
        }
    }
}
