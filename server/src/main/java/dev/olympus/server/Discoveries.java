package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * What the whole civilization has learned to build with. One resident's first-hand evidence counts for everybody, at once and
 * for good. Knowing a block says nothing about having it: no count is kept here. Server thread only.
 */
final class Discoveries {
    static final String START = "start", EARLIER = "earlier", SEEN = "seen", HELD = "held", CHEST = "chest", PLACE = "place";
    static final Set<String> WAYS = Set.of(START, EARLIER, SEEN, HELD, CHEST, PLACE);

    /** Where somebody stood or looked. Stays in the world folder: no snapshot, chat line or model request carries it. */
    record Spot(String dimension, int x, int y, int z) {}
    /** @param by the resident's alias, or null for a visitor */
    record Witness(String by, Spot at) {}
    /** @param via the block, item or dimension that taught it. {@code by}, {@code at}, {@code day} and {@code where} are null
     *  for what was known from the start or before this record existed. */
    record Find(String family, String how, String via, String by, Long at, Long day, Spot where) {}

    record Row(String id, String by, Long at, Long day, String via, String how) {}
    record Progress(String id, String note) {}
    /** For the desktop. Names and milestones come from the shared families table. */
    record View(List<Row> families, List<Progress> progress) {}

    private final StudioPalette palette;
    private final LongSupplier clock;
    private final LinkedHashMap<String, Find> finds = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> clues = new LinkedHashMap<>();
    // Evidence that was weighed once. Most sightings end here.
    private final Set<String> looked = new HashSet<>();
    private final Set<String> handled = new HashSet<>();
    private final List<Find> news = new ArrayList<>();
    private Set<String> known;
    private View view;
    private long day;
    private int revision;
    private boolean changed;

    Discoveries(StudioPalette palette, LongSupplier clock) {
        this.palette = palette;
        this.clock = clock;
        for (var family : BlockFamilies.all())
            if (family.start()) finds.put(family.id(), new Find(family.id(), START, null, null, null, null, null));
    }

    /** Before play begins. {@code saved} is null for a world from before this record: the blocks it knew then speak for it. */
    void restore(List<Find> saved, List<Progress> hints) {
        if (saved != null) for (var find : saved) finds.put(find.family(), find);
        for (var hint : hints) if (!finds.containsKey(hint.id())) clues.put(hint.id(), hint.note());
        for (var block : palette.blocks()) {
            String family = saved == null ? Milestones.earlier(block) : Milestones.seen(block);
            if (family != null && !finds.containsKey(family))
                finds.put(family, new Find(family, EARLIER, block, null, null, null, null));
        }
        for (var family : finds.keySet()) if (!BlockFamilies.family(family).start()) teach(family);
        touch();
    }

    void day(long day) { this.day = day; }

    /** A block that was the first hit of a resident's own view, or lies on the surface that a player's client was sent. */
    void seen(String block, Supplier<Witness> witness) {
        if (!looked.add(block)) return;
        note(block);
        String family = Milestones.seen(block);
        if (family != null) learn(family, SEEN, block, witness);
        var clue = Milestones.clue(block);
        if (clue != null && !finds.containsKey(clue.family()) && clues.putIfAbsent(clue.family(), clue.note()) == null) touch();
    }

    /** An item in a resident's pack, or counted in a crew chest that a resident opened. */
    void held(String item, boolean chest, Supplier<Witness> witness) {
        if (!handled.add(item)) return;
        note(item);
        String family = Milestones.held(item);
        if (family != null) learn(family, chest ? CHEST : HELD, item, witness);
    }

    /** One block on its own, whatever becomes of its family. */
    private void note(String block) {
        int before = palette.size();
        if (BlockFamilies.row(block) != null) palette.observe(block);
        if (palette.size() != before) touch();
    }

    void stands(String dimension, Supplier<Witness> witness) {
        String family = Milestones.place(dimension);
        if (family != null) learn(family, PLACE, dimension.substring(dimension.indexOf(':') + 1), witness);
    }

    private void learn(String family, String how, String via, Supplier<Witness> witness) {
        if (finds.containsKey(family)) return;
        var who = witness.get();
        var find = new Find(family, how, via, who.by(), clock.getAsLong(), day, who.at());
        finds.put(family, find);
        clues.remove(family);
        news.add(find);
        teach(family);
        touch();
    }

    /** The older wall and roof lists learn only what a crew can cut in bulk from its raw material: timber, stone and brick.
     * Metal walls, dyed ones and weathered copper stay out until somebody has seen the very block. */
    private void teach(String family) {
        if (!Milestones.masonry(family)) return;
        for (var block : BlockFamilies.blocks(family)) if (!block.endsWith("_terracotta")) palette.observe(block);
    }

    private void touch() {
        known = null;
        view = null;
        revision++;
        changed = true;
    }

    boolean knows(String family) { return finds.containsKey(family); }
    /** Family ids in the order they were learned. */
    List<String> families() { return List.copyOf(finds.keySet()); }
    List<Find> finds() { return List.copyOf(finds.values()); }
    List<Progress> clues() { return clues.entrySet().stream().map(e -> new Progress(e.getKey(), e.getValue())).toList(); }

    /** Every block a design may name today: whole families, and single blocks that somebody has seen or held. */
    Set<String> known() {
        if (known == null) {
            var all = new LinkedHashSet<String>();
            for (var family : finds.keySet()) all.addAll(BlockFamilies.blocks(family));
            for (var block : palette.blocks()) if (BlockFamilies.row(block) != null) all.add(block);
            known = Collections.unmodifiableSet(all);
        }
        return known;
    }

    /** Changes whenever {@link #known()} may have. */
    int revision() { return revision; }

    View view() {
        if (view == null) view = new View(finds.values().stream().map(f -> new Row(f.family(), f.by(), f.at(), f.day(), f.via(), f.how())).toList(),
                progress());
        return view;
    }

    /** First clues, and what has come within reach since somebody stood in its dimension. */
    private List<Progress> progress() {
        var result = new LinkedHashMap<>(clues);
        for (var family : BlockFamilies.all()) {
            if (finds.containsKey(family.id())) continue;
            var step = Milestones.within(family.id());
            if (step != null && finds.containsKey(step.family())) result.putIfAbsent(family.id(), step.note());
        }
        return result.entrySet().stream().map(e -> new Progress(e.getKey(), e.getValue())).toList();
    }

    boolean takeChange() {
        boolean dirty = changed;
        changed = false;
        return dirty;
    }

    /** What was learned since the last call, oldest first. */
    List<Find> takeNews() {
        if (news.isEmpty()) return List.of();
        var fresh = List.copyOf(news);
        news.clear();
        return fresh;
    }
}
