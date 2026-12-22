package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Checks of the benchmark itself. Plain Java, because the project's test library is only fetched by Gradle. */
public final class SkillBenchTest {
    private int failed;

    private SkillBenchTest() {}

    public static int run(List<String> args) {
        var test = new SkillBenchTest();
        test.all();
        return test.failed;
    }

    private void check(String name, BooleanSupplier body) {
        boolean ok = body.getAsBoolean();
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + name);
    }

    private static boolean rejects(Runnable body) {
        try {
            body.run();
            return false;
        } catch (IllegalArgumentException expected) {
            return true;
        }
    }

    private static List<String> edit(List<String> rows, String key, String value) {
        var copy = new ArrayList<>(rows);
        for (int i = 0; i < copy.size(); i++) if (copy.get(i).startsWith(key + "\t")) {
            if (value == null) copy.remove(i);
            else copy.set(i, copy.get(i).substring(0, copy.get(i).lastIndexOf('\t') + 1) + value);
            return copy;
        }
        throw new IllegalStateException("No row " + key);
    }

    private static boolean only(List<String> changes, String kind) { return changes.size() == 1 && changes.getFirst().startsWith(kind); }

    private static List<String> compare(List<String> before, List<String> after, double tolerance) {
        return SkillBench.compare(before, after, "", tolerance);
    }

    private void all() {
        var cards = SkillBench.cards("");
        var rows = SkillBench.rows(cards);
        check("two runs give identical results", () -> SkillBench.rows(SkillBench.cards("")).equals(rows));
        check("results do not depend on the computer's language", () -> {
            var before = Locale.getDefault();
            try {
                for (var tag : List.of("tr-TR", "de-DE", "ar-EG-u-nu-arab")) {
                    Locale.setDefault(Locale.forLanguageTag(tag));
                    if (!SkillBench.rows(SkillBench.cards("")).equals(rows)) return false;
                }
                return true;
            } finally {
                Locale.setDefault(before);
            }
        });
        check("no cost beats its calculated minimum", () -> cards.stream().allMatch(card -> card.metrics.keySet().stream()
                .filter(name -> name.endsWith("_minimum"))
                .allMatch(name -> card.get(name.replace("_minimum", "")) >= card.get(name))));
        check("break times match vanilla", () -> Rules.breakTicks(Rules.LOG, 0, true) == 65 && Rules.breakTicks(Rules.LOG, 2, true) == 20
                && Rules.breakTicks(Rules.STONE, 1, true) == 28 && Rules.breakTicks(Rules.STONE, 4, true) == 13);
        check("hunger drains, heals and starves like vanilla", () -> {
            var runner = new Rules.Hunger(20, 0, 20);
            for (int i = 0; i < 400; i++) runner.tick(0.1);
            var hurt = new Rules.Hunger(18, 0, 10);
            for (int i = 0; i < 80; i++) hurt.tick(0);
            var starving = new Rules.Hunger(0, 0, 3);
            for (int i = 0; i < 800; i++) starving.tick(0);
            return runner.food >= 10 && runner.food <= 11 && hurt.health == 11 && starving.health == 1;
        });
        check("identical results pass", () -> compare(rows, rows, 0).isEmpty());
        check("a higher cost is a regression", () -> only(compare(edit(rows, "nav.open40\tticks", "1"), rows, 0), "REGRESSION"));
        check("a lower cost is an improvement", () -> only(compare(edit(rows, "nav.open40\tticks", "9999"), rows, 0), "improved"));
        check("a lower gain is a regression", () -> only(compare(edit(rows, "food.herd_near\tfood_gained", "999"), rows, 0), "REGRESSION"));
        check("a scenario that stops passing is a regression at any tolerance",
                () -> only(compare(rows, edit(rows, "nav.open40\tpassed", "0"), 100), "REGRESSION"));
        check("a scenario that starts passing may cost more than its failure did", () -> compare(edit(edit(rows, "nav.open40\tpassed", "0"),
                "nav.open40\tticks", "1"), rows, 0).stream().noneMatch(c -> c.startsWith("REGRESSION")));
        check("tolerance covers small rises only", () -> only(compare(edit(rows, "nav.open40\tticks", "100"), edit(rows, "nav.open40\tticks", "104"), 5), "tolerated")
                && only(compare(edit(rows, "nav.open40\tticks", "100"), edit(rows, "nav.open40\tticks", "106"), 5), "REGRESSION"));
        check("a missing scenario is a regression", () -> compare(rows, rows.stream().filter(r -> !r.startsWith("nav.wall\t")).toList(), 0)
                .stream().anyMatch(c -> c.startsWith("REGRESSION") && c.contains("nav.wall passed")));
        check("a new cost in a known scenario is a regression", () -> only(compare(edit(rows, "nav.open40\tticks", null), rows, 0), "REGRESSION"));
        check("a new scenario is only noted", () -> compare(rows.stream().filter(r -> !r.startsWith("nav.wall\t")).toList(), rows, 0)
                .stream().allMatch(c -> c.startsWith("new")));
        check("a broken baseline is refused", () -> rejects(() -> compare(List.of("nonsense"), rows, 0))
                && rejects(() -> compare(List.of(rows.getFirst(), "nav.wall\tticks"), rows, 0)));
        check("bad options are refused", () -> {
            for (var bad : List.of(List.of("--fast"), List.of("--only"), List.of("--only", "nothing"), List.of("--tolerance", "-1"), List.of("--tolerance", "x")))
                if (!rejects(() -> {
                    try {
                        SkillBench.run(bad);
                    } catch (java.io.IOException error) {
                        throw new IllegalStateException(error);
                    }
                })) return false;
            return true;
        });
    }
}
