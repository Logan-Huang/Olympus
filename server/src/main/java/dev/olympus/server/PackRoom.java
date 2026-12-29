package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;

import java.util.List;

/** Emergency 2x2 crafts at home. Empty a small input stack into an existing
 * output stack, without borrowing a free slot, opening a bench or dropping items. */
record PackRoom(String recipe, int batches, String output, int made) {
    static boolean acceptsStone(int stock, long free) {
        // Leave room for a working kit. One stack for tools, a second for construction.
        return stock <= 64 && free >= (stock < 8 ? 6 : 10);
    }

    private static int count(List<Stack> stock, String id) {
        return stock.stream().filter(s -> s.id().equals(id)).mapToInt(Stack::count).sum();
    }

    static PackRoom plan(List<Stack> stock, boolean keepWood) {
        if (stock.size() != 36 || stock.contains(Stack.EMPTY) || count(stock, "crafting_table") == 0) return null;
        int logs = 0, boards = 0;
        for (var s : stock) {
            if (s.id().contains(":")) continue;
            if (s.id().endsWith("_log") && CraftPlan.logFamily(s.id()) != null) logs += s.count();
            if (s.id().endsWith("_planks")) boards += s.count();
        }
        int sticks = count(stock, "stick");
        // A pair of spare handles or enough wood for the next tool is mandatory.
        if (!keepWood && logs > 0 && logs <= 4 && boards > 0) {
            var mill = merge(stock, "planks", logs);
            if (mill != null) return mill;
        }
        if (sticks > 0 && sticks <= 4 && logs * 4 + boards >= 4 && count(stock, "coal") >= sticks + 2
                && count(stock, "torch") <= 16) {
            var light = merge(stock, "torch", sticks);
            if (light != null) return light;
        }
        if (!keepWood && logs > 0 && (boards == 2 || boards == 4) && sticks > 0 && sticks <= 8)
            return merge(stock, "sticks", boards / 2);
        return null;
    }

    private static PackRoom merge(List<Stack> stock, String recipe, int batches) {
        var plans = CraftPlan.prepare(recipe, batches, 2, stock).orElse(List.of());
        if (plans.isEmpty()) return null;
        var output = plans.getFirst().output();
        if (plans.stream().anyMatch(p -> !p.output().equals(output))) return null;
        int made = plans.stream().mapToInt(CraftPlan::amount).sum();
        if (stock.stream().noneMatch(s -> s.id().equals(output) && s.count() + made <= 64)) return null;
        int[] used = new int[stock.size()];
        for (var plan : plans) for (var move : plan.transfers()) used[move.inventorySlot()]++;
        for (int i = 0; i < used.length; i++)
            if (used[i] == stock.get(i).count()) return new PackRoom(recipe, batches, output, made);
        return null;
    }

    /** A single ordinary board stack goes entirely into existing handles.
     * Keep three matching logs for a chest and replacement tools. */
    record Handles(String family, PackRoom plan, List<Stack> after) {}

    static Handles handles(List<Stack> stock) {
        if (stock.size() != 36 || stock.contains(Stack.EMPTY) || count(stock, "crafting_table") == 0) return null;
        int boards = -1, sticks = -1;
        for (int i = 0; i < stock.size(); i++) {
            var stack = stock.get(i);
            if (stack.id().endsWith("_planks")) {
                if (boards >= 0 || stack.id().contains(":") || stack.count() != 2 && stack.count() != 4) return null;
                boards = i;
            } else if (stack.id().equals("stick")) {
                if (sticks >= 0 || stack.count() < 1 || stack.count() > 8) return null;
                sticks = i;
            }
        }
        if (sticks < 0 || boards < 0) return null;
        var wood = stock.get(boards);
        String family = StudioTimber.species(wood.id());
        if (count(stock, family + "_log") < 3) return null;
        var plan = merge(stock, "sticks", wood.count() / 2);
        if (plan == null) return null;
        var after = new java.util.ArrayList<>(stock);
        after.set(boards, Stack.EMPTY);
        after.set(sticks, new Stack("stick", stock.get(sticks).count() + plan.made()));
        return new Handles(family, plan, List.copyOf(after));
    }

    String purpose() { return "Combine supplies into " + made + " " + output.replace('_', ' '); }

    Skill craft(Tasks tasks, List<Stack> before) {
        var action = tasks.craft(recipe, batches);
        return new Skill() {
            boolean started;
            @Override public Outcome tick(EntityPlayerMPFake p) {
                if (!QuarryShare.available(p) || !started && !MenuActions.inventory(p).equals(before))
                    return Outcome.FAILED;
                started = true;
                var result = action.tick(p);
                if (result != Outcome.SUCCESS) return result;
                if (p.getInventory().getFreeSlot() < 0
                        || count(MenuActions.inventory(p), output) != count(before, output) + made) return Outcome.FAILED;
                Olympus.LOG.info("event=pack_space miner={} item={} made={} freeSlot=true",
                        p.getScoreboardName(), output, made);
                return Outcome.SUCCESS;
            }
            @Override public String detail() { return purpose(); }
            @Override public void stop(EntityPlayerMPFake p) { action.stop(p); }
        };
    }
}
