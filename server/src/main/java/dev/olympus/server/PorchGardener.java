package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PorchBeds.Detail;
import dev.olympus.server.PorchBeds.Spot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Optional work after the survival shell has a full receipt. Survey first; only
 * a witnessed open planting spot can create demand for a wild cutting. */
final class PorchGardener {
    private static final class Garden {
        final PorchBeds beds;
        final Set<Spot> finished = new HashSet<>();
        final Set<Spot> open = new HashSet<>();
        long revision = -1;
        int retry;
        int survey;

        Garden(PorchBeds beds) { this.beds = beds; }
    }

    private final List<Garden> gardens = new ArrayList<>();
    private List<ProjectJournal.Entry> archive;
    private int next, examined = -1;
    private Shift active;

    Civilization.Decision plan(EntityPlayerMPFake p, Tasks tasks, Settlement settlement) {
        var homes = settlement.completed();
        if (homes.isEmpty() || active != null || settlement.pending() > 0 || !p.onGround()
                || !Farm.ready(p) || p.level() != p.level().getServer().overworld()) return null;
        int now = p.level().getServer().getTickCount();
        if (archive != homes) {
            archive = homes;
            gardens.clear();
            next = 0;
        }
        // Bound validation of old receipts when reopening a settlement.
        if (next < homes.size() && examined != now) {
            examined = now;
            var beds = PorchBeds.from(homes.get(next++));
            if (beds != null) gardens.add(new Garden(beds));
        }
        for (var garden : gardens) {
            if (now < garden.retry) continue;
            var door = pos(garden.beds.door().feet());
            if (tasks.claims().inYard(door) || p.blockPosition().distSqr(door) > 20 * 20) continue;
            var receipts = FinishReceipt.archive(p.level());
            if (garden.revision != receipts.revision()) {
                for (var spot : garden.beds.spots()) {
                    var target = pos(spot.target());
                    boolean paid = switch (spot.detail()) {
                        case PATH -> receipts.paid(target.below(), "path", "dirt_path");
                        case FLOWER -> receipts.paid(target, "flower", null);
                        case HEDGE -> receipts.paid(target, "hedge", null);
                    };
                    if (paid) {
                        garden.finished.add(spot);
                        garden.open.remove(spot);
                    } else if (garden.finished.remove(spot)) garden.survey = now;
                }
                garden.revision = receipts.revision();
            }
            if (garden.finished.size() == garden.beds.spots().size()) continue;
            var wanted = EnumSet.noneOf(Detail.class);
            for (var spot : garden.open) wanted.add(spot.detail());
            boolean survey = now >= garden.survey;
            boolean path = wanted.remove(Detail.PATH) && canPave(p);
            var stock = GardenStock.carried(p, wanted);
            var shoot = survey || stock != null || path ? null : GardenStock.find(p, tasks.claims(), wanted, homes);
            if (!survey && stock == null && !path && shoot == null) continue;
            active = new Shift(garden, tasks, shoot, survey);
            return new Civilization.Decision(new Civilization.Goal("Landscape the entrance",
                    List.of("Check the threshold", "Shape the path", "Plant the borders"),
                    survey ? 0 : path ? 1 : 2, garden.finished.size() + " of " + garden.beds.spots().size()
                    + " garden details verified", ""), active);
        }
        return null;
    }

    private static boolean canPave(EntityPlayerMPFake p) {
        if (Cultivate.tool(p, false, 1) >= 0) return true;
        if (p.getInventory().getFreeSlot() < 0) return false;
        var inventory = MenuActions.inventory(p);
        int boards = inventory.stream().filter(s -> HouseEnvelope.family(s.id(), "_planks"))
                .mapToInt(CraftPlan.Stack::count).sum();
        return boards >= (p.getInventory().countItem(Items.STICK) >= 2 ? 1 : 3)
                || CraftPlan.prepare("planks", 1, 2, inventory).isPresent();
    }

    private static BlockPos pos(Courtyard.Tile tile) { return new BlockPos(tile.x(), tile.y(), tile.z()); }

    static boolean permitted(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        return Protection.permits(p, at) && !claims.inYard(at) && !claims.building(at);
    }

    private static boolean sky(EntityPlayerMPFake p, BlockPos at, Vec3 offset) {
        var hit = Sight.ray(p, Vec3.atCenterOf(at).add(offset));
        return hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(at).isAir();
    }

    /** The actual placement/tilling click repeats all reach, claim and soil checks. */
    static boolean soil(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        return plantingPoint(p, claims, at) != null;
    }

    static Vec3 plantingPoint(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        if (!permitted(p, claims, at) || !permitted(p, claims, at.above()) || !permitted(p, claims, at.below())
                || !p.isWithinBlockInteractionRange(at.below(), 0)) return null;
        for (var offset : PLANT_OFFSETS) {
            var point = Vec3.atCenterOf(at.below()).add(0,.39,0).add(offset);
            if (p.getEyePosition().distanceToSqr(point) > 4.4 * 4.4) continue;
            var hit = Sight.ray(p, point);
            if (Sight.hits(hit, at.below()) && hit.getDirection() == Direction.UP
                    && sky(p,at,offset) && sky(p,at.above(),offset)) return point;
        }
        return null;
    }

    private static final List<Vec3> PLANT_OFFSETS = List.of(Vec3.ZERO,
            new Vec3(.25,0,.25), new Vec3(.25,0,-.25), new Vec3(-.25,0,.25), new Vec3(-.25,0,-.25));

    private final class Shift extends JobSteps {
        private final PorchApproach approach = new PorchApproach();
        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return approach.retry(failed); }
        private final Garden garden;
        private final Tasks tasks;
        private GardenStock.Shoot shoot;
        private final boolean survey;
        private int index, tools;
        private boolean arrived;
        private Spot current;

        Shift(Garden garden, Tasks tasks, GardenStock.Shoot shoot, boolean survey) {
            this.garden = garden;
            this.tasks = tasks;
            this.shoot = shoot;
            this.survey = survey;
        }

        @Override public String skillName() { return "road"; }
        @Override String name() { return "landscaping the entrance"; }

        private Skill shovel(EntityPlayerMPFake p) {
            if (++tools > 3) return fail("need a shovel");
            boolean sticks = p.getInventory().countItem(Items.STICK) < 2;
            int boards = MenuActions.inventory(p).stream().filter(s -> HouseEnvelope.family(s.id(), "_planks"))
                    .mapToInt(CraftPlan.Stack::count).sum();
            return tasks.craft(boards < (sticks ? 3 : 1) ? "planks" : sticks ? "sticks" : "wooden_shovel", 1);
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!Farm.ready(p) || p.level() != p.level().getServer().overworld()) return fail("unsafe approach");
            if (!p.onGround()) return new BuildRow.Settle();
            if (shoot != null) {
                var source = shoot;
                shoot = null;
                return new GardenStock.Collect(tasks, source);
            }
            var beds = garden.beds;
            var claims = tasks.claims();
            var door = pos(beds.door().feet());
            if (claims.inYard(door)) return fail("construction resumed");
            if (!arrived) {
                var start = pos(beds.spots().getFirst().stance());
                if (p.position().distanceToSqr(Vec3.atBottomCenterOf(start)) > 9
                        || !DoorCheck.visibleEntrance(p, door, beds.door().item())) {
                    var walk = approach.walk(p, claims, door, start);
                    return walk != null ? walk : fail("entrance changed or blocked");
                }
                arrived = true;
            }
            while (index < beds.spots().size()) {
                current = beds.spots().get(index);
                if (garden.finished.contains(current) || !survey && !garden.open.contains(current)) { index++; continue; }
                var detail = current.detail();
                boolean pave = detail == Detail.PATH;
                var material = pave ? null : GardenStock.carried(p, EnumSet.of(detail));
                boolean supplied = pave ? canPave(p) : material != null;
                if (!survey && !supplied) { index++; continue; }
                var target = pos(current.target());
                if (!pave && p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(target))
                        || !soil(p, claims, target)
                        || pave && !Sight.hits(Sight.ray(p,Vec3.atCenterOf(target.below()).add(0,.42,0)),target.below())) {
                    if (!Sight.sees(p, target)) {
                        var walk = approach.walk(p, claims, target, pos(current.stance()));
                        if (walk != null) return walk;
                    }
                    garden.open.remove(current);
                    index++;
                    continue;
                }
                garden.open.remove(current);
                var floor = p.level().getBlockState(target.below());
                if (pave && floor.is(Blocks.DIRT_PATH)) { garden.finished.add(current); index++; continue; }
                if (!floor.is(Blocks.DIRT) && !floor.is(Blocks.GRASS_BLOCK)) { index++; continue; }
                garden.open.add(current);
                if (!supplied) { index++; continue; }
                if (pave && Cultivate.tool(p, false, 1) < 0) return shovel(p);
                return pave ? new Cultivate(claims, target.below(), false)
                        : new GardenStock.Plant(claims, target, material);
            }
            return null;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof Cultivate || child instanceof GardenStock.Plant) {
                var at = pos(current.target());
                if (child instanceof Cultivate) FinishReceipt.record(p, at.below(), "path");
                else FinishReceipt.record(p, at, current.detail() == Detail.HEDGE ? "hedge" : "flower");
                garden.finished.add(current);
                garden.open.remove(current);
                index++;
            }
        }

        @Override public void stop(EntityPlayerMPFake p) {
            super.stop(p);
            if (active != this) return;
            active = null;
            int now = p.level().getServer().getTickCount();
            garden.retry = now + (done() ? 8 : 180);
            if (survey || !done()) garden.survey = now + (done() ? 2400 : 600);
        }
    }
}
