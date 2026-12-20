package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** One private answer assembled from the participating crew's own reports. No container or human access. */
record CrewQuestion(String item, boolean team, boolean equippedOnly, boolean full) {
    private static final String CROWD = "(?:anyone|anybody|someone|somebody|you (?:guys|all)|any of you|the crew|we|y'all)";
    private static final Pattern ASK = Pattern.compile("^(?:(?:do|does|has|have) (?:you|" + CROWD + ") (?:have|got|found|made|crafted)"
            + "|(?:who|who else) (?:has|has got|found|made)|who's got|(?:you|" + CROWD + ") (?:got|have|has)"
            + "|(?:is|are) (?:you|" + CROWD + ") wearing|who(?:'s| is) wearing"
            + "|how (?:many|much)) (?:a (?!full set)|an |any |some )?(full sets? of |a full set of |full )?([a-z ]{2,28}?)"
            + "(?: do (?:you|we) have)?(?: yet| already| right now| so far| on you)?$");
    private static final Set<String> GROUPS = Set.of("helmet", "chestplate", "leggings", "boots");
    private static final Set<String> TOOLS = Set.of("pickaxe", "shovel", "hoe", "axe", "sword");
    private static final Pattern SUBJECT = Pattern.compile("(?:(?:chainmail|leather|copper|iron|golden|diamond|netherite|stone|wooden) )?"
            + "(?:armor|helmet|chestplate|leggings|boots|tools|axe|pickaxe|sword|hoe|shovel)|diamond|emerald|iron ingot|gold ingot|netherite ingot"
            + "|raw iron|coal|redstone|shield|bow|arrow|fishing rod|bucket|water bucket|torch|crafting table|cobblestone|stick|log|planks|food|bread"
            + "|bone|string|gunpowder|rotten flesh|spider eye|phantom membrane|slime ball");
    private static final Pattern HUNGER = Pattern.compile("(?:(?:who(?:'s| is)|(?:is |are )?(?:you|" + CROWD + ")) hungry"
            + "|(?:who needs|(?:do |does )?(?:you|" + CROWD + ") need) (?:some |any )?(?:food|bread|something to eat))");

    static CrewQuestion parse(String input) {
        if (input == null || input.length() > 140 || input.indexOf('\n') >= 0) return null;
        String line = input.strip().toLowerCase(Locale.ROOT).replaceAll(" +", " ").replaceFirst("[?!.]+$", "")
                .replaceFirst("^(?:hey|yo|guys|crew|olympus)[, ]+", "").replace("armour", "armor");
        if (HUNGER.matcher(line).matches())
            return new CrewQuestion("hunger", !line.matches("(?:(?:are|do) )?you (?:hungry|need .*)"), false, false);
        var m = ASK.matcher(line);
        if (!m.matches()) return null;
        String part = m.group(2);
        if (part.equals("torches")) part = "torch";
        else if (part.endsWith("s") && !part.matches(".*(?:leggings|boots|tools|planks)"))
            part = part.substring(0, part.length() - 1);
        if (part.equals("iron") || part.equals("gold")) part += " ingot";
        if (part.startsWith("gold ") && !part.equals("gold ingot")) part = "golden " + part.substring(5);
        if (part.equals("wood")) part = "log";
        if (part.equals("pick") || part.endsWith(" pick")) part += "axe";
        if (!SUBJECT.matcher(part).matches() || m.group(1) != null && !part.endsWith("armor")) return null;
        boolean personal = line.matches("(?:do you have|have you (?:got|made|found|crafted)|you got|you have|are you wearing) .*")
                || line.endsWith(" do you have");
        return new CrewQuestion(part.replace(' ', '_'), !personal, line.contains(" wearing "), m.group(1) != null);
    }

    record Report(String alias, Map<String, Integer> bag, Map<String, Integer> worn, int hunger, float health) {
        Report(String alias, Map<String, Integer> bag, Map<String, Integer> worn) {
            this(alias, bag, worn, 20, 20);
        }

        static Report self(String alias, EntityPlayerMPFake p) {
            var bag = new HashMap<String, Integer>();
            var worn = new HashMap<String, Integer>();
            for (var stack : p.getInventory().getNonEquipmentItems()) count(bag, stack);
            count(bag, p.getOffhandItem());
            for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET))
                count(worn, p.getItemBySlot(slot));
            return new Report(alias, Map.copyOf(bag), Map.copyOf(worn), p.getFoodData().getFoodLevel(), p.getHealth());
        }

        private static void count(Map<String, Integer> items, ItemStack stack) {
            if (!stack.isEmpty()) items.merge(LiveSnapshot.item(stack), stack.getCount(), Integer::sum);
        }
    }

    private boolean matches(String id) {
        if (item.equals(id)) return true;
        if (item.equals("log") || item.equals("planks")) return id.endsWith("_" + item);
        if (item.equals("food")) return MealPolicy.READY.contains(id);
        int edge = id.lastIndexOf('_');
        if (edge < 0) return false;
        String part = id.substring(edge + 1);
        String material = id.substring(0, edge + 1);
        if (GROUPS.contains(part)) return item.equals(part) || item.equals("armor") || item.equals(material + "armor");
        return TOOLS.contains(part) && (item.equals(part) || item.equals("tools") || item.equals(material + "tools"));
    }

    String answer(List<Report> reports) {
        String label = (full ? "full " : "") + item.replace('_', ' ');
        if (reports.isEmpty()) return "I couldn't reach anyone to check.";
        if (item.equals("hunger")) {
            if (!team) {
                var me = reports.getFirst();
                return "I'm at " + me.hunger + "/20 hunger. " + (me.bag.keySet().stream().anyMatch(MealPolicy.READY::contains)
                        ? "I've got something to eat." : MealPolicy.low(me.hunger, me.health)
                        ? "Could you toss me some food?" : "I'm okay for now.");
            }
            var needs = reports.stream().filter(r -> MealPolicy.low(r.hunger, r.health)
                    && r.bag.keySet().stream().noneMatch(MealPolicy.READY::contains))
                    .sorted(java.util.Comparator.comparingInt(Report::hunger)).toList();
            if (needs.isEmpty()) return "Nobody's short of food right now.";
            var names = needs.stream().limit(5).map(r -> r.alias + " (" + r.hunger + "/20)").toList();
            return "Could you spare some food for " + String.join(", ", names)
                    + (needs.size() > 5 ? " and " + (needs.size() - 5) + " others" : "") + "?";
        }
        List<String> holders = new ArrayList<>();
        List<String> armor = new ArrayList<>();
        int total = 0;
        for (Report r : reports) {
            var items = new HashMap<>(r.worn);
            if (!equippedOnly) r.bag.forEach((id, n) -> items.merge(id, n, Integer::sum));
            items.keySet().removeIf(id -> !matches(id));
            int n = items.values().stream().mapToInt(Integer::intValue).sum();
            if (full) n = GROUPS.stream().mapToInt(slot -> items.entrySet().stream()
                    .filter(e -> e.getKey().endsWith("_" + slot)).mapToInt(Map.Entry::getValue).sum()).min().orElse(0);
            if (n == 0) continue;
            int worn = (int) r.worn.keySet().stream().filter(this::matches).count();
            total += n;
            holders.add((team ? r.alias() : "me") + " ×" + n + (worn == 0 ? "" : " (" + worn + " worn)"));
            if (item.endsWith("armor") && !full) {
                var parts = items.keySet().stream().sorted().map(id -> id.replace('_', ' ')
                        + (items.get(id) > 1 ? " ×" + items.get(id) : "")).toList();
                armor.add((team ? r.alias() + " has " : "I have ") + String.join(", ", parts)
                        + (worn == 0 ? " in the pack" : " (" + worn + " worn)"));
            }
        }
        if (total == 0) {
            boolean singular = item.matches(".*(?:axe|shovel|shield|sword|rod|bow|table|bucket|helmet|chestplate|hoe|torch|log|stick|arrow)$");
            String target = singular ? ("aeiou".indexOf(label.charAt(0)) >= 0 ? "an " : "a ") + label : label;
            if (item.equals("diamond") || item.equals("emerald")) target += "s";
            String answer = team && reports.size() > 1
                    ? "I checked all " + reports.size() + " of us. Nobody " + (equippedOnly ? "is wearing " : "has ") + target + " yet."
                    : (team ? "I can only check my own gear. " : "") + (equippedOnly ? "I'm not wearing " : "I don't have ") + target + " yet.";
            if (!item.startsWith("diamond")) return answer;
            int gems = reports.stream().mapToInt(r -> r.bag().getOrDefault("diamond",0)).sum();
            if (gems > 0) return answer + (team ? " We're carrying " : " I'm carrying ") + gems + " loose diamond" + (gems==1?"":"s") + ".";
            var picks = reports.stream().filter(r -> r.bag().containsKey("iron_pickaxe")).map(Report::alias).toList();
            if (picks.isEmpty()) return answer;
            if (!team) return answer + " I've got an iron pick.";
            return answer + " " + String.join(" and ",picks.subList(0,Math.min(2,picks.size())))
                    + (picks.size()==1 ? " has an iron pick." : " have iron picks.");
        }
        if (!armor.isEmpty()) {
            var first = armor.getFirst();
            return first + "." + (armor.size() < 2 ? "" : " " + armor.get(1) + ".")
                    + (armor.size() > 2 ? " Plus " + (armor.size() - 2) + " more teammates." : "");
        }
        String scope = team ? "Checked " + reports.size() + " online." : "I checked my gear.";
        String detail = String.join(", ", holders.subList(0, Math.min(4, holders.size())));
        if (holders.size() > 4) detail += " and " + (holders.size() - 4) + " more";
        return scope + " " + label + " ×" + total + (full ? " sets" : "") + " — " + detail + ".";
    }
}
