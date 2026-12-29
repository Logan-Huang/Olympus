package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.function.Predicate;

/** A critical resident can approach a visible crew box. Recheck
 * the witness and menu at arm's reach before handling any items. */
record RecoveryPantry(BlockPos pos, Skill use) {
    private record Option(BlockPos pos, String ration) {}

    /** A helper can fetch one credited portion from a visible crew chest.
     * Recheck the same menu after the walk and never deposit a helper's cargo. */
    static Skill forDelivery(EntityPlayerMPFake p, Tasks tasks, java.util.function.BooleanSupplier requested) {
        if (p.getInventory().getFreeSlot() < 0) return null;
        var visit = find(p, tasks, false, ignored -> true);
        if (visit == null) return null;
        if (visit.use() instanceof AtBlock) return visit.use();
        return new JobSteps() {
            private boolean approached, collected;
            @Override String name() { return "collecting a crew ration"; }
            @Override Skill next(EntityPlayerMPFake worker) {
                if (collected) return null;
                if (worker != p || !requested.getAsBoolean() || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0)
                    return fail("cannot carry a ration");
                if (!approached) {
                    approached = true;
                    return visit.use();
                }
                var pickup = find(p, tasks, false, visit.pos()::equals);
                if (pickup == null || !(pickup.use() instanceof AtBlock)) return fail("ration no longer available");
                collected = true;
                return pickup.use();
            }
        };
    }

    static final class Cache extends JobSteps {
        private final Tasks tasks;
        private final BlockPos here, table, box;
        private final MineSpace space = new MineSpace();
        private int ticks, stacks;
        private boolean started, retrieved;

        Cache(Tasks tasks, BlockPos here, BlockPos table, BlockPos box) {
            this.tasks = tasks;
            this.here = here;
            this.table = table;
            this.box = box;
        }

        @Override String name() { return "making room for a meal"; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++ticks > 240 || !p.isAlive() || p.isOnFire() || p.isInLiquid()) return Outcome.FAILED;
            return super.tick(p);
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!started) {
                if (!p.blockPosition().equals(here) || !Farm.ready(p, true) || !p.onGround()) return fail("unsafe landing");
                started = true;
                if (table == null) return tasks.place("chest", box);
                if (p.getInventory().countItem(net.minecraft.world.item.Items.CRAFTING_TABLE) > 1
                        && p.getInventory().getFreeSlot() < 0) {
                    var slot = space.rationSlot(p, tasks, table, box);
                    if (slot != MineSpace.Slot.FREED) return fail("no spare bench slot " + slot);
                }
                return Workshop.BenchJob.pantry(tasks, here, table, box);
            }
            if (retrieved) return null;
            if (!tasks.storage().owns(p, box)) return fail("lost pantry receipt");
            var load = BuildCargo.next(MenuActions.inventory(p), BuildCargo.RESERVED);
            if (load != null && stacks++ < 3)
                return new AtBlock(tasks.claims(), box, Transfer.stow(load.item(), load.count(), box, tasks.storage()));
            retrieved = true;
            return space.retrieve(p, tasks, true);
        }
    }

    static RecoveryPantry find(EntityPlayerMPFake p, Tasks tasks, boolean allowStow,
                               Predicate<BlockPos> available) {
        var ledger = tasks.storage();
        boolean packed = p.getInventory().getFreeSlot() < 0;
        // One whole ordinary stack can go into shared storage. Retain at
        // least a working stack, all altered items, tools and valuables.
        var cargo = packed ? BuildCargo.next(MenuActions.inventory(p), BuildCargo.RESERVED) : null;
        if (packed && cargo == null) return null;
        var dimension = p.level().dimension().identifier().toString();
        var choices = new java.util.ArrayList<Option>();
        for (var entry : ledger.entries()) {
            var at = entry.at();
            if (!entry.crew() || !dimension.equals(at.dimension())) continue;
            var pos = new BlockPos(at.x(), at.y(), at.z());
            if (p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 16 || !available.test(pos)
                    || tasks.claims().inYard(pos)) continue;
            String ration = null;
            if (ledger.fresh(entry)) for (String item : MealPolicy.RATIONS) {
                if (entry.credited().getOrDefault(item, 0) > 0) {
                    ration = item;
                    break;
                }
            }
            if (packed) {
                var space = ledger.space(entry);
                // After restart a receipt may lack a current menu layout.
                // Only a fresh transfer can establish capacity and stock.
                if (space != null && space.capacity(cargo.item()) < cargo.count()) continue;
            }
            if (ration != null || packed && allowStow) choices.add(new Option(pos, ration));
        }
        choices.sort(Comparator.comparing((Option option) -> option.ration() == null)
                .thenComparingDouble(option -> option.pos().distSqr(p.blockPosition())));
        int rays = 0;
        for (var option : choices) {
            var pos = option.pos();
            if (++rays > 4) break;
            if (!Protection.permits(p, pos) || !Sight.sees(p, pos)) continue;
            if (p.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 4.3 || !p.isWithinBlockInteractionRange(pos, 0)) {
                if (Math.abs(pos.getY() - p.getBlockY()) > 2
                        || !tasks.claims().salvage.safePath(p, Vec3.atCenterOf(pos))) continue;
                return new RecoveryPantry(pos, Walk.toSafety(p, pos, 2.3));
            }
            // Re-select after each verified transfer. If another resident
            // took the last portion, the menu must never manufacture credit.
            var transfer = packed ? Transfer.stow(cargo.item(), cargo.count(), pos, ledger)
                    : new Transfer(option.ration(), 1, false, pos, ledger).shared();
            return new RecoveryPantry(pos, new AtBlock(tasks.claims(), pos, transfer));
        }
        return null;
    }
}
