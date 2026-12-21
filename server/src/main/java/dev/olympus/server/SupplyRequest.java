package dev.olympus.server;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Signed chat is matched as a whole. Only known item ids reach a skill. {@code note} names a corrected spelling
 * ("stome pickaxe" read as stone pickaxe) so the reply can say what was understood. A hand-over ({@link Kind#GIVE})
 * is delivered from carried stock, or obtained the survival way when nobody carries it (ADR 0022).
 */
record SupplyRequest(Kind kind, String item, int count, boolean paired, boolean handOver, String note) {
    enum Kind { TOOL, GIVE, STORE }

    SupplyRequest(Kind kind, String item, int count, boolean paired, boolean handOver) {
        this(kind, item, count, paired, handOver, null);
    }

    /** A crew member upgrades its own tool. Requests that name a recipient ("make me …") are hand-overs. */
    private static final Pattern TOOL = Pattern.compile(
            "(craft|build|make|get|forge|upgrade to|fetch|bring) (?:an? |one |the |1 )?"
            + "(wood(?:en)?|stone|copper|iron|diamond) (pick(?: ?axe)?|axe)");
    private static final Pattern STORE = Pattern.compile(
            "(?:put|drop|store|deposit|stash|move|place|take|bring) (.+?) (?:in|into|inside|to) "
            + "(?:(?:the|a|my|our|this|that|nearest|closest) )?(double |large )?chest"
            + "(?: (?:here|near(?:by| me| us)|next to me|by me|i'm looking at|in front of me))?");
    private static final String HAND_VERBS = "give|hand|pass|toss|throw|bring|fetch|get|grab|find|send|deliver|drop|make"
            + "|craft|build|forge|mine|chop|cut|smelt|cook|collect|gather|dig|farm|buy|locate|lend";
    /** One alternative per phrasing. Group 1 is always the quantity and item. */
    private static final Pattern[] GIVE = {
            Pattern.compile("(?:" + HAND_VERBS + ") (?:me|us)(?: back)? (.+)"),
            Pattern.compile("(?:give|hand|pass|toss|throw|bring|drop|send|deliver|lend) (.+) (?:to|for) (?:me|us)"),
            Pattern.compile("(?:get|fetch|grab|find|bring|make|craft|build|forge|mine|chop|cut|smelt|cook|collect|gather|dig)"
                    + " (.+) for (?:me|us)"),
            Pattern.compile("(?:i|we) (?:really |still |just )?(?:need|want|would like|'d like|could use|require)"
                    + "(?: to (?:get|have))? (.+)"),
            Pattern.compile("(?:can|could|may) (?:i|we) (?:please )?(?:have|get|borrow) (.+)"),
            Pattern.compile("(?:i'm|i am|we're|we are) (?:out of|looking for|in need of) (.+)"),
            Pattern.compile("(?:gimme|need) (.+)"),
            // Plain imperatives with no recipient still mean "for me". A crew tool upgrade, gunpowder and mob
            // drops keep their own orders (checked in parse).
            Pattern.compile("(?:find|get|fetch|grab|bring|locate|look for|search for) (.+)"),
    };
    static final Set<String> EXTRA = Set.of("diamond","coal","charcoal","iron_ingot","copper_ingot",
            "cobblestone","cobbled_deepslate","stone","bread","cooked_beef","cooked_chicken","cooked_mutton","torch");
    private static final int UNSPECIFIED = -1;
    private static final int ALL = Integer.MAX_VALUE;

    static boolean allowed(String id) { return TransferPlan.allowed(id); }

    static String normalize(String raw) {
        return raw.strip().toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll(" +"," ").replaceFirst("[.!?]+$","")
                .replaceFirst(",? (?:please|pls|plz|thanks|thank you|thx|asap|right now|now)$","")
                .replaceFirst("[.!?]+$","")
                .replaceFirst("^(?:hey )?(?:team|crew|everyone|guys|olympus)[, ]+","")
                .replaceFirst("^(?:please |pls |plz )?(?:(?:can|could|will|would) (?:you|you guys|someone|somebody|anyone|one of you|y'all) )?(?:please )?(?:go )?(?:and )?","");
    }

    static SupplyRequest parse(String raw) {
        if (raw==null || raw.length()>160 || raw.chars().anyMatch(Character::isISOControl)) return null;
        String s=normalize(raw);
        var tool=TOOL.matcher(s);
        if (tool.matches()) {
            String tier=tool.group(2).startsWith("wood")?"wooden":tool.group(2);
            String id=tier+(tool.group(3).equals("axe")?"_axe":"_pickaxe");
            return new SupplyRequest(Kind.TOOL,id,1,false,false);
        }
        var store=STORE.matcher(s);
        if (store.matches()) {
            var amount=Amount.of(store.group(1));
            if (amount==null) return null;
            String id=legacy(amount.item());
            if (id==null || !allowed(id) || id.equals("gunpowder") || id.equals("water_bucket") || FieldTools.tier(id)>0) return null;
            int count=amount.count()==UNSPECIFIED ? ALL : amount.count();
            if (count<1 || count!=ALL && count>3456) return null;
            return new SupplyRequest(Kind.STORE,id,count,store.group(2)!=null,false);
        }
        // An existing job keeps its own words: water, beds, beacons, an elytra raid and similar orders.
        if (WorkOrder.parse(raw)!=null) return null;
        for (int i=0;i<GIVE.length;i++) {
            var give=GIVE[i].matcher(s);
            if (!give.matches()) continue;
            var request=give(give.group(1));
            if (request==null) continue;
            // Bare imperatives ("get 4 bones", "get 5 gunpowder") stay with the counted hunting orders.
            if (i==GIVE.length-1 && (MobDrops.parse(raw)!=null || PlayerChat.gunpowder(raw)>0)) return null;
            return request;
        }
        return null;
    }

    /** The item wording of every hand-over phrasing that fits a normalized message. */
    static java.util.List<String> phrases(String normalized) {
        var found=new java.util.ArrayList<String>();
        for (var pattern:GIVE) {
            var give=pattern.matcher(normalized);
            if (give.matches()) found.add(give.group(1));
        }
        return found;
    }

    static SupplyRequest give(String phrase) {
        var amount=Amount.of(phrase);
        if (amount==null || !amount.item().matches("[a-z][a-z0-9' ]{0,47}")) return null;
        String id;
        String note=null;
        boolean plural;
        var match=ItemNames.resolve(amount.item());
        if (match!=null) {
            id=match.id();
            plural=match.plural();
            if (match.typo()!=null) note="reading “"+match.typo()+"” as "+ItemNames.label(id,plural?2:1);
        } else {
            id=legacy(amount.item());
            plural=amount.item().endsWith("s");
            if (id==null || !allowed(id)) return null;
        }
        if (id.equals("gunpowder") || id.equals("water_bucket")) return null;
        int count=switch (amount.count()) {
            case UNSPECIFIED -> ItemNames.some(id,plural);
            default -> amount.count();
        };
        if (count<1 || count!=ALL && count>(ItemNames.unstackable(id)?8:2304)) return null;
        return new SupplyRequest(Kind.GIVE,id,count,false,true,note);
    }

    /** The pre-resolver vocabulary: exact registry paths such as "oak_planks" and a few short forms. */
    private static String legacy(String phrase) {
        String key=phrase.strip().replace(' ','_');
        if (!key.matches("[a-z][a-z_]{0,48}")) return null;
        var named=ItemNames.resolve(phrase);
        if (named!=null && !named.id().equals(ItemNames.LOGS) && !named.id().equals(ItemNames.PLANKS)
                && !named.id().equals(ItemNames.FOOD) && named.typo()==null) return named.id();
        return switch(key) {
            case "cobble","cobblestones","cobble_stone" -> "cobblestone";
            case "diamonds" -> "diamond";
            case "iron","iron_ingots" -> "iron_ingot";
            case "copper","copper_ingots" -> "copper_ingot";
            case "torches" -> "torch";
            case "sticks" -> "stick";
            case "steak" -> "cooked_beef";
            default -> !allowed(key) && key.endsWith("s") && allowed(key.substring(0,key.length()-1))
                    ? key.substring(0,key.length()-1) : key;
        };
    }

    /** A quantity ahead of the item phrase: digits, number words, stacks, dozens, "all", "some" or nothing. */
    record Amount(int count, String item) {
        private static final Pattern STACKS = Pattern.compile("(?:(.+?) )?stacks? of (.+)");
        static Amount of(String phrase) {
            String s=phrase.strip().replaceFirst("^(?:like|about|around|maybe|just|only) ","");
            if (s.matches("all(?: of)?(?: the| your| our| my)? .+"))
                return new Amount(ALL,s.replaceFirst("^all(?: of)?(?: the| your| our| my)? ",""));
            if (s.startsWith("half a stack of ")) return new Amount(32,s.substring("half a stack of ".length()));
            var stacks=STACKS.matcher(s);
            if (stacks.matches()) {
                Integer n=stacks.group(1)==null?Integer.valueOf(1):ItemNames.number(stacks.group(1));
                if (n==null || n<1 || n>54) return null;
                return new Amount(n*64,strip(stacks.group(2)));
            }
            var dozen=Pattern.compile("(?:(.+?) )?dozens?(?: of)? (.+)").matcher(s);
            if (dozen.matches()) {
                Integer n=dozen.group(1)==null?Integer.valueOf(1):ItemNames.number(dozen.group(1));
                if (n==null || n<1 || n>64) return null;
                return new Amount(n*12,strip(dozen.group(2)));
            }
            var words=s.split(" ");
            for (int take=Math.min(3,words.length-1);take>=1;take--) {
                String head=String.join(" ",java.util.Arrays.copyOfRange(words,0,take)).replaceFirst(" of$","");
                if (head.equals("some") || head.equals("more") || head.equals("any") || head.equals("a bunch")
                        || head.equals("a lot") || head.equals("lots") || head.equals("a bit") || head.equals("a little"))
                    return new Amount(UNSPECIFIED,strip(rest(words,take)));
                Integer n=ItemNames.number(head);
                if (n==null) continue;
                // "a few", "a couple" and number words; "a"/"an" is one.
                if (head.matches("[0-9]+") && head.length()>1 && head.charAt(0)=='0') return null;
                return new Amount(n,strip(rest(words,take)));
            }
            return new Amount(UNSPECIFIED,strip(s));
        }
        private static String rest(String[] words, int from) {
            return String.join(" ",java.util.Arrays.copyOfRange(words,from,words.length));
        }
        private static String strip(String item) {
            return item.strip().replaceFirst("^(?:of )?(?:the |your |our |my |of )?","");
        }
    }

    /** Text that reads like a supply order even though it did not match one. */
    static boolean resembles(String raw) {
        return raw.length()<=160 && normalize(raw).matches("(?:give me|bring me|pass me|hand me|get me|find me|craft|forge|get a|"
                + "i need|i want|put .+ (?:in|into)|deposit|stash|store) .+");
    }

    String label() { return ItemNames.label(item,count); }
}
