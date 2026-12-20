package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Wording for canned replies, in each agent's own voice. Lines rotate so nobody repeats the same
 * sentence back to back, and two agents rarely say the identical thing in a row. The text is fixed
 * and local. It is only ever sent as chat, never parsed or executed.
 */
final class ChatStyle {
    enum Topic { HELLO, CHECK_IN, FINE, HURT, HUNGRY, WHATS_UP, THANKS, BYE, OWNER_HELLO, NIGHT_ASK, NIGHT_REPLY, SHELTER_ASK, SHELTER_REPLY }

    private static final int MEMORY = 6;
    private static final Map<Topic, List<String>> SHARED = Map.ofEntries(
            Map.entry(Topic.HELLO, List.of("Hey! How's it going?", "Hey, what's up?", "Hi! Good to see you.", "Hey there!", "Oh, hi!")),
            Map.entry(Topic.CHECK_IN, List.of("Yeah, I'm here. What's up?", "Still here. Need something?", "Yep, right here.")),
            Map.entry(Topic.FINE, List.of("I'm good! How about you?", "Doing alright, thanks. You?", "Pretty good! You?", "Not bad at all. How are you?")),
            Map.entry(Topic.HURT, List.of("I'm pretty hurt. How are you holding up?", "Been better, honestly. Took a few hits.", "Bit banged up. You okay?")),
            Map.entry(Topic.HUNGRY, List.of("I'm getting hungry. You doing okay?", "Could use a snack, honestly. You?", "Stomach's rumbling. How about you?")),
            Map.entry(Topic.WHATS_UP, List.of("Hey! What's on your mind?", "Not much. What's up with you?", "Just taking a breather. You?")),
            Map.entry(Topic.THANKS, List.of("Anytime!", "No problem!", "Happy to help.", "Sure thing!")),
            Map.entry(Topic.BYE, List.of("See you later!", "Later!", "Catch you later!", "Take care!")),
            Map.entry(Topic.OWNER_HELLO, List.of("Oh hey, you're here!", "Hey! Good to see you.", "Hi there!")),
            Map.entry(Topic.NIGHT_ASK, List.of("It's getting dark. Should we keep working?", "Sun's going down. Keep going or call it?")),
            Map.entry(Topic.NIGHT_REPLY, List.of("I'd find cover first. We can gather more in daylight.", "Let's stay near home and keep an eye out.")),
            Map.entry(Topic.SHELTER_ASK, List.of("We finished the shelter together. A path to the door next?")),
            Map.entry(Topic.SHELTER_REPLY, List.of("Nice work! I'd check the entrance before laying a path.")));

    private static final Map<Persona.Voice, Map<Topic, List<String>>> VOICES = Map.of(
            Persona.Voice.LEADER, Map.of(
                    Topic.HELLO, List.of("Hey! Good timing.", "There you are. All good?"),
                    Topic.FINE, List.of("Good. Keeping everyone on track. You?"),
                    Topic.THANKS, List.of("Of course. That's what the crew is for."),
                    Topic.OWNER_HELLO, List.of("Morning! Crew's up and about.", "Hey! Glad you made it."),
                    Topic.NIGHT_ASK, List.of("Getting dark. Let's wrap up and stay close to home."),
                    Topic.NIGHT_REPLY, List.of("Agreed. Stay near home and watch for mobs.")),
            Persona.Voice.WARM, Map.of(
                    Topic.HELLO, List.of("Hi! So nice to see you!", "Oh, hello! Welcome back."),
                    Topic.FINE, List.of("I'm lovely, thanks for asking! And you?"),
                    Topic.THANKS, List.of("Aw, anytime!", "Of course, happy to!"),
                    Topic.BYE, List.of("Bye! Be safe out there.", "See you soon!"),
                    Topic.OWNER_HELLO, List.of("Hi! Hope your day's going well.", "Oh, hey! Welcome back!"),
                    Topic.NIGHT_REPLY, List.of("Let's head in soon. I'd rather nobody gets hurt.")),
            Persona.Voice.GRUFF, Map.of(
                    Topic.HELLO, List.of("Hey.", "Yo."),
                    Topic.CHECK_IN, List.of("Here. What do you need?"),
                    Topic.FINE, List.of("Fine. You?", "Holding up. You?"),
                    Topic.HURT, List.of("Took some hits. I'll live."),
                    Topic.THANKS, List.of("Yeah, no problem."),
                    Topic.BYE, List.of("Later.", "Watch your back."),
                    Topic.OWNER_HELLO, List.of("Hey. All quiet here.")),
            Persona.Voice.BRISK, Map.of(
                    Topic.HELLO, List.of("Hey hey! What's new?", "Hi! Got a sec?"),
                    Topic.FINE, List.of("Great! Busy, but great. You?"),
                    Topic.WHATS_UP, List.of("Running around as usual. What's up?"),
                    Topic.THANKS, List.of("Anytime, just shout!"),
                    Topic.BYE, List.of("Gotta run. Later!"),
                    Topic.OWNER_HELLO, List.of("Hey! Need anything brought over?")),
            Persona.Voice.PRECISE, Map.of(
                    Topic.HELLO, List.of("Hello! Good to see you.", "Hi. Everything alright?"),
                    Topic.FINE, List.of("Good, thanks. Things are coming along. You?"),
                    Topic.THANKS, List.of("You're welcome."),
                    Topic.BYE, List.of("Goodbye for now!"),
                    Topic.OWNER_HELLO, List.of("Hello! Things are in order here.")));

    private final Map<Agent, ArrayDeque<String>> recent = new HashMap<>();
    private final ArrayDeque<String> lately = new ArrayDeque<>();
    private final Map<Agent, SplittableRandom> random = new HashMap<>();
    private int lastGreeting = Integer.MIN_VALUE / 2;

    /** Every line this agent may use for a topic, its own voice first. */
    static List<String> pool(Persona.Voice voice, Topic topic) {
        var lines = new ArrayList<String>(VOICES.getOrDefault(voice, Map.of()).getOrDefault(topic, List.of()));
        lines.addAll(SHARED.getOrDefault(topic, List.of()));
        return lines;
    }

    /** Choose a line no one has just used, else the least recent one. Deterministic for a seed. */
    static String pick(List<String> pool, Collection<String> mine, Collection<String> others, long seed) {
        if (pool.isEmpty()) throw new IllegalArgumentException("No lines");
        var fresh = pool.stream().filter(line -> !mine.contains(line) && !others.contains(line)).toList();
        if (fresh.isEmpty()) fresh = pool.stream().filter(line -> !mine.contains(line)).toList();
        if (fresh.isEmpty()) {
            // Everything was used lately. Repeat the one said longest ago.
            String oldest = null;
            for (var line : mine) if (pool.contains(line)) {
                oldest = line;
                break;
            }
            return oldest == null ? pool.getFirst() : oldest;
        }
        return fresh.get((int) Math.floorMod(seed, (long) fresh.size()));
    }

    String line(Agent agent, Topic topic) {
        var mine = recent.computeIfAbsent(agent, a -> new ArrayDeque<>());
        var draw = random.computeIfAbsent(agent, a -> new SplittableRandom(a.id().getMostSignificantBits()));
        String line = pick(pool(Persona.of(agent).voice(), topic), mine, lately, draw.nextLong());
        mine.remove(line);
        mine.addLast(line);
        while (mine.size() > MEMORY) mine.removeFirst();
        lately.remove(line);
        lately.addLast(line);
        while (lately.size() > 3) lately.removeFirst();
        return line;
    }

    /** At most one spoken greeting every two minutes across the crew, and only from chatty agents. */
    boolean mayGreet(Agent agent, int tick) {
        if (tick - lastGreeting < 2400) return false;
        var persona = Persona.of(agent);
        if (random.computeIfAbsent(agent, a -> new SplittableRandom(a.id().getMostSignificantBits())).nextFloat() > persona.chattiness()) return false;
        lastGreeting = tick;
        return true;
    }
}
