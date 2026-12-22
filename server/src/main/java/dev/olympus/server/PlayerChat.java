package dev.olympus.server;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Signed mentions and recognized questions. The optional local channel also handles open conversation (ADR 0023).
 */
record PlayerChat(String alias, String body, boolean greeting) {
    private static final Pattern HELLO = Pattern.compile(
            "(?:hi|hello|hey|yo|hiya|howdy|good morning|good evening)(?:[, ]+?(?:there|all|everyone|guys|folks|team|crew|olympus))?|olympus");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)^@(?:ai\\.)?([a-z0-9_]{1,13})(?:[,:!? ]+(.+?)?|\\.)?$");
    private static final Pattern WALK = Pattern.compile(
            "(?i)^(?:please |(?:could|can|would) you )?(?:(stop following)|follow) me(?:,? please)?[.!?]?$");

    private static final Pattern RALLY = Pattern.compile(
            "(?i)^(?:(?:hey )?(?:guys|team|everyone|everybody|crew|olympus)[, ]+)?"
                    + "(?:(?:can|could|would|will) (?:we|you|everyone|everybody|you guys)(?: all)? |let's (?:all )?|all )?"
                    + "(?:please )?(?:(?:regroup|gather|meet(?: up)?|assemble|rally) (?:right )?(?:here|on me|at my location)"
                    + "|come (?:over )?here)(?:,? please)?[?!.]*$");
    private static final Pattern BED = Pattern.compile(
            "(?:why (?:is|isn't) (?:the |my |our |a )?bed (?:not )?(?:being )?(?:made|crafted|built)(?: yet)?"
                    + "|why (?:haven't you|didn't you|can't you|aren't you|are you not) (?:craft|make|made|crafted|making|crafting) (?:the |my |a )?bed(?: yet)?"
                    + "|(?:where(?: is|'s)|what about|how about) (?:my |the |our )?bed"
                    + "|(?:did you (?:make|craft)|have you (?:made|crafted)|do you have) (?:my |the |a )?bed(?: yet)?"
                    + "|(?:do you|do we) have (?:the |enough )?(?:materials|wool) (?:for|to (?:craft|make)) a bed|bed (?:status|progress))");

    private static final Pattern POWDER = Pattern.compile(
            "(?i)^(?:please )?(?:(?:can|could|will|would) (?:you|someone|somebody|anyone) )?(?:please )?"
                    + "(?:go )?(?:get|gather|collect|bring|fetch) (?:me |us )?([1-9][0-9]?) (?:gunpowder|gun powder)(?:,? please)?[?.!]*$");

    static int gunpowder(String body) {
        if (body.length() > 100) return 0;
        var request = POWDER.matcher(body.strip());
        if (!request.matches()) return 0;
        int count = Integer.parseInt(request.group(1));
        return count <= 64 ? count : 0;
    }

    static boolean supplyInstruction(String text) {
        return text.length() <= 160 && question(text).matches("(?:(?:can|could|will|would) (?:you|someone|anyone) )?"
                + "(?:please )?(?:go )?(?:gather|collect|bring|fetch|get|craft) (?:me |us )?"
                + "(?:(?:[0-9]{1,4}|some|an?|the) )?[a-z][a-z_ ]{1,63}");
    }

    static boolean tasks(String text) {
        return question(text).matches("(?:(?:what are|what's|what is) (?:all of )?(?:your|everyone's|the crew's) (?:current )?(?:tasks?|jobs?|goals?|assignments?)"
                + "|what (?:is everyone|are (?:you all|you guys|y'all)) (?:doing|working on|up to)(?: right now)?"
                + "|(?:current |crew |team )?(?:tasks|assignments)|who(?: is|'s) doing what(?: right now)?)");
    }

    static boolean rally(String body) {
        return body.length() <= 100 && RALLY.matcher(body.strip()).matches();
    }

    private static String question(String text) {
        return text.strip().toLowerCase(Locale.ROOT).replaceFirst("[?!.]+$", "")
                .replaceFirst("^(?:hey )?(?:guys|team|crew|everyone|olympus)[, ]+", "");
    }

    static boolean location(String text) {
        return question(text).matches("where (?:are|r) (?:you|u)(?: guys)?(?: at| right now)?"
                + "|(?:what are |what's |send (?:me )?)?(?:your )?(?:coords|coordinates|location|position)");
    }

    static boolean trees(String text) {
        return question(text).matches("(?:(?:where (?:are|is)|where can (?:we|you|i) (?:find|get)|which (?:way|direction) (?:are|is|to)|"
                + "do you know (?:where|which direction)(?: to find)?|have you seen) (?:the |a |any |some )?(?:closest |nearest )?"
                + "(?:trees?|grove|forest|wood|logs)(?: are| is| nearby)?|tree (?:coords|coordinates))");
    }

    private static final java.util.regex.Pattern FIND = java.util.regex.Pattern.compile(
            "(?:where can (?:i|we) find|have you seen|can you see) (?:any |some |an? )?([a-z][a-z_ ]{1,48})(?: nearby)?");

    static String findBlock(String text) {
        if (text.length() > 100) return null;
        var match = FIND.matcher(question(text).replaceFirst(" nearby$", ""));
        if (!match.matches()) return null;
        var name = match.group(1).strip().replace(' ', '_');
        if (name.endsWith("_logs")) name = name.substring(0, name.length()-1);
        if (name.endsWith("_tree")) name = name.substring(0, name.length()-5) + "_log";
        return switch (name) {
            case "coal", "copper", "iron", "gold", "redstone", "diamond", "lapis" -> name + "_ore";
            case "diamonds" -> "diamond_ore";
            case "sand", "gravel", "clay", "stone", "cobblestone", "granite", "diorite", "andesite", "water",
                    "deepslate", "lava", "crafting_table", "furnace", "obsidian", "sugar_cane", "wheat", "pumpkin" -> name;
            default -> name.matches("[a-z_]+_(?:ore|log|leaves|wood|sapling|sand|stone|terracotta|block|flower)") ? name : null;
        };
    }

    static boolean finishHome(String text) {
        return text.length() <= 100 && question(text).matches("(?:please )?(?:(?:can|could|would|will) (?:you|you guys|we|someone|somebody|anyone|one of you) )?"
                + "(?:please )?(?:go )?(?:finish|resume|continue|complete|help finish)(?: building| constructing| work on| working on)? "
                + "(?:our |the |this )?(?:group |shared |starter |unfinished |partially built |gallery |rustic )?"
                + "(?:house|home|base|shelter)(?: for (?:us|me))?(?:,? please)?");
    }

    static boolean home(String text) {
        return finishHome(text) || houseCrew(text) || question(text).matches("(?:(?:where(?: is|'s| are)|how(?: is|'s)|what happened to|what about|where are (?:we|you) building) "
                + "(?:(?:the|our|a|your|first|starter|new) )*(?:house|base|home|shelter)(?: at| going| being built)?"
                + "|(?:house|base|building|build|shelter) (?:progress|status|coords|location)"
                + "|(?:has (?:anyone|somebody|someone)|have (?:you|we)|why (?:has no one|hasn't anyone|haven't we|haven't you))"
                + " (?:started (?:building )?|built |finished )(?:a |our |the )?(?:house|base|shelter)(?: yet)?(?: either)?"
                + "|why (?:did|has) (?:the |our )?(?:building|house|construction|build|work) (?:stop|stopped|stall|stalled)(?: for no reason)?"
                + "|why (?:did|have) (?:you|you guys|we|they|the builders) (?:stop|stopped) (?:building|working)(?: on)?(?: (?:our |the )?(?:house|base|shelter))?"
                + "|why (?:is (?:nobody|no one)|isn't anyone|aren't (?:you|we)) building(?: (?:a |the )?(?:house|base|shelter))?(?: yet)?)");
    }

    static boolean houseCrew(String text) {
        return question(text).matches("(?:who(?:'s| is| are)?|which (?:agents|builders|players)(?: are)?) "
                + "(?:(?:currently|actually) )?(?:working on|building|assigned to|helping (?:with|build)|constructing) "
                + "(?:(?:the|our|my|new|studio) )*(?:house|base|hall|home|shelter|build|project|blueprint)(?: right now)?");
    }

    static boolean cave(String text) {
        return question(text).matches("(?:(?:where(?: is|'s) |(?:do you know|have you (?:seen|found)|has anyone (?:seen|found)) )"
                + "(?:(?:a|the|any|nearest|closest|nearby|that) )*cave(?: entrance)?(?: nearby| yet)?|cave (?:coords|location))");
    }

    static boolean bed(String text) { return BED.matcher(question(text)).matches(); }
    static boolean hello(String text) {
        return HELLO.matcher(text.strip().toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", "")).matches();
    }

    /** Small talk never starts work or exposes the previous job's internal status. */
    static ChatStyle.Topic social(String body, float health, int food) {
        if (hello(body)) return ChatStyle.Topic.HELLO;
        if (checkIn(body)) return ChatStyle.Topic.CHECK_IN;
        String line = question(body).replace('’', '\'');
        if (line.matches("(?:(?:hi|hey|hello|yo)[, ]+)?(?:how (?:are|r) (?:you|u)(?: doing)?|how's it going|you (?:good|okay|ok))"))
            return health <= 8 ? ChatStyle.Topic.HURT : food <= 6 ? ChatStyle.Topic.HUNGRY : ChatStyle.Topic.FINE;
        if (line.matches("(?:(?:hey|yo)[, ]+)?(?:what's up|whats up|sup|wassup)")) return ChatStyle.Topic.WHATS_UP;
        if (line.matches("(?:thanks|thank you|ty|cheers)(?: a lot| so much)?")) return ChatStyle.Topic.THANKS;
        if (line.matches("see (?:you|ya)(?: later)?|bye|goodnight|good night")) return ChatStyle.Topic.BYE;
        return null;
    }

    /** The plain wording. Agents vary it in their own voice through {@link ChatStyle}. */
    static String smallTalk(String body, int turn, float health, int food) {
        var topic = social(body, health, food);
        if (topic == null) return null;
        return switch (topic) {
            case HELLO -> switch (Math.floorMod(turn, 4)) {
                case 0 -> "Hey! How's it going?";
                case 1 -> "Hey, what's up?";
                case 2 -> "Hi! Good to see you.";
                default -> "Hey there!";
            };
            case CHECK_IN -> "Yeah, I'm here. What's up?";
            case HURT -> "I'm pretty hurt. How are you holding up?";
            case HUNGRY -> "I'm getting hungry. You doing okay?";
            case FINE -> "I'm good! How about you?";
            case WHATS_UP -> "Hey! What's on your mind?";
            case THANKS -> "Anytime!";
            default -> "See you later!";
        };
    }

    static boolean escort(String body) {
        return body.length() <= 64 && WALK.matcher(body.strip()).matches();
    }

    static boolean endEscort(String body) {
        var request = WALK.matcher(body.strip());
        return request.matches() && request.group(1) != null;
    }

    static boolean statusQuestion(String text) {
        return text.strip().toLowerCase(Locale.ROOT).replaceFirst("[.!?]+$", "").matches(
                "what are you (?:doing|working on|up to)(?: right now)?|what(?: is|'s) your (?:goal|plan)|what are your goals|how is it going"
                        + "|what(?: is|'s) (?:happening|going on)(?: right now)?");
    }

    static boolean challenge(String body) {
        return body.strip().toLowerCase(Locale.ROOT).matches("(?:spar with me|duel me|let's spar)[.!?]?");
    }

    static boolean checkIn(String text) {
        return text.length() <= 100 && text.strip().toLowerCase(Locale.ROOT).matches(
                "(?:(?:hey|guys|crew|olympus)[, ]+)?(?:(?:can|could|will|would) (?:anyone|someone|somebody|you|anybody)"
                        + " (?:please )?(?:respond(?: to me)?|answer(?: me)?|hear me|talk to me|reply(?: to me)?)"
                        + "|(?:is )?(?:anyone|anybody|someone) (?:there|listening)|are you there)[?!.]*");
    }

    /** Only use a scripted social reply when local conversation is unavailable. */
    static boolean directReply(String text, boolean localConversation) {
        return localConversation && social(text, 20, 20) != null ? false : factual(text);
    }

    static boolean factual(String text) {
        return social(text, 20, 20) != null || tasks(text) || statusQuestion(text) || location(text) || home(text) || bed(text)
                || trees(text) || cave(text) || findBlock(text) != null || CrewQuestion.parse(text) != null || StockQuestion.parse(text) != null;
    }

    static PlayerChat parse(String text) {
        String line = text.strip();
        if (hello(line)) {
            return new PlayerChat(null, "hello", true);
        }
        if (factual(line)) return new PlayerChat(null, line, false);
        if (escort(line) || rally(line) || gunpowder(line) > 0 || MobDrops.parse(line) != null) return new PlayerChat(null, line, false);
        if (!line.startsWith("@") && line.length() <= 160 && WorkOrder.parse(line) == null && SupplyRequest.parse(line)==null
                && SupplyKit.parse(line)==null) {
            var direct = ADDRESS.matcher("@" + line);
            if (direct.matches() && direct.group(2) != null
                    && (escort(direct.group(2)) || gunpowder(direct.group(2)) > 0 || MobDrops.parse(direct.group(2)) != null
                    || rally(direct.group(2)) || location(direct.group(2))
                    || bed(direct.group(2)) || home(direct.group(2)) || trees(direct.group(2)) || cave(direct.group(2))
                    || findBlock(direct.group(2)) != null || StockQuestion.parse(direct.group(2)) != null
                    || SupplyRequest.parse(direct.group(2))!=null || SupplyKit.parse(direct.group(2))!=null || WorkOrder.parse(direct.group(2)) == WorkOrder.BED))
                return new PlayerChat(direct.group(1), direct.group(2).strip(), false);
        }
        var match = ADDRESS.matcher(line);
        if (!match.matches()) return null;
        String body = match.group(2);
        boolean greeting = body == null || body.isBlank();
        return new PlayerChat(match.group(1), greeting ? "hello" : body.strip(), greeting);
    }
}
