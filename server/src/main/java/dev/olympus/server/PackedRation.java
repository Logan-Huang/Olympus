package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;

import java.util.function.Predicate;

/** A reason to make room, never a pickup or a claim on the food. */
final class PackedRation {
    private PackedRation() {}

    static boolean eligible(int food, int searching, Skill action, boolean foraging) {
        return food == 0 && searching >= 400 && (action == null || foraging && action instanceof Walk);
    }

    static boolean nearby(EntityPlayerMPFake p, Claims claims) {
        // Provisions quite properly requires room before it offers a pickup walk.
        // Here we only need evidence that paying for room now could help.
        var contact = p.getBoundingBox().inflate(1, .5, 1);
        int budget = 8;
        for (var item : Recovery.candidates(p, 4)) {
            if (budget-- == 0) break;
            if (!Provisions.visible(p, item) || !item.onGround() || item.hasPickUpDelay()
                    || !Reflexes.edible(item.getItem()) || p.distanceToSqr(item) > 16
                    || Math.abs(item.getY() - p.getY()) > .25 || contact.intersects(item.getBoundingBox())
                    || !claims.salvage.safe(p, item)) continue;
            var terrain = new NavigationTerrain(p, false).onFoot();
            return clear(new Cell(p.getBlockX(), p.getBlockZ()), new Cell(item.getBlockX(), item.getBlockZ()),
                    cell -> Protection.canWalk(p, new BlockPos(cell.x(), p.getBlockY(), cell.z()))
                            && terrain.at(cell).level(p.getY()));
        }
        return false;
    }

    // One short level approach, including both sides of any diagonal. Never infer a floor across a gap.
    static boolean clear(Cell from, Cell to, Predicate<Cell> level) {
        if (Math.abs(from.x() - to.x()) > 4 || Math.abs(from.z() - to.z()) > 4) return false;
        for (int x = Math.min(from.x(), to.x()); x <= Math.max(from.x(), to.x()); x++)
            for (int z = Math.min(from.z(), to.z()); z <= Math.max(from.z(), to.z()); z++)
                if (!level.test(new Cell(x, z))) return false;
        return true;
    }
}
