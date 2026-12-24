package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What else a site needs and may lie beside the way of somebody who is out for one material. Gravel, moss and a few flowers
 * come along with the sand, instead of one trip for each. A look costs six rays however many kinds are due.
 */
final class Wayside {
    /** Something that shows from here. */
    record Stop(String item, int count, OutcropSight.Find find) {}

    /** Stops in one trip, blocks to the side of the way, slots that stay free for the load itself. */
    private static final int STOPS = 8, ASIDE = 20, ROOM = 3;
    private static final int RAYS = 6, REPORTS = 10;

    private final Claims claims;
    private final Map<String, Integer> due = new LinkedHashMap<>();
    private final Map<String, OutcropSight> sights = new LinkedHashMap<>();
    private int stops, index, looks;

    Wayside(Claims claims, List<WayWant> wants, BlockPos from, BlockPos to) {
        this.claims = claims;
        for (var want : wants) {
            due.put(want.item(), want.count());
            sights.put(want.item(), new OutcropSight(claims, want.item(), from, to));
        }
    }

    private static boolean room(EntityPlayerMPFake p) {
        int free = 0;
        for (int slot = 0; slot < 36 && free < ROOM; slot++) if (p.getInventory().getItem(slot).isEmpty()) free++;
        return free >= ROOM;
    }

    /** Null most of the time. Asked every other tick on the way. */
    Stop look(EntityPlayerMPFake p, float yaw) {
        if (due.isEmpty() || stops >= STOPS || !room(p)) return null;
        if (++looks % REPORTS == 0) {
            // Somebody has seen it close to here.
            var item = due.keySet().stream().skip(looks / REPORTS % due.size()).findFirst().orElseThrow();
            var patch = claims.vision.forage.lead(item, p.getBlockX(), p.getBlockZ(), p.getBlockX(), p.getBlockZ(), ASIDE, p.level().getServer().getTickCount());
            var find = patch == null ? null : sights.get(item).recheck(p, patch);
            return find == null ? null : stop(item, find);
        }
        var eye = p.getEyePosition();
        for (int i = 0; i < RAYS; i++) {
            int j = index++ % 72;
            int pitch = switch (j / 24) { case 0 -> 10; case 1 -> 5; default -> 25; };
            var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw + j % 24 * 15).scale(ASIDE)));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            for (var e : sights.entrySet()) {
                if (!due.containsKey(e.getKey()) || !e.getValue().wants(state)) continue;
                var find = e.getValue().inspect(p, hit);
                if (find != null) return stop(e.getKey(), find);
            }
        }
        return null;
    }

    private Stop stop(String item, OutcropSight.Find find) {
        stops++;
        return new Stop(item, due.get(item), find);
    }

    /** Back on the way with so many of them. A spot that gave nothing is not looked at again. */
    void left(Stop stop, int got) {
        int left = due.get(stop.item()) - got;
        if (left <= 0) due.remove(stop.item());
        else due.put(stop.item(), left);
        if (got <= 0) sights.get(stop.item()).skip(stop.find());
    }
}
