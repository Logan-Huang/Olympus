package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PorchBeds.Detail;
import dev.olympus.server.PorchBeds.Spot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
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
            if (now < garden.retry || garden.finished.size() == garden.beds.spots().size()) continue;
            var door = pos(garden.beds.door().feet());
            if (tasks.claims().inYard(door) || p.blockPosition().distSqr(door) > 20 * 20) continue;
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

    private static boolean sky(EntityPlayerMPFake p, BlockPos at) {
        var hit = Sight.ray(p, Vec3.atCenterOf(at));
        return hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(at).isAir();
    }

    /** The actual placement/tilling click repeats all reach, claim and soil checks. */
    static boolean soil(EntityPlayerMPFake p, Claims claims, BlockPos at) {
        if (!permitted(p, claims, at) || !permitted(p, claims, at.above()) || !permitted(p, claims, at.below())
                || !sky(p,at) || !sky(p,at.above())) return false;
        var hit = Sight.ray(p, Vec3.atCenterOf(at.below()).add(0,.39,0));
        return Sight.hits(hit, at.below()) && hit.getDirection() == Direction.UP;
    }

    private final class Shift extends JobSteps {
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
                if (!at(p, start)) return new Walk(start, .34).surfaceTrip(p.blockPosition());
                var top = door.above();
                var hit = Sight.ray(p, Vec3.atCenterOf(top).add(door.getX()-start.getX(),0,door.getZ()-start.getZ()));
                if (!Protection.permits(p, top) || !Sight.hits(hit, top)
                        || !BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(top).getBlock()).getPath()
                        .equals(beds.door().item())) return fail("entrance changed");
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
                var stance = pos(current.stance());
                if (!at(p, stance)) return new Walk(stance, .34).surfaceTrip(p.blockPosition());
                var target = pos(current.target());
                garden.open.remove(current);
                if (!soil(p, claims, target)) { index++; continue; }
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

        private boolean at(EntityPlayerMPFake p, BlockPos stance) {
            return p.position().distanceToSqr(Vec3.atBottomCenterOf(stance)) < .42 * .42;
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
