package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdPieces;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/**
 * Test-only: a generated world. The fixture alone asks the server where the nearest stronghold is, only to put
 * the worker on dry land about 180 blocks away and to judge the result. The job itself only throws eyes,
 * watches them, digs and looks. The pass needs the first bearing within 3 degrees and the dig site within 3
 * blocks of the stronghold. On seed 20261217 an aquifer lies over the stronghold, so the stair down and the
 * room search can be required separately with deepStronghold and requirePortalRoom.
 */
public final class StrongholdProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent HADES = new Agent("Hades", "Hades");
    private static final boolean ENTER = Boolean.getBoolean("olympus.test.enterStrongholdPortal");
    static final int EYES = ENTER ? 14 : 10, COBBLE = 48;
    private PortalLight lighting;
    private int beforeLighting;
    private int ticks, stage, mark;
    private Tasks tasks;
    private BlockPos located, start, portalRoom;
    private StrongholdSearch search;
    private final boolean pauseClimb = ENTER && Boolean.getBoolean("olympus.test.pausePortalClimb");
    private boolean paused;
    private int beforeClimb = -1;
    private float lowest = 20;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        check(p != null, "missing worker");
        check(p.isAlive(), "worker died at " + p.position() + ": " + (tasks == null ? "" : tasks.report(HADES)));
        check(++ticks < 140000, "stronghold search stalled: " + (tasks == null ? "" : tasks.state(HADES)) + " at " + p.position());
        var level = server.overworld();
        lowest = Math.min(lowest, p.getHealth());
        switch (stage) {
            case 0 -> {
                server.tickRateManager().setTickRate(Math.clamp(Integer.getInteger("olympus.test.strongholdRate", 60), 20, 500));
                // Test-only: hold midday so the surface walk is not a night survival test as well.
                level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
                level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                        .getOrThrow(WorldClocks.OVERWORLD), 6000);
                located = level.findNearestMapStructure(StructureTags.EYE_OF_ENDER_LOCATED, p.blockPosition(), 100, false);
                check(located != null, "no stronghold in this world");
                start = start(level, located);
                check(start != null, "no dry start near " + located.toShortString());
                LOG.info("STRONGHOLD_FIXTURE located={} start={} distance={}", located.toShortString(), start.toShortString(),
                        String.format("%.1f", Math.hypot(start.getX() - located.getX(), start.getZ() - located.getZ())));
                check(p.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(), 0, 0, true), "move failed");
                p.connection.resetPosition();
                var inv = p.getInventory();
                inv.clearContent();
                inv.add(new ItemStack(Items.IRON_SWORD));
                inv.add(new ItemStack(Boolean.getBoolean("olympus.test.deepStronghold") ? Items.DIAMOND_PICKAXE : Items.IRON_PICKAXE));
                inv.add(new ItemStack(Items.ENDER_EYE, EYES));
                inv.add(new ItemStack(Items.COBBLESTONE, COBBLE));
                inv.add(new ItemStack(Items.COOKED_BEEF, 16));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                tasks = StockProbe.tasks();
                stage = 1;
                mark = ticks;
            }
            case 1 -> {
                if (ticks - mark < 60 || !p.onGround()) return false;
                command.accept("combat Hades true");
                command.accept("work Hades stronghold");
                check(tasks.busy(HADES), "search did not start: " + tasks.report(HADES));
                search = (StrongholdSearch) tasks.job(HADES);
                stage = 2;
                mark = ticks;
            }
            case 2 -> {
                if (tasks.busy(HADES)) {
                    if ((ticks - mark) % 1200 == 0)
                        LOG.info("STRONGHOLD_PROGRESS ticks={} state={} health={} at={} toTarget={} ahead={}", ticks - mark, tasks.state(HADES),
                                p.getHealth(), p.blockPosition().toShortString(), String.format("%.0f",
                                        Math.hypot(p.getX() - located.getX(), p.getZ() - located.getZ())), ahead(level, p.blockPosition(), located));
                    return false;
                }
                finish(level, p);
                if (ENTER) {
                    beforeLighting = p.getInventory().countItem(Items.ENDER_EYE);
                    command.accept("work Hades enter_end");
                    check(tasks.busy(HADES), "entry did not start: " + tasks.report(HADES));
                    lighting = (PortalLight) tasks.job(HADES);
                }
                stage = 3;
                mark = ticks;
            }
            default -> {
                if (pauseClimb && !paused && tasks.job(HADES) == lighting && lighting.detail().equals("pillaring up beside the portal")) {
                    var player = (carpet.patches.EntityPlayerMPFake)p;
                    if (beforeClimb < 0) beforeClimb = Pillar.blocks(player);
                    if (Pillar.blocks(player) < beforeClimb) {
                        check(tasks.yieldForRetreat(HADES, player) != null, "could not pause after a paid pillar step");
                        paused = true;
                    }
                }
                if (ticks <= mark + 5 || tasks.busy(HADES)) return false;
                if (ENTER) {
                    check(!pauseClimb || paused, "did not exercise the interrupted portal climb");
                    check(tasks.report(HADES).startsWith("succeeded") && p.level() == server.getLevel(net.minecraft.world.level.Level.END),
                            "failed to enter the End: " + tasks.report(HADES));
                    int consumed = beforeLighting - p.getInventory().countItem(Items.ENDER_EYE);
                    check(consumed == lighting.placed() && consumed + lighting.already() == 12, "incorrect eye payment");
                    LOG.info("STRONGHOLD_ENTRY ticks={} placed={} prefilled={} health={}", ticks - mark,
                            consumed, lighting.already(), p.getHealth());
                }
                return true;
            }
        }
        return false;
    }

    private void finish(ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        String report = tasks.report(HADES);
        var structure = level.structureManager().getStructureWithPieceAt(p.blockPosition(), StructureTags.EYE_OF_ENDER_LOCATED);
        boolean inside = structure != null && !structure.getPieces().isEmpty();
        logSurroundings(level, p);
        if (inside) for (var piece : structure.getPieces())
            if (piece instanceof StrongholdPieces.PortalRoom) portalRoom = piece.getBoundingBox().getCenter();
        var first = search.firstBearing();
        double truth = Math.toDegrees(Math.atan2(-(located.getX() - start.getX()), located.getZ() - start.getZ()));
        double error = first == null ? 180 : Math.abs(((first.yaw() - truth) % 360 + 540) % 360 - 180);
        var site = search.site();
        double siteError = site == null ? -1 : Math.hypot(site[0] - located.getX(), site[1] - located.getZ());
        int eyes = p.getInventory().countItem(Items.ENDER_EYE);
        boolean room = report.startsWith("succeeded");
        LOG.info("STRONGHOLD ticks={} result={} thrown={} broken={} recovered={} eyesLeft={} travelled={} bearingError={} siteError={}"
                        + " treads={} masonry={} insideStructure={} portalRoomFound={} portalRoom={} at={} health={} lowest={} trail={}",
                ticks - mark, report, search.thrown(), search.broken(), search.recovered(), eyes,
                String.format("%.0f", search.travelled()), String.format("%.2f", error), String.format("%.1f", siteError),
                search.treads(), search.inside(), inside, room, portalRoom == null ? "?" : portalRoom.toShortString(),
                p.blockPosition().toShortString(), p.getHealth(), lowest, StrongholdSearch.trail(p.getUUID()).size());
        // Required: the eyes, read by sight, lead to the stronghold, and the worker survives with its eyes counted.
        check(error < 3, "first bearing was off by " + error + " degrees");
        check(siteError >= 0 && siteError < 3, "estimated site " + siteError + " blocks from the stronghold");
        check(search.thrown() == 2, "expected two throws on this course, got " + search.thrown());
        check(search.treads() > 0, "agent did not reach and start digging at the fix");
        if (Boolean.getBoolean("olympus.test.deepStronghold")) check(search.inside(), "did not enter the stronghold");
        check(eyes >= EYES - search.thrown() + search.recovered(), "eye count mismatch: " + eyes);
        if (Boolean.getBoolean("olympus.test.requirePortalRoom"))
            check(room && portalRoom != null && p.blockPosition().distSqr(portalRoom) <= 12 * 12,
                    "did not reach and identify the complete portal ring: " + report);
        if (search.inside()) check(inside, "reached masonry but ended outside every stronghold piece at " + p.blockPosition());
        else LOG.info("STRONGHOLD_DESCENT_UNFINISHED treads={} reason={}", search.treads(), report);
    }

    /**
     * Test-only start: dry ground under open sky 180 blocks out on the gentlest line to the stronghold. Each of 24
     * lines is sampled every four blocks; water costs most, then climbs and drops of more than one block between samples.
     */
    private static BlockPos start(ServerLevel level, BlockPos target) {
        BlockPos best = null;
        int bestCost = Integer.MAX_VALUE;
        for (int k = 0; k < 24; k++) {
            double a = Math.toRadians(k * 15 + 7.5);
            BlockPos surface = null;
            // The nearest open, dry spot within eight blocks of the point 180 blocks out on this line.
            search:
            for (int r = 0; r <= 8; r += 4)
                for (int ox = -r; ox <= r; ox += 4) for (int oz = -r; oz <= r; oz += 4) {
                    if (Math.max(Math.abs(ox), Math.abs(oz)) != r) continue;
                    var at = surface(level, target.getX() + (int) Math.round(Math.cos(a) * 180) + ox,
                            target.getZ() + (int) Math.round(Math.sin(a) * 180) + oz);
                    if (at != null && open(level, at)) {
                        surface = at;
                        break search;
                    }
                }
            if (surface == null) continue;
            int x = surface.getX(), z = surface.getZ();
            int cost = 0, wet = 0, steep = 0, y = surface.getY();
            for (int d = 4; d < 172; d += 4) {
                int sx = x + (int) Math.round((target.getX() - x) * d / 180.0), sz = z + (int) Math.round((target.getZ() - z) * d / 180.0);
                var at = surface(level, sx, sz);
                if (at == null) {
                    wet++;
                    continue;
                }
                int rise = Math.abs(at.getY() - y);
                if (rise > 1) steep += rise - 1;
                y = at.getY();
            }
            cost = wet * 20 + steep * 3;
            LOG.info("STRONGHOLD_START_CANDIDATE angle={} at={} wet={} steep={} cost={}", k * 15 + 7.5, surface.toShortString(), wet, steep, cost);
            if (cost < bestCost) {
                bestCost = cost;
                best = surface;
            }
        }
        return best;
    }

    /**
     * Test-only diagnostic: where the worker ended relative to the stronghold's pieces, and the blocks in a cross
     * around it from three above to eight below (# rock, B masonry, . air, w water, l lava).
     */
    private void logSurroundings(ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        var structure = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)
                .getValueOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.STRONGHOLD);
        var start = level.getChunk(located).getStartForStructure(structure);
        if (start != null) {
            double nearest = Double.MAX_VALUE;
            String piece = "?";
            for (var each : start.getPieces()) {
                var box = each.getBoundingBox();
                double dx = Math.max(0, Math.max(box.minX() - p.getX(), p.getX() - box.maxX() - 1));
                double dy = Math.max(0, Math.max(box.minY() - p.getY(), p.getY() - box.maxY() - 1));
                double dz = Math.max(0, Math.max(box.minZ() - p.getZ(), p.getZ() - box.maxZ() - 1));
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d < nearest) {
                    nearest = d;
                    piece = each.getClass().getSimpleName() + " " + box;
                }
            }
            LOG.info("STRONGHOLD_PIECES count={} bounds={} nearest={} piece={}", start.getPieces().size(), start.getBoundingBox(),
                    String.format("%.1f", nearest), piece);
        }
        var here = p.blockPosition();
        for (int dy = 3; dy >= -8; dy--) {
            var row = new StringBuilder();
            for (int d = -4; d <= 4; d++) row.append(symbol(level.getBlockState(here.offset(d, dy, 0))));
            row.append("   ");
            for (int d = -4; d <= 4; d++) row.append(symbol(level.getBlockState(here.offset(0, dy, d))));
            LOG.info("STRONGHOLD_AROUND y={} x-row={}", here.getY() + dy, row);
        }
    }

    private static char symbol(net.minecraft.world.level.block.state.BlockState state) {
        if (state.isAir()) return '.';
        if (state.is(net.minecraft.world.level.block.Blocks.LAVA)) return 'l';
        if (!state.getFluidState().isEmpty()) return 'w';
        if (Excavate.masonry(state)) return 'B';
        return state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() ? ',' : '#';
    }

    /** Test-only diagnostic: surface height and block every four blocks toward the stronghold. */
    private static String ahead(ServerLevel level, BlockPos from, BlockPos target) {
        double dx = target.getX() - from.getX(), dz = target.getZ() - from.getZ(), length = Math.max(1, Math.hypot(dx, dz));
        var out = new StringBuilder();
        for (int d = 4; d <= 24; d += 4) {
            int x = from.getX() + (int) Math.round(dx / length * d), z = from.getZ() + (int) Math.round(dz / length * d);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            var block = level.getBlockState(new BlockPos(x, y - 1, z)).getBlock();
            out.append(d).append(':').append(y).append(block == net.minecraft.world.level.block.Blocks.WATER ? "w" : "").append(' ');
        }
        return out.toString().trim();
    }

    /** No canopy over the start or four blocks around it, so a thrown eye stays in view. */
    private static boolean open(ServerLevel level, BlockPos at) {
        for (int dx = -4; dx <= 4; dx += 4) for (int dz = -4; dz <= 4; dz += 4)
            if (level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX() + dx, at.getZ() + dz)
                    != level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX() + dx, at.getZ() + dz)) return false;
        return true;
    }

    private static BlockPos surface(ServerLevel level, int x, int z) {
        // Neighbours finished too, so their trees and features no longer change this column between runs.
        for (int cx = -1; cx <= 1; cx++) for (int cz = -1; cz <= 1; cz++) level.getChunk((x >> 4) + cx, (z >> 4) + cz);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        var below = level.getBlockState(new BlockPos(x, y - 1, z));
        if (!below.getFluidState().isEmpty() || y < level.getSeaLevel() || y > level.getSeaLevel() + 40) return null;
        return new BlockPos(x, y, z);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
