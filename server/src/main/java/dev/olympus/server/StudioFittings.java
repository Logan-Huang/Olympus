package dev.olympus.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The same Kit pass as the Studio export. All offsets are relative to the door
 * looking in. Only these shipped positions can request finishing work. */
final class StudioFittings {
    enum Job { FLOOR, CHEST, FURNACE, CRAFTING_TABLE, BARREL, BED, BOOKSHELF, SHELF,
        FLOWER, HEDGE, PATH, BASE, BRACE, HOOD, BOX }
    record Part(Job job, int across, int height, int row) {
        String group() {
            return switch (job) {
                case FLOOR -> "floor";
                case PATH, HEDGE, FLOWER -> "garden";
                case BASE, BRACE, HOOD, BOX -> "trim";
                default -> "furniture";
            };
        }
    }
    record Targets(int floor, int furniture, int garden, int trim) {}
    private record Key(String name, int width) {}
    private static final Map<Key,List<Part>> PLANS = load();
    private StudioFittings() {}

    private static Map<Key,List<Part>> load() {
        var plans = new HashMap<Key,List<Part>>();
        try (var file = StudioFittings.class.getResourceAsStream("/olympus-fittings.txt")) {
            if (file == null) throw new IllegalStateException("Missing Studio fittings");
            for (String line : new String(file.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                var fields = line.split(" ");
                String style = fields[0];
                int width = Integer.parseInt(fields[1]), depth = width == 15 ? 9 : 7;
                if (!StudioHouses.accepts(style, width, depth)) throw new IllegalStateException("Invalid Studio home");
                var list = new ArrayList<Part>();
                var cells = new HashSet<String>();
                for (int i = 2; i < fields.length; i++) {
                    var data = fields[i].split(",");
                    int x = Integer.parseInt(data[1]), y = Integer.parseInt(data[2]), z = Integer.parseInt(data[3]);
                    var part = new Part(Job.valueOf(data[0].toUpperCase(Locale.ROOT)), x, y, z);
                    if (Math.abs(x) > width/2 || y < -1 || y > 3 || z < -3 || z > depth-2
                            || !cells.add(x+","+y+","+z)
                            || part.group().equals("trim") && (z != -1 || x == 0 && y < 2))
                        throw new IllegalStateException("Invalid Studio fitting");
                    list.add(part);
                }
                var key = new Key(Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house",width);
                if (plans.put(key,List.copyOf(list)) != null) throw new IllegalStateException("Duplicate Studio home");
            }
        } catch (IOException e) { throw new IllegalStateException("Cannot load Studio fittings", e); }
        if (plans.size() != 18) throw new IllegalStateException("Incomplete Studio fittings");
        return Map.copyOf(plans);
    }

    static List<Part> parts(String name, int width) {
        return PLANS.getOrDefault(new Key(name,width),List.of());
    }

    static Targets targets(String name, List<LiveSnapshot.Block> blocks) {
        if (!name.endsWith(" house") || blocks.isEmpty()) return null;
        var door = blocks.stream().filter(b -> b.role().equalsIgnoreCase("door")).findFirst().orElse(null);
        if (door == null) return null;
        int w = blocks.stream().mapToInt(LiveSnapshot.Block::x).max().orElse(0)+1;
        int d = blocks.stream().mapToInt(LiveSnapshot.Block::z).max().orElse(0)+1;
        boolean rotated = door.x() == 0 || door.x() == w-1;
        int width = rotated ? d : w;
        var parts = parts(name,width);
        if (parts.isEmpty()) return null;
        int boards=0, room=0, garden=0, trim=0;
        var supports=new HashSet<Integer>();
        for(var b:blocks) if (b.y()==-1) supports.add(b.x()*32+b.z());
        for(var p:parts) switch(p.group()) {
            case "floor" -> {
                int x = rotated ? (door.x()==0?p.row():w-1-p.row()) : door.x()+(door.z()==0?p.across():-p.across());
                int z = rotated ? door.z()+(door.x()==0?-p.across():p.across()) : (door.z()==0?p.row():d-1-p.row());
                if(!supports.contains(x*32+z))boards++;
            }
            case "garden" -> garden++;
            case "trim" -> trim++;
            default -> room++;
        }
        return new Targets(boards,room,garden,trim);
    }
}
