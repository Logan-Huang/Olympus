package dev.olympus.server;

import java.util.Locale;
import java.util.regex.Pattern;

/** Only clear owner imperatives can replace a job. A casual mention has speech authority alone. */
enum ChatIntent {
    CHAT, ORDER, DESIGN;

    private static final Pattern ORDER_TEXT = Pattern.compile("wait|follow (?:ai[.])?[a-z0-9_]{1,16}"
            + "|(?:gather|collect|chop|get) (?:[0-9]{1,2} )?(?:logs?|wood)"
            + "|(?:craft|make) (?:(?:[0-9]{1,2}|an?) )?[a-z][a-z0-9_ ]{0,63}"
            + "|place [a-z][a-z0-9_ ]{0,63} at -?[0-9]{1,8} -?[0-9]{1,4} -?[0-9]{1,8}");

    static boolean starter(String input) {
        // Requests: plain house phrases ("build a house near me", "make house") start a house too.
        return shelter(input) || PlainRequest.buildHouse(input);
    }

    /** The original three-agent starter base phrase. Plain house phrases are an owner house order instead. */
    static boolean shelter(String input) {
        return input.strip().toLowerCase(Locale.ROOT)
                .matches("build (?:us )?a starter (?:base|shelter)(?: before nightfall)?[.!]?");
    }

    static ChatIntent parse(String message) {
        String text = message.strip().toLowerCase(Locale.ROOT);
        if (starter(text)) return ORDER;
        if (text.startsWith("please ")) text = text.substring(7).stripLeading();
        if (text.startsWith("design ") || text.startsWith("plan a house")) return DESIGN;
        if (text.endsWith("!") || text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return ORDER_TEXT.matcher(text).matches() ? ORDER : CHAT;
    }
}
