package dev.olympus.server;

/** Provenance of a visible, unopened single chest. Generating the loot requires a normal open. */
enum StructureLoot {
    VILLAGE("village"),
    RUINED_PORTAL("ruined portal"),
    DESERT_PYRAMID("desert pyramid"),
    BURIED_TREASURE("buried treasure");

    final String label;
    StructureLoot(String label) { this.label = label; }

    static StructureLoot table(String namespace, String path) {
        if (!"minecraft".equals(namespace)) return null;
        return switch (path) {
            case "chests/ruined_portal" -> RUINED_PORTAL;
            case "chests/desert_pyramid" -> DESERT_PYRAMID;
            case "chests/buried_treasure" -> BURIED_TREASURE;
            case "chests/village/village_armorer", "chests/village/village_butcher",
                    "chests/village/village_cartographer", "chests/village/village_desert_house",
                    "chests/village/village_fisher", "chests/village/village_fletcher",
                    "chests/village/village_mason", "chests/village/village_plains_house",
                    "chests/village/village_savanna_house", "chests/village/village_shepherd",
                    "chests/village/village_snowy_house", "chests/village/village_taiga_house",
                    "chests/village/village_tannery", "chests/village/village_temple",
                    "chests/village/village_toolsmith", "chests/village/village_weaponsmith" -> VILLAGE;
            default -> null;
        };
    }
}
