import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import javax.tools.ToolProvider;

/**
 * Offline launcher: {@code java benchmarks/skills/Run.java --help}. Needs only a JDK (21 or newer).
 *
 * <p>It compiles the production planners listed in {@link #PLANNERS} from a source tree, unchanged, together with
 * this benchmark, into a temporary folder that is deleted afterwards. It starts no server, opens no socket or world,
 * downloads nothing and writes only the file given to {@code --save}.
 */
public final class Run {
    /** Production classes without Minecraft imports. Anything else they start to need fails the build here. */
    private static final List<String> PLANNERS = List.of("CookPlan", "CraftPlan", "FoodSearch", "GardenLayout", "HuntEthics", "ItemNames",
            "LegRelay", "MealPolicy", "NavigationRoute", "Performance", "Procurement", "QuarryScan", "SmeltPlan", "SortPlan",
            "Stride", "Sweep", "TimberCut", "Waypoints");
    private static final Path PACKAGE = Path.of("server", "src", "main", "java", "dev", "olympus", "server");

    /** A deliberate fault in one planner. The benchmark is only useful if it notices each of these. */
    private record Fault(String planner, String find, String replace, String family) {}

    private static final List<Fault> FAULTS = List.of(
            new Fault("Procurement", "int times = Math.ceilDiv(missing, 4);", "int times = missing;", "craft"),
            new Fault("SmeltPlan", "|| heat > best) continue;", "|| heat < best && fuel != null) continue;", "craft"),
            new Fault("CraftPlan", "add(\"furnace\", 1, \"#stone\", \"XXX\", \"X X\", \"XXX\");",
                    "add(\"furnace\", 1, \"#stone\", \"XXX\", \"XXX\", \"XXX\");", "craft"),
            new Fault("LegRelay", "static final int POCKET = 3;", "static final int POCKET = 1000;", "nav"),
            new Fault("Waypoints", "static final int LIMIT = 36;", "static final int LIMIT = 6;", "nav"),
            new Fault("Stride", "static double steadySprint() {", "static double steadySprint() { if (true) throw new RuntimeException(\"crash\");", "nav"),
            new Fault("QuarryScan", "static final int PER_TICK = 20;", "static final int PER_TICK = 5;", "gather"),
            new Fault("MealPolicy", "level <= 12 ||", "level <= 5 ||", "food"),
            new Fault("HuntEthics", "static final int BREEDING_PAIR = 2;", "static final int BREEDING_PAIR = 0;", "food"),
            new Fault("FoodSearch", "static final int SWEEP = 40;", "static final int SWEEP = 10;", "food"),
            new Fault("SortPlan", "if (source.id().equals(target.id())) return", "if (false) return", "pack"));

    private Run() {}

    /** Exit 0 when fine, 1 for a regression or a failed self-test, 2 when the benchmark could not run. */
    public static void main(String[] args) throws Exception {
        int code;
        try {
            code = start(args);
        } catch (IllegalArgumentException | IllegalStateException | IOException error) {
            System.err.println(error instanceof IOException ? error.toString() : error.getMessage());
            code = 2;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int start(String[] args) throws Exception {
        var options = new ArrayList<>(Arrays.asList(args));
        var bench = bench();
        Path repo = bench.getParent().getParent();
        int at = options.indexOf("--repo");
        if (at >= 0) {
            if (at + 1 == options.size()) throw new IllegalArgumentException("--repo needs a folder");
            options.remove(at);
            repo = Path.of(options.remove(at)).toAbsolutePath().normalize();
        }
        boolean test = options.remove("--self-test");
        if (test && !options.isEmpty()) throw new IllegalArgumentException("--self-test takes only --repo");
        if (!options.contains("--baseline")) options.addAll(List.of("--baseline", bench.resolve("baseline.tsv").toString()));
        return test ? selfTest(bench, repo) : execute(bench, repo, null, "SkillBench", options);
    }

    private static Path bench() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            var candidate = dir.resolve("benchmarks").resolve("skills");
            if (Files.isRegularFile(candidate.resolve("Run.java"))) return candidate;
        }
        throw new IllegalStateException("Run this from inside the Olympus checkout");
    }

    private static int selfTest(Path bench, Path repo) throws Exception {
        int failed = execute(bench, repo, null, "SkillBenchTest", List.of());
        var before = Files.createTempFile("olympus-skillbench-", ".tsv");
        try {
            if (execute(bench, repo, null, "SkillBench", List.of("--quiet", "--save", before.toString())) != 0) failed++;
            for (var fault : FAULTS) {
                int code;
                var out = System.out;
                System.setOut(new PrintStream(OutputStream.nullOutputStream()));
                try {
                    code = execute(bench, repo, fault, "SkillBench", List.of("--quiet", "--check", "--only", fault.family(), "--baseline", before.toString()));
                } finally {
                    System.setOut(out);
                }
                System.out.println((code == 1 ? "ok   " : "FAIL ") + "notices a fault in " + fault.planner() + " (" + fault.replace().strip() + ")");
                if (code != 1) failed++;
            }
        } finally {
            Files.deleteIfExists(before);
        }
        System.out.println(failed == 0 ? "SELF-TEST PASSED" : "SELF-TEST FAILED");
        return failed == 0 ? 0 : 1;
    }

    private static int execute(Path bench, Path repo, Fault fault, String main, List<String> args) throws Exception {
        var work = Files.createTempDirectory("olympus-skillbench-");
        try {
            var classes = Files.createDirectory(work.resolve("classes"));
            compile(bench, repo.resolve(PACKAGE), work, classes, fault);
            try (var loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, Run.class.getClassLoader())) {
                var entry = loader.loadClass("dev.olympus.server." + main).getMethod("run", List.class);
                return (int) entry.invoke(null, args);
            } catch (InvocationTargetException error) {
                if (error.getCause() instanceof IllegalArgumentException || error.getCause() instanceof IOException)
                    throw (Exception) error.getCause();
                throw error;
            }
        } finally {
            try (var files = Files.walk(work)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void compile(Path bench, Path source, Path work, Path classes, Fault fault) throws IOException {
        if (!Files.isDirectory(source)) throw new IllegalArgumentException("No Olympus server source in " + source);
        var units = new ArrayList<Path>();
        for (var name : PLANNERS) {
            var file = source.resolve(name + ".java");
            if (!Files.isRegularFile(file)) throw new IllegalStateException(name + ".java is gone. Update Run.PLANNERS.");
            if (fault != null && fault.planner().equals(name)) {
                var text = Files.readString(file);
                if (text.split(java.util.regex.Pattern.quote(fault.find()), -1).length != 2)
                    throw new IllegalStateException("Expected exactly one \"" + fault.find() + "\" in " + name + ". Update Run.FAULTS.");
                file = Files.writeString(work.resolve(name + ".java"), text.replace(fault.find(), fault.replace()));
            }
            units.add(file);
        }
        units.add(Files.writeString(work.resolve("FieldTools.java"), fieldTools(Files.readString(source.resolve("FieldTools.java")))));
        // Newer planners share inventory receipts, meal reserves and dye names with the server.
        // Include the source rules without pulling in menu, player or block interactions.
        var ledger = Files.readString(source.resolve("StorageLedger.java"));
        units.add(Files.writeString(work.resolve("StorageLedger.java"),
                "package dev.olympus.server;\nimport java.util.*;\nimport dev.olympus.server.CraftPlan.Stack;\n"
                + "final class StorageLedger {\n"
                + member(ledger, "record Location(", ')') + " {}\n"
                + member(ledger, "record Entry(", '}') + "\n"
                + member(ledger, "static Map<String, Integer> totals(", '}') + "\n"
                + member(ledger, "static Map<String, Integer> reserved(", '}') + "\n}\n"));
        var materials = source.resolve("FieldMaterials.java");
        if (Files.isRegularFile(materials)) {
            units.add(materials);
            units.add(studioSet(source, work, "StudioPalette", "DYES"));
            if (Files.readString(materials).contains("StudioHarvest.SOURCES")) {
                units.add(studioSet(source, work, "StudioHarvest", "SOURCES"));
            }
        }
        try (var files = Files.list(bench.resolve("src"))) {
            files.filter(f -> f.toString().endsWith(".java")).sorted().forEach(units::add);
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("A full JDK is required, not a JRE");
        var empty = Files.createDirectory(work.resolve("empty"));
        var log = new StringWriter();
        try (var files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            // An empty source path keeps javac from quietly pulling in Minecraft-bound classes.
            var ok = compiler.getTask(log, files, null, List.of("-proc:none", "-encoding", "UTF-8", "-d", classes.toString(),
                    "-sourcepath", empty.toString(), "-classpath", empty.toString()), null, files.getJavaFileObjectsFromPaths(units)).call();
            if (!ok) throw new IllegalStateException("The planners no longer compile on their own:\n" + log);
        }
    }

    /** {@code FieldTools} reads item stacks, so take only its pure tier rule, verbatim, from the real source. */
    private static String fieldTools(String source) {
        return "package dev.olympus.server;\nimport java.util.List;\nfinal class FieldTools {\n"
                + member(source, "private static final List<String> TIERS", ';') + "\n"
                + member(source, "static int tier(String id)", '}') + "\n"
                + member(source, "private static boolean tool(String kind)", '}') + "\n}\n";
    }

    private static Path studioSet(Path source, Path work, String name, String field) throws IOException {
        var file = name + ".java";
        var declaration = member(Files.readString(source.resolve(file)), "static final Set<String> " + field, ';');
        return Files.writeString(work.resolve(file),
                "package dev.olympus.server;\nimport java.util.Set;\nfinal class " + name + " {\n"
                + declaration + "\n}\n");
    }

    private static String member(String source, String signature, char end) {
        int start = source.indexOf(signature);
        if (start < 0) throw new IllegalStateException("Planner no longer declares: " + signature);
        int depth = 0;
        for (int i = start; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            if (c == '}') depth--;
            if (c == end && depth == 0) return source.substring(start, i + 1);
        }
        throw new IllegalStateException("Unbalanced source after: " + signature);
    }

}
