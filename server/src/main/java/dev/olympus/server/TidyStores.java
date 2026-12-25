package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Residents with nothing better to do bring the crew's own chests in from the open: empty one with ordinary clicks, take
 * it down, and put the goods into a house. Only boxes in the crew's own ledger count, never an unmarked one, and one with
 * something in it that the crew did not bring stays where it is. All that a trip remembers is where to go. The goods are
 * in the chest, in the pack or in the house at any time, so a death or a restart loses nothing that it would not lose anyway.
 */
final class TidyStores {
    /** Residents at it at once, blocks to such a chest, ticks between two trips and after one that failed. */
    private static final int CREW = 2, RANGE = 64, PAUSE = 600, MISSED = 6000;
    /** Loads for one chest, walks to it, and free slots to start with. */
    private static final int LOADS = 4, WALKS = 3, FREE = 6, STEPS = 40;
    private final Map<Agent, Integer> next = new HashMap<>();
    private final Map<Trip, BlockPos> busy = new HashMap<>();

    Skill next(Agent agent, EntityPlayerMPFake p, Tasks tasks) {
        int now = p.level().getServer().getTickCount();
        if (now < next.getOrDefault(agent, 0) || busy.size() >= CREW || !p.onGround() || !Farm.ready(p)
                || p.level() != p.level().getServer().overworld() || p.getBlockY() < HomeStores.SURFACE
                || MobDrops.night(p.level().getServer().overworld().getOverworldClockTime())
                || tasks.claims().inYard(p.blockPosition()) || free(p) < FREE) return null;
        next.put(agent, now + 100);
        var look = tasks.homes.look(agent, p, tasks);
        if (look != null) return look;
        var chest = tasks.homes.astray(p, RANGE);
        if (chest == null || busy.containsValue(chest.pos())) return null;
        // Without room for it indoors the goods are better off where they are.
        var item = chest.items().keySet().stream().filter(TransferPlan::crewCargo).findFirst().orElse("cobblestone");
        // When every shelf is full, the chest itself goes indoors. That takes a pack with room for all of it at once.
        boolean room = tasks.homes.takes(p, item) || free(p) > BoxSlots.SIZE && tasks.homes.takesWithChest(p, item);
        return room ? new Trip(agent, tasks, chest.pos()) : null;
    }

    static Civilization.Goal goal() {
        return new Civilization.Goal("Tidy up our chests", List.of("Empty a chest left outside", "Take it down",
                "Put everything into a house"), 0, "Storage belongs indoors", "");
    }

    private static long free(EntityPlayerMPFake p) {
        return p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count();
    }

    private final class Trip extends JobSteps {
        private final Agent agent;
        private final Tasks tasks;
        private final BlockPos chest;
        private final Map<String, Integer> load = new LinkedHashMap<>();
        private TakeAll taking;
        private boolean empty, packed, stay;
        private int loads, walks, steps;

        Trip(Agent agent, Tasks tasks, BlockPos chest) {
            this.agent = agent;
            this.tasks = tasks;
            this.chest = chest;
            busy.put(this, chest);
        }

        @Override String name() { return load.isEmpty() ? "Clearing away the chest at " + chest.toShortString() + " ·" : "Bringing the supplies in ·"; }

        @Override Skill next(EntityPlayerMPFake p) {
            if (++steps > STEPS) return fail("tidying up took too many steps");
            if (!p.onGround()) return new BuildRow.Settle();
            if (empty && !packed && !stay) {
                if (!HouseWalk.within(p, chest)) return approach(p);
                return new PackBox(tasks.claims(), tasks.storage(), chest);
            }
            if (!load.isEmpty()) {
                var home = tasks.homes.unload(agent, p, tasks, this::cargo);
                // The rest stays in the pack like any other supplies.
                if (home == null) return null;
                loads++;
                return home;
            }
            if (packed || stay || loads >= LOADS) return null;
            if (!HouseWalk.within(p, chest)) return approach(p);
            taking = new TakeAll(tasks.storage(), chest);
            return new AtBlock(tasks.claims(), chest, taking);
        }

        private HomeChest.Gift cargo(EntityPlayerMPFake p) {
            for (var entry : load.entrySet()) {
                int count = Math.min(64, Math.min(entry.getValue(), HomeStores.count(p, entry.getKey())));
                if (count > 0 && TransferPlan.crewCargo(entry.getKey())) return new HomeChest.Gift(entry.getKey(), count);
            }
            return null;
        }

        private Skill approach(EntityPlayerMPFake p) {
            if (++walks > WALKS + loads) {
                tasks.homes.missed(p, chest);
                return fail("cannot get to the chest");
            }
            return p.blockPosition().distSqr(chest) > 32 * 32 ? ForestReturn.homeward(tasks, p, chest, 3)
                    : new Walk(chest, walks % 2 == 1 ? 3.2 : 1.85).surfaceTrip(p.blockPosition());
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            if (child instanceof AtBlock && taking != null) {
                taking.taken().forEach((item, count) -> load.merge(item, count, Integer::sum));
                empty = taking.empty();
                // Full pack: come back for the rest. Nothing taken: what is left in there is not ours.
                stay = !empty && taking.taken().isEmpty();
                Olympus.LOG.info("event=chest_emptied agent={} at={} stacks={} empty={}", p.getScoreboardName(),
                        chest.toShortString(), taking.taken().size(), empty);
                taking = null;
            } else if (child instanceof PackBox) packed = true;
            else if (child instanceof HouseTrip home) stored(p, home);
        }

        private void stored(EntityPlayerMPFake p, HouseTrip home) {
            home.moved().forEach((item, count) -> load.computeIfPresent(item, (key, left) -> left > count ? left - count : null));
            load.keySet().removeIf(item -> HomeStores.count(p, item) == 0);
        }

        @Override boolean reposition(EntityPlayerMPFake p, Walk failed) { return Farm.ready(p) && walks < WALKS + loads; }

        @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
            if (!Farm.ready(p)) return false;
            if (failed instanceof HouseTrip home) { stored(p, home); return loads < LOADS; }
            if (failed instanceof PackBox) { stay = true; return true; }
            if (failed instanceof AtBlock && taking != null) {
                // Whatever came along before the menu closed is in the pack and goes into the house.
                taking.taken().forEach((item, count) -> load.merge(item, count, Integer::sum));
                taking = null;
                stay = true;
                return true;
            }
            return !(failed instanceof HouseWalk);
        }

        @Override public void stop(EntityPlayerMPFake p) {
            busy.remove(this);
            super.stop(p);
            int now = p.level().getServer().getTickCount();
            next.put(agent, now + (packed ? PAUSE : MISSED));
            if (!packed) tasks.homes.missed(p, chest);
        }
    }
}
