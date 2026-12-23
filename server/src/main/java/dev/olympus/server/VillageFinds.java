package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;

/** Shared reports of first-hit surfaces. Never search a structure, chunk or inventory for loot. */
final class VillageFinds {
    static final int LOCAL = 32;
    private static final int SURVEY = 72;
    private record Report(int tick, StructureLoot chest) {}
    private final LinkedHashMap<BlockPos, Report> supplies = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Integer> centers = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Integer> retry = new LinkedHashMap<>();
    private final java.util.Map<java.util.UUID, Integer> nextHunt = new java.util.HashMap<>();
    private final SupplyHints hints = new SupplyHints();

    private static <T> void remember(LinkedHashMap<BlockPos, T> map, BlockPos pos, T value) {
        map.putLast(pos.immutable(), value);
        if (map.size() > 64) map.pollFirstEntry();
    }

    void seen(EntityPlayerMPFake p, BlockPos pos, BlockState state, int tick) {
        if (state.is(Blocks.BELL)) {
            remember(centers, pos, tick);
            hints.report(SupplyHints.Cue.BELL, LandmarkSight.point(pos), tick);
        } else if (state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN))
            hints.report(SupplyHints.Cue.FRAME, LandmarkSight.point(pos), tick);
        else if (state.is(Blocks.NETHERRACK))
            hints.report(SupplyHints.Cue.NETHERRACK, LandmarkSight.point(pos), tick);
        var loot = StructureChest.observed(p, pos, state);
        if (state.is(Blocks.HAY_BLOCK)) remember(supplies, pos, new Report(tick, null));
        // Only the worker managing the temple trap may approach its chests.
        else if (loot != null && loot != StructureLoot.DESERT_PYRAMID) {
            remember(supplies, pos, new Report(tick, loot));
            if (loot == StructureLoot.VILLAGE) remember(centers, pos, tick);
        } else if (!supplies.isEmpty()) supplies.remove(pos);
    }

    static boolean allowed(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        return p.level() == p.level().getServer().overworld() && Protection.permits(p, at)
                && !claims.inYard(at) && !claims.building(at);
    }

    private boolean village(BlockPos at, int now) {
        for (var e : centers.entrySet())
            if (now - e.getValue() <= 1200 && e.getKey().distSqr(at) <= 32 * 32) return true;
        return false;
    }

    static boolean ready(EntityPlayerMPFake p, Tasks tasks) {
        return Farm.ready(p) && p.onGround() && p.getInventory().getFreeSlot() >= 0
                && allowed(p, tasks.claims(), p.blockPosition());
    }

    Skill plan(EntityPlayerMPFake p, Tasks tasks, boolean combat) {
        if (!ready(p, tasks)) return null;
        int tick = p.level().getServer().getTickCount();
        for (var v : TradeSight.nearby(p, Villager.class)) remember(centers, v.blockPosition(), tick);
        var supplies = collect(p, tasks, tick, fitToScout(p) ? SURVEY : LOCAL, false);
        if (supplies != null) return supplies;
        if (combat && tick >= nextHunt.getOrDefault(p.getUUID(), 0) && village(p.blockPosition(), tick)) {
            var hunt = VillageIron.plan(p, tasks.claims());
            if (hunt != null) {
                nextHunt.put(p.getUUID(), tick + 600);
                return hunt;
            }
        }
        return investigate(p, tasks, SURVEY);
    }

    private static boolean fitToScout(EntityPlayerMPFake p) {
        return p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 12;
    }

    Skill investigate(EntityPlayerMPFake p, Tasks tasks, int radius) {
        if (!ready(p, tasks) || !fitToScout(p)) return null;
        int tick = p.level().getServer().getTickCount();
        var claims = tasks.claims();
        var site = hints.nearest(LandmarkSight.point(p.blockPosition()), tick, radius, point -> {
            var at = LandmarkSight.block(point);
            return !claims.nearSettlement(at) && allowed(p, claims, at);
        });
        if (site == null) return null;
        var survey = new SupplySurvey(tasks, this, hints, site);
        if (!claims.acquire(p, LandmarkSight.block(site.at()), survey)) return null;
        hints.sent(site, tick);
        return survey;
    }

    /** A short detour during another trip needs direct sight and cannot start a fight. */
    Skill nearby(EntityPlayerMPFake p, Tasks tasks, int radius) {
        if (radius <= 0 || supplies.isEmpty() || !ready(p, tasks)) return null;
        return collect(p, tasks, p.level().getServer().getTickCount(), Math.min(radius, Sight.VIEW), true);
    }

    private Skill collect(EntityPlayerMPFake p, Tasks tasks, int tick, int radius, boolean direct) {
        BlockPos target = null;
        int rank = Integer.MAX_VALUE;
        for (var entry : supplies.entrySet()) {
            var pos = entry.getKey();
            var report = entry.getValue();
            int distance = (int) pos.distSqr(p.blockPosition());
            if (tick - report.tick() > 1200 || distance > radius * radius || tick < retry.getOrDefault(pos, 0)
                    || !allowed(p, tasks.claims(), pos)) continue;
            if (report.chest() == null) {
                if (distance > LOCAL * LOCAL || !village(pos, tick) || p.getInventory().countItem(Items.WHEAT) >= 36
                        || p.getInventory().countItem(Items.BREAD) >= 12) continue;
                distance += 64;
            }
            if (distance < rank && (!direct || Sight.sees(p, pos))) {
                target = pos;
                rank = distance;
            }
        }
        if (target != null) {
            var job = new VillageSupplies(tasks, target, supplies.get(target).chest());
            remember(retry, target, tick + 160);
            if (tasks.claims().acquire(p, target, job)) return job;
        }
        return null;
    }
}
