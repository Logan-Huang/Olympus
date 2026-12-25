package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.phys.Vec3;

import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** What the walks of one server tick were about, left here by the mixins of the test mod and read by {@link WayCount}. */
public final class WayNotes {
    static final class Note {
        /** The walk the job asked for, and the one inside it that had the feet. */
        Object outer, inner;
        Object navigator;
        boolean run, emergency, lane;
        /** Keys that a planned way pressed in this tick: whether it wanted to run, and whether the view was near enough. */
        boolean pressed, wanted, runs;
        double radius;
        Vec3 goal;
        String outcome, detail;
    }

    static final Map<UUID, Note> NOW = new HashMap<>();

    private WayNotes() {}

    /** Who asked for a walk, or steers these feet: the class and the line. */
    private static final Map<Object, String> CALLERS = new WeakHashMap<>();
    private static final Set<String> FEET = Set.of("WayNotes", "Navigator", "Walk", "Trek", "HouseWalk", "RoundWalk");

    /** Once for each walk and each navigator, so the look at the stack costs nothing that counts. */
    static void caller(Object walk) {
        CALLERS.computeIfAbsent(walk, w -> StackWalker.getInstance().walk(frames -> frames
                .filter(f -> f.getClassName().startsWith("dev.olympus.server."))
                .filter(f -> !FEET.contains(f.getClassName().substring("dev.olympus.server.".length()).replaceAll("\\$.*", "")))
                .findFirst().map(f -> f.getClassName().substring("dev.olympus.server.".length()) + ":" + f.getLineNumber()).orElse("?")));
    }

    static String of(Object walk) { return CALLERS.getOrDefault(walk, "?"); }

    public static void built(Object walk) { caller(walk); }

    private static Note note(EntityPlayerMPFake p) { return NOW.computeIfAbsent(p.getUUID(), id -> new Note()); }

    public static void begins(Object walk, EntityPlayerMPFake p) {
        var note = note(p);
        if (note.outer == null) note.outer = walk;
        note.inner = walk;
    }

    public static void ends(Object walk, EntityPlayerMPFake p, String outcome) {
        var note = note(p);
        if (note.outer != walk) return;
        note.outcome = outcome;
        if (outcome.equals("FAILED") && walk instanceof Skill skill) note.detail = skill.detail();
    }

    public static void steers(Object navigator, EntityPlayerMPFake p, Vec3 goal, double radius, boolean emergency, boolean run) {
        var note = note(p);
        caller(navigator);
        note.navigator = navigator;
        note.goal = goal;
        note.radius = radius;
        note.emergency = emergency;
        note.run = run;
        note.lane = false;
    }

    public static void pressed(EntityPlayerMPFake p, boolean wanted, boolean runs) {
        var note = note(p);
        note.pressed = true;
        note.wanted = wanted;
        note.runs = runs;
    }

    /** Along a way of the caller's own. */
    public static void along(Object navigator, EntityPlayerMPFake p, Deque<?> way) {
        var end = (NavigationRoute.Step) way.peekLast();
        steers(navigator, p, end == null ? p.position() : new Vec3(end.cell().x() + 0.5, end.y(), end.cell().z() + 0.5), 0.3, false, true);
    }

    public static void lane(Object navigator, EntityPlayerMPFake p) {
        var note = note(p);
        note.navigator = navigator;
        note.run = note.lane = true;
    }
}
