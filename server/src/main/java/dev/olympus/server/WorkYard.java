package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.List;

/** Approach the surveyed workbench from the front strip. A blocked route may have a clear parallel aisle. */
final class WorkYard implements Skill {
    private final Tasks tasks;
    private final List<BlockPos> positions;
    private final double radius;
    private int attempt;
    private Skill walk;
    private Skill repair;
    private final BlockPos bench;
    private final boolean crafting;
    private final java.util.Set<BlockPos> tried = new java.util.HashSet<>();
    private final java.util.Set<NavigationRoute.Cell> banks = new java.util.HashSet<>();
    private Skill detour;
    private int detours;
    private int settle;
    private boolean checkedRoom;
    private BlockPos entranceOrigin;
    private BuildLayout entrancePlan;

    // Only a resumed build with a paid door can take this route.
    static WorkYard rejoin(Tasks tasks, BlockPos origin, BuildLayout plan) {
        var yard = new WorkYard(tasks, origin, plan, 0.45);
        yard.entranceOrigin = origin;
        yard.entrancePlan = plan;
        return yard;
    }

    private boolean inside(BlockPos pos) {
        var plan = entrancePlan;
        if (plan == null || pos.getY() != entranceOrigin.getY()) return false;
        var a = SiteSurvey.at(entranceOrigin, plan, 1, 0, 1);
        var b = SiteSurvey.at(entranceOrigin, plan, plan.local().width()-2, 0, plan.local().depth()-2);
        return pos.getX() >= Math.min(a.getX(), b.getX()) && pos.getX() <= Math.max(a.getX(), b.getX())
                && pos.getZ() >= Math.min(a.getZ(), b.getZ()) && pos.getZ() <= Math.max(a.getZ(), b.getZ());
    }

    WorkYard(Tasks tasks, BlockPos origin, BuildLayout layout, double radius) {
        this(tasks, origin, layout, radius, false);
    }

    WorkYard(Tasks tasks, BlockPos origin, BuildLayout layout, double radius, boolean crafting) {
        this.tasks = tasks;
        int center = layout.center();
        this.crafting = crafting;
        this.bench = SiteSurvey.at(origin, layout, center - 2, 0, -3);
        positions = List.of(SiteSurvey.at(origin, layout, center, 0, -3),
                SiteSurvey.at(origin, layout, center - 1, 0, -2),
                SiteSurvey.at(origin, layout, center - 1, 0, -3),
                SiteSurvey.at(origin, layout, center, 0, -2));
        this.radius = radius;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (repair != null) return repair.tick(player);
        if (detour != null) {
            var result = detour.tick(player);
            if (result == Outcome.RUNNING) return result;
            detour.stop(player);
            detour = null;
            if (!Farm.ready(player)) return Outcome.FAILED;
            settle = result == Outcome.FAILED ? 20 : 4;
            return Outcome.RUNNING;
        }
        if (settle > 0) {
            --settle;
            return Outcome.RUNNING;
        }
        // Regrouping or a stock visit can leave a worker inside a different
        // house. Its only exit may face directly away from this workbench.
        if (walk == null && !checkedRoom && player.onGround()
                && player.level() == player.level().getServer().overworld()) {
            checkedRoom = true;
            detour = tasks.furnishings.leaveRoom(tasks.assignedBuilder(player), player, tasks, tasks.settlement);
            if (detour != null) {
                Olympus.LOG.info("event=yard_leave_home agent={} from={}", player.getScoreboardName(),
                        player.blockPosition().toShortString());
                return Outcome.RUNNING;
            }
        }
        if (walk == null && player.onGround() && inside(player.blockPosition())) {
            var plan = entrancePlan;
            entrancePlan = null;
            int center = plan.center();
            var door = SiteSurvey.at(entranceOrigin, plan, center, 0, 0);
            detour = new CustomExit(tasks.claims(), door, plan.local().door().item(),
                    SiteSurvey.at(entranceOrigin, plan, center, 0, 1),
                    SiteSurvey.at(entranceOrigin, plan, center, 0, -1));
            Olympus.LOG.info("event=yard_exit agent={} door={}", player.getScoreboardName(), door.toShortString());
            return Outcome.RUNNING;
        }
        // The real workbench interaction still checks reach, line of sight and its menu.
        if (crafting && player.onGround() && Farm.ready(player) && player.getDeltaMovement().horizontalDistance() < 0.025
                && player.getEyePosition().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(bench)) < 4 * 4
                && Protection.permits(player, bench) && Sight.sees(player, bench)
                && player.level().getBlockState(bench).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE))
            return Outcome.SUCCESS;
        if (walk == null) {
            var destination = positions.get(attempt);
            walk = ForestReturn.homeward(tasks, player, destination, attempt == 0 ? radius : 0.32);
            if (walk instanceof Walk leg) {
                // ForestReturn already budgets for the valley between distant
                // hills. Local bank avoidance would force the entire journey
                // to stay within one block of the workbench elevation.
                if (destination.distSqr(player.blockPosition()) < 32 * 32) {
                    if (player.getY() > destination.getY() + 1.25) leg.timberTrip(player.blockPosition(), tasks.claims());
                    leg.skirtBank(player.blockPosition(), banks);
                }
            }
        }
        var result = walk.tick(player);
        if (result == Outcome.SUCCESS && crafting && player.onGround() && Farm.ready(player)
                && YardBench.missing(player, bench)) {
            walk.stop(player);
            walk = null;
            repair = new YardBench(tasks, bench);
            return Outcome.RUNNING;
        }
        if (result != Outcome.FAILED || !(walk instanceof Walk leg) || !leg.obstructed() || !Farm.ready(player)) return result;
        Olympus.LOG.info("event=yard_blocked agent={} from={} goal={} reason={}",player.getScoreboardName(),
                player.blockPosition().toShortString(), positions.get(attempt).toShortString(), walk.detail());
        if (detours < 4 && player.blockPosition().distSqr(positions.getFirst()) > 36) {
            ++detours;
            walk.stop(player);
            walk = null;
            var here = player.blockPosition();
            if (here.getY() < positions.getFirst().getY() && detours <= 2)
                detour = LedgeExit.repair(player, tasks);
            if (detour == null) {
                banks.add(new NavigationRoute.Cell(here.getX(), here.getZ()));
                detour = new YardApproach(positions.getFirst(), tried);
            }
            return Outcome.RUNNING;
        }
        if (attempt + 1 >= positions.size()) return result;
        walk.stop(player);
        walk = null;
        ++attempt;
        if (attempt == positions.size() - 1) banks.clear(); // last try allows a formerly crowded spot
        Olympus.LOG.info("event=yard_retry agent={} approach={}", player.getScoreboardName(), positions.get(attempt));
        return Outcome.RUNNING;
    }

    // A fresh walk starts at the safe landing, never at the bank we just fled.
    // Leave an irreversible child action to its own interruption policy.
    @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
        if (repair != null) return false;
        if (detour != null && !(detour instanceof YardApproach) && !detour.yieldForRetreat(player)) return false;
        if (walk != null && !walk.yieldForRetreat(player)) return false;
        if (detour != null) detour.stop(player);
        detour = walk = null;
        settle = 0;
        checkedRoom = false;
        return true;
    }

    @Override public String skillName() { return "workyard"; }

    @Override public void stop(EntityPlayerMPFake player) {
        if (repair != null) repair.stop(player);
        if (detour != null) detour.stop(player);
        if (walk != null) walk.stop(player);
    }

    @Override public String detail() {
        if (repair != null) return repair.detail();
        if (detour != null) return detour.detail();
        return walk == null ? "rechecking workbench access" : walk.detail();
    }
}
