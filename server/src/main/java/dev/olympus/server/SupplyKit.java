package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A hand-over of several things at once: a set ("diamond armor", "iron tools"), a list ("an axe, 16 torches and a
 * bed") or one item asked for in words {@link SupplyRequest} leaves to other parsers ("smelt some glass"). Pure and
 * closed like that parser: every part is a known item id and a bounded count. {@code missed} holds the parts nobody
 * recognized, so the reply can name them instead of dropping them silently.
 */
record SupplyKit(String name, List<SupplyRequest> parts, String note, List<String> missed) {
    /** One worker's trip. Larger lists belong in a shared chest. */
    private static final int MAX_PARTS = 12;
    private static final List<String> ARMOR = List.of("helmet", "chestplate", "leggings", "boots");
    private static final List<String> TOOLS = List.of("pickaxe", "axe", "shovel", "sword");
    private static final String TIER = "wood(?:en)?|stone|copper|iron|gold(?:en)?|diamond|netherite|leather|chain(?:mail)?";
    private static final Pattern TIERED = Pattern.compile("(?:^|.* )(" + TIER + ") .+");
    private static final Pattern PIECE = Pattern.compile(
            "helmets?|chestplates?|leggings|boots|pickaxes?|pick ?axes?|picks?|axes?|hatchets?|shovels?|spades?|swords?|hoes?");
    private static final Pattern SET = Pattern.compile(
            "(?:(\\d|a|an|one|two|three|four) )?(?:(?:full|complete|whole|entire|new|fresh|some|the|any|your|my|our|good|decent|better|proper) )*"
                    + "(?:(?:sets?|suits?|pieces) of )?(?:(?:full|complete|some) )?(?:(" + TIER + ") )?"
                    + "(armor|gear|equipment|tools?(?= ?(?:set|kit))|tools|kit|stuff|everything|weapons?)(?: ?(?:sets?|suits?|kit))?");
    /** "Full iron" is how players name a set of iron armor. */
    private static final Pattern FULL = Pattern.compile("(?:a )?(?:full|complete) (?:set of )?(" + TIER + ")(?: set)?");
    private static final Pattern SPLIT = Pattern.compile("\\s*(?:,|&|\\+)\\s*(?:(?:and|plus|also) )?| (?:and|plus|also|with|as well as) (?:also )?");
    /** Making something with no recipient still means "for me". Tools without one stay a crew upgrade. */
    private static final Pattern BARE = Pattern.compile("(make|craft|forge|smelt|cook|mine|chop|cut|collect|gather|dig)(?: up| down)? (.+)");

    static SupplyKit parse(String raw) {
        if (raw == null || raw.length() > 160 || raw.chars().anyMatch(Character::isISOControl)) return null;
        // Every existing order keeps its own words.
        if (SupplyRequest.parse(raw) != null || WorkOrder.parse(raw) != null || MobDrops.parse(raw) != null
                || PlayerChat.gunpowder(raw) > 0 || PlainRequest.buildHouse(raw) || PlainRequest.finishHouse(raw)
                || PlainRequest.place(raw) != null) return null;
        String s = SupplyRequest.normalize(raw);
        for (var phrase : SupplyRequest.phrases(s)) {
            var kit = read(phrase);
            if (kit != null) return kit;
        }
        var bare = BARE.matcher(s);
        if (!bare.matches()) return null;
        boolean dug = bare.group(1).equals("mine") || bare.group(1).equals("dig");
        var kit = read(dug ? bare.group(2).replaceFirst("(^|.* )stones?$", "$1cobblestone") : bare.group(2));
        // "Craft 5 wooden axes" has always been refused as ambiguous: say who they are for.
        return kit == null || kit.name() == null && kit.parts().size() == 1 && FieldTools.tier(kit.parts().getFirst().item()) > 0
                ? null : kit;
    }

    private static SupplyKit read(String phrase) {
        // Keep the one item whose name contains "and" in one piece.
        String text = words(phrase).replace("flint and steel", "flint_and_steel");
        var counts = new LinkedHashMap<String, Integer>();
        var missed = new ArrayList<String>();
        var notes = new ArrayList<String>();
        String tier = null, name = null;
        int chunks = 0;
        boolean sure = false;
        for (var chunk : SPLIT.split(text)) {
            chunk = chunk.strip().replace("flint_and_steel", "flint and steel");
            if (chunk.isEmpty()) continue;
            if (++chunks > MAX_PARTS) return null;
            var tiered = TIERED.matcher(chunk + " .");
            if (tiered.matches()) tier = tier(tiered.group(1));
            var full = FULL.matcher(chunk);
            var set = SET.matcher(chunk);
            boolean whole = full.matches();
            if (whole || set.matches() && !(set.group(2) == null && tier == null && set.group(3).matches("stuff|everything"))) {
                String kind = whole ? "armor" : set.group(3);
                if (tier == null) {
                    tier = "iron";
                    notes.add("making it iron, since you didn't say which kind");
                }
                var pieces = pieces(tier, kind);
                if (pieces.isEmpty() || pieces.stream().anyMatch(id -> CraftPlan.recipeFor(id) == null)) {
                    missed.add(chunk);
                    continue;
                }
                Integer sets = whole || set.group(1) == null ? Integer.valueOf(1) : ItemNames.number(set.group(1));
                if (sets == null || sets < 1 || sets > 4) return null;
                for (var id : pieces) counts.merge(id, sets, Integer::sum);
                sure = true;
                name = (sets == 1 ? "" : sets + " sets of ") + tier + " " + (kind.matches("stuff|everything|kit|equipment") ? "gear"
                        : kind.startsWith("weapon") ? "sword" : kind.equals("tool") ? "tools" : kind);
                continue;
            }
            var part = part(chunk, tier, notes);
            if (part == null) {
                // A second instruction in the same breath is not an item name.
                if (chunk.split(" ").length > 3 || !chunk.matches("[a-z0-9' ]{2,40}")) return null;
                missed.add(chunk);
                continue;
            }
            counts.merge(part.item(), part.count(), Integer::sum);
            if (part.note() != null) notes.add(part.note());
            else sure = true;
        }
        // A close spelling alone never starts a list: "a minute and some space" is not a spade.
        if (chunks > 1 && !sure || counts.isEmpty() || counts.size() > MAX_PARTS) return null;
        var parts = new ArrayList<SupplyRequest>();
        for (var e : counts.entrySet()) {
            if (e.getValue() > (ItemNames.unstackable(e.getKey()) ? 8 : 2304)) return null;
            parts.add(new SupplyRequest(SupplyRequest.Kind.GIVE, e.getKey(), e.getValue(), false, true,
                    counts.size() == 1 && !notes.isEmpty() ? String.join("; ", notes) : null));
        }
        return new SupplyKit(chunks == 1 ? name : null, List.copyOf(parts), notes.isEmpty() ? null : String.join("; ", notes),
                List.copyOf(missed));
    }

    /** One item. A piece named without a material follows the last one named: "diamond helmet and boots". */
    private static SupplyRequest part(String chunk, String tier, List<String> notes) {
        var amount = SupplyRequest.Amount.of(chunk);
        if (amount == null) return null;
        if (PIECE.matcher(amount.item()).matches()) {
            boolean armor = ARMOR.stream().anyMatch(piece -> amount.item().startsWith(piece.substring(0, 4)));
            if (tier == null && armor) {
                tier = "iron";
                notes.add("making it iron, since you didn't say which kind");
            }
            if (tier != null) {
                var match = ItemNames.resolve(tier + " " + amount.item());
                int count = amount.count() < 1 ? 1 : amount.count();
                return match == null || count > 8 ? null
                        : new SupplyRequest(SupplyRequest.Kind.GIVE, match.id(), count, false, true);
            }
        }
        return SupplyRequest.give(chunk);
    }

    private static List<String> pieces(String tier, String kind) {
        boolean worn = !tier.equals("wooden") && !tier.equals("stone"), held = !tier.equals("leather") && !tier.equals("chainmail");
        var pieces = new ArrayList<String>();
        if (kind.equals("armor") || !kind.startsWith("tool") && !kind.startsWith("weapon")) {
            if (worn) for (var piece : ARMOR) pieces.add(tier + "_" + piece);
        }
        if (!kind.equals("armor") && held) {
            if (kind.startsWith("weapon")) pieces.add(tier + "_sword");
            else for (var tool : TOOLS) pieces.add(tier + "_" + tool);
        }
        return pieces;
    }

    private static String tier(String word) {
        return word.startsWith("wood") ? "wooden" : word.startsWith("gold") ? "golden" : word.startsWith("chain") ? "chainmail" : word;
    }

    private static final List<String> SPELLED = List.of("armor", "armour", "diamond", "helmet", "chestplate", "leggings");

    /** Everyday words for armor pieces, and one or two wrong letters in the longer ones. */
    private static String words(String raw) {
        var words = raw.split(" ");
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            if (word.length() < 5 || word.equals("diamonds") || ItemNames.phrases().contains(word)) continue;
            int limit = word.length() >= 7 ? 2 : 1;
            for (var name : SPELLED) if (ItemNames.distance(word, name, limit) <= limit) words[i] = name;
        }
        String phrase = String.join(" ", words);
        return phrase.replaceAll("\\barmou?rs?\\b", "armor").replaceAll("\\b(?:chest ?plate|chest ?piece|breastplate)\\b", "chestplate")
                .replaceAll("\\b(?:pants|legs|trousers|legging)\\b", "leggings").replaceAll("\\b(?:helm|hat|cap)\\b", "helmet")
                .replaceAll("\\b(?:shoes|boot)\\b", "boots");
    }

    /** "2 diamonds", "a diamond helmet, chestplate, leggings and boots" or "10 bread and 3 torches". */
    String label() {
        if (name != null) return name;
        return join(parts.stream().map(SupplyKit::describe).toList());
    }

    static String describe(SupplyRequest part) {
        return part.count() == 1 ? ItemNames.label(part.item(), 1) : part.count() + " " + ItemNames.label(part.item(), part.count());
    }

    static String join(List<String> words) {
        return words.size() < 2 ? String.join("", words)
                : String.join(", ", words.subList(0, words.size() - 1)) + " and " + words.getLast();
    }

    private static final Pattern NOT_AN_ITEM = Pattern.compile(
            "(?:to|you|help|a hand|a minute|a second|a sec|a break|time|it|that|this|them|out|going|over|on|up|off)(?: .*)?");

    /** Why an item request could not become an order, or null when the message was not about an item. */
    static String problem(String raw) {
        if (raw == null || raw.length() > 160 || raw.chars().anyMatch(Character::isISOControl)) return null;
        String s = SupplyRequest.normalize(raw);
        var phrases = SupplyRequest.phrases(s);
        var bare = BARE.matcher(s);
        String phrase = !phrases.isEmpty() ? phrases.getFirst() : bare.matches() ? bare.group(2) : null;
        if (phrase == null || NOT_AN_ITEM.matcher(phrase).matches()) return null;
        phrase = words(phrase);
        if (phrase.matches(".*\\bnetherite\\b.*"))
            return "Nobody can smith netherite gear yet. Ask for diamond instead, or “get a netherite ingot”.";
        if (phrase.matches(".*\\bchain(?:mail)?\\b.*"))
            return "Chainmail can't be crafted in survival. Try “give me iron armor”.";
        if (phrase.matches(".*\\b(?:command blocks?|bedrock|barriers?|spawn eggs?|debug stick|structure blocks?|creative)\\b.*"))
            return "That can't be obtained in survival, so nobody can bring you one.";
        var amount = SupplyRequest.Amount.of(phrase);
        if (amount == null || !amount.item().matches("[a-z][a-z' ]{1,31}") || amount.item().split(" ").length > 3) return null;
        var known = ItemNames.resolve(amount.item());
        if (known != null) {
            String label = ItemNames.label(known.id(), 2);
            if (known.id().equals("gunpowder") || known.id().equals("water_bucket"))
                return known.id().equals("gunpowder") ? "Say “get 5 gunpowder” and someone will hunt creepers for it."
                        : "Say “get me a water bucket” and someone will fetch one.";
            return "That's not an amount the crew can bring. Ask for 1 to " + (ItemNames.unstackable(known.id()) ? 8 : 64) + " " + label + ".";
        }
        return "I don't know how to get “" + amount.item() + "”. Try a survival item by name, like “give me iron armor”, "
                + "“give me 16 torches” or “find diamonds”.";
    }
}
