package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Reuse reachable stations, or create a small side alcove off the line of travel. */
final class Workshop {
    private Workshop() {}

    /** What the crews know of their own stations, and who found no place for another. Server thread only. */
    static final SharedStations STATIONS = new SharedStations();
    static final WorkshopPause PAUSE = new WorkshopPause();
    /** Only keeps the log short. Nothing is decided by it. */
    private static final WorkshopPause REPORTED = new WorkshopPause();
    private static final Skill PROBE = new BuildRow.Settle();
    /** Those that a job has set down for itself. Server thread only, like all of these. */
    private static final PortableTables PORTABLE = new PortableTables();
    /** Tables that an interrupted job left standing, and since when. At most {@link SharedStations#LIMIT}. */
    private static final java.util.LinkedHashMap<SharedStations.Station, Integer> LEFT = new java.util.LinkedHashMap<>();
    /** The same tables on disk, so that a restart does not forget them. Null outside a session. */
    private static TableBook book;
    /** Whoever placed the table may still be about to use it. */
    static final int ABANDONED = 200;

    static void open(TableBook tables) {
        book = tables;
        LEFT.clear();
        PORTABLE.clear();
        for (var table : tables.tables()) {
            LEFT.putLast(table, 0);
            STATIONS.learn(table);
        }
    }

    /** After the last job has stopped, for that is when a table is left. */
    static void close() {
        if (book != null) book.close();
        book = null;
        LEFT.clear();
        PORTABLE.clear();
    }

    private static void keep() {
        if (book != null) book.write(java.util.List.copyOf(LEFT.keySet()));
    }

    /** A furnace or table that a crew set up or finished itself and that others may use. */
    static void learn(net.minecraft.world.level.Level level, BlockPos pos, boolean furnace) {
        STATIONS.learn(station(level, pos, furnace));
    }

    /** One that belongs to the drawing of a house. */
    static void learnIndoor(net.minecraft.world.level.Level level, BlockPos pos, boolean furnace) {
        STATIONS.learnIndoor(station(level, pos, furnace));
    }

    private static SharedStations.Station station(net.minecraft.world.level.Level level, BlockPos pos, boolean furnace) {
        return new SharedStations.Station(level.dimension().identifier().toString(), furnace, pos.getX(), pos.getY(), pos.getZ());
    }

    /** A portable table still stands here and nobody has it on a list. It is used by others and then taken down. */
    static void left(net.minecraft.world.level.Level level, BlockPos pos) {
        learn(level, pos, false);
        LEFT.putLast(table(level, pos), level.getServer().getTickCount());
        if (LEFT.size() > SharedStations.LIMIT) LEFT.pollFirstEntry();
        keep();
    }

    private static SharedStations.Station table(net.minecraft.world.level.Level level, BlockPos pos) { return station(level, pos, false); }

    private static void gone(SharedStations.Station table) {
        if (LEFT.remove(table) != null) keep();
        STATIONS.forget(table);
    }

    /** Hand the tables left on a building site for this long to its crew, which takes them down with its own scaffolding. */
    static void handOver(net.minecraft.world.level.Level level, int wait, java.util.function.Predicate<BlockPos> site,
                         java.util.function.Consumer<BlockPos> crew) {
        if (LEFT.isEmpty()) return;
        String here = level.dimension().identifier().toString();
        int now = level.getServer().getTickCount();
        LEFT.entrySet().removeIf(e -> {
            var pos = new BlockPos(e.getKey().x(), e.getKey().y(), e.getKey().z());
            if (!e.getKey().dimension().equals(here) || Math.abs(now - e.getValue()) < wait || !site.test(pos)) return false;
            crew.accept(pos);
            return true;
        });
        keep();
    }

    /** Pack up an abandoned table in sight, off every building site. Null when there is none. */
    static Skill tidy(Tasks tasks, EntityPlayerMPFake p) {
        if (LEFT.isEmpty() || !p.onGround() || !Farm.ready(p)
                || !MenuActions.hasRoom(p, new net.minecraft.world.item.ItemStack(Items.CRAFTING_TABLE))) return null;
        String here = p.level().dimension().identifier().toString();
        int now = p.level().getServer().getTickCount();
        var claims = tasks.claims();
        for (var e : java.util.List.copyOf(LEFT.entrySet())) {
            var pos = new BlockPos(e.getKey().x(), e.getKey().y(), e.getKey().z());
            if (!e.getKey().dimension().equals(here) || Math.abs(now - e.getValue()) < ABANDONED || p.blockPosition().distSqr(pos) > 16 * 16
                    || claims.inYard(pos) || claims.building(pos) || !Protection.permits(p, pos)) continue;
            var hit = Sight.ray(p, Vec3.atCenterOf(pos));
            if (hit == null) continue;
            if (!Sight.hits(hit, pos)) {
                // Seen through: somebody took it already.
                if (hit.getType() == HitResult.Type.MISS) gone(e.getKey());
                continue;
            }
            if (!p.level().getBlockState(pos).is(Blocks.CRAFTING_TABLE)) {
                gone(e.getKey());
                continue;
            }
            var job = new BenchJob(tasks, p.blockPosition().immutable(), p.getDirection(), "crafting_table", 1, null);
            if (!claims.acquire(p, pos, job)) continue;
            job.crafted = true;
            job.owner = p;
            job.placed = pos;
            return job;
        }
        return null;
    }

    /**
     * No cell here takes the crew's table, and there is no snow to clear either. The first time somebody else may stand better.
     * From the second time on the worker goes a few steps to other ground, at most {@link WorkshopPause#TRIPS} times before a pause.
     */
    static Skill elsewhere(Claims claims, EntityPlayerMPFake p) {
        var key = new WorkshopPause.Key(p.getUUID(), false);
        int now = p.level().getServer().getTickCount();
        if (PAUSE.waiting(key, now) || !PAUSE.again(key)) return null;
        if (PAUSE.travel(key, now)) return new StationTrip(claims, "crafting_table", "no free cell beside the worker", key, false);
        PAUSE.refused(key, now, p.getBlockX(), p.getBlockZ());
        return null;
    }

    /** The crew's table has a place here. The next refusal is a first one again. */
    static void placed(EntityPlayerMPFake p) { PAUSE.cleared(new WorkshopPause.Key(p.getUUID(), false)); }

    /** A crew member found no cell for the crew's own table. One line for each place, and there again after growing pauses. */
    static void benchless(Claims claims, EntityPlayerMPFake p, StationRefusal refused) {
        var key = new WorkshopPause.Key(p.getUUID(), false);
        int now = p.level().getServer().getTickCount();
        if (REPORTED.waiting(key, now) && REPORTED.here(key, p.getBlockX(), p.getBlockZ())) return;
        int pause = REPORTED.refused(key, now, p.getBlockX(), p.getBlockZ());
        Olympus.LOG.info("event=workshop_refused agent={} item=crafting_table at={} yard={} cells=\"{}\" quiet={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), claims.inYard(p.blockPosition()), refused.text(), pause);
    }

    /** Nobody else is using or approaching this furnace. A table is free for everybody until somebody takes it down. */
    static boolean free(Claims claims, EntityPlayerMPFake p, BlockPos pos, boolean furnace) {
        boolean free = furnace ? claims.acquire(p, pos, PROBE) : claims.bench(p, pos, PROBE);
        claims.release(PROBE);
        return free;
    }

    /** The crews' own stations beyond view that this worker may use now, the nearest first. */
    static java.util.stream.Stream<BlockPos> known(Claims claims, EntityPlayerMPFake p, boolean furnace, boolean houses) {
        var at = p.blockPosition();
        return STATIONS.near(p.level().dimension().identifier().toString(), furnace, houses, at.getX(), at.getY(), at.getZ(),
                p.level().getServer().getTickCount()).stream().map(s -> new BlockPos(s.x(), s.y(), s.z()))
                .filter(pos -> Protection.permits(p, pos) && (furnace || !beyond(p, pos)) && free(claims, p, pos, furnace));
    }

    /** The crew has a table in the open near this worker, and somebody else is at it just now. */
    static boolean taken(Claims claims, EntityPlayerMPFake p) {
        var at = p.blockPosition();
        return STATIONS.near(p.level().dimension().identifier().toString(), false, false, at.getX(), at.getY(), at.getZ(),
                p.level().getServer().getTickCount()).stream().map(s -> new BlockPos(s.x(), s.y(), s.z()))
                .anyMatch(pos -> Protection.permits(p, pos) && !free(claims, p, pos, false));
    }

    /** A walk to one of them in the open, or null. */
    static Skill shared(Claims claims, EntityPlayerMPFake p, boolean furnace) { return shared(claims, p, furnace, at -> true); }

    /** @param worth the ones that are worth the way */
    static Skill shared(Claims claims, EntityPlayerMPFake p, boolean furnace, java.util.function.Predicate<BlockPos> worth) { return shared(claims, p, furnace, worth, at -> 0); }

    /** @param way what a walk by way of each of them costs. Among equal ones the nearest is taken */
    static Skill shared(Claims claims, EntityPlayerMPFake p, boolean furnace, java.util.function.Predicate<BlockPos> worth, java.util.function.ToDoubleFunction<BlockPos> way) {
        var pos = p.onGround() ? known(claims, p, furnace, false).filter(worth).min(java.util.Comparator.comparingDouble(way)).orElse(null) : null;
        return pos == null ? null : new StationVisit(claims, station(p.level(), pos, furnace));
    }

    /**
     * No place was found for one a short while ago, and the worker is still there or on a building site. Another try
     * would end the same way, so whoever asks does something else first.
     */
    static boolean waiting(Claims claims, EntityPlayerMPFake p, boolean furnace) {
        var key = new WorkshopPause.Key(p.getUUID(), furnace);
        PAUSE.at(key, p.getBlockX(), p.getBlockZ());
        return PAUSE.waiting(key, p.level().getServer().getTickCount())
                && (claims.inYard(p.blockPosition()) || PAUSE.here(key, p.getBlockX(), p.getBlockZ()));
    }

    static BlockPos visible(EntityPlayerMPFake p, Block type) {
        return visible(p, type, type == Blocks.CRAFTING_TABLE
                ? pos -> !beyond(p, pos) && !PORTABLE.closed(table(p.level(), pos), p.getUUID()) : pos -> true);
    }

    /** This one has just looked for a way to that bench in vain. At a lodge of the 25th somebody with forty-six stones tried six times in a row. */
    static void missed(EntityPlayerMPFake p, BlockPos bench) {
        PAUSE.missed(p.getUUID(), bench.getX(), bench.getY(), bench.getZ(), p.level().getServer().getTickCount());
    }

    private static boolean beyond(EntityPlayerMPFake p, BlockPos bench) {
        return PAUSE.beyond(p.getUUID(), bench.getX(), bench.getY(), bench.getZ(), p.level().getServer().getTickCount());
    }

    static BlockPos withinReach(EntityPlayerMPFake p, Block type, java.util.function.Predicate<BlockPos> eligible) {
        var here = p.blockPosition();
        int reach = type == Blocks.CRAFTING_TABLE ? 2 : 4;
        for (int radius = 0; radius <= reach; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy : HEIGHTS) {
                        var pos = here.offset(dx, dy, dz);
                        if (p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 4.3 * 4.3) continue;
                        if (Sight.sees(p, pos) && p.level().getBlockState(pos).is(type)
                                && Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0)
                                && eligible.test(pos)) return pos;
                    }
                }
            }
        }
        return null;
    }

    static BlockPos visible(EntityPlayerMPFake p, Block type, java.util.function.Predicate<BlockPos> eligible) {
        var close = withinReach(p, type, eligible);
        if (close != null || type != Blocks.CRAFTING_TABLE && type != Blocks.FURNACE
                && type != Blocks.STONECUTTER) return close;
        var here = p.blockPosition();
        // Search the horizon at several angles. Inspect only the first exposed block on each
        // ray, including tables left by earlier crews. Workbench will walk into reach.
        var eye = p.getEyePosition();
        BlockPos best = null;
        double nearest = 8.5 * 8.5;
        for (int pitch : BEARINGS) {
            for (int yaw = 0; yaw < 360; yaw += pitch >= 30 ? 12 : 6) {
                var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(9)));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos();
                if (Math.abs(pos.getY() - here.getY()) > (type == Blocks.FURNACE ? 3 : 1)
                        || !p.level().getBlockState(pos).is(type)) continue;
                var distance = eye.distanceToSqr(Vec3.atCenterOf(pos));
                if (distance < nearest && Protection.permits(p, pos) && Sight.sees(p, pos) && eligible.test(pos)) {
                    best = pos.immutable();
                    nearest = distance;
                }
            }
        }
        return best;
    }

    private static final int[] BEARINGS = {1, 10, 18, 30, 42};
    private static final int[] HEIGHTS = {0, -1, 1};

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, int times) {
        return craft(tasks, p, forward, recipe, times, null);
    }

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, int times, MineTrail trail) {
        if (!Craft.needsTable(recipe)) return new Craft(recipe, times);
        return new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, times, trail);
    }

    /** Two tools at one bench, so that nobody sets it up and packs it twice. The second one is left out when the pack does not pay for it. */
    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, String second) {
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, 1, null);
        job.second = second;
        return job;
    }

    static Skill rockPick(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, "stone_pickaxe", 1, trail);
        job.rockPick = true;
        return job;
    }

    /** Procurement specifically needs stone for ore. */
    static Skill escapePick(Tasks tasks, EntityPlayerMPFake p, Direction forward) {
        return p.getHealth() > 6 ? portablePick(tasks, p, forward, "stone_pickaxe", false) : null;
    }

    /** The same with the bench in a cell that the caller has chosen, or null when the pack does not pay for it. */
    static Skill pickAt(Tasks tasks, EntityPlayerMPFake p, BlockPos cell) {
        return p.getHealth() > 6 ? portablePick(tasks, p, "stone_pickaxe", false, () -> cell) : null;
    }

    /** A table that this worker has set up and not taken down. Finishes the craft it was for, or only packs it when the recipe is null. */
    static Skill own(Tasks tasks, EntityPlayerMPFake p, BlockPos table, String recipe) {
        if (!Sight.sees(p, table) || !p.level().getBlockState(table).is(Blocks.CRAFTING_TABLE) || !Protection.permits(p, table)) return null;
        var job = new BenchJob(tasks, p.blockPosition().immutable(), p.getDirection(), recipe == null ? "crafting_table" : recipe, 1, null);
        if (!tasks.claims().acquire(p, table, job)) return null;
        job.crafted = recipe == null;
        job.emergency = true;
        job.owner = p;
        job.placed = job.fixedSpot = table;
        return job;
    }

    /** A wounded miner can use wood to get back out of a stone stair.
     * Only use the bench, sticks and materials already in the pack. */
    static Skill rescuePick(Tasks tasks, EntityPlayerMPFake p, Direction forward, boolean allowSpace) {
        var stone = portablePick(tasks, p, forward, "stone_pickaxe", allowSpace);
        return stone != null ? stone : portablePick(tasks, p, forward, "wooden_pickaxe", allowSpace);
    }

    /** The bench and the sticks a pickaxe is still short of, one craft at a time and out of carried wood. Null when nothing is or can be. */
    static Skill handle(Tasks tasks, EntityPlayerMPFake p) {
        var bag = p.getInventory();
        boolean bench = bag.countItem(Items.CRAFTING_TABLE) > 0, sticks = bag.countItem(Items.STICK) >= 2;
        if (bench && sticks) return null;
        int logs = 0, planks = 0;
        for (var stack : bag.getNonEquipmentItems()) {
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (stack.is(net.minecraft.tags.ItemTags.PLANKS)) planks = Math.max(planks, stack.getCount());
            else if (stack.is(net.minecraft.tags.ItemTags.LOGS) && CraftPlan.logFamily(FieldTools.id(stack)) != null) logs += stack.getCount();
        }
        int need = (bench ? 0 : 4) + (sticks ? 0 : 2);
        if (planks < need) return logs * 4 + planks >= need && logs > 0 ? tasks.craft("planks", 1) : null;
        return bench ? tasks.craft("sticks", 1) : tasks.craft("crafting_table", 1);
    }

    /** A hungry resident cannot chase a distant table. Borrow a verified
     * bench at hand or place a paid one on the adjacent dry tile. */
    static Skill rescueBread(Tasks tasks, EntityPlayerMPFake p) {
        var bag = p.getInventory();
        if (bag.countItem(Items.WHEAT) < 3 || bag.getFreeSlot() < 0
                && !(bag.countItem(Items.WHEAT) == 3 && bag.countItem(Items.CRAFTING_TABLE) == 1)) return null;
        var close = withinReach(p, Blocks.CRAFTING_TABLE, ignored -> true);
        if (close != null) return new Workbench(tasks.claims(), new Craft("bread", 1), close, null);
        if (p.getInventory().countItem(Items.CRAFTING_TABLE) == 0
                && CraftPlan.prepare("crafting_table", 1, 2, MenuActions.inventory(p)).isEmpty()) return null;
        var spot = temporaryBench(tasks, p, p.getDirection());
        if (spot == null) return null;
        var job = new BenchJob(tasks, p.blockPosition().immutable(), p.getDirection(), "bread", 1, null);
        job.fixedSpot = spot;
        job.emergency = true;
        return job;
    }

    private static Skill portablePick(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, boolean allowSpace) {
        return portablePick(tasks, p, recipe, allowSpace, () -> temporaryBench(tasks, p, forward));
    }

    private static Skill portablePick(Tasks tasks, EntityPlayerMPFake p, String recipe, boolean allowSpace, java.util.function.Supplier<BlockPos> place) {
        var bag = p.getInventory();
        if (bag.countItem(Items.CRAFTING_TABLE) == 0 || bag.countItem(Items.STICK) < 2
                || FieldTools.redundant(p, recipe)
                || CraftPlan.prepare(recipe, 1, 3, MenuActions.inventory(p)).isEmpty()) return null;
        var cell = place.get();
        if (cell == null) return null;
        // Only make space after verifying both the recipe and a dry place
        // for the bench. Outside an urgent climb an ordinary full pack waits.
        boolean packed = bag.getFreeSlot() < 0;
        if (packed && (!allowSpace || !new MineSpace().clearForPick(p, tasks))) return null;
        var job = new BenchJob(tasks, p.blockPosition().immutable(), p.getDirection(), recipe, 1, null);
        job.fixedSpot = cell;
        job.emergency = true;
        if (packed) job.waitForToss = 10;
        return job;
    }

    static BlockPos temporaryBench(Tasks tasks, EntityPlayerMPFake p, Direction forward) {
        // A one-wide stair has no level side alcove. The previous, lower
        // tread often has a visible top face. Only borrow a dry empty cell.
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise(), forward.getOpposite(), forward}) {
            // A snapped pick during descent leaves the previous tread one block higher.
            for (int down : new int[]{0, 1, -1}) {
                var cell = p.blockPosition().relative(side).below(down);
                if (tasks.claims().building(cell) || tasks.claims().inYard(cell) || !Protection.permits(p, cell)
                        || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(cell))
                        || Place.support(p, cell, true) == null || !p.level().getBlockState(cell).isAir()
                        || Place.occupied(p, cell)) continue;
                return cell;
            }
        }
        return null;
    }

    /** Requests: craft one tool for a player, at a visible or portable table. See {@link Craft#gift}. */
    static Skill gift(Tasks tasks, EntityPlayerMPFake p, Direction forward, String recipe, MineTrail trail) {
        if (!Craft.needsTable(recipe)) return Craft.gift(recipe);
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, recipe, 1, trail);
        job.gift = true;
        return job;
    }

    static Skill craft(Tasks tasks, EntityPlayerMPFake p, Direction forward, FrameKit.Batch batch) {
        if (!Craft.needsTable(batch.recipe())) return new Craft(batch);
        var job = new BenchJob(tasks, p.blockPosition().immutable(), forward, batch.recipe(), batch.times(), null);
        job.exact = batch;
        return job;
    }

    /** A table may be packed only by the same uninterrupted job that placed it. */
    static final class BenchJob extends JobSteps {
        private final Tasks tasks;
        private final BlockPos home;
        private final Direction forward;
        private final String recipe;
        private final int times;
        private final MineTrail trail;
        private FrameKit.Batch exact;
        private boolean gift;
        private boolean rockPick;
        /** One more tool while the bench stands there. */
        private String second;
        private BlockPos fixedSpot;
        private boolean emergency;
        private int waitForToss;
        private BlockPos cacheTable, cacheChest;
        private boolean chestPlaced;
        private EntityPlayerMPFake owner;
        private BlockPos placed;
        private BlockPos candidate;
        private boolean crafted;
        private boolean recovered;
        private boolean returned;
        /** Tries to pack the table. */
        private static final int PACKS = 4;
        private int preparations, packs;
        private MineSpace baySpace;
        private boolean benchReady;
        private boolean banked;

        boolean banked() { return banked; }

        /** The casting job has already witnessed a dry empty spot. Borrow
         * exactly that cell and pack the table again, with no recess cut. */
        static Skill bucket(Tasks tasks, BlockPos home, BlockPos spot) {
            var job = new BenchJob(tasks, home, Direction.NORTH, "bucket", 1, null);
            job.fixedSpot = spot;
            return job;
        }

        /** Two verified recesses let a miner with a shield install a newly
         * crafted chest before picking the table back up into its freed slot. */
        static Skill cache(Tasks tasks, BlockPos home, Direction forward, MineTrail trail,
                           BlockPos table, BlockPos chest) {
            return cache(tasks, home, forward, trail, table, chest, null);
        }

        /** Same paid chest and bench sequence, limited to a table the
         * injured resident can pack without walking to a distant station. */
        static Skill pantry(Tasks tasks, BlockPos home, BlockPos table, BlockPos chest) {
            if (home.distSqr(table) > 2) throw new IllegalArgumentException("Distant recovery bench");
            var job = new BenchJob(tasks, home, Direction.NORTH, "chest", 1, null);
            job.cacheTable = table;
            job.fixedSpot = table;
            job.cacheChest = chest;
            job.emergency = true;
            return job;
        }

        static Skill cache(Tasks tasks, BlockPos home, Direction forward, MineTrail trail,
                           BlockPos table, BlockPos chest, MineSpace baySpace) {
            var job = new BenchJob(tasks, home, forward, "chest", 1, trail);
            job.baySpace = baySpace;
            job.cacheTable = table;
            job.cacheChest = chest;
            return job;
        }

        private BenchJob(Tasks tasks, BlockPos home, Direction forward, String recipe, int times, MineTrail trail) {
            this.trail = trail;
            this.tasks = tasks;
            this.home = home;
            this.forward = forward;
            this.recipe = recipe;
            this.times = times;
        }

        @Override String name() { return crafted && !recovered && placed != null ? "packing workbench" : "crafting " + recipe; }
        @Override public String skillName() { return "craft"; }

        /** A table this job placed and did not pack up, for example after a failed craft. */
        BlockPos left() { return placed != null && !recovered ? placed : null; }

        boolean escaping() { return emergency; }

        boolean owns(EntityPlayerMPFake actor, BlockPos pos) {
            return actor == owner && pos.equals(placed) && !recovered
                    && !tasks.claims().building(pos) && (!tasks.claims().inYard(pos) || tasks.claims().ownPath(pos, actor.getUUID()));
        }

        @Override Skill next(EntityPlayerMPFake actor) {
            if (waitForToss > 0) {
                waitForToss--;
                return new BuildRow.Settle();
            }
            if (cacheTable != null && (placed == null || crafted && !chestPlaced)) {
                var target = crafted ? cacheChest : cacheTable;
                if (!actor.blockPosition().equals(home) || tasks.claims().building(target)
                        || tasks.claims().inYard(target) || Place.support(actor, target, true) == null
                        || !actor.level().getBlockState(target).isAir()) return fail("mine bay no longer clear");
                if (crafted) return tasks.place("chest", cacheChest);
                if (actor.getInventory().countItem(Items.CRAFTING_TABLE) == 0)
                    return tasks.craft("crafting_table", 1);
                candidate = cacheTable;
                return tasks.place("crafting_table", candidate);
            }
            if (baySpace != null && !benchReady) {
                benchReady = true;
                return baySpace.prepare(home);
            }
            if (baySpace != null && chestPlaced) {
                var deposit = baySpace.deposit(actor, tasks, cacheChest);
                baySpace = null;
                if (deposit != null) return deposit;
            }
            if (escaping() && recovered && !returned && actor.getBlockY() < home.getY() - 1) {
                returned = true;
                return Walk.climbToSafety(fixedSpot);
            }
            if (crafted && second != null) {
                var more = second;
                second = null;
                var bench = placed != null ? placed : visible(actor, Blocks.CRAFTING_TABLE);
                if (bench != null && CraftPlan.prepare(more, 1, 3, MenuActions.inventory(actor)).isPresent())
                    return new Workbench(tasks.claims(), new Craft(more, 1), bench, this);
            }
            if (crafted && placed == null && !returned && actor.blockPosition().distSqr(home) > 4) {
                returned = true;
                return new Walk(home, 1.25);
            }
            if (crafted) return placed != null && !recovered ? Gather.pack(tasks.claims(), placed, this) : null;
            if (++preparations > 8) return fail("cannot prepare portable workbench");
            if (fixedSpot != null && placed == null) {
                candidate = fixedSpot;
                if (!actor.blockPosition().equals(home) || tasks.claims().building(candidate)
                        || tasks.claims().inYard(candidate) || Place.support(actor, candidate, true) == null
                        || !actor.level().getBlockState(candidate).isAir()) return fail("portable bench lost its footing");
                return tasks.place("crafting_table", candidate);
            }
            var table = placed != null ? placed : visible(actor, Blocks.CRAFTING_TABLE);
            if (table != null) return new Workbench(tasks.claims(),
                    exact != null ? new Craft(exact) : gift ? Craft.gift(recipe)
                            : rockPick ? Craft.rockPick() : new Craft(recipe, times), table, this);
            var step = installation(tasks, actor, forward, false, trail);
            candidate = step.placement();
            if (step.looks()) preparations--;
            // Nobody walks off to set up a table for a craft that cannot be paid.
            if (candidate != null || step.action() instanceof StationTrip) {
                var stock = MenuActions.inventory(actor);
                if (CraftPlan.prepare(recipe, times, 3, exact == null ? stock : exact.inputs(stock)).isEmpty())
                    return fail("insufficient ingredients for " + recipe);
            }
            return step.action();
        }

        /** Its own table stays this job's until it is packed. Whoever was in the way there is gone a moment later. */
        @Override boolean recover(EntityPlayerMPFake actor, Skill failed) {
            // The first tool is there. The second one is not worth a try more.
            if (failed instanceof Workbench && crafted) return true;
            if (!(failed instanceof Gather) || left() == null) return false;
            if (actor.level().getBlockState(placed).is(Blocks.CRAFTING_TABLE)) return ++packs < PACKS;
            // It is down, and somebody else has it or it rolled away. What it was for is made all the same. A miner's chest and a rescue go by their own rules.
            if (!crafted || cacheTable != null || emergency) return false;
            recovered = true;
            PORTABLE.over(table(actor.level(), placed), actor.getUUID());
            gone(table(actor.level(), placed));
            Olympus.LOG.info("event=workbench_lost agent={} recipe={} at={} reason=\"{}\"", actor.getScoreboardName(), recipe, placed.toShortString(), failed.detail());
            return true;
        }

        @Override void completed(EntityPlayerMPFake actor, Skill child) {
            if (child instanceof Place && crafted && cacheChest != null) {
                chestPlaced = true;
                if (!tasks.storage().owns(actor, cacheChest)) fail("missing chest receipt");
            } else if (child instanceof AtBlock && chestPlaced) {
                banked = true;
            } else if (child instanceof Place && candidate != null) {
                // Place confirms both the resulting block and the one-item inventory debit.
                // It stands there and is this job's to take down, whoever claimed the cell.
                owner = actor;
                placed = candidate;
                PORTABLE.placed(table(actor.level(), placed), actor.getUUID());
                if (!tasks.claims().acquire(actor, candidate, this)) fail("new workbench claimed");
            } else if (child instanceof Workbench) {
                crafted = true;
                if (placed == null) tasks.claims().release(this);
            } else if (child instanceof Gather) {
                recovered = true;
                PORTABLE.over(table(actor.level(), placed), actor.getUUID());
                gone(table(actor.level(), placed));
                Olympus.LOG.info("event=workbench_packed agent={} recipe={}", actor.getScoreboardName(), recipe);
            }
        }

        @Override public void stop(EntityPlayerMPFake actor) {
            super.stop(actor);
            tasks.claims().release(this);
            if (placed != null) PORTABLE.over(table(actor.level(), placed), actor.getUUID());
            if (left() != null && actor.level().getBlockState(placed).is(Blocks.CRAFTING_TABLE)) Workshop.left(actor.level(), placed);
            owner = null;
        }
    }

    record Installation(Skill action, BlockPos placement) {
        /** Not chosen yet. The same choice goes on in the next tick. */
        boolean looks() { return this == LOOKS; }
    }

    /** Whether somebody loses the way out by it is asked for one place a tick, see {@link AisleTurns}. */
    private static final class Turn {
        private boolean waits;

        boolean free(Claims claims, EntityPlayerMPFake p, BlockPos spot, boolean furnace) {
            var pens = waits ? null : claims.pens(p, spot, p.blockPosition(), furnace);
            waits = pens == null;
            return Boolean.FALSE.equals(pens);
        }
    }

    private static final Installation LOOKS = new Installation(new Skill() {
        @Override public Outcome tick(EntityPlayerMPFake p) { return Outcome.SUCCESS; }
        @Override public String detail() { return "looking for a place beside the furnaces"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }, null);

    /** Chooses until it has something to do, as one step of whoever asked for it. */
    private static final class Choice extends JobSteps {
        private final java.util.function.Function<EntityPlayerMPFake, Installation> installs;
        private boolean chosen;

        Choice(java.util.function.Function<EntityPlayerMPFake, Installation> installs) { this.installs = installs; }

        @Override String name() { return "furnace"; }
        @Override public String skillName() { return "installing"; }
        @Override Skill next(EntityPlayerMPFake p) {
            if (chosen) return null;
            var next = installs.apply(p);
            chosen = !next.looks();
            return next.action();
        }
    }

    static Installation fieldOven(Tasks tasks, EntityPlayerMPFake p) {
        return fieldOven(tasks, p, p.getDirection(), null);
    }

    static Installation fieldOven(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        return installation(tasks, p, forward, true, trail);
    }

    /**
     * The same for a furnace of the crew, along the edge of its yard: the path in front of it stays free, and everybody passes there. The
     * first step is a walk to that edge. Where it has no dry ground in sight the furnace goes anywhere.
     */
    static Skill siteFurnace(Tasks tasks, EntityPlayerMPFake p) {
        if (tasks.claims().lane(p.blockPosition(), p.getUUID()) || PAUSE.rimless(p.getUUID(), p.level().getServer().getTickCount()) || !p.level().canSeeSky(p.blockPosition()))
            return furnace(tasks, p, p.getDirection(), null);
        return new StationTrip(tasks.claims(), "furnace", "not at the yard", new WorkshopPause.Key(p.getUUID(), true), true);
    }

    static Skill furnace(Tasks tasks, EntityPlayerMPFake p, Direction forward, MineTrail trail) {
        var first = fieldOven(tasks, p, forward, trail);
        return first.looks() ? new Choice(actor -> fieldOven(tasks, actor, forward, trail)) : first.action();
    }

    // A furnace flush with the yard leaves a one-block pit when packed.
    // Keep portable stations out from under visible low wooden eaves.
    private static boolean underEave(EntityPlayerMPFake p, BlockPos spot) {
        var hit = Sight.ray(p, Vec3.atBottomCenterOf(spot).add(0, 3.1, 0), 5);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.DOWN)
            return false;
        var cap = hit.getBlockPos();
        if (!cap.equals(spot.above(2)) && !cap.equals(spot.above(3)) || !Protection.permits(p, cap)) return false;
        var state = p.level().getBlockState(cap);
        return state.is(net.minecraft.tags.BlockTags.WOODEN_SLABS) || state.is(net.minecraft.tags.BlockTags.PLANKS);
    }

    /** Whose ground this is, when a station may not stand on it. */
    private static StationRefusal.Cause closed(Tasks tasks, EntityPlayerMPFake p, BlockPos pos, boolean furnace) {
        // A furnace stays. The bench goes back into the pack at once, so it may stand on the path round the crew's own house.
        if (tasks.claims().inYard(pos) && (furnace || !tasks.claims().ownPath(pos, p.getUUID()))) return StationRefusal.Cause.YARD;
        if (tasks.claims().building(pos)) return StationRefusal.Cause.BUILDING;
        if (!Protection.permits(p, pos)) return StationRefusal.Cause.PROTECTED;
        if (p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))) return StationRefusal.Cause.BODY;
        // Somebody works there. At a lodge of the 25th the third furnace was refused at the same cell sixteen times in a row for that.
        if (tasks.claims().inUse(p, pos)) return StationRefusal.Cause.OCCUPIED;
        // One beside the other along the yard, and nobody has to get behind one of them.
        if (furnace && tasks.claims().misplaced(p, pos) instanceof StationRefusal.Cause cause) return cause;
        if (furnace && (tasks.claims().loads.shuts(SiteKiln.cell(pos)) || tasks.claims().lane(p.blockPosition(), p.getUUID()) && !tasks.claims().rim(pos)))
            return StationRefusal.Cause.ROW;
        return furnace && underEave(p, pos) ? StationRefusal.Cause.EAVE : null;
    }

    /** Ticks without coming nearer to the middle of the own cell after which that is given up. */
    private static final int LEANS = 100;

    /**
     * The ground under the middle of the body. Whoever stands on the edge of a table or a furnace hangs over the cell beside it. In a world with ten minutes of
     * life somebody with two furnaces in the pack walked to the air over the path for 600 ticks. Two blocks right below the worker.
     */
    private static BlockPos under(EntityPlayerMPFake p) {
        var at = p.blockPosition();
        for (int i = 0; i < 2 && p.level().getBlockState(at.below()).getCollisionShape(p.level(), at.below()).isEmpty(); i++) at = at.below();
        return at;
    }

    /** The next place along the row of the crew's furnaces that the arm gets to from here, or null. Fourteen cells at most, see {@link RowReach}. */
    private static BlockPos inRow(Tasks tasks, EntityPlayerMPFake p, Turn turn) {
        var claims = tasks.claims();
        var here = p.blockPosition();
        if (!claims.lane(here, p.getUUID())) return null;
        for (var out : Direction.Plane.HORIZONTAL)
            if (claims.rim(here.relative(out)) && along(tasks, p, out, front -> claims.lane(front, p.getUUID()), spot -> turn.free(claims, p, spot, true)) instanceof BlockPos spot) return spot;
        return null;
    }

    /** The next place of a row that stands on this side of the worker. @param path where people may stand in front of it, @param free asked last of all */
    static BlockPos along(Tasks tasks, EntityPlayerMPFake p, Direction out, java.util.function.Predicate<BlockPos> path, java.util.function.Predicate<BlockPos> free) {
        var here = p.blockPosition();
        var terrain = new NavigationTerrain(p);
        var along = out.getClockWise();
        var floors = new Integer[2][RowReach.SIDE];
        for (int way = 0; way < 2; way++) for (int i = 0; i < RowReach.SIDE; i++) {
            var front = here.relative(along, way == 0 ? i + 1 : -i - 1);
            var floor = path.test(front) ? terrain.at(new NavigationRoute.Cell(front.getX(), front.getZ())) : null;
            floors[way][i] = floor == null || !floor.usable() ? null : (int) Math.floor(floor.y());
        }
        int[] open = {RowReach.open(here.getY(), floors[0]), RowReach.open(here.getY(), floors[1])};
        for (var next : RowReach.SPOTS) {
            int side = Math.abs(next.along()), way = next.along() > 0 ? 0 : 1;
            if (side > 0 && side > open[way]) continue;
            var spot = here.relative(out).relative(along, next.along()).atY((side == 0 ? here.getY() : floors[way][side - 1]) + next.up());
            if (closed(tasks, p, spot, true) == null && !Place.occupied(p, spot) && Place.bare(p, spot) && Place.support(p, spot, true) != null && free.test(spot)) return spot;
        }
        return null;
    }

    private static Place set(Tasks tasks, String item, BlockPos at, boolean furnace, MineTrail trail) {
        var place = tasks.place(item, at);
        if (furnace) place.portableKiln();
        return trail == null ? place.leavesWay() : place;
    }

    private static Installation installation(Tasks tasks, EntityPlayerMPFake p, Direction forward, boolean furnace, MineTrail trail) {
        String item = furnace ? "furnace" : "crafting_table";
        if (p.getInventory().countItem(furnace ? Items.FURNACE : Items.CRAFTING_TABLE) == 0)
            return new Installation(tasks.craft(item, 1), null);
        Excavate recess = null;
        BlockPos drift = null;
        var refused = new StationRefusal();
        var turn = new Turn();
        var key = new WorkshopPause.Key(p.getUUID(), furnace);
        // Under the open sky there is no tunnel and no way back that a furnace could block.
        boolean open = trail == null && p.level().canSeeSky(p.blockPosition());
        if (furnace && trail == null && inRow(tasks, p, turn) instanceof BlockPos spot) {
            PAUSE.cleared(key);
            return new Installation(tasks.place(item, spot).portableKiln().leavesWay(), spot);
        }
        if (turn.waits) return LOOKS;
        for (var side : new Direction[]{forward.getClockWise(), forward.getCounterClockWise(), forward, forward.getOpposite()}) {
            if (furnace && !open && side.getAxis() == forward.getAxis()) continue;
            var pos = p.blockPosition().relative(side);
            // A mine can turn. The nominal heading alone cannot identify the stairs we came down.
            // Protect the support, feet and head of every recorded step from a permanent kiln.
            if (trail != null && (trail.tread(pos) || trail.tread(pos.above())
                    || furnace && (trail.tread(pos.below()) || trail.tread(pos.below(2))))) {
                refused.count(StationRefusal.Cause.RETURN);
                continue;
            }
            var closed = closed(tasks, p, pos, furnace);
            if (closed != null) {
                refused.count(closed);
                continue;
            }
            var upper = pos.above();
            if (Sight.sees(p, upper)) {
                refused.count(StationRefusal.Cause.FOOTING);
                if (side.getAxis() == forward.getAxis()) continue;
                var cap = p.level().getBlockState(upper);
                if (!tasks.claims().building(upper) && Protection.permits(p, upper)
                        && Excavate.allowed(cap)
                        && (Excavate.brush(cap) || Excavate.soil(cap) || Excavate.pick(p, cap) >= 0)) {
                    recess = new Excavate(tasks.claims(), upper, cap, Vec3.atCenterOf(upper));
                }
                continue;
            }
            var point = Vec3.atCenterOf(pos);
            var hit = Sight.ray(p, point);
            if (hit == null) continue;
            // Short grass is no obstacle. At a lodge of the 26th five of the first ten places beside the path had some, and people went ten blocks on with the furnace.
            if (!Place.occupied(p, pos) && ((hit.getType() == HitResult.Type.MISS || Sight.hits(hit, pos)) && Place.bare(p, pos)
                    && Place.support(p, pos, true) != null || Place.stationSnow(p, pos) != null)) {
                if (trail == null && !turn.free(tasks.claims(), p, pos, furnace)) {
                    if (turn.waits) return LOOKS;
                    refused.count(StationRefusal.Cause.WAY);
                    continue;
                }
                PAUSE.cleared(key);
                return new Installation(set(tasks, item, pos, furnace, trail), pos);
            }
            refused.count(Place.occupied(p, pos) ? StationRefusal.Cause.OCCUPIED : StationRefusal.Cause.FOOTING);
            if (Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, .06, 0)), pos)
                    && p.level().getBlockState(pos).is(Blocks.SNOW) && !Place.occupied(p, pos)) drift = pos;
            // Keep the return route clear. Only side walls may be excavated.
            if (side.getAxis() == forward.getAxis()) continue;
            if (!Sight.hits(hit, pos)) continue;
            var state = p.level().getBlockState(pos);
            if (Excavate.allowed(state)
                    && (Excavate.brush(state) || Excavate.soil(state) || Excavate.pick(p, state) >= 0)) {
                recess = new Excavate(tasks.claims(), pos, state, point);
            }
        }
        if (!furnace || recess == null) {
            // A worker can be squeezed between trees or standing at the edge of a yard.
            // Check dry diagonals and the next tread before excavating a new alcove.
            var terrain = new NavigationTerrain(p);
            for (var side : Direction.Plane.HORIZONTAL) {
                for (var cell : new BlockPos[]{p.blockPosition().relative(side).relative(side.getClockWise()),
                        p.blockPosition().relative(side, 2)}) {
                    // A survey takes any snow for an obstacle. One seen layer on level ground carries a station.
                    var spot = Place.stationSnow(p, cell) != null ? cell : null;
                    if (spot == null) {
                        var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
                        if (!floor.usable() || floor.y() != Math.floor(floor.y())) {
                            refused.count(StationRefusal.Cause.FOOTING);
                            continue;
                        }
                        spot = new BlockPos(cell.getX(), (int) floor.y(), cell.getZ());
                    }
                    if (furnace) {
                        // Keep kilns outside the tunnel and every recorded return step, even on a bend.
                        if (!open && (spot.getX() == p.getBlockX() || spot.getZ() == p.getBlockZ())
                                || trail != null && (trail.tread(spot) || trail.tread(spot.above())
                                || trail.tread(spot.below()) || trail.tread(spot.below(2)))) continue;
                    }
                    var closed = closed(tasks, p, spot, furnace);
                    if (closed != null) {
                        refused.count(closed);
                        continue;
                    }
                    if (Place.occupied(p, spot)) refused.count(StationRefusal.Cause.OCCUPIED);
                    else if (Place.support(p, spot, true) != null && Place.bare(p, spot)
                            || Place.stationSnow(p, spot) != null) {
                        if (trail == null && !turn.free(tasks.claims(), p, spot, furnace)) {
                            if (turn.waits) return LOOKS;
                            refused.count(StationRefusal.Cause.WAY);
                            continue;
                        }
                        PAUSE.cleared(key);
                        return new Installation(set(tasks, item, spot, furnace, trail), spot);
                    } else refused.count(StationRefusal.Cause.FOOTING);
                }
            }
        }
        // A drift needs a real cut first. On the next pass the installer
        // rechecks the exposed support and its permission before placing.
        if (drift != null) return new Installation(new SchematicBreak(tasks.claims(), drift).snowOnly(), null);
        if (recess != null) return new Installation(recess, null);
        // Once a stone pick breaks, a miner may have no tool to cut the
        // recess. A portable bench can borrow the dry stair for one craft
        // and be packed before movement resumes. Never leave a kiln here.
        if (!furnace && trail != null && trail.active() && p.getInventory().getFreeSlot() >= 0) {
            var step = temporaryBench(tasks, p, forward);
            if (step != null) return new Installation(tasks.place(item, step), step);
        }
        // On a building site the next free ground is a few steps away. A mine keeps its station beside its own stairs.
        int now = p.level().getServer().getTickCount();
        PAUSE.at(key, p.getBlockX(), p.getBlockZ());
        boolean waited = trail == null && PAUSE.waiting(key, now);
        // A body off the middle of its cell reaches into the next one, and the server refuses a block there.
        boolean leaning = refused.of(StationRefusal.Cause.BODY) > 0
                && Vec3.atBottomCenterOf(p.blockPosition()).subtract(p.position()).horizontalDistance() > 0.2;
        // On a slope or a bank it is the same as in a yard. The first fire of a lodge waited 2,600 ticks for nine cells of a hillside.
        // Under a tree or between bushes a table finds no place either. 77 of 490 tools on the way were lost to that, and each came home with bare hands.
        if (trail == null && (leaning || open || !furnace || refused.of(StationRefusal.Cause.YARD) > 0) && PAUSE.travel(key, now))
            return new Installation(leaning ? new Walk(under(p), 0.17).nearing(LEANS)
                    : new StationTrip(tasks.claims(), item, refused.text(), key, furnace && tasks.claims().lane(p.blockPosition(), p.getUUID())), null);
        if (trail == null && !waited) PAUSE.refused(key, now, p.getBlockX(), p.getBlockZ());
        return new Installation(new JobSteps() {
            @Override String name() { return "installing " + item; }
            @Override public String skillName() { return "workshop"; }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (!waited) Olympus.LOG.info("event=workshop_refused agent={} item={} at={} cells=\"{}\"", actor.getScoreboardName(), item,
                        actor.blockPosition().toShortString(), refused.text());
                return fail("no legal place for a " + item + ": " + refused.text());
            }
        }, null);
    }
}
