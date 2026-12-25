package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A whole bill of materials in the order a crew works through it: what lies in stock, what is brought in, and what is
 * heated, cut, dyed or crafted from it. What nobody can bring stands apart with the reason.
 * @param jobs by step, the longest first. Jobs of one step can run side by side.
 * @param gaps items still missing after everything else, with the reason
 * @param more further small jobs that this list leaves out
 * @param ticks work of one worker, without laying the blocks. A guess: a real site can be much slower.
 */
record MaterialOrder(List<Job> jobs, List<Gap> gaps, int more, long ticks) {
    enum Work {
        STOCK, GATHER, MINE, TRIP, SMELT, STRIP, HARDEN, CUT, DYE, CRAFT;
        String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    /** @param step 0 for stock and raw materials. Every other job needs only things of earlier steps. */
    record Job(int step, String work, String item, int count, long ticks) {}
    record Gap(String item, int count, String reason) {}

    /** What the desktop gets. The totals always cover the whole bill. */
    static final int JOBS = 96, GAPS = 32;

    static MaterialOrder of(Map<String, Integer> bill, MaterialAccess access) {
        var plan = access.plan(bill);
        record Task(Work work, String item) {}
        var counts = new LinkedHashMap<Task, long[]>();
        var steps = new HashMap<String, Integer>();
        plan.fromStock().forEach((item, count) -> counts.put(new Task(Work.STOCK, item), new long[]{count, 0, 0}));
        plan.gather().forEach((item, count) -> counts.put(new Task(gathering(item), item),
                new long[]{count, (long) count * SchematicMaterials.gatherTicks(item), 0}));
        // The planner lists a recipe after everything that goes into it, so one pass finds how deep each one lies.
        for (var step : plan.steps()) {
            int depth = 1;
            for (var input : step.inputs()) depth = Math.max(depth, 1 + steps.getOrDefault(input, 0));
            String output = step.recipe().output();
            steps.merge(output, depth, Math::max);
            var total = counts.computeIfAbsent(new Task(making(step), output), t -> new long[3]);
            total[0] += (long) step.batches() * step.recipe().count();
            total[1] += (long) step.batches() * SchematicMaterials.runTicks(step.recipe().kind());
            total[2] = steps.get(output);
        }
        long ticks = counts.values().stream().mapToLong(total -> total[1]).sum();
        var all = new ArrayList<Job>();
        counts.forEach((task, n) -> all.add(new Job((int) n[2], task.work().id(), task.item(), (int) Math.min(Integer.MAX_VALUE, n[0]), n[1])));
        all.sort(Comparator.comparingLong(Job::ticks).reversed().thenComparing(Comparator.comparingInt(Job::count).reversed()).thenComparing(Job::item));
        var kept = new ArrayList<>(all.subList(0, Math.min(JOBS, all.size())));
        kept.sort(Comparator.comparingInt(Job::step));
        var missing = new HashMap<>(plan.missing());
        plan.shut().forEach((item, count) -> missing.merge(item, count, Integer::sum));
        var gaps = missing.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(GAPS).map(e -> new Gap(e.getKey(), e.getValue(), access.why(e.getKey()))).toList();
        return new MaterialOrder(List.copyOf(kept), gaps, all.size() - kept.size(), ticks);
    }

    private static Work gathering(String item) {
        if (HaulPlan.known(item) || MaterialGates.far(item)) return Work.TRIP;
        return FieldMaterials.ORES.contains(item) || item.equals("cobblestone") || item.equals("cobbled_deepslate") ? Work.MINE : Work.GATHER;
    }

    private static Work making(SchematicMaterials.Step step) {
        return switch (step.recipe().kind()) {
            case SMELT -> Work.SMELT;
            case STONECUT -> Work.CUT;
            case WORLD -> step.recipe().output().endsWith("_concrete") ? Work.HARDEN
                    : step.recipe().output().startsWith("stripped_") ? Work.STRIP : Work.CRAFT;
            default -> step.inputs().stream().anyMatch(input -> input.endsWith("_dye")) && !step.recipe().output().endsWith("_dye") ? Work.DYE : Work.CRAFT;
        };
    }
}
