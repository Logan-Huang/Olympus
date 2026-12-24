package dev.olympus.server;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Holes that nobody saw being made: from before the record began, from a time without a server log, or cut by the crew itself.
 * A resident who comes by a finished building looks at a few of its cells each tick. Only a cell in plain sight is compared
 * with the receipt. The rule for whose wish a difference is: another block that somebody put there stays, and so does a gap of up
 * to six cells beside one. An empty cell, or one with loose earth in it, is damage unless a person was seen changing it.
 */
final class DamageAudit {
    static final int RAYS = 6, PROBES = 256, OPENING = 6;
    private static final double RANGE = 16;
    /** A building is looked over again after a day. */
    private static final long AGAIN = 24_000;
    /** The crew closes what it opens, a trapped resident's way out for instance. This long after, an opening is damage. */
    private static final long DOUBT = 1200;

    private static final class Look {
        final BitSet seen = new BitSet();
        int cursor;
        long since;
    }

    private final SiteReceipts receipts;
    private final Map<String, Look> looks = new HashMap<>();
    private final Long2LongOpenHashMap doubts = new Long2LongOpenHashMap();
    private int turn;

    DamageAudit(SiteReceipts receipts) { this.receipts = receipts; }

    /** A resident has taken a block out of a finished building. */
    void doubt(SiteReceipts.Building building, BlockPos pos, long now) {
        if (doubts.size() < 1024) doubts.put(pos.asLong(), now + DOUBT);
        looks.remove(building.id);
    }

    void tick(ServerLevel level, DamageLedger ledger) {
        var residents = level.players().stream().filter(p -> ChangeOrigin.resident(p) && p.isAlive()).toList();
        if (residents.isEmpty()) return;
        var p = residents.get(Math.floorMod(turn++, residents.size()));
        SiteReceipts.Building nearest = null;
        double best = RANGE * RANGE;
        for (var building : receipts.all()) {
            var site = ledger.site(building.id);
            if (!building.finished || building.undrawn() || site != null && site.released) continue;
            double distance = distance(building, p.getEyePosition());
            if (distance > RANGE * RANGE) continue;
            var look = looks.get(building.id);
            // One that is done makes room for its neighbour.
            if (look != null && building.size() > 0 && look.seen.cardinality() >= building.size() && level.getGameTime() - look.since < AGAIN) continue;
            if (distance < best || nearest == null) {
                nearest = building;
                best = distance;
            }
        }
        if (nearest == null) return;
        if (nearest.cells() == null) receipts.load(nearest);
        else look(level, p, nearest, ledger);
    }

    private static double distance(SiteReceipts.Building b, Vec3 eye) {
        double x = Math.max(0, Math.max(b.corner.getX() - eye.x, eye.x - b.corner.getX() - b.width));
        double y = Math.max(0, Math.max(b.corner.getY() - eye.y, eye.y - b.corner.getY() - b.height));
        double z = Math.max(0, Math.max(b.corner.getZ() - eye.z, eye.z - b.corner.getZ() - b.length));
        return x * x + y * y + z * z;
    }

    private void look(ServerLevel level, ServerPlayer p, SiteReceipts.Building building, DamageLedger ledger) {
        long now = level.getGameTime();
        var look = looks.computeIfAbsent(building.id, id -> new Look());
        if (look.since == 0 || now - look.since >= AGAIN) {
            look.seen.clear();
            look.since = now;
        }
        var eye = p.getEyePosition();
        int size = building.size();
        for (int probe = 0, rays = 0; probe < Math.min(PROBES, size) && rays < RAYS; probe++) {
            int n = look.cursor = (look.cursor + 1) % size;
            if (look.seen.get(n)) continue;
            var pos = building.at(n);
            var centre = Vec3.atCenterOf(pos);
            if (eye.distanceToSqr(centre) > RANGE * RANGE || !level.isLoaded(pos)) continue;
            if (ledger.missing(pos) != null || ledger.kept(building.id, pos)) {
                look.seen.set(n);
                continue;
            }
            if (!doubts.isEmpty() && doubts.containsKey(pos.asLong())) {
                if (now < doubts.get(pos.asLong())) continue;
                doubts.remove(pos.asLong());
            }
            rays++;
            var hit = Sight.ray(p, centre, Sight.RANGE);
            if (hit == null || hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(pos)) continue;
            look.seen.set(n);
            var found = level.getBlockState(pos);
            var target = building.target(pos);
            if (CellMatch.alike(target, found) || target.canBeReplaced()) continue;
            if (CellMatch.gone(found) || CellMatch.filled(found)) {
                if (!ledger.lose(building.entry(), pos, target, DamageLedger.Cause.SEEN, now)) continue;
                Olympus.LOG.info("event=damage_seen by={} building=\"{}\" at={} missing={} found={}", p.getScoreboardName(), building.name,
                        pos.toShortString(), CellMatch.path(target.getBlock()), CellMatch.path(found.getBlock()));
                opening(ledger, building.id, pos, size);
            } else {
                ledger.keep(building.entry(), pos, size);
                for (var side : Direction.values()) opening(ledger, building.id, pos.relative(side), size);
            }
        }
    }

    /** A small gap beside something a person put there is a window or a passage of theirs, not a hole. */
    static void opening(DamageLedger ledger, String id, BlockPos from, int size) {
        var site = ledger.site(id);
        if (site == null || !seen(site, from)) return;
        var gap = new LinkedHashSet<BlockPos>(List.of(from));
        var next = new ArrayDeque<BlockPos>(gap);
        boolean theirs = false;
        while (!next.isEmpty()) {
            var pos = next.poll();
            for (var side : Direction.values()) {
                var beside = pos.relative(side);
                theirs |= site.kept.contains(beside);
                if (seen(site, beside) && gap.add(beside)) next.add(beside);
            }
            if (gap.size() > OPENING) return;
        }
        if (theirs) for (var pos : gap) ledger.keep(site, pos, size);
    }

    private static boolean seen(DamageLedger.Site site, BlockPos pos) {
        var loss = site.lost.get(pos);
        return loss != null && loss.cause() == DamageLedger.Cause.SEEN;
    }
}
