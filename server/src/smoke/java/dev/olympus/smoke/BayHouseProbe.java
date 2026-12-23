package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable fixture. Supply raw birch trunks and foreman torches, then require real sawing and placement. */
final class BayHouseProbe {
    private final boolean substitute = Boolean.getBoolean("olympus.test.gallerySubstitute");
    private final boolean stalled = Boolean.getBoolean("olympus.test.galleryStalled");
    private int collected;
    private final boolean climb = Boolean.getBoolean("olympus.test.galleryClimb");
    private final boolean earlyWing = climb || Boolean.getBoolean("olympus.test.galleryWingReturn");
    private net.minecraft.server.level.ServerPlayer interruptedRoofer;
    private final boolean fatal = Boolean.getBoolean("olympus.test.galleryDeath");
    private final GalleryDeath death = fatal && !earlyWing ? new GalleryDeath() : null;
    private final GalleryWingLoss loss = fatal && earlyWing ? new GalleryWingLoss() : null;
    private final boolean hands = Boolean.getBoolean("olympus.test.galleryHands");
    private boolean lent;
    private final List<String> crew = substitute || stalled || hands ? List.of("Atlas", "Hermes", "Athena", "Ares")
            : List.of("Atlas", "Hermes", "Athena");
    private final String recipient = substitute ? "Ares" : "Hermes";
    private final GalleryInterruption interruption = Boolean.getBoolean("olympus.test.galleryInterruption")
            || Boolean.getBoolean("olympus.test.galleryBystander") ? new GalleryInterruption() : null;
    private final boolean terrace = Boolean.getBoolean("olympus.test.galleryTerrace");
    private final boolean gable = Boolean.getBoolean("olympus.test.galleryGable");
    private final boolean parallel = Boolean.getBoolean("olympus.test.galleryParallel");
    private boolean slopesInProgress;
    private final boolean seven = Boolean.getBoolean("olympus.test.gallerySeven");
    private final boolean blockedEave = Boolean.getBoolean("olympus.test.blockedEave");
    private boolean obstructed;
    private final boolean meadow = Boolean.getBoolean("olympus.test.meadow");
    private final boolean yardDip = Boolean.getBoolean("olympus.test.meadowDip");
    private static final BlockPos PORCH = new BlockPos(0, -60, 0);
    private static final BlockPos DIP = PORCH.east(3).below();
    private static final BlockPos SILL = new BlockPos(-4, -61, 1);
    private final boolean siteVote = Boolean.getBoolean("olympus.test.siteVote");
    private final boolean studioRequest = Boolean.getBoolean("olympus.test.studioRequest");
    private int studioTicks;
    private boolean submitted;
    private boolean draftSent;
    private boolean draftSeen;
    private boolean offlineSent;

    private boolean offlineStudio(Consumer<String> command) throws IOException {
        check(++studioTicks <= 900, "Studio draft timed out before anyone joined");
        if (studioTicks % 4 != 0 || !Files.exists(Path.of("olympus-live.json"))) return false;
        var live = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
        if (!live.get("controller").getAsString().equals("ready")) return false;
        check(!live.has("project"), "Studio draft changed Projects");
        if (!offlineSent) {
            String body = "Studio draft Custom 13x20 · Build a gorgeous house"
                    + " · Current settings hearth right clock grand rose timber spruce panel stone_bricks tile mixed · Concept";
            String payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                    body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String world = live.get("worldId").getAsString();
            command.accept("inbox Atlas 12345678-1234-4234-8234-123456789aba " + world + " talk " + payload);
            command.accept("inbox Atlas 12345678-1234-4234-8234-123456789abb " + world + " design " + payload);
            offlineSent = true;
            return false;
        }
        var file = Path.of("olympus-inbox.json");
        if (!Files.exists(file)) return false;
        var replies = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("replies");
        if (replies.size() < 2) return false;
        check(replies.get(0).getAsJsonObject().get("status").getAsString().equals("failed"), "Offline chat accepted");
        var reply = replies.get(1).getAsJsonObject();
        if (reply.get("status").getAsString().equals("pending")) return false;
        check(reply.get("source").getAsString().equals("chatgpt") && reply.get("text").getAsString().equals(
                "Studio · hearth · 13 × 20 · spruce · timber · grand · meadow · stone_bricks · mixed · concept "
                + "castle/courtyard/flat/cone/3/4/slit/ornate/battlements+gatehouse+banners/royal/border/dining+library. Draft only in Design studio."),
                "Unexpected offline Studio response " + reply);
        LoggerFactory.getLogger("olympus-test").info("STUDIO_DRAFT online=0 concept=castle chat=refused");
        studioTicks = 0;
        return true;
    }

    private boolean studioReady(Consumer<String> command) throws IOException {
        check(++studioTicks <= 900, "Studio design timed out");
        if (studioTicks % 4 != 0 || !Files.exists(Path.of("olympus-live.json"))) return false;
        var live = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject();
        if (!submitted) {
            if (!live.get("controller").getAsString().equals("ready")) return false;
            String body = "Studio Gallery · Give the timber portico a pointed crest · Map " + ("0".repeat(13) + " ").repeat(13).strip();
            String payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                    body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            command.accept("inbox Atlas 12345678-1234-4234-8234-123456789abc " + live.get("worldId").getAsString() + " design " + payload);
            submitted = true;
            return false;
        }
        var file = Path.of("olympus-inbox.json");
        if (!Files.exists(file)) return false;
        var replies = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("replies");
        if (replies.size() < 3) return false;
        var reply = replies.get(2).getAsJsonObject();
        if (reply.get("status").getAsString().equals("pending")) return false;
        check(reply.get("source").getAsString().equals("chatgpt") && reply.get("text").getAsString().equals(
            "Studio · tide · 11 × 7 · spruce · clock · grand · rose · stone_bricks · mixed. Review the survival preview in Projects."), "Unexpected Studio reply " + reply);
        if (!live.has("project")) return false;
        var project = live.getAsJsonObject("project");
        check(project.get("status").getAsString().equals("preview ready") && project.get("completed").getAsInt() == 0,
                "Studio design alone must leave the world untouched");
        return true;
    }
    private boolean filled;
    private final boolean rally = Boolean.getBoolean("olympus.test.galleryRally");
    private final boolean relief = Boolean.getBoolean("olympus.test.galleryRelief");
    private final boolean lampLoss = stalled || Boolean.getBoolean("olympus.test.galleryLampLoss");
    private final boolean unlit = Boolean.getBoolean("olympus.test.galleryUnlit");
    private final boolean share = Boolean.getBoolean("olympus.test.galleryShare") && !earlyWing;
    private final boolean grass = Boolean.getBoolean("olympus.test.galleryGrass");
    private final boolean litter = Boolean.getBoolean("olympus.test.galleryLitter");
    private final boolean tallPosts = Boolean.getBoolean("olympus.test.galleryTallPosts");
    private boolean crowded;
    // Four outer posts on masonry and four posts starting on the ground.
    private static final List<BlockPos> COVERED_POSTS = List.of(PORCH.south(5).west(5), PORCH.south(5).east(5),
            PORCH.south(7).west(5), PORCH.south(7).east(5), PORCH.south(7).west(), PORCH.south(7).east(),
            PORCH.south().west(), PORCH.south().east());
    private final boolean wings = Boolean.getBoolean("olympus.test.galleryWings");
    private int landed;
    private final boolean eastFirst = earlyWing && wings;
    private final boolean framing = !earlyWing && (wings || Boolean.getBoolean("olympus.test.galleryFrame"));
    private int savedLogs;
    private int sharedLogs;
    private final boolean fromGrove = Boolean.getBoolean("olympus.test.galleryReturn");
    private final String boot = System.getProperty("olympus.test.galleryBoot", "");
    private final boolean restart = boot.isEmpty() && Boolean.getBoolean("olympus.test.galleryContinue");
    private int doorSeen;
    private int toolCheck;
    private int quarryCheck;
    private FurnishingProbe fittings;
    private dev.olympus.server.StudioRoomProbe studioRoom;
    private dev.olympus.server.CustomSupplyProbe customSupply;
    private final boolean shared = Boolean.getBoolean("olympus.test.sharedHome");
    private HomeChestProbe locker;
    private BlockPos ledge;
    private boolean toolStock;
    private boolean sent;
    private boolean traversed;
    private final boolean slate = Boolean.getBoolean("olympus.test.gallerySlate");
    private final boolean stone = slate || Boolean.getBoolean("olympus.test.galleryStone");
    private final boolean sandstone = Boolean.getBoolean("olympus.test.gallerySandstone");
    private final StudioStoneProbe mixed = sandstone || Boolean.getBoolean("olympus.test.galleryMasonry")
            ? new StudioStoneProbe() : null;
    private final String style = System.getProperty("olympus.test.galleryStyle", "medieval");
    private final dev.olympus.server.TownDesignProbe town = style.equals("town") || style.equals("desert")
            ? new dev.olympus.server.TownDesignProbe() : null;
    private final boolean studio = style.matches("(hearth|tide|briar)(west)?");
    // The second Studio species now pays its own courses, leaving less primary timber to source.
    // Keep this wing short of birch so a real handoff is still required after the checkpoint.
    private final int recipientLogs = framing ? 17 : studio ? 20 : 40;
    private final boolean manor = studio && Boolean.getBoolean("olympus.test.galleryManor");
    private final String delayed = System.getProperty("olympus.test.cottageDelay", "");
    // Mixed-grove, rescue and inventory-pressure fixtures deliberately exercise
    // local substitution. A named gallery pays both primary and accent species.
    private final boolean localWood = !studio && (hands || share || stalled || relief || substitute || interruption!=null
            || earlyWing || fromGrove || !boot.isEmpty() || restart || fatal || gable || stone);
    private boolean stocked;
    private int joined;
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        if (town != null) return town.tick(server, command);
        var level = server.overworld();
        var players = server.getPlayerList();
        if (studioRoom != null) return studioRoom.tick(players.getPlayerByName("AI.Atlas"));
        if (locker != null) return locker.tick(server, command);
        if (fittings != null) {
            if (!fittings.tick(server, command)) return false;
            if (!shared) return true;
            locker = new HomeChestProbe(new BlockPos(0, -60, 1));
            return false;
        }
        if (quarryCheck > 0) {
            check(++quarryCheck < 1200, "Stocked builder did not finish the stone reserve");
            var mason = players.getPlayerByName("AI.Atlas");
            var bag = mason.getInventory();
            if (bag.countItem(Items.COBBLESTONE) < 64) return false;
            check(bag.countItem(Items.COBBLESTONE) == 64 &&
                    bag.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.STONE_PICKAXE) && s.getDamageValue() == 4),
                    "Expected four paid cuts");
            for (var dir : Direction.Plane.HORIZONTAL)
                check(level.getBlockState(ledge.relative(dir,3)).isAir(), "Uncut ledge");
            LoggerFactory.getLogger("olympus-test").info("BUILDER_STOCK ticks={} stone=64 pickWear=4", quarryCheck);
            return true;
        }
        if (toolCheck > 0) {
            check(++toolCheck < 1000, "Reserve target prevented early tools");
            var worker = players.getPlayerByName("AI.Ares");
            if (worker == null || !worker.onGround()) return false;
            var bag = worker.getInventory();
            if (!toolStock) {
                check(bag.isEmpty(), "Fresh worker expected");
                toolStock = true;
                bag.add(new ItemStack(Items.BIRCH_LOG, 3));
                command.accept("combat Ares true");
                command.accept("mode Ares civilization");
            }
            if (bag.countItem(Items.WOODEN_AXE) == 0 || bag.countItem(Items.WOODEN_PICKAXE) == 0
                    || bag.countItem(Items.CRAFTING_TABLE) == 0) return false;
            check(bag.countItem(Items.BIRCH_LOG) == 0 && bag.countItem(Items.BIRCH_PLANKS) == 0
                    && bag.countItem(Items.STICK) == 0 && bag.countItem(Items.CRAFTING_TABLE) == 1,
                    "Expected exactly three logs spent on both tools and one table");
            LoggerFactory.getLogger("olympus-test").info("FIRST_TOOLS ticks={} axe=1 pick=1 bench=1", toolCheck);
            return true;
        }
        if (studioRequest && joined == 0 && !offlineStudio(command)) return false;
        if (joined < crew.size()) {
            if (players.getPlayerCount() != joined) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            int x = joined == 0 ? 0 : joined == 3 ? -9 : (joined == 1 ? -1 : 1) * (rally ? 43 : 7);
            var spawn = grass ? new BlockPos(-14, -60, 43 + x) : new BlockPos(x, -60, 0);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), spawn, 0, 0));
            command.accept("spawn " + crew.get(joined++));
            return false;
        }
        if (players.getPlayerCount() != crew.size() || ticks == 0 && players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        if (grass) return GalleryGrass.tick(server, command, ++ticks, boot.equals("restore"), crew);
        if (Boolean.getBoolean("olympus.test.verifyCustomSupply")) {
            if (customSupply == null) customSupply = new dev.olympus.server.CustomSupplyProbe();
            return customSupply.tick(players.getPlayerByName("AI.Atlas"));
        }
        if (studioRequest && ticks == 0 && !studioReady(command)) return false;
        if (++ticks == 1 && boot.equals("restore")) {
            server.tickRateManager().setTickRate(100.0f);
            check(Files.isRegularFile(Path.of("gallery-saved")) && level.getBlockState(PORCH.south()).is(Blocks.BIRCH_DOOR),
                    "Expected the same saved doorway");
            if (framing) {
                if (wings) {
                    check(level.getBlockState(PORCH.south().east(4)).is(Blocks.BIRCH_LOG)
                            && level.getBlockState(PORCH.south().east(4).above()).isAir()
                            && level.getBlockState(PORCH.south().east(5)).isAir(), "Expected the unlit paid veranda");
                } else check(level.getBlockState(PORCH.south(7).west().above()).is(Blocks.BIRCH_FENCE)
                        && level.getBlockState(PORCH.south(7).west().above(2)).isAir(), "Expected a mid-column restart");
                savedLogs = players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.BIRCH_LOG);
            }
            if (stalled) {
                check(players.getPlayerByName("AI.Athena").getHealth() < 9, "Expected an injured east carpenter");
                check(players.getPlayerByName("AI.Hermes").getInventory().countItem(Items.BIRCH_PLANKS) >= 90,
                        "Expected a funded west wing");
                check(players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.BIRCH_LOG) == 1, "No spare timber");
            }
            if (climb) check(level.getBlockState(PORCH.west(5).south().above(2)).is(Blocks.BIRCH_LOG)
                    && level.getBlockState(PORCH.west(5)).isAir() && players.getPlayerByName("AI.Hermes").getBlockY() == -60,
                    "Expected a grounded crew and no existing ladder");
            if (earlyWing && !climb && loss == null) check(level.getBlockState(PORCH.east(eastFirst ? 4 : -4).south().above(4)).is(Blocks.BIRCH_SLAB)
                    && level.getBlockState(PORCH.east(eastFirst ? -5 : 5).south()).isAir(), "Expected one slope and an open approach");
            check((earlyWing || stalled || framing || players.getPlayerByName("AI." + recipient).getInventory().countItem(Items.BIRCH_LOG) == recipientLogs)
                    && players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.TORCH) == (lampLoss || unlit ? 0 : 2),
                    "Changed stock on restart");
            // No gallery command, preview, requested reassignment or extra stock in the second process.
            // Delay furnishing until the fixture has checked the closed door. Roofers can
            // start timber patrols as soon as they finish, crossing the foreman's route.
            for (var member : crew) {
                command.accept("priority " + member + " wood");
                command.accept("mode " + member + " civilization");
            }
            LoggerFactory.getLogger("olympus-test").info("GALLERY_BOOT restored=true crew={}", crew.size());
        } else if (ticks == 1) {
            server.tickRateManager().setTickRate(100.0f);
            for (var worker : players.getPlayers()) {
                var inv = worker.getInventory();
                check(inv.isEmpty(), "Expected an empty inventory");
                if (hands) {
                    // The two assigned wings have no wood. Only a passing resident can fund the first wall.
                    if (worker.getScoreboardName().equals("AI.Atlas")) inv.add(new ItemStack(Items.BIRCH_LOG,5));
                    if (worker.getScoreboardName().equals("AI.Ares")) inv.add(new ItemStack(Items.BIRCH_LOG,64));
                } else if (!delayed.isEmpty()) {
                    check(studio && seven && List.of("Hermes", "Athena").contains(delayed), "Use a cottage with one late contractor");
                    // The foreman also pays for 25 boards and a shovel. Only the named wing should lack logs.
                    int logs = worker.getGameProfile().name().equals("AI." + delayed) ? 6 :
                            worker.getGameProfile().name().equals("AI.Atlas") ? 11 : 44;
                    inv.add(new ItemStack(Items.BIRCH_LOG, logs));
                } else if (stalled || earlyWing) {
                    int stock = switch (worker.getGameProfile().name()) {
                        case "AI.Atlas" -> 5;
                        case "AI.Hermes" -> eastFirst ? 28 : 64;
                        default -> eastFirst ? 64 : earlyWing ? 28 : 17;
                    };
                    inv.add(new ItemStack(Items.BIRCH_LOG, stock));
                } else if (interruption != null) interruption.stock(worker);
                else if (substitute && worker.getGameProfile().name().equals("AI.Hermes")) {
                    // A worker returning from a quarry cannot fit the wing kit in two free slots.
                    for (int i = 0; i < 34; i++) inv.setItem(i, new ItemStack(Items.DIORITE, 64));
                }
                else if (share && worker.getGameProfile().name().equals("AI." + recipient))
                    inv.add(new ItemStack(Items.BIRCH_LOG, recipientLogs));
                else if (!relief || !worker.getGameProfile().name().equals("AI.Hermes")) inv.add(new ItemStack(Items.BIRCH_LOG, 64));
                if (relief && worker.getGameProfile().name().equals("AI.Atlas")) inv.add(new ItemStack(Items.BIRCH_LOG, 64));
                if (gable) inv.add(new ItemStack(Items.GLASS_PANE, 16));
                if (manor) inv.add(new ItemStack(Items.BIRCH_LOG, 64));
                if (!studio && !localWood) inv.add(new ItemStack(Items.SPRUCE_LOG, 20));
                if (studio) {
                    // The Studio contract is mixed, and an unrelated larger stack must not win.
                    inv.add(new ItemStack(Items.SPRUCE_LOG, studioRequest || manor ? 64 : seven ? 16 : 32));
                    inv.add(new ItemStack(Items.OAK_LOG, studioRequest ? 32 : 64));
                    if (Boolean.getBoolean("olympus.test.verifyPaneCuts")) inv.add(new ItemStack(Items.GLASS, 12));
                    else if (!gable || manor) inv.add(new ItemStack(Items.GLASS_PANE, 32));
                    if (mixed == null) {
                        inv.add(new ItemStack(Items.COBBLESTONE, 64));
                        inv.add(new ItemStack(Items.STONE_BRICKS, 64));
                    }
                }
                if (gable && slate && !manor) {
                    inv.add(new ItemStack(Items.SPRUCE_LOG, 24));
                    inv.add(new ItemStack(Items.OAK_PLANKS, 20));
                }
                if (stone) inv.add(new ItemStack(Items.COBBLESTONE, 32));
                if (mixed != null && !worker.getGameProfile().name().equals("AI.Atlas")) {
                    check(style.equals("tide") && !manor && !seven && !stone, "Use Tide 11x7 for the mixed masonry fixture");
                    mixed.stock(inv);
                }
                if (slate && !worker.getGameProfile().name().equals("AI.Atlas")) {
                    inv.add(new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                    if (manor) inv.add(new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                    if (studio && manor) inv.add(new ItemStack(Items.COBBLED_DEEPSLATE, 64));
                }
            }
            if (!unlit) players.getPlayerByName("AI.Atlas").getInventory().add(new ItemStack(Items.TORCH, 3));
            check(studio || List.of("medieval", "nordic", "rustic", "japanese", "modern", "greek", "gothic", "fantasy")
                    .contains(style), "Invalid gallery style");
            check(!yardDip || meadow, "Use -PmeadowDip=true with -Pmeadow=true");
            check(!meadow || terrace, "Use -Pmeadow=true with -PgalleryTerrace=true");
            if (tallPosts) {
                check(style.equals("tide") && !manor && !seven && !litter, "Tall posts require the Tide gallery");
                for (var post : COVERED_POSTS) plant(level, post, true);
                plant(level, PORCH.south(8), true);
            }
            if (litter) {
                check(style.equals("tide") && !manor && !seven, "Litter probe requires the Tide gallery");
                int i = 0;
                for (var post : COVERED_POSTS) {
                    var tuft = Blocks.LEAF_LITTER.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                            List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST).get(i++ % 4));
                    level.setBlockAndUpdate(post, tuft);
                    check(level.getBlockState(post).equals(tuft), "Expected a single patch of leaf litter");
                }
                level.setBlockAndUpdate(PORCH.south(8), Blocks.LEAF_LITTER.defaultBlockState());
            }
            if (terrace) {
                // One viable 11x7 yard. The ridge beyond the back wall must survive.
                for (int x = -6; x <= 6; x++) for (int z = -3; z <= 8; z++) {
                    if (Math.abs(x) == 6 || z == 8 || z == -3 || Math.abs(x) == 5 && z == -2) {
                        for (int h = 0; h < 3; h++) level.setBlockAndUpdate(new BlockPos(x, -60 + h, z),
                                Blocks.STONE.defaultBlockState());
                    } else if (z >= 6) {
                        for (int h = 0; h < z - 4; h++) level.setBlockAndUpdate(new BlockPos(x, -60 + h, z),
                                (h == z - 5 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                    }
                }
                if (meadow) plantMeadow(level);
                if (siteVote) level.setBlockAndUpdate(SILL, Blocks.AIR.defaultBlockState());
                var foreman = players.getPlayerByName("AI.Atlas");
                var ridge = new BlockPos(0, -58, 6);
                // The bank and the bottom of the dip need distinct sight lines.
                foreman.snapTo(Vec3.atBottomCenterOf(yardDip ? DIP.above().north() : ridge), 0, 0);
                foreman.connection.resetPosition();
                int side = -1;
                for (String helper : List.of("Hermes", "Athena")) {
                    var p = players.getPlayerByName("AI." + helper);
                    var station = siteVote ? SILL.above().north() : new BlockPos(4 * side, -60, -1);
                    p.snapTo(Vec3.atBottomCenterOf(yardDip && side > 0 ? ridge : station), 0, 0);
                    p.connection.resetPosition();
                    side = 1;
                }
            }
            if (!studioRequest) command.accept(studio ? "house " + style + (seven ? " 7 7" : manor ? " 15 9" : " 11 7") + " birch 0"
                    + (sandstone ? " 22 0" : manor && slate ? " 0 10" : "")
                    : (seven ? "house rustic 7 7 " : "house " + style + " 11 7 ")
                    + (localWood ? "local " : "birch ") + (terrace && !seven ? -1 : 0));
            if (rally) check(players.getPlayerByName("AI.Atlas").distanceToSqr(players.getPlayerByName("AI.Hermes")) > 40 * 40,
                    "Expected a remote worker");
            // Keep a fresh tool craft from spending stone while the final snapshot is in flight.
            // The foreman still transitions into Civilization in the middle of a paid project.
            // Hold off automatic furnishing until we have verified the closed entrance.
            command.accept("priority Atlas wood");
            if (interruption != null) command.accept("combat Atlas true");
            command.accept(studioRequest ? "build Atlas Hermes Athena near 0 -60 1" : "build Atlas Hermes Athena");
        }
        if (litter && !crowded) {
            var helper = players.getPlayerByName("AI.Athena");
            var tread = PORCH.east(4);
            if (helper.blockPosition().equals(tread) && helper.onGround()
                    && helper.getDeltaMovement().horizontalDistance() < 0.025 && level.getBlockState(tread.south()).isAir()) {
                // A player can be within the normal walk tolerance and still overlap a post.
                helper.snapTo(Vec3.atBottomCenterOf(tread).add(0, 0, 0.24), 0, 0);
                helper.setDeltaMovement(Vec3.ZERO);
                helper.connection.resetPosition();
                crowded = helper.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(tread.south()));
            }
        }
        if (yardDip && !filled && !level.getBlockState(DIP).isAir()) {
            check(level.getBlockState(DIP).is(Blocks.DIRT), "Yard dip must be filled with excavated dirt");
            filled = true;
        }
        if (interruption != null) interruption.tick(server, ticks);
        if (death != null && boot.equals("restore")) death.tick(server, ticks);
        if (stalled) {
            if (boot.equals("restore")) collected = Math.max(collected, players.getPlayerByName("AI.Atlas")
                    .getInventory().countItem(Items.OAK_LOG));
        } else if (framing && boot.equals("restore")) {
            sharedLogs = savedLogs - players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.BIRCH_LOG);
        } else if (share) {
            var logs = players.getPlayerByName("AI." + recipient).getInventory().countItem(Items.BIRCH_LOG);
            if (logs > recipientLogs) {
                check(level.getBlockState(new BlockPos(0, -60, 1)).is(Blocks.BIRCH_DOOR), "Spent timber before the entrance");
                sharedLogs = Math.max(sharedLogs, logs - recipientLogs);
            }
        }
        // Changing the foreman's default behavior mid-build must not cancel the existing order.
        if (hands && level.getBlockState(PORCH.south()).is(Blocks.BIRCH_DOOR) && ++doorSeen==12)
            command.accept("mode Ares civilization");
        if (!hands && ticks == 120 && !restart && boot.isEmpty()) command.accept("mode Atlas civilization");
        if ((!earlyWing || loss != null) && boot.equals("save") && level.getBlockState(PORCH.south()).is(Blocks.BIRCH_DOOR)
                && (wings ? level.getBlockState(PORCH.south().east(4)).is(Blocks.BIRCH_LOG)
                        : framing ? level.getBlockState(PORCH.south(7).west().above()).is(Blocks.BIRCH_FENCE) : ++doorSeen == 6)) {
            if (stalled) {
                var injured = players.getPlayerByName("AI.Athena");
                injured.setHealth(8);
                injured.getFoodData().setFoodLevel(6);
                // A small grove in this disposable world. No free items on the next boot.
                for (int x : new int[]{-4, 0, 4}) {
                    var root = PORCH.north(9).east(x);
                    for (int i = 0; i < 5; i++) level.setBlockAndUpdate(root.above(i), Blocks.OAK_LOG.defaultBlockState());
                    // Natural leaves are essential. The survival survey correctly ignores bare timber posts.
                    for (int y = 3; y <= 5; y++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0 && y != 5) continue;
                        level.setBlockAndUpdate(root.offset(dx, y, dz), Blocks.OAK_LEAVES.defaultBlockState()
                                .setValue(BlockStateProperties.DISTANCE, Math.abs(dx) + Math.abs(dz) + (y == 5 ? 1 : 0)));
                    }
                }
            }
            if (lampLoss) {
                // Disposable server only. Lose the unplaced torches before saving.
                var inv = players.getPlayerByName("AI.Atlas").getInventory();
                check(inv.countItem(Items.TORCH) == 2, "Expected the interior light to be paid");
                for (var stack : inv.getNonEquipmentItems()) if (stack.is(Items.TORCH)) stack.shrink(stack.getCount());
            }
            command.accept("project");
            LoggerFactory.getLogger("olympus-test").info("GALLERY_BOOT saving=true");
            return true;
        }
        if (restart && level.getBlockState(new BlockPos(0, -60, 1)).is(Blocks.BIRCH_DOOR)) {
            if (++doorSeen == (fromGrove ? 6 : 15)) command.accept("stop Hermes");
            if (doorSeen == 28) {
                command.accept("resume Hermes");
                if (Boolean.getBoolean("olympus.test.galleryInside")) {
                    // Disposable fixture. A returning foreman has entered the unfinished wing.
                    var leader = players.getPlayerByName("AI.Atlas");
                    leader.snapTo(Vec3.atBottomCenterOf(new BlockPos(-2, -60, 2)), 0, 0);
                    leader.connection.resetPosition();
                }
                // Three rear wall blocks, the floor light and the tested door.
                // The command checks the server's own receipt before accepting this count.
                command.accept("gallery Atlas 5");
            }
            if (doorSeen < 65) return false;
        }
        if (fromGrove) {
            var helper = players.getPlayerByName("AI.Hermes");
            // Isolated setup only. Put the stocked helper on a five-step ridge after the door goes in.
            if (!sent && level.getBlockState(new BlockPos(0, -60, 1)).is(Blocks.BIRCH_DOOR)) {
                for (int x = -36; x <= -10; ++x) {
                    int height = Math.min(5, 1 + (-x - 10) / 4);
                    for (int z = -11; z <= 0; ++z) {
                        for (int y = 0; y < height; ++y) level.setBlockAndUpdate(new BlockPos(x, -60 + y, z),
                                (y == height - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                    }
                }
                var start = new BlockPos(-31, -55, -6);
                for (var direction : Direction.Plane.HORIZONTAL)
                    level.setBlockAndUpdate(start.relative(direction),
                            (direction.getStepX() == 0 ? Blocks.PINK_PETALS : Blocks.WILDFLOWERS).defaultBlockState());
                helper.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(start));
                helper.connection.resetPosition();
                sent = true;
            }
            if (sent && helper.onGround() && helper.getBlockX() > -26 && helper.getBlockX() < -10) traversed = true;
        }
        if (ticks % 100 != 0) return false;
        command.accept("project");
        var file = Path.of("olympus-live.json");
        if (!Files.exists(file)) return false;
        var frame = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if (!frame.has("project")) {
            check(ticks < 600, "Gallery house not started");
            return false;
        }
        var project = frame.getAsJsonObject("project");
        var status = project.get("status").getAsString();
        if (hands) {
            check(ticks<2200 && !status.startsWith("halted"), "No fourth carpenter "+status);
            lent |= project.getAsJsonArray("workers").size()==4;
            if (!lent || project.get("completed").getAsInt()<8) return false;
            check(players.getPlayerByName("AI.Ares").getInventory().countItem(Items.BIRCH_LOG)<64, "Unpaid framing");
            LoggerFactory.getLogger("olympus-test").info("FOURTH_CARPENTER receipts={} ticks={}",project.get("completed"),ticks);
            return true;
        }
        if (blockedEave && !obstructed && project.get("completed").getAsInt() >= 120) {
            check(seven && studio && level.getBlockState(PORCH.east(3)).isAir(), "Expected a clear cottage exit");
            // Simulate a new obstruction on the surveyed landing after the carpenters have started.
            for (int y = 0; y < 5; y++) level.setBlockAndUpdate(PORCH.east(3).above(y), Blocks.STONE.defaultBlockState());
            obstructed = true;
        }
        if (!delayed.isEmpty() && !stocked) {
            check(status.equals("supply") || status.equals("survey"), "Both wings funded before the first bay");
            check(ticks < 2000, "A funded carpenter waited instead of framing");
            if (project.get("completed").getAsInt() >= 9) {
                int sign = delayed.equals("Athena") ? -1 : 1;
                check(!level.getBlockState(new BlockPos(sign, -60, 7)).isAir()
                        && level.getBlockState(new BlockPos(-sign, -60, 7)).isAir(), "Expected the funded bay only");
                players.getPlayerByName("AI." + delayed).getInventory().add(new ItemStack(Items.BIRCH_LOG, 44));
                stocked = true;
                LoggerFactory.getLogger("olympus-test").info("COTTAGE_WING late={} paid={} tick={}",delayed,project.get("completed"),ticks);
            }
        }
        if (studioRequest && project.get("completed").getAsInt() > 0) {
            if (!draftSent) {
                String payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                        "Studio draft Manor · A twin crest".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                command.accept("inbox Athena 12345678-1234-4234-8234-123456789abd "
                        + frame.get("worldId").getAsString() + " design " + payload);
                draftSent = true;
            } else if (!draftSeen) {
                var replies = JsonParser.parseString(Files.readString(Path.of("olympus-inbox.json")))
                        .getAsJsonObject().getAsJsonArray("replies");
                if (replies.size() == 4) {
                    var reply = replies.get(3).getAsJsonObject();
                    if (!reply.get("status").getAsString().equals("pending")) {
                        check(reply.get("text").getAsString().equals(
                                "Studio · briarwest · 15 × 9 · birch · timber · twin · meadow. Draft only in Design studio."),
                                "Draft did not stay in the editor " + reply);
                        draftSeen = true;
                    }
                }
            }
            check(project.get("name").getAsString().equals("Tide house"), "A draft replaced the active project");
            check(draftSeen || project.get("completed").getAsInt() < project.get("total").getAsInt(), "Missing draft");
        }
        if (parallel && !slopesInProgress && project.has("placedIndices")) {
            // The unrotated fixture assigns everything west of center to one worker and the
            // ridge to the east. Read paid cells, independent of task names or logs.
            var paid = new HashSet<Integer>();
            for (var receipt : project.getAsJsonArray("placedIndices")) paid.add(receipt.getAsInt());
            int started = 0, remaining = 0, index = 0;
            for (var entry : project.getAsJsonArray("blocks")) {
                var block = entry.getAsJsonObject();
                if (block.get("y").getAsInt() > 2) {
                    int side = block.get("x").getAsInt() < (manor ? 7 : 5) ? 1 : 2;
                    if (paid.contains(index)) started |= side;
                    else remaining |= side;
                }
                ++index;
            }
            slopesInProgress = started == 3 && remaining == 3;
            if (slopesInProgress) LoggerFactory.getLogger("olympus-test").info(
                    "GALLERY_PARALLEL tick={} partiallyBuiltSlopes=2 receipts={}", ticks, paid.size());
        }
        if (boot.equals("restore") && ticks < 400 && status.equals("halted in a previous session")) return false;
        // The live file is published asynchronously. One sample may still show
        // the deliberate stop even after the next crew has verified the door.
        if (restart && doorSeen < 150 && status.equals("halted by Hermes cancelled waiting for team")) return false;
        if (climb && boot.equals("save")) {
            var worker = players.getPlayerByName("AI.Hermes");
            check(ticks < 9000, "The active carpenter did not regain the ground");
            if (interruptedRoofer != null) {
                if (worker == null || worker == interruptedRoofer || !worker.isAlive() || !worker.onGround()) return false;
                check(status.startsWith("halted") && worker.getBlockY() == -60, "Death did not stop the paid slope");
                // Disposable fixture only. Save a stocked replacement kit; the next launch must pay
                // for ladder, timber and every unplaced roof cell from actual inventory.
                worker.getInventory().add(new ItemStack(Items.BIRCH_LOG, 48));
                players.getPlayerByName("AI.Athena").getInventory().add(new ItemStack(Items.BIRCH_LOG, 48));
                LoggerFactory.getLogger("olympus-test").info("WING_DEATH saved={} grounded=true", project.get("completed"));
                return true;
            }
            check(!status.startsWith("halted"), status);
            if (project.get("completed").getAsInt() < 124 || worker.getBlockY() < -57) return false;
            check(worker.hurtServer(worker.level(), worker.damageSources().genericKill(), 1000), "Roofer death not exercised");
            interruptedRoofer = worker;
            return false;
        }
        check(!status.startsWith("halted"), status);
        if (loss != null && boot.equals("restore")) return loss.tick(server, ticks, project);
        if (earlyWing && boot.equals("save")) {
            check(ticks < 9000, "The funded wing never completed");
            var worker = players.getPlayerByName(eastFirst ? "AI.Athena" : "AI.Hermes");
            int done = project.get("completed").getAsInt();
            if (done < (eastFirst ? 215 : 188) || !worker.onGround() || worker.getBlockY() != PORCH.getY() || ++landed < 2) return false;
            check(status.equals("supply") && level.getBlockState(PORCH.south().east(eastFirst ? 5 : -5)).is(Blocks.BIRCH_LOG)
                    && level.getBlockState(PORCH.south().east(eastFirst ? -5 : 5)).isAir(), "Expected one slope before full supply");
            check(Files.readString(Path.of("logs/latest.log")).contains("event=gallery_early_roof agent=" + (eastFirst ? "Athena" : "Hermes")),
                    "No early roof work");
            // Finish setting up this disposable checkpoint. The second boot must use only persisted inventory.
            players.getPlayerByName(eastFirst ? "AI.Hermes" : "AI.Athena").getInventory().add(new ItemStack(Items.BIRCH_LOG, 48));
            LoggerFactory.getLogger("olympus-test").info("WING_SAVE funded={} paid={}", eastFirst ? "east" : "west", done);
            return true;
        }
        if (stalled && boot.equals("restore")) {
            if (project.get("completed").getAsInt() < 42 || collected < 3
                    || level.getBlockState(PORCH.south().east(2).above(2)).isAir()
                    || level.getBlockState(PORCH.south().west(2).above(2)).isAir()) return false;
            check(project.getAsJsonArray("workers").get(2).getAsString().equals("Ares")
                    && project.getAsJsonArray("workers").get(1).getAsString().equals("Hermes"), "Unsafe crew relief");
            check(level.getBlockState(PORCH.south(5)).is(Blocks.TORCH)
                    && level.getBlockState(PORCH.south()).is(Blocks.BIRCH_DOOR), "Existing entrance changed");
            for (var entry : project.getAsJsonArray("blocks")) {
                var b = entry.getAsJsonObject();
                int x = b.get("x").getAsInt(), y = b.get("y").getAsInt();
                if (x < 3 || x > 7 || y > 2) continue;
                var pos = PORCH.south().offset(x - 5, y, b.get("z").getAsInt());
                var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
                check(id.equals(b.get("item").getAsString()), "Unpaid frame at " + pos);
            }
            LoggerFactory.getLogger("olympus-test").info("GALLERY_STAGED verified=42 foremanLogs={} injuredWorkerReplaced=true", collected);
            return true;
        }
        if (!status.startsWith("built ")) return false;
        if (blockedEave) {
            var worker = players.getPlayerByName("AI.Athena");
            check(obstructed && level.getBlockState(PORCH.east(3)).is(Blocks.STONE)
                    && Files.readString(Path.of("logs/latest.log")).contains("event=roof_exit agent=AI.Athena")
                    && worker.onGround() && worker.getBlockY() == PORCH.getY() && worker.getHealth() == worker.getMaxHealth(),
                    "Expected an undamaged carpenter to find another way down, got " + worker.blockPosition() + " health=" + worker.getHealth());
        }
        if (climb) {
            var log = Files.readString(Path.of("logs/latest.log"));
            check(log.contains("event=ladder_climbed agent=AI.Hermes height=3")
                    && log.contains("event=gallery_access_recovered placed=3 collected=3"), "Expected ladder return");
            for (int h = 0; h < 3; h++) check(level.getBlockState(PORCH.west(5).above(h)).isAir(), "Left access ladder");
        } else if (earlyWing) check(Files.readString(Path.of("logs/latest.log")).contains("event=gallery_wing_retained side=" + (eastFirst ? 2 : 1)),
                "Expected one completed slope to be retained");
        if (restart) check(doorSeen >= 65, "No interruption exercised");
        if (death != null) death.verify();
        if (share) {
            if (unlit) {
                // A carpenter can spend the first stack on the frame before the next delivery.
                // Count verified handoffs even when the recipient never holds more than 40 logs.
                var delivery = java.util.regex.Pattern.compile("event=wood_delivery donor=AI\\.Atlas recipient=AI\\."
                        + recipient + " count=([0-9]+) item=minecraft:birch_log verified=true");
                sharedLogs = delivery.matcher(Files.readString(Path.of("logs/latest.log"))).results()
                        .mapToInt(m -> Integer.parseInt(m.group(1))).sum();
            }
            int reserve = players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.BIRCH_LOG);
            check(sharedLogs > 0 && reserve > 0, "Foreman delivered " + sharedLogs + ", reserved " + reserve);
            if (substitute) check(project.getAsJsonArray("workers").get(1).getAsString().equals("Ares")
                    && players.getPlayerByName("AI.Hermes").getInventory().countItem(Items.DIORITE) == 34 * 64,
                    "Lost the substitute or spent the former builder's supplies");
            LoggerFactory.getLogger("olympus-test").info("GALLERY_SHARE recipient={} logs={} restart={}",
                    recipient, sharedLogs, restart || !boot.isEmpty());
        }
        var origin = new BlockPos(project.get("x").getAsInt(), project.get("y").getAsInt(), project.get("z").getAsInt());
        if (tallPosts || litter) {
            for (var post : COVERED_POSTS) {
                boolean raised = Math.abs(post.getX() - PORCH.getX()) == 5;
                if (raised) check(level.getBlockState(post).is(Blocks.COBBLESTONE), "Missing stone base at " + post);
                for (int h = raised ? 1 : 0; h <= 2; h++) {
                    var state = level.getBlockState(post.above(h));
                    check(state.is(Blocks.BIRCH_LOG) && state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y,
                            "Missing upright post over ground cover at " + post.above(h));
                }
                check(level.getBlockState(post.below()).is(Blocks.GRASS_BLOCK)
                        || level.getBlockState(post.below()).is(Blocks.DIRT), "Disturbed ground below " + post);
            }
        }
        if (tallPosts) {
            check(level.getBlockState(PORCH.south(8)).is(Blocks.TALL_GRASS)
                    && level.getBlockState(PORCH.south(8).above()).is(Blocks.TALL_GRASS), "Cleared unrelated tall grass");
            LoggerFactory.getLogger("olympus-test").info("TALL_POSTS verified raised=4 ground=4 spareGrass=true");
        }
        if (litter) {
            check(crowded, "Did not exercise a crowded stance");
            check(level.getBlockState(PORCH.south(8)).is(Blocks.LEAF_LITTER), "Cleared outside the plan");
            LoggerFactory.getLogger("olympus-test").info("GALLERY_LITTER paid=8 outside=intact");
        }
        if (terrace) {
            var site = project.getAsJsonObject("site");
            var decision = site.getAsJsonObject("choice");
            check(origin.equals(new BlockPos(-5, -60, 1)) && decision.get("cuts").getAsInt() == 55,
                    "Did not earn the requested terrace");
            int overlap = 0;
            for (var entry : project.getAsJsonArray("blocks")) {
                var block = entry.getAsJsonObject();
                int z = block.get("z").getAsInt();
                if (z >= 5 && block.get("y").getAsInt() < z - 3) overlap++;
            }
            check(site.get("overlap").getAsInt() == overlap && site.get("planned").getAsInt() == project.get("total").getAsInt()
                    && site.getAsJsonArray("tiles").size() == (siteVote ? 24 : yardDip ? 23 : 22), "Wrong overlap or double-counted work tiles");
            if (siteVote) {
                var paid = level.getBlockState(SILL);
                check(paid.is(Blocks.DIRT) || paid.is(Blocks.GRASS_BLOCK), "Review failed to change the timber sill to soil");
            }
            if (yardDip) {
                var repair = level.getBlockState(DIP);
                check(filled && decision.get("fills").getAsInt() == (siteVote ? 2 : 1) && (repair.is(Blocks.DIRT) || repair.is(Blocks.GRASS_BLOCK)),
                        "Missing meadow yard repair");
            }
            if (meadow) {
                check(level.getBlockState(PORCH.west()).isAir() && level.getBlockState(PORCH.above().west()).isAir(),
                        "Grass still in the west builder's sight line");
                check(level.getBlockState(PORCH.east()).is(Blocks.SHORT_GRASS), "Unnecessary yard clearing");
                LoggerFactory.getLogger("olympus-test").info("MEADOW verified coveredColumns=22 paidFill={} stanceClear=true spareGrass=true",
                        decision.get("fills"));
            }
            for (int x = -5; x <= 5; x++) {
                for (int h = 0; h < 3; h++)
                    check(level.getBlockState(new BlockPos(x, -60 + h, 8)).is(Blocks.STONE), "Damaged rear ridge");
                for (int z = 6; z <= 7; z++) {
                    var support = new BlockPos(x, -61, z);
                    check(level.getBlockState(support).isCollisionShapeFullBlock(level, support), "Unsupported grade");
                    for (int h = 0; h < z - 4; h++) {
                        var surface = level.getBlockState(new BlockPos(x, -60 + h, z));
                        check(!surface.is(Blocks.GRASS_BLOCK) && !surface.is(Blocks.DIRT), "Incomplete grade");
                    }
                }
            }
            LoggerFactory.getLogger("olympus-test").info("TERRACE verified cuts=55 overlap={} planned={} ridgeIntact=true",
                    site.get("overlap"), site.get("planned"));
        }
        var blocks = project.getAsJsonArray("blocks");
        int total = project.get("total").getAsInt();
        var unique = new HashSet<Integer>();
        for (var receipt : project.getAsJsonArray("placedIndices")) {
            int i = receipt.getAsInt();
            check(i >= 0 && i < total && unique.add(i), "Invalid placement receipt");
        }
        check(total > (seven ? 120 : 190) && unique.size() == total && total == blocks.size()
                && project.get("completed").getAsInt() == total, "Incomplete gallery house");
        if (parallel) check(slopesInProgress, "Both carpenters must make roof progress concurrently");
        var positions = new HashSet<BlockPos>();
        int span = seven ? 7 : manor ? 15 : 11;
        int posts = 0, windows = 0, stairs = 0, slabs = 0, lamps = 0, doors = 0, masonry = 0;
        int tiledStairs = 0, tiledSlabs = 0, solidSlate = 0;
        for (var entry : blocks) {
            var b = entry.getAsJsonObject();
            int x = b.get("x").getAsInt(), z = b.get("z").getAsInt();
            var pos = origin.offset(x, b.get("y").getAsInt(), z);
            check(x >= 0 && x < span && z >= 0 && z < (manor ? 9 : 7) && positions.add(pos), "Duplicate or invalid cell");
            var state = level.getBlockState(pos);
            String item = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if (mixed != null) mixed.record(item);
            String cut = slate ? "cobbled_deepslate" : "cobblestone";
            if (item.equals("cobbled_deepslate")) solidSlate++;
            if (item.equals(cut + "_stairs")) tiledStairs++;
            if (item.equals(cut + "_slab")) tiledSlabs++;
            if (slate && (item.endsWith("_stairs") || item.endsWith("_slab")))
                check(item.startsWith("cobbled_deepslate_"), "Timber gap in slate roof at " + pos);
            if (stone && !manor && (b.get("role").getAsString().equals("wall") || x == 1 && z == 6)) {
                check(item.equals("cobblestone"), "Missing stone course at " + pos);
                ++masonry;
            }
            check(item.equals(b.get("item").getAsString()) && (item.equals("torch") || item.startsWith("birch_") || gable && item.equals("glass_pane")
                            || mixed != null && mixed.permits(item)
                            || studio && (item.equals("glass_pane") || item.startsWith("stone_brick") || item.startsWith("cobblestone"))
                            || !studio && !localWood && (item.equals("spruce_planks") || item.equals("spruce_slab")
                            || item.equals("spruce_stairs"))
                            || studio && (item.startsWith("spruce_") || studioRequest && item.startsWith("oak_"))
                            || gable && slate && (item.startsWith("spruce_") || item.startsWith("oak_"))
                            || slate && manor && item.equals("cobbled_deepslate")
                            || stone && (item.equals("cobblestone") || item.equals(cut + "_stairs") || item.equals(cut + "_slab"))),
                    "Mismatch at " + pos + " found " + item);
            if (item.endsWith("_log")) {
                check(state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y, "Sideways post at " + pos);
                posts++;
            } else if (item.endsWith("_stairs")) {
                check(state.getValue(BlockStateProperties.HORIZONTAL_FACING) == (x < span/2 ? Direction.EAST : Direction.WEST)
                        && state.getValue(BlockStateProperties.HALF) == Half.BOTTOM, "Wrong pitch at " + pos);
                stairs++;
            } else if (item.endsWith("_slab")) {
                check(state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM, "Wrong cap at " + pos);
                slabs++;
            } else if (item.endsWith("_door")) {
                check(pos.equals(origin.east(span/2)) && level.getBlockState(pos.above()).is(state.getBlock())
                        && !state.getValue(DoorBlock.OPEN), "Missing entrance");
                doors++;
            } else if (item.equals("torch")) lamps++;
            if (b.get("role").getAsString().equals("window")) windows++;
        }
        int high = 0;
        if (!studio && !localWood && !terrace)
            dev.olympus.server.StudioShellProbe.checkTimber(level,origin,seven ? "rustic" : style,span,"birch",false,false,false);
        if (studio) {
            dev.olympus.server.StudioShellProbe.checkTimber(level, origin, style, span, studioRequest ? "spruce" : "birch",
                    true, sandstone, manor && slate);
            for (int x=1; x<span-1; x++) for (int z=1; z<(manor?8:6); z++) {
                var base=origin.offset(x,0,z);
                if (level.getBlockState(base.above()).isAir() && level.getBlockState(base.above(2)).isAir()
                        && level.getBlockState(base.above(3)).isCollisionShapeFullBlock(level,base.above(3))) high++;
            }
            check(high>=25 && posts>=16 && windows>=6 && stairs>=6 && slabs>=6 && doors==1, "Incomplete Studio plan");
            if (mixed != null) mixed.verify(server, sandstone, origin);
            if (gable && span == 11 && (mixed != null || boot.equals("restore"))) {
                long panes = positions.stream().filter(p -> level.getBlockState(p).is(Blocks.GLASS_PANE)).count();
                check(panes == windows, "Missing paid glazing: " + panes + "/" + windows);
            }
            check(!level.getBlockState(origin.offset(span / 2, seven ? 6 : 8, 2)).isAir(), "Missing high ridge");
            int height = positions.stream().mapToInt(BlockPos::getY).max().orElseThrow() - origin.getY() + 1;
            check(height >= (manor ? 11 : seven ? 7 : 9), "Truncated Studio skyline");
            if (manor) {
                int tall = style.endsWith("west") ? 4 : 10;
                check(!level.getBlockState(origin.offset(tall, 10, 1)).isAir()
                        && !level.getBlockState(origin.offset(14 - tall, 9, 1)).isAir(), "Missing tower caps");
            }
            if (manor && slate) {
                int raw = players.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(Items.COBBLED_DEEPSLATE)).sum();
                int madeStairs = tiledStairs + players.getPlayers().stream().mapToInt(p ->
                        p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS)).sum();
                int madeSlabs = tiledSlabs + players.getPlayers().stream().mapToInt(p ->
                        p.getInventory().countItem(Items.COBBLED_DEEPSLATE_SLAB)).sum();
                int supplied = studio ? 384 : 256;
                check(madeStairs % 4 == 0 && madeSlabs % 6 == 0 && raw + solidSlate + madeStairs / 4 * 6 + madeSlabs / 6 * 3 == supplied,
                        "Unpaid Manor tiles");
                LoggerFactory.getLogger("olympus-test").info("MANOR_ROOF stairs={} slabs={} paid={}", tiledStairs,tiledSlabs,supplied-raw);
            }
            LoggerFactory.getLogger("olympus-test").info("STUDIO style={} width={} placements={} clearHeight3={} windows={} ticks={} height={}",style,span,total,high,windows,ticks,height);
            if (Boolean.getBoolean("olympus.test.furnish")) {
                command.accept("mode Atlas manual");
                command.accept("combat Atlas false");
                studioRoom = new dev.olympus.server.StudioRoomProbe();
                return false;
            }
            return true;
        }
        for (int x = 1; x < (seven ? 6 : 10); ++x) for (int z = 1; z < 6; ++z) {
            var base = origin.offset(x, 0, z);
            if (!seven && (!level.getBlockState(base.above()).isAir()
                    || z < 3 && (x <= 2 || x >= 8))) continue;
            check(level.getBlockState(base.above(2)).isAir()
                    && level.getBlockState(base.above(3)).isCollisionShapeFullBlock(level, base.above(3)),
                    "Low or missing ceiling at " + base);
            high++;
        }
        check(high >= 25, "Small interior");
        LoggerFactory.getLogger("olympus-test").info("HIGH_HALL clearHeight=3 verifiedColumns={} placements={}", high, total);
        if (gable) {
            var ridge = origin.east(seven ? 3 : 5).above(6);
            boolean spires = !seven && (style.equals("nordic") || style.equals("gothic"));
            for (int z = 0; z < 7; z++) {
                var cap = spires && (z == 0 || z == 6) ? net.minecraft.tags.BlockTags.WOODEN_FENCES
                        : net.minecraft.tags.BlockTags.SLABS;
                check(level.getBlockState(ridge.south(z)).is(cap), "Missing high ridge at " + ridge.south(z));
            }
            for (int x : new int[]{0, seven ? 6 : 10}) {
                check(level.getBlockState(origin.offset(x, 3, 0)).isAir(), "Descent blocked");
                for (int z = 1; z < 7; z++)
                    check(level.getBlockState(origin.offset(x, 3, z)).is(net.minecraft.tags.BlockTags.SLABS), "Missing rolled eave");
            }
            check(positions.stream().filter(p -> level.getBlockState(p).is(Blocks.GLASS_PANE)).count() == windows,
                    "Glazing missing from the paid openings");
            Files.writeString(Path.of("cottage-completed.json"), frame.toString());
        }
        if (seven) {
            check(posts >= 20 && windows >= 6 && stairs >= 12 && slabs >= 7 && doors == 1, "Incomplete rustic house");
            for (var p : players.getPlayers()) check(p.onGround() && p.getBlockY() == origin.getY()
                    && p.isAlive() && p.getHealth() == p.getMaxHealth(), "Builder did not land safely");
            if (shared || Boolean.getBoolean("olympus.test.furnish")) {
                check(lamps == 0, "Expected an unlit rustic house");
                fittings = new FurnishingProbe(true, origin);
                return false;
            }
            return true;
        }
        check(posts >= 24 && windows >= 12 && (style.equals("modern") || stairs >= 12) && slabs >= 7
                && doors == 1 && lamps == (unlit ? 0 : lampLoss ? 1 : 3) && (stone ? masonry >= 18 : masonry == 0), "Missing gallery or ridge details");
        for (int x : new int[]{1, 2, 8, 9}) {
            int front = switch (style) {
                case "fantasy", "medieval" -> x < 5 ? 3 : 1;
                case "nordic", "modern" -> x < 5 ? 1 : 2;
                default -> 2;
            };
            for (int z = 1; z < front; ++z)
                check(level.getBlockState(origin.offset(x, 1, z)).isAir(), "Blocked covered gallery");
            check((gable ? level.getBlockState(origin.offset(x, 1, front)).is(Blocks.GLASS_PANE)
                    : level.getBlockState(origin.offset(x, 1, front)).is(net.minecraft.tags.BlockTags.WOODEN_FENCES)),
                    "Missing inset window");
        }
        for (int x : new int[]{0, 10}) for (int z : new int[]{4, 5}) {
            check(level.getBlockState(origin.offset(x, 1, z)).isAir()
                    && !level.getBlockState(origin.offset(x, 2, z)).isAir(), "Eave missing over inset window");
            check((gable ? level.getBlockState(origin.offset(x == 0 ? 1 : 9, 1, z)).is(Blocks.GLASS_PANE)
                    : level.getBlockState(origin.offset(x == 0 ? 1 : 9, 1, z)).is(net.minecraft.tags.BlockTags.WOODEN_FENCES)),
                    "Rear bay left open");
        }
        if (fromGrove) {
            check(sent && traversed, "Expected a real return from the grove");
            for (var direction : Direction.Plane.HORIZONTAL)
                check(level.getBlockState(new BlockPos(-31, -55, -6).relative(direction))
                        .is(direction.getStepX() == 0 ? Blocks.PINK_PETALS : Blocks.WILDFLOWERS),
                        "Flowers damaged on return");
            LoggerFactory.getLogger("olympus-test").info("YARD_RETURN distance=31 descent=5 flowers=4");
        }
        if (relief) {
            check(players.getPlayerByName("AI.Hermes").getInventory().countItem(Items.BIRCH_LOG) == 0,
                    "Relieved builder unexpectedly found logs");
            check(players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.BIRCH_LOG) < 96,
                    "Foreman did not take on a wall");
        }
        if (stone) {
            int remaining = players.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(Items.COBBLESTONE)).sum();
            // After the last placement the foreman can immediately spend three stones on the next goal.
            int picks = players.getPlayerByName("AI.Atlas").getInventory().countItem(Items.STONE_PICKAXE);
            int raw = players.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(Items.COBBLED_DEEPSLATE)).sum();
            int unusedStairs = players.getPlayers().stream().mapToInt(p -> p.getInventory()
                    .countItem(slate ? Items.COBBLED_DEEPSLATE_STAIRS : Items.COBBLESTONE_STAIRS)).sum();
            int unusedSlabs = players.getPlayers().stream().mapToInt(p -> p.getInventory()
                    .countItem(slate ? Items.COBBLED_DEEPSLATE_SLAB : Items.COBBLESTONE_SLAB)).sum();
            check((tiledStairs + unusedStairs) % 4 == 0 && (tiledSlabs + unusedSlabs) % 6 == 0,
                    "Partial stone output batch");
            int paid = (tiledStairs + unusedStairs) / 4 * 6 + (tiledSlabs + unusedSlabs) / 6 * 3;
            check(picks <= 1 && masonry + remaining + 3 * picks + (slate ? 0 : paid) == 96, "Masonry inventory mismatch");
            if (slate) check(raw + paid == 128 && tiledSlabs == slabs && tiledStairs == stairs, "Unpaid slate");
            LoggerFactory.getLogger("olympus-test").info("TILED_ROOF slate={} stairs={} slabs={} paid={} spareStairs={} spareSlabs={}",
                    slate, tiledStairs, tiledSlabs, paid, unusedStairs, unusedSlabs);
        }
        for (var p : players.getPlayers()) check(p.onGround() && p.getBlockY() == origin.getY()
                && p.isAlive() && p.getHealth() == p.getMaxHealth(), "Builder did not land safely");
        if (interruption != null) interruption.verify(server);
        Files.writeString(Path.of("gallery-completed.json"), frame.toString());
        LoggerFactory.getLogger("olympus-test").info(
                "GALLERY style={} relief={} rawBirch={} torches={} ticks={} placements={} posts={} windows={} stairs={} slabs={} doors={} lamps={} masonry={}",
                style, relief, interruption == null ? (climb ? 193 : earlyWing || framing ? 145 : share ? 168 : 192) : interruption.logs(), unlit ? 0 : 3, ticks, total, posts, windows, stairs, slabs, doors, lamps, masonry);
        if (shared || Boolean.getBoolean("olympus.test.furnish")) {
            fittings = new FurnishingProbe(true, origin);
            return false;
        }
        if (Boolean.getBoolean("olympus.test.galleryQuarry")) {
            command.accept("mode Atlas manual");
            var mason = players.getPlayerByName("AI.Atlas");
            var bag = mason.getInventory();
            bag.clearContent();
            bag.add(new ItemStack(Items.BIRCH_LOG, 6));
            bag.add(new ItemStack(Items.BIRCH_PLANKS, 16));
            bag.add(new ItemStack(Items.COBBLESTONE, 60));
            for (var tool : List.of(Items.STONE_AXE, Items.STONE_PICKAXE, Items.STONE_SHOVEL, Items.STONE_SWORD))
                bag.add(new ItemStack(tool));
            ledge = origin.east(36);
            for (var dir : Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(ledge.relative(dir,3), Blocks.STONE.defaultBlockState());
            mason.snapTo(Vec3.atBottomCenterOf(ledge));
            mason.connection.resetPosition();
            command.accept("priority Atlas balanced");
            command.accept("combat Atlas true");
            command.accept("mode Atlas civilization");
            quarryCheck = 1;
            return false;
        }
        if (Boolean.getBoolean("olympus.test.firstTools")) {
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(32, -60, 0), 0, 0));
            command.accept("spawn Ares");
            toolCheck = 1;
            return false;
        }
        return true;
    }

    private void plantMeadow(net.minecraft.server.level.ServerLevel level) {
        // A one-block dip in the work lane needs earned soil, never a timber footing.
        if (yardDip) level.setBlockAndUpdate(DIP, Blocks.AIR.defaultBlockState());
        int tall = 0;
        for (int x = -5; x <= 5; x++) for (int z = 6; z <= 7; z++) {
            var top = new BlockPos(x, -60 + z - 4, z);
            boolean high = Math.abs(x) == (z == 6 ? 2 : 4);
            plant(level, top, high);
            if (high) tall++;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            plant(level, PORCH.relative(side), side == Direction.WEST);
            if (yardDip) plant(level, DIP.above().relative(side), false);
        }
        LoggerFactory.getLogger("olympus-test").info("MEADOW bankShort={} bankTall={} yardShort={} yardTall=1 dip={}",
                22 - tall, tall, yardDip ? 7 : 3, yardDip ? DIP.toShortString() : "none");
    }

    private static void plant(net.minecraft.server.level.ServerLevel level, BlockPos at, boolean tall) {
        check(level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK) && level.getBlockState(at).isAir(), "Bad meadow soil");
        if (!tall) {
            level.setBlockAndUpdate(at, Blocks.SHORT_GRASS.defaultBlockState());
            check(level.getBlockState(at).is(Blocks.SHORT_GRASS), "Missing short grass");
            return;
        }
        var tuft = Blocks.TALL_GRASS.defaultBlockState();
        DoublePlantBlock.placeAt(level, tuft, at, 3);
        check(level.getBlockState(at).equals(tuft.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER))
                && level.getBlockState(at.above()).equals(tuft.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER)),
                "Missing double-height grass");
    }
}
