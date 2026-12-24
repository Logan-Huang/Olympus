package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** One damaged building from the first missing block until it is whole again. Server thread. */
final class RepairCase {
    /** What outlives a restart. The missing blocks themselves are in the damage record. */
    record Saved(String id, String name, int repaired, boolean stopped, List<List<Integer>> steps, List<SavedBox> boxes) {
        Saved {
            steps = steps == null ? List.of() : steps.stream().map(List::copyOf).toList();
            boxes = boxes == null ? List.of() : List.copyOf(boxes);
            if (id == null || id.length() > 160 || name == null || name.length() > 64 || repaired < 0 || steps.size() > 8192
                    || steps.stream().anyMatch(p -> p.size() != 3 && !(p.size() == 4 && p.get(3) == 1)) || boxes.size() > 64)
                throw new IllegalArgumentException("Invalid repair");
        }
    }

    record SavedBox(int x, int y, int z, Map<String, Integer> owed, Map<String, Integer> ours) {
        /** Only against a damaged file. The record is written on the server thread, and a living repair has to fit in any case. */
        private static final int KINDS = 4096, PIECES = 1 << 24;

        SavedBox {
            owed = owed == null ? Map.of() : Map.copyOf(owed);
            ours = ours == null ? Map.of() : Map.copyOf(ours);
            // More than one chest holds: the residents pick up what the chests beside it have thrown out as well.
            for (var items : List.of(owed, ours)) if (items.size() > KINDS || items.values().stream().anyMatch(n -> n < 1 || n > PIECES))
                throw new IllegalArgumentException("Invalid chest");
        }
    }

    /** A chest the blast took. What the residents picked up of its contents goes back into the new one. */
    static final class Box {
        final BlockPos at;
        final Map<String, Integer> owed = new java.util.HashMap<>();
        /** What the crew had brought itself and may spend again. */
        final Map<String, Integer> ours = new java.util.HashMap<>();
        /** What of the contents was still on the ground at the last look, all that lay there, and the same in the packs. */
        Map<String, Integer> thrown, lying, held;
        /** Other chests of the building that took nothing, and how often. */
        final Map<BlockPos, Integer> full = new java.util.HashMap<>();
        int trips, tries, next;
        /** A player died or threw something down beside it. Nobody can tell their goods from the contents, so all of it stays there. */
        private boolean mixed;
        Box(BlockPos at) { this.at = at; }

        /**
         * One look at the ground around it. What residents had picked up before a player's goods came is still owed.
         *
         * @param known what the record says was in it, or null without a record
         * @param packs how much of these items the residents carry
         * @return whether some of the contents still lies there
         */
        boolean look(List<CraftPlan.Stack> stacks, Map<String, Integer> known, Collection<BlockState> broken, boolean player,
                     Function<Set<String>, Map<String, Integer>> packs) {
            mixed |= player;
            var ground = StorageLedger.totals(stacks);
            if (thrown == null) thrown = mixed ? new HashMap<>() : ChestLoss.thrown(stacks, known, broken);
            else if (!mixed) ChestLoss.taken(thrown, owed, lying, ground, held, packs.apply(thrown.keySet()));
            // Whoever is on the way to it goes by the same list and turns back.
            if (mixed) thrown.clear();
            thrown.values().removeIf(left -> left <= 0);
            lying = ground;
            held = packs.apply(thrown.keySet());
            return thrown.keySet().stream().anyMatch(ground::containsKey);
        }
    }

    final String id, name;
    /** The building as the damage record last showed it. Null while only the crew's own steps are left to take down. */
    SiteDamage.Site site;
    /** Missing blocks at the last look, to tell what is back and what is newly gone. */
    private final Set<BlockPos> open = new HashSet<>();
    private int repaired;
    boolean stopped;
    /** The crew's own temporary blocks that still stand. */
    List<List<Integer>> steps;

    final Map<BlockPos, Box> boxes = new java.util.LinkedHashMap<>();

    RepairPlan.Draft draft;
    SchematicBuild job;
    /** Why nobody works on it, in the owner's words. */
    String why;
    /** Last loss, last visible progress, next try. */
    int lostAt, movedAt, retryAt;
    /** The blocks this turn needs, and how many of them the residents had when it was put off. */
    Map<String, Integer> needs = Map.of(), stock = Map.of();
    /** Holes in the ground under it at the last look, and when that number last changed. */
    int groundOpen, groundAt;
    /** The monster somebody saw at the breach, and when it was first and last seen. */
    net.minecraft.world.entity.Mob menace;
    int siegeAt, menaceAt;

    /** The crater crew gets on with the ground, so the floor above it waits. */
    boolean groundWork(int now) { return groundOpen > 0 && now - groundAt < SiteRepairs.GROUND_TIME; }
    int failures;
    private int mark, busyAt;

    /** Ticks without a block more or a step less, the same with somebody away for material, and with nobody who has anything to do. */
    static final int PATIENCE = 2400, ERRAND = 6000, IDLE = 600;

    /**
     * Whether this turn leads nowhere. The next one starts afresh, and what nobody has found so far is looked for again.
     * Without this two residents stood before a missing pane until the end of the day.
     */
    boolean stale(int now, boolean idle, boolean fetching) {
        if (!idle) busyAt = now;
        return now - Math.max(movedAt, busyAt) >= IDLE || now - movedAt >= (fetching ? ERRAND : PATIENCE);
    }

    RepairCase(String id, String name) {
        this.id = id;
        this.name = name;
        steps = List.of();
    }

    RepairCase(Saved saved) {
        this(saved.id(), saved.name());
        repaired = saved.repaired();
        stopped = saved.stopped();
        steps = saved.steps();
        for (var b : saved.boxes()) {
            var box = new Box(new BlockPos(b.x(), b.y(), b.z()));
            box.owed.putAll(b.owed());
            box.ours.putAll(b.ours());
            boxes.put(box.at, box);
        }
    }

    Saved save() {
        return new Saved(id, name, repaired, stopped, steps, boxes.values().stream().map(b -> new SavedBox(b.at.getX(), b.at.getY(), b.at.getZ(),
                b.owed, b.ours)).toList());
    }

    /** Takes over the present state of the record. True when something is newly missing. */
    boolean look(SiteDamage.Site now) {
        site = now;
        Set<BlockPos> lost = now == null ? Set.of() : now.lost().keySet();
        int before = open.size();
        open.removeIf(pos -> !lost.contains(pos));
        repaired += before - open.size();
        boolean more = false;
        for (var pos : lost) more |= open.add(pos);
        return more;
    }

    int missing() { return open.size(); }
    int repaired() { return repaired; }
    int total() { return repaired + open.size(); }

    /** Blocks of this turn that nobody has to place any more: a person has changed the cell, or somebody else was faster. */
    boolean dropped(BlockPos pos) { return !open.contains(pos); }

    boolean given(int cell) { return draft.given().get(cell); }

    void steps(List<List<Integer>> left) { steps = List.copyOf(left); }

    /** Earth in a hole of the wall. The crew takes it out like a step of its own. */
    void plugged(BlockPos pos) {
        var more = new ArrayList<>(steps);
        more.add(List.of(pos.getX(), pos.getY(), pos.getZ()));
        steps(more);
    }

    List<BlockPos> stepCells() {
        var cells = new ArrayList<BlockPos>();
        for (var p : steps) cells.add(new BlockPos(p.get(0), p.get(1), p.get(2)));
        return cells;
    }

    /** The receipt a crew starts this turn from: what stands counts, and the steps of an earlier turn come down with its own. */
    SchematicArchive.Site receipt(SchematicPlan plan) {
        var done = new BitSet();
        for (int t = 0; t < plan.targets.size(); t++) if (given(plan.targets.get(t).cell())) done.set(t);
        var at = draft.origin();
        return new SchematicArchive.Site(plan.fingerprint, name, at.getX(), at.getY(), at.getZ(), plan.width(), plan.height(), plan.length(),
                plan.targets.size(), SchematicArchive.encode(done), steps, false, true);
    }

    /** Whether the crew got anywhere since the last look: a block more, or a step less. */
    boolean moved(int now) {
        int next = 10_000 * job.verified() - job.outstandingTemporary();
        if (next != mark) {
            mark = next;
            movedAt = now;
            return true;
        }
        return false;
    }

    String title() { return StudioDesigns.title(name); }

    /** "Frostpine Lodge: 14 of 23 damaged blocks repaired". */
    String report() {
        String line = title() + ": " + repaired + " of " + total() + " damaged blocks repaired";
        if (stopped) return line + ". Stopped by the owner";
        if (job != null && job.active()) return line + (job.blocker() == null ? "" : ". Right now: " + job.blocker());
        return why == null ? line : line + ". Waiting: " + why;
    }

    /** Names this building for Start and Stop. It stays the same from one turn to the next. */
    String key() {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < id.length(); i++) h = (h ^ id.charAt(i)) * 0x100000001b3L;
        return String.format(java.util.Locale.ROOT, "%016x", h);
    }

    LiveSnapshot.Site view(List<String> crew) {
        String status = stopped ? "stopped" : job != null && job.active() && !crew.isEmpty() ? "build" : "waiting";
        return new LiveSnapshot.Site(title() + " repair", status, crew, repaired, total(), site.corner().getX(), site.corner().getY(),
                site.corner().getZ(), site.width(), site.depth(), key(), null, null);
    }
}
