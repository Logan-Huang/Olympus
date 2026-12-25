package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

/** The large bases of a world. It connects the schedule of each one with the residents, the receipts and the files. */
final class MegabaseDesk implements Megabase.Host, AutoCloseable {
    /** What only the agent manager can do. */
    interface Crews {
        /** Residents who can build at all, those at work included. */
        List<Agent> able(BlockPos center);
        /** Whether this one belongs to the core crew of some site. */
        boolean taken(Agent agent);
        EntityPlayerMPFake body(Agent agent);
        SchematicBuild open(SchematicPlan plan, BlockPos origin, CrewOrder<Agent> crew, SchematicArchive.Site resume);
        void pause(SchematicBuild job);
        void tell(String message, String status);
        /** Footprints of finished houses and of other sites. */
        List<StudioSite.Area> built();
        /** What the crew has seen of the ground. */
        DistrictLayout.Chart ground();
        /** Send a free resident there to look around. */
        void look(Agent agent, BlockPos at);
    }

    private static final int REACH = 160;
    private final MinecraftServer server;
    private final Tasks tasks;
    private final SchematicArchive archive;
    private final Crews crews;
    private final MegabaseStore store;
    private final MegabaseLoader loader;
    private final List<Megabase> bases = new ArrayList<>();
    /** Its own clock stands still while the owner has stopped everybody, so that nobody is late afterwards. */
    private int clock;
    private int hands, free;

    MegabaseDesk(MinecraftServer server, Tasks tasks, SchematicArchive archive, java.nio.file.Path config, Crews crews) {
        this.server = server;
        this.tasks = tasks;
        this.archive = archive;
        this.crews = crews;
        store = new MegabaseStore(file(server));
        loader = new MegabaseLoader(config);
        for (var base : store.bases()) if (!base.complete()) bases.add(new Megabase(base, this));
    }

    private static java.nio.file.Path file(MinecraftServer server) {
        return server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("olympus-megabases.json");
    }

    static boolean remembered(MinecraftServer server) {
        return java.nio.file.Files.exists(file(server), java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    /** Once a second while Olympus is not stopped. */
    void tick() {
        clock += Megabase.EVERY;
        for (var base : List.copyOf(bases)) {
            if (!base.base().running()) continue;
            count(base.base());
            base.tick();
        }
        bases.removeIf(b -> b.base().complete());
    }

    private void count(MegabaseStore.Base base) {
        var able = crews.able(middle(base));
        hands = able.size();
        free = (int) able.stream().filter(a -> !crews.taken(a)).count();
    }

    private static BlockPos middle(MegabaseStore.Base base) {
        return new BlockPos(base.x() + base.width() / 2, base.y(), base.z() + base.length() / 2);
    }

    private static BlockPos corner(MegabaseStore.Base base, MegabasePlan.Section s) {
        return new BlockPos(base.x() + s.x(), base.y() + s.y(), base.z() + s.z());
    }

    // ---- The owner's word ----

    /** The owner approves the whole plan once. Every section is checked before anything is written down. */
    String approve(SchematicPlan plan, Map<String, String> swaps, BlockPos center) {
        var master = plan.master;
        int slopes = 0, unseen = 0;
        var origin = center.offset(-(plan.width() - 1) / 2, -master.model.ground(), -(plan.length() - 1) / 2);
        var known = store.find(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ());
        if (known == null) {
            if (Math.abs((long) origin.getX()) > 29_999_000 || Math.abs((long) origin.getZ()) > 29_999_000
                    || origin.getY() < -63 || origin.getY() + plan.height() > 319) throw new IllegalArgumentException("Invalid site for a base");
            for (var base : store.bases()) if (!base.complete() && base.file().equals(plan.name))
                throw new IllegalStateException(StudioDesigns.title(plan.name) + " is already under construction at "
                        + new BlockPos(base.x(), base.y(), base.z()).toShortString());
            var fresh = new MegabaseStore.Base(plan.name, plan.fingerprint, origin.getX(), origin.getY(), origin.getZ(), plan.width(),
                    plan.height(), plan.length(), true, false, -1, swaps,
                    java.util.Collections.nCopies(master.sections.size(), MegabaseStore.Progress.NEW));
            var taken = crews.built();
            for (int i = 0; i < master.sections.size(); i++) if (master.blocks(i) > 0) {
                String reason = obstacle(fresh, master.sections.get(i), taken);
                if (reason != null) throw new IllegalStateException(reason);
                // One look at each column, 65,536 at most. What nobody has seen yet the crew surveys before it builds.
                var lie = lie(fresh, master, i, 0);
                if (lie.trouble() != null) throw new IllegalStateException(master.sections.get(i).name() + " does not fit here: " + lie.trouble() + ". Choose another place");
                if (lie.terrace()) slopes++;
                if (lie.blank()) unseen++;
            }
            store.record(fresh);
            bases.add(new Megabase(fresh, this));
        } else {
            var base = find(known);
            if (base == null) throw new IllegalStateException("This base is finished.");
            base.start();
        }
        Olympus.LOG.info("event=megabase_start file={} origin={} sections={} jobs={} blocks={}", plan.name, origin.toShortString(),
                master.named, master.steps.size(), plan.targets.size());
        return StudioDesigns.title(plan.name) + ": " + master.named + " sections, " + plan.targets.size() + " blocks. The store and the floors come first."
                + (slopes == 0 ? "" : slopes == 1 ? " One of them stands on a slope and gets a terrace." : " " + slopes + " of them stand on a slope and get a terrace.")
                + (unseen == 0 ? "" : unseen == 1 ? " Somebody looks at the ground of one of them first." : " Somebody looks at the ground of " + unseen + " of them first.");
    }

    /** Why this section cannot stand here, or null. */
    private String obstacle(MegabaseStore.Base base, MegabasePlan.Section s, List<StudioSite.Area> built) {
        var from = corner(base, s);
        var to = from.offset(s.width() - 1, s.height() - 1, s.depth() - 1);
        var level = server.overworld();
        String world = level.dimension().identifier().toString();
        for (var area : Protection.areas()) if (area.dimension().equals(world) && area.minX() <= to.getX() && from.getX() <= area.maxX()
                && area.minY() <= to.getY() && from.getY() <= area.maxY() && area.minZ() <= to.getZ() && from.getZ() <= area.maxZ())
            return s.name() + " would reach into a protected area";
        if (!level.isInWorldBounds(from) || !level.isInWorldBounds(to) || !level.getWorldBorder().isWithinBounds(from)
                || !level.getWorldBorder().isWithinBounds(to)) return s.name() + " would lie outside the world border";
        if (archive.occupiedBeside(base.file(), from.getX(), from.getY(), from.getZ(), s.width(), s.height(), s.depth()))
            return s.name() + " would stand on another building";
        for (var area : built) if (area.x() <= to.getX() && from.getX() < area.x() + area.width()
                && area.z() <= to.getZ() && from.getZ() < area.z() + area.depth()) return s.name() + " would stand on another building";
        return null;
    }

    private Megabase find(MegabaseStore.Base known) {
        for (var base : bases) if (base.base().at(known.fingerprint(), known.x(), known.y(), known.z())) return base;
        return null;
    }

    /** Null if there is no base with this design here. A section of -1 means all of it. */
    String order(String action, BlockPos at, String fingerprint, int section) {
        var known = store.find(fingerprint, at.getX(), at.getY(), at.getZ());
        if (known == null) return null;
        var base = find(known);
        if (base == null) throw new IllegalStateException("This base is finished.");
        String name = base.title();
        switch (action) {
            case "stop" -> { if (section < 0) base.stop(); else base.stop(section); }
            case "start" -> { if (section < 0) base.start(); else base.start(section); }
            case "first" -> {
                if (section < 0) throw new IllegalArgumentException("Name the section that should come first");
                base.first(section);
            }
            default -> throw new IllegalArgumentException("Choose start, stop or first");
        }
        Olympus.LOG.info("event=megabase_order file={} action={} section={}", known.file(), action, section);
        String part = section < 0 ? name : "Section " + (section + 1) + " of " + name;
        return switch (action) {
            case "stop" -> "Stopped " + part + ". What stands stays, and Start goes on from there.";
            case "start" -> "Going on with " + part + ".";
            default -> part + " is next.";
        };
    }

    /** Ground that belongs to a base, for everybody who looks for a site. */
    List<StudioSite.Area> areas() {
        return store.bases().stream().filter(b -> !b.complete())
                .map(b -> new StudioSite.Area(b.x(), b.z(), b.width(), b.length())).toList();
    }

    boolean occupied(BlockPos origin, int w, int h, int l) {
        for (var b : store.bases()) if (!b.complete() && b.x() < origin.getX() + w && origin.getX() < b.x() + b.width()
                && b.z() < origin.getZ() + l && origin.getZ() < b.z() + b.length()
                && b.y() < origin.getY() + h && origin.getY() < b.y() + b.height()) return true;
        return false;
    }

    List<LiveSnapshot.Site> views() { return bases.stream().map(b -> LiveSnapshot.Site.of(b.view())).toList(); }
    List<String> reports() { return bases.stream().map(Megabase::report).toList(); }
    boolean running() { return bases.stream().anyMatch(b -> b.base().running()); }

    // ---- What a base asks for ----

    @Override public int now() { return clock; }
    @Override public int hands() { return hands; }
    @Override public int free() { return free; }

    @Override public CompletableFuture<MegabaseLoader.Outline> outline(MegabaseStore.Base base) {
        return loader.outline(base.file(), base.swaps(), SchematicRecipes.capture(server));
    }

    @Override public CompletableFuture<MegabaseLoader.Job> prepare(MegabaseStore.Base base, MegabasePlan.Step step, boolean floorLies, int[] drop) {
        return loader.job(base.file(), base.swaps(), SchematicRecipes.capture(server), step, floorLies, drop);
    }

    @Override public DistrictLayout.Chart ground() { return crews.ground(); }

    private SiteGrade.Lie lie(MegabaseStore.Base base, MegabasePlan plan, int section, int reach) {
        var s = plan.sections.get(section);
        var at = corner(base, s);
        return SiteGrade.read(crews.ground(), plan.footprint(section), s.width(), s.depth(), at.getX(), at.getY(), at.getZ(), reach);
    }

    @Override public boolean look(MegabaseStore.Base base, MegabasePlan.Section s) {
        var center = corner(base, s).offset(s.width() / 2, 0, s.depth() / 2);
        for (var agent : crews.able(center)) if (!crews.taken(agent)) {
            crews.look(agent, center);
            free--;
            return true;
        }
        return false;
    }

    @Override public Megabase.Work open(MegabaseStore.Base base, MegabasePlan.Section s, MegabaseLoader.Job job) {
        var origin = corner(base, s).below(job.deep());
        var center = corner(base, s).offset((s.width() - 1) / 2, 0, (s.depth() - 1) / 2);
        String reason = obstacle(base, s, List.of());
        if (reason != null) throw new IllegalStateException(reason);
        var hands = crews.able(center).stream().filter(a -> !crews.taken(a)).toList();
        if (hands.size() < CrewOrder.MIN) throw new IllegalStateException("Everybody is busy elsewhere");
        var plan = job.plan();
        var resume = archive.resume(plan.fingerprint, origin.getX(), origin.getY(), origin.getZ());
        var floor = archive.parts(MegabaseLoader.prefix(base.file(), job.step().section()), origin.getX(), origin.getZ())
                .stream().filter(r -> !r.fingerprint().equals(plan.fingerprint)).toList();
        if (resume == null && !job.laid().isEmpty()) {
            // The crew's own floor counts from the first moment. It is looked at again like every receipt.
            var temporary = floor.stream().flatMap(r -> r.temporary().stream()).limit(8192).toList();
            resume = new SchematicArchive.Site(plan.fingerprint, plan.name.length() > 64 ? plan.name.substring(0, 64) : plan.name,
                    origin.getX(), origin.getY(), origin.getZ(), plan.width(), plan.height(), plan.length(), plan.targets.size(),
                    SchematicArchive.encode(job.laid()), temporary, false);
            archive.record(resume);
        }
        var opened = crews.open(plan, origin, CrewOrder.plan(hands.subList(0, CrewOrder.MIN), hands, List.of()), resume);
        floor.forEach(archive::retire);
        return new Site(opened);
    }

    /** One section under construction, seen from the schedule. */
    private final class Site implements Megabase.Work {
        private final SchematicBuild job;
        Site(SchematicBuild job) { this.job = job; }
        @Override public boolean active() { return job.active(); }
        @Override public boolean built() { return job.built(); }
        @Override public int verified() { return job.verified(); }
        @Override public int total() { return job.total(); }
        @Override public int groundwork() { return job.groundwork(); }
        @Override public String trouble() { return job.trouble(); }
        @Override public int containers() { return job.containers(); }
        @Override public List<String> crew() { return job.snapshot().workers(); }
        @Override public Map<String, Integer> due() { return job.due(); }
        @Override public void pause() { if (job.active()) crews.pause(job); }
    }

    @Override public void save(MegabaseStore.Base base) { store.record(base); }

    @Override public void tell(MegabaseStore.Base base, String message, String status) {
        Olympus.LOG.info("event=megabase file={} status={} message=\"{}\"", base.file(), status, message);
        crews.tell(message, status);
    }

    @Override public int laid(MegabaseStore.Base base, MegabasePlan.Section s, int index) {
        var at = corner(base, s);
        return archive.parts(MegabaseLoader.prefix(base.file(), index), at.getX(), at.getZ()).stream()
                .mapToInt(r -> r.done().cardinality()).max().orElse(0);
    }

    @Override public void aside(MegabaseStore.Base base, int section, String why) {
        Olympus.LOG.info("event=megabase_aside file={} section={} tries={} reason=\"{}\"", base.file(), section, base.sections().get(section).tries(), why);
    }

    /** Shared chests near the base and the packs of everybody on it. */
    @Override public Map<String, Integer> stock(MegabaseStore.Base base) {
        var out = new HashMap<String, Integer>();
        var level = server.overworld();
        String world = level.dimension().identifier().toString();
        var middle = middle(base);
        double reach = REACH + Math.max(base.width(), base.length()) / 2.0;
        for (var chest : tasks.storage().entries()) {
            var at = chest.at();
            if (chest.crew() && at.dimension().equals(world) && Math.hypot(at.x() - middle.getX(), at.z() - middle.getZ()) <= reach)
                chest.credited().forEach((item, count) -> out.merge(item, count, Integer::sum));
        }
        for (var agent : crews.able(middle)) {
            var p = crews.body(agent);
            if (p == null || p.level() != level || p.getX() < base.x() - 8 || p.getX() > base.x() + base.width() + 8
                    || p.getZ() < base.z() - 8 || p.getZ() > base.z() + base.length() + 8) continue;
            for (int i = 0; i < 36; i++) {
                var stack = p.getInventory().getItem(i);
                if (!stack.isEmpty()) out.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(),
                        stack.getCount(), Integer::sum);
            }
        }
        return out;
    }

    @Override public void close() {
        bases.forEach(Megabase::close);
        loader.close();
        store.close();
    }
}
