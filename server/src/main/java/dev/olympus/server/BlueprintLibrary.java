package dev.olympus.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** Administrator-selected local data only. A failed or pending import invalidates the previous preview. */
final class BlueprintLibrary implements AutoCloseable {
    private static final Pattern FILE = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}\\.(?:json|nbt|schem|litematic)");
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])\\..*");
    private final Path config;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual()
            .name("Olympus preview").factory());
    private record Load(Selection plan, String error, CustomHouse custom, SchematicPlan schematic) {
        /** Still on the thread that reads files. The server thread finds the draft ready when the owner orders the house. */
        Load {
            if (schematic != null) schematic.draft();
        }
        Load(Selection plan, String error) { this(plan,error,null,null); }
        Load(Selection plan, String error, CustomHouse custom) { this(plan,error,custom,null); }
    }
    private CustomHouse custom;
    CustomHouse custom() { return custom; }
    private SchematicPlan schematic;
    /** A general survival schematic, used when the file is not a supported shelter or frame. */
    SchematicPlan schematic() { return schematic; }
    private volatile List<SchematicMaterials.Recipe> recipes = List.of();
    private final java.util.Map<String, String> substitutes = new java.util.TreeMap<>();
    private String last;
    void recipes(List<SchematicMaterials.Recipe> book) { recipes = List.copyOf(book); }
    List<SchematicMaterials.Recipe> recipesBook() { return recipes; }
    boolean hasPlan() { return selected != null || custom != null || schematic != null; }
    private CompletableFuture<Load> pending;
    private Selection selected;
    private String error;
    private long revision;

    long revision() { return revision; }

    record Selection(String name, Blueprint plan, boolean expansion, String roof, Protocol.StudioDecor decor,
                     boolean lockedWood) {
        Selection(String name, Blueprint plan, boolean expansion, String roof, Protocol.StudioDecor decor) {
            this(name, plan, expansion, roof, decor, false);
        }
        Selection(String name, Blueprint plan, boolean expansion, String roof) { this(name, plan, expansion, roof, null); }
        Selection(String name, Blueprint plan, boolean expansion) { this(name, plan, expansion, null); }
        Selection {
            if (roof != null && (!BayHouse.masonry(roof) || !plan.galleries() || plan.lodge() || plan.imported()))
                throw new IllegalArgumentException("Choose an 11 by 7 gallery for a masonry roof");
        }
        Blueprint preview() {
            if (roof == null) return plan;
            var layout = new BuildLayout(plan, false);
            return layout.stonework(GalleryRoof.intent(layout, roof, true));
        }

        Selection(String name, Blueprint plan) { this(name, plan, false); }

        String state() {
            return new BuildLayout(plan, true).supported() ? "preview ready" : "preview only, unsupported work layout";
        }

        String status() {
            return name + " " + plan.width() + "x" + plan.depth() + " | " + state() + " | " + preview().materials();
        }

        LiveSnapshot.Project snapshot() {
            var design = preview();
            var cells = design.blocks().stream().map(b ->
                    new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name())).toList();
            var layout = new BuildLayout(plan, true);
            var kits = plan.imported() && layout.supported()
                    ? List.of(layout.cost(0), layout.cost(1), layout.cost(2)) : null;
            return new LiveSnapshot.Project(name, state(), List.of(), 0, cells.size(), null, null, null,
                    design.materials(), cells, List.of(), plan.automatic(), null, kits).styled(decor);
        }
    }

    BlueprintLibrary(Path config) { this.config = config; }

    private void begin() {
        if (pending != null) throw new IllegalStateException("A preview is still loading");
        revision++;
        selected = null;
        custom = null;
        schematic = null;
        error = null;
    }

    String design(int width, int depth, String wood, int turns) {
        begin();
        selected = new Selection("Custom shelter", Blueprint.starter(width, depth, wood, turns));
        return selected.status();
    }

    String house(String style, int width, int depth, String wood, int turns) {
        return house(style, width, depth, wood, turns, null);
    }

    String house(String style, int width, int depth, String wood, int turns, String roof) {
        return house(style,width,depth,wood,turns,roof,null);
    }

    String house(String style, int width, int depth, String wood, int turns, String roof, Protocol.Finish finish) {
        return house(style, width, depth, wood, turns, roof, finish, null);
    }

    String house(String style, int width, int depth, String wood, int turns, String roof,
                 Protocol.Finish finish, Protocol.StudioDecor decor) {
        begin();
        // Commands can deliberately leave timber to the carpenters. A named
        // species, including a model or dashboard choice, buys the exact frame.
        boolean local = "local".equals(wood) && !StudioHouses.STYLES.contains(style);
        String species = local ? "oak" : wood;
        if (roof == null && CustomHouse.accepts(style,width,depth,species,turns)) {
            pending = CompletableFuture.supplyAsync(() -> {
                try {
                    return new Load(null,null,CustomHouse.create(style,width,depth,species,finish,decor));
                } catch (RuntimeException rejected) {
                    return new Load(null,"Custom house rejected. Check the footprint and materials.");
                }
            },worker);
            return "Preparing the " + width + " × " + depth + " Studio plan";
        }
        if (!HouseStyle.accepts(style, width, depth, species, turns)) {
            throw new IllegalArgumentException("Use a house 5 or 7 wide and 5–7 deep, an 11×7 gallery house, a 7×7 watchtower or a 15×9 lodge");
        }
        String name = style.equals("lodge") ? "Forest lodge" : Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
        selected = new Selection(name, StudioHouses.finish(Blueprint.cottage(style, width, depth, species, turns),finish),
                false, roof, decor, !local);
        return selected.status();
    }

    void drawing(Protocol.Drawing drawing, AstraHouse.Survey survey) {
        if (pending != null) throw new IllegalStateException("A preview is still loading");
        revision++;
        var book = recipes;
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return new Load(null, null, null, AstraDrawing.prepare(config, drawing, survey, book));
            } catch (IOException | RuntimeException | LinkageError rejected) {
                // The checks explain themselves in an IOException. Paths, bugs and missing classes have nothing to tell the architect.
                var reason = rejected.getClass() == IOException.class ? rejected.getMessage() : null;
                return new Load(null, reason != null && !reason.isBlank() && reason.length() <= 200 && Protocol.plain(reason)
                        ? "Astra drawing refused: " + reason : "Astra drawing failed survival validation or could not be saved");
            }
        }, worker);
    }

    String preview(String name) {
        begin();
        validate(name);
        last = name;
        var book = recipes;
        var swaps = java.util.Map.copyOf(substitutes);
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                // An authored house always reopens as exact cells, even if it happens to resemble a gallery.
                if (!AstraHouse.authored(name) && !name.startsWith("Studio-Astra-"))
                    return new Load(new Selection(name, read(config, name)), null);
                var model = SchematicFile.read(locate(config, name));
                return new Load(null, null, null, SchematicPlan.analyze(name, model, book, swaps));
            } catch (IOException | RuntimeException rejected) {
                String strict = rejected instanceof IOException io ? explain(io) : "Blueprint rejected. Check the file type and block list.";
                if (name.endsWith(".json")) return new Load(null, strict);
                // Not a shelter or frame. Analyse it as a general survival schematic instead.
                try {
                    var model = SchematicFile.read(locate(config, name));
                    // The file name is the preview's identity, as for every other import.
                    return new Load(null, null, null, SchematicPlan.analyze(name, model, book, swaps));
                } catch (IOException general) {
                    return new Load(null, explainGeneral(general));
                } catch (MegabasePlan.Refused general) {
                    return new Load(null, "Blueprint rejected. " + general.getMessage() + ".");
                } catch (RuntimeException | LinkageError general) {
                    // An unexpected failure of the general reader keeps the strict reader's explanation.
                    return new Load(null, strict);
                }
            }
        }, worker);
        return "Loading " + name + ". Check /olympus project before building.";
    }

    String poll() {
        if (pending == null || !pending.isDone()) return null;
        var loaded = pending.join();
        if (loaded.error() != null && hasPlan()) {
            pending = null;
            return loaded.error();
        }
        selected = loaded.plan();
        custom = loaded.custom();
        schematic = loaded.schematic();
        if (schematic != null) last = schematic.name;
        error = loaded.error();
        pending = null;
        return status();
    }

    /** Never echo a parser message, local path, palette value or other untrusted text. */
    static String explain(IOException error) {
        String reason = switch (String.valueOf(error.getMessage())) {
            case "Unsupported shelter dimensions", "Unexpected empty top layer" ->
                    "Crop to a 3-high shelter or a timber frame 5 or 7 wide, 5–7 deep and 3–6 high.";
            case "Structure does not match a supported shelter" ->
                    "Check the centered door, closed perimeter, corner posts, full ceiling and supported roof.";
            case "Unsupported shelter block", "Expected a vanilla block" ->
                    "Use only supported vanilla wall, post, window and roof materials.";
            case "Expected vertical posts", "Waterlogged blocks are unsupported", "Expected straight bottom stairs",
                    "Expected bottom slabs", "Roof stairs must face the ridge" ->
                    "Use vertical posts, dry bottom slabs and straight bottom stairs facing the ridge.";
            case "Entities, block entities and ticks are forbidden", "Unsupported structure field" ->
                    "Remove entities, block data, scheduled ticks and unsupported fields.";
            case "Expected zero origin", "Unexpected metadata offset", "Expected exactly one region" ->
                    "Export one region with zero origin and offsets.";
            default -> "Check the file, size, format and shelter rules.";
        };
        return "Blueprint rejected. " + reason;
    }

    private static String explainGeneral(IOException error) {
        String reason = switch (String.valueOf(error.getMessage())) {
            case "Empty or oversized structure file", "Structure exceeds the size limit" -> "Keep the file under 8 MiB compressed and 48 MiB expanded.";
            case "Unsupported structure dimensions", "Too many blocks", "Too many block states" ->
                    "Keep it within 512 by 384 by 512 blocks, 524288 placed blocks and 16384 block states.";
            case "Unsupported Minecraft data version" -> "Export from Java Edition 1.13 or later.";
            default -> "Check the file is a Sponge schematic, a structure NBT or a Litematica file.";
        };
        return "Blueprint rejected. " + reason;
    }

    /** Owner-approved substitution for one block id, applied by analysing the same file again. */
    String substitute(String from, String to) {
        if (from == null || to == null || !from.matches("[a-z0-9_]{1,64}") || !to.matches("[a-z0-9_]{1,64}"))
            throw new IllegalArgumentException("Name two vanilla blocks, such as bedrock stone");
        if (to.equals("air")) substitutes.put(from, to);
        else {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getOptional(net.minecraft.resources.Identifier.withDefaultNamespace(to)).orElse(null);
            if (block == null || SchematicRules.impossible(to) != null || block.asItem() == net.minecraft.world.item.Items.AIR)
                throw new IllegalArgumentException("The replacement must be a placeable survival block");
            if (net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getOptional(net.minecraft.resources.Identifier.withDefaultNamespace(from)).isEmpty())
                throw new IllegalArgumentException("Unknown block to replace");
            if (substitutes.size() >= 64 && !substitutes.containsKey(from)) throw new IllegalArgumentException("Too many substitutions");
            substitutes.put(from, to);
        }
        if (last == null || pending != null) return "Recorded " + from + " -> " + to + ". Preview the schematic to apply it.";
        return "Recorded " + from + " -> " + to + ". " + preview(last);
    }

    String substitutions() {
        return substitutes.isEmpty() ? "No substitutions" : String.join(", ", substitutes.entrySet().stream()
                .map(e -> e.getKey() + " -> " + e.getValue()).toList());
    }

    java.util.Map<String, String> swaps() { return java.util.Map.copyOf(substitutes); }

    void clearSubstitutions() { substitutes.clear(); }

    Selection selection() { return selected; }
    boolean loading() { return pending != null; }
    void clear() {
        if (loading()) throw new IllegalStateException("Wait for the preview to finish");
        revision++;
        selected = null;
        custom = null;
        schematic = null;
        error = null;
    }

    String status() {
        if (loading()) return "Loading blueprint";
        if (error != null) return error;
        if (schematic != null) {
            var r = schematic.report;
            return schematic.name + " " + r.width() + "x" + r.height() + "x" + r.length() + " | preview ready | "
                    + r.targets() + " placements: " + r.buildable() + " buildable, " + r.supplied() + " need supplies, "
                    + r.unsupported() + " unsupported, " + r.impossible() + " impossible";
        }
        if (custom != null) return custom.name()+" "+custom.width()+"x"+custom.depth()+" | preview ready | "+custom.cost();
        return selected == null ? null : selected.status();
    }

    static boolean valid(String name) {
        return name != null && FILE.matcher(name).matches() && !DEVICE.matcher(name).matches();
    }

    private static void validate(String name) {
        if (name == null || !FILE.matcher(name).matches() || DEVICE.matcher(name).matches()) {
            throw new IllegalArgumentException("Use a simple file name ending in .json, .nbt, .schem or .litematic");
        }
    }

    /** The real file inside the blueprints folder. Links and other folders are refused. */
    static Path locate(Path config, String name) throws IOException {
        validate(name);
        var folder = config.resolve("olympus-blueprints");
        var file = folder.resolve(name);
        if (!Files.isDirectory(config, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !file.toRealPath().getParent().equals(config.toRealPath().resolve("olympus-blueprints"))) {
            throw new IOException("Expected a local blueprint");
        }
        return file;
    }

    static Blueprint read(Path config, String name) throws IOException {
        var file = locate(config, name);
        if (!name.endsWith(".json")) return StructureImport.read(file);
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(BlueprintJson.MAX_BYTES + 1);
            if (bytes.length > BlueprintJson.MAX_BYTES) throw new IOException("Blueprint too large");
            return Blueprint.fromJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        }
    }

    @Override public void close() { worker.shutdownNow(); }
}
