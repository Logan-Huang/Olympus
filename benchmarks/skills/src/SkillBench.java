package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Runs the scenarios, prints a report and compares it with a saved baseline. */
public final class SkillBench {
    private static final String HELP = """
            Offline benchmark for non-combat planning. It does not start Minecraft.

              java benchmarks/skills/Run.java                 run everything and print the report
                --only PREFIX      run matching scenarios: gather, craft, food, pack, nav or a full name
                --check            compare with the baseline; exit 1 on any regression
                --tolerance PCT    let a cost rise by this much before --check fails (default 0)
                --baseline FILE    compare with another file
                --save FILE        write the results as a new baseline
                --repo DIR         measure the planners of another Olympus checkout
                --quiet            print the summary and regressions only
                --self-test        test the benchmark itself, including planted faults""";
    private static final String HEADER = "scenario\tmetric\tsource\tbetter\tvalue";

    private SkillBench() {}

    static List<Card> cards(String only) {
        var runs = new LinkedHashMap<String, Supplier<Card>>();
        for (var order : Supply.orders()) runs.put(order.id(), () -> Supply.run(order));
        for (var field : Ledge.fields()) runs.put(field.id(), () -> Ledge.run(field));
        for (var trip : Hunger.trips()) runs.put(trip.id(), () -> Hunger.run(trip));
        for (var shift : Hunger.shifts()) runs.put(shift.id(), () -> Hunger.run(shift));
        for (var mess : Chest.messes()) runs.put(mess.id(), () -> Chest.run(mess));
        for (var course : Course.courses()) runs.put(course.id, course::run);
        return runs.entrySet().stream().filter(e -> e.getKey().equals(only) || e.getKey().startsWith(only + ".") || only.isEmpty())
                .map(e -> attempt(e.getKey(), e.getValue())).toList();
    }

    /** A planner that throws fails its own scenario, not the whole run. */
    private static Card attempt(String id, Supplier<Card> run) {
        try {
            return run.get();
        } catch (RuntimeException error) {
            return new Card(id).end(false, "crashed: " + error);
        }
    }

    public static int run(List<String> args) throws IOException {
        String only = "", baseline = "", save = "";
        double tolerance = 0;
        boolean check = false, quiet = false;
        for (var it = args.iterator(); it.hasNext(); ) {
            var arg = it.next();
            switch (arg) {
                case "--check" -> check = true;
                case "--quiet" -> quiet = true;
                case "--help" -> {
                    System.out.println(HELP);
                    return 0;
                }
                case "--only", "--baseline", "--save", "--tolerance" -> {
                    if (!it.hasNext()) throw new IllegalArgumentException(arg + " needs a value");
                    var value = it.next();
                    switch (arg) {
                        case "--only" -> only = value;
                        case "--baseline" -> baseline = value;
                        case "--save" -> save = value;
                        default -> tolerance = Double.parseDouble(value);
                    }
                }
                default -> throw new IllegalArgumentException("Unknown option " + arg + "\n" + HELP);
            }
        }
        if (!(tolerance >= 0 && tolerance <= 100)) throw new IllegalArgumentException("--tolerance must be 0 to 100");
        var cards = cards(only);
        if (cards.isEmpty()) throw new IllegalArgumentException("No scenario matches " + only);
        if (!quiet) System.out.println(report(cards));
        long passed = cards.stream().filter(c -> c.passed).count();
        System.out.println("SKILLBENCH_SUMMARY scenarios=" + cards.size() + " passed=" + passed + " failed=" + (cards.size() - passed)
                + " world=none model=rules-only");
        if (!save.isEmpty()) Files.writeString(Path.of(save), String.join("\n", rows(cards)) + "\n");
        if (!check) return 0;
        var changes = compare(Files.readAllLines(Path.of(baseline)), rows(cards), only, tolerance);
        changes.forEach(System.out::println);
        boolean regressed = changes.stream().anyMatch(c -> c.startsWith("REGRESSION"));
        System.out.println(regressed ? "SKILLBENCH_CHECK regressed" : "SKILLBENCH_CHECK ok");
        return regressed ? 1 : 0;
    }

    static List<String> rows(List<Card> cards) {
        var rows = new ArrayList<>(List.of(HEADER));
        for (var card : cards) {
            rows.add(String.join("\t", card.id, "passed", "PLANNER", "HIGHER", card.passed ? "1" : "0"));
            card.metrics.forEach((name, m) -> rows.add(String.join("\t", card.id, name, m.source().name(), m.better().name(), Card.text(m.value()))));
        }
        return rows;
    }

    private static Map<String, String[]> index(List<String> rows, String only) {
        if (rows.isEmpty() || !rows.getFirst().strip().equals(HEADER)) throw new IllegalArgumentException("Not a skill benchmark baseline");
        var index = new LinkedHashMap<String, String[]>();
        for (var row : rows.subList(1, rows.size())) {
            var cells = row.strip().split("\t");
            if (cells.length != 5) throw new IllegalArgumentException("Bad baseline row: " + row);
            if (only.isEmpty() || cells[0].equals(only) || cells[0].startsWith(only + ".")) index.put(cells[0] + " " + cells[1], cells);
        }
        return index;
    }

    /** A cost that rose, a gain that fell, a scenario that stopped passing or a number that vanished is a regression. */
    static List<String> compare(List<String> before, List<String> after, String only, double tolerance) {
        var old = index(before, only);
        var now = index(after, only);
        var changes = new ArrayList<String>();
        for (var key : old.keySet()) {
            var a = old.get(key);
            var b = now.get(key);
            boolean kept = now.containsKey(a[0] + " passed"), comparable = comparable(old, now, a);
            if (b == null) {
                // A cost that is no longer paid is dropped from the card. A lost scenario or gain is not fine.
                String kind = !kept ? "REGRESSION " : a[3].equals("NEUTRAL") || !comparable ? "changed    " : a[3].equals("LOWER") ? "improved   " : "REGRESSION ";
                changes.add(kind + key + " " + a[4] + " -> none");
                continue;
            }
            double was = Double.parseDouble(a[4]), is = Double.parseDouble(b[4]);
            if (was == is) continue;
            double worse = a[3].equals("HIGHER") ? was - is : is - was;
            double allowed = a[1].equals("passed") ? 0 : Math.abs(was) * tolerance / 100;
            changes.add((a[3].equals("NEUTRAL") || !comparable ? "changed    " : worse > allowed + 1e-9 ? "REGRESSION " : worse > 0 ? "tolerated  " : "improved   ")
                    + key + " " + a[4] + " -> " + b[4]);
        }
        for (var key : now.keySet()) if (!old.containsKey(key)) {
            var b = now.get(key);
            boolean cost = b[3].equals("LOWER") && old.containsKey(b[0] + " passed") && comparable(old, now, b);
            changes.add((cost ? "REGRESSION " : "new        ") + key + " none -> " + b[4]);
        }
        return changes;
    }

    /** What a failed attempt cost says nothing about a successful one. */
    private static boolean comparable(Map<String, String[]> old, Map<String, String[]> now, String[] row) {
        if (row[1].equals("passed") || row[1].equals("arrived")) return true;
        for (var outcome : List.of(" passed", " arrived")) {
            var a = old.get(row[0] + outcome);
            var b = now.get(row[0] + outcome);
            if (a != null && b != null && !a[4].equals(b[4])) return false;
        }
        return true;
    }

    private static String report(List<Card> cards) {
        var out = new StringBuilder("# Offline skill benchmark\n\nPlanner numbers come from production code. Estimates come from a rules model, "
                + "not from Minecraft.\n\n| Scenario | Result | Planner | Estimate | Reference |\n| --- | --- | --- | --- | --- |\n");
        for (var card : cards) out.append("| ").append(card.id).append(" | ").append(card.passed ? "pass" : "FAIL").append(": ").append(card.outcome)
                .append(" | ").append(column(card, Card.Source.PLANNER)).append(" | ").append(column(card, Card.Source.MODEL))
                .append(" | ").append(column(card, Card.Source.REFERENCE)).append(" |\n");
        return out.toString();
    }

    private static String column(Card card, Card.Source source) {
        return card.metrics.entrySet().stream().filter(e -> e.getValue().source() == source)
                .map(e -> e.getKey() + " " + Card.text(e.getValue().value())).collect(Collectors.joining(", "));
    }
}
