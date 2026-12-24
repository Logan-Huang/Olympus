package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/**
 * The owner's Studio exports in the private blueprint library. The desktop saves each
 * "Build in survival" design as Studio-&lt;name&gt;.schem, so the newest such file is the
 * owner's most recent design. Only names the library itself accepts are returned.
 */
final class StudioDesigns {
    static final int MAX_FILES = 512;

    private StudioDesigns() {}

    private static final String[] PLACES = {"Fernbank", "Oakmere", "Willowbrook", "Windward",
            "Foxglove", "Highstone", "Copperhill", "Whitewater", "Briarwood", "Northwind",
            "Alderwick", "Juniper", "Cloudrest", "Silverleaf", "Hearthwood", "Frostpine"};
    private static final String[] HOMES = {"House", "Retreat", "Haven", "Homestead",
            "Lodge", "Hall", "Cottage", "Manor"};

    /** The owner-facing name. "Studio-Emberridge-Cottage.schem" reads "Emberridge Cottage" in Projects. */
    static String title(String file) {
        // One section of a large base: "Castle.schem#3 North tower".
        int part = file.indexOf('#');
        if (part > 0) {
            int space = file.indexOf(' ', part);
            return (space < 0 ? "Section" : file.substring(space + 1)) + " of " + title(file.substring(0, part));
        }
        // Old drawings have only a storage key. Give that key a stable title even
        // when the only surviving record is a stopped order in the archive.
        if (AstraHouse.authored(file) || file.matches("Studio-Astra-House(?:-[0-9]+)?\\.schem")) {
            int seed = file.hashCode();
            return PLACES[seed & 15] + " " + HOMES[(seed >>> 7) & 7];
        }
        String base = file.replaceFirst("\\.(?:schem|litematic|nbt|json)$", "");
        if (base.startsWith("Studio-Astra-")) base = "Studio-" + base.substring("Studio-Astra-".length());
        if (base.startsWith("Studio-")) base = base.substring(7).replace('-', ' ').strip();
        return base.isEmpty() ? file : base;
    }

    static String newest(Path config) {
        var folder = config.resolve("olympus-blueprints");
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return null;
        String best = null;
        FileTime latest = null;
        try (var files = Files.list(folder)) {
            for (var file : (Iterable<Path>) files.limit(MAX_FILES)::iterator) {
                String name = file.getFileName().toString();
                if (!name.startsWith("Studio-") || !name.endsWith(".schem") || !BlueprintLibrary.valid(name)
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                var modified = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS);
                if (latest == null || modified.compareTo(latest) > 0 || modified.equals(latest) && name.compareTo(best) > 0) {
                    latest = modified;
                    best = name;
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
        return best;
    }

}
