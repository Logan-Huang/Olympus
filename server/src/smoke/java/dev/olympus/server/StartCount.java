package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The first ticks after an order: when each resident joins the crew, how many logs have been felled and how many of those have come
 * to the site, how many pickaxes there are and how many blocks are laid. It looks at each of at most 25 residents twice a second and
 * changes nothing.
 */
final class StartCount {
    private static final int EVERY = 10, LINE = 200, MARK = 2_000;
    /** Whoever is this close to the plot has brought home what it carries. */
    private static final int YARD = 12;

    private final Logger log;
    private final int asked;
    private final Map<String, Integer> joined = new TreeMap<>(), home = new HashMap<>(), felledBefore = new HashMap<>();
    private int laid100 = -1, home100 = -1, picks6 = -1;
    /** Logs home, boards in the packs and blocks laid at each full 2,000 ticks. */
    private final StringBuilder marks = new StringBuilder();

    StartCount(Logger log, int asked) {
        this.log = log;
        this.asked = asked;
    }

    void tick(int tick, List<Agent> crew, Function<Agent, EntityPlayerMPFake> body, SchematicBuild build) {
        int since = tick - asked;
        if (since % EVERY != 0) return;
        int out = 0, at = 0, picks = 0, felled = 0, stones = 0, boards = 0;
        for (var agent : crew) {
            var p = body.apply(agent);
            if (p == null) continue;
            int logs = 0;
            for (var type : BuiltInRegistries.BLOCK.getTagOrEmpty(BlockTags.LOGS)) logs += p.getStats().getValue(Stats.BLOCK_MINED, type.value());
            int before = felledBefore.computeIfAbsent(agent.alias(), key -> 0);
            if (since <= 0) felledBefore.put(agent.alias(), before = logs);
            felled += logs - before;
            for (var type : BuiltInRegistries.BLOCK.getTagOrEmpty(BlockTags.BASE_STONE_OVERWORLD)) stones += p.getStats().getValue(Stats.BLOCK_MINED, type.value());
            if (p.getInventory().hasAnyMatching(stack -> stack.is(ItemTags.PICKAXES))) picks++;
            for (var stack : p.getInventory().getNonEquipmentItems()) if (stack.is(ItemTags.PLANKS)) boards += stack.getCount();
            if (build == null) continue;
            boolean crewed = build.working(agent) || build.volunteers(agent);
            if (crewed && joined.putIfAbsent(agent.alias(), since) == null)
                log.info("START join agent={} since={} at={} logs={}", agent.alias(), since, p.blockPosition().toShortString(), logs - before);
            var area = build.area();
            double away = Math.max(Math.max(area.minX - p.getX(), p.getX() - area.maxX), Math.max(area.minZ - p.getZ(), p.getZ() - area.maxZ));
            if (away <= YARD) {
                at++;
                home.put(agent.alias(), logs - before);
            }
        }
        if (build != null) for (Object worker : TwinSitesProbe.<List<?>>field(SchematicBuild.class, build, "members")) if (forWood(worker)) out++;
        int brought = home.values().stream().mapToInt(n -> n).sum(), laid = build == null ? 0 : build.verified() - build.prefilled();
        if (laid100 < 0 && laid >= 100) laid100 = since;
        if (home100 < 0 && brought >= 100) home100 = since;
        if (picks6 < 0 && picks >= 6) picks6 = since;
        if (since > 0 && since % MARK == 0) marks.append(" @").append(since).append("=home:").append(brought).append(",boards:").append(boards).append(",laid:").append(laid);
        if (since % LINE == 0) log.info("START since={} joined={} at={} out_wood={} felled={} home={} boards={} picks={} stones={} laid={}", since, joined.size(),
                at, out, felled, brought, boards, picks, stones, laid);
    }

    private static boolean forWood(Object worker) {
        Skill step = TwinSitesProbe.field(worker.getClass(), worker, "child");
        return step instanceof SiteErrand errand && errand.load().item().endsWith("_log") || step instanceof MaterialTrip trip && trip.item().endsWith("_log");
    }

    void report() {
        log.info("START_RESULT joined={} last_join={} mean_join={} picks6={} home100={} laid100={}{} joins={}", joined.size(),
                joined.values().stream().mapToInt(n -> n).max().orElse(-1), Math.round(joined.values().stream().mapToInt(n -> n).average().orElse(-1)),
                picks6, home100, laid100, marks, joined.values().stream().sorted().toList());
    }
}
