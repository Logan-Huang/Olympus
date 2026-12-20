package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A projecting hall flanked by covered galleries. Keep both end posts clear for lawful roof access. */
final class BayHouse {
    static final int WIDTH = 11;
    static final int DEPTH = 7;
    private static final int MID = WIDTH / 2;

    private BayHouse() {}

    static boolean dimensions(int w, int d) {
        return w == WIDTH && d == DEPTH || w == DEPTH && d == WIDTH;
    }

    static List<Block> generate(String style, String wood) {
        String accent = switch (wood) {
            case "birch", "oak", "cherry", "pale_oak", "bamboo", "poplar" -> "spruce";
            default -> "oak";
        };
        String timber = wood + switch (wood) {
            case "crimson", "warped" -> "_stem";
            case "bamboo" -> "_block";
            default -> "_log";
        };
        String panel = wood + "_planks", trim = accent + "_planks", grille = wood + "_fence";
        var out = new ArrayList<Block>();
        for (int x = 0; x < WIDTH; x++) {
            int edge = Math.min(x, WIDTH - 1 - x);
            boolean gallery = edge < 3;
            int setback = switch (style) {
                case "fantasy" -> x < MID ? 3 : 1;
                case "nordic", "modern" -> x < MID ? 1 : 2;
                default -> 2;
            };
            int front = gallery ? setback : 0;
            for (int z = 0; z < DEPTH; z++) {
                boolean rear = z == DEPTH - 1;
                // Carry the eave out over the rear bay. An inset return at z=3 closes
                // the room while the outer posts retain the full working platform.
                boolean pillar = edge == 0 && (z == 0 || z == front || z == 3 || rear)
                        || edge == 1 && z == 3 && z != front
                        || edge == 3 && (z == 0 || z == setback || rear)
                        || edge == 4 && z == 0 && style.equals("gothic");
                boolean facade = z == front || rear || edge == 0 && z > front && z < 3
                        || edge == 1 && z > 3 || edge == 3 && z < setback;
                if (flue(x, z)) {
                    // One full-height rear stack. It is timber framing until the builder has enough
                    // spare masonry for the whole run. Keep the same occupied cells in both palettes.
                    for (int y = 0; y <= 5; ++y) out.add(new Block(x, y, z, y == 5 ? panel : trim, Role.TRIM));
                    continue;
                }
                if (x == MID && z == 0) {
                    out.add(new Block(x, 0, z, wood + "_door", Role.DOOR));
                } else if (pillar) {
                    for (int y = 0; y < 2; ++y) out.add(new Block(x, y, z, timber, Role.POST));
                } else if (facade) {
                    boolean window = x != MID && (edge != 3 || z == 1);
                    out.add(new Block(x, 0, z, panel, Role.WALL));
                    out.add(new Block(x, 1, z, window ? grille : trim, window ? Role.WINDOW : Role.TRIM));
                } else if (z == 0 && gallery) {
                    if (edge == 1) {
                        out.add(new Block(x, 0, z, timber, Role.POST));
                        out.add(new Block(x, 1, z, "torch", Role.LIGHT));
                    } else out.add(new Block(x, 0, z, grille, Role.RAILING));
                } else if (x == MID && z == 4) {
                    out.add(new Block(x, 0, z, "torch", Role.LIGHT));
                }

                boolean beam = pillar && (z == 0 || rear);
                boolean cornice = z == 0 || rear || edge == 0 || z == front;
                out.add(new Block(x, 2, z, beam ? timber : cornice ? trim : panel,
                        beam ? Role.POST : cornice ? Role.TRIM : Role.ROOF));

                // The next column is still a flat work platform. Cap each pile last. At most
                // three blocks can be reached from it using an ordinary jump and a top-face click.
                int rise = pitch(style, edge, z);
                for (int tier = 1; tier <= rise; tier++) {
                    boolean end = z == 0 || rear;
                    boolean ridge = edge == MID;
                    boolean spire = (style.equals("nordic") || style.equals("gothic")) && end && ridge;
                    boolean raised = style.equals("japanese") && end && edge < 3;
                    // Alternate half and full rises along the eaves. A stair must never
                    // flank a lower ridge slab or the crown reads as two open rails.
                    boolean slab = ridge || edge == 1 || raised || style.equals("modern")
                            || style.equals("greek") && !end
                            || edge == 3 && rise == 2 || style.equals("nordic") && edge == 2;
                    String item = (edge <= 2 || end ? accent : wood) + (slab ? "_slab" : "_stairs");
                    Role role = Role.ROOF;
                    if (tier < rise) {
                        boolean upright = end && (ridge || edge == 3) && !style.equals("modern");
                        item = upright ? timber : end ? trim : panel;
                        role = upright ? Role.POST : end ? Role.TRIM : Role.ROOF;
                    } else if (spire) {
                        item = grille;
                        role = Role.RAILING;
                    }
                    out.add(new Block(x, 2 + tier, z, item, role));
                }
            }
        }
        return List.copyOf(out);
    }

    private static boolean flue(int x, int z) {
        return x == 1 && z == DEPTH - 1;
    }

    static boolean masonry(String id) {
        return id.equals("cobblestone") || id.equals("cobbled_deepslate");
    }

    /** Spend a builder's own surplus on whole architectural runs. Leave eight blocks for a furnace. */
    static Map<Block, String> stone(Blueprint local, List<Integer> columns, List<CraftPlan.Stack> stock) {
        if (local.width() != WIDTH || local.depth() != DEPTH || !local.house()) return Map.of();
        var available = new java.util.TreeMap<String, Integer>();
        for (var slot : stock) if (masonry(slot.id())) available.merge(slot.id(), slot.count(), Integer::sum);
        if (available.isEmpty()) return Map.of();
        var assigned = local.blocks().stream().filter(b -> b.y() >= 0 && columns.contains(b.x())).toList();
        var shaft = assigned.stream().filter(b -> flue(b.x(), b.z())).toList();
        var sills = assigned.stream().filter(b -> b.role() == Role.WALL && b.y() == 0).toList();
        var face = sills.stream().filter(b -> b.z() < 3).toList();
        var result = new HashMap<Block, String>();
        for (var run : List.of(shaft, sills, face)) {
            if (run.isEmpty() || run.stream().anyMatch(result::containsKey)) continue;
            var material = available.entrySet().stream().filter(e -> e.getValue() >= run.size() + 8)
                    // Leave darker stone for the pitch when the sill can be made in lighter cobble.
                    .max(java.util.Comparator.comparing(e -> e.getKey().equals("cobblestone")))
                    .map(Map.Entry::getKey).orElse(null);
            if (material == null) continue;
            for (var block : run) result.put(block, material);
            available.merge(material, -run.size(), Integer::sum);
        }
        return Map.copyOf(result);
    }

    private static int pitch(String style, int edge, int z) {
        if (edge == 0) return 0;
        int end = Math.min(z, DEPTH - 1 - z);
        return switch (style) {
            case "medieval", "gothic" -> (edge + 1) / 2;
            case "nordic" -> Math.max(1, edge - 2);
            case "rustic" -> end == 0 ? (edge == MID ? 2 : 1) : (edge + 1) / 2;
            case "japanese" -> edge < 3 ? (end == 0 ? 2 : 1) : edge == MID ? 3 : 2;
            case "modern" -> edge == 3 || edge >= 4 && end == 0 ? 2 : 1;
            case "greek" -> end == 0 ? Math.max(1, edge - 2) : 1;
            case "fantasy" -> edge == MID ? 3 : edge == 4 || edge == 3 && z < 5 ? 2 : 1;
            default -> throw new IllegalArgumentException("Unknown gallery roof");
        };
    }

    private record Cell(int x, int y, int z) {}

    /** The journal stores exact cells, not the style. Recognize one complete legal variant after rotation. */
    static void check(int width, int depth, List<Block> blocks, Block door) {
        int turns = door.z() == 0 ? 0 : door.x() == width - 1 ? 1 : door.z() == depth - 1 ? 2 : 3;
        boolean compact = width == 7 && depth == 7;
        int span = compact ? 7 : WIDTH;
        if (width != (turns % 2 == 0 ? span : DEPTH)) throw invalid();
        var actual = new HashMap<Cell, Block>();
        int feet = 0;
        for (var b : blocks) {
            if (b.y() == -1) {
                if (b.role() != Role.FOUNDATION || !HouseEnvelope.family(b.item(), "_planks")
                        || ++feet > HouseEnvelope.MAX_FILLS) throw invalid();
                continue;
            }
            int x = b.x(), z = b.z();
            for (int t = turns; t > 0; --t) {
                int prev = x;
                x = z;
                z = (t % 2 == 1 ? DEPTH : span) - 1 - prev;
            }
            actual.put(new Cell(x, b.y(), z), b);
        }
        for (var plan : compact ? Patterns.SMALL : Patterns.WIDE) {
            int count = 0;
            boolean studio = plan.stream().anyMatch(b -> StudioMasonry.preferred(b.item()));
            for (var b : plan) {
                var found = actual.get(new Cell(b.x(), b.y(), b.z()));
                if (found == null && b.role() == Role.LIGHT) continue;
                if (found == null || found.role() != b.role() || !compatible(found.item(), b, studio)
                        || compact && !studio && (masonry(found.item()) || GalleryRoof.tile(found.item()))) {
                    count = -1;
                    break;
                }
                count++;
            }
            if (count == actual.size()) return;
        }
        throw invalid();
    }

    private static final class Patterns {
        static final List<List<Block>> COMPACT = HouseStyle.STYLES.stream()
                .filter(s -> Cottage.supported(s, 7, 7) && HouseStyle.accepts(s, 7, 7, "birch", 0))
                .map(s -> Cottage.generate(s, 7, "birch")).toList();
        static final List<List<Block>> PLANS = HouseStyle.STYLES.stream()
                .filter(s -> !s.equals("lodge") && !s.equals("watchtower"))
                .flatMap(s -> {
                    var original = generate(s, "birch");
                    var raised = HighHall.raise(WIDTH, DEPTH, original);
                    var previous = spires(s) ? java.util.stream.Stream.of(original, raised, HighHall.crown(raised))
                            : java.util.stream.Stream.of(original, raised);
                    return Cottage.supported(s, WIDTH, DEPTH)
                            ? java.util.stream.Stream.concat(previous, java.util.stream.Stream.of(
                                    Cottage.firstEdition(s, WIDTH, "birch"), Cottage.generate(s, WIDTH, "birch")))
                            : previous;
                }).toList();
        static final List<List<Block>> SMALL = java.util.stream.Stream.concat(COMPACT.stream(),
                StudioHouses.patterns(7).stream()).toList();
        static final List<List<Block>> WIDE = java.util.stream.Stream.concat(PLANS.stream(),
                StudioHouses.patterns(11).stream()).toList();
    }

    static boolean spires(String style) { return style.equals("nordic") || style.equals("gothic"); }

    private static boolean compatible(String item, Block b, boolean studio) {
        if (StudioMasonry.preferred(b.item()) || studio && StudioMasonry.roofCut(b))
            return StudioMasonry.compatible(b.item(), item);
        if (masonry(item)) return flue(b.x(), b.z()) || b.role() == Role.WALL && b.y() == 0;
        if (GalleryRoof.traditional(item)) return b.role() == Role.ROOF && b.y() > 2
                && b.item().endsWith(item.endsWith("_stairs") ? "_stairs" : "_slab");
        return switch (b.role()) {
            case POST -> HouseEnvelope.log(item);
            case WINDOW -> FramePalette.window(item);
            case LIGHT -> item.equals("torch");
            default -> HouseEnvelope.family(item, b.item().substring(b.item().lastIndexOf('_')));
        };
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid gallery geometry or material");
    }
}
