package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Survival editions compiled by the Studio Kit. Only shipped, versioned geometry is executable. */
final class StudioHouses {
    static final List<String> STYLES = List.of("hearth", "hearthwest", "tide", "tidewest", "briar", "briarwest");
    private record Key(String style, int width) {}
    private static final Map<Key, List<String>> PLANS = load("/olympus-studio.txt");
    // Existing structures and partially paid projects keep their original contract.
    private static final Map<Key, List<String>> ORIGINAL = load("/olympus-studio-v1.txt");
    private static final Map<Character, String> STONE = Map.of(
            'C', "cobblestone", 'M', "stone_bricks", 'u', "cobblestone_stairs",
            'U', "stone_brick_stairs", 'v', "cobblestone_slab", 'V', "stone_brick_slab");

    private StudioHouses() {}

    static boolean accepts(String style, int width, int depth) {
        return STYLES.contains(style) && (width == 15 ? depth == 9 : (width == 7 || width == 11) && depth == 7);
    }

    private static Map<Key, List<String>> load(String file) {
        var result = new HashMap<Key, List<String>>();
        try (var input = StudioHouses.class.getResourceAsStream(file)) {
            if (input == null) throw new IllegalStateException("Missing Studio plans");
            for (String line : new String(input.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                String[] fields = line.split(" ");
                int width = Integer.parseInt(fields[1]), depth = width == 15 ? 9 : 7;
                if (!accepts(fields[0], width, depth) || fields.length < 9
                        || fields.length > (width == 15 ? 14 : width == 11 ? 11 : 9))
                    throw new IllegalStateException("Invalid Studio dimensions");
                var layers = new ArrayList<String>();
                for (int y = 2; y < fields.length; y++) {
                    String[] rows = fields[y].split("/");
                    if (rows.length != depth) throw new IllegalStateException("Incomplete Studio layer");
                    for (var row : rows) if (row.length() != width) throw new IllegalStateException("Incomplete Studio row");
                    layers.add(String.join("", rows));
                }
                if (result.put(new Key(fields[0], width), List.copyOf(layers)) != null)
                    throw new IllegalStateException("Duplicate Studio edition");
            }
        } catch (IOException e) { throw new IllegalStateException("Cannot read Studio geometry", e); }
        if (result.size() != STYLES.size() * 3) throw new IllegalStateException("Missing Studio edition");
        return Map.copyOf(result);
    }

    static List<Block> generate(String style, int width, String wood) {
        return generate(PLANS.get(new Key(style, width)), width, wood);
    }

    private static List<Block> generate(List<String> layers, int width, String wood) {
        if (layers == null) throw new IllegalArgumentException("Unknown Studio edition");
        String trim = switch (wood) {
            case "birch", "oak", "cherry", "pale_oak", "bamboo", "poplar" -> "spruce";
            default -> "oak";
        };
        String log = wood + switch (wood) {
            case "crimson", "warped" -> "_stem";
            case "bamboo" -> "_block";
            default -> "_log";
        };
        var blocks = new ArrayList<Block>();
        for (int y = 0; y < layers.size(); y++) {
            String layer = layers.get(y);
            for (int i = 0; i < layer.length(); i++) {
                int x = i % width, z = i / width;
                char code = layer.charAt(i);
                if (code == '.') continue;
                blocks.add(switch (code) {
                    case 'P' -> new Block(x,y,z,log,Role.POST);
                    case 'W' -> new Block(x,y,z,wood + "_planks",Role.WALL);
                    case 'C' -> new Block(x,y,z,STONE.get(code),Role.WALL);
                    case 'M' -> new Block(x,y,z,STONE.get(code),Role.TRIM);
                    case 'u', 'U', 'v', 'V' -> new Block(x,y,z,STONE.get(code),Role.ROOF);
                    case 'B', 'T' -> new Block(x,y,z,(code == 'B' ? wood : trim) + "_planks",Role.TRIM);
                    case 'R', 'A' -> new Block(x,y,z,(code == 'R' ? wood : trim) + "_planks",Role.ROOF);
                    case 'G' -> new Block(x,y,z,wood + "_fence",Role.WINDOW);
                    case 'J' -> new Block(x,y,z,"glass_pane",Role.WINDOW);
                    case 'F' -> new Block(x,y,z,wood + "_fence",Role.RAILING);
                    case 'D' -> new Block(x,y,z,wood + "_door",Role.DOOR);
                    case 'L' -> new Block(x,y,z,"torch",Role.LIGHT);
                    case 'S', 's' -> new Block(x,y,z,(code == 'S' ? trim : wood) + "_stairs",Role.ROOF);
                    case 'H', 'h' -> new Block(x,y,z,(code == 'H' ? trim : wood) + "_slab",Role.ROOF);
                    default -> throw new IllegalStateException("Unknown Studio block");
                });
            }
        }
        return List.copyOf(blocks);
    }

    static List<List<Block>> patterns(int width) {
        return java.util.stream.Stream.of(PLANS, ORIGINAL).flatMap(source -> STYLES.stream()
                .map(style -> generate(source.get(new Key(style, width)), width, "birch"))).toList();
    }

    /** Match the local layout independently of palette, optional lights and surveyed footings. */
    static Map<Block,String> masonry(Blueprint local) {
        int width = local.width();
        if (!local.raised() || !accepts("hearth", width, local.depth())) return Map.of();
        var specified = new HashMap<Block,String>();
        for (var b : local.blocks()) if (StudioMasonry.material(b.item())) specified.put(b,b.item());
        for (String style : STYLES) {
            var layers = PLANS.get(new Key(style, width));
            if (!matches(local, layers)) continue;
            if (!specified.isEmpty()) return Map.copyOf(specified);
            var materials = new HashMap<Block,String>();
            for (var b : local.blocks()) if (b.y() >= 0) {
                var id = STONE.get(layers.get(b.y()).charAt(b.z() * width + b.x()));
                if (id != null) materials.put(b,id);
            }
            return Map.copyOf(materials);
        }
        return Map.of();
    }

    /** Only the town planner can choose a local palette, before a project is commissioned.
     * Never run this on manual Studio work, imports, paid receipts or explicit finish choices. */
    static Blueprint local(Blueprint plan, String wood) {
        var layout = new BuildLayout(plan, false);
        var items = new HashMap<Block,String>();
        for (var block : layout.local().blocks()) {
            String item = block.item();
            if (HouseEnvelope.log(item)) items.put(block, StudioTimber.log(wood));
            else for (String suffix : List.of("_planks", "_stairs", "_slab", "_door", "_fence")) {
                if (HouseEnvelope.family(item, suffix)) items.put(block, wood + suffix);
            }
        }
        return layout.stonework(items).withOrientationOf(plan);
    }

    static BlueprintLibrary.Selection commission(BlueprintLibrary.Selection choice, List<String> available) {
        if (choice == null || choice.lockedWood() || choice.decor() != null || choice.roof() != null
                || !StudioMasonry.edition(choice.name()) || choice.plan().imported())
            return choice;
        String desired = choice.plan().door().item().replace("_door","");
        String wood = available.stream().filter(w -> !List.of("warped","crimson","bamboo").contains(w))
                .min(java.util.Comparator.comparingInt(w -> w.equals(desired) ? 0 : 1)).orElse(desired);
        var design = timber(local(choice.plan(), wood)).withOrientationOf(choice.plan());
        return new BlueprintLibrary.Selection(choice.name(), design, choice.expansion(), null, null, true);
    }

    static Blueprint finish(Blueprint plan, Protocol.Finish finish) {
        if (finish == null) return plan;
        var layout = new BuildLayout(plan, false);
        var stone = masonry(layout.local());
        if (stone.isEmpty()) throw new IllegalArgumentException("Select a Studio edition first");
        var choices = new HashMap<Block,String>();
        for (var b : layout.local().blocks()) {
            boolean slope = b.item().endsWith("_stairs"), cap = b.item().endsWith("_slab");
            if ((slope || cap) && b.role() == Role.ROOF) {
                if (!finish.tile().equals("mixed"))
                    choices.put(b, StudioPalette.cut(finish.tile()) + (slope ? "_stairs" : "_slab"));
            } else if (!finish.panel().equals("mixed") && b.role() == Role.TRIM && stone.containsKey(b))
                choices.put(b, finish.panel());
        }
        return layout.stonework(choices).withOrientationOf(plan);
    }

    private static boolean matches(Blueprint local, List<String> layers) {
        int count = 0;
        for (var b : local.blocks()) {
            if (b.y() < 0 || b.role() == Role.LIGHT) continue;
            if (b.y() >= layers.size()) return false;
            char code = layers.get(b.y()).charAt(b.z() * local.width() + b.x());
            if (code == '.' || code == 'L') return false;
            count++;
        }
        int expected = 0;
        for (var layer : layers) for (int i = 0; i < layer.length(); i++) {
            if (layer.charAt(i) != '.' && layer.charAt(i) != 'L') expected++;
        }
        return count == expected;
    }

    /** Generate a locally achievable timber edition before the first survival order. */
    static Blueprint timber(Blueprint plan) {
        return timber(plan, java.util.Set.of());
    }

    /** A confirmed pane or course in the saved world stays part of the exact receipt. */
    static Blueprint timber(Blueprint plan, java.util.Set<Block> paid) {
        if (!plan.raised() || plan.imported()) return plan;
        var layout = new BuildLayout(plan, false);
        var local = layout.local();
        var stone = masonry(local);
        if (stone.isEmpty()) return plan;
        String wood = local.door().item().replace("_door","");
        String trim = local.blocks().stream().map(Block::item)
                .filter(id -> id.endsWith("_planks") && !id.equals(wood + "_planks"))
                .map(id -> id.replace("_planks","")).findFirst().orElse(wood);
        var substitute = new HashMap<Block,String>();
        for (var b : local.blocks()) if (StudioMasonry.material(b.item()) && !paid.contains(layout.world(b))) {
            String suffix = b.item().endsWith("_stairs") ? "_stairs" : b.item().endsWith("_slab") ? "_slab" : "_planks";
            substitute.put(b,(b.role() == Role.WALL ? wood : trim) + suffix);
        }
        for (var b : local.blocks()) if (b.role() == Role.WINDOW && b.item().equals("glass_pane")
                && !paid.contains(layout.world(b)))
            substitute.put(b, wood + "_fence");
        return layout.stonework(substitute);
    }

    static List<String> allStyles() {
        return java.util.stream.Stream.concat(HouseStyle.STYLES.stream(), STYLES.stream()).toList();
    }
}
