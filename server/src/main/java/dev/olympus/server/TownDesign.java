package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Preferences for new commissions only. The settlement journal remains the authority for finished work. */
final class TownDesign {
    // Select only families with both a small home and a gallery. Towers and lodges are separate commissions.
    private static final List<String> PROFILES = StudioHouses.allStyles().stream()
            .filter(style -> HouseStyle.accepts(style, 7, 7, "oak", -1)
                    && HouseStyle.accepts(style, 11, 7, "oak", -1))
            .toList();
    private static final List<String> FAMILIES = PROFILES.stream().filter(s -> s.equals(family(s))).toList();
    private static final Map<String, String> BY_TITLE = PROFILES.stream()
            .collect(Collectors.toUnmodifiableMap(TownDesign::title, style -> style));

    private TownDesign() {}

    static String preference(Path root) {
        try {
            return preference(WorldIdentity.open(root));
        } catch (IOException | IllegalArgumentException unavailable) {
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=town_style_unavailable reason=world_identity");
            return null;
        }
    }

    static String preference(UUID world) {
        return FAMILIES.get(Math.floorMod(world.hashCode(), FAMILIES.size()));
    }

    static BlueprintLibrary.Selection founding(String preference, int residents, int attempts) {
        if (preference == null || residents < 6) return Settlement.foundingHome(residents, attempts);
        int width = residents > 10 || attempts >= 2 ? 7 : 11;
        return house(preference, width, "oak", false);
    }

    record Order(BlueprintLibrary.Selection selection, boolean allowStyleVote) {}

    static Order next(Settlement town, boolean ownerExpansion, int missedPlots) {
        if (ownerExpansion) return new Order(town.next(), true);
        var themed = expansion(town, missedPlots);
        return themed == null ? new Order(town.next(missedPlots), true) : new Order(themed, false);
    }

    /** Mixed and unrecognized histories keep their existing queue. A failed survey cannot advance the sequence. */
    static BlueprintLibrary.Selection expansion(Settlement town, int missedPlots) {
        if (town.pending() < 1) throw new IllegalStateException("No pending houses");
        String latest = null;
        int previousWidth = 0;
        int homes = 0;
        for (var home : town.buildings()) {
            if (home.name().equals("Starter base")) continue;
            String style = BY_TITLE.get(home.name());
            if (style == null) return null;
            if (latest == null) {
                latest = style;
                previousWidth = Math.max(home.width(), home.depth());
            } else if (!family(latest).equals(family(style))) return null;
            homes++;
        }
        if (latest == null) return null;
        String style = family(latest);
        if (style.equals(latest) && StudioHouses.STYLES.contains(style + "west")) style += "west";
        int width = previousWidth <= 7 ? 11 : 7;
        if (homes % 3 == 0 && StudioHouses.accepts(style, 15, 9)) width = 15;
        if (missedPlots >= 2) width = 7;
        return house(style, width, Townscape.wood(town.completed()), true);
    }

    private static String family(String style) {
        return StudioHouses.STYLES.contains(style) && style.endsWith("west")
                ? style.substring(0, style.length() - 4) : style;
    }

    private static String title(String style) {
        return Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
    }

    private static BlueprintLibrary.Selection house(String style, int width, String wood, boolean expansion) {
        var plan = Blueprint.cottage(style, width, width == 15 ? 9 : 7, wood, -1);
        return new BlueprintLibrary.Selection(title(style), plan, expansion);
    }
}
