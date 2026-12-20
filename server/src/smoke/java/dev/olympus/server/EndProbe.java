package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.structures.EndCityPieces;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Test-only End fixture in the disposable world's void ring, far from the main island: an arrival island
 * with End stone ridges, a ten-block void gap, a second island carrying a vanilla End ship placed by its
 * own structure piece (elytra frame, loot chests and sentry shulkers from the template's data markers), and
 * a vanilla city floor further out. Gear is given; the trip itself is the production job.
 */
public final class EndProbe {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final Agent HADES = new Agent("Hades", "Hades");
    static final int FEET = 60;
    static final BlockPos ARRIVAL = new BlockPos(343, FEET, 0);
    static final BlockPos SHIP = new BlockPos(407, FEET, -8);
    static final BlockPos CITY = new BlockPos(440, FEET, 2);
    static final int GAP_START = 353, GAP_END = 362;
    private int ticks;
    private Tasks tasks;
    private float lastHealth = -1;
    private double damage;
    private float lowest = 20;
    private int stoppedAt;
    private Vec3 stopPosition;
    private int finished;
    private final Map<String, Integer> given = new HashMap<>();

    public boolean tick(MinecraftServer server, Consumer<String> command, int phase) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        check(p != null, "missing worker");
        check(p.isAlive() && !p.isDeadOrDying(), "agent died at " + p.position() + " after " + ticks + " ticks");
        check(++ticks < 22000, "End city trip stalled: " + (tasks == null ? "" : tasks.state(HADES)) + " at " + p.position());
        var end = server.getLevel(Level.END);
        check(end != null, "no End dimension");
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            build(server, end);
            check(p.teleportTo(end, ARRIVAL.getX() + 0.5, FEET, ARRIVAL.getZ() + 0.5, Set.of(), -90, 0, true),
                    "End fixture entry failed");
            p.connection.resetPosition();
            equip(p);
            tasks = StockProbe.tasks();
            return false;
        }
        if (p.level() != end) return false;
        if (lastHealth >= 0 && p.getHealth() < lastHealth) damage += lastHealth - p.getHealth();
        lastHealth = p.getHealth();
        lowest = Math.min(lowest, p.getHealth());
        check(p.getY() > FEET - 6, "fell below the islands at " + p.position());
        if (ticks == 40) {
            command.accept("combat Hades true");
            command.accept("work Hades end_city");
        }
        if (ticks < 60) return false;
        if (ticks % 400 == 0) LOG.info("END ticks={} at={} state={} health={} blocks={}", ticks, p.position(),
                tasks.state(HADES), p.getHealth(), p.getInventory().countItem(Items.END_STONE));
        return phase == 171 ? stopMidBridge(p, command) : trip(p, end);
    }

    /** Owner stop while the agent is out over the void on its own bridge. It must keep standing there. */
    private boolean stopMidBridge(ServerPlayer p, Consumer<String> command) {
        if (stoppedAt == 0) {
            // Stop in the riskiest moment: leaning out past the last own block, sneaking, over the void.
            boolean overGap = p.getX() > GAP_START + 1.5 && p.getX() < GAP_END - 1 && Math.abs(p.getZ()) < 7;
            if (!overGap || !tasks.busy(HADES) || !tasks.state(HADES).startsWith("leaning out")) return false;
            // Wait until the body's centre is past the edge, over nothing.
            if (!p.level().getBlockState(BlockPos.containing(p.getX(), p.getY() - 0.5, p.getZ())).isAir()) return false;
            stoppedAt = ticks;
            stopPosition = p.position();
            LOG.info("END_STOP stop at={} onGround={} sneaking={} state={}", p.position(), p.onGround(),
                    p.isShiftKeyDown(), tasks.state(HADES));
            command.accept("stop Hades");
            return false;
        }
        check(!tasks.busy(HADES), "job continued after the owner stop");
        double moved = p.position().distanceTo(stopPosition);
        check(moved < 0.45 && Math.abs(p.getY() - stopPosition.y) < 0.05,
                "drifted after the stop: " + moved + " now " + p.position());
        if (ticks < stoppedAt + 200) return false;
        // Leaning out, the centre may be past the edge: any block under the footprint is support.
        var box = p.getBoundingBox();
        BlockPos below = null;
        for (double x : new double[]{box.minX + 0.01, box.maxX - 0.01})
            for (double z : new double[]{box.minZ + 0.01, box.maxZ - 0.01}) {
                var cell = BlockPos.containing(x, p.getY() - 0.5, z);
                if (p.level().getBlockState(cell).is(Blocks.END_STONE)) below = cell;
            }
        check(p.onGround() && below != null, "not standing on a block after the stop: " + p.position());
        LOG.info("END_STOP held={}ticks drift={} at={} onGround={} support={} damage={}", ticks - stoppedAt,
                Math.round(moved * 1000) / 1000.0, p.position(), p.onGround(), below.toShortString(), damage);
        return true;
    }

    private boolean trip(ServerPlayer p, ServerLevel end) {
        if (tasks.busy(HADES) || ticks < 80) return false;
        if (finished == 0) {
            finished = ticks;
            var inv = p.getInventory();
            var gained = new HashMap<String, Integer>();
            for (var stack : inv.getNonEquipmentItems()) {
                if (stack.isEmpty()) continue;
                gained.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
            }
            given.forEach((item, count) -> gained.computeIfPresent(item, (k, v) -> v - count > 0 ? v - count : null));
            gained.remove("end_stone");
            int loot = gained.entrySet().stream().filter(e -> !e.getKey().equals("elytra") && !e.getKey().equals("item_frame"))
                    .mapToInt(Map.Entry::getValue).sum();
            double away = Math.hypot(p.getX() - ARRIVAL.getX() - 0.5, p.getZ() - ARRIVAL.getZ() - 0.5);
            boolean frameGone = end.getEntitiesOfClass(ItemFrame.class, new AABB(SHIP).inflate(32)).isEmpty();
            long shulkers = end.getEntitiesOfClass(Shulker.class, new AABB(SHIP).inflate(32), s -> s.isAlive()).size();
            LOG.info("END_CITY ticks={} elytra={} frame={} loot={} gained={} endStone={} damage={} lowest={} away={} "
                            + "frameGone={} shulkersLeft={} state={}", ticks - 40, inv.countItem(Items.ELYTRA),
                    inv.countItem(Items.ITEM_FRAME), loot, gained, inv.countItem(Items.END_STONE),
                    Math.round(damage * 10) / 10.0, lowest, Math.round(away * 100) / 100.0, frameGone, shulkers,
                    tasks.state(HADES));
            check(inv.countItem(Items.ELYTRA) == 1, "no elytra brought back");
            check(inv.countItem(Items.ITEM_FRAME) == 1, "item frame not collected");
            check(loot >= 1, "no chest loot taken");
            check(away <= 2.5 && Math.abs(p.getY() - FEET) < 0.01, "did not return to the arrival point: " + p.position());
            check(frameGone, "elytra frame still hanging");
            // Elytra handoff for flight planning: wear it, then put the chestplate back on for a fight.
            check(Elytra.available((carpet.patches.EntityPlayerMPFake) p), "elytra not usable");
            var fake = (carpet.patches.EntityPlayerMPFake) p;
            int plates = bag(p, Items.IRON_CHESTPLATE);
            check(Elytra.wear(true).tick(fake) == Skill.Outcome.SUCCESS && Elytra.worn(fake), "could not wear the elytra");
            check(bag(p, Items.IRON_CHESTPLATE) == plates + 1 && bag(p, Items.ELYTRA) == 0,
                    "worn chestplate not kept in the bag");
            check(Elytra.wear(false).tick(fake) == Skill.Outcome.SUCCESS && !Elytra.worn(fake)
                    && bag(p, Items.ELYTRA) == 1, "could not put a chestplate back on");
            LOG.info("END_ELYTRA swap=ok chest={} durability={}", BuiltInRegistries.ITEM.getKey(
                    p.getItemBySlot(EquipmentSlot.CHEST).getItem()).getPath(), Elytra.durability(fake));
        }
        return ticks > finished + 5;
    }

    /** Pack only, not the worn slots. */
    private static int bag(ServerPlayer p, net.minecraft.world.item.Item item) {
        int count = 0;
        for (var stack : p.getInventory().getNonEquipmentItems()) if (stack.is(item)) count += stack.getCount();
        return count;
    }

    private void equip(ServerPlayer p) {
        var inv = p.getInventory();
        inv.clearContent();
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        inv.add(new ItemStack(Items.DIAMOND_SWORD));
        inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
        inv.add(new ItemStack(Items.BREAD, 16));
        for (var stack : inv.getNonEquipmentItems())
            if (!stack.isEmpty()) given.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(), stack.getCount(), Integer::sum);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    private static void build(MinecraftServer server, ServerLevel end) {
        for (int cx = (ARRIVAL.getX() - 16) >> 4; cx <= (CITY.getX() + 24) >> 4; cx++)
            for (int cz = -2; cz <= 2; cz++) end.getChunk(cx, cz);
        var stone = Blocks.END_STONE.defaultBlockState();
        // Arrival island with two raised ridges to quarry, clear of the straight line east along z=0.
        for (int x = 338; x <= GAP_START - 1; x++) for (int z = -6; z <= 6; z++) for (int y = FEET - 4; y < FEET; y++)
            end.setBlock(new BlockPos(x, y, z), stone, 2);
        for (int x = 345; x <= 349; x++) for (int y = FEET; y <= FEET + 1; y++) {
            for (int z = -4; z <= -2; z++) end.setBlock(new BlockPos(x, y, z), stone, 2);
            for (int z = 2; z <= 4; z++) end.setBlock(new BlockPos(x, y, z), stone, 2);
        }
        // The ship's island across the gap. The keel rests on it; the hold is four blocks up.
        for (int x = GAP_END + 1; x <= 424; x++) for (int z = -12; z <= 24; z++) for (int y = FEET - 4; y < FEET; y++)
            end.setBlock(new BlockPos(x, y, z), stone, 2);
        for (int x = 436; x <= 452; x++) for (int z = -4; z <= 14; z++) for (int y = FEET - 4; y < FEET; y++)
            end.setBlock(new BlockPos(x, y, z), stone, 2);
        var templates = server.getStructureTemplateManager();
        for (var spec : new Object[][]{{"ship", SHIP}, {"base_floor", CITY}}) {
            var piece = new EndCityPieces.EndCityPiece(templates, (String) spec[0], (BlockPos) spec[1], Rotation.NONE, true);
            piece.postProcess(end, end.structureManager(), end.getChunkSource().getGenerator(), end.getRandom(),
                    piece.getBoundingBox(), ChunkPos.containing((BlockPos) spec[1]), (BlockPos) spec[1]);
            LOG.info("END_FIXTURE piece={} box={}", spec[0], piece.getBoundingBox());
        }
        int frames = end.getEntitiesOfClass(ItemFrame.class, new AABB(SHIP).inflate(32)).size();
        int shulkers = end.getEntitiesOfClass(Shulker.class, new AABB(SHIP).inflate(40)).size();
        check(frames == 1 && shulkers >= 2, "vanilla ship fixture incomplete: frames=" + frames + " shulkers=" + shulkers);
        LOG.info("END_FIXTURE arrival={} gap={}..{} ship={} frames={} shulkers={}", ARRIVAL.toShortString(),
                GAP_START, GAP_END, SHIP.toShortString(), frames, shulkers);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
