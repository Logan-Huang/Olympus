package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;

/** Server-thread leases shared by all agents. The task, not the player, owns the claim. */
final class Claims {
    private final Map<GlobalPos, Skill> holders = new HashMap<>();
    private final Map<java.util.UUID, Skill> animals = new HashMap<>();
    boolean reserveAnimal(java.util.UUID id, Skill skill) {
        var holder = animals.putIfAbsent(id, skill);
        return holder == null || holder == skill;
    }

    private final ProjectJournal buildings;
    final FieldOfView vision = new FieldOfView();
    private final GroveMemory groves = new GroveMemory();
    final TimberDrops timberDrops = new TimberDrops();
    final Treetops treetops = new Treetops();
    final Salvage salvage = new Salvage();
    final FieldKilns kilns = new FieldKilns();
    final HerdMemory herds = new HerdMemory();

    void timberPickup(ServerPlayer player) {
        if (player.level() != player.level().getServer().overworld()) return;
        chart.pickedUp(player.getBlockX(), player.getBlockZ(), player.level().getServer().getTickCount());
        groves.remember(new GroveMemory.Visit(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount()), player.getUUID());
    }

    String trees(ServerPlayer player) {
        if (player.level() != player.level().getServer().overworld()) return "Our tree map covers the Overworld.";
        return chart.directions(player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                player.level().getServer().getTickCount(), c -> permitted(player, c));
    }

    GroveChart.Crown grove(ServerPlayer player, BlockPos origin, double radius) {
        var level = player.level();
        if (level != level.getServer().overworld()) return null;
        return chart.choose(player.getBlockX(), player.getBlockY(), player.getBlockZ(), level.getServer().getTickCount(),
                c -> Math.hypot(origin.getX() - c.x(), origin.getZ() - c.z()) <= radius && permitted(player, c));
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
                            && !Protection.blocked(level, pos) && !inYard(pos) && !building(pos);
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
    }

    boolean acquire(ServerPlayer player, BlockPos pos, Skill task) {
        var key = GlobalPos.of(player.level().dimension(), pos.immutable());
        var existing = holders.putIfAbsent(key, task);
        return existing == null || existing == task;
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

    private net.minecraft.world.phys.AABB yard;

    private BlockPos customOrigin;
    private CustomHouse customHouse;

    boolean approvedBed(BlockPos foot, net.minecraft.core.Direction facing, String wood) {
        if (customHouse == null || !customHouse.wood().equals(wood)) return false;
        var local = foot.subtract(customOrigin);
        var head = local.relative(facing);
        return local.getY() == 1 && head.getX() >= 0 && head.getX() < customHouse.width()
                && head.getZ() >= 0 && head.getZ() < customHouse.depth()
                && ("white_bed[facing=" + facing.getName() + ",part=foot]").equals(customHouse.beds().get(
                        new CustomHouse.Local(local.getX(),local.getY(),local.getZ())));
    }

    void reserveYard(BlockPos origin, CustomHouse plan) {
        customOrigin = origin.immutable();
        customHouse = plan;
        yard = new net.minecraft.world.phys.AABB(origin).expandTowards(plan.width()-1,12,plan.depth()-1).inflate(4);
    }

    void reserveYard(BlockPos origin, Blueprint plan) {
        customOrigin = null;
        customHouse = null;
        yard = new net.minecraft.world.phys.AABB(origin).expandTowards(plan.width(), Math.max(4, plan.surveyTop()), plan.depth()).inflate(4);
    }

    /** A general schematic reserves its footprint and working margin. */
    void reserveYard(net.minecraft.world.phys.AABB area) {
        customOrigin = null;
        customHouse = null;
        yard = area.inflate(4);
    }

    void releaseYard() {
        yard = null;
        customOrigin = null;
        customHouse = null;
    }
    BlockPos meetingPoint() {
        if (yard == null) return null;
        var center = yard.getCenter();
        return BlockPos.containing(center.x, yard.minY + 4, center.z);
    }
    /** Keep the crew's material in their packs until the unfinished house can use it. */
    boolean keepTimber(Agent agent) {
        var job = buildings.latest();
        return yard != null || job != null && !job.state().equals("built") && job.workers().contains(agent.alias());
    }
    boolean inYard(BlockPos pos) { return yard != null && yard.contains(net.minecraft.world.phys.Vec3.atCenterOf(pos)); }

    // Ignore elevation. A tree just below a hillside door still blocks the view and the path.
    boolean nearSettlement(BlockPos pos) {
        int x = pos.getX(), z = pos.getZ();
        if (yard != null && x >= yard.minX - 12 && x < yard.maxX + 12
                && z >= yard.minZ - 12 && z < yard.maxZ + 12) return true;
        if (buildings.halls().near(x, z, 16) || nearHome(x, z, buildings.latest())) return true;
        for (var home : buildings.settlement().completed()) if (nearHome(x, z, home)) return true;
        return false;
    }

    private static boolean nearHome(int x, int z, ProjectJournal.Entry home) {
        return home != null && x >= home.x() - 16 && x < home.x() + home.width() + 16
                && z >= home.z() - 16 && z < home.z() + home.depth() + 16;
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
        return buildings.reserved(pos.getX(), pos.getY(), pos.getZ());
    }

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
        holders.values().removeIf(holder -> holder == task);
    }
}
