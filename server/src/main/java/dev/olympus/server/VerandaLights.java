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
    private boolean approached;
    private Rail rail = Rail.DIRECT;
    private enum Rail { DIRECT, EXIT, RETRY }
    private int checks;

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
        if (!approached) {
            approached = true;
            var here = player.blockPosition();
            var left = SiteSurvey.at(origin, layout, -1, 0, -2);
            var right = SiteSurvey.at(origin, layout, layout.local().width(), 0, -2);
            var corner = here.distSqr(left) <= here.distSqr(right) ? left : right;
            // A timber courier can finish behind the house. Approach the yard
            // along the nearer flank before lining up a precise click at the post.
            if (here.distSqr(corner) > 100) return ForestReturn.homeward(tasks, player, corner, 1.25);
        }
        if (rail == Rail.EXIT) {
            rail = Rail.RETRY;
            var left = SiteSurvey.at(origin, layout, -1, 0, 1);
            var right = SiteSurvey.at(origin, layout, layout.local().width(), 0, 1);
            return new Walk(player.blockPosition().distSqr(left) <= player.blockPosition().distSqr(right) ? left : right, 0.32);
        }
        if (!walked) {
            walked = true;
            return new Walk(SiteSurvey.at(origin, layout, lamp.x(), 0, -2), 0.28);
        }
        var target = SiteSurvey.at(origin, layout, lamp.x(), lamp.y(), lamp.z());
        // A departing roofer can cross this sightline. Wait, then sidestep once on
        // the surveyed approach. Never retry a click or count a pre-existing light.
        if (!Protection.permits(player, target) || !Protection.permits(player, target.below()))
            return fail("protected veranda");
        var hit = Place.support(player, target, true);
        if (hit == null || !hit.getBlockPos().equals(target.below()) || Place.occupied(player, target)) {
            if (++checks > 60) return fail("veranda post obstructed");
            if (checks == 16) {
                int side = lamp.x() < layout.center() ? 1 : -1;
                return new Walk(SiteSurvey.at(origin, layout, lamp.x() + side, 0, -2), 0.28);
            }
            return new BuildRow.Settle();
        }
        return tasks.place("torch", target);
    }

    @Override boolean reposition(EntityPlayerMPFake player, Walk failed) {
        if (!failed.obstructed() || !player.onGround() || !Farm.ready(player)) return false;
        // A blocked long approach can still use the direct walk. If the
        // veranda rail trapped us under the eaves, walk out the open end.
        if (!walked) return true;
        if (rail != Rail.DIRECT || checks != 0) return false;
        walked = false;
        rail = Rail.EXIT;
        return true;
    }

    @Override void completed(EntityPlayerMPFake player, Skill child) {
        if (child instanceof Place) {
            verify.accept(layout.world(lamps.get(index++)));
            walked = false;
            checks = 0;
        }
    }
}
