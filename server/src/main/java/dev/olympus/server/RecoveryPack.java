package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** One or two paid crafts after a starving resident exhausted the non-spending options. */
final class RecoveryPack implements Skill {
    private final Agent idle;
    private final Tasks tasks;
    private final PackRoom.Handles handles;
    private final Skill craft;
    private List<ItemStack> expected;

    static Skill prepare(Agent idle, EntityPlayerMPFake p, Tasks tasks) {
        if (p.getFoodData().getFoodLevel() != 0 || tasks.busy(idle) || p.getOffhandItem().isEmpty()) return null;
        var stock = MenuActions.inventory(p);
        var handles = PackRoom.handles(stock);
        if (handles != null) return free(idle, tasks, due -> reserved(handles.family(), due))
                ? new RecoveryPack(idle, p, tasks, handles) : null;
        var arrows = Arrows.quote(stock);
        if (arrows == null || !safe(idle, p) || !Farm.ready(p, true) || !free(idle, tasks, arrows::reserved)) return null;
        var stack = p.getInventory().getItem(arrows.destination());
        if (stack.getMaxStackSize() - stack.getCount() < 4 * arrows.runs().size()) return null;
        var claims = tasks.claims();
        var table = Workshop.withinReach(p, Blocks.CRAFTING_TABLE, pos -> !claims.inYard(pos)
                && !claims.building(pos) && claims.availableStation(p, pos));
        if (table != null) return new Fletch(idle, p, tasks, arrows, table, null);
        // A busy station is still somebody's workplace. Never put another table beside it.
        if (Workshop.withinReach(p, Blocks.CRAFTING_TABLE, ignored -> true) != null) return null;
        var bench = RationBench.find(p, claims, stock);
        return bench == null || !free(idle, tasks, bench::reserved) ? null
                : new Fletch(idle, p, tasks, arrows, bench.table, bench);
    }

    private RecoveryPack(Agent idle, EntityPlayerMPFake p, Tasks tasks, PackRoom.Handles handles) {
        this.idle = idle;
        this.tasks = tasks;
        this.handles = handles;
        craft = tasks.craft(handles.plan().recipe(), handles.plan().batches());
        expected = snapshot(p);
    }

    private static List<ItemStack> snapshot(EntityPlayerMPFake p) {
        return inventory(p).stream().map(ItemStack::copy).toList();
    }

    static List<ItemStack> inventory(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        var items = new ArrayList<ItemStack>(bag.getContainerSize());
        for (int i = 0; i < bag.getContainerSize(); i++) items.add(bag.getItem(i));
        return items;
    }

    static boolean unchanged(List<ItemStack> expected, List<ItemStack> current) {
        if (current.size() != expected.size()) return false;
        for (int i = 0; i < expected.size(); i++)
            if (!ItemStack.matches(expected.get(i), current.get(i))) return false;
        return true;
    }

    static boolean reserved(String wood, Map<String, Integer> due) {
        if (due.size() > 128) return true;
        for (var line : due.entrySet()) {
            if (line.getValue() <= 0) continue;
            String item = line.getKey();
            if (item.startsWith(wood + "_") || item.startsWith("stripped_" + wood + "_")) return true;
            var recipe = CraftPlan.bill(item, item);
            if (recipe.isPresent() && (recipe.get().inputs().containsKey("#planks")
                    || recipe.get().inputs().containsKey("#slabs") || recipe.get().inputs().containsKey("#logs"))) return true;
        }
        return false;
    }

    private static boolean free(Agent idle, Tasks tasks, Predicate<Map<String, Integer>> reserved) {
        if (tasks.busy(idle)) return false;
        var claims = tasks.claims();
        if (claims.sites().isEmpty()) return !claims.keepTimber(idle);
        // Check one itemized order at most. Keep every unfinished course
        // even if another worker currently carries the same material.
        return claims.sites().size() == 1 && claims.sites().iterator().next() instanceof SchematicBuild build
                && build.active() && !build.working(idle) && !build.volunteers(idle)
                && !build.vacancies.containsKey(idle) && !reserved.test(build.due());
    }

    private static boolean safe(Agent idle, EntityPlayerMPFake p) {
        return idle.id().equals(p.getUUID()) && p.getFoodData().getFoodLevel() == 0
                && p.onGround() && Protection.permits(p, p.blockPosition())
                && p.level() == p.level().getServer().overworld() && MealRequests.needs(p) && MealRun.portions(p) == 0;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!Farm.ready(p, true) || !safe(idle, p) || !unchanged(expected, inventory(p))
                || !free(idle, tasks, due -> reserved(handles.family(), due))) return Outcome.FAILED;
        var result = craft.tick(p);
        if (result == Outcome.RUNNING) expected = snapshot(p);
        if (result != Outcome.SUCCESS) return result;
        if (p.getInventory().getFreeSlot() < 0 || !handles.after().equals(MenuActions.inventory(p))) return Outcome.FAILED;
        Olympus.LOG.info("event=recovery_pack agent={} wood={} sticks={} freeSlot=true",
                p.getScoreboardName(), handles.family(), handles.plan().made());
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return "making space for a ration"; }
    @Override public void stop(EntityPlayerMPFake p) { craft.stop(p); }

    /** Empty just the feather slot. Leave a flint for ignition and four handles beyond the whole site's bill. */
    record Arrows(List<CraftPlan> runs, int destination, int spareSticks) {
        static Arrows quote(List<Stack> stock) {
            if (stock.size() != 36 || stock.contains(Stack.EMPTY)) return null;
            int feather = single(stock, "feather"), arrow = single(stock, "arrow");
            int flint = single(stock, "flint"), stick = single(stock, "stick");
            if (feather < 0 || arrow < 0 || flint < 0 || stick < 0) return null;
            int times = stock.get(feather).count();
            int spare = stock.get(stick).count() - times - 4;
            if (times < 1 || times > 2 || spare < 0 || stock.get(flint).count() <= times) return null;
            var runs = CraftPlan.prepare("arrow", times, 3, stock).orElse(List.of());
            if (runs.size() != times || stock.get(arrow).count() + 4 * times > 64
                    || runs.stream().anyMatch(run -> !run.output().equals("arrow") || run.amount() != 4
                    || run.transfers().size() != 3)) return null;
            return new Arrows(runs, arrow, spare);
        }

        private static int single(List<Stack> stock, String id) {
            int found = -1;
            for (int i = 0; i < stock.size(); i++) if (stock.get(i).id().equals(id)) {
                if (found >= 0) return -1;
                found = i;
            }
            return found;
        }

        boolean reserved(Map<String, Integer> due) {
            if (due.size() > 128) return true;
            long left = spareSticks;
            for (var line : due.entrySet()) {
                if (line.getValue() <= 0) continue;
                String id = line.getKey();
                if (id.equals("flint") || id.equals("feather") || id.equals("stick")) return true;
                if (SchematicPlan.SOURCES.contains(id) || FramePalette.panel(id) || FramePalette.post(id)
                        || FramePalette.pane(id) || id.endsWith("_wall") || id.endsWith("_slab")
                        || id.endsWith("_stairs")) continue;
                // Resolve species-specific fences and gates. Decline unpriced work and indirect
                // inputs outside the ordinary torch -> lantern chain.
                var recipe = CraftPlan.recipeFor(id);
                if (recipe == null) return true;
                var bill = CraftPlan.bill(recipe, id).orElse(null);
                if (bill == null || bill.inputs().containsKey("flint") || bill.inputs().containsKey("feather")) return true;
                long batches = Math.ceilDiv(line.getValue(), bill.count());
                left -= batches * bill.inputs().getOrDefault("stick", 0);
                left -= Math.ceilDiv(batches * bill.inputs().getOrDefault("torch", 0), 4);
                if (left < 0) return true;
            }
            return false;
        }

        /** Predict a single payment on copies, including the exact merge destination. */
        List<ItemStack> after(List<ItemStack> before, int batch) {
            var paid = new ArrayList<>(before);
            var run = runs.get(batch);
            for (var move : run.transfers()) {
                int slot = move.inventorySlot();
                var input = paid.get(slot);
                paid.set(slot, input.copyWithCount(input.getCount() - 1));
            }
            var arrows = paid.get(destination);
            paid.set(destination, arrows.copyWithCount(arrows.getCount() + run.amount()));
            return paid;
        }
    }

    /** Borrow first. Only the temporary table this job just paid for may be taken back. */
    private static final class Fletch implements Skill {
        private final Agent idle;
        private final Tasks tasks;
        private final Arrows arrows;
        private final BlockPos table;
        private final RationBench bench;
        private List<ItemStack> expected;
        private CraftingMenu opened;
        private int batch;
        private boolean closed;

        Fletch(Agent idle, EntityPlayerMPFake p, Tasks tasks, Arrows arrows, BlockPos table, RationBench bench) {
            this.idle = idle;
            this.tasks = tasks;
            this.arrows = arrows;
            this.table = table;
            this.bench = bench;
            expected = snapshot(p);
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            var claims = tasks.claims();
            if (closed || !safe(idle, p) || !MenuActions.canUseMenu(p) || p.isOnFire() || p.isInLiquid()
                    || !free(idle, tasks, due -> arrows.reserved(due) || bench != null && bench.reserved(due))
                    || claims.inYard(table) || claims.building(table)
                    || !Protection.permits(p, table) || !p.isWithinBlockInteractionRange(table, 0)) return Outcome.FAILED;
            if (bench != null) {
                if (!Survival.allowed(idle, p) || !bench.stillHere(p, claims, this)) return Outcome.FAILED;
                if (batch == arrows.runs().size()) {
                    var result = bench.recover(p, expected);
                    return result == Outcome.SUCCESS ? receipt(p) : result;
                }
            }
            if (batch >= arrows.runs().size() || !unchanged(expected, inventory(p))) return Outcome.FAILED;
            if (bench != null && !bench.placed()) {
                expected = bench.place(p, claims, this, expected);
                return expected == null ? Outcome.FAILED : Outcome.RUNNING;
            }
            if (!Sight.sees(p, table) || !p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE)
                    || !claims.acquire(p, table, this)) return Outcome.FAILED;
            if (opened == null) {
                if (p.containerMenu != p.inventoryMenu || p.inventoryMenu.getInputGridSlots().stream().anyMatch(s -> s.hasItem())
                        || !UseBlock.open(p, table, Blocks.CRAFTING_TABLE)
                        || !(p.containerMenu instanceof CraftingMenu menu)) return Outcome.FAILED;
                opened = menu;
                return Outcome.RUNNING;
            }
            if (p.containerMenu != opened) return Outcome.FAILED;
            // Finish one recipe before yielding. A pickup between placing the last feather and
            // taking the result could otherwise fill the only space for returning the grid.
            var craft = new Craft("arrow", 1);
            var result = Outcome.RUNNING;
            for (int step = 0; step < 4 && result == Outcome.RUNNING; step++) result = craft.tick(p);
            craft.stop(p);
            if (result != Outcome.SUCCESS) return Outcome.FAILED;
            expected = arrows.after(expected, batch);
            if (!unchanged(expected, inventory(p))) return Outcome.FAILED;
            if (++batch < arrows.runs().size()) return Outcome.RUNNING;
            if (p.getInventory().getFreeSlot() < 0) return Outcome.FAILED;
            if (bench != null) {
                p.closeContainer();
                return Outcome.RUNNING;
            }
            return receipt(p);
        }

        private Outcome receipt(EntityPlayerMPFake p) {
            Olympus.LOG.info("event=recovery_pack agent={} arrows={} freeSlot=true", p.getScoreboardName(), 4 * batch);
            return Outcome.SUCCESS;
        }

        @Override public String detail() { return "making space for a ration"; }
        @Override public void stop(EntityPlayerMPFake p) {
            if (closed) return;
            closed = true;
            try {
                if (opened != null && p.containerMenu == opened && !p.isRemoved()) p.closeContainer();
                if (bench != null) bench.stop(p, tasks.claims(), this);
            } finally {
                tasks.claims().release(this);
            }
        }
    }
}
