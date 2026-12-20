package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Three connected bays under one roof. The central hall projects two blocks beyond the two verandas. */
final class ForestLodge {
    static final int WIDTH = 15;
    static final int DEPTH = 9;
    private static final int MID = WIDTH / 2;

    private ForestLodge() {}

    static boolean dimensions(int w, int d) {
        return w == WIDTH && d == DEPTH || w == DEPTH && d == WIDTH;
    }

    static List<Block> generate(String wood) {
        var plan = new ArrayList<Block>();
        String accent = wood.equals("oak") || wood.equals("birch") ? "spruce" : "oak";
        String plank = wood + "_planks";
        String timber = wood + switch (wood) {
            case "crimson", "warped" -> "_stem";
            case "bamboo" -> "_block";
            default -> "_log";
        };
        for (int x = 0; x < WIDTH; ++x) {
            int edge = Math.min(x, WIDTH - 1 - x);
            int front = edge < 5 ? 2 : 0;
            for (int z = 0; z < DEPTH; ++z) {
                boolean back = z == DEPTH - 1;
                boolean flank = edge == 0 && z >= front || edge == 5 && z <= 2;
                boolean veranda = z == 0 && edge < 5;
                boolean beam = (edge == 0 || edge == 5) && (z == front || back || z == 5 || z == 0)
                        || edge == 6 && z == 0 || edge == 4 && (z == front || back);
                if (z == 0 && x == MID) {
                    plan.add(new Block(x, 0, z, wood + "_door", Role.DOOR));
                } else if (beam) {
                    for (int y = 0; y < 2; y++) plan.add(new Block(x, y, z, timber, Role.POST));
                } else if (z == front || back || flank) {
                    boolean opening = flank ? z % 3 != 2 : edge == 1 || edge == 3 || edge == 6;
                    plan.add(new Block(x, 0, z, plank, Role.WALL));
                    plan.add(new Block(x, 1, z, opening ? wood + "_fence" : accent + "_planks",
                            opening ? Role.WINDOW : Role.TRIM));
                } else if (veranda) {
                    if (edge == 1 || edge == 4) {
                        plan.add(new Block(x, 0, z, timber, Role.POST));
                        plan.add(new Block(x, 1, z, "torch", Role.LIGHT));
                    } else {
                        plan.add(new Block(x, 0, z, wood + "_fence", Role.RAILING));
                    }
                } else if (x == MID && z == 6) {
                    plan.add(new Block(x, 0, z, "torch", Role.LIGHT));
                }
                boolean cornice = z == 0 || back || edge == 0 || z == front;
                boolean tie = beam && (z == 0 || edge == 0 && z == 5);
                plan.add(new Block(x, 2, z, tie ? timber : cornice ? accent + "_planks" : plank,
                        tie ? Role.POST : cornice ? Role.TRIM : Role.ROOF));

                // The valley, then the raised center, give the roofers two real steps up.
                // The paired doorposts carry through the gable beside the clerestory.
                if (edge == 4) plan.add(new Block(x, 3, z, accent + "_planks", Role.TRIM));
                int rise = edge >= 5 ? 2 : 0;
                for (int tier = 1; tier <= rise; ++tier) {
                    boolean frame = (z == 0 || back) && edge == 6;
                    boolean grille = x == MID && tier == 2 && (z == 0 || back)
                            || edge == 5 && tier == 1 && (z == 2 || z == 6);
                    String material = frame ? timber : grille ? wood + "_fence" : z == 0 || back ? accent + "_planks" : plank;
                    var role = frame ? Role.POST : grille ? Role.WINDOW : Role.TRIM;
                    plan.add(new Block(x, 2 + tier, z, material, role));
                }
                // Keep both outside eaves open for descent.
                int height = switch (edge) {
                    case 1, 3, 5 -> 1;
                    case 2 -> z < 6 ? 2 : 1;
                    case 6 -> 2;
                    case 7 -> 3;
                    default -> 0;
                };
                for (int layer = 1; layer <= height; ++layer) {
                    boolean cap = edge == 2 || edge == 3 || edge == 7;
                    boolean peak = (z == 0 || back) && layer < height;
                    String item = layer == height ? wood + (cap ? "_slab" : "_stairs")
                            : peak && (x == MID ? layer == 2 : layer == 1) ? timber : peak ? accent + "_planks" : plank;
                    boolean finial = layer == height && (z == 0 || back) && x == MID;
                    if (finial) item = wood + "_fence";
                    boolean crest = edge == 2 && z == 0 && layer == height;
                    if (crest) item = timber;
                    var role = finial ? Role.RAILING : item.equals(timber) ? Role.POST : peak ? Role.TRIM : Role.ROOF;
                    plan.add(new Block(x, 2 + rise + layer, z, item, role));
                    if (crest) plan.add(new Block(x, 5, z, wood + "_fence", Role.RAILING));
                }
            }
        }
        return List.copyOf(plan);
    }

    // Reconstruct the approved geometry. A Studio roof can also have paid stone stairs and slabs.
    static void check(int width, int depth, List<Block> blocks, Block door) {
        int turns = door.z() == 0 ? 0 : door.x() == width - 1 ? 1 : door.z() == depth - 1 ? 2 : 3;
        if (width != (turns % 2 == 0 ? WIDTH : DEPTH)) throw invalid();
        record Cell(int x, int y, int z) {}
        var actual = new HashMap<Cell, Block>();
        int feet = 0;
        for (var b : blocks) {
            if (b.y() == -1) {
                if (b.role() != Role.FOUNDATION || !HouseEnvelope.family(b.item(), "_planks")
                        || ++feet > HouseEnvelope.MAX_FILLS) throw invalid();
            } else actual.put(new Cell(b.x(), b.y(), b.z()), b);
        }
        for (var pattern : Patterns.ALL) {
            int count = 0;
            for (var b : pattern) {
            int x = b.x(), z = b.z();
            for (int t = 0; t < turns; t++) {
                int prior = x;
                x = (t % 2 == 0 ? DEPTH : WIDTH) - 1 - z;
                z = prior;
            }
            var found = actual.get(new Cell(x, b.y(), z));
            if (found == null && b.role() == Role.LIGHT) continue;
            if (found == null || found.role() != b.role()) { count = -1; break; }
            boolean correct = StudioMasonry.preferred(b.item()) || pattern != Patterns.LODGE && StudioMasonry.roofCut(b)
                    ? StudioMasonry.compatible(b.item(), found.item())
                    : switch (b.role()) {
                case POST -> HouseEnvelope.log(found.item());
                case WINDOW -> FramePalette.window(found.item());
                case LIGHT -> found.item().equals("torch");
                case ROOF -> (HouseEnvelope.family(found.item(), b.item().substring(b.item().lastIndexOf('_')))
                        || pattern != Patterns.LODGE && GalleryRoof.traditional(found.item())
                        && b.item().endsWith(found.item().endsWith("_stairs") ? "_stairs" : "_slab"));
                default -> HouseEnvelope.family(found.item(), b.item().substring(b.item().lastIndexOf('_')));
            };
            if (!correct) { count = -1; break; }
            count++;
            }
            if (count == actual.size()) return;
        }
        throw invalid();
    }

    private static final class Patterns {
        static final List<Block> LODGE = generate("spruce");
        static final List<List<Block>> ALL = java.util.stream.Stream.concat(java.util.stream.Stream.of(LODGE),
                StudioHouses.patterns(WIDTH).stream()).toList();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid lodge geometry or material");
    }
}
