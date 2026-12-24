package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

/**
 * One large base under construction. It opens its sections as ordinary construction jobs, a few at a time and in the order
 * of the master plan, and leaves everything inside a section to the crew there. A section that gets nowhere is put aside
 * and tried again later, so it never holds up the others. Server thread only, and one short look a second.
 */
final class Megabase {
    /** A crew at one section. */
    interface Work {
        boolean active();
        boolean built();
        int verified();
        int total();
        /** Cells still to clear, to fill or to look at before blocks go in. */
        int groundwork();
        /** What the crew is waiting for, in plain words, or null. */
        String trouble();
        List<String> crew();
        /** Chests and barrels of the drawing. */
        int containers();
        Map<String, Integer> due();
        /** Stop here and keep the receipts. */
        void pause();
    }

    /** What a base needs from the server around it. */
    interface Host {
        int now();
        /** Residents that could build now, those at work on this base included. */
        int hands();
        /** Residents without a construction job. */
        int free();
        CompletableFuture<MegabaseLoader.Outline> outline(MegabaseStore.Base base);
        /** @param drop missing ground for each column, or null */
        CompletableFuture<MegabaseLoader.Job> prepare(MegabaseStore.Base base, MegabasePlan.Step step, boolean floorLies, int[] drop);
        /** What the crew's map says about the ground there. */
        /** The crew's map as it is at this moment. */
        DistrictLayout.Chart ground();
        /** Send somebody to look at that ground. False if nobody is free. */
        boolean look(MegabaseStore.Base base, MegabasePlan.Section section);
        /** Send a crew. Throws IllegalStateException with a plain reason when that is not possible now. */
        Work open(MegabaseStore.Base base, MegabasePlan.Section section, MegabaseLoader.Job job);
        void save(MegabaseStore.Base base);
        void tell(MegabaseStore.Base base, String message, String status);
        /** Blocks of a section that the receipts of an earlier crew count. */
        int laid(MegabaseStore.Base base, MegabasePlan.Section section, int index);
        /** For the log. */
        void aside(MegabaseStore.Base base, int section, String why);
        /** How much of each item the shared stores and the crews hold. */
        Map<String, Integer> stock(MegabaseStore.Base base);
    }

    /** One line of the shared bill. */
    record Need(String item, int needed, int stock) {}
    record SectionView(int index, String name, String kind, int phase, String status, String detail, int completed, int total,
                       List<String> workers, int x, int y, int z, int width, int height, int depth) {}
    record View(MegabaseStore.Base base, String status, int phase, int completed, int total, List<String> workers,
                List<SectionView> sections, List<Need> materials) {}

    private record Ground(int section, SiteGrade.Reading reading) {}

    private static final class Open {
        final MegabasePlan.Step step;
        final Work work;
        int best, clear = Integer.MAX_VALUE, since;
        Open(MegabasePlan.Step step, Work work, int now) { this.step = step; this.work = work; best = work.verified(); since = now; }
    }

    static final int EVERY = 20;
    /** Hands for each crew: three who stay and a helper or a carrier. */
    static final int CREW = 4, MOST = 6;
    /** Ticks without one block more. A long trip for material is over by then. */
    static final int STALL = 8_000;
    /** Ticks before a section that got nowhere is tried again, longer each time. With nothing else to do much sooner. */
    static final int RETRY = 2_400, SOON = 400;
    /** Crews that try to take away the last steps of a section before the base goes on without that. */
    private static final int SWEEPS = 3;
    private static final int MAX_BILL = 512, STOCK_EVERY = 100;
    /** Ticks for one walk to unseen ground, and how many before the crew just goes there and sees for itself. */
    private static final int LOOK = 1_200, LOOKS = 3;
    /** Sections whose ground is read from the map in one look at the base. */
    private static final int READ = 4;
    /** Columns of ground, and looks at the map for them, in one look at the base. A field of 256 by 256 takes 17 of them. */
    static final int COLUMNS = 8_192;

    private MegabaseStore.Base base;
    private final Host host;
    private CompletableFuture<MegabaseLoader.Outline> loading;
    private MegabaseLoader.Outline outline;
    private final Map<Integer, Open> open = new LinkedHashMap<>();
    private final Map<Integer, Integer> retryAt = new HashMap<>();
    private CompletableFuture<MegabaseLoader.Job> preparing;
    private MegabasePlan.Step prepared;
    /** Blocks that stand in a section, for the time without a crew. */
    private final Map<Integer, Integer> laid = new HashMap<>();
    /** Sections whose ground is known, and the walks to those where it is not. */
    private final java.util.Set<Integer> charted = new java.util.HashSet<>();
    private final Map<Integer, Integer> looks = new HashMap<>(), lookedAt = new HashMap<>();
    private int reading, urgent = -1;
    /** The ground that is being read: for the survey, and for the section that opens next. */
    private Ground surveyed, opening;
    private int columns;
    private String trouble;
    private int nextLoad, nextStock;
    private Map<String, Integer> stock = Map.of();

    Megabase(MegabaseStore.Base base, Host host) {
        this.base = base;
        this.host = host;
    }

    MegabaseStore.Base base() { return base; }
    private MegabasePlan plan() { return outline.plan(); }

    private void save(MegabaseStore.Base next) {
        base = next;
        host.save(next);
    }

    private void section(int index, MegabaseStore.Progress next) { save(base.with(index, next)); }

    // ---- The owner's word ----

    /** Nobody builds here until the owner says so, also after a restart. Placed blocks and receipts stay. */
    void stop() {
        surveyed = null;
        open.values().forEach(o -> o.work.pause());
        open.clear();
        forgetPrepared();
        if (base.running()) save(base.running(false));
    }

    void start() {
        if (base.complete()) throw new IllegalStateException("This base is finished.");
        retryAt.clear();
        trouble = null;
        nextLoad = 0;
        if (!base.running()) save(base.running(true));
    }

    void stop(int index) {
        var o = open.remove(index);
        if (o != null) o.work.pause();
        if (prepared != null && prepared.section() == index) forgetPrepared();
        section(index, checked(index).paused(true));
    }

    void start(int index) {
        retryAt.remove(index);
        section(index, checked(index).paused(false));
    }

    /** The section goes to the front of the queue. If nobody is free for it, one other crew leaves its section for now. */
    void first(int index) {
        checked(index);
        int highest = base.sections().stream().mapToInt(MegabaseStore.Progress::first).max().orElse(0);
        retryAt.remove(index);
        section(index, base.sections().get(index).first(highest + 1));
        if (prepared != null && prepared.section() != index) forgetPrepared();
        urgent = index;
    }

    /** A crew for the section the owner wants now: the one whose work comes last in the plan, and never one the owner sent. */
    private void makeRoom(int now) {
        if (urgent < 0 || preparing != null) return;
        if (open.containsKey(urgent) || base.sections().get(urgent).done() || base.sections().get(urgent).paused()) {
            urgent = -1;
            return;
        }
        if (open.isEmpty() || open.size() < crews()) return;
        var step = next(now);
        if (step == null || step.section() != urgent) return;
        Integer victim = null;
        for (var e : open.entrySet()) if (base.sections().get(e.getKey()).first() == 0
                && (victim == null || plan().steps.indexOf(e.getValue().step) > plan().steps.indexOf(open.get(victim).step))) victim = e.getKey();
        if (victim == null) return;
        open.remove(victim).work.pause();
        section(victim, base.sections().get(victim).open(false));
        urgent = -1;
    }

    private MegabaseStore.Progress checked(int index) {
        if (index < 0 || index >= base.sections().size()) throw new IllegalArgumentException("Choose a section of this base");
        var state = base.sections().get(index);
        if (state.done()) throw new IllegalStateException("That section is finished.");
        return state;
    }

    private void forgetPrepared() {
        preparing = null;
        prepared = null;
        opening = null;
    }

    /** The server closes. Sections stay marked as open, so that the same crews go on with them. */
    void close() {
        open.values().forEach(o -> o.work.pause());
        open.clear();
        forgetPrepared();
    }

    // ---- The work ----

    void tick() {
        if (!base.running()) return;
        int now = host.now();
        if (outline == null) {
            load(now);
            return;
        }
        for (var entry : List.copyOf(open.entrySet())) follow(entry.getKey(), entry.getValue(), now);
        columns = COLUMNS;
        // A section that is about to open goes first. Blank ground elsewhere is read again and again until somebody was there.
        if (opening == null) survey(now);
        makeRoom(now);
        if (preparing != null) launch(now);
        else if (open.size() < crews()) prepare(next(now), now);
        else opening = null;
        if (open.isEmpty() && preparing == null && remaining() == 0) {
            save(base.finished());
            host.tell(base, title() + " is finished.", "succeeded");
        }
    }

    /** Read the crew's map of the site, a few sections at a time, and send somebody where it is still blank. */
    private void survey(int now) {
        var steps = plan().steps;
        // In the order of the work, so that the store is not passed over for a section somebody saw earlier.
        for (int left = READ, tries = steps.size(); left > 0 && tries > 0 && charted.size() < parts(); tries--) {
            int index = steps.get(reading % steps.size()).section();
            if (charted.contains(index)) {
                reading++;
                continue;
            }
            if (base.sections().get(index).step() > 0 || open.containsKey(index)) {
                charted.add(index);
                reading++;
                continue;
            }
            surveyed = read(surveyed, index);
            // Goes on here with the next look at the base.
            if (!surveyed.reading().done()) return;
            var lie = surveyed.reading().lie();
            surveyed = null;
            reading++;
            left--;
            boolean waiting = lookedAt.containsKey(index) && now - lookedAt.get(index) < LOOK;
            if (!lie.blank() || !waiting && looks.getOrDefault(index, 0) >= LOOKS) charted.add(index);
            else if (!waiting && host.free() > 0 && host.look(base, plan().sections.get(index))) {
                looks.merge(index, 1, Integer::sum);
                lookedAt.put(index, now);
            }
        }
    }

    /** One slice of the ground under a section, with what is left to spend. A reading of another section is dropped. */
    private Ground read(Ground begun, int index) {
        if (begun == null || begun.section() != index) {
            var s = plan().sections.get(index);
            begun = new Ground(index, new SiteGrade.Reading(plan().footprint(index), s.width(), s.depth(),
                    base.x() + s.x(), base.y() + s.y(), base.z() + s.z(), SiteGrade.LOOK));
        }
        columns = begun.reading().go(host.ground(), columns);
        return begun;
    }

    private void prepare(MegabasePlan.Step step, int now) {
        if (step == null) {
            opening = null;
            return;
        }
        int index = step.section();
        var state = base.sections().get(index);
        int[] drop = null;
        // The first visit builds the terrace. Later there is a floor.
        if (state.step() == 0) {
            opening = read(opening, index);
            if (!opening.reading().done()) return;
            var lie = opening.reading().lie();
            opening = null;
            if (lie.trouble() != null) {
                putAside(index, now, lie.trouble());
                return;
            }
            if (lie.terrace()) drop = lie.drop();
        } else opening = null;
        prepared = step;
        preparing = host.prepare(base, step, state.step() > 0, drop);
    }

    private void load(int now) {
        if (loading == null) {
            if (now >= nextLoad) loading = host.outline(base);
            return;
        }
        if (!loading.isDone()) return;
        var done = loading;
        loading = null;
        try {
            var read = done.join();
            if (!read.fingerprint().equals(base.fingerprint()) || read.plan().sections.size() != base.sections().size())
                throw new IllegalStateException("The drawing " + base.file() + " has changed. Restore the approved one.");
            outline = read;
            trouble = null;
        } catch (RuntimeException broken) {
            trouble = reason(broken);
            nextLoad = now + RETRY;
            host.tell(base, title() + " waits. " + trouble, "deferred");
        }
    }

    private static String reason(RuntimeException failure) {
        Throwable cause = failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        return (cause instanceof IllegalStateException || cause instanceof IllegalArgumentException) && cause.getMessage() != null
                ? cause.getMessage() : "The drawing could not be read";
    }

    private void follow(int index, Open o, int now) {
        var name = plan().sections.get(index).name();
        var state = base.sections().get(index);
        // The job for the whole section inherits what the floor crew left standing. At the end the owner is told about it.
        boolean left = !o.work.active() && !o.work.built() && o.work.verified() == o.work.total() && o.work.trouble() != null
                && (o.step.ground() || state.tries() + 1 >= SWEEPS);
        if (o.work.built() || left) {
            open.remove(index);
            boolean whole = !o.step.ground();
            section(index, whole && left ? state.left(o.work.trouble()) : state.step(whole ? 2 : 1));
            if (!whole) return;
            // Chests of a finished building are shared by everybody. The store itself wins over a chest in some hall.
            if (o.work.containers() > 0 && (base.depot() < 0 || plan().sections.get(index).kind().equals("storage")
                    && !plan().sections.get(base.depot()).kind().equals("storage"))) save(base.depot(index));
            host.tell(base, name + " is finished" + (left ? ", but the crew " + o.work.trouble() + ". " : ", ") + done() + " of " + parts() + " sections of " + title() + " stand.", "succeeded");
            return;
        }
        if (!o.work.active()) {
            open.remove(index);
            putAside(index, now, o.work.trouble() == null ? "The crew left before it was finished" : o.work.trouble());
            return;
        }
        if (o.work.verified() > o.best || o.work.groundwork() < o.clear) {
            o.best = Math.max(o.best, o.work.verified());
            o.clear = Math.min(o.clear, o.work.groundwork());
            o.since = now;
        } else if (now - o.since > STALL && next(now) != null) {
            // Only worth it when there is another section for these hands.
            o.work.pause();
            open.remove(index);
            putAside(index, now, o.work.trouble() == null ? "No progress for a while" : o.work.trouble());
        }
    }

    private void putAside(int index, int now, String why) {
        var state = base.sections().get(index).failed(why);
        section(index, state);
        retryAt.put(index, now + RETRY * Math.min(6, state.tries()));
        host.aside(base, index, why);
    }

    private void launch(int now) {
        if (!preparing.isDone()) return;
        var ready = preparing;
        var step = prepared;
        forgetPrepared();
        int index = step.section();
        if (open.containsKey(index) || base.sections().get(index).paused()) return;
        try {
            var work = host.open(base, plan().sections.get(index), ready.join());
            open.put(index, new Open(step, work, now));
            section(index, base.sections().get(index).open(true));
        } catch (RuntimeException unavailable) {
            putAside(index, now, reason(unavailable));
        }
    }

    /** How many crews the residents make up. */
    private int crews() { return host.free() < CrewOrder.MIN ? 0 : Math.clamp(host.hands() / CREW, 1, MOST); }

    /** The next job, or null if there is nothing to begin now. */
    private MegabasePlan.Step next(int now) {
        MegabasePlan.Step best = null;
        List<Integer> bestKey = null;
        boolean idle = open.isEmpty();
        for (int i = 0; i < plan().steps.size(); i++) {
            var step = plan().steps.get(i);
            int index = step.section();
            var state = base.sections().get(index);
            if (state.done() || state.paused() || open.containsKey(index)) continue;
            // The floor first, then the rest.
            if (step.ground() != (state.step() == 0 && plan().staged(index))) continue;
            if (waitsFor(index) != null || !charted.contains(index)) continue;
            var box = plan().sections.get(index);
            if (open.keySet().stream().anyMatch(o -> plan().sections.get(o).meets(box, 0))) continue;
            Integer due = retryAt.get(index);
            if (due != null && now < (idle ? due - RETRY * Math.min(6, Math.max(1, state.tries())) + SOON : due)) continue;
            // Side by side two crews get into each other's way, but that is better than no work at all.
            boolean crowded = open.keySet().stream().anyMatch(o -> plan().sections.get(o).meets(box, 3));
            var key = List.of(-state.first(), due == null ? 0 : 1, state.open() ? 0 : 1, crowded ? 1 : 0, i);
            if (bestKey == null || compare(key, bestKey) < 0) {
                best = step;
                bestKey = key;
            }
        }
        return best;
    }

    private static int compare(List<Integer> a, List<Integer> b) {
        for (int i = 0; i < a.size(); i++) if (!a.get(i).equals(b.get(i))) return Integer.compare(a.get(i), b.get(i));
        return 0;
    }

    /** A section that has to stand first, or null. */
    private String waitsFor(int index) {
        for (int other : plan().before(index)) if (!base.sections().get(other).done()) return plan().sections.get(other).name();
        return null;
    }

    private int parts() { return (int) java.util.stream.IntStream.range(0, plan().sections.size()).filter(i -> plan().blocks(i) > 0).count(); }
    private int done() {
        return (int) java.util.stream.IntStream.range(0, plan().sections.size())
                .filter(i -> plan().blocks(i) > 0 && base.sections().get(i).done()).count();
    }
    private int remaining() { return parts() - done(); }

    String title() { return StudioDesigns.title(base.file()); }

    // ---- What the owner sees ----

    private int completed(int index) {
        var o = open.get(index);
        var state = base.sections().get(index);
        if (state.done()) return outline.targets().get(index);
        if (o != null) laid.put(index, o.work.verified());
        return laid.computeIfAbsent(index, i -> host.laid(base, plan().sections.get(i), i));
    }

    View view() {
        int now = host.now();
        if (outline == null) return new View(base, base.running() ? trouble == null ? "loading" : "waiting" : base.complete() ? "complete" : "paused",
                1, 0, 0, List.of(), List.of(), List.of());
        var rows = new ArrayList<SectionView>();
        var workers = new ArrayList<String>();
        int completed = 0, total = 0, phase = MegabasePlan.Phase.GROUNDS.number();
        for (int i = 0; i < plan().sections.size(); i++) {
            if (plan().blocks(i) == 0) continue;
            var s = plan().sections.get(i);
            var state = base.sections().get(i);
            var o = open.get(i);
            var crew = o == null ? List.<String>of() : o.work.crew();
            workers.addAll(crew);
            int count = Math.min(completed(i), outline.targets().get(i)), all = outline.targets().get(i);
            completed += count;
            total += all;
            if (!state.done()) phase = Math.min(phase, state.step() == 0 && plan().staged(i)
                    ? Math.min(MegabasePlan.Phase.FOUNDATIONS.number(), s.phase().number()) : s.phase().number());
            rows.add(new SectionView(i, s.name(), s.kind(), s.phase().number(), status(i, state, o), detail(i, state, o, now), count, all,
                    crew, base.x() + s.x(), base.y() + s.y(), base.z() + s.z(), s.width(), s.height(), s.depth()));
        }
        String status = base.complete() ? "complete" : !base.running() ? "paused" : open.isEmpty() ? "waiting" : "building";
        return new View(base, status, phase, completed, total, List.copyOf(workers), List.copyOf(rows), bill(now));
    }

    private String status(int index, MegabaseStore.Progress state, Open o) {
        if (state.done()) return "complete";
        if (state.paused() || !base.running()) return "paused";
        if (o != null) return o.work.groundwork() > 0 && o.work.verified() == 0 ? "surveying" : o.work.trouble() != null ? "supplying" : "building";
        return state.held() != null ? "blocked" : looks.containsKey(index) && !charted.contains(index) ? "surveying" : "waiting";
    }

    private String detail(int index, MegabaseStore.Progress state, Open o, int now) {
        String text;
        if (state.done()) text = state.held() != null ? "Finished, but the crew " + state.held()
                : index == base.depot() ? "Finished. The crew keeps its material in the chests here" : "Finished";
        else if (state.paused()) text = "You stopped this section";
        else if (!base.running()) text = "The whole base is stopped";
        else if (o != null) text = o.step.ground() ? "Clearing the ground and laying the floor" : o.work.trouble() != null ? capital(o.work.trouble()) : "Building";
        else if (state.held() != null) text = capital(state.held()) + ". The crew tries again" + (retryAt.containsKey(index)
                ? " in about " + Math.max(1, (retryAt.get(index) - now + 1199) / 1200) + " min" : " soon");
        else if (waitsFor(index) != null) text = "Waits until " + waitsFor(index) + " stands";
        else if (!charted.contains(index)) text = "Somebody has to look at the ground first";
        else text = "Next when a crew is free";
        return text.length() > 160 ? text.substring(0, 160) : text;
    }

    private static String capital(String text) { return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1); }

    /** What is still missing over the whole base, the most first, with what the stores and the crews have. */
    private List<Need> bill(int now) {
        var due = new TreeMap<String, Integer>();
        for (int i = 0; i < base.sections().size(); i++) {
            if (base.sections().get(i).done()) continue;
            var o = open.get(i);
            if (o != null) o.work.due().forEach((item, count) -> due.merge(item, count, Integer::sum));
            if (o != null && !o.step.ground()) continue;
            // A crew at the floor knows only its floor, and one that stands already needs nothing more.
            boolean floor = plan().staged(i) && (o != null || base.sections().get(i).step() > 0);
            var laid = floor ? outline.floors().get(i) : Map.<String, Integer>of();
            outline.bills().get(i).forEach((item, count) -> due.merge(item, count - laid.getOrDefault(item, 0), Integer::sum));
        }
        if (now >= nextStock) {
            nextStock = now + STOCK_EVERY;
            stock = host.stock(base);
        }
        return due.entrySet().stream().filter(e -> e.getValue() > 0).sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> -e.getValue()))
                .limit(MAX_BILL).map(e -> new Need(e.getKey(), e.getValue(), stock.getOrDefault(e.getKey(), 0))).toList();
    }

    /** One line for a chat answer. */
    String report() {
        if (outline == null) return title() + (trouble == null ? " is being read." : " waits. " + trouble + ".");
        var view = view();
        var busy = view.sections().stream().filter(s -> !s.workers().isEmpty()).map(s -> s.name() + " " + s.completed() + "/" + s.total()).toList();
        var stuck = view.sections().stream().filter(s -> s.status().equals("blocked")).map(s -> s.name() + ": " + s.detail()).toList();
        return title() + " has " + view.completed() + " of " + view.total() + " blocks, " + done() + " of " + parts() + " sections stand."
                + (base.running() ? busy.isEmpty() ? " Nobody is building right now." : " At work: " + String.join(", ", busy) + "." : " It is stopped.")
                + (stuck.isEmpty() ? "" : " " + stuck.getFirst() + ".");
    }
}
