package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** One local food shift for a bare-handed cook. Only a later idle shift may take the log to the field. */
final class KitchenTimber {
    private static final int REACH = 16;
    private static final Set<String> INCIDENTAL = Set.of("bone", "feather", "phantom_membrane", "gunpowder");

    private KitchenTimber() {}

    /** Check before remembering a plot and again after the ordinary food survey.
     * Farm.ready requires the survival inventory menu and an empty cursor. */
    static boolean canCarry(EntityPlayerMPFake p) {
        return Farm.ready(p) && p.inventoryMenu.getInputGridSlots().stream().noneMatch(slot -> slot.hasItem())
                && incidental(p.getInventory());
    }

    static boolean incidental(Container bag) {
        if (bag.getContainerSize() < Inventory.INVENTORY_SIZE) return false;
        int free = 0;
        for (int i = 0; i < bag.getContainerSize(); i++) {
            var stack = bag.getItem(i);
            if (stack.isEmpty()) {
                if (i < Inventory.INVENTORY_SIZE) free++;
            } else if (i >= Inventory.INVENTORY_SIZE || !INCIDENTAL.contains(MenuActions.read(stack).id())) return false;
        }
        // The log occupies its own slot through harvest and replanting.
        return free >= 1 + VillageWork.harvestSlots(false, 0, 0, 0);
    }

    /** A drop can still be an ingredient, e.g. bone -> bone meal -> bone block. */
    static boolean spareCargo(Set<String> cargo, Map<String, Integer> due, List<SchematicMaterials.Recipe> recipes) {
        return cargo.stream().noneMatch(item -> CrewStock.uses(item, due, recipes));
    }

    // Decline a tree if even its reported position loses eligibility for the portable field shift.
    static boolean portable(BlockPos from, BlockPos yard, BlockPos aisle, int benchRangeSqr) {
        double distance = aisle.distSqr(from);
        return yard != null && yard.distSqr(from) <= 64 * 64 && distance > benchRangeSqr
                && distance <= 112 * 112 && Math.abs(aisle.getY() - from.getY()) <= 40;
    }

    /** The caller selects a remembered, due aisle before the ordinary kitchen survey. Never claim it here. */
    static Gather prepare(Agent hand, EntityPlayerMPFake p, Tasks tasks, RiversideGarden.Site field,
                          int benchRangeSqr, BiPredicate<String, String> spare) {
        var claims = tasks.claims();
        var yard = claims.meetingPoint();
        var feet = p.blockPosition();
        if (field == null || !portable(feet, yard, field.center(), benchRangeSqr)
                || !hand.id().equals(p.getUUID()) || tasks.busy(hand) || !canCarry(p)
                || !p.onGround() || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 16
                || p.level() != p.level().getServer().overworld() || !Protection.permits(p, feet)
                || Math.floorMod(p.level().getOverworldClockTime(), 24000L) >= 11000L
                || Workshop.waiting(claims, p, false) || !field.accessible(p, claims)) return null;
        // Check one active bill for the selected hand, never per tree or during roster selection.
        if (!p.getInventory().isEmpty()) {
            var sites = claims.sites();
            if (sites.size() != 1 || !(sites.iterator().next() instanceof SchematicBuild site) || !site.active()) return null;
            var recipes = SchematicRecipes.capture(p.level().getServer());
            if (!spareCargo(SchematicSupply.held(p).keySet(), site.due(), recipes)) return null;
        }
        return find(claims, p, feet, field.center(), p.level().getServer().getTickCount(), (at, log) -> {
            if (!portable(at, yard, field.center(), benchRangeSqr) || claims.inYard(at) || claims.building(at)
                    || !Protection.permits(p, at) || !Sight.spots(p, at)) return false;
            var state = p.level().getBlockState(at);
            return Survey.trunk(state) && BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(log);
        }, spare);
    }

    /** At most one report per ordinary log family. A canopy or a stale glimpse alone cannot open a job. */
    static Gather find(Claims claims, ServerPlayer p, BlockPos feet, BlockPos aisle, int tick,
                       BiPredicate<BlockPos, String> visible, BiPredicate<String, String> spare) {
        if (!claims.availableStation(p, aisle)) return null;
        String best = null;
        double nearest = Double.POSITIVE_INFINITY;
        int x = feet.getX(), z = feet.getZ();
        for (var wood : CraftPlan.woods()) {
            String log = StudioTimber.log(wood);
            if (!log.endsWith("_log")) continue;
            var report = claims.vision.forage.lead(log, x, z, x, z, REACH, tick);
            if (report == null || !log.equals(report.item())) continue;
            var at = new BlockPos(report.x(), report.y(), report.z());
            double distance = feet.distSqr(at);
            if (distance > REACH * REACH || distance >= nearest || claims.inUse(p, at) || claims.harvesting(p, at)
                    || !visible.test(at, log) || !spare.test(log, wood + "_planks")) continue;
            nearest = distance;
            best = wood;
        }
        // Gather owns the column lease and rechecks the natural tree and each break. No targeted block cutting.
        return best == null ? null : Gather.localTree(claims, feet, best);
    }
}
