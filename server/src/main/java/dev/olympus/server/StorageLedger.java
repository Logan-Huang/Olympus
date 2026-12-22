package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Only an open vanilla menu can supply counts. A remembered placement is a lead,
 * never permission to access a new chest at those coordinates. */
final class StorageLedger {
    static final int LIMIT = 128;
    record Chest(String dimension, int x, int y, int z, long observedAt, String kind, boolean crew,
                 boolean opened, boolean fresh, Map<String, Integer> items, Map<String, Integer> available,
                 Map<String, Integer> reserved) {}
    record Location(String dimension, int x, int y, int z) {
        static Location of(EntityPlayerMPFake p, BlockPos pos) {
            return new Location(p.level().dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
        }
    }
    record Entry(Location at, String kind, long placement, long revision, long observedAt,
                 boolean opened, Map<String, Integer> items, Map<String, Integer> credited, Map<String, Integer> reserved) {
        Entry {
            items = Map.copyOf(items);
            credited = Map.copyOf(credited);
            reserved = Map.copyOf(reserved);
            if (items.size() + reserved.size() > 27 || placement == 0 && !credited.isEmpty()
                    || !opened && (!items.isEmpty() || !reserved.isEmpty()))
                throw new IllegalArgumentException("Invalid storage receipt");
            for (var c : credited.entrySet()) {
                if (c.getValue() < 1 || c.getValue() > items.getOrDefault(c.getKey(), 0))
                    throw new IllegalArgumentException("Invalid contribution");
            }
        }
        boolean crew() { return placement != 0; }
    }

    private final LinkedHashMap<Location, Entry> boxes = new LinkedHashMap<>();
    private final Map<Location, WeakReference<StorageMark>> witnesses = new HashMap<>();
    // Stack totals do not reveal capacity: loose stacks and named items occupy
    // distinct slots. Keep this only for the current, witnessed menu revision.
    record Space(int empty, Map<String,Integer> room, boolean needsSort) {
        Space(int empty, Map<String,Integer> room) { this(empty, room, false); }
        static Space of(List<Stack> slots) {
            int empty = 0;
            var room = new HashMap<String,Integer>();
            for (var stack : slots) {
                if (stack.equals(Stack.EMPTY)) empty++;
                else if (!stack.id().contains(":") && stack.count() < 64)
                    room.merge(stack.id(), 64 - stack.count(), Integer::sum);
            }
            return new Space(empty, Map.copyOf(room));
        }
        // Only the stackable bulk materials on the household list use this estimate.
        int capacity(String item) { return empty * 64 + room.getOrDefault(item, 0); }
    }
    private final Map<Location, Space> spaces = new HashMap<>();
    Space space(Entry entry) {
        return entry == known(entry.at()) && fresh(entry) ? spaces.get(entry.at()) : null;
    }
    void slots(Entry receipt, List<Stack> slots, List<Integer> limits) {
        var space = Space.of(slots);
        spaces.put(receipt.at(), new Space(space.empty(), space.room(),
                SortPlan.household(slots, limits, receipt) != null));
    }
    private final Runnable dirty;

    StorageLedger() { this(List.of(), () -> {}); }
    StorageLedger(List<Entry> remembered, Runnable dirty) {
        this.dirty = dirty;
        for (var entry : remembered) boxes.put(entry.at(), entry);
    }

    List<Entry> entries() { return List.copyOf(boxes.values()); }

    void put(Entry receipt, StorageMark entity) {
        var key = receipt.at();
        spaces.remove(key);
        boxes.putLast(key, receipt);
        if (entity != null) witnesses.put(key, new WeakReference<>(entity));
        else witnesses.remove(key);
        if (boxes.size() > LIMIT) {
            var evicted = boxes.pollFirstEntry().getKey();
            witnesses.remove(evicted);
            spaces.remove(evicted);
        }
        dirty.run();
    }

    boolean placed(EntityPlayerMPFake p, BlockPos pos) {
        return StorageProof.placed(this, p, pos);
    }

    Entry known(Location at) { return boxes.get(at); }

    void forget(Location at) {
        boxes.remove(at);
        witnesses.remove(at);
        spaces.remove(at);
        dirty.run();
    }

    void witness(Location at, StorageMark mark) { witnesses.put(at, new WeakReference<>(mark)); }

    /** A missing or unloaded witness can trigger a return visit, but grants no access. */
    Entry remembered(EntityPlayerMPFake p, BlockPos pos) {
        var entry = boxes.get(Location.of(p, pos));
        return entry != null && entry.crew() ? entry : null;
    }

    boolean owns(EntityPlayerMPFake p, BlockPos pos) {
        return StorageProof.owns(this, p, pos);
    }

    boolean fresh(Entry entry) {
        if (!entry.opened()) return false;
        var ref = witnesses.get(entry.at());
        var mark = ref == null ? null : ref.get();
        return mark != null && mark.olympus$present() && entry.crew()
                && entry.placement() == mark.olympus$placement() && entry.revision() == mark.olympus$revision();
    }

    /** For operator-designated containers no automatic withdrawal authority is inferred. */
    void observe(String dimension, int x, int y, int z, List<Stack> slots) {
        var key = new Location(dimension, x, y, z);
        put(new Entry(key, "chest", 0, 0, System.currentTimeMillis(), true, totals(slots), Map.of(), reserved(slots)), null);
    }

    static Map<String, Integer> totals(List<Stack> slots) {
        var counts = new HashMap<String, Integer>();
        for (var stack : slots)
            if (stack.count() > 0 && !stack.id().isEmpty() && !stack.id().contains(":"))
                counts.merge(stack.id(), stack.count(), Integer::sum);
        return Map.copyOf(counts);
    }

    /** Keep the base type of altered vanilla gear. Names, components and mod data stay private. */
    static Map<String, Integer> reserved(List<Stack> slots) {
        var counts = new HashMap<String, Integer>();
        for (var stack : slots) {
            String id = stack.id();
            if (stack.count() <= 0 || !id.contains(":")) continue;
            String type = id.startsWith("reserved:minecraft:") ? id.substring("reserved:minecraft:".length()) : "custom_item";
            counts.merge(type, stack.count(), Integer::sum);
        }
        return Map.copyOf(counts);
    }

    /** Only an immediately confirmed menu move is allowed to advance a
     * credit across a revision change. Foreign changes void previous credits. */
    static Map<String, Integer> reconcile(Entry before, long revision, Map<String, Integer> counts,
                                           String item, int delta) {
        if (before == null || !before.crew()) return Map.of();
        if (delta == 0) return revision == before.revision() && before.items().equals(counts)
                ? before.credited() : Map.of();
        if (delta < -64 || delta > 64 || item.isEmpty()) throw new IllegalArgumentException("Invalid stock movement");
        if (delta < 0 && before.credited().getOrDefault(item, 0) < -delta) return Map.of();
        var expected = new HashMap<>(before.items());
        if (expected.merge(item, delta, Integer::sum) == 0) expected.remove(item);
        if (!expected.equals(counts)) return Map.of();
        var credit = new HashMap<>(before.credited());
        if (credit.merge(item, delta, Integer::sum) <= 0) credit.remove(item);
        return Map.copyOf(credit);
    }

    boolean observe(EntityPlayerMPFake p, BlockPos pos, ChestMenu menu, List<Stack> slots, String item, int delta) {
        return StorageProof.observe(this, p, pos, menu, slots, item, delta);
    }

    List<Chest> snapshot() {
        var result = new ArrayList<Chest>(boxes.size());
        for (var entry : boxes.reversed().values()) {
            var at = entry.at();
            boolean fresh = fresh(entry);
            result.add(new Chest(at.dimension(), at.x(), at.y(), at.z(), entry.observedAt(), entry.kind(),
                    entry.crew(), entry.opened(), fresh, entry.items(), fresh ? entry.credited() : Map.of(), entry.reserved()));
        }
        return List.copyOf(result);
    }
}
