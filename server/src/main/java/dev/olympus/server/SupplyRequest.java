package dev.olympus.server;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Signed chat is matched as a whole. Only known item ids reach a skill. */
record SupplyRequest(Kind kind, String item, int count, boolean paired, boolean handOver) {
    enum Kind { TOOL, GIVE, STORE }
    private static final Pattern TOOL = Pattern.compile(
            "(craft|build|make|get|forge|upgrade to|fetch|bring) (me |us )?(?:an? |one |the |1 )?"
            + "(wood(?:en)?|stone|copper|iron|diamond) (pick(?: ?axe)?|axe)( for (?:me|us))?");
    private static final Pattern STORE = Pattern.compile(
            "(?:put|drop|store|deposit|stash|move|place|take|bring) (.+?) (?:in|into|inside|to) "
            + "(?:(?:the|a|my|our|this|that|nearest|closest) )?(double |large )?chest"
            + "(?: (?:here|near(?:by| me| us)|next to me|by me|i'm looking at|in front of me))?");
    private static final Pattern GIVE = Pattern.compile(
            "(?:(?:give|hand|pass|toss|bring|fetch|get|drop|send|deliver) (?:me|us) (.+)|"
            + "(?:give|hand|pass|toss|bring|drop|send|deliver) (.+) (?:to|for) (?:me|us))");
    private static final Pattern QUANTITY = Pattern.compile(
            "(?:(all(?: of)?|some|a|an|one|[1-9][0-9]{0,3}) )?(?:the |your |our )?(?:(stacks?) of )?([a-z][a-z_ ]{0,48})");
    static final Set<String> EXTRA = Set.of("diamond","coal","charcoal","iron_ingot","copper_ingot",
            "cobblestone","cobbled_deepslate","stone","bread","cooked_beef","cooked_chicken","cooked_mutton","torch");
    static boolean allowed(String id) { return TransferPlan.allowed(id); }

    static String normalize(String raw) {
        return raw.strip().toLowerCase(Locale.ROOT).replaceAll(" +"," ").replaceFirst("[.!?]+$","")
                .replaceFirst(",? please$","").replaceFirst("^(?:hey )?(?:team|crew|everyone|guys|olympus)[, ]+","")
                .replaceFirst("^(?:please )?(?:(?:can|could|will|would) (?:you|you guys|someone|somebody|anyone|one of you) )?(?:please )?(?:go )?","");
    }

    static SupplyRequest parse(String raw) {
        if (raw==null || raw.length()>160 || raw.chars().anyMatch(Character::isISOControl)) return null;
        String s=normalize(raw);
        var tool=TOOL.matcher(s);
        if (tool.matches()) {
            String tier=tool.group(3).equals("wood")?"wooden":tool.group(3);
            String id=tier+(tool.group(4).equals("axe")?"_axe":"_pickaxe");
            return new SupplyRequest(Kind.TOOL,id,1,false,tool.group(2)!=null || tool.group(5)!=null);
        }
        var store=STORE.matcher(s);
        var give=GIVE.matcher(s);
        boolean chest=store.matches();
        if (!chest && !give.matches()) return null;
        var quantity=QUANTITY.matcher(chest?store.group(1):give.group(1)!=null?give.group(1):give.group(2));
        if (!quantity.matches()) return null;
        String n=quantity.group(1);
        int amount=n==null || n.startsWith("all") ? (chest || n!=null ? Integer.MAX_VALUE : 1)
                : Character.isDigit(n.charAt(0)) ? Integer.parseInt(n) : 1;
        if (quantity.group(2)!=null) amount=n==null?64:amount>54?0:amount*64;
        if (amount<1 || amount!=Integer.MAX_VALUE && amount>(chest?3456:2304)) return null;
        String key=quantity.group(3).replace(' ','_');
        String id=switch(key) {
            case "cobble","cobblestones","cobble_stone" -> "cobblestone";
            case "diamonds" -> "diamond";
            case "iron","iron_ingots" -> "iron_ingot";
            case "copper","copper_ingots" -> "copper_ingot";
            case "torches" -> "torch";
            case "sticks" -> "stick";
            case "steak" -> "cooked_beef";
            default -> key;
        };
        if (!allowed(id) || id.equals("gunpowder") || id.equals("water_bucket") || FieldTools.tier(id)>0) return null;
        return new SupplyRequest(chest?Kind.STORE:Kind.GIVE,id,amount,chest&&store.group(2)!=null,!chest);
    }

    static boolean resembles(String raw) {
        return raw.length()<=160 && normalize(raw).matches("(?:give me|bring me|pass me|hand me|craft|forge|get a|put .+ (?:in|into)|deposit|stash|store) .+");
    }

    String label() { return item.replace('_',' '); }
}
