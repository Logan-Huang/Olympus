package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;
import dev.olympus.server.CraftPlan.Stack;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Set aside the fascia before spending boards on the ceiling. Always recheck live stock at placement. */
record HousePalette(Map<Block, String> boards) {
    static final HousePalette PLAIN = new HousePalette(Map.of());

    static HousePalette plan(Blueprint local, List<Integer> columns, List<Stack> inventory) {
        var stock = new TreeMap<String, Integer>();
        for (var stack : inventory) {
            if (stack.count() > 0 && HouseEnvelope.family(stack.id(), "_planks")) {
                stock.merge(stack.id(), stack.count(), Integer::sum);
            }
        }
        if (stock.size() < 2) return PLAIN;
        var panels = local.blocks().stream()
                .filter(b -> b.y() >= 0 && b.y() <= 2 && columns.contains(b.x()) && b.item().endsWith("_planks"))
                .sorted(Comparator.comparingInt((Block b) -> priority(local, b))
                        .thenComparingInt(Block::z).thenComparingInt(Block::x)).toList();
        if (panels.isEmpty()) return PLAIN;
        String preferred = panels.getFirst().item();
        long walls = panels.stream().filter(b -> b.role() == Role.WALL).count();
        String field = stock.getOrDefault(preferred, 0) >= Math.max(walls, 1) ? preferred : largest(stock, "");
        String trim = largest(stock, field);
        var plan = new HashMap<Block, String>();
        for (var cell : panels) {
            String id = cell.role() == Role.TRIM ? trim : field;
            if (stock.getOrDefault(id, 0) == 0) id = largest(stock, "");
            if (id == null) break;
            stock.merge(id, -1, Integer::sum);
            plan.put(cell, id);
        }
        return new HousePalette(Map.copyOf(plan));
    }

    private static String largest(Map<String, Integer> stock, String exclude) {
        return stock.entrySet().stream().filter(e -> e.getValue() > 0 && !e.getKey().equals(exclude))
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    /** Give short runs of contrasting timber to the entry and window lintels first. */
    private static int priority(Blueprint local, Block cell) {
        if (cell.role() == Role.WALL) return 0;
        if (cell.role() != Role.TRIM) return 4;
        if (cell.z() == 0) return 1;
        boolean window = local.blocks().stream().anyMatch(b -> b.x() == cell.x() && b.z() == cell.z()
                && b.role() == Role.WINDOW);
        return window ? 2 : 3;
    }

    Block target(Block cell) {
        String board = boards.get(cell);
        return board == null ? cell : new Block(cell.x(), cell.y(), cell.z(), board, cell.role());
    }
}
