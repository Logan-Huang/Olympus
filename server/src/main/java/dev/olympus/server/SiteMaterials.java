package dev.olympus.server;

import java.util.List;
import java.util.Map;

/** One visible surface per column. A recipe in the catalog is not evidence of a local resource. */
record SiteMaterials(int columns, int sand, int redSand, int rock, int trees, String timber) {
    static SiteMaterials count(java.util.Collection<String> blocks) {
        int sand = 0, red = 0, rock = 0, trees = 0;
        var timber = new java.util.TreeMap<String, Integer>();
        for (var block : blocks) {
            switch (block) {
                case "sand" -> sand++;
                case "red_sand" -> red++;
                // Only ordinary stone is evidence for the cobblestone and furnace recipes.
                case "stone" -> rock++;
                default -> {
                    if (block.endsWith("_log") || block.endsWith("_leaves")) {
                        String wood = block.substring(0, block.lastIndexOf('_'));
                        if (CraftPlan.woods().contains(wood)) {
                            timber.merge(wood, 1, Integer::sum);
                            trees++;
                        }
                    }
                }
            }
        }
        return new SiteMaterials(blocks.size(), sand, red, rock, trees,
                timber.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null));
    }

    /** The same place for a crew that can bring enough of this wood. That one counts more than the leaves on the plot. */
    SiteMaterials with(String wood) { return wood == null ? this : new SiteMaterials(columns, sand, redSand, rock, trees, wood); }

    String masonry() {
        int source = Math.max(sand, redSand);
        if (source < 6 || source * 2 < columns || trees * 10 >= columns) return null;
        return sand >= redSand ? "sandstone" : "red_sandstone";
    }

    BlueprintLibrary.Selection commission(BlueprintLibrary.Selection preferred, List<String> woods) {
        if (preferred != null && (preferred.plan().imported() || preferred.decor() != null
                || preferred.roof() != null || preferred.lockedWood())) return preferred;
        if (masonry() != null) {
            var plan = SandHouse.plan("modern", masonry(), timber == null ? "oak" : timber, -1);
            return new BlueprintLibrary.Selection(SandHouse.name("modern", masonry()), plan, preferred != null && preferred.expansion());
        }
        if (preferred == null || timber == null) return StudioHouses.commission(preferred, woods);
        if (StudioMasonry.edition(preferred.name())) return StudioHouses.commission(preferred, List.of(timber));
        String style = preferred.name().split(" ")[0].toLowerCase(java.util.Locale.ROOT);
        var plan = preferred.plan();
        if (!HouseStyle.accepts(style, plan.width(), plan.depth(), timber, -1)) return preferred;
        return new BlueprintLibrary.Selection(preferred.name(),
                Blueprint.cottage(style, plan.width(), plan.depth(), timber, -1), preferred.expansion());
    }
}
