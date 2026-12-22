package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Separate geometry-only and empty-start fixtures. The full scenario supplies natural terrain only. */
final class BaseProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private final boolean geometryOnly;
    private final boolean civilization;
    private final boolean rotated;
    private final boolean imported;
    private final boolean stock;
    private boolean planted;
    private final boolean grading;
    private boolean observedDirt;
    private final boolean siting;
    private final boolean stalledSurvey = Boolean.getBoolean("olympus.test.stalledSurvey");
    private BlockPos ridge;
    private final boolean relief;
    private final int[] starts = {0, -7, 7};
    private int next;
    private final boolean interrupted;
    private final boolean regroup;
    private final boolean district;
    private boolean scattered;
    private BlockPos grove;
    private int callHome;
    private int gardenStart;
    private BlockPos field;
    private int seedsIssued;
    private net.minecraft.world.entity.Mob threat;
    private double distance;
    private final boolean porch;
    private boolean lighting;
    private FurnishingProbe fittings;
    private final boolean exit;
    private boolean indoors;
    private boolean sawOpen;
    private int ticks;
    private int started;
    private int placements;
    private int checked;
    private BlockPos origin;

    BaseProbe(int phase) {
        rotated = phase == 9;
        imported = phase == 10;
        relief = phase == 16;
        district = phase == 46;
        regroup = phase == 41 || district;
        siting = phase == 48;
        geometryOnly = phase == 5 || rotated || relief || regroup || siting;
        stock = phase == 29;
        exit = phase == 34;
        porch = phase == 35;
        interrupted = phase == 40;
        grading = phase == 26;
        civilization = phase == 8 || grading || stock;
    }

    boolean tick(MinecraftServer server, Consumer<String> command) throws java.io.IOException {
        ticks++;
        var level = server.overworld();
        var players = server.getPlayerList();
        if (grading && started > 0 && !observedDirt) {
            var soil = level.getBlockState(origin.north(3).east().below());
            if (!soil.isAir()) {
                check(soil.is(Blocks.DIRT), "First yard fill must be dirt, got " + soil);
                observedDirt = true;
            }
        }
        if (fittings != null) return fittings.tick(server, command);
        if (gardenStart > 0) {
            check(ticks - gardenStart < 1400, "Gardener missed the collection walk");
            var helper = players.getPlayerByName("AI.Apollo");
            if (helper == null || !helper.onGround()) return false;
            var inventory = helper.getInventory();
            if (field == null) {
                field = helper.blockPosition();
                inventory.setItem(0, new ItemStack(Items.WOODEN_HOE));
                inventory.setItem(1, new ItemStack(Items.OAK_LOG, 6));
                inventory.setItem(2, new ItemStack(Items.OAK_PLANKS, 16));
                command.accept("mode Apollo civilization");
            } else if (seedsIssued == 0 && field.distSqr(helper.blockPosition()) >= 4) {
                // Bare grass blocks cannot yield seeds. Only supply them after he walked on.
                inventory.setItem(3, new ItemStack(Items.WHEAT_SEEDS, 2));
                seedsIssued = ticks;
            } else if (seedsIssued > 0) {
                // A loose seed from earlier site preparation can be picked up on the way home.
                check(inventory.countItem(Items.WHEAT_SEEDS) >= 2
                        && inventory.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.WOODEN_HOE) && s.getDamageValue() == 0),
                        "Relief gardener started a stray plot");
                if (ticks - seedsIssued >= 120) return true;
            }
            return false;
        }
        if (next < CREW.size()) {
            if (next != players.getPlayerCount()) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), rotated ? new BlockPos(0, -60, starts[next]) : new BlockPos(starts[next], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(next++));
            return false;
        }
        if (players.getPlayerCount() != 3 || players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        var leader = players.getPlayerByName("AI.Atlas");
        int width = rotated ? 5 : 3;
        int depth = rotated ? 5 : 4;
        if (started == 0) {
            if (imported && ticks < 30) return false;
            origin = rotated ? leader.blockPosition().north(2).west(8) : leader.blockPosition().south(4).west();
            for (int i = 0; i < CREW.size(); i++) {
                var player = players.getPlayerByName("AI." + CREW.get(i));
                check(player.getInventory().isEmpty(), "Crew must join empty");
                if (relief && i == 1) {
                    // A helper starts in an enclosed fixture and cannot gather or travel.
                    for (int y = 0; y < 3; y++) {
                        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                            level.setBlockAndUpdate(player.blockPosition().above(y).relative(dir), Blocks.STONE.defaultBlockState());
                        }
                    }
                    level.setBlockAndUpdate(player.blockPosition().above(2), Blocks.STONE.defaultBlockState());
                } else if (geometryOnly) {
                    if (relief && i == 2) tree(level, player.blockPosition().north(4), 3);
                    player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, i == 0 ? depth + 2 : rotated ? 24 : 12));
                    if (i == 0) {
                        player.getInventory().setItem(1, new ItemStack(Items.OAK_DOOR));
                        player.getInventory().setItem(2, new ItemStack(Items.TORCH));
                    }
                } else {
                    tree(level, player.blockPosition().north(4), i == 0 ? 4 : 3);
                }
            }
            if (!geometryOnly) {
                // Low grass obscures the center of the station floor from the middle of the yard.
                level.setBlockAndUpdate(origin.north(3), Blocks.SHORT_GRASS.defaultBlockState());
                level.setBlockAndUpdate(origin.north(3).east(2), Blocks.SHORT_GRASS.defaultBlockState());
                tree(level, leader.blockPosition().north(7).west(3), 3);
                if (!porch) for (int dx = -4; dx < 4; dx++) level.setBlockAndUpdate(leader.blockPosition().north(10).offset(dx, 0, 0),
                        Blocks.STONE.defaultBlockState());
            }
            if (geometryOnly && !rotated) {
                level.setBlockAndUpdate(origin.south(3), Blocks.LEAF_LITTER.defaultBlockState());
                level.setBlockAndUpdate(origin.south(2), Blocks.SHORT_GRASS.defaultBlockState());
                level.setBlockAndUpdate(origin.south(3).east(2), Blocks.LEAF_LITTER.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.EAST));
            }
            if (stock || exit || porch || regroup) server.tickRateManager().setTickRate(75);
            if (siting) {
                server.tickRateManager().setTickRate(75);
                ridge = origin.south(3);
                for (int dx = 0; dx < 3; dx++) level.setBlockAndUpdate(ridge.east(dx), Blocks.GRASS_BLOCK.defaultBlockState());
                if (stalledSurvey) {
                    for (var member : players.getPlayers()) {
                        var feet = member.blockPosition();
                        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL)
                            for (int y = 0; y < 3; y++)
                                level.setBlockAndUpdate(feet.relative(dir).above(y), Blocks.OBSIDIAN.defaultBlockState());
                        level.setBlockAndUpdate(feet.above(2), Blocks.OBSIDIAN.defaultBlockState());
                    }
                }
            }
            if (grading) {
                server.tickRateManager().setTickRate(60);
                level.setBlockAndUpdate(origin.south(3), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(origin.south(2).east(), Blocks.LEAF_LITTER.defaultBlockState());
                level.setBlockAndUpdate(origin.north(3).east().below(), Blocks.AIR.defaultBlockState());
            }
            if (rotated || imported) {
                if (rotated) command.accept("design 5 5 oak 1");
                command.accept("project");
                command.accept("build Atlas Hermes Athena");
            } else if (civilization) {
                for (var name : CREW) command.accept("mode " + name + " civilization");
            } else command.accept("ask Atlas Build us a starter base before nightfall.");
            if (interrupted) {
                var worker = players.getPlayerByName("AI.Hermes");
                threat = net.minecraft.world.entity.EntityTypes.HUSK.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
                check(threat != null, "Missing threat");
                threat.setNoAi(true);
                threat.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(worker.blockPosition().west(3)), 0, 0);
                check(level.addFreshEntity(threat) && worker.hasLineOfSight(threat), "Expected a visible threat");
                distance = worker.distanceTo(threat);
                server.tickRateManager().setTickRate(75);
            }
            started = ticks;
            return false;
        }
        int elapsed = ticks - started;
        if (siting) {
            if (stalledSurvey && elapsed == 1) {
                var patient = players.getPlayerByName("AI.Athena");
                patient.setHealth(5);
                patient.getFoodData().setFoodLevel(17);
                patient.getFoodData().setSaturation(0);
            }
            check(elapsed < (stalledSurvey ? 2700 : 1600), "Site choice timed out");
            if (elapsed % 10 != 0 || !java.nio.file.Files.isRegularFile(java.nio.file.Path.of("olympus-live.json"))) return false;
            var frame = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                    java.nio.file.Path.of("olympus-live.json"))).getAsJsonObject();
            if (!frame.has("project")) return false;
            var result = frame.getAsJsonObject("project");
            if (stalledSurvey) {
                check(result.get("completed").getAsInt() == 0, "No placements expected in enclosed yard");
                var status = result.get("status").getAsString();
                if (!status.startsWith("halted")) return false;
                check(status.contains("no active scout") && elapsed >= 1200, "Unexpected end of survey " + status);
                LoggerFactory.getLogger("olympus-test").info("STALLED_SURVEY ticks={} status={}", elapsed, status);
                return true;
            }
            check(!result.get("status").getAsString().startsWith("halted"), "Site choice halted the crew");
            if (!result.get("status").getAsString().startsWith("built ")) return false;
            var site = result.getAsJsonObject("site");
            check(site.get("feasible").getAsInt() >= 2 && site.get("shift").getAsInt() > 0
                    && site.getAsJsonArray("tiles").isEmpty(), "Expected a better level alternative " + site);
            var siteOrigin = new BlockPos(result.get("x").getAsInt(), result.get("y").getAsInt(), result.get("z").getAsInt());
            check(!origin.equals(siteOrigin) && result.get("completed").getAsInt() == 32
                    && level.getBlockState(siteOrigin.east()).is(Blocks.OAK_DOOR), "Missing relocated shelter");
            for (int dx = 0; dx < 3; dx++) check(level.getBlockState(ridge.east(dx)).is(Blocks.GRASS_BLOCK), "Ridge damaged");
            LoggerFactory.getLogger("olympus-test").info("SITING {}", site);
            return true;
        }
        if (interrupted && elapsed == 18) {
            check(players.getPlayerByName("AI.Hermes").distanceTo(threat) > distance + 0.5, "No evasive steps");
            threat.discard();
        }
        if (scattered) {
            if (grove != null) {
                var scout = players.getPlayerByName("AI.Athena");
                if (callHome == 0) {
                    check(elapsed < 1400, "Timber scout never left the grove");
                    if (!scout.onGround() || scout.blockPosition().distSqr(grove) < 9) return false;
                    check(scout.blockPosition().distSqr(origin) > 24 * 24, "Scout already home");
                    callHome = ticks;
                    command.accept("expand 1");
                    command.accept("mode Atlas civilization");
                    command.accept("mode Hermes civilization");
                    return false;
                }
                check(ticks - callHome < 500, "Crew waited for the scouting job to time out");
            }
            if (elapsed % 50 != 0) return false;
            command.accept("project");
            var frame = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                    java.nio.file.Path.of("olympus-live.json"))).getAsJsonObject();
            if (!frame.has("project")) return false;
            var project = frame.getAsJsonObject("project");
            if (!project.get("name").getAsString().equals("Medieval house")) return false;
            check(frame.get("expansion").getAsInt() == 0, "Queued order not consumed");
            check(!project.get("status").getAsString().startsWith("halted"), "Crew did not start");
            check(players.getPlayerByName("AI.Athena").blockPosition().distSqr(origin) < 24 * 24,
                    "Distant worker did not walk back");
            if (grove != null) LoggerFactory.getLogger("olympus-test").info("SCOUT_RETURN ticks={}", ticks - callHome);
            if (!district) return true;
            if (!project.get("status").getAsString().startsWith("built ")) return false;
            int x = project.get("x").getAsInt(), z = project.get("z").getAsInt();
            int secondWidth = 0, secondDepth = 0;
            for (var element : project.getAsJsonArray("blocks")) {
                var cell = element.getAsJsonObject();
                secondWidth = Math.max(secondWidth, cell.get("x").getAsInt() + 1);
                secondDepth = Math.max(secondDepth, cell.get("z").getAsInt() + 1);
            }
            check(Math.min(secondWidth, secondDepth) == 7 && Math.max(secondWidth, secondDepth) == 11, "Expected the full gallery house");
            int gap = Math.max(Math.max(x - origin.getX() - 3, origin.getX() - x - secondWidth),
                    Math.max(z - origin.getZ() - 4, origin.getZ() - z - secondDepth));
            check(gap >= 3 && gap <= 20 && frame.getAsJsonArray("buildings").size() == 2, "Bad settlement spacing");
            check(project.getAsJsonArray("placedIndices").size() == project.get("total").getAsInt(),
                    "Missing second building receipts");
            check(level.getBlockState(origin.east()).is(Blocks.OAK_DOOR), "Original entrance changed");
            for (var element : project.getAsJsonArray("blocks")) {
                var cell = element.getAsJsonObject();
                var pos = new BlockPos(x + cell.get("x").getAsInt(),
                        project.get("y").getAsInt() + cell.get("y").getAsInt(), z + cell.get("z").getAsInt());
                var name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
                check(name.getPath().equals(cell.get("item").getAsString()), "Block changed at " + pos);
                if (name.getPath().endsWith("_door")) check(name.getPath().equals("oak_door"), "Lost oak palette");
            }
            LoggerFactory.getLogger("olympus-test").info("DISTRICT homes=2 gap={} house={},{}", gap, x, z);
            gardenStart = ticks;
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), origin.south(22), 0, 0));
            command.accept("spawn Apollo");
            return false;
        }
        if (lighting) {
            if (elapsed % 200 == 0) command.accept("inspect Atlas");
            return (level.getBlockState(origin.north()).is(Blocks.TORCH)
                    || level.getBlockState(origin.north().west()).is(Blocks.TORCH))
                    && (level.getBlockState(origin.north().east(2)).is(Blocks.TORCH)
                    || level.getBlockState(origin.north().east(3)).is(Blocks.TORCH))
                    && level.getBlockState(origin.offset(3, 0, -3)).is(Blocks.FURNACE)
                    && leader.getInventory().countItem(Items.TORCH) == 2;
        }
        if (indoors) {
            var door = level.getBlockState(origin.east());
            check(door.is(Blocks.OAK_DOOR), "Entrance missing");
            boolean open = door.getValue(net.minecraft.world.level.block.DoorBlock.OPEN);
            sawOpen |= open;
            return sawOpen && !open && leader.getBlockZ() < origin.getZ();
        }
        if (planted) {
            for (int dx : new int[]{-1, 3}) {
                var site = origin.offset(dx, 0, -2);
                if (level.getBlockEntity(site) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest
                        && chest.countItem(Items.OAK_PLANKS) >= 4) {
                    dev.olympus.server.StockProbe.verifyCommons(level.getServer(), site, chest.countItem(Items.OAK_PLANKS));
                    LoggerFactory.getLogger("olympus-test").info("COMMONS stored={} ticks={}", chest.countItem(Items.OAK_PLANKS), elapsed);
                    return true;
                }
            }
            if (elapsed % 500 == 0) command.accept("list");
            return false;
        }
        if (elapsed > (grading ? 4600 : geometryOnly && !relief ? 1200 : 2900)) {
            command.accept("project");
            for (var name : CREW) command.accept("inspect " + name);
            throw new AssertionError("Project stalled after " + placements + " cells at " + origin);
        }
        if (elapsed % 100 == 0) {
            command.accept("project");
            command.accept("list");
        }
        placements = 0;
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < 3; y++) {
                    var block = level.getBlockState(rotated ? origin.offset(depth - z - 1, y, x) : origin.offset(x, y, z));
                    if (y < 2 && x > 0 && x < width - 1 && z > 0 && z < depth - 1) {
                        if (x == width / 2 && z == depth - 2 && y == 0) {
                            if (block.is(Blocks.TORCH)) placements++;
                        } else check(block.isAir(), "Blocked interior");
                    } else if (x == width / 2 && z == 0 && y < 2) {
                        if (block.is(Blocks.OAK_DOOR)) placements++;
                    } else if (block.is(Blocks.OAK_PLANKS)) placements++;
                }
            }
        }
        // The door is a single placement but occupies two world cells.
        if (porch && placements == 32) {
            if (++checked < 30) return false;
            if (Boolean.getBoolean("olympus.test.furnish")) {
                fittings = new FurnishingProbe(false, origin);
                return false;
            }
            // Supply the second shift only after the ordinary unlit shelter is complete.
            var supplies = leader.getInventory();
            for (var stack : List.of(new ItemStack(Items.COBBLESTONE, 8), new ItemStack(Items.OAK_LOG),
                    new ItemStack(Items.OAK_PLANKS, 2), new ItemStack(Items.STICK)))
                check(supplies.add(stack), "No room for lighting supplies");
            lighting = true;
            command.accept("mode Atlas civilization");
            return false;
        }
        if (placements != width * depth + 4 * (width + depth - 2) + 1 || ++checked < 12) return false;
        command.accept("project");
        if (!geometryOnly) {
            var inv = leader.getInventory();
            check(inv.countItem(Items.WOODEN_PICKAXE) == 1 && inv.countItem(Items.TORCH) == 3
                    && inv.countItem(Items.OAK_DOOR) == 2, "Missing crafted items");
            check(level.getBlockState(origin.offset(-1, 0, -3)).is(Blocks.CRAFTING_TABLE)
                    && level.getBlockState(origin.offset(3, 0, -3)).is(Blocks.FURNACE), "Missing stations");
        }
        if (grading) {
            // Grass can spread onto the original dirt while the workers gather timber.
            var soil = level.getBlockState(origin.north(3).east().below());
            check(observedDirt && (soil.is(Blocks.DIRT) || soil.is(Blocks.GRASS_BLOCK)), "Yard fill lost " + soil);
            check(level.getBlockState(origin.south(3)).is(Blocks.OAK_PLANKS), "Mound was not cut");
        }
        if (relief) {
            check(players.getPlayerByName("AI.Hermes").getInventory().isEmpty(), "Blocked player acquired items");
            check(players.getPlayerByName("AI.Athena").getInventory().countItem(Items.OAK_PLANKS) == 0,
                    "Relief worker did not spend both allocations");
        }
        check(level.getOverworldClockTime() < 12000, "Dusk deadline missed");
        LoggerFactory.getLogger("olympus-test").info("BASE workers=3 emptyStart={} blocks={} ticks={} clock={}",
                !geometryOnly, placements, elapsed, level.getOverworldClockTime());
        if (regroup) {
            // Fixture only. Two stocked workers stay home and the third starts at a distant grove.
            for (int i = 0; i < CREW.size(); ++i) {
                var p = players.getPlayerByName("AI." + CREW.get(i));
                var start = origin.offset(i == 2 ? 40 : i * 4, 0, -6);
                p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(start));
                p.connection.resetPosition();
                p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 32));
                if (i == 2 && !district && Boolean.getBoolean("olympus.test.busyRegroup")) {
                    grove = start;
                } else p.getInventory().add(new ItemStack(Items.OAK_LOG, 12));
                if (district) {
                    // The second building now has a full 11 × 7 footprint. Supply trunks, not finished parts.
                    p.getInventory().add(new ItemStack(Items.OAK_LOG, 52));
                    p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE, 2));
                    p.getInventory().add(new ItemStack(Items.TORCH, 3));
                }
            }
            scattered = true;
            if (grove != null) {
                for (var member : CREW) command.accept("priority " + member + " wood");
                command.accept("mode Athena civilization");
                return false;
            }
            command.accept("expand 1");
            command.accept("group mode civilization");
            return false;
        }
        if (exit) {
            // Isolated regression setup after ordinary construction and verification.
            leader.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(origin.offset(1, 0, 2)));
            leader.connection.resetPosition();
            indoors = true;
            command.accept("mode Atlas civilization");
            return false;
        }
        if (stock) {
            planted = true;
            for (int dx = -10; dx <= 10; dx += 4) for (int dz = -7; dz >= -15; dz -= 4)
                tree(level, origin.offset(dx, 0, dz), 4);
            return false;
        }
        for (var name : CREW) command.accept("remove " + name);
        return true;
    }

    private static void tree(ServerLevel level, BlockPos base, int height) {
        for (int y = 0; y < height; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(base.above(height), Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(BlockStateProperties.DISTANCE, 1));
    }
}
