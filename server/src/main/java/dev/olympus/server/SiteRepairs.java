package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Sends a small crew to every building that has lost blocks, until each block of its receipt is back. The crew works like any
 * site crew, from a drawing of the missing part. A repair that gets nowhere is put off with a reason and tried again later or
 * when something changes. Overworld, server thread.
 */
final class SiteRepairs implements AutoCloseable {
    /** What the manager of the residents does for a repair. */
    interface Crew {
        /** Residents who may leave what they do now, the best first. Never anybody on an order of the owner. */
        List<Agent> hands(BlockPos center);
        List<Agent> everybody();
        EntityPlayerMPFake body(Agent agent);
        /** Takes the resident off its own errand and starts it on this one. */
        void send(Agent agent, SchematicBuild job, Consumer<Tasks.Completion> done);
        void send(Agent agent, Skill errand, Consumer<Tasks.Completion> done);
        void recall(Agent agent);
        /** A building that is still in work has lost these blocks. */
        void lost(BlockPos corner, Set<BlockPos> cells);
        void tell(String text, String kind);
    }

    private static final String FILE = "olympus-repairs.json";
    private static final int EVERY = 20;
    /** The second creeper of a pair is often close behind, and the dust is still falling. */
    private static final int SETTLE = 60;
    private static final int[] BACKOFF = {600, 1200, 2400, 6000, 12_000};
    /** The ground comes first, but a wall does not wait for ever for the last sod. */
    static final int GROUND_TIME = 3000;
    /** Between two looks for free hands or for new material. */
    private static final int LOOK = 200;
    private static final int RUNNING = 4;
    /** Things on the ground last 6,000 ticks. */
    private static final int LITTER = 5600, TRIPS = 3;
    private static final int MONSTERS = 12;
    /** One that was seen there a moment ago and has gone behind the wall is still there. */
    private static final int LURKS = 600;
    private static final String SIEGE = "a monster is still near";
    private static final int DUSK = 12_000, DAWN = 23_000;
    private static final int DAY = 24_000;

    record Book(int version, List<RepairCase.Saved> repairs) {}
    private enum Errand { GROUND, CHEST, NIGHT }
    private record Help(RepairCase repair, Errand errand) {}
    private record Turn(RepairCase repair, List<SchematicMaterials.Recipe> recipes, CompletableFuture<SchematicPlan> plan) {}

    private final MinecraftServer server;
    private final Tasks tasks;
    private final Crew crew;
    private final LiveSnapshotWriter<Book> writer;
    private final Map<String, RepairCase> cases = new LinkedHashMap<>();
    /** Who does something else for which building: fills its ground, saves the contents of a chest, closes a hole for the night. */
    private final Map<Agent, Help> helpers = new LinkedHashMap<>();
    private final SiegeWatch siege = new SiegeWatch();
    private Turn turn;
    private long seen = -1;
    private boolean saved, dirty;

    SiteRepairs(MinecraftServer server, Tasks tasks, Crew crew) {
        this.server = server;
        this.tasks = tasks;
        this.crew = crew;
        Path file = server.getWorldPath(LevelResource.ROOT).resolve(FILE);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            saved = true;
            try {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4 << 20) throw new IOException("Unexpected repair record");
                var book = new GsonBuilder().setStrictness(Strictness.STRICT).create().fromJson(Files.readString(file), Book.class);
                if (book == null || book.version() != 1 || book.repairs().size() > 1024) throw new IllegalArgumentException("Unknown repair record");
                for (var repair : book.repairs()) cases.put(repair.id(), new RepairCase(repair));
            } catch (IOException | RuntimeException failure) {
                // What is missing is in the damage record. Only a stop and the crew's own steps are forgotten.
                cases.clear();
                Olympus.LOG.warn("event=repairs_unreadable type={}", failure.getClass().getSimpleName());
            }
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    @Override public void close() {
        // Other records and the world itself are saved after this. Trouble with one repair must not keep the server from it.
        for (var c : cases.values()) quietly("steps of " + c.id, () -> { if (c.job != null) c.steps(c.job.temporary()); });
        quietly("record", () -> {
            if (saved || !cases.isEmpty()) writer.finish(book(cases.values()));
            else writer.discard();
        });
    }

    static void quietly(String step, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger("olympus").error("event=repair_close_failed step=\"{}\"", step, failure);
        }
    }

    /** A repair that cannot be written is left out. Its missing blocks are in the damage record all the same. */
    static Book book(Collection<RepairCase> repairs) {
        var out = new ArrayList<RepairCase.Saved>();
        for (var c : repairs) quietly("saving " + c.id, () -> out.add(c.save()));
        return new Book(1, out);
    }

    // ---- For everybody else ----

    boolean working(Agent agent) {
        if (helpers.containsKey(agent)) return true;
        for (var c : cases.values()) if (builds(c, agent)) return true;
        return false;
    }

    /** With the crew from the start, or come to help it. */
    private static boolean builds(RepairCase c, Agent agent) { return c.job != null && (c.job.working(agent) || c.job.volunteers(agent)); }

    /** What this resident repairs, in a player's words, or null. */
    String report(Agent agent) {
        var helped = helpers.get(agent);
        if (helped != null) return helped.repair().report();
        for (var c : cases.values()) if (builds(c, agent)) return c.report();
        return null;
    }

    /** Every open repair in one sentence, also one that nobody can work on now, with the reason. */
    List<String> reports() { return cases.values().stream().filter(c -> c.site != null && c.missing() > 0).map(c -> c.report() + ".").toList(); }

    /** A crew is on this cell already. Nobody passing by needs to patch it. */
    boolean covers(BlockPos pos) {
        for (var c : cases.values()) if (c.job != null && c.job.active() && c.job.area().contains(Vec3.atCenterOf(pos))) return true;
        return false;
    }

    List<LiveSnapshot.Site> views() {
        var out = new ArrayList<LiveSnapshot.Site>();
        for (var c : cases.values()) if (c.site != null && c.missing() > 0)
            out.add(c.view(c.job == null ? List.of() : c.job.snapshot().workers()));
        return out;
    }

    /** The owner's Start or Stop for a repair. Null when this is about something else. */
    String order(String action, BlockPos at, String key) {
        for (var c : cases.values()) {
            if (c.site == null || !c.site.corner().equals(at) || !c.key().equals(key)) continue;
            if (action.equals("stop")) {
                c.stopped = true;
                stand(c);
                save();
                return "Stopped the repair of " + c.title() + ". Start construction to continue.";
            }
            if (!action.equals("start")) throw new IllegalArgumentException("Choose start or stop");
            c.stopped = false;
            retry(c);
            save();
            return "Repairing " + c.title() + ".";
        }
        return null;
    }

    // ---- Once a second ----

    void tick(int now) {
        if (now % EVERY != 0) return;
        look(now);
        monsters(now);
        planned(now);
        for (var c : List.copyOf(cases.values())) if (c.job != null) supervise(c, now);
        for (var c : cases.values()) if (!c.stopped) {
            if (besieged(c) && now - c.siegeAt >= SETTLE && (c.job != null || helped(c))) {
                stand(c);
                wait(c, now, SIEGE);
            }
            chests(c, now);
            ground(c, now);
            if (now % LOOK == 0) reinforce(c);
            close(c, now);
        }
        if (now % LOOK == 0) for (var c : cases.values()) if (c.retryAt > now + LOOK && supplied(c)) c.retryAt = now;
        if (turn == null) for (var c : cases.values()) if (wants(c, now) && prepare(c, now)) break;
        if (dirty) {
            dirty = false;
            saved = true;
            writer.publish(book(cases.values()));
        }
    }

    private void look(int now) {
        var level = server.overworld();
        long revision = SiteDamage.revision(level);
        var open = SiteDamage.open(level);
        // The crew of an unfinished building closes its own gaps, once it knows of them.
        for (var site : open) if (!site.finished()) crew.lost(site.corner(), site.lost().keySet());
        if (revision == seen) {
            // Only the ground can have changed.
            for (var site : open) if (cases.get(site.id()) instanceof RepairCase c) c.site = site;
            return;
        }
        seen = revision;
        var missing = new LinkedHashMap<String, SiteDamage.Site>();
        for (var site : open) if (site.finished()) missing.put(site.id(), site);
        for (var site : missing.values()) {
            var c = cases.computeIfAbsent(site.id(), id -> new RepairCase(id, site.name()));
            if (c.look(site)) {
                c.lostAt = now;
                site.lost().forEach((pos, state) -> { if (chest(state)) c.boxes.computeIfAbsent(pos, at -> new RepairCase.Box(at)); });
                retry(c);
                Olympus.LOG.info("event=repair_open building={} missing={} ground={}", c.id, c.missing(), site.ground().size());
            }
            dirty = true;
        }
        for (var c : cases.values()) if (!missing.containsKey(c.id) && c.missing() > 0) {
            var last = c.site;
            c.look(null);
            c.site = last;
            dirty = true;
        }
        cases.values().removeIf(c -> {
            if (c.missing() > 0 || c.job != null || !c.steps.isEmpty() || !c.boxes.isEmpty() || helped(c)) return false;
            if (c.repaired() > 0) {
                Olympus.LOG.info("event=repair_whole building={} blocks={}", c.id, c.repaired());
                crew.tell(c.title() + " is whole again. " + c.repaired() + " damaged blocks repaired.", "completed");
            }
            return dirty = true;
        });
        for (var c : cases.values()) if (c.job != null) c.job.waive(c::dropped);
    }

    private void retry(RepairCase c) {
        c.failures = 0;
        c.retryAt = 0;
        c.why = null;
    }

    /** Put off for want of blocks, and there are more of them now than there were then. */
    private boolean supplied(RepairCase c) {
        var now = stock(c.needs.keySet());
        return now.entrySet().stream().anyMatch(e -> e.getValue() > c.stock.getOrDefault(e.getKey(), 0));
    }

    /** What the residents have of these, in their packs and in the chests they know. */
    private Map<String, Integer> stock(Set<String> items) {
        if (items.isEmpty()) return Map.of();
        var stock = packs(items);
        for (var entry : tasks.storage().entries()) entry.items().forEach((item, count) -> { if (items.contains(item)) stock.merge(item, count, Integer::sum); });
        return stock;
    }

    private boolean wants(RepairCase c, int now) {
        return c.job == null && !c.stopped && now >= c.lostAt + SETTLE && now >= c.retryAt && (c.missing() > 0 || !c.steps.isEmpty())
                && cases.values().stream().filter(other -> other.job != null).count() < RUNNING;
    }

    /** Work out the next turn from what is seen of the building now. The order of the work is planned off this thread. */
    private boolean prepare(RepairCase c, int now) {
        var level = server.overworld();
        var site = c.site;
        if (besieged(c)) return wait(c, now, SIEGE);
        if (crew.hands(site != null ? site.corner() : c.stepCells().getFirst()).isEmpty())
            return wait(c, now, helped(c, Errand.GROUND) ? "the ground under it is filled first" : "everybody is busy with your orders or too far away");
        long time = level.getGameTime();
        Map<BlockPos, BlockState> lost = site == null || c.missing() == 0 ? Map.of() : site.lost();
        if (lost.keySet().stream().anyMatch(pos -> !level.isLoaded(pos)) || c.stepCells().stream().anyMatch(pos -> !level.isLoaded(pos))) {
            return wait(c, now, "nobody is near enough to see it");
        }
        var held = site == null ? Map.<BlockPos, SiteDamage.Held>of() : site.held();
        var corner = site != null ? site.corner() : c.stepCells().getFirst();
        c.draft = RepairPlan.draft(c.name, corner, lost, pos -> held.containsKey(pos) && held.get(pos).until() > time, c.stepCells(),
                level::getBlockState, pos -> BlastDamage.owned(level, pos));
        if (c.draft == null) {
            park(c, now, held.isEmpty() ? "nothing to do yet" : held.values().iterator().next().why());
            return false;
        }
        var recipes = SchematicRecipes.capture(server);
        var draft = c.draft;
        turn = new Turn(c, recipes, CompletableFuture.supplyAsync(() -> draft.plan(recipes), net.minecraft.util.Util.backgroundExecutor()));
        return true;
    }

    private void planned(int now) {
        if (turn == null || !turn.plan().isDone()) return;
        var c = turn.repair();
        var recipes = turn.recipes();
        SchematicPlan plan;
        try {
            plan = turn.plan().join();
        } catch (RuntimeException failure) {
            Olympus.LOG.error("event=repair_plan_failed building={}", c.id, failure);
            park(c, now, "the plan for it could not be made");
            return;
        } finally { turn = null; }
        // Somebody may have been faster, or the owner said stop.
        if (c.stopped || c.missing() == 0 && c.steps.isEmpty()) return;
        start(c, plan, recipes, now);
    }

    /** Even a small hole takes sand, stone and wood from different places. */
    static int hands(int missing) { return missing <= 3 ? 1 : missing <= 60 ? 2 : missing <= 150 ? 3 : 4; }

    private void start(RepairCase c, SchematicPlan plan, List<SchematicMaterials.Recipe> recipes, int now) {
        var center = c.draft.origin().offset(plan.width() / 2, 0, plan.length() / 2);
        var free = crew.hands(center);
        var team = free.subList(0, Math.min(free.size(), hands(c.draft.work().size())));
        if (team.isEmpty()) {
            wait(c, now, "everybody is busy with your orders or too far away");
            return;
        }
        var job = new SchematicBuild(plan, team, tasks, recipes, c);
        try {
            tasks.claims().reserveYard(job, job.area());
        } catch (IllegalStateException occupied) {
            park(c, now, "another crew is building there");
            return;
        }
        c.job = job;
        c.needs = new HashMap<>();
        for (var target : plan.targets) if (!c.given(target.cell())) c.needs.merge(target.item(), target.units(), Integer::sum);
        c.why = null;
        c.movedAt = now;
        Olympus.LOG.info("event=repair_start building={} missing={} turn={} steps={} crew={} origin={} size={}x{}x{}", c.id, c.missing(), c.draft.work().size(),
                c.steps.size(), team.stream().map(Agent::alias).toList(), c.draft.origin().toShortString(), plan.width(), plan.height(), plan.length());
        crew.tell(c.title() + " is damaged. " + String.join(" and ", team.stream().map(Agent::alias).toList()) + (team.size() == 1 ? " repairs" : " repair")
                + " " + c.missing() + (c.missing() == 1 ? " block." : " blocks."), "started");
        for (var agent : team) crew.send(agent, job, job::finished);
    }

    private void supervise(RepairCase c, int now) {
        var job = c.job;
        if (!job.active()) {
            boolean built = job.built();
            c.steps(job.temporary());
            c.job = null;
            dirty = true;
            seen = -1;
            Olympus.LOG.info("event=repair_turn building={} built={} missing={} steps={}", c.id, built, c.missing(), c.steps.size());
            // A block no item places, or one that does not turn out as recorded. Once more tomorrow, and never in a circle.
            if (built) for (var pos : c.draft.work()) if (!c.dropped(pos)) SiteDamage.defer(server.overworld(), pos, "cannot be placed as it was", DAY);
            if (!built) park(c, now, job.blocker() == null ? "something is out of reach" : job.blocker());
            return;
        }
        for (var prior = job.vacancy(now); prior != null; prior = job.vacancy(now)) {
            Agent next = null;
            for (var a : crew.hands(job.rally())) if (job.accepts(prior, a) && job.approaches.ready(a, now) && !working(a)) { next = a; break; }
            if (next == null) break;
            job.transfer(prior, next);
            crew.send(next, job, job::finished);
        }
        if (c.moved(now)) {
            c.failures = 0;
            c.steps(job.temporary());
            dirty = true;
            return;
        }
        // Material that does not come before dark leaves the wall open. The earth goes in first, and then they look again.
        boolean night = job.blocker() != null && now - c.movedAt >= 400 && dark(server.overworld()) && loaded(c)
                && !BreachPlug.openings(server.overworld()::getBlockState, c.site.lost()).isEmpty();
        // While others fill the ground the crew may well wait for them.
        if (!c.stale(now, job.idle() && !c.groundWork(now), job.fetching()) && !night) return;
        String why = job.blocker() == null ? "no progress" : job.blocker();
        stand(c);
        park(c, now, why);
    }

    /** Those who had other work when the repair began come later. */
    private void reinforce(RepairCase c) {
        var job = c.job;
        if (job == null || !job.active() || besieged(c) || helped(c, Errand.CHEST)
                || crew.everybody().stream().filter(a -> builds(c, a)).count() >= hands(c.missing())) return;
        for (var agent : crew.hands(job.rally())) {
            if (working(agent)) continue;
            var work = job.volunteer(agent, crew.body(agent));
            if (work == null) continue;
            crew.send(agent, work, result -> {});
            return;
        }
    }

    /** The crew goes home. What it has placed and what it still has to take down is on record. */
    private void stand(RepairCase c) {
        for (var agent : List.copyOf(helpers.keySet())) if (helpers.get(agent) instanceof Help help && help.repair() == c) crew.recall(agent);
        if (c.job == null) return;
        var job = c.job;
        c.job = null;
        for (var agent : job.pause()) crew.recall(agent);
        c.steps(job.temporary());
        dirty = true;
        seen = -1;
    }

    /** Not a failure, only a matter of time. */
    private boolean wait(RepairCase c, int now, String why) {
        c.why = why;
        c.retryAt = now + LOOK;
        return false;
    }

    private void park(RepairCase c, int now, String why) {
        c.why = why;
        c.stock = stock(c.needs.keySet());
        c.retryAt = now + BACKOFF[Math.min(c.failures++, BACKOFF.length - 1)];
        Olympus.LOG.info("event=repair_parked building={} missing={} reason=\"{}\" retry={}", c.id, c.missing(), why, c.retryAt - now);
    }

    /**
     * Somebody fills the holes under and beside the walls, and the floor above them waits for that. With one pair of hands
     * the ground is first. With more, the others bring meanwhile what the walls need.
     */
    private void ground(RepairCase c, int now) {
        if (c.site == null || c.missing() == 0) return;
        var area = below(c.site);
        int open = Craters.open(server.overworld(), area);
        if (open != c.groundOpen) {
            c.groundOpen = open;
            c.groundAt = c.movedAt = now;
        }
        if (open == 0 || now % 100 != 0 && now > c.lostAt + EVERY || helped(c, Errand.GROUND) || besieged(c)) return;
        for (var agent : crew.hands(c.site.corner())) {
            var fill = Craters.offer(agent, crew.body(agent), tasks, area);
            if (fill == null) continue;
            help(c, Errand.GROUND, agent, fill, () -> {});
            return;
        }
    }

    private boolean helped(RepairCase c, Errand errand) { return helpers.containsValue(new Help(c, errand)); }
    private boolean helped(RepairCase c) { return helpers.values().stream().anyMatch(h -> h.repair() == c); }

    private void help(RepairCase c, Errand errand, Agent agent, Skill work, Runnable after) {
        var help = new Help(c, errand);
        // Taking the resident off its own errand comes first. That may end another one of ours.
        crew.send(agent, work, result -> {
            helpers.remove(agent, help);
            after.run();
            dirty = true;
        });
        helpers.put(agent, help);
    }

    // ---- What was in the chests ----

    private static boolean chest(BlockState state) { return state.is(Blocks.CHEST) || state.is(Blocks.BARREL); }

    private StorageLedger.Location place(BlockPos pos) {
        return new StorageLedger.Location(server.overworld().dimension().identifier().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * Things on the ground are gone after five minutes, and whoever comes by picks them up. Somebody goes for them at once, and
     * brings them to where they are safe: into the half of the chest that still stands, or another chest of the house. Without
     * one they stay in the pack until the new chest stands.
     */
    private void chests(RepairCase c, int now) {
        for (var it = c.boxes.values().iterator(); it.hasNext(); ) {
            var box = it.next();
            if (!server.overworld().isLoaded(box.at)) continue;
            boolean gone = c.missing() > 0 && !c.dropped(box.at), lying = now - c.lostAt <= LITTER && c.site != null && watch(c, box);
            if (helped(c, Errand.CHEST) || besieged(c)) continue;
            if (lying && box.trips < TRIPS && now >= box.next) {
                var agent = crew.hands(box.at).stream().findFirst().orElse(null);
                if (agent == null) continue;
                box.trips++;
                box.next = now + LOOK;
                help(c, Errand.CHEST, agent, new ChestRescue(tasks, box.at, box.thrown), () -> {});
                continue;
            }
            if (!gone && (box.owed.isEmpty() && !lying || box.tries >= TRIPS || !chest(server.overworld().getBlockState(box.at)))) {
                Olympus.LOG.info("event=chest_whole building={} at={} left={}", c.id, box.at.toShortString(), box.owed);
                it.remove();
                seen = -1;
                dirty = true;
                continue;
            }
            if (box.owed.isEmpty() || now % (LOOK / 2) != 0 || now < box.next) continue;
            var into = gone ? shelter(c, box) : box.at;
            if (into == null) continue;
            // Also somebody who works on the wall by now.
            var agent = java.util.stream.Stream.concat(crew.hands(into).stream(), crew.everybody().stream().filter(a -> builds(c, a)))
                    .filter(a -> !helpers.containsKey(a) && crew.body(a) instanceof EntityPlayerMPFake p && PutBack.carried(p, box.owed) != null).findFirst().orElse(null);
            if (agent != null) {
                int before = sum(box.owed);
                help(c, Errand.CHEST, agent, new PutBack(tasks, into, box.owed, box.ours), () -> {
                    if (sum(box.owed) == before) {
                        box.next = server.getTickCount() + 2 * LOOK;
                        if (gone) box.full.merge(into, 1, Integer::sum);
                        else box.tries++;
                    } else if (gone && into.distManhattan(box.at) > 1) crew.tell("What was in a broken chest of " + c.title() + " is in the chest at "
                            + into.toShortString() + " now.", "completed");
                });
            } else if (!gone && c.job == null && c.missing() == 0) box.tries++; // Whoever had it has used it or put it elsewhere.
        }
    }

    private static int sum(Map<String, Integer> items) { return items.values().stream().mapToInt(Integer::intValue).sum(); }

    /** Another chest of the same building, the other half first. */
    private BlockPos shelter(RepairCase c, RepairCase.Box box) {
        var level = server.overworld();
        BlockPos best = null;
        for (var pos : BlockPos.betweenClosed(box.at.offset(-6, -3, -6), box.at.offset(6, 3, 6))) {
            if (!level.isLoaded(pos) || !level.getBlockState(pos).is(Blocks.CHEST) || box.full.getOrDefault(pos, 0) >= TRIPS || !within(c.site, pos) || !BlastDamage.owned(level, pos)
                    || best != null && pos.distSqr(box.at) >= best.distSqr(box.at)) continue;
            best = pos.immutable();
        }
        return best;
    }

    private static boolean within(SiteDamage.Site site, BlockPos pos) {
        var at = pos.subtract(site.corner());
        return at.getX() >= 0 && at.getY() >= 0 && at.getZ() >= 0 && at.getX() < site.width() && at.getY() < site.height() && at.getZ() < site.depth();
    }

    /** Keeps count of what the residents pick up of the contents. True while some of it still lies there. */
    private boolean watch(RepairCase c, RepairCase.Box box) {
        var stacks = new ArrayList<CraftPlan.Stack>();
        var residents = crew.everybody().stream().map(Agent::id).collect(java.util.stream.Collectors.toSet());
        boolean player = tasks.claims().salvage.diedNear(server.overworld(), Vec3.atCenterOf(box.at));
        for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(box.at).inflate(10, 6, 10), ItemEntity::isAlive)) {
            player |= Salvage.players(drop, residents);
            var stack = MenuActions.read(drop.getItem());
            if (TransferPlan.allowed(stack.id())) stacks.add(stack);
        }
        var known = box.thrown == null ? tasks.storage().known(place(box.at)) : null;
        if (known != null) box.ours.putAll(known.credited());
        // A chest nobody has opened yet has a record without contents.
        return box.look(stacks, known == null || !known.opened() ? null : known.items(), c.site.lost().values(), player, this::packs);
    }

    private Map<String, Integer> packs(Set<String> items) {
        var held = new HashMap<String, Integer>();
        for (var agent : crew.everybody()) if (crew.body(agent) instanceof EntityPlayerMPFake p) StorageLedger.totals(MenuActions.inventory(p))
                .forEach((item, count) -> { if (items.contains(item)) held.merge(item, count, Integer::sum); });
        return held;
    }

    // ---- The night ----

    private static boolean dark(ServerLevel level) {
        int time = MobDrops.dayTime(level.getOverworldClockTime());
        return time >= DUSK && time < DAWN;
    }

    /** To read a block of a chunk that is not there makes the server wait for the disk. Nobody is near such a wall either. */
    private boolean loaded(RepairCase c) {
        var level = server.overworld();
        return c.site != null && c.site.lost().keySet().stream().allMatch(level::isLoaded);
    }

    /** A wall nobody works on is closed with earth before the monsters come. */
    private void close(RepairCase c, int now) {
        if (c.job != null || helped(c, Errand.NIGHT) || c.missing() == 0 || now % 100 != 0 || turn != null && turn.repair() == c || !dark(server.overworld()) || !loaded(c)) return;
        var open = BreachPlug.openings(server.overworld()::getBlockState, c.site.lost());
        if (open.isEmpty() || besieged(c)) return;
        for (var agent : crew.hands(open.getFirst())) {
            if (BreachPlug.carried(crew.body(agent)) == 0) continue;
            help(c, Errand.NIGHT, agent, new BreachPlug(tasks, open.subList(0, Math.min(open.size(), BreachPlug.MOST)), pos -> {
                c.plugged(pos);
                dirty = true;
            }), () -> Olympus.LOG.info("event=breach_closed building={} open={}", c.id, BreachPlug.openings(server.overworld()::getBlockState, c.site.lost()).size()));
            return;
        }
    }

    /** Somebody sees a monster at the breach. Whoever is there defends themselves, but nobody is sent to work under its nose. */
    private static boolean besieged(RepairCase c) { return c.menace != null && c.site != null && c.missing() > 0; }

    private void monsters(int now) {
        if (!siege.due(now)) return;
        var level = server.overworld();
        var zones = new HashMap<RepairCase, AABB>();
        for (var c : cases.values()) if (c.site != null && c.missing() > 0) zones.put(c, box(c.site).inflate(MONSTERS));
        if (!zones.isEmpty()) {
            var bodies = crew.everybody().stream().map(crew::body).filter(p -> p != null && p.level() == level).toList();
            var near = new ArrayList<Mob>();
            level.getEntities(EntityTypeTest.forClass(Mob.class), mob -> mob.isAlive() && hostile(mob)
                    && zones.values().stream().anyMatch(zone -> zone.intersects(mob.getBoundingBox())), near);
            for (var mob : SiegeWatch.seen(near, mob -> zones.values().stream().mapToDouble(zone -> zone.getCenter().distanceToSqr(mob.position())).min().orElse(0),
                    mob -> bodies.stream().anyMatch(p -> p.distanceTo(mob) <= 48 && p.hasLineOfSight(mob))))
                zones.forEach((c, zone) -> {
                    if (!zone.intersects(mob.getBoundingBox())) return;
                    if (c.menace == null) {
                        c.siegeAt = now;
                        Olympus.LOG.info("event=repair_besieged building={} by={}", c.id, mob.getType().toShortString());
                    }
                    c.menace = mob;
                    c.menaceAt = now;
                });
        }
        for (var c : cases.values()) if (c.menace != null && c.menaceAt != now && (!c.menace.isAlive() || now - c.menaceAt > LURKS)) {
            c.menace = null;
            // It is over. Nobody waits for the next look at the hands.
            if (SIEGE.equals(c.why)) c.retryAt = now;
        }
    }

    private static boolean hostile(Mob mob) {
        var profile = Hostiles.profile(mob);
        return profile != null && profile.kind() != CombatPlan.Kind.NEUTRAL && (!profile.shy() || mob.isAggressive());
    }

    private static AABB box(SiteDamage.Site site) {
        AABB box = null;
        for (var pos : site.lost().keySet()) box = box == null ? new AABB(pos) : box.minmax(new AABB(pos));
        return box;
    }

    /** The earth that carries the damaged part, and what one walks on beside it. */
    private static AABB below(SiteDamage.Site site) {
        var box = box(site);
        return new AABB(box.minX - 3, site.corner().getY() - 8, box.minZ - 3, box.maxX + 3, site.corner().getY() + 2, box.maxZ + 3);
    }

    private void save() {
        saved = true;
        writer.publish(book(cases.values()));
    }
}
