package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;

/** Server-thread leases shared by all agents. The task, not the player, owns the claim. */
final class Claims {
    private final Map<GlobalPos, Skill> holders = new HashMap<>();
    /** Crafting tables only. */
    private final SharedUse<GlobalPos, Skill> benches = new SharedUse<>();
    private final Map<java.util.UUID, Skill> animals = new HashMap<>();
    boolean animalFree(java.util.UUID id) { return !animals.containsKey(id); }

    boolean reserveAnimal(java.util.UUID id, Skill skill) {
        var holder = animals.putIfAbsent(id, skill);
        return holder == null || holder == skill;
    }

    private final ProjectJournal buildings;
    private final Precinct precinct;
    final FieldOfView vision = new FieldOfView();
    private final GroveMemory groves = new GroveMemory();
    final TimberDrops timberDrops = new TimberDrops();
    final Treetops treetops = new Treetops();
    final Salvage salvage = new Salvage();
    final KilnLoads loads = new KilnLoads();
    final FieldKilns kilns = new FieldKilns(loads);
    final StonePits pits = new StonePits();
    final LeftSteps leftSteps = new LeftSteps();
    final HerdMemory herds = new HerdMemory();

    final Dams dams = new Dams();

    void timberPickup(ServerPlayer player) {
        timberPickup(player, null);
    }

    void timberPickup(ServerPlayer player, BlockPos column) {
        if (player.level() != player.level().getServer().overworld()) return;
        chart.pickedUp(player.getBlockX(), player.getBlockZ(), player.level().getServer().getTickCount());
        var visit = new GroveMemory.Visit(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount());
        if (column == null) groves.remember(visit, player.getUUID());
        else groves.harvested(visit, player.getUUID(), column.getX(), column.getZ());
    }

    GroveMemory.Visit forest(ServerPlayer player) {
        var level = player.level();
        int tick = level.getServer().getTickCount();
        return groves.forest(player.getBlockX(), player.getBlockY(), player.getBlockZ(), tick, site -> {
            var pos = new BlockPos(site.x(), site.y(), site.z());
            return !inYard(pos) && !building(pos) && !chart.searchedRecently(site.x(), site.z(), tick)
                    && level.getWorldBorder().isWithinBounds(pos) && !Protection.blocked(level, pos)
                    && !level.getServer().isUnderSpawnProtection(level, pos, player);
        });
    }

    int timberFailures(ServerPlayer player) {
        return groves.failures(player.getUUID(), player.level().getServer().getTickCount());
    }

    void missedTimber(ServerPlayer player) {
        groves.missed(player.getUUID(), player.level().getServer().getTickCount());
    }

    void missedTimber(ServerPlayer player, int previousMisses) {
        groves.missed(player.getUUID(), player.level().getServer().getTickCount(), previousMisses);
    }

    String trees(ServerPlayer player) {
        if (player.level() != player.level().getServer().overworld()) return "Our tree map covers the Overworld.";
        return chart.directions(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount(), c -> permitted(player, c));
    }

    private int nextSupplyGrove;
    /** @param log the wood that is wanted. The chart knows no kinds: eight of the 26th December walked to oaks for spruce, and nobody had seen a spruce at all. */
    GroveChart.Crown supplyGrove(ServerPlayer player, String log) {
        int now = player.level().getServer().getTickCount();
        if (now < nextSupplyGrove || player.level() != player.level().getServer().overworld()
                || !vision.forage.sighted(log, player.getBlockX(), player.getBlockZ(), MaterialTrip.KNOWN, now)) return null;
        nextSupplyGrove = now + 5;
        return chart.choose(player.getBlockX(),player.getBlockY(),player.getBlockZ(),now,
                c -> permitted(player,c) && !vision.forage.spent(log, c.x(), c.z(), now) && vision.forage.stands(log, c.x(), c.z(), now),GroveChart.SUPPLY_RANGE);
    }

    GroveChart.Crown grove(ServerPlayer player, BlockPos origin, double radius, EmptyGroves empty) {
        var level = player.level();
        if (level != level.getServer().overworld()) return null;
        return chart.choose(player.getBlockX(), player.getBlockY(), player.getBlockZ(), level.getServer().getTickCount(),
                c -> Math.hypot(origin.getX() - c.x(), origin.getZ() - c.z()) <= radius
                        && (empty == null || empty.allows(c)) && permitted(player, c));
    }

    void surveyedForWood(ServerPlayer player) {
        if (player.level() != player.level().getServer().overworld()) return;
        chart.searched(player.getBlockX(), player.getBlockZ(), player.level().getServer().getTickCount());
        groves.searched(player.getBlockX(), player.getBlockY(), player.getBlockZ());
    }

    void stalledGrove(ServerPlayer player, GroveChart.Crown crown) {
        if (player.level() == player.level().getServer().overworld())
            chart.stalled(crown, player.level().getServer().getTickCount());
    }

    boolean skipFoliage(ServerPlayer player, BlockPos hint) {
        return player.level() == player.level().getServer().overworld()
                && chart.unavailable(hint.getX(), hint.getZ(), player.level().getServer().getTickCount());
    }

    /** Logs of each wood in the trees around a place, as far as the crew has seen them, see {@link KnownWoods}. */
    java.util.Map<String, Integer> woods(BlockPos at, int range) { return vision.forage.woods.logs(at.getX(), at.getZ(), range, chart::leaves); }

    boolean permitted(ServerPlayer player, GroveChart.Crown c) {
        var level = player.level();
        if (level != level.getServer().overworld() || !chart.present(c)
                || chart.searchedRecently(c.x(), c.z(), level.getServer().getTickCount())) return false;
        var pos = new BlockPos(c.x(), c.y(), c.z());
        // Pure coordinates and protection records only. Never inspect or load a candidate chunk.
        if (!level.getWorldBorder().isWithinBounds(pos) || level.getServer().isUnderSpawnProtection(level, pos, player)) return false;
        for (int i = 0; i <= 8; ++i) {
            var check = pos.below(i);
            if (Protection.blocked(level, check) || inYard(check) || building(check)) return false;
        }
        return true;
    }

    OutcropChart.Route prospect(ServerPlayer player) {
        var level = player.level();
        return chart.outcrops.route(player.getUUID(), player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                level.getServer().getTickCount(), patch -> {
                    var pos = new BlockPos(patch.x(), patch.y(), patch.z());
                    return level.getWorldBorder().isWithinBounds(pos) && !level.getServer().isUnderSpawnProtection(level, pos, player)
                            && !Protection.blocked(level, pos) && !nearSettlement(pos) && !building(pos);
                });
    }

    GroveMemory.Visit timberTip(ServerPlayer player) {
        return groves.nearby(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount(), player.getUUID());
    }

    private final GroveChart chart;
    Claims(ProjectJournal buildings) { this(buildings, new GroveChart()); }
    Claims(ProjectJournal buildings, GroveChart chart) {
        this.buildings = buildings;
        this.chart = chart;
        precinct = new Precinct(this, buildings);
    }

    /** The crew's map of the last seen top of each column, when there is one. */
    java.util.function.BiFunction<Integer, Integer, LiveTerrain.Cell> map = (x, z) -> null;
    LiveTerrain.Cell sighted(int x, int z) { return map.apply(x, z); }
    /** The crew's chart of the ground, which keeps what somebody saw long ago. A new one for each question, since it remembers what it read. */
    java.util.function.Supplier<DistrictLayout.Chart> surface = () -> (x, z) -> DistrictLayout.UNKNOWN;

    boolean availableStation(ServerPlayer player, BlockPos pos) {
        return !holders.containsKey(GlobalPos.of(player.level().dimension(), pos));
    }

    boolean acquire(ServerPlayer player, BlockPos pos, Skill task) {
        var key = GlobalPos.of(player.level().dimension(), pos.immutable());
        if (benches.others(key, task)) return false;
        var existing = holders.putIfAbsent(key, task);
        return existing == null || existing == task;
    }

    /**
     * To craft at this table together with whoever else is there, as players do. False only while somebody has it alone, as for taking it
     * down. At a lodge of the 25th one was on the way to a table for 800 ticks, and those beside it waited for that.
     */
    boolean bench(ServerPlayer player, BlockPos pos, Skill task) {
        var key = GlobalPos.of(player.level().dimension(), pos.immutable());
        var holder = holders.get(key);
        if (holder != null) return holder == task;
        benches.join(key, task);
        return true;
    }

    /** Somebody works at this block at the moment. */
    boolean inUse(ServerPlayer player, BlockPos pos) {
        return holders.containsKey(GlobalPos.of(player.level().dimension(), pos.immutable()));
    }

    /** Avoid having two lumberjacks stand under the same suspended trunk. Uses no block reads. */
    boolean tree(ServerPlayer player, BlockPos pos, Skill task) {
        var dimension = player.level().dimension();
        // A house post beside foliage also looks like a trunk. Do not dismantle a recorded structure.
        if (player.level() == player.level().getServer().overworld()
                && buildings.reserved(pos.getX(), pos.getY(), pos.getZ())) return false;
        for (var entry : holders.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue() != task && key.dimension() == dimension && key.pos().getX() == pos.getX()
                    && key.pos().getZ() == pos.getZ() && Math.abs(key.pos().getY() - pos.getY()) <= 8) return false;
        }
        return acquire(player, pos, task);
    }

    /** A log can bounce away from its trunk or merge with another drop. Keep the
     * catch area clear until the gatherer releases the active column lease. */
    boolean harvesting(ServerPlayer player, BlockPos drop) {
        for (var entry : holders.entrySet()) {
            var key = entry.getKey();
            if (!(entry.getValue() instanceof Gather) || key.dimension() != player.level().dimension()) continue;
            var pos = key.pos();
            if (Math.abs(pos.getX() - drop.getX()) <= 2 && Math.abs(pos.getZ() - drop.getZ()) <= 2
                    && Math.abs(pos.getY() - drop.getY()) <= 9) return true;
        }
        return false;
    }

    /** A mate has a tree within so many blocks. It may give up on that or leave another one, so nobody else can say yet that nothing is left there. */
    boolean felling(ServerPlayer player, BlockPos at, int within) {
        for (var entry : holders.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue() instanceof Gather && key.dimension() == player.level().dimension() && Math.abs(key.pos().getX() - at.getX()) <= within
                    && Math.abs(key.pos().getZ() - at.getZ()) <= within) return true;
        }
        return false;
    }

    private record Yard(net.minecraft.world.phys.AABB bounds, net.minecraft.world.phys.AABB margin,
                        int roof, BlockPos origin, CustomHouse custom) {
        boolean contains(BlockPos pos) { return margin.contains(net.minecraft.world.phys.Vec3.atCenterOf(pos)); }
        boolean bed(BlockPos foot, net.minecraft.core.Direction facing, String wood) {
            if (custom == null || !custom.wood().equals(wood)) return false;
            var local = foot.subtract(origin);
            var head = local.relative(facing);
            return local.getY() == 1 && head.getX() >= 0 && head.getX() < custom.width()
                    && head.getZ() >= 0 && head.getZ() < custom.depth()
                    && ("white_bed[facing=" + facing.getName() + ",part=foot]").equals(custom.beds().get(
                            new CustomHouse.Local(local.getX(),local.getY(),local.getZ())));
        }
    }
    // Keep working margins independent. Two adjacent houses may share a path, never a foundation.
    private final java.util.Map<ConstructionJob,Yard> yards = new java.util.LinkedHashMap<>();

    boolean aboveStarter(BlockPos pos) {
        for (var yard : yards.values()) if (pos.getY() > yard.roof && yard.contains(pos)) return true;
        return false;
    }
    boolean approvedBed(BlockPos foot, net.minecraft.core.Direction facing, String wood) {
        for (var yard : yards.values()) if (yard.bed(foot, facing, wood)) return true;
        return false;
    }
    void reserveYard(BlockPos origin, CustomHouse plan) { reserveYard(null, origin, plan); }
    void reserveYard(BlockPos origin, Blueprint plan) { reserveYard(null, origin, plan); }
    void reserveYard(net.minecraft.world.phys.AABB area) { reserveYard(null, area); }
    void releaseYard() { releaseYard(null); }
    void reserveYard(ConstructionJob owner, BlockPos origin, CustomHouse plan) {
        var area = new net.minecraft.world.phys.AABB(origin).expandTowards(plan.width()-1,12,plan.depth()-1);
        reserve(owner, new Yard(area,area.inflate(4),Integer.MAX_VALUE,origin.immutable(),plan));
    }
    void reserveYard(ConstructionJob owner, BlockPos origin, Blueprint plan) {
        var area = new net.minecraft.world.phys.AABB(origin).expandTowards(plan.width()-1, Math.max(4, plan.surveyTop()), plan.depth()-1);
        int roof = plan.house() || plan.imported() ? Integer.MAX_VALUE : origin.getY() + plan.surveyTop() + 1;
        reserve(owner, new Yard(area,area.expandTowards(1,0,1).inflate(4),roof,null,null));
    }
    void reserveYard(ConstructionJob owner, net.minecraft.world.phys.AABB area) {
        reserve(owner, new Yard(area,area.inflate(4),Integer.MAX_VALUE,null,null));
    }
    private void reserve(ConstructionJob owner, Yard next) {
        for (var e : yards.entrySet()) if (e.getKey() != owner && e.getValue().bounds.intersects(next.bounds))
            throw new IllegalStateException("Another construction project occupies this footprint");
        yards.put(owner,next);
    }
    void releaseYard(ConstructionJob owner) { yards.remove(owner); }
    /** The footprints that crews hold today. */
    java.util.List<net.minecraft.world.phys.AABB> yards() { return yards.values().stream().map(Yard::bounds).toList(); }
    /** Every house that stands or is going up. */
    java.util.List<Roofs.House> houses() {
        var houses = new java.util.ArrayList<Roofs.House>();
        for (var yard : yards()) houses.add(new Roofs.House((int) yard.minX, (int) yard.minZ, (int) yard.maxX, (int) yard.maxZ, yard.minY));
        for (var home : buildings.settlement().completed()) houses.add(house(home));
        for (var home : buildings.beside()) houses.add(house(home));
        if (buildings.latest() != null) houses.add(house(buildings.latest()));
        if (drawn != null) for (var home : drawn.finished())
            houses.add(new Roofs.House(home.x(), home.z(), home.x() + home.width(), home.z() + home.length(), home.y()));
        return houses;
    }
    private static Roofs.House house(ProjectJournal.Entry home) {
        return new Roofs.House(home.x(), home.z(), home.x() + home.width(), home.z() + home.depth(), home.y());
    }
    /** Every building and site the crew knows, with distances. */
    Precinct precinct() { return precinct; }
    /** Every project with a yard of its own. */
    java.util.Set<ConstructionJob> sites() { return java.util.Collections.unmodifiableSet(yards.keySet()); }
    /** Another crew already holds this ground or the path round its walls. */
    boolean contested(ConstructionJob owner, int x, int z, int width, int depth) {
        for (var e : yards.entrySet()) {
            var taken = e.getValue().bounds;
            if (e.getKey() != owner && Townscape.crowds(taken.minX, taken.minZ, taken.maxX, taken.maxZ, x, z, width, depth)) return true;
        }
        // A house that waits for its crew keeps its ground. Right after a start nobody holds a yard there yet.
        return drawn != null && drawn.waiting(x, z, width, depth);
    }
    /** Nearest public approach to the current work yard, clear of planned floors. */
    BlockPos crewApproach(BlockPos feet) {
        BlockPos best = null;
        for (var site : yards.values()) {
            var box = site.margin;
            var corner = BlockPos.containing(Math.clamp(feet.getX(),box.minX-1,box.maxX),
                    box.minY+4,Math.clamp(feet.getZ(),box.minZ-1,box.maxZ));
            if (inYard(corner) || building(corner) || feet.closerThan(corner,6)) continue;
            if (best==null || feet.distSqr(corner)<feet.distSqr(best)) best=corner;
        }
        return best;
    }

    BlockPos meetingPoint() {
        if (yards.isEmpty()) return null;
        var first = yards.entrySet().iterator().next();
        if (first.getKey() instanceof SchematicBuild build) return build.rally();
        var yard = first.getValue().margin;
        var center = yard.getCenter();
        return BlockPos.containing(center.x, yard.minY + 4, center.z);
    }
    /** Keep the crew's material in their packs until the unfinished house can use it. */
    boolean keepTimber(Agent agent) {
        var job = buildings.latest();
        return !yards.isEmpty() || job != null && !job.state().equals("built") && job.workers().contains(agent.alias());
    }
    boolean inYard(BlockPos pos) { for (var yard : yards.values()) if (yard.contains(pos)) return true; return false; }
    /** A house in here is still a building site, or one again. Where only a few blocks go back into it, people store and fetch as before: after a blast
     * at the storehouse three planks of its roof were out of reach, and for ten minutes nobody brought anything there or took anything out. */
    boolean closed(BlockPos pos) {
        for (var e : yards.entrySet()) if (e.getValue().contains(pos) && (e.getKey() == null || !e.getKey().mends())) return true;
        return false;
    }
    /**
     * A step out of a hole goes on the list of the crew whose yard it stands in. Beside a house that is finished there is no
     * yard any more, and the crew next door takes it down.
     */
    void stepped(BlockPos pos) {
        for (boolean yard : new boolean[] {true, false}) for (var e : java.util.List.copyOf(yards.entrySet()))
            if (e.getKey() != null && (!yard || e.getValue().contains(pos)) && e.getKey().stepped(pos)) return;
    }
    /** A block somebody stood up on that may come out again: in no house that stands, and in no yard, or on the list of the crew there of what
     * comes down in the end. Inside a house whose crew was called away it is still only a step. */
    boolean spare(BlockPos pos) {
        if (buildings.reserved(pos.getX(), pos.getY(), pos.getZ()) || drawn != null && drawn.covers(pos.getX(), pos.getY(), pos.getZ(), true)) return false;
        for (var e : yards.entrySet()) if (e.getValue().contains(pos) && (e.getKey() == null || !e.getKey().laid(pos))) return false;
        return true;
    }
    /** It is out. The crew has one less to fetch. */
    void spared(BlockPos pos) {
        for (var e : java.util.List.copyOf(yards.entrySet())) if (e.getKey() != null && e.getValue().contains(pos) && e.getKey().laid(pos)) e.getKey().takenOut(pos);
    }
    /** In a yard where this player does not work. */
    boolean foreignYard(BlockPos pos, java.util.UUID player) {
        for (var e : yards.entrySet()) if (e.getValue().contains(pos) && (e.getKey() == null || !e.getKey().digs(player))) return true;
        return false;
    }
    /** On the ground plan of a house where this player does not work. A hole in the path round it may be filled by anybody. */
    boolean foreignPlot(BlockPos pos, java.util.UUID player) {
        for (var e : yards.entrySet()) {
            var plot = e.getValue().bounds;
            if (e.getValue().contains(pos) && pos.getX() >= plot.minX && pos.getX() <= plot.maxX && pos.getZ() >= plot.minZ && pos.getZ() <= plot.maxZ
                    && (e.getKey() == null || !e.getKey().digs(player))) return true;
        }
        return false;
    }
    /** On the path round the house this player builds, and in no other yard. Never on the ground plan itself. */
    boolean ownPath(BlockPos pos, java.util.UUID player) {
        boolean own = false;
        for (var e : yards.entrySet()) {
            if (!e.getValue().contains(pos)) continue;
            var plot = e.getValue().bounds;
            if (e.getKey() == null || !e.getKey().builds(player)
                    || pos.getX() >= plot.minX && pos.getX() <= plot.maxX && pos.getZ() >= plot.minZ && pos.getZ() <= plot.maxZ) return false;
            own = true;
        }
        return own;
    }
    /** Where the first furnace for the house goes that this player builds, see {@link KilnGround}. Null without such a place. */
    SchematicRoute.Cell kilnGround(carpet.patches.EntityPlayerMPFake p) {
        for (var e : yards.entrySet()) if (e.getKey() != null && e.getKey().builds(p.getUUID())) {
            return e.getKey().kilnGround(p, edge(e.getValue()));
        }
        return null;
    }
    /** The outermost columns of a yard: least x and z, greatest x and z. */
    private static int[] edge(Yard yard) {
        var box = yard.margin;
        return new int[] {(int) Math.ceil(box.minX - 0.5), (int) Math.ceil(box.minZ - 0.5), (int) Math.ceil(box.maxX - 0.5) - 1, (int) Math.ceil(box.maxZ - 0.5) - 1};
    }
    /** Why no furnace of the house that this player builds goes here, once a few of them stand: behind the first line, see {@link KilnAisle#kept}, or far from the others. */
    StationRefusal.Cause misplaced(carpet.patches.EntityPlayerMPFake p, BlockPos pos) {
        for (var e : yards.entrySet()) if (e.getKey() != null && e.getKey().builds(p.getUUID())) return e.getKey().misplaced(p, pos, edge(e.getValue()));
        return null;
    }
    /** One more furnace or table here, set down from there, shuts somebody in who works at those of the house that this player builds, see {@link KilnAisle#closes}. Null: ask again in the next tick. */
    Boolean pens(carpet.patches.EntityPlayerMPFake p, BlockPos pos, BlockPos feet, boolean furnace) {
        for (var e : yards.entrySet()) if (e.getKey() != null && e.getKey().builds(p.getUUID())) return e.getKey().pens(p, pos, feet, edge(e.getValue()), furnace);
        return false;
    }
    /** The places along the row of furnaces at the house that this player builds, or null without a row. */
    java.util.Set<SchematicRoute.Cell> kilnRow(java.util.UUID player) {
        return yards.keySet().stream().filter(job -> job != null && job.builds(player)).map(ConstructionJob::kilnRow).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }
    /** The open side of the house that this player builds, or null while nobody has seen one. */
    BlockPos openSide(java.util.UUID player) {
        return yards.keySet().stream().filter(job -> job != null && job.builds(player)).map(ConstructionJob::openSide).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }
    /** The outermost cells of the path round the house this player builds. Whoever stands there has open ground beside them. */
    boolean lane(BlockPos pos, java.util.UUID player) { return ownPath(pos, player) && beside(pos, false); }
    /** Right outside a yard, with its path in front. */
    boolean rim(BlockPos pos) { return !inYard(pos) && beside(pos, true); }
    private boolean beside(BlockPos pos, boolean yard) {
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) if (inYard(pos.relative(side)) == yard) return true;
        return false;
    }
    /** Bare ground of the path round a house where this player does not work: not its ground plan, and no step or column of its crew. */
    boolean foreignPath(BlockPos pos, java.util.UUID player) {
        if (!foreignYard(pos, player) || foreignPlot(pos, player)) return false;
        for (var e : yards.entrySet()) if (e.getKey() != null && e.getValue().contains(pos) && e.getKey().laid(pos)) return false;
        return true;
    }
    /** In the yard of another project than this one. */
    boolean inYard(BlockPos pos, ConstructionJob own) {
        for (var e : yards.entrySet()) if (e.getKey() != own && e.getValue().contains(pos)) return true;
        return false;
    }

    // Ignore elevation. A tree just below a hillside door still blocks the view and the path.
    boolean nearSettlement(BlockPos pos) { return nearSettlement(pos, null); }

    /** @param own a place in the yard of the crew that asks. It may work closer to that one, because it knows what comes to stand there. */
    boolean nearSettlement(BlockPos pos, BlockPos own) {
        int x = pos.getX(), z = pos.getZ();
        for (var site : yards.values()) {
            var yard = site.margin;
            int margin = own != null && site.contains(own) ? 6 : 12;
            if (x >= yard.minX - margin && x < yard.maxX + margin && z >= yard.minZ - margin && z < yard.maxZ + margin) return true;
        }
        if (buildings.halls().near(x, z, 16) || nearHome(x, z, buildings.latest())) return true;
        for (var home : buildings.settlement().completed()) if (nearHome(x, z, home)) return true;
        return false;
    }

    private static boolean nearHome(int x, int z, ProjectJournal.Entry home) {
        return nearHome(x, z, home, 16);
    }

    private static boolean nearHome(int x, int z, ProjectJournal.Entry home, int margin) {
        return home != null && x >= home.x() - margin && x < home.x() + home.width() + margin
                && z >= home.z() - margin && z < home.z() + home.depth() + margin;
    }

    /** So close to a house that stands already, whoever built it. A finished one from a drawing has no yard any more. */
    boolean besideHouse(BlockPos pos, int margin) {
        int x = pos.getX(), z = pos.getZ();
        if (buildings.halls().near(x, z, margin) || nearHome(x, z, buildings.latest(), margin)) return true;
        for (var home : buildings.settlement().completed()) if (nearHome(x, z, home, margin)) return true;
        return drawn != null && drawn.finishedBeside(x, z, margin);
    }

    /** Keep both crop rows outside the entry path, hedge, and front work lane. */
    boolean outsideFrontage(BlockPos center, int margin) {
        int x = center.getX(), z = center.getZ();
        if (buildings.halls().near(x,z,margin) || nearHome(x,z,buildings.latest(),margin)) return false;
        for (var home : buildings.settlement().completed()) if (nearHome(x,z,home,margin)) return false;
        return true;
    }

    /** Hand a cleared cell to the paid jump placement. Keep the rest of the tree leased. */
    void vacateTrunk(ServerPlayer player, BlockPos pos, Gather owner) {
        holders.remove(GlobalPos.of(player.level().dimension(), pos), owner);
    }

    boolean activeFloor(BlockPos pos) {
        return inYard(pos) && buildings.settlement().completed().stream()
                .noneMatch(home -> home.covers(pos.getX(), pos.getY(), pos.getZ()));
    }

    boolean building(BlockPos pos) {
        // A house from a drawing has its receipt elsewhere. Finished it is as much a building as any other, and one that waits
        // for its crew, as after a restart or a stop, is nobody's quarry either. While a crew holds the yard, the yard decides.
        return buildings.reserved(pos.getX(), pos.getY(), pos.getZ())
                || drawn != null && drawn.covers(pos.getX(), pos.getY(), pos.getZ(), inYard(pos));
    }

    private SchematicArchive drawn;
    void drawn(SchematicArchive receipts) { drawn = receipts; }

    /** In the open yard, or inside the unfinished house this yard belongs to. */
    boolean workSite(BlockPos pos) {
        return inYard(pos) && (!building(pos) || buildings.underConstruction(pos.getX(), pos.getY(), pos.getZ()));
    }

    CustomArchive halls() { return buildings.halls(); }

    boolean buildingExceptCustom(BlockPos pos) {
        return buildings.reservedExceptCustom(pos.getX(), pos.getY(), pos.getZ());
    }

    void release(Skill task) {
        animals.values().removeIf(holder -> holder == task);
        if (task instanceof Gather) for (var entry : holders.entrySet())
            if (entry.getValue() == task) treetops.changed(entry.getKey().pos());
        holders.values().removeIf(holder -> holder == task);
        benches.leave(task);
        treetops.release(task);
    }
}
