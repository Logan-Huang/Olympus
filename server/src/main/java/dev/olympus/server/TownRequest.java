package dev.olympus.server;

import java.util.Locale;

/** Exact signed-chat phrases only. No model text is interpreted as an order. */
final class TownRequest {
    private TownRequest() {}

    static String parse(String message) {
        if (message == null || message.length() > 124) return null;
        String s = message.toLowerCase(Locale.ROOT).strip().replace('’','\'').replaceAll("\\s+", " ")
                .replaceFirst("^(?:@?astra[, ]+)?(?:(?:could|can|will|would) you )?(?:please )?", "")
                .replaceFirst("(?:,? please)?[?!.]*$", "");
        if (s.matches("(?:add (?:some |more )?details? to|decorate|detail) (?:this|the|my) (?:house|building|home)(?: (?:here|i'?m (?:standing )?(?:at|in|near)))?")) return "detail";
        if (s.matches("(?:connect|link|join) (?:these|the)(?: two| nearest two| two nearest)? (?:houses|buildings|homes)(?: with a (?:road|path))?")) return "path";
        if (s.matches("(?:build|make|add|plan|design|put up) (?:some |a |the )?(?:town|city|village|perimeter) walls?(?: here)?"
                + "|(?:build|make|add) (?:a )?wall(?:s)? around (?:the |our )?(?:town|village|settlement)")) return "wall";
        if (s.matches("(?:build|make|add|plan|design) (?:a |the )?(?:wooden )?bridge (?:here|where i(?: am|'?m)(?: standing)?|in front of me)")) return "bridge";
        if (s.matches("(?:plan|design|build|lay out) (?:a |our |the )?(?:town|district|village|settlement)(?: here| around here)?")) return "town";
        if (s.equals("stop town work") || s.equals("cancel town projects")) return "stop";
        if (s.equals("town progress") || s.equals("town projects")) return "status";
        return null;
    }
}
