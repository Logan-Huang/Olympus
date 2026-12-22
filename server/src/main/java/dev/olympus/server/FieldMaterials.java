package dev.olympus.server;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Exact inputs that can be brought back from an exposed bank or outcrop. */
final class FieldMaterials {
    private FieldMaterials() {}

    static final Set<String> CLAYS = Set.of("terracotta", "orange_terracotta", "yellow_terracotta",
            "white_terracotta", "light_gray_terracotta", "brown_terracotta", "red_terracotta");
    static final Set<String> ROCK = Set.of("andesite", "diorite", "granite", "calcite", "tuff",
            "dripstone_block", "sandstone", "red_sandstone");
    static final Set<String> BANK = Set.of("clay_ball", "sand", "red_sand");
    static final Set<String> GLAZED = StudioPalette.DYES.stream().map(dye -> dye + "_glazed_terracotta")
            .collect(Collectors.toUnmodifiableSet());

    static boolean source(String item) { return CLAYS.contains(item) || ROCK.contains(item) || BANK.contains(item); }
    static String substitute(String item) {
        return switch (item) {
            case "terracotta" -> "clay_ball";
            case "sandstone" -> "sand";
            case "red_sandstone" -> "red_sand";
            default -> "";
        };
    }
    static String input(String output) {
        if (output.equals("terracotta")) return "clay";
        if (output.equals("brick")) return "clay_ball";
        if (output.equals("smooth_quartz")) return "quartz_block";
        return GLAZED.contains(output) ? output.replace("_glazed_", "_") : null;
    }
    static Set<String> sources(String... basic) {
        return Stream.of(Set.of(basic), CLAYS, ROCK, BANK, StudioHarvest.SOURCES)
                .flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());
    }
    static Set<String> furnace() {
        return Stream.concat(Stream.of("stone", "glass", "charcoal", "brick", "terracotta", "smooth_quartz"), GLAZED.stream())
                .collect(Collectors.toUnmodifiableSet());
    }
}
