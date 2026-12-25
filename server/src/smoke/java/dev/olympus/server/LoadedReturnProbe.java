package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Disposable winding stairs. Both routes include a blind corner away from the destination. */
public final class LoadedReturnProbe {
    private final StairQueueProbe queue = new StairQueueProbe();
    private final MinerRouteProbe miner = new MinerRouteProbe();
    private final BrokenReturnProbe broken = new BrokenReturnProbe();
    private final ForestReturnProbe forest = new ForestReturnProbe();
    private final DeepReturnProbe deep = new DeepReturnProbe();
    private final SpawnShelfProbe spawnShelf = new SpawnShelfProbe();
    private final PatientEscapeProbe patient = new PatientEscapeProbe();
    private final MineLandingProbe landing = new MineLandingProbe();
    private final ArtemisLiftProbe hop = new ArtemisLiftProbe();
    private final ArtemisBankProbe artemisBank = new ArtemisBankProbe();
    private final OrionFloodProbe orionFlood = new OrionFloodProbe();
    private final AtlasFloodProbe atlasFlood = new AtlasFloodProbe();
    private final DripstoneLiftProbe dripLift = new DripstoneLiftProbe();
    private final CopperCapProbe copperCap = new CopperCapProbe();
    private final SlippedReturnProbe slippedReturn = new SlippedReturnProbe();
    private final PackedPorchProbe packedPorch = new PackedPorchProbe();
    private final HadesSnowProbe hadesSnow = new HadesSnowProbe();
    private final RidgeWalkerProbe ridgeWalker = new RidgeWalkerProbe();
    private final AtlasSlopeProbe slope = new AtlasSlopeProbe();
    private final HadesBankProbe hadesBank = new HadesBankProbe();
    private final SmithBayProbe smith = new SmithBayProbe();
    private final BlockedMineProbe blockedMine = new BlockedMineProbe();
    private final FieldCellarProbe cellar = new FieldCellarProbe();
    private final FloodedTreadProbe flooded = new FloodedTreadProbe();
    private final CappedBranchProbe cappedBranch = new CappedBranchProbe();
    private final SiteHaulProbe siteHaul = new SiteHaulProbe();
    private final MineStreamProbe stream = new MineStreamProbe();
    private final YardValleyProbe valleyYard = new YardValleyProbe();
    private final HouseVisitProbe houseVisit = new HouseVisitProbe();
    private final MillStockProbe millStock = new MillStockProbe();
    private final SharedExitProbe sharedExit = new SharedExitProbe();
    private final FieldReturnProbe fieldReturn = new FieldReturnProbe();
    private final StairLavaProbe lava = new StairLavaProbe();
    private final ProspectLavaProbe prospectLava = new ProspectLavaProbe();
    private final EdgeReturnProbe edge = new EdgeReturnProbe();
    private final LavaLipProbe lip = new LavaLipProbe();
    private final StairCreeperProbe creeper = new StairCreeperProbe();
    private final AthenaPoolProbe pool = new AthenaPoolProbe();
    private final IrisPatrolProbe patrol = new IrisPatrolProbe();
    private final LavaPatrolProbe lavaPatrol = new LavaPatrolProbe();
    private final LowerTunnelProbe lowerTunnel = new LowerTunnelProbe();
    private final ChestAscentProbe chestAscent = new ChestAscentProbe();
    private final boolean ridge = Boolean.getBoolean("olympus.test.ridgeReturn");
    private final boolean far = ridge && "far".equals(System.getProperty("olympus.test.shaftReturn"));
    private final boolean south = ridge && "south".equals(System.getProperty("olympus.test.valleyReturn"));
    private final boolean raised = ridge && "raised".equals(System.getProperty("olympus.test.valleyReturn"));
    private final boolean high = raised || ridge && "high".equals(System.getProperty("olympus.test.valleyReturn"));
    private final boolean town = far || south || ridge && Boolean.getBoolean("olympus.test.valleyReturn")
            && Boolean.getBoolean("olympus.test.valleyTown");
    private static final BlockPos HOME = new BlockPos(-10, 94, 20);
    private static final BlockPos GRAVEL = new BlockPos(-3, 59, 44);
    private boolean invited;
    private int ticks;
    private int highest;
    private boolean turned, scoutHome, escortHome, cleared;
    private boolean carriedRock;

    public void prepare(MinecraftServer server) {
        if (chestAscent.selected()) return;
        if (ridge && siteHaul.enabled()) return;
        if (ridge && sharedExit.selected()) return;
        if (ridge && (houseVisit.selected() || millStock.selected())) return;
        if (ridge && lowerTunnel.selected()) {
            lowerTunnel.prepare(server);
            return;
        }
        if (ridge && "atlasSlope".equals(System.getProperty("olympus.test.shaftReturn"))) return;
        if (Boolean.getBoolean("olympus.test.brokenReturn")) broken.prepare(server);
        if (Boolean.getBoolean("olympus.test.orionRoute")) miner.prepare(server);
        if (Boolean.getBoolean("olympus.test.stairQueue")) queue.prepare(server);
        var cells = Blueprint.house("rustic", 7, 7, "oak", town ? 2 : 1).blocks();
        var entry = new ProjectJournal.Entry(1, "Rustic house", "built",
                town ? -13 : high ? 0 : ridge ? 1 : -13, town ? 103 : ridge ? 104 : 94,
                town ? -33 : high ? -23 : ridge ? -24 : 17, 7, 7,
                List.of("Atlas", "Hermes", "Athena"), cells, IntStream.range(0, cells.size()).boxed().toList());
        try {
            Files.writeString(server.getWorldPath(LevelResource.ROOT).resolve("olympus-project.json"),
                    new Gson().toJson(entry), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static int surface(int x) { return Math.clamp(x + 81, 94, 99); }

    private static void mine(ServerLevel level) {
        for (int x = -14; x <= 27; x++) for (int z = 12; z <= 49; z++)
            level.setBlock(new BlockPos(x, surface(x) - 1, z), Blocks.STONE.defaultBlockState(), 2);
        var stairs = new ArrayList<BlockPos>();
        stairs.add(new BlockPos(10, 80, 16));
        stairs.add(new BlockPos(10, 80, 17));
        for (int x = 10; x <= 14; x++) stairs.add(new BlockPos(x, 80, 15));
        for (int z = 17; z <= 30; z++) stairs.add(new BlockPos(9, z + 64, z));
        stairs.add(new BlockPos(-5, 57, 46));
        stairs.add(new BlockPos(-5, 57, 45));
        for (int x = -4; x <= 1; x++) stairs.add(new BlockPos(x, x + 62, 45));
        stairs.add(new BlockPos(1, 63, 44));
        for (int x = 1; x <= 22; x++) stairs.add(new BlockPos(x, x + 62, 43));
        // At Y84 the next level step goes east, away from home. Then the
        // only way through the roof continues five blocks above the home.
        stairs.add(new BlockPos(23, 84, 43));
        for (int z = 42; z >= 28; z--) stairs.add(new BlockPos(23, 127 - z, z));
        carve(level, stairs);
        level.setBlock(new BlockPos(-5, 57, 44), Blocks.FURNACE.defaultBlockState(), 2);
        // The direct route towards home is soft enough to dig by hand.
        level.setBlock(GRAVEL, Blocks.GRAVEL.defaultBlockState(), 2);
    }

    static void carve(ServerLevel level, List<BlockPos> stairs) {
        for (var foot : stairs) {
            for (var cell : BlockPos.betweenClosed(foot.offset(-1, -1, -1), foot.offset(1, 3, 1)))
                if (cell.getY() < surface(cell.getX())) level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
        }
        for (var foot : stairs) {
            var tread = foot.getY() <= 58 ? Blocks.DIRT : Blocks.STONE;
            level.setBlock(foot.below(), tread.defaultBlockState(), 2);
            for (int i = 0; i < 3; i++) level.setBlock(foot.above(i), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static void equip(ServerPlayer p, Vec3 feet) {
        p.snapTo(feet);
        p.connection.resetPosition();
        var inv = p.getInventory();
        if (!inv.isEmpty()) throw new AssertionError("Expected a fresh worker");
        for (int n = 5; n < 36; n++) inv.setItem(n, new ItemStack(Items.COBBLESTONE, 64));
        inv.setItem(0, new ItemStack(Items.STONE_PICKAXE));
        inv.setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
        inv.setItem(2, new ItemStack(Items.DIAMOND, 2));
        inv.setItem(3, new ItemStack(Items.COBBLESTONE, 24));
        inv.setItem(4, new ItemStack(Items.DIRT, 11));
    }

    // Recreate the small landing where a miner stopped on a generated hillside.
    private boolean ridgeReturn(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Orion");
        }
        var p = server.getPlayerList().getPlayerByName("AI.Orion");
        if (p == null) return false;
        if (List.of("gravelHop", "gravelWatch").contains(System.getProperty("olympus.test.shaftReturn", "")))
            return blockedHop(server, (EntityPlayerMPFake) p, "gravelWatch".equals(System.getProperty("olympus.test.shaftReturn")));
        boolean patch = "patch".equals(System.getProperty("olympus.test.shaftReturn"));
        if (far || patch || Boolean.getBoolean("olympus.test.shaftReturn"))
            return shaftReturn(server, (EntityPlayerMPFake)p, patch, command);
        boolean valley = south || Boolean.getBoolean("olympus.test.valleyReturn");
        var start = valley ? new BlockPos(-18, 100, -3) : new BlockPos(109, 129, 40);
        if (south) start = new BlockPos(37, 102, 41);
        if (valley && Boolean.getBoolean("olympus.test.westBank")) start = new BlockPos(-38, 103, -22);
        if (valley && Boolean.getBoolean("olympus.test.ravineReturn")) start = new BlockPos(-21, 98, -13);
        ++ticks;
        if (ticks == 1 && high) {
            server.tickRateManager().setTickRate(100);
            var world = server.overworld();
            // Fixture only. Reconstruct the last twenty spent treads of Hephaestus's
            // shaft on the same seed. Leave the cap, banks and the surface untouched.
            start = new BlockPos(54, 120, 21);
            world.getChunkAt(start);
            for (int i = 0; i <= 20; i++) {
                var tread = start.offset(0, -i, -i);
                for (int rise = 0; rise <= (i == 0 ? 2 : 3); rise++)
                    world.setBlock(tread.above(rise), Blocks.AIR.defaultBlockState(), 2);
            }
            if (raised) {
                // The previous ascent already paid for its first cut and support.
                world.setBlock(start.above(3), Blocks.AIR.defaultBlockState(), 2);
                world.setBlock(start, Blocks.COBBLESTONE.defaultBlockState(), 2);
                start = start.above();
            }
            equip(p, Vec3.atBottomCenterOf(start));
            var stone = new ItemStack(Items.STONE_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 93);
            p.getInventory().setItem(0, stone);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - (raised ? 26 : 27));
            p.getInventory().setItem(4, iron);
            p.getInventory().setItem(5, new ItemStack(Items.CRAFTING_TABLE));
            p.getInventory().setItem(6, new ItemStack(Items.OAK_PLANKS, 10));
            if (raised) p.getInventory().setItem(2, new ItemStack(Items.RAW_IRON, 2));
            p.getFoodData().setFoodLevel(13);
            p.getFoodData().setSaturation(0);
            Olympus.LOG.info("HIGH start={} {}", start, CaveAscent.landingView((EntityPlayerMPFake) p));
        } else if (ticks == 1 && valley) {
            server.tickRateManager().setTickRate(100);
            var world = server.overworld();
            world.getChunkAt(start);
            var landing = BlockPos.betweenClosedStream(start.offset(-3,-5,-3),start.offset(3,5,3)).map(BlockPos::immutable).filter(at ->
                    world.getBlockState(at.below()).isSolidRender() && world.getBlockState(at).isAir()
                    && world.getBlockState(at.above()).isAir()).min(java.util.Comparator.comparingDouble(start::distSqr)).orElseThrow();
            Olympus.LOG.info("VALLEY start={}", landing);
            equip(p, Vec3.atBottomCenterOf(landing));
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.OAK_LOG, 41));
            p.getInventory().setItem(35, ItemStack.EMPTY);
            p.getFoodData().setFoodLevel(Integer.getInteger("olympus.test.valleyHunger", 20));
            p.getFoodData().setSaturation(0);
        } else if (ticks == 1) {
            server.tickRateManager().setTickRate(100);
            var world = server.overworld();
            world.getChunkAt(start);
            for (var cell : BlockPos.betweenClosed(start, start.offset(1, 4, 1)))
                world.setBlock(cell, Blocks.AIR.defaultBlockState(), 2);
            for (int y = 1; y <= 4; y++) world.setBlock(start.north().above(y), Blocks.AIR.defaultBlockState(), 2);
            boolean snow = Boolean.getBoolean("olympus.test.snowRidge");
            if (snow || Boolean.getBoolean("olympus.test.buriedRidge")) {
                // A three-cell landing with a low roof and a misleading step toward the spruce.
                for (var pos : BlockPos.betweenClosed(start.above(2), start.offset(1, 4, 1)))
                    world.setBlock(pos, (snow ? Blocks.SNOW_BLOCK : Blocks.DIRT).defaultBlockState(), 2);
                world.setBlock(start.offset(1, 0, 1), Blocks.DIRT.defaultBlockState(), 2);
                world.setBlock(start.north().above(3), Blocks.STONE.defaultBlockState(), 2);
                world.setBlock(start.north().above(4), Blocks.DIRT.defaultBlockState(), 2);
            }
            equip(p, Vec3.atBottomCenterOf(start));
            p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 14));
        }
        if (ticks == 20) command.accept("mode Orion civilization");
        if (high) {
            carriedRock |= p.getOffhandItem().is(Items.COBBLESTONE) && p.getOffhandItem().getCount() == 64;
            if (p.onGround()) highest = Math.max(highest, p.getBlockY());
        }
        if (high && ticks > 800 && p.blockPosition().distSqr(new BlockPos(54, 121, 21)) < 9)
            throw new AssertionError("No progress from high mine landing");
        if (valley && ticks >= (south ? 6000 : 2400)) throw new AssertionError("Forest return stalled at " + p.blockPosition());
        if (ticks > 7600 || p.isDeadOrDying() || p.getInventory().countItem(raised ? Items.RAW_IRON : Items.DIAMOND) != 2)
            throw new AssertionError("Ridge haul stalled or lost at " + p.blockPosition());
        var home = town ? new BlockPos(-10, 103, -30) : high ? new BlockPos(3, 104, -20) : new BlockPos(4, 104, -21);
        double distance = valley ? p.position().distanceToSqr(Vec3.atBottomCenterOf(home)) : p.blockPosition().distSqr(home);
        if (distance > 8 * 8 || !p.onGround()) return false;
        if (high && (!carriedRock || !p.getOffhandItem().isEmpty() || highest < 127))
            throw new AssertionError("Failed to restore carried rock after ascent, highest=" + highest
                    + " carried=" + carriedRock + " offhand=" + p.getOffhandItem());
        Olympus.LOG.info("{} arrival={} ticks={} hunger={}", high ? "HIGH" : valley ? "VALLEY" : "RIDGE", p.blockPosition(), ticks,
                p.getFoodData().getFoodLevel());
        return true;
    }

    private Skill escape;
    private int approaches;

    // After freeing her feet from gravel, Iris was on the highest stair.
    // Repeated approaches toward town spent every jump on the same two treads.
    // With two free slots, a loaded miner can cut directly. With three, keep
    // the older regression for six failed approaches before watchdog rescue.
    private boolean blockedHop(MinecraftServer server, EntityPlayerMPFake p, boolean watchdog) {
        var start = new BlockPos(111, -38, 228);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            var level = server.overworld();
            level.getChunkAt(start);
            for (var cell : BlockPos.betweenClosed(start.offset(-4, -2, -4), start.offset(4, 7, 4)))
                level.setBlock(cell, Blocks.DEEPSLATE.defaultBlockState(), 2);
            for (int i = -1; i <= 1; i++) {
                var tread = start.offset(0, i, i);
                for (int j = 0; j < 3; j++) level.setBlock(tread.above(j), Blocks.AIR.defaultBlockState(), 2);
            }
            equip(p, Vec3.atBottomCenterOf(start.south().above()));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 12));
            p.getInventory().setItem(33, new ItemStack(Items.DIAMOND_PICKAXE));
            if (watchdog) p.getInventory().setItem(32, ItemStack.EMPTY);
            p.getInventory().setItem(34, ItemStack.EMPTY);
            p.getInventory().setItem(35, ItemStack.EMPTY);
            p.getFoodData().setFoodLevel(13);
            p.getFoodData().setSaturation(0);
            return false;
        }
        if (ticks < 24) return false;
        if (escape == null) {
            if (!p.onGround()) return false;
            escape = approaches < 6 ? new LoadedReturn(StockProbe.tasks(), new BlockPos(3, 104, -20))
                    : CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
            if (escape == null) throw new AssertionError("Missing rescue " + CaveAscent.landingView(p));
        }
        if (!p.isAlive() || p.getInventory().countItem(Items.DIAMOND) != 2 || ticks > 1200
                || p.onGround() && p.getBlockY() <= start.getY())
            throw new AssertionError("Mine tread stalled at " + p.blockPosition());
        if (p.onGround() && p.getBlockY() >= start.getY() + 2) {
            if (approaches != (watchdog ? 6 : 0) || p.getInventory().getNonEquipmentItems().stream()
                    .noneMatch(stack -> stack.is(Items.DIAMOND_PICKAXE) && stack.getDamageValue() > 0))
                throw new AssertionError("Unexpected unpaid or delayed ascent after " + approaches + " attempts");
            escape.stop(p);
            Olympus.LOG.info("MINE_HOP rejoined={} ticks={} approaches={}", p.blockPosition(), ticks, approaches);
            return true;
        }
        if (Solo.tick(escape, p) != Skill.Outcome.RUNNING) {
            escape.stop(p);
            if (++approaches > 6) throw new AssertionError("Failed to climb from " + p.position() + " " + escape.detail());
            escape = null;
        }
        return false;
    }

    /** Reproduce a three-high uphill dead end with an overhanging snow shelf. */
    private boolean shaftReturn(MinecraftServer server, EntityPlayerMPFake p, boolean patch, Consumer<String> command) {
        var start = new BlockPos(121, 139, 12);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            var level = server.overworld();
            level.getChunkAt(start);
            for (var cell : BlockPos.betweenClosed(start.offset(-8, -2, -8), start.offset(8, 7, 8))) {
                int rise = cell.getY() - start.getY();
                boolean shaft = cell.atY(start.getY()).equals(start) && rise >= 0 && rise < 3;
                boolean stair = cell.atY(start.getY()).equals(start.north()) && rise >= -1 && rise < 2;
                boolean lid = patch && rise == 3 && cell.atY(start.getY()).distManhattan(start) <= 1;
                var block = shaft || stair || rise > 3 ? Blocks.AIR : lid ? Blocks.COBBLESTONE
                        : !patch && rise >= 2 ? Blocks.SNOW_BLOCK : Blocks.STONE;
                level.setBlock(cell, block.defaultBlockState(), 2);
            }
            if (far) {
                // Give the artificial shelf a walkable west descent rather than
                // a sheer drop into the surrounding generated terrain.
                for (int x = 8; x <= 22; x++) {
                    var foot = start.offset(-x, 4 - (x - 8) / 2, 0);
                    level.setBlock(foot.below(), Blocks.STONE.defaultBlockState(), 2);
                    for (int y = 0; y < 3; y++) level.setBlock(foot.above(y), Blocks.AIR.defaultBlockState(), 2);
                }
            }
            equip(p, Vec3.atBottomCenterOf(start));
            p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
            if (far) p.getInventory().setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 1));
            return false;
        }
        // Exercise the actual civilization planner after a trail-less reload.
        // There is no direct rescue command and no chest within reach.
        if (far) {
            if (ticks == 20) command.accept("mode Orion civilization");
            if (ticks > 2400 || !p.isAlive() || p.getInventory().countItem(Items.DIAMOND) != 2)
                throw new AssertionError("Far haul stalled or lost at " + p.blockPosition());
            var home = new BlockPos(-10, 103, -30);
            highest = Math.max(highest, p.getBlockY());
            if (highest < start.getY() + 4 || p.blockPosition().distSqr(home) > 128 * 128 || !p.onGround()) return false;
            Olympus.LOG.info("FAR_SHAFT rejoined={} highest={} ticks={}", p.blockPosition(), highest, ticks);
            return true;
        }
        if (ticks < 24) return false;
        if (ticks >= 1200 || !p.isAlive() || p.getInventory().countItem(Items.DIAMOND) != 2)
            throw new AssertionError("Blocked in snow shaft at " + p.blockPosition());
        if (escape == null) {
            if (!p.onGround()) return false;
            escape = CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
            if (escape == null) throw new AssertionError("No shaft escape " + CaveAscent.landingView(p));
        }
        var result = Solo.tick(escape, p);
        if (result == Skill.Outcome.RUNNING) return false;
        escape.stop(p);
        if (result != Skill.Outcome.SUCCESS || p.getBlockY() < start.getY() + 4)
            throw new AssertionError("Failed to surface at " + p.position() + " " + escape.detail()
                    + " " + CaveAscent.landingView(p));
        if (patch) for (var cell : BlockPos.betweenClosed(start.offset(-1, 3, -1), start.offset(1, 3, 1))) {
            if (cell.distManhattan(start.above(3)) <= 1 && !p.level().getBlockState(cell).is(Blocks.COBBLESTONE))
                throw new AssertionError("Removed a patched ceiling at " + cell);
        }
        Olympus.LOG.info("SHAFT_RETURN top={} ticks={}", p.blockPosition(), ticks);
        return true;
    }

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (chestAscent.selected()) return chestAscent.tick(server, command);
        if (ridge && sharedExit.selected()) return sharedExit.tick(server, command);
        if (ridge && millStock.selected()) return millStock.tick(server, command);
        if (ridge && houseVisit.selected()) return houseVisit.tick(server, command);
        if (ridge && "atlasSlope".equals(System.getProperty("olympus.test.shaftReturn"))) return slope.tick(server);
        if (ridge && List.of("athenaPool", "athenaNorth").contains(System.getProperty("olympus.test.shaftReturn","")))
            return pool.tick(server, command);
        if (ridge && List.of("irisPatrol", "orionArcher").contains(System.getProperty("olympus.test.shaftReturn", "")))
            return patrol.tick(server, command);
        if (ridge && "lavaPatrol".equals(System.getProperty("olympus.test.shaftReturn")))
            return lavaPatrol.tick(server, command);
        if (ridge && lowerTunnel.selected()) return lowerTunnel.tick(server, command);
        if (ridge && List.of("creeper", "creeperFuse").contains(System.getProperty("olympus.test.shaftReturn","")))
            return creeper.tick(server, command);
        if (ridge && "lip".equals(System.getProperty("olympus.test.shaftReturn")))
            return lip.tick(server, command);
        if (ridge && "smith".equals(System.getProperty("olympus.test.shaftReturn")))
            return smith.tick(server, command);
        if (ridge && blockedMine.enabled()) return blockedMine.tick(server, command);
        if (ridge && "fieldCellar".equals(System.getProperty("olympus.test.shaftReturn")))
            return cellar.tick(server, command);
        if (ridge && flooded.enabled()) return flooded.tick(server, command);
        if (ridge && cappedBranch.enabled()) return cappedBranch.tick(server, command);
        if (ridge && siteHaul.enabled()) return siteHaul.tick(server, command);
        if (ridge && "hermes".equals(System.getProperty("olympus.test.shaftReturn")))
            return stream.tick(server, command);
        if (ridge && List.of("yardValley", "yardWest", "yardDoor", "yardBench").contains(System.getProperty("olympus.test.shaftReturn", "")))
            return valleyYard.tick(server, command);
        if (ridge && List.of("fieldReturn", "fieldLunch", "fieldMiner", "fieldHurt", "fieldStarving").contains(System.getProperty("olympus.test.shaftReturn", "")))
            return fieldReturn.tick(server, command);
        if (ridge && "lava".equals(System.getProperty("olympus.test.shaftReturn")))
            return lava.tick(server, command);
        if (ridge && prospectLava.enabled()) return prospectLava.tick(server, command);
        if (ridge && "edge".equals(System.getProperty("olympus.test.shaftReturn")))
            return edge.tick(server, command);
        if (ridge && "hop".equals(System.getProperty("olympus.test.shaftReturn")))
            return hop.tick(server, command);
        if (ridge && "artemisBank".equals(System.getProperty("olympus.test.shaftReturn")))
            return artemisBank.tick(server, command);
        if (ridge && "orionFlood".equals(System.getProperty("olympus.test.shaftReturn")))
            return orionFlood.tick(server, command);
        if (ridge && "atlasFlood".equals(System.getProperty("olympus.test.shaftReturn")))
            return atlasFlood.tick(server, command);
        if (ridge && "dripLift".equals(System.getProperty("olympus.test.shaftReturn")))
            return dripLift.tick(server, command);
        if (ridge && "copperCap".equals(System.getProperty("olympus.test.shaftReturn")))
            return copperCap.tick(server, command);
        if (ridge && "slippedReturn".equals(System.getProperty("olympus.test.shaftReturn")))
            return slippedReturn.tick(server, command);
        if (ridge && "packedPorch".equals(System.getProperty("olympus.test.shaftReturn")))
            return packedPorch.tick(server, command);
        if (ridge && "hadesSnow".equals(System.getProperty("olympus.test.shaftReturn")))
            return hadesSnow.tick(server, command);
        if (ridge && java.util.List.of("ridgeHurt", "ridgeHaul", "ridgePowder").contains(System.getProperty("olympus.test.shaftReturn", "")))
            return ridgeWalker.tick(server, command);
        if (ridge && "hadesBank".equals(System.getProperty("olympus.test.shaftReturn")))
            return hadesBank.tick(server, command);
        if (ridge && "landing".equals(System.getProperty("olympus.test.shaftReturn")))
            return landing.tick(server, command);
        if (ridge && patient.enabled()) return patient.tick(server, command);
        if (ridge && "spawn".equals(System.getProperty("olympus.test.valleyReturn")))
            return spawnShelf.tick(server, command);
        if (ridge) return ridgeReturn(server, command);
        if (Boolean.getBoolean("olympus.test.brokenReturn")) return broken.tick(server, command);
        if (Boolean.getBoolean("olympus.test.orionRoute")) return miner.tick(server, command);
        if (Boolean.getBoolean("olympus.test.stairQueue")) return queue.tick(server, command);
        if (Boolean.getBoolean("olympus.test.deepReturn")) return deep.tick(server, command);
        if (Boolean.getBoolean("olympus.test.forestReturn")) return forest.tick(server, command);
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
            command.accept("spawn Hephaestus");
            command.accept("spawn Poseidon");
        }
        var a = server.getPlayerList().getPlayerByName("AI.Hades");
        var b = server.getPlayerList().getPlayerByName("AI.Hephaestus");
        var scout = server.getPlayerList().getPlayerByName("AI.Atlas");
        var escort = server.getPlayerList().getPlayerByName("AI.Poseidon");
        if (a == null || b == null || scout == null || escort == null) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            mine(server.overworld());
            equip(a, new Vec3(10.5, 80, 16.4));
            equip(b, new Vec3(-4.5, 57, 46.5));
            scout.snapTo(new Vec3(-4.5, 57, 45.4));
            scout.connection.resetPosition();
            // A lightly equipped miner with room in his pack blocks the narrow
            // stairs. He has gear for another trip but two workers behind him.
            escort.snapTo(new Vec3(-2.5, 59, 45.5));
            escort.connection.resetPosition();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(21);
            escort.getInventory().setItem(0, pick);
            escort.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 5));
        }
        if (ticks == 20) {
            command.accept("mode Atlas civilization");
            command.accept("mode Hades civilization");
            command.accept("mode Hephaestus civilization");
        }
        if (ticks == 75) {
            if (scout.getBlockY() >= escort.getBlockY() || escort.distanceToSqr(scout) > 9
                    || !escort.hasLineOfSight(scout) || !(escort instanceof EntityPlayerMPFake miner)
                    || !LoadedReturn.hasClimberBelow(miner)) throw new AssertionError("Missing visible queue on the lower stairs");
            command.accept("mode Poseidon civilization");
        }
        if (ticks > 1800) throw new AssertionError("Haul timed out at " + a.blockPosition() + " / " + b.blockPosition()
                + " / " + scout.blockPosition() + " / " + escort.blockPosition());
        if (ticks % 120 == 0) command.accept("inspect Hephaestus");
        if (!server.overworld().getBlockState(GRAVEL).is(Blocks.GRAVEL))
            throw new AssertionError("Dug through the gravel instead of clearing the stairs");
        if (b.onGround()) {
            if (highest < 99 && b.getBlockY() < highest - 1)
                throw new AssertionError("Returned down mine from Y" + highest + " to " + b.blockPosition());
            highest = Math.max(highest, b.getBlockY());
            turned |= b.blockPosition().equals(new BlockPos(23, 84, 43));
        }
        for (var p : List.of(a, b)) {
            var inv = p.getInventory();
            if (!p.isAlive() || p.getHealth() != 20 || !inv.getItem(0).is(Items.STONE_PICKAXE)
                    || inv.getItem(0).getDamageValue() != 0 || inv.countItem(Items.DIAMOND) != 2
                    || inv.countItem(Items.COBBLESTONE) != 31 * 64 + 24 || inv.countItem(Items.DIRT) != 11)
                throw new AssertionError("Damage, loss or unexpected excavation");
        }
        if (!scoutHome) {
            if (!scout.getInventory().isEmpty() || scout.getHealth() != 20) throw new AssertionError("Lost the empty-handed scout");
            if (scout.blockPosition().distSqr(HOME) <= 81) {
                scoutHome = true;
                command.accept("mode Atlas manual");
            }
        }
        if (!escortHome) {
            var inv = escort.getInventory();
            if (!escort.isAlive() || escort.getHealth() != 20 || !inv.getItem(0).is(Items.STONE_PICKAXE)
                    || inv.getItem(0).getDamageValue() != 21 || inv.countItem(Items.COBBLESTONE) != 5
                    || inv.getFreeSlot() < 0) throw new AssertionError("Miner with spare room lost goods or dug a new route");
            cleared |= escort.onGround() && escort.getBlockY() == 99;
            if (escort.blockPosition().distSqr(HOME) <= 81) {
                if (!cleared) throw new AssertionError("Did not clear the occupied staircase");
                escortHome = true;
                command.accept("mode Poseidon manual");
            }
        }
        if (!scoutHome || !escortHome || a.blockPosition().distSqr(HOME) > 81 || b.blockPosition().distSqr(HOME) > 81)
            return false;
        if (!turned || highest < 99) throw new AssertionError("Missed the high exit");
        Olympus.LOG.info("LOADED_RETURN ticks={} Hades={} Hephaestus={} peak={} cuts=0 diamonds=4 unarmedScout=true spareRoom=true",
                ticks, a.blockPosition(), b.blockPosition(), highest);
        return true;
    }
}
