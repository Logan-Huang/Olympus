package dev.olympus.server;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/** Version 1 has a closed, deliberately small set of replies. No text reaches a command interpreter. */
final class Protocol {
    static boolean allowed(Action action, boolean automatic, boolean dialogue) {
        if (action instanceof Design || action instanceof DistrictVote || action instanceof Technical
                || action instanceof Drawing || action instanceof MasterPlan || action instanceof Refused) return false;
        if (action instanceof Wait) return true;
        if (dialogue) return !automatic && action instanceof Speech;
        if (!automatic) return true;
        return action instanceof Logs logs && logs.count() <= 3
                || action instanceof CraftItem item && item.times() <= 2
                && java.util.List.of("planks", "sticks", "crafting_table").contains(item.recipe());
    }

    sealed interface Action permits Wait, FollowPlayer, Logs, CraftItem, Placement, Speech, Design, DistrictVote, Technical, Drawing,
            MasterPlan, Refused {}
    /** Bounds of one design on the wire. contracts.ts has the same numbers in designLimits. */
    static final int FRAME_BYTES = 98_304, REQUEST_CHARS = 8000, DESIGN_CHARS = 48_000, STROKES = 512;
    /** A design that never became a drawing. The controller writes the reason itself, from its own checks. */
    record Refused(String code, String detail, int tries) implements Action {}
    record Drawing(int width, int depth, java.util.List<String> strokes, String file, String title) implements Action {
        Drawing(int w, int d, java.util.List<String> strokes) { this(w,d,strokes,null,null); }
        Drawing(int w, int d, java.util.List<String> strokes, String file) { this(w,d,strokes,file,null); }
        Drawing { strokes = java.util.List.copyOf(strokes); }
        String receipt() {
            if (file != null) return "Schem " + file;
            if (title != null) return "Astra " + new com.google.gson.Gson().toJson(java.util.Map.of(
                    "type","drawing","width",width,"depth",depth,"strokes",strokes,"title",title));
            return "Astra " + new com.google.gson.Gson().toJson(java.util.Map.of(
                    "type", "drawing", "width", width, "depth", depth, "strokes", strokes));
        }
    }
    /** A closed technical build code (TechBuild grammar). The server generates the plan; it never builds from text. */
    record Technical(String build) implements Action {
        public Technical {
            if (!TechBuild.valid(build)) throw new IllegalArgumentException("Unknown technical build");
        }
    }
    record DistrictVote(String style, String wood, java.util.List<Integer> groups) implements Action {}
    record Wait() implements Action {}
    record FollowPlayer(String player) implements Action {}
    record Logs(int count) implements Action {}
    record CraftItem(String recipe, int times) implements Action {}
    record Placement(String item, int x, int y, int z) implements Action {}
    record Speech(String text) implements Action {}
    record StudioDecor(String facade, String skyline, String garden) {
        static StudioDecor from(int code) {
            if (code < 0 || code >= 27) throw new IllegalArgumentException("Invalid Studio decoration");
            return new StudioDecor(java.util.List.of("clock","rose","timber").get(code/9),
                    java.util.List.of("grand","twin","country").get(code/3%3),
                    java.util.List.of("rose","meadow","lavender").get(code%3));
        }
        boolean valid() {
            return Set.of("clock","rose","timber").contains(facade)
                    && Set.of("grand","twin","country").contains(skyline)
                    && Set.of("rose","meadow","lavender").contains(garden);
        }
    }
    record Finish(String panel, String tile) {
        Finish {
            if ((!panel.equals("mixed") && !StudioPalette.solid(panel))
                    || (!tile.equals("mixed") && !StudioPalette.roof(tile))) throw new IllegalArgumentException("Unknown finish");
        }
    }
    /** A closed Design studio concept code. The desktop composes its blocks locally; the server never builds it.
     * Newer codes add the interior: a palette, a floor pattern and up to three room kits. */
    private static final java.util.regex.Pattern CONCEPT = java.util.regex.Pattern.compile(
            "(castle|tower_house|cottage|manor|longhouse|chalet|courtyard)/(single|l|t|u|courtyard|cluster)/"
                    + "(gable|hip|cross_gable|gambrel|mansard|flat)/(cone|pyramid|spire|battlement)/[1-4]/[0-6]/"
                    + "(slit|paired|tall|arched)/(plain|trimmed|ornate)/(none|[a-z]+(?:\\+[a-z]+){0,4})"
                    + "(?:/(rustic|cottage|coastal|modern|royal)/(boards|checker|border|tiles|stripes)/(none|[a-z]+(?:\\+[a-z]+){0,2}))?");
    private static final Set<String> FEATURES = Set.of("chimney", "buttress", "battlements", "gatehouse", "dormers",
            "balcony", "porch", "bay", "arcade", "banners", "lanterns", "ivy");
    private static final Set<String> ROOMS = Set.of("lounge", "dining", "bedroom", "kitchen", "library", "bar", "workshop", "garden");

    static boolean concept(String code) {
        if (code == null || code.length() > 160) return false;
        var match = CONCEPT.matcher(code);
        return match.matches() && closedList(match.group(7), FEATURES) && (match.group(10) == null || closedList(match.group(10), ROOMS));
    }

    private static boolean closedList(String list, Set<String> allowed) {
        if (list.equals("none")) return true;
        var parts = list.split("\\+");
        return java.util.Arrays.stream(parts).allMatch(allowed::contains)
                && java.util.Arrays.stream(parts).distinct().count() == parts.length;
    }

    record Design(String style, int width, int depth, String wood, int turns, String roof, Integer plot,
                  StudioDecor studio, Finish finish, String concept, Boolean portal) implements Action {
        Design(String style, int width, int depth, String wood, int turns, String roof, Integer plot,
               StudioDecor studio, Finish finish, String concept) {
            this(style, width, depth, wood, turns, roof, plot, studio, finish, concept, null);
        }
        Design(String style, int width, int depth, String wood, int turns, String roof, Integer plot) {
            this(style, width, depth, wood, turns, roof, plot, null, null, null);
        }
        Design {
            if (!HouseStyle.accepts(style, width, depth, wood, turns)
                    && !(studio != null && CustomHouse.accepts(style, width, depth, wood, turns))
                    || portal != null && plot == null
                    || concept != null && (studio == null || !Protocol.concept(concept))
                    || finish != null && (!StudioHouses.STYLES.contains(style) || studio == null && plot == null)
                    || studio != null && (plot != null || roof != null || !studio.valid() || !StudioHouses.STYLES.contains(style))
                    || roof != null && (width != 11 || !BayHouse.masonry(roof))) throw new IllegalArgumentException("Invalid house");
        }
    }

    /** The exact Studio receipt the desktop parses. A concept is draft-only design data for local composition. */
    static String studioReceipt(Design design, boolean draft) {
        var decor = design.studio();
        var finish = design.finish();
        if (decor == null || design.concept() != null && !draft) throw new IllegalArgumentException("Not a Studio draft");
        var head = "Studio · " + design.style() + " · " + design.width() + " × " + design.depth()
                + " · " + design.wood() + " · " + decor.facade() + " · " + decor.skyline() + " · " + decor.garden()
                + (finish == null ? "" : " · " + finish.panel() + " · " + finish.tile());
        var tail = draft ? ". Draft only in Design studio." : ". Review the survival preview in Projects.";
        var concept = design.concept();
        var text = head + (concept == null ? "" : " · concept " + concept) + tail;
        // The desktop inbox accepts at most 320 characters per reply. When the longest finish and
        // concept meet, the interior choices are dropped and the desktop furnishes from its defaults.
        if (text.length() > 320 && concept != null && concept.split("/").length == 12)
            text = head + " · concept " + String.join("/", java.util.Arrays.copyOf(concept.split("/"), 9)) + tail;
        if (text.length() > 320) throw new IllegalArgumentException("Receipt too long");
        return text;
    }

    sealed interface Reply permits Proposal, Rejection, Pong {}
    enum DrawingIssue {
        FORMAT("Astra returned an unreadable block list."),
        SIZE("Astra returned the wrong dimensions for this plot."),
        MATERIAL("Astra used a block outside the available survival materials."),
        STOCK("Astra used more of a limited material than the crew has."),
        BOUNDS("Astra extended the design outside the buildable area."),
        BUDGET("Astra returned an empty design or exceeded the block limit."),
        FLOATING("Astra left blocks disconnected from the ground."),
        ENTRY("Astra left no two-block-high path to four covered floor blocks."),
        RESPONSE("The Astra response was incomplete or had an unsupported format.");

        final String message;
        DrawingIssue(String message) { this.message = message; }
    }
    record Proposal(UUID requestId, UUID worldId, UUID agentId, Action action, String source,
                    DrawingIssue drawingIssue) implements Reply {
        Proposal(UUID id, UUID world, UUID agent, Action action, String source) { this(id,world,agent,action,source,null); }
    }
    record Rejection(UUID requestId, String reason) implements Reply {}
    record Pong() implements Reply {}

    private Protocol() {}

    static String proof(String token, String challenge) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(challenge.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", error);
        }
    }

    static void authenticate(String json, String token, String nonce) throws IOException {
        var reply = parse(json);
        fields(reply, "type", "version", "proof");
        require(string(reply, "type").equals("ready"));
        number(reply, "version", 1, 1);
        var actual = string(reply, "proof");
        require(actual.matches("[a-f0-9]{64}") && MessageDigest.isEqual(
                proof(token, "node:" + nonce).getBytes(StandardCharsets.US_ASCII),
                actual.getBytes(StandardCharsets.US_ASCII)));
    }

    static Reply decode(String json) throws IOException {
        var reply = parse(json);
        return switch (string(reply, "type")) {
            case "pong" -> {
                fields(reply, "type");
                yield new Pong();
            }
            case "error" -> {
                fields(reply, "type", "requestId", "reason");
                var reason = string(reply, "reason");
                require(Set.of("unauthorized", "invalid", "busy", "conflict", "internal").contains(reason));
                yield new Rejection(id(reply, "requestId"), reason);
            }
            case "proposal" -> {
                fields(reply, "type", "proposal");
                var proposal = nested(reply, "proposal");
                DrawingIssue issue = null;
                if (proposal.has("drawingIssue")) {
                    fields(proposal, "requestId", "worldId", "agentId", "source", "action", "drawingIssue");
                    try { issue = DrawingIssue.valueOf(string(proposal, "drawingIssue")); }
                    catch (IllegalArgumentException invalidCode) { throw invalid(); }
                    require(string(proposal, "source").equals("fallback")
                            && string(nested(proposal, "action"), "type").equals("wait"));
                } else fields(proposal, "requestId", "worldId", "agentId", "source", "action");
                var source = string(proposal, "source");
                require(Set.of("deterministic", "ollama", "api", "chatgpt", "fallback").contains(source));
                switch (string(nested(proposal, "action"), "type")) {
                    case "drawing", "schematic", "masterplan" -> require(source.equals("chatgpt"));
                    case "refused" -> require(source.equals("fallback"));
                    default -> { }
                }
                yield new Proposal(id(proposal, "requestId"), id(proposal, "worldId"), id(proposal, "agentId"),
                        action(nested(proposal, "action")), source, issue);
            }
            default -> throw invalid();
        };
    }

    private static Action action(JsonObject data) throws IOException {
        return switch (string(data, "type")) {
            case "wait" -> {
                fields(data, "type");
                yield new Wait();
            }
            case "follow" -> {
                fields(data, "type", "player");
                String player = string(data, "player");
                require(player.matches("(?:[A-Za-z0-9_]{1,16}|AI[.][A-Za-z0-9_]{1,13})"));
                yield new FollowPlayer(player);
            }
            case "collect_logs" -> {
                fields(data, "type", "count");
                yield new Logs(number(data, "count", 1, 64));
            }
            case "craft" -> {
                fields(data, "type", "recipe", "times");
                yield new CraftItem(item(data, "recipe"), number(data, "times", 1, 64));
            }
            case "place" -> {
                fields(data, "type", "item", "x", "y", "z");
                yield new Placement(item(data, "item"), number(data, "x", -29999984, 29999984),
                        number(data, "y", -64, 319), number(data, "z", -29999984, 29999984));
            }
            case "schematic" -> {
                fields(data, "type", "width", "depth", "file");
                String file = string(data, "file");
                require(file.length() >= 28 && file.length() <= 30000 && file.startsWith("H4sI"));
                try {
                    require(java.util.Base64.getEncoder().encodeToString(java.util.Base64.getDecoder().decode(file)).equals(file));
                } catch (IllegalArgumentException malformed) { throw invalid(); }
                yield new Drawing(number(data, "width", 5, 120), number(data, "depth", 5, 120), java.util.List.of(), file);
            }
            case "drawing" -> {
                String title = null;
                if (data.has("title")) {
                    fields(data, "type", "width", "depth", "strokes", "title");
                    title = string(data, "title");
                    require(title.matches("[A-Za-z0-9][A-Za-z0-9 '-]{0,63}"));
                } else fields(data, "type", "width", "depth", "strokes");
                require(data.get("strokes").isJsonArray() && data.getAsJsonArray("strokes").size() >= 1);
                var strokes = new java.util.ArrayList<String>();
                for (var value : data.getAsJsonArray("strokes")) strokes.add(value.getAsString());
                yield new Drawing(number(data, "width", 3, 128), number(data, "depth", 3, 128), strokes, null, title);
            }
            case "masterplan" -> MasterPlan.decode(data);
            case "refused" -> {
                fields(data, "type", "code", "detail", "tries");
                String code = string(data, "code"), detail = string(data, "detail");
                require(Set.of("drawing", "limit", "session", "grant", "timeout", "unavailable").contains(code)
                        && !detail.isBlank() && detail.length() <= 240 && plain(detail));
                yield new Refused(code, detail, number(data, "tries", 0, 3));
            }
            case "design" -> {
                // A concept rides only on a Studio decor reply, optionally with its finish.
                if (data.has("concept")) {
                    if (data.has("finish")) fields(data, "type", "style", "width", "depth", "wood", "turns", "studio",
                            "finish", "concept");
                    else fields(data, "type", "style", "width", "depth", "wood", "turns", "studio", "concept");
                }
                else if (data.has("district")) fields(data, "type", "style", "width", "depth", "wood", "turns", "district");
                // Only a vote on a surveyed plot can choose to add a Nether portal beside the house.
                else if (data.has("portal")) {
                    if (data.has("finish")) fields(data, "type", "style", "width", "depth", "wood", "turns", "plot", "finish", "portal");
                    else fields(data, "type", "style", "width", "depth", "wood", "turns", "plot", "portal");
                }
                else if (data.has("finish")) fields(data, "type", "style", "width", "depth", "wood", "turns",
                        data.has("plot") ? "plot" : "studio", "finish");
                else if (data.has("plot")) fields(data, "type", "style", "width", "depth", "wood", "turns", "plot");
                else if (data.has("studio")) fields(data, "type", "style", "width", "depth", "wood", "turns", "studio");
                else if (data.has("roof")) fields(data, "type", "style", "width", "depth", "wood", "turns", "roof");
                else fields(data, "type", "style", "width", "depth", "wood", "turns");
                var style = string(data, "style");
                var wood = string(data, "wood");
                int width = number(data, "width", 5, 64);
                int depth = number(data, "depth", 5, 64);
                int turns = number(data, "turns", -1, 3);
                require(HouseStyle.accepts(style, width, depth, wood, turns)
                        || data.has("studio") && CustomHouse.accepts(style, width, depth, wood, turns));
                if (data.has("district")) {
                    require(width == 7 && depth == 7 && turns == -1 && StudioHouses.STYLES.contains(style)
                            && data.get("district").isJsonArray());
                    var order = new java.util.ArrayList<Integer>();
                    for (var element : data.getAsJsonArray("district")) {
                        int group = element.getAsInt();
                        require(group >= 0 && group < 32 && !order.contains(group));
                        order.add(group);
                    }
                    require(!order.isEmpty());
                    yield new DistrictVote(style, wood, java.util.List.copyOf(order));
                }
                var roof = data.has("roof") ? string(data, "roof") : null;
                require(roof == null || width == 11 && BayHouse.masonry(roof));
                StudioDecor studio = null;
                if (data.has("studio")) {
                    var decor = nested(data, "studio");
                    fields(decor, "facade", "skyline", "garden");
                    studio = new StudioDecor(string(decor, "facade"), string(decor, "skyline"), string(decor, "garden"));
                    require(StudioHouses.STYLES.contains(style) && studio.valid());
                }
                Finish finish = null;
                if (data.has("finish")) {
                    var colors = nested(data, "finish");
                    fields(colors, "panel", "tile");
                    finish = new Finish(item(colors,"panel"), item(colors,"tile"));
                }
                String concept = null;
                require(!data.has("portal") || data.get("portal").isJsonPrimitive()
                        && data.getAsJsonPrimitive("portal").isBoolean());
                if (data.has("concept")) {
                    concept = string(data, "concept");
                    require(concept(concept));
                }
                yield new Design(style, width, depth, wood, turns, roof,
                        data.has("plot") ? number(data, "plot", 0, 3) : null, studio, finish, concept,
                        data.has("portal") ? data.get("portal").getAsBoolean() : null);
            }
            case "technical" -> {
                fields(data, "type", "build");
                String build = string(data, "build");
                require(TechBuild.valid(build));
                yield new Technical(build);
            }
            case "speak" -> {
                fields(data, "type", "text");
                String text = string(data, "text");
                String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
                require(!text.isBlank() && text.strip().equals(text) && text.length() <= 160 && plain(text)
                        && normalized.indexOf('/') < 0 && normalized.indexOf('\\') < 0);
                yield new Speech(text);
            }
            default -> throw invalid();
        };
    }

    static boolean plain(String value) {
        return value.codePoints().noneMatch(cp -> cp == '§' || switch (Character.getType(cp)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE,
                    Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        });
    }

    private static JsonObject parse(String line) throws IOException {
        try (var reader = new JsonReader(new StringReader(line))) {
            reader.setStrictness(Strictness.STRICT);
            var value = object(reader, 0);
            require(reader.peek() == JsonToken.END_DOCUMENT);
            return value;
        }
    }

    private static JsonObject object(JsonReader reader, int depth) throws IOException {
        require(depth <= 3 && reader.peek() == JsonToken.BEGIN_OBJECT);
        var result = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            var key = reader.nextName();
            require(!result.has(key) && result.size() < (depth == 3 ? MasterPlan.FIELDS : depth == 2 ? 9 : 6));
            switch (reader.peek()) {
                case BEGIN_ARRAY -> {
                    boolean strokes = key.equals("strokes"), sections = key.equals("sections"), connects = key.equals("connects");
                    boolean words = connects || key.equals("palette");
                    require(depth == (connects ? 3 : 2) && (strokes || sections || words || key.equals("district")));
                    var order = new com.google.gson.JsonArray();
                    int length = 0;
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (strokes) {
                            require(order.size() < STROKES && reader.peek() == JsonToken.STRING);
                            var stroke = reader.nextString();
                            require((length += stroke.length() + 3) <= DESIGN_CHARS && AstraDrawing.STROKE.matcher(stroke).matches());
                            order.add(stroke);
                            continue;
                        }
                        if (sections) {
                            require(order.size() < MasterPlan.SECTIONS);
                            order.add(object(reader, depth + 1));
                            continue;
                        }
                        if (words) {
                            require(order.size() < 12 && reader.peek() == JsonToken.STRING);
                            var name = reader.nextString();
                            require(name.matches("[a-z][a-z0-9_]{0,63}"));
                            order.add(name);
                            continue;
                        }
                        require(order.size() < 12 && reader.peek() == JsonToken.NUMBER);
                        var token = reader.nextString();
                        require(token.matches("0|[1-9][0-9]?"));
                        order.add(Integer.parseInt(token));
                    }
                    reader.endArray();
                    result.add(key, order);
                }
                case BEGIN_OBJECT -> {
                    require(depth < 2 || depth == 2 && (key.equals("studio") || key.equals("finish")));
                    result.add(key, object(reader, depth + 1));
                }
                case STRING -> result.addProperty(key, reader.nextString());
                case NUMBER -> {
                    String number = reader.nextString();
                    require(number.matches("-?(0|[1-9][0-9]{0,7})"));
                    result.addProperty(key, Integer.parseInt(number));
                }
                case BOOLEAN -> {
                    require(depth == 2 && key.equals("portal"));
                    result.addProperty(key, reader.nextBoolean());
                }
                default -> throw invalid();
            }
        }
        reader.endObject();
        return result;
    }

    static void fields(JsonObject value, String... keys) throws IOException {
        require(value.keySet().equals(Set.of(keys)));
    }

    private static JsonObject nested(JsonObject value, String key) throws IOException {
        require(value.has(key) && value.get(key).isJsonObject());
        return value.getAsJsonObject(key);
    }

    static String string(JsonObject value, String key) throws IOException {
        var element = value.get(key);
        require(element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString());
        return element.getAsString();
    }

    static String item(JsonObject value, String key) throws IOException {
        var name = string(value, key);
        require(name.matches("[a-z][a-z0-9_]{0,63}"));
        return name;
    }

    private static UUID id(JsonObject value, String key) throws IOException {
        var text = string(value, key);
        require(text.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
        return UUID.fromString(text);
    }

    static int number(JsonObject value, String key, int min, int max) throws IOException {
        var element = value.get(key);
        require(element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber());
        int n = element.getAsInt();
        require(n >= min && n <= max);
        return n;
    }

    private static IOException invalid() { return new IOException("Rejected controller frame"); }
    static void require(boolean condition) throws IOException { if (!condition) throw invalid(); }
}
