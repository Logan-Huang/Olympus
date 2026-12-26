package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Disposable flat world only. The supplier receives a bill, a pick and no outcrop coordinates. */
public final class MaterialTripProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final int distance = Math.clamp(Integer.getInteger("olympus.test.materialRoute", 128), 110, 4000);
    private final boolean shallows = Boolean.getBoolean("olympus.test.shallowClay");
    private final WaysideClayProbe wayside = !shallows && "waysideClay".equals(System.getProperty("olympus.test.timberRoute"))
            ? new WaysideClayProbe() : null;
    private final boolean mangrove = wayside != null || "mangrove".equals(System.getProperty("olympus.test.timberRoute"));
    private final TimberDeliveryProbe delivery = !shallows && "siteFloor".equals(System.getProperty("olympus.test.timberRoute"))
            ? new TimberDeliveryProbe() : null;
    private final boolean timber = mangrove || delivery != null || Boolean.getBoolean("olympus.test.timberRoute");
    private int returnedLogs, crafts;
    private int ticks, farthest, climb;
    private BlockPos home;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private boolean firing;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(180);
            home = p.blockPosition().immutable();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.BREAD, 24));
            for (String missing : List.of("spore_blossom", "sulfur")) {
                var search = SchematicSupply.next(tasks, miner, p, missing, 1, 0, List.of(),
                        home.offset(-2, 0, -2), home.offset(2, 3, 2));
                if (!(search instanceof MaterialTrip scout) || !missing.equals(scout.item()))
                    throw new AssertionError("No search without a sighting for " + missing + ": " + search);
            }
            if (shallows) {
                trip = new MaterialTrip(tasks.claims(), p, "clay_ball", 4,
                        home.offset(-2, 0, -2), home.offset(2, 3, 2));
                var shore = home.relative(trip.heading(), distance);
                for (int i = -4; i <= 4; i++) for (int d = 0; d < 3; d++) {
                    var bed = shore.relative(trip.heading().getClockWise(), i).relative(trip.heading(), d);
                    level.getChunkAt(bed);
                    level.setBlockAndUpdate(bed.below(2), net.minecraft.world.level.block.Blocks.CLAY.defaultBlockState());
                    level.setBlockAndUpdate(bed.below(), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
                }
            } else if (timber) {
                p.getInventory().setItem(2, new ItemStack(Items.STONE_AXE));
                if (mangrove && Procure.stock(p, "mangrove_log") != 0) throw new AssertionError("Expected an empty timber pack");
                trip = delivery != null ? delivery.start(tasks, miner, p, home)
                        : MaterialTrip.expedition(tasks.claims(), p, mangrove ? "mangrove_log" : "spruce_log", mangrove ? 1 : 4,
                                home.offset(-2, 0, -2), home.offset(2, 3, 2), 0);
                // A flat route would miss scouts that cannot descend more than
                // three blocks from the crest of a hill. Ordinary one-high treads.
                boolean cliff = Boolean.getBoolean("olympus.test.bankReturn");
                for (int k = 0; k < 32; k++) {
                    // Keep clear of smokeMining's protected ceiling over spawn.
                    var center = home.relative(trip.heading(), 94 + k);
                    for (int across = -48; across <= 48; across++) {
                        var tread = center.relative(trip.heading().getClockWise(), across);
                        if (k % 16 == 0 || k == 31) level.getChunkAt(tread);
                        for (int y = 0; y < Math.min(k, cliff && k >= 29 ? 0 : 31 - k); y++)
                            level.setBlockAndUpdate(tread.above(y), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
                    }
                }
                var trunk = home.relative(trip.heading(), distance);
                level.getChunkAt(trunk);
                if (mangrove) {
                    // At eye level there are roots. Find the raised stem by sight.
                    level.setBlockAndUpdate(trunk, Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState());
                    level.setBlockAndUpdate(trunk.above(), Blocks.MANGROVE_ROOTS.defaultBlockState());
                    trunk = trunk.above(2);
                }
                var log = mangrove ? Blocks.MANGROVE_LOG : Blocks.SPRUCE_LOG;
                var crown = mangrove ? Blocks.MANGROVE_LEAVES : Blocks.SPRUCE_LEAVES;
                for (int y = 0; y < 5; y++) level.setBlockAndUpdate(trunk.above(y), log.defaultBlockState());
                for (int y = 3; y <= 5; y++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
                    if (dx != 0 || dz != 0 || y == 5) level.setBlockAndUpdate(trunk.offset(dx, y, dz), crown.defaultBlockState());
                if (wayside != null) wayside.start(tasks, p, trip, home, distance);
            } else {
                // Model the earlier empty sweeps. No scout receives the location or a sighting.
                var forage = tasks.claims().vision.forage;
                for (int i = 0; forage.reach("red_terracotta") < distance && i < 16; i++)
                    forage.departed("red_terracotta", i % 4);
                var order = SchematicSupply.next(tasks, miner, p, "red_glazed_terracotta", 4, 0, List.of(),
                        home.offset(-2, 0, -2), home.offset(2, 3, 2));
                if (!(order instanceof MaterialTrip field)) throw new AssertionError("expected a terracotta run, got " + order);
                trip = field;
                var axis = net.minecraft.world.phys.Vec3.directionFromRotation(0, trip.heading().toYRot() + forage.offset("red_terracotta"));
                var wall = home.offset((int)Math.round(axis.x * distance), 0, (int)Math.round(axis.z * distance));
                for (int side = -3; side <= 3; side++) {
                    var at = wall.relative(trip.heading().getClockWise(), side);
                    level.getChunkAt(at);
                    level.setBlockAndUpdate(at, BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("red_terracotta")).defaultBlockState());
                }
            }
            tasks.start(miner, p, UUID.randomUUID(), trip, result -> end = result);
        }
        climb = Math.max(climb, p.getBlockY() - home.getY());
        farthest = Math.max(farthest, (int) Math.sqrt(p.blockPosition().distSqr(home)));
        if (delivery != null && end == null) delivery.interrupt(tasks, miner, p, trip, home, distance);
        if (wayside != null && end == null && crafts == 0) wayside.observe(p, trip);
        if (ticks % 500 == 0) Olympus.LOG.info("OUTCROP {} at={} stock={} ticks={}", trip.detail(), p.blockPosition(),
                Procure.stock(p, trip.item()), ticks);
        if (end == null && ticks < 2600 + 30 * distance + (delivery == null ? 0 : 3000)) return false;
        if (shallows) {
            if (end == null || !end.status().equals("succeeded") || Procure.stock(p, "clay_ball") < 4
                    || p.blockPosition().distSqr(home) > 9) throw new AssertionError("Clay trip " + end + " " + trip.detail());
            Olympus.LOG.info("CLAY_RETURN clay={} farthest={} ticks={}", Procure.stock(p,"clay_ball"), farthest, ticks);
            return true;
        }
        if (mangrove) return slabs(tasks, p);
        if (delivery != null) {
            if (farthest < distance - 6 || climb < 15)
                throw new AssertionError("Missed the spruce route, farthest=" + farthest + " climb=" + climb + " " + trip.detail());
            delivery.verify(tasks, p, end, trip, ticks);
            return true;
        }
        if (timber) {
            int logs = Procure.stock(p, "spruce_log");
            if (end == null || !end.status().equals("succeeded") || farthest < distance - 6
                    || climb < 15 || logs < 4 || p.blockPosition().distSqr(home) > 9)
                throw new AssertionError("Spruce trip " + end + " farthest " + farthest + " " + trip.detail() + " logs=" + logs);
            Olympus.LOG.info("TIMBER_RETURN spruce={} farthest={} climb={} ticks={}", logs, farthest, climb, ticks);
            return true;
        }
        if (firing) {
            if (end == null || !end.status().equals("succeeded") || Procure.stock(p, "red_glazed_terracotta") != 4
                    || Procure.stock(p, "red_terracotta") != 0) throw new AssertionError("Kiln " + end);
            Olympus.LOG.info("OUTCROP glazed the four collected blocks, ticks={}", ticks);
            return true;
        }
        if (end == null || !end.status().equals("succeeded") || farthest < distance - 5
                || Procure.stock(p, "red_terracotta") < 4 || p.blockPosition().distSqr(home) > 9)
            throw new AssertionError("Material run " + end + " at " + p.blockPosition() + " home " + home
                    + " farthest " + farthest + " " + trip.detail() + " stock=" + Procure.stock(p, "red_terracotta"));
        Olympus.LOG.info("OUTCROP brought 4 red terracotta home from {} blocks in {} ticks", farthest, ticks);
        firing = true;
        end = null;
        level.setBlockAndUpdate(p.blockPosition().east(2), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        p.getInventory().setItem(8, new ItemStack(Items.COAL));
        var kiln = SchematicSupply.next(tasks, miner, p, "red_glazed_terracotta", 4, 1, List.of(), null, null);
        if (kiln == null || kiln instanceof MaterialTrip) throw new AssertionError("Expected kiln, got " + kiln);
        tasks.start(miner, p, UUID.randomUUID(), kiln, result -> end = result);
        return false;
    }

    private boolean slabs(Tasks tasks, EntityPlayerMPFake p) {
        int logs = Procure.stock(p, "mangrove_log");
        int boards = Procure.stock(p, "mangrove_planks");
        int slabs = Procure.stock(p, "mangrove_slab");
        if (end == null || !end.status().equals("succeeded") || farthest < distance - 6
                || climb < 15 || p.blockPosition().distSqr(home) > 9)
            throw new AssertionError("Mangrove step " + crafts + " " + end + " " + trip.detail() + " logs=" + logs);
        if (crafts == 0) {
            if (logs < 1 || boards != 0 || slabs != 0) throw new AssertionError("Expected freshly gathered logs");
            if (wayside != null) wayside.verify(p, logs);
            returnedLogs = logs;
            SchematicRecipes.capture(p.level().getServer());
            p.level().setBlockAndUpdate(p.blockPosition().east(2), Blocks.CRAFTING_TABLE.defaultBlockState());
        } else if (logs != returnedLogs - 1 || boards != (crafts == 1 ? 4 : 1) || slabs != (crafts == 1 ? 0 : 6)) {
            throw new AssertionError("Mangrove accounting logs=" + logs + " planks=" + boards + " slabs=" + slabs);
        }
        if (crafts == 2) {
            Olympus.LOG.info("MANGROVE_RETURN logs={} slabs={} farthest={} climb={} ticks={}", returnedLogs, slabs, farthest, climb, ticks);
            return true;
        }
        var craft = crafts == 0 ? SchematicSupply.onSite(tasks, p, "mangrove_planks", 4)
                : SchematicSupply.onSite(tasks, p, "mangrove_slab", 2);
        if (craft == null) throw new AssertionError("No payable mangrove craft at step " + crafts);
        crafts++;
        end = null;
        tasks.start(miner, p, UUID.randomUUID(), craft, result -> end = result);
        return false;
    }
}
