package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;

import java.util.TreeMap;

/** Test only: what {@link Quarry} says to every stone within its twelve blocks and one step up or down, and what {@link RockFaces} does. */
final class RockCensus {
    private RockCensus() {}

    static String line(EntityPlayerMPFake p, Claims claims) {
        var refused = new TreeMap<String, Integer>();
        var terrain = new NavigationTerrain(p);
        int stone = 0, faces = 0;
        for (var scan = new QuarryScan(); !scan.exhausted();) {
            var offset = scan.next();
            for (int dy = -1; dy <= 1; dy++) {
                var pos = p.blockPosition().offset(offset.x(), dy, offset.z());
                if (!p.level().getBlockState(pos).is(Blocks.STONE)) continue;
                boolean open = false;
                for (var side : Direction.values()) open |= p.level().getBlockState(pos.relative(side)).getCollisionShape(p.level(), pos.relative(side)).isEmpty();
                if (!open) continue;
                stone++;
                if (RockFaces.face(p, claims, pos, Blocks.STONE) != null) faces++;
                var above = p.level().getBlockState(pos.above());
                boolean floor = false;
                for (var side : Direction.Plane.HORIZONTAL) {
                    var at = terrain.at(new NavigationRoute.Cell(pos.relative(side).getX(), pos.relative(side).getZ()));
                    floor |= at.usable() && Math.abs(at.y() - pos.getY()) < 0.01;
                }
                refused.merge(claims.inYard(pos) || claims.building(pos) ? "yard" : dy != 0 ? "level" : !Sight.sees(p, pos) ? "centre_hidden"
                        : above.is(Blocks.SNOW) ? "snow_on_top" : !above.isAir() ? "covered" : !floor ? "no_floor_of_its_height" : "taken", 1, Integer::sum);
            }
        }
        return "open_stone=" + stone + " quarry=" + refused + " rock_faces=" + faces;
    }
}
