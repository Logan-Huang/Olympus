package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
    private String collecting;
    private int before;
    private int stops, index, looks, bank;
    private BlockPos emptyBank;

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

    /** A single bed can expose many neighbouring clay blocks. Leave it before trying another detour. */
    int wanted(String item, BlockPos feet) {
        if (emptyBank != null && item.equals("clay_ball")
                && feet.atY(emptyBank.getY()).distSqr(emptyBank) < ASIDE * ASIDE) return 0;
        return due.getOrDefault(item, 0);
    }

    /** Null most of the time. Asked every other tick on the way. */
    Stop look(EntityPlayerMPFake p, float yaw) {
        if (due.isEmpty() || stops >= STOPS || !room(p)) return null;
        var feet = p.blockPosition();
        boolean clay = wanted("clay_ball", feet) > 0;
        if (!clay && due.size() == 1 && due.containsKey("clay_ball")) return null;
        if (++looks % REPORTS == 0) {
            // Somebody has seen it close to here.
            var item = due.keySet().stream().skip(looks / REPORTS % due.size()).findFirst().orElseThrow();
            if (wanted(item, feet) == 0) return null;
            var patch = claims.vision.forage.lead(item, p.getBlockX(), p.getBlockZ(), p.getBlockX(), p.getBlockZ(), ASIDE, p.level().getServer().getTickCount());
            var find = patch == null ? null : sights.get(item).recheck(p, patch);
            return find == null ? null : stop(item, find, Procure.stock(p, item));
        }
        var eye = p.getEyePosition();
        int rays = RAYS;
        // Spend one of the usual rays on the adjacent shallow bed. The cut still needs
        // OutcropSight's dry footing, water depth, permission and crosshair checks.
        if (clay && p.onGround() && !p.isInLiquid()) {
            var bed = p.blockPosition().relative(Direction.from2DDataValue(bank++ % 4)).below(2);
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(bed).add(0, .98, 0));
            var find = sights.get("clay_ball").inspect(p, hit);
            if (find != null && find.pos().equals(bed)) return stop("clay_ball", find, Procure.stock(p, "clay_ball"));
            rays--;
        }
        for (int i = 0; i < rays; i++) {
            int j = index++ % 72;
            int pitch = switch (j / 24) { case 0 -> 10; case 1 -> 5; default -> 25; };
            var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw + j % 24 * 15).scale(ASIDE)));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var state = p.level().getBlockState(hit.getBlockPos());
            for (var e : sights.entrySet()) {
                if (wanted(e.getKey(), feet) == 0 || !e.getValue().wants(state)) continue;
                var find = e.getValue().inspect(p, hit);
                if (find != null) return stop(e.getKey(), find, Procure.stock(p, e.getKey()));
            }
        }
        return null;
    }

    Stop stop(String item, OutcropSight.Find find, int inPack) {
        stops++;
        collecting = item;
        before = inPack;
        return new Stop(item, due.get(item), find);
    }

    /** The pack is already counted. On the final detour only that pickup can still arrive.
     * A stack can enter the pack several ticks before the detour settles in left(). */
    void reserve(Map<String, Integer> held, Map<String, Integer> pack, boolean searching) {
        due.forEach((item, count) -> {
            boolean active = item.equals(collecting);
            if (!active && (!searching || stops >= STOPS)) return;
            int picked = active ? Math.max(0, pack.getOrDefault(item, 0) - before) : 0;
            if (picked < count) held.merge(item, count - picked, Integer::sum);
        });
    }

    /** Back on the way with so many of them. A spot that gave nothing is not looked at again. */
    void left(Stop stop, int got, BlockPos feet) {
        collecting = null;
        int left = due.get(stop.item()) - Math.max(0, got);
        if (left <= 0) due.remove(stop.item());
        else due.put(stop.item(), left);
        if (got <= 0 && stop.item().equals("clay_ball")) emptyBank = feet.immutable();
        if (got <= 0) sights.get(stop.item()).skip(stop.find());
    }
}
