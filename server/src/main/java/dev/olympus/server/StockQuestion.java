package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Private, read-only questions about the same witnessed stock shown on Projects. */
record StockQuestion(String item, String kind, boolean locations) {
    private static final String PLACE = "(?:(?:the|our|shared|crew) )?(?:storage|chests?|barrels?)";
    private static final Pattern ALL = Pattern.compile("(?:what(?:'s| is| do we have) in " + PLACE
            + "|(?:shared |crew )?(?:stock|storage) report)");
    private static final Pattern WHERE = Pattern.compile("where(?:'s| is| are) " + PLACE);
    private static final Pattern ITEM = Pattern.compile("(?:where(?:'s| is| are) "
            + "(?:the |our )?([a-z][a-z_ ]{0,48}) (?:stored|in " + PLACE + ")"
            + "|how (?:many|much) ([a-z][a-z_ ]{0,48}) do we have in " + PLACE + ")");

    static StockQuestion parse(String text) {
        if (text == null || text.length() > 120) return null;
        String line = text.strip().toLowerCase(Locale.ROOT).replaceFirst("[?!.]+$", "").replaceAll(" +", " ");
        String kind = line.endsWith("chests") || line.endsWith("chest") ? "chest"
                : line.endsWith("barrels") || line.endsWith("barrel") ? "barrel" : "";
        if (ALL.matcher(line).matches()) return new StockQuestion("", kind, false);
        if (WHERE.matcher(line).matches()) return new StockQuestion("", kind, true);
        var found = ITEM.matcher(line);
        if (!found.matches()) return null;
        String id = (found.group(1) == null ? found.group(2) : found.group(1)).replace(' ', '_');
        return new StockQuestion(id, kind, false);
    }

    private boolean matches(String id) {
        return item.isEmpty() || item.equals(id) || item.equals(id + "s")
                || (item.equals("logs") || item.equals("wood") || item.equals("timber")) && id.endsWith("_log")
                || (item.equals("boards") || item.equals("planks")) && id.endsWith("_planks");
    }

    private static String describe(Map.Entry<String, Integer> item) {
        String id = item.getKey();
        boolean plural = item.getValue() != 1 && (id.endsWith("_log") || id.endsWith("_stem") || id.equals("bamboo_block"));
        return item.getValue() + " " + id.replace('_', ' ') + (plural ? "s" : "");
    }

    String answer(List<StorageLedger.Chest> records, String dimension) {
        var lines = new ArrayList<String>();
        int unchecked = 0;
        int length = 0;
        boolean more = false;
        for (var box : records) {
            if (!box.crew() || !dimension.equals(box.dimension()) || !kind.isEmpty() && !kind.equals(box.kind())) continue;
            String location = box.kind() + " at " + box.x() + ", " + box.y() + ", " + box.z();
            if (!box.fresh()) unchecked++;
            String line;
            if (locations) line = location + (box.fresh() ? "" : " (needs a check)");
            else {
                if (!box.fresh()) continue;
                var goods = box.available().entrySet().stream().filter(e -> matches(e.getKey()))
                        .sorted(Map.Entry.comparingByKey()).map(StockQuestion::describe).toList();
                if (goods.isEmpty()) continue;
                if (goods.size() > 3) more = true;
                line = String.join(", ", goods.subList(0, Math.min(3, goods.size()))) + " in the " + location;
            }
            if (length + line.length() > 305 || lines.size() >= 3) {
                more = true;
                continue;
            }
            length += line.length();
            lines.add(line);
        }
        if (lines.isEmpty() && locations) return "I haven't recorded a matching crew container in this dimension yet.";
        String report = lines.isEmpty() ? item.isEmpty() ? "I have no verified shared supplies here."
                : "I can't confirm any of that in shared storage here."
                : (locations ? "I know of a " : "We can use ") + String.join(locations ? " and a " : " and ", lines) + ".";
        if (!locations && unchecked > 0) report += " I still need to check " + unchecked + (unchecked == 1 ? " container." : " containers.");
        return more ? report + " See Projects for the full list." : report;
    }
}
