package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Interior.Kind;

import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** Compute one paid recipe at a time. The next choice uses the inventory after actual menu clicks. */
final class FurnitureStock {
    record Batch(String recipe, int times) {}

    private FurnitureStock() {}

    /** Keep all slot indices. The kitchen can use any stock, but a named board or shelf cannot. */
    static List<Stack> inputs(Kind kind, List<Stack> inventory, String wood) {
        if (wood == null) return inventory;
        if (kind == Kind.BED) return inventory.stream().map(s ->
                s.id().endsWith("_bed") && !s.id().equals("white_bed")
                || s.id().endsWith("_wool") && !s.id().equals("white_wool") ? Stack.EMPTY : s).toList();
        if (kind != Kind.SHELF && kind != Kind.FLOOR) return inventory;
        return inventory.stream().map(s -> StudioTimber.accepts(s.id(), wood)
                || s.id().equals(wood + "_slab") || s.id().equals("crafting_table") ? s : Stack.EMPTY).toList();
    }

    static boolean needsLight(ProjectJournal.Entry home) {
        return tallHome(home) && home.cells().stream().noneMatch(b -> b.role() == Blueprint.Role.LIGHT);
    }

    static boolean nightstand(ProjectJournal.Entry home) {
        return home.width() == 7 && home.depth() == 7 && tallHome(home);
    }

    static boolean tallHome(ProjectJournal.Entry home) {
        if (!home.state().equals("built") || home.verified().size() != home.cells().size()
                || !(home.width() == 7 && home.depth() == 7 || BayHouse.dimensions(home.width(), home.depth())
                || ForestLodge.dimensions(home.width(), home.depth()))) return false;
        return StudioHouses.allStyles().stream().filter(s -> !s.equals("lodge") && !s.equals("watchtower"))
                .anyMatch(s -> home.name().equals(Character.toUpperCase(s.charAt(0)) + s.substring(1) + " house"))
                && Blueprint.receipt(home.width(), home.depth(), home.cells()).raised();
    }

    static boolean matches(Kind kind, String item) {
        return switch (kind) {
            case LIGHT -> item.equals("torch");
            case STOVE -> item.equals("furnace");
            case BED -> item.endsWith("_bed") && CraftPlan.recipes().contains(item);
            case CHEST -> item.equals("chest");
            case PANTRY -> item.equals("barrel");
            case FLOOR -> HouseEnvelope.family(item, "_planks");
            case BENCH -> item.equals("crafting_table");
            case SHELF -> HouseEnvelope.family(item, "_slab");
            case BOOKCASE -> item.equals("bookshelf");
        };
    }

    static int count(List<Stack> stock, Kind kind) {
        int available = stock.stream().filter(s -> matches(kind, s.id())).mapToInt(Stack::count).sum();
        return kind == Kind.BENCH ? Math.max(0, available - 1) : available;
    }

    private static int count(List<Stack> stock, String item) {
        return stock.stream().filter(s -> s.id().equals(item)).mapToInt(Stack::count).sum();
    }

    /** Accept options from known stock and quote raw materials only for the missing remainder. */
    static Map<String,Integer> needs(List<Kind> missing, Map<String,Integer> held, String wood) {
        var needs = new HashMap<String,Integer>();
        int boards = 0, slabs = 0, shelves = 0;
        boolean table = false;
        for (var kind : missing) {
            switch (kind) {
                case LIGHT -> { continue; }
                case STOVE -> {
                    needs.put("furnace", 1);
                    int stone = 8 - held.getOrDefault("cobblestone", 0) - held.getOrDefault("cobbled_deepslate", 0)
                            - held.getOrDefault("blackstone", 0);
                    if (stone > 0) needs.put("cobblestone", stone);
                }
                case BENCH -> {
                    needs.put("crafting_table", 1);
                    boards += 4;
                }
                case CHEST -> {
                    needs.put("chest", 1);
                    boards += 8;
                }
                case PANTRY -> {
                    needs.merge("barrel", 1, Integer::sum);
                    boards += 6;
                    slabs += 2;
                }
                case FLOOR -> boards++;
                case SHELF -> shelves++;
                case BED -> {
                    needs.put("white_bed", 1);
                    boards += 3;
                    int wool = 3 - held.getOrDefault("white_wool", 0);
                    int string = wool * 4 - held.getOrDefault("string", 0);
                    if (string > 0) {
                        needs.put("white_wool", Math.ceilDiv(string, 4));
                        needs.put("string", string);
                    }
                }
                case BOOKCASE -> {
                    needs.put("bookshelf", 1);
                    boards += 6;
                    int books = 3 - held.getOrDefault("book", 0);
                    int leather = books - held.getOrDefault("leather", 0);
                    int paper = books * 3 - held.getOrDefault("paper", 0);
                    int cane = Math.ceilDiv(paper, 3) * 3 - held.getOrDefault("sugar_cane", 0);
                    if (books > 0) needs.put("book", books);
                    if (leather > 0) needs.put("leather", leather);
                    if (cane > 0) {
                        needs.put("paper", paper);
                        needs.put("sugar_cane", cane);
                    }
                }
            }
            if (kind != Kind.FLOOR) table = true;
        }
        if (table && held.getOrDefault("crafting_table", 0) == 0) {
            needs.merge("crafting_table", 1, Integer::sum);
            boards += 4;
        }
        int spare = held.entrySet().stream().filter(e -> HouseEnvelope.family(e.getKey(), "_slab"))
                .mapToInt(Map.Entry::getValue).sum();
        int shelfCuts = Math.max(0, shelves - held.getOrDefault(wood + "_slab", 0));
        int cuts = Math.max(shelfCuts, shelves + slabs - spare);
        if (cuts > 0) {
            needs.put(wood + "_slab", cuts);
            boards += Math.ceilDiv(cuts, 6) * 3;
        }
        boards -= held.getOrDefault(wood + "_planks", 0) + held.getOrDefault(StudioTimber.log(wood), 0) * 4;
        if (boards > 0) {
            needs.put(StudioTimber.log(wood), Math.ceilDiv(boards, 4));
            needs.put(wood + "_planks", boards);
        }
        return Map.copyOf(needs);
    }

    static Batch next(Kind kind, List<Stack> stock, boolean bench) {
        int boards = stock.stream().filter(s -> HouseEnvelope.family(s.id(), "_planks")).mapToInt(Stack::count).sum();
        int mill = stock.stream().mapToInt(s -> {
            var wood = CraftPlan.logFamily(s.id());
            return wood == null ? 0 : s.count() * (wood.equals("bamboo") ? 2 : 4);
        }).sum();
        int wool = 0;
        if (kind == Kind.FLOOR) return mill > 0 ? new Batch("planks", 1) : null;
        if (kind == Kind.BOOKCASE && count(stock, "book") < 3) {
            int books = 3 - count(stock, "book");
            int paper = 3 * books - count(stock, "paper");
            if (count(stock, "leather") < books || count(stock, "sugar_cane") < Math.ceilDiv(paper, 3) * 3) return null;
            if (paper > 0 && !bench && boards + mill < 4) return null;
            if (paper > 0 && !bench && boards < 4) return new Batch("planks", 1);
            return paper > 0 ? new Batch("paper", Math.ceilDiv(paper, 3)) : new Batch("book", books);
        }
        boolean cutSlabs = kind == Kind.PANTRY && count(stock, Kind.SHELF) < 2;
        int need = switch (kind) {
            case LIGHT -> count(stock, "stick") > 0 ? 0 : 2;
            case STOVE -> 0;
            case BED, SHELF -> 3;
            case BENCH -> count(stock, "crafting_table") > 0 ? 4 : 8;
            case FLOOR -> throw new IllegalStateException();
            case CHEST -> 8;
            case PANTRY -> cutSlabs ? 9 : 6;
            case BOOKCASE -> 6;
        };
        if (kind == Kind.LIGHT) {
            if (count(stock, "coal") + count(stock, "charcoal") == 0) return null;
        } else if (kind != Kind.BENCH && !bench) need += 4;
        if (boards + mill < need) return null;
        if (kind == Kind.STOVE && CraftPlan.prepare("furnace", 1, 3, stock).isEmpty()) return null;
        if (kind == Kind.BED && stock.stream().noneMatch(s -> s.id().endsWith("_wool")
                && !s.id().contains(":") && count(stock, s.id()) >= 3)) {
            wool = 3 - count(stock, "white_wool");
            if (count(stock, "string") < wool * 4) return null;
        }
        if (boards < need) return new Batch("planks", 1);
        if (wool > 0) return new Batch("white_wool", wool);
        var recipe = switch (kind) {
            case LIGHT -> need == 0 ? "torch" : "sticks";
            case STOVE -> "furnace";
            case BED -> "bed";
            case CHEST -> "chest";
            case PANTRY -> cutSlabs ? "slab" : "barrel";
            case BENCH -> "crafting_table";
            case SHELF -> "slab";
            case BOOKCASE -> "bookshelf";
            case FLOOR -> throw new IllegalStateException();
        };
        if (CraftPlan.prepare(recipe, 1, 3, stock).isPresent()) return new Batch(recipe, 1);
        // Mixed timber can pay for a bed but cannot make one coherent stair or slab batch.
        return mill > 0 && (recipe.equals("slab") || recipe.equals("stairs")) ? new Batch("planks", 1) : null;
    }
}
