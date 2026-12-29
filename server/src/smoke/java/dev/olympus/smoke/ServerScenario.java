package dev.olympus.smoke;

import carpet.patches.EntityPlayerMPFake;
import carpet.patches.FakeClientConnection;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Separate fixture mod. Never installed by runServer or shipped in the production jar. */
public final class ServerScenario implements DedicatedServerModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final UUID ATLAS = UUID.fromString("030a57f3-e588-329f-b735-798aacfb8ff1");
    static final List<String> OTHERS = List.of("Athena", "Apollo", "Hephaestus", "Hades",
            "Demeter", "Artemis", "Ares", "Hermes", "Poseidon",
            "Iris", "Daedalus", "Persephone", "Orion", "Hestia");
    static final int CREW_SIZE = 1 + OTHERS.size();

    private final int phase = Integer.getInteger("olympus.test.phase", 0);
    private final ObserverConnection packets = new ObserverConnection();
    private MinecraftServer server;
    private ServerPlayer observer;
    private ServerPlayer previous;
    private Vec3 saved;
    private Vec3 lastPosition;
    private double initialDistance;
    private int ticks;
    private enum Stage { SETUP, JOIN, REJOIN, READY, STOP, WALK, SCALE, BENCHMARK, RESPAWN, INTERACT, NAVIGATE, DEFENSE, REFLEX, RECOVERY, SURVIVAL, FARM, BASE, NATURAL, INITIATIVE, WAYPOINT, WILDERNESS, HANDOFF, REPAIR, EQUIPMENT, ENDURANCE, ARCHITECTURE, WORKS, LODGE, PEERS, MINING, COLONY, PROVISIONS, GARDEN, TOOLS, LEDGE, SHORE, GULLY, WORK, REALSTART, LAVAFACE, DOUSE }
    private Stage step = Stage.SETUP;
    private InteractionProbe probe;
    private NavigationProbe navigation;
    private final DefenseProbe defense = new DefenseProbe();
    private final RecoveryProbe recovery = new RecoveryProbe();
    private final ReflexProbe reflex = new ReflexProbe();
    private final FarmProbe farm = new FarmProbe();
    private final InitiativeProbe initiative = new InitiativeProbe();
    private final WaypointProbe waypoint = new WaypointProbe();
    private final ArchitectureProbe architecture = new ArchitectureProbe();
    private final TimberChangeProbe timberChange = new TimberChangeProbe();
    private final GardenProbe garden = new GardenProbe();
    private final ProvisionsProbe provisions = new ProvisionsProbe();
    private net.minecraft.core.BlockPos ledge;
    private final ColonyProbe colony = new ColonyProbe();
    private final MiningProbe mining = new MiningProbe();
    private final PeerProbe peers = new PeerProbe();
    private final WorksProbe works = new WorksProbe();
    private final LodgeProbe lodge = new LodgeProbe();
    private final EnduranceProbe endurance = new EnduranceProbe();
    private final EquipmentProbe equipment = new EquipmentProbe();
    private final RepairProbe repair = new RepairProbe();
    private final HandoffProbe handoff = new HandoffProbe();
    private final WildernessProbe wilderness = new WildernessProbe();
    private final boolean highCanopy = "upper".equals(System.getProperty("olympus.test.seedOneCanopy"));
    private final boolean eastCanopy = "east".equals(System.getProperty("olympus.test.seedOneCanopy"));
    private boolean canopyStart = highCanopy || eastCanopy || Boolean.getBoolean("olympus.test.seedOneCanopy");
    private final BaseProbe base = new BaseProbe(phase);
    private final SurvivalProbe survival = new SurvivalProbe();
    private final DeliveryProbe delivery = new DeliveryProbe();
    private final EngineeringProbe engineering = new EngineeringProbe();
    private final dev.olympus.server.ProgressionProbe progression = new dev.olympus.server.ProgressionProbe();
    private final dev.olympus.server.NetherProbe nether = new dev.olympus.server.NetherProbe();
    private final dev.olympus.server.PortalProbe portal = new dev.olympus.server.PortalProbe();
    private final dev.olympus.server.EndProbe endCity = new dev.olympus.server.EndProbe();
    // Nether portal and blaze rod jobs, phases 180 and 181 (182 to 184 are reserved for them).
    private final dev.olympus.server.NetherPortalProbe netherPortal = new dev.olympus.server.NetherPortalProbe();
    private final dev.olympus.server.NetherSearchProbe netherSearch = new dev.olympus.server.NetherSearchProbe();
    private final dev.olympus.server.BlazeRodsProbe blazeRods = new dev.olympus.server.BlazeRodsProbe();
    private final dev.olympus.server.EndGatewayProbe endGateway = new dev.olympus.server.EndGatewayProbe();
    private final dev.olympus.server.EnderPearlProbe enderPearls = new dev.olympus.server.EnderPearlProbe();
    private final dev.olympus.server.StrongholdProbe strongholdSearch = new dev.olympus.server.StrongholdProbe();
    private final dev.olympus.server.EndPortalProbe endPortal = new dev.olympus.server.EndPortalProbe();
    private final dev.olympus.server.DragonProbe crystals = new dev.olympus.server.DragonProbe();
    // Enchanting and brewing, phases 210-212 (ADR 0030).
    private final dev.olympus.server.AlchemyProbe alchemy = new dev.olympus.server.AlchemyProbe();
    private final HusbandryProbe husbandry = new HusbandryProbe();
    private final CoverProbe cover = new CoverProbe();
    private final SparProbe practice = new SparProbe();
    private final BayHouseProbe bayHouse = new BayHouseProbe();
    private final CourtyardProbe courtyard = new CourtyardProbe();
    private final RetreatProbe retreat = new RetreatProbe();
    private final CaveAscentProbe cave = new CaveAscentProbe();
    private final ShoreProbe shore = new ShoreProbe();
    private final SpacingProbe spacing = new SpacingProbe();
    private final CombatProbe combatProbe = new CombatProbe();
    private final CombatLoadProbe combatLoad = new CombatLoadProbe();
    private final MeleeDuelProbe meleeDuels = new MeleeDuelProbe();
    private final RangedDuelProbe rangedDuels = new RangedDuelProbe();
    private final LastResortProbe lastResort = new LastResortProbe();
    private final ClearingProbe clearing = new ClearingProbe();
    private final LedgeProbe ledgeProbe = new LedgeProbe();
    private final dev.olympus.server.WoodPoolProbe woodPool = new dev.olympus.server.WoodPoolProbe();
    private final dev.olympus.server.EntranceProbe entrance = new dev.olympus.server.EntranceProbe();
    private final dev.olympus.server.LoadedReturnProbe loadedReturn = new dev.olympus.server.LoadedReturnProbe();
    private final SpiderProbe spiders = new SpiderProbe();
    private final FieldReliefProbe fieldRelief = new FieldReliefProbe();
    private final FoodRequestProbe foodRequest = new FoodRequestProbe();
    private final dev.olympus.server.RoomMaterialsProbe materials = new dev.olympus.server.RoomMaterialsProbe();
    private final dev.olympus.server.CustomHouseProbe customHouse = new dev.olympus.server.CustomHouseProbe();
    private final dev.olympus.server.SchematicProbe schematic = new dev.olympus.server.SchematicProbe();
    private final dev.olympus.server.HouseProbe hillHouse = new dev.olympus.server.HouseProbe();
    private final dev.olympus.server.SalvageProbe salvage = new dev.olympus.server.SalvageProbe();
    private final PatrolProbe patrol = new PatrolProbe();
    private final dev.olympus.server.PorchGardenProbe porchGarden = new dev.olympus.server.PorchGardenProbe();
    private final dev.olympus.server.RoomStockProbe roomStock = new dev.olympus.server.RoomStockProbe();
    private final dev.olympus.server.GunpowderProbe powder = new dev.olympus.server.GunpowderProbe();
    private final LandmarkProbe landmarks = new LandmarkProbe();
    private final SupplyProbe supply = new SupplyProbe();
    private final ForestryProbe forestry = new ForestryProbe();
    private final ExpeditionProbe expedition = new ExpeditionProbe();
    private final dev.olympus.server.OrdinaryHouseProbe ordinaryHouse = new dev.olympus.server.OrdinaryHouseProbe();
    private dev.olympus.server.SiteHoleProbe siteHoles;
    private final dev.olympus.server.VillageProbe village = new dev.olympus.server.VillageProbe();
    private final dev.olympus.server.PortalLootProbe portalLoot = new dev.olympus.server.PortalLootProbe();
    private final dev.olympus.server.TimberRangeProbe timberRange = new dev.olympus.server.TimberRangeProbe();
    private final dev.olympus.server.PyramidProbe pyramid = new dev.olympus.server.PyramidProbe();
    private final dev.olympus.server.TreasureProbe treasure = new dev.olympus.server.TreasureProbe();
    private final dev.olympus.server.SupplySurveyProbe discovery = new dev.olympus.server.SupplySurveyProbe();
    private final dev.olympus.server.CoordinationProbe coordination = new dev.olympus.server.CoordinationProbe();
    private final ImportHouseProbe importedHouse = new ImportHouseProbe();
    private final dev.olympus.server.NavBenchProbe navBench = new dev.olympus.server.NavBenchProbe();
    private final dev.olympus.server.FoodTripProbe foodTrip = new dev.olympus.server.FoodTripProbe();
    private final HumanProbe human = new HumanProbe();
    private final dev.olympus.server.MobDropProbe drops = new dev.olympus.server.MobDropProbe();
    private final dev.olympus.server.CreeperFarmProbe creeperFarm = new dev.olympus.server.CreeperFarmProbe();
    private final dev.olympus.server.SpawnerFarmProbe spawnerFarm = new dev.olympus.server.SpawnerFarmProbe();
    private final dev.olympus.server.CaneFarmProbe caneFarm = new dev.olympus.server.CaneFarmProbe();
    private final dev.olympus.server.CobbleGeneratorProbe cobbleGenerator = new dev.olympus.server.CobbleGeneratorProbe();
    private final dev.olympus.server.CraterProbe craters = new dev.olympus.server.CraterProbe();
    private final dev.olympus.server.SwimProbe swim = new dev.olympus.server.SwimProbe();
    private final dev.olympus.server.FlightProbe flight = new dev.olympus.server.FlightProbe(phase);
    private final dev.olympus.server.RequestProbe requests = new dev.olympus.server.RequestProbe(phase);
    private final dev.olympus.server.RealStartProbe realStart = new dev.olympus.server.RealStartProbe();
    private final dev.olympus.server.DouseProbe douse = new dev.olympus.server.DouseProbe();
    private final dev.olympus.server.LavaFaceProbe lavaFace = new dev.olympus.server.LavaFaceProbe();
    private final dev.olympus.server.IceTimberProbe iceTimber = new dev.olympus.server.IceTimberProbe();
    private final dev.olympus.server.TimberFieldProbe timberField = new dev.olympus.server.TimberFieldProbe();
    private final dev.olympus.server.UnfinishedTreeProbe unfinishedTrees = new dev.olympus.server.UnfinishedTreeProbe();
    private final dev.olympus.server.FloatingCrownProbe floatingCrowns = new dev.olympus.server.FloatingCrownProbe();
    private final dev.olympus.server.TreeRestProbe treeRest = new dev.olympus.server.TreeRestProbe();
    private final dev.olympus.server.HoleProbe holes = new dev.olympus.server.HoleProbe();
    private final dev.olympus.server.WildHoleProbe wildHoles = new dev.olympus.server.WildHoleProbe();
    private final dev.olympus.server.TreeFellingProbe treeFelling = new dev.olympus.server.TreeFellingProbe();
    private final dev.olympus.server.NightsProbe nights = new dev.olympus.server.NightsProbe();
    private int pickupSeen;
    private int startTick;
    private long startNanos;
    private boolean workStarted;
    private dev.olympus.server.SiteLab siteLab;
    /** A named scene on the generated world of the ordinary house. */
    private final boolean wildLab = phase == 247 && !System.getProperty("olympus.test.siteLab", "").isEmpty();
    private dev.olympus.server.SiteLab siteLab() {
        if (siteLab == null) siteLab = dev.olympus.server.SiteLab.open(phase);
        return siteLab;
    }
    private boolean finished;
    private final Errors errors = new Errors();

    /** Reads along in the log of the server which residents an error threw off their work. */
    private static final class Errors extends org.apache.logging.log4j.core.appender.AbstractAppender {
        private final java.util.List<String> names = new java.util.concurrent.CopyOnWriteArrayList<>();

        private Errors() { super("task-errors", null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY); }

        @Override
        public void append(org.apache.logging.log4j.core.LogEvent event) {
            if (!"olympus".equals(event.getLoggerName())) return;
            var text = event.getMessage().getFormattedMessage();
            if (text.startsWith("event=task_error") && names.size() < 20) names.add(text.split(" ")[1] + " " + event.getThrown());
        }
    }

    @Override
    public void onInitializeServer() {
        errors.start();
        // At the root. A logger with an appender of its own no longer writes into the file that some scenes read.
        ((org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext(false)).getRootLogger().addAppender(errors);
        check((phase >= 1 && phase <= 20) || (phase >= 24 && phase <= 58) || (phase >= 60 && phase <= 84) || phase == 85 || phase == 86 || phase == 87 || phase == 90 || phase == 91 || phase == 92 || phase == 110 || phase == 120 || phase == 130 || phase == 140 || (phase >= 93 && phase <= 96) || (phase >= 160 && phase <= 163) || (phase >= 170 && phase <= 172) || phase == 100 || (phase >= 150 && phase <= 152) || (phase >= 230 && phase <= 234) || (phase >= 225 && phase <= 229) || (phase >= 240 && phase <= 255) || (phase >= 180 && phase <= 183) || phase == 220 || phase == 262 || phase == 263 || (phase >= 190 && phase <= 194) || phase == 200 || (phase >= 210 && phase <= 214) || phase == 264 || phase == 276 || phase == 277 || phase == 278 || phase == 279 || phase == 260 || phase == 270 || phase == 272 || phase == 274 || phase >= 280 && phase <= 282, "Missing test phase");
        if (phase == 78)
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTING.register(entrance::prepare);
        if (phase == 79)
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTING.register(loadedReturn::prepare);
        ServerTickEvents.END_SERVER_TICK.register(current -> {
            if (finished) return;
            server = current;
            try {
                check(++ticks < (phase >= 280 && phase <= 282 || wildLab ? siteLab().limit() : phase == 274 ? dev.olympus.server.NightsProbe.budget() + 6000 : phase == 276 ? dev.olympus.server.HoleProbe.limit() : phase == 277 ? dev.olympus.server.WildHoleProbe.limit() : phase == 278 ? dev.olympus.server.SiteHoleProbe.limit() : phase == 272 ? MeleeDuelProbe.limit() : phase == 270 ? RangedDuelProbe.limit() : phase == 260 ? dev.olympus.server.TreeFellingProbe.limit() : phase == 182 ? dev.olympus.server.NetherSearchProbe.limit() : phase >= 245 && phase <= 247 ? dev.olympus.server.OrdinaryHouseProbe.limit() : phase == 220 ? dev.olympus.server.TimberFieldProbe.limit() : phase >= 225 && phase <= 229 ? Integer.getInteger("olympus.test.realTicks", 12000) + 6000 : phase >= 93 && phase <= 96 ? dev.olympus.server.SchematicProbe.limit() : phase >= 240 && phase <= 248 ? dev.olympus.server.HouseProbe.limit() : phase == 90 && Boolean.getBoolean("olympus.test.customHall") ? 81000 : phase >= 190 && phase <= 194 ? 150000 : phase >= 210 && phase <= 214 ? 30000 : phase >= 160 ? 40000 : phase >= 44 ? 24000 : phase == 27 ? colony.limit() : phase == 30 || phase == 37 ? 6000 : phase == 29 ? 11000 : phase == 26 || phase == 34 || phase == 35 ? 5000 : phase == 25 ? MiningProbe.limit() : phase == 20 ? 56000 : phase == 18 ? 12000 : phase == 17 ? endurance.limit() : phase == 12 ? wilderness.limit() : phase == 6 ? 5400 : phase == 32 ? provisions.limit() : 3200), "Timeout at step " + step);
                advance();
            } catch (Exception | AssertionError failure) {
                LOG.error("SMOKE FAILED phase={} step={}", phase, step, failure);
                finished = true;
                server.halt(false);
            }
        });
    }

    private void advance() throws IOException {
        var list = server.getPlayerList();
        var atlas = list.getPlayer(ATLAS);
        switch (step) {
            case WORK -> {
                var worker = phase == 55 || phase == 56 || phase == 63 || phase >= 170 && phase <= 179 || phase >= 190 && phase <= 194 ? list.getPlayerByName("AI.Hades") : atlas;
                if (phase != 58 && phase != 64 && phase != 66 && phase != 68 && phase != 90 && !(phase >= 93 && phase <= 96) && !(phase >= 240 && phase <= 244) && phase != 248 && phase != 251 && phase < 280 && !wildLab && !(phase >= 262 && phase <= 263 && workStarted) && (worker == null || !worker.onGround() && !workStarted)) return;
                workStarted = true;
                boolean done = switch (phase) {
                    case 44 -> delivery.tick(server, this::command);
                    case 50, 51, 52, 53 -> engineering.tick(server, this::command, phase);
                    case 54 -> timberChange.tick(atlas, this::command);
                    case 55 -> progression.tick(server, this::command);
                    case 56 -> nether.tick(server, this::command);
                    case 57 -> portal.tick(server, this::command);
                    case 58 -> importedHouse.tick(server, this::command);
                    case 60 -> husbandry.tick(server, this::command);
                    case 61 -> cover.tick(server, this::command);
                    case 62 -> forestry.tick(server, this::command);
                    case 63 -> expedition.tick(server, this::command, phase);
                    case 64 -> bayHouse.tick(server, this::command);
                    case 65 -> practice.tick(server, this::command);
                    case 66 -> courtyard.tick(server, this::command);
                    case 67 -> retreat.tick(atlas, this::command);
                    case 68 -> clearing.tick(server, this::command);
                    case 69 -> shore.tick(atlas, this::command);
                    case 71 -> spacing.tick(atlas, this::command);
                    case 72 -> lastResort.tick(atlas, this::command);
                    case 73 -> landmarks.tick(server, this::command, phase);
                    case 74 -> supply.tick(server, this::command);
                    case 75 -> ledgeProbe.tick(atlas, this::command);
                    case 76 -> powder.tick(atlas);
                    case 77 -> woodPool.tick(server, this::command);
                    case 78 -> entrance.tick(server, this::command);
                    case 79 -> Boolean.getBoolean("olympus.test.forestRecovery")
                            ? recovery.forest(atlas, this::command) : loadedReturn.tick(server, this::command);
                    case 80 -> spiders.tick(atlas, this::command);
                    case 81 -> fieldRelief.tick(server, this::command);
                    case 82 -> salvage.tick(server, this::command);
                    case 83 -> patrol.tick(atlas, this::command);
                    case 84 -> combatProbe.tick(server, this::command);
                    case 85 -> porchGarden.tick(atlas);
                    case 86 -> roomStock.tick(atlas);
                    case 87 -> foodRequest.tick(server, this::command);
                    case 90 -> customHouse.tick(server, this::command);
                    case 93, 94, 95, 96 -> schematic.tick(server, this::command);
                    case 240, 241, 242, 243, 244, 248 -> hillHouse.tick(server, this::command);
                    case 245, 246, 247 -> wildLab ? siteLab().tick(server, this::command) : ordinaryHouse.tick(server, this::command);
                    case 249 -> village.tick(server, atlas, this::command);
                    case 250 -> portalLoot.tick(server, atlas);
                    case 251 -> timberRange.tick(server, this::command);
                    case 252 -> pyramid.tick(server, atlas, this::command);
                    case 253 -> treasure.tick(server, atlas, this::command);
                    case 254 -> discovery.tick(server, atlas);
                    case 255 -> coordination.tick(server, this::command);
                    case 91 -> materials.tick(atlas);
                    case 92 -> navBench.tick(server, this::command);
                    case 110 -> foodTrip.tick((carpet.patches.EntityPlayerMPFake) atlas, this::command);
                    case 120 -> human.tick(server, this::command);
                    case 130 -> drops.tick(server, this::command);
                    case 140 -> combatLoad.tick(server, this::command);
                    case 270 -> rangedDuels.tick(server, this::command);
                    case 160 -> creeperFarm.tick(server, this::command);
                    case 161 -> spawnerFarm.tick(server, this::command);
                    case 162 -> caneFarm.tick(server, this::command);
                    case 163 -> cobbleGenerator.tick(server, this::command);
                    case 170, 171 -> endCity.tick(server, this::command, phase);
                    case 172 -> endGateway.tick(server, this::command);
                    case 180 -> netherPortal.tick(server, this::command);
                    case 182 -> netherSearch.tick(server, this::command);
                    case 181 -> blazeRods.tick(server, this::command);
                    case 190 -> enderPearls.tick(server, this::command);
                    case 191 -> strongholdSearch.tick(server, this::command);
                    case 192, 193 -> endPortal.tick(server, this::command, phase == 193);
                    case 200 -> crystals.tick(server, this::command);
                    case 210, 211, 212 -> alchemy.tick(server, this::command, phase);
                    case 100 -> craters.tick(server, this::command);
                    case 150 -> swim.tick(server, this::command);
                    case 151, 152 -> flight.tick(server, this::command);
                    case 230, 231, 232, 233, 234 -> requests.tick(server, this::command);
                    case 70 -> cave.tick(atlas, this::command);
                    case 220 -> timberField.tick(server, this::command);
                    case 279 -> iceTimber.tick((EntityPlayerMPFake) atlas, this::command);
                    case 262, 263 -> Boolean.getBoolean("olympus.test.treeWild") ? floatingCrowns.tick(server, this::command)
                            : unfinishedTrees.tick(server, this::command, phase == 263);
                    case 264 -> treeRest.tick(server);
                    case 276 -> holes.tick(server, this::command);
                    case 277 -> wildHoles.tick(server, this::command);
                    case 260 -> treeFelling.tick(server, this::command);
                    case 278 -> {
                        if (siteHoles == null) siteHoles = new dev.olympus.server.SiteHoleProbe();
                        yield siteHoles.tick(server, this::command);
                    }
                    case 272 -> meleeDuels.tick(server, this::command);
                    case 274 -> nights.tick(server);
                    case 280, 281, 282 -> siteLab().tick(server, this::command);
                    default -> throw new AssertionError("Invalid work scenario");
                };
                if (done) pass();
            }
            case SETUP -> {
                check(server.usesAuthentication() && list.getPlayerCount() == 0, "Unexpected server setup");
                if (phase == 27) {
                    command("spawn Atlas");
                    for (var name : OTHERS) command("spawn " + name);
                    step = Stage.COLONY;
                    return;
                }
                // Benchmarks 225-229: the requested crew joins empty at the natural spawn of a generated world.
                if (phase == 183) {
                    command("spawn Hades");
                    step = Stage.DOUSE;
                    return;
                }
                if (phase == 227) {
                    command("spawn Hades");
                    step = Stage.LAVAFACE;
                    return;
                }
                if (phase >= 225 && phase <= 229) {
                    for (var name : dev.olympus.server.RealStartProbe.crew()) command("spawn " + name);
                    step = Stage.REALSTART;
                    return;
                }
                if (phase == 17) {
                    command("spawn Atlas");
                    for (var name : OTHERS) command("spawn " + name);
                    step = Stage.ENDURANCE;
                    return;
                }
                if (phase >= 245 && phase <= 247) {
                    // Production join defaults, empty packs and the natural spawn (OrdinaryHouseProbe).
                    if (!wildLab) for (var name : dev.olympus.server.OrdinaryHouseProbe.crew()) command("spawn " + name);
                    step = Stage.WORK;
                    return;
                }
                if (phase == 264) {
                    command("spawn Atlas");
                    step = Stage.WORK;
                    return;
                }
                if (phase == 274) {
                    // Production join defaults, empty packs, natural spawn and natural mobs (NightsProbe).
                    for (var name : dev.olympus.server.NightsProbe.crew()) command("spawn " + name);
                    step = Stage.WORK;
                    return;
                }
                if (phase == 220) {
                    // Production join defaults on generated terrain. No manual mode, no fixtures.
                    for (var name : timberField.crew()) command("spawn " + name);
                    step = Stage.WORK;
                    return;
                }
                if (phase == 255) {
                    server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
                    coordination.spawn(this::command);
                    step = Stage.WORK;
                    return;
                }
                if (phase == 6 || phase == 12) {
                    for (var name : List.of("Atlas", "Athena", "Hermes")) command("spawn " + name);
                    step = phase == 6 ? Stage.NATURAL : Stage.WILDERNESS;
                    return;
                }
                server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
                command("list");
                command("status");
                if (phase == 44 || phase >= 50) {
                    if (phase != 58 && phase != 64 && phase != 66 && phase != 68 && phase != 90 && !(phase >= 93 && phase <= 96) && !(phase >= 240 && phase <= 244) && phase != 248 && phase != 251 && phase < 280) command(phase == 55 || phase == 56 || phase == 63 || phase >= 170 && phase <= 179 || phase >= 190 && phase <= 194 ? "spawn Hades" : "spawn Atlas");
                    step = Stage.WORK;
                    return;
                }
                if (phase == 38) {
                    command("spawn Hephaestus");
                    step = Stage.GULLY;
                    return;
                }
                if (phase == 36) {
                    command("spawn Athena");
                    step = Stage.SHORE;
                    return;
                }
                if (phase == 33 || phase == 42 || phase == 43 || phase == 45 || phase == 47) {
                    command("spawn Hades");
                    step = Stage.LEDGE;
                    return;
                }
                if (phase == 31 || phase == 39) {
                    command("spawn Hades");
                    step = Stage.TOOLS;
                    return;
                }
                if (phase == 30 || phase == 37 || phase == 49) {
                    if (phase == 49 && Boolean.getBoolean("olympus.test.sharedGarden")) command("spawn Atlas");
                    command("spawn Demeter");
                    step = Stage.GARDEN;
                    return;
                }
                if (phase == 28 || phase == 32) {
                    if (phase == 32 && Boolean.getBoolean("olympus.test.crowdedMeal")) command("spawn Atlas");
                    if (phase == 32) command("spawn Hermes");
                    command("spawn Demeter");
                    step = Stage.PROVISIONS;
                    return;
                }
                if (phase == 25) {
                    command("spawn Hades");
                    step = Stage.MINING;
                    return;
                }
                if (phase == 24) {
                    command("spawn Atlas");
                    command("spawn Hermes");
                    step = Stage.PEERS;
                    return;
                }
                if (phase == 19) {
                    command("spawn Apollo");
                    command("spawn Atlas");
                    step = Stage.WORKS;
                    return;
                }
                if (phase == 20) {
                    step = Stage.LODGE;
                    return;
                }
                if (phase == 18) {
                    step = Stage.ARCHITECTURE;
                    return;
                }
                if (phase == 7 || phase == 11) {
                    command("spawn Atlas");
                    step = phase == 7 ? Stage.INITIATIVE : Stage.WAYPOINT;
                    return;
                }
                if (phase == 15) {
                    step = Stage.EQUIPMENT;
                    return;
                }
                if (phase == 14) {
                    command("spawn Atlas");
                    step = Stage.REPAIR;
                    return;
                }
                if (phase == 13) {
                    step = Stage.HANDOFF;
                    return;
                }
                if (phase == 10) command("preview starter.schem");
                if (phase >= 4) {
                    step = Stage.BASE;
                    return;
                }
                if (phase == 3) {
                    command("spawn Hermes");
                    step = Stage.SURVIVAL;
                    return;
                }
                if (phase == 1) {
                    int[] forged = {0};
                    var proxy = server.createCommandSourceStack().withSource(net.minecraft.commands.CommandSource.NULL)
                            .withCallback((success, value) -> forged[0] = success ? value : 0);
                    server.getCommands().performPrefixedCommand(proxy, "olympus status");
                    check(forged[0] == 0, "Untrusted console proxy received admin access");
                    run("spawn Atlas", false, LevelBasedPermissionSet.GAMEMASTER);
                    run("spawn Unknown", false, LevelBasedPermissionSet.OWNER);
                    command("spawn Hermes");
                    command("stop");
                    run("spawn Atlas", false, LevelBasedPermissionSet.OWNER);
                    command("resume");
                    command("spawn Athena");
                    command("remove Athena");
                    addObserver(Vec3.atBottomCenterOf(server.overworld().getRespawnData().pos()).add(18, 0, 0));
                }
                command("spawn atlas");
                run("spawn Atlas", false, LevelBasedPermissionSet.OWNER);
                step = Stage.JOIN;
            }
            case JOIN -> {
                if (atlas == null) return;
                validate(atlas);
                check(list.getPlayerByName("AI.Atlas") == atlas, "Profile missing");
                if (phase == 2) {
                    verifyInventory(atlas);
                    check(Files.readString(Path.of("position")).equals(atlas.position().toString()), "Restart position");
                    command("home Atlas");
                    command("stop Atlas");
                    command("resume Atlas");
                    addObserver(Vec3.atBottomCenterOf(atlas.blockPosition().east(8)));
                    probe = new InteractionProbe(atlas);
                    step = Stage.INTERACT;
                    return;
                }
                check(list.getPlayerCount() == 2 && packets.added, "Unexpected join count or TAB entry");
                check(atlas.getInventory().isEmpty(), "Starting inventory");
                check(!atlas.getGameProfile().properties().containsKey("textures"), "Untrusted skin");
                run("spawn Atlas", false, LevelBasedPermissionSet.ADMIN);
                // Isolated fixture only. Use a non-empty slot and non-default vitals to detect resets.
                atlas.getInventory().setItem(4, new ItemStack(Items.OAK_LOG, 7));
                atlas.getFoodData().setFoodLevel(12);
                check(atlas.hurtServer(atlas.level(), atlas.damageSources().generic(), 4), "Damage rejected");
                saved = atlas.position();
                command("remove Atlas");
                check(packets.removed && list.getPlayer(ATLAS) == null, "Missing remove packet");
                command("spawn Atlas");
                step = Stage.REJOIN;
            }
            case REJOIN -> {
                if (atlas == null) return;
                verifyInventory(atlas);
                check(atlas.position().distanceToSqr(saved) < 0.0001, "Rejoin moved player");
                run("follow Atlas AI.Atlas", false, LevelBasedPermissionSet.ADMIN);
                run("follow Atlas Nobody", false, LevelBasedPermissionSet.ADMIN);
                startTick = ticks;
                step = Stage.READY;
            }
            case READY -> {
                if (ticks - startTick < 5) return;
                command("profile eco");
                command("profile maximum");
                run("profile fast", false, LevelBasedPermissionSet.ADMIN);
                command("profile auto");
                command("sethome Atlas");
                command("group home");
                command("cancel Atlas");
                run("cancel Atlas", false, LevelBasedPermissionSet.ADMIN);
                command("group mode manual");
                command("group priority balanced");
                initialDistance = atlas.distanceTo(observer);
                lastPosition = atlas.position();
                command("follow Atlas QA.Observer");
                startTick = ticks;
                step = Stage.STOP;
            }
            case STOP -> {
                check(atlas.position().distanceTo(lastPosition) < 0.35, "Non-walking displacement");
                lastPosition = atlas.position();
                if (ticks - startTick == 10) {
                    check(atlas.distanceTo(observer) < initialDistance - 0.8, "No walking progress");
                    command("stop Atlas");
                }
                if (ticks - startTick == 25) saved = atlas.position();
                if (ticks - startTick == 35) {
                    check(atlas.position().distanceTo(saved) < 0.05, "Stop did not cancel movement");
                    command("follow Atlas QA.Observer");
                    step = Stage.WALK;
                }
            }
            case WALK -> {
                check(atlas.position().distanceTo(lastPosition) < 0.35, "Non-walking displacement");
                lastPosition = atlas.position();
                check(ticks - startTick < 260, "Did not reach follow radius");
                if (atlas.distanceTo(observer) > 2.5) return;
                LOG.info("FOLLOW start={} end={} ticks={}", initialDistance, atlas.distanceTo(observer), ticks - startTick);
                command("stop");
                command("resume");
                observer.connection.onDisconnect(new DisconnectionDetails(Component.literal("Test complete")));
                for (String name : OTHERS) command("spawn " + name);
                step = Stage.SCALE;
            }
            case SCALE -> {
                if (list.getPlayerCount() < CREW_SIZE) return;
                check(list.getPlayerCount() == CREW_SIZE, "Expected the full roster");
                for (var player : list.getPlayers()) validate(player);
                for (String name : OTHERS) {
                    check(list.getPlayerByName("AI." + name).getInventory().isEmpty(), "Inventory leak");
                }
                command("stop");
                command("status");
                command("resume");
                startTick = ticks;
                step = Stage.BENCHMARK;
            }
            case BENCHMARK -> {
                check(list.getPlayerCount() == CREW_SIZE, "Roster changed during benchmark");
                if (ticks - startTick == 60) startNanos = System.nanoTime();
                if (ticks - startTick < 260) return;
                var samples = server.getTickTimesNanos().clone();
                Arrays.sort(samples);
                double elapsed = (System.nanoTime() - startNanos) / 1e9;
                LOG.info("BENCH agents={} ticks=200 seconds={} tps={} samples={} meanMs={} p95Ms={} maxMs={} heapMiB={}",
                        CREW_SIZE, elapsed, 200 / elapsed, samples.length, Arrays.stream(samples).average().orElseThrow() / 1e6,
                        samples[(int) Math.ceil(samples.length * 0.95) - 1] / 1e6, samples[samples.length - 1] / 1e6,
                        (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576);
                previous = list.getPlayerByName("AI.Ares");
                check(previous.hurtServer(previous.level(), previous.damageSources().genericKill(), 1000), "Fatal damage");
                check(previous.isDeadOrDying(), "Death reset in place");
                step = Stage.RESPAWN;
            }
            case RESPAWN -> {
                var ares = list.getPlayerByName("AI.Ares");
                if (ares == previous || ares == null) return;
                validate(ares);
                check(ares.getUUID().equals(previous.getUUID()), "Respawn identity changed");
                for (String name : OTHERS) command("remove " + name);
                verifyInventory(atlas);
                Files.writeString(Path.of("position"), atlas.position().toString());
                check(list.getPlayerCount() == 1, "Wrong count at shutdown");
                pass();
            }
            case INTERACT -> {
                if (!probe.tick(atlas, this::command)) return;
                LOG.info("INTERACTION avoided magma, broke oak log, collected drop");
                navigation = new NavigationProbe(atlas, observer);
                step = Stage.NAVIGATE;
            }
            case NAVIGATE -> {
                if (!navigation.tick(atlas, this::command)) return;
                observer.connection.onDisconnect(new DisconnectionDetails(Component.literal("Test complete")));
                step = Stage.DEFENSE;
            }
            case DEFENSE -> {
                if (!defense.tick(atlas, this::command)) return;
                step = Stage.REFLEX;
            }
            case REFLEX -> {
                if (!reflex.tick(atlas, this::command)) return;
                if (Boolean.getBoolean("olympus.test.distantRecovery")) command("mode Atlas civilization");
                step = Stage.RECOVERY;
            }
            case RECOVERY -> {
                if (!recovery.tick(atlas)) return;
                command("remove Atlas");
                check(list.getPlayerCount() == 0, "Removal after restart");
                command("spawn Hermes");
                step = Stage.SURVIVAL;
            }
            case EQUIPMENT -> {
                if (equipment.tick(server, this::command)) pass();
            }
            case REPAIR -> {
                if (repair.tick(server, this::command, text -> run(text, false, LevelBasedPermissionSet.ADMIN))) pass();
            }
            case HANDOFF -> {
                if (handoff.tick(server, this::command)) pass();
            }
            case WILDERNESS -> {
                // Optional reproduction of the three starting positions from a failed seed 1
                // trial. The ordinary wilderness benchmark uses unmodified random spawns.
                if (canopyStart) {
                    var players = server.getPlayerList();
                    if (players.getPlayerCount() != 3 || players.getPlayers().stream().anyMatch(p -> !p.onGround())) return;
                    check(server.overworld().getSeed() == 1, "Canopy reproduction requires wildernessSeed=1");
                    for (var worker : players.getPlayers()) {
                        check(worker.getInventory().isEmpty(), "Canopy reproduction requires an empty crew");
                        var position = switch (worker.getScoreboardName()) {
                            case "AI.Atlas" -> highCanopy ? new net.minecraft.world.phys.Vec3(157.5,80,170.5)
                                    : new net.minecraft.world.phys.Vec3(155.5,79,169.5);
                            case "AI.Athena" -> eastCanopy ? new net.minecraft.world.phys.Vec3(162.5,74,156.5)
                                    : new net.minecraft.world.phys.Vec3(160.5,73,169.5);
                            case "AI.Hermes" -> eastCanopy ? new net.minecraft.world.phys.Vec3(151.5,70,170.5)
                                    : new net.minecraft.world.phys.Vec3(162.5,70,166.5);
                            default -> throw new AssertionError("Unknown canopy worker");
                        };
                        worker.snapTo(position, 0, 0);
                        worker.connection.resetPosition();
                    }
                    canopyStart = false;
                    org.slf4j.LoggerFactory.getLogger("olympus-test").info("CANOPY_REPLAY start=seed1 fixed crew positions");
                    return;
                }
                if (wilderness.tick(server, this::command)) pass();
            }
            case WAYPOINT -> {
                if (atlas == null || !waypoint.tick(atlas, this::command)) return;
                command("remove Atlas");
                pass();
            }
            case INITIATIVE -> {
                if (atlas == null || !atlas.onGround()) return;
                if (!initiative.tick(atlas, this::command)) return;
                command("remove Atlas");
                pass();
            }
            case NATURAL -> {
                if (list.getPlayerCount() < 3) return;
                if (startTick == 0) {
                    startTick = ticks;
                    return;
                }
                if (ticks == startTick + 10) {
                    for (var player : list.getPlayers()) {
                        check(player.getInventory().isEmpty(), "Natural start awarded items");
                        command("gather " + player.getGameProfile().name().substring(3) + " 1");
                    }
                }
                if (ticks - startTick < 4800 && list.getPlayers().stream().noneMatch(player ->
                        player.getInventory().getNonEquipmentItems().stream().anyMatch(item ->
                                item.is(net.minecraft.tags.ItemTags.LOGS)))) return;
                if (++pickupSeen < 4) return;
                int harvested = 0;
                for (var player : list.getPlayers()) {
                    validate(player);
                    command("inspect " + player.getGameProfile().name().substring(3));
                    for (var item : player.getInventory().getNonEquipmentItems()) {
                        if (item.is(net.minecraft.tags.ItemTags.LOGS)) harvested += item.getCount();
                    }
                }
                LOG.info("NATURAL players=3 logs={}", harvested);
                check(harvested > 0, "No wood found in a normal generated world");
                pass();
            }
            case ARCHITECTURE -> {
                if (architecture.tick(server, this::command)) pass();
            }
            case LODGE -> {
                if (lodge.tick(server, this::command)) pass();
            }
            case GULLY -> {
                var p = list.getPlayerByName("AI.Hephaestus");
                if (p == null) return;
                if (ledge == null) {
                    if (!p.onGround()) return;
                    ledge = p.blockPosition();
                    var world = p.level();
                    // The opening and upper steps are out of sight from the bottom.
                    for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                        int height = x == 0 && z >= 0 ? Math.min(z, 4) : 4;
                        for (int y = 0; y < height; y++)
                            world.setBlockAndUpdate(ledge.offset(x, y, z), Blocks.DIRT.defaultBlockState());
                    }
                    server.tickRateManager().setTickRate(80);
                    command("mode Hephaestus civilization");
                    return;
                }
                if (ticks % 300 == 0) command("inspect Hephaestus");
                if (p.getBlockY() == ledge.getY() + 4 && p.onGround()) pass();
            }
            case SHORE -> {
                var p = list.getPlayerByName("AI.Athena");
                if (p == null) return;
                if (ledge == null) {
                    if (!p.onGround()) return;
                    ledge = p.blockPosition();
                    var world = p.level();
                    if (Boolean.getBoolean("olympus.test.stream")) {
                        for (int z = -7; z <= 7; z++) {
                            for (int x : new int[]{-1, 1}) for (int y = 0; y <= 2; y++)
                                world.setBlockAndUpdate(ledge.offset(x, y, z), Blocks.STONE.defaultBlockState());
                            world.setBlockAndUpdate(ledge.offset(0, -1, z), z <= 0
                                    ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState());
                        }
                    } else for (var pos : net.minecraft.core.BlockPos.betweenClosed(ledge.offset(-7, -3, -7), ledge.offset(7, -1, 7))) {
                        world.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
                    }
                    server.tickRateManager().setTickRate(80);
                    startTick = ticks;
                    return;
                }
                if ((ticks - startTick) % 60 == 0) command("inspect Athena");
                check(ticks - startTick < 600 && p.isAlive(), "No dry shore at " + p.position());
                if (p.isInWater() || !p.onGround() || p.getBlockY() != ledge.getY()) return;
                if (Math.abs(ledge.getX() - p.getBlockX()) > 7 || Math.abs(ledge.getZ() - p.getBlockZ()) > 7) pass();
            }
            case LEDGE -> {
                var p = list.getPlayerByName("AI.Hades");
                if (p == null || !p.onGround()) return;
                if (phase == 47) {
                    if (ledge == null) {
                        ledge = p.blockPosition().above(14);
                        p.level().setBlockAndUpdate(ledge.below(), Blocks.COBBLESTONE.defaultBlockState());
                        for (int i = 5; i <= 7; i++) p.level().setBlockAndUpdate(ledge.east(i).below(),
                                Blocks.STONE.defaultBlockState());
                        p.snapTo(Vec3.atBottomCenterOf(ledge));
                        p.connection.resetPosition();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                        p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 4));
                        server.tickRateManager().setTickRate(75);
                        startTick = ticks;
                        command("mode Hades civilization");
                    } else {
                        check(ticks - startTick < 400 && p.getY() == ledge.getY(), "Ravine crossing stalled at " + p.position());
                        if (p.getX() < ledge.getX() + 6.35) return;
                        check(p.getInventory().countItem(Items.COBBLESTONE) == 0, "Unpaid bridge");
                        for (int i = 0; i < 5; i++) check(p.level().getBlockState(ledge.east(i).below())
                                .is(Blocks.COBBLESTONE), "Missing bridge");
                        for (int i = 5; i <= 7; i++) check(p.level().getBlockState(ledge.east(i).below())
                                .is(Blocks.STONE), "Lost the far bank");
                        pass();
                    }
                    return;
                }
                if (phase == 45) {
                    if (ledge == null) {
                        ledge = p.blockPosition().above(14);
                        for (int i = 0; i < 6; i++) p.level().setBlockAndUpdate(ledge.east(i).below(),
                                Blocks.COBBLESTONE.defaultBlockState());
                        p.snapTo(Vec3.atBottomCenterOf(ledge));
                        p.connection.resetPosition();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                        command("mode Hades civilization");
                    } else if (p.getBlockX() >= ledge.getX() + 4) {
                        check(p.getY() == ledge.getY(), "Lost bridge footing");
                        for (int i = 0; i < 6; i++) check(p.level().getBlockState(ledge.east(i).below())
                                .is(Blocks.COBBLESTONE), "Dismantled bridge");
                        pass();
                    }
                    return;
                }
                if (phase == 42 || phase == 43) {
                    boolean low = phase == 43 && Boolean.getBoolean("olympus.test.lowSpan");
                    boolean water = low || phase == 43 && Boolean.getBoolean("olympus.test.waterSpan");
                    if (ledge == null) {
                        ledge = p.blockPosition().above(14);
                        p.level().setBlockAndUpdate(ledge.below(), Blocks.STONE.defaultBlockState());
                        if (water) {
                            if (low) for (var roof : BlockPos.betweenClosed(ledge.offset(-2, 2, -2), ledge.offset(2, 3, 2)))
                                p.level().setBlockAndUpdate(roof, Blocks.ANDESITE.defaultBlockState());
                            for (var base : net.minecraft.core.BlockPos.betweenClosed(ledge.offset(-3, -2, -3), ledge.offset(3, -2, 3))) {
                                p.level().setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
                                if (!base.above().equals(ledge.below()))
                                    p.level().setBlockAndUpdate(base.above(), Blocks.WATER.defaultBlockState());
                            }
                        }
                        if (phase == 42) p.level().setBlockAndUpdate(ledge.east().below(3), Blocks.STONE.defaultBlockState());
                        p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(ledge));
                        p.connection.resetPosition();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                        p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, water ? 2 : 1));
                        command("mode Hades civilization");
                    } else {
                        var goal = phase == 42 ? ledge.east().below() : water ? ledge.east().above() : ledge.east();
                        check(p.getY() >= (water ? ledge.getY() : goal.getY()) && !p.isInLiquid(), "Miner fell into a drop");
                        if (p.blockPosition().equals(goal) && p.getX() > goal.getX() + 0.3) {
                            check(p.level().getBlockState(goal.below()).is(Blocks.COBBLESTONE)
                                    && p.getInventory().countItem(Items.COBBLESTONE) == 0, "Step was not paid for");
                            check(p.level().getBlockState(ledge.below()).is(Blocks.STONE), "Lost original tread");
                            if (water) {
                                if (low) {
                                    for (var roof : BlockPos.betweenClosed(ledge.offset(-2, 2, -2), ledge.offset(2, 3, 2))) {
                                        boolean cut = roof.equals(ledge.above(2)) || roof.equals(ledge.east().above(2));
                                        check(p.level().getBlockState(roof).is(cut ? Blocks.AIR : Blocks.ANDESITE), "Unexpected roof cut");
                                    }
                                    check(p.getInventory().getNonEquipmentItems().stream().anyMatch(s ->
                                            s.is(Items.IRON_PICKAXE) && s.getDamageValue() == 2), "Wrong roof mining debit");
                                }
                                check(p.level().getBlockState(ledge).is(Blocks.COBBLESTONE), "Missing raised approach");
                                for (var pos : net.minecraft.core.BlockPos.betweenClosed(ledge.offset(-3, -1, -3), ledge.offset(3, -1, 3))) {
                                    if (!pos.equals(ledge.below())) check(p.level().getBlockState(pos).is(Blocks.WATER)
                                            && p.level().getFluidState(pos).isSource(), "Disturbed a water source");
                                }
                            }
                            pass();
                        }
                    }
                    return;
                }
                if (ledge == null) {
                    ledge = p.blockPosition();
                    p.level().setBlockAndUpdate(ledge.below(), Blocks.WATER.defaultBlockState());
                    p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(ledge).add(0.26, 0, 0));
                    p.connection.resetPosition();
                    p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                    command("mode Hades civilization");
                } else {
                    check(!p.isInWater() && p.getY() == ledge.getY(), "Fell off the dry ledge");
                    if (p.getX() > ledge.getX() + 1.25) pass();
                }
            }
            case TOOLS -> {
                var miner = list.getPlayerByName("AI.Hades");
                if (miner == null || !miner.onGround()) return;
                var inv = miner.getInventory();
                if (phase == 39) {
                    if (inv.isEmpty()) {
                        var iron = new ItemStack(Items.IRON_PICKAXE);
                        iron.setDamageValue(iron.getMaxDamage() - 64);
                        inv.setItem(0, iron);
                        inv.setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 3));
                        inv.setItem(2, new ItemStack(Items.STICK, 2));
                        inv.setItem(3, new ItemStack(Items.OAK_PLANKS, 4));
                        command("mode Hades civilization");
                    }
                    if (inv.countItem(Items.STONE_PICKAXE) == 1) {
                        check(inv.countItem(Items.IRON_PICKAXE) == 1 && inv.countItem(Items.COBBLED_DEEPSLATE) == 0
                                && inv.countItem(Items.STICK) == 0 && inv.countItem(Items.OAK_PLANKS) == 0
                                && inv.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.IRON_PICKAXE)
                                    && s.getMaxDamage() - s.getDamageValue() == 64), "Iron reserve spent");
                        pass();
                    }
                    return;
                }
                if (inv.isEmpty()) {
                    inv.setItem(0, new ItemStack(Items.CRAFTING_TABLE, 2));
                    inv.setItem(1, new ItemStack(Items.OAK_PLANKS, 3));
                    inv.setItem(2, new ItemStack(Items.STICK, 2));
                    miner.level().setBlockAndUpdate(miner.blockPosition().south(2), Blocks.STONE.defaultBlockState());
                    command("mode Hades civilization");
                    command("priority Hades tools");
                }
                if (inv.countItem(Items.WOODEN_PICKAXE) == 1 && inv.countItem(Items.CRAFTING_TABLE) == 2) {
                    for (var cell : BlockPos.betweenClosed(miner.blockPosition().offset(-4, -1, -4),
                            miner.blockPosition().offset(4, 2, 4))) {
                        check(!miner.level().getBlockState(cell).is(Blocks.CRAFTING_TABLE), "Table left in tool yard");
                    }
                    check(inv.countItem(Items.OAK_PLANKS) == 0
                            && inv.countItem(Items.STICK) == 0, "Unexpected extra tool supplies");
                    pass();
                }
            }
            case GARDEN -> {
                if (garden.tick(server, this::command, phase)) pass();
            }
            case PROVISIONS -> {
                if (provisions.tick(server, this::command, phase == 32)) pass();
            }
            case COLONY -> {
                if (colony.tick(server, this::command)) pass();
            }
            case REALSTART -> {
                if (realStart.tick(server, this::command)) pass();
            }
            case DOUSE -> {
                if (douse.tick(server, this::command)) pass();
            }
            case LAVAFACE -> {
                if (lavaFace.tick(server, this::command)) pass();
            }
            case MINING -> {
                if (mining.tick(server, this::command)) pass();
            }
            case PEERS -> {
                if (peers.tick(server, this::command)) pass();
            }
            case WORKS -> {
                var apollo = list.getPlayerByName("AI.Apollo");
                if (apollo != null && works.tick(apollo, this::command)) pass();
            }
            case ENDURANCE -> {
                if (endurance.tick(server, this::command)) pass();
            }
            case BASE -> {
                if (base.tick(server, this::command)) pass();
            }
            case SURVIVAL -> {
                var hermes = list.getPlayerByName("AI.Hermes");
                if (hermes == null || !hermes.onGround()) return;
                validate(hermes);
                if (!survival.tick(hermes, this::command)) return;
                command("inspect Hermes");
                command("remove Hermes");
                command("spawn Demeter");
                step = Stage.FARM;
            }
            case FARM -> {
                var demeter = list.getPlayerByName("AI.Demeter");
                if (demeter == null || !demeter.onGround()) return;
                if (!farm.tick(demeter, this::command)) return;
                command("remove Demeter");
                pass();
            }
        }
    }

    private void addObserver(Vec3 position) {
        var profile = new GameProfile(UUID.randomUUID(), "QA.Observer");
        var level = server.overworld();
        observer = EntityPlayerMPFake.respawnFake(server, level, profile, ClientInformation.createDefault());
        observer.snapTo(position, 0, 0);
        server.getPlayerList().placeNewPlayer(packets, observer, CommonListenerCookie.createInitial(profile, false));
    }

    private static void validate(ServerPlayer player) {
        check(player instanceof EntityPlayerMPFake && player.isAlive(), "Expected live Carpet player");
        check(player.gameMode() == GameType.SURVIVAL && !player.getAbilities().mayfly
                && !player.getAbilities().invulnerable && !player.getAbilities().instabuild, "Survival abilities");
        check(player.connection.hasClientLoaded(), "Loading protection still enabled");
    }

    private static void verifyInventory(ServerPlayer atlas) {
        var item = atlas.getInventory().getItem(4);
        check(item.is(Items.OAK_LOG) && item.getCount() == 7, "Lost inventory");
        check(atlas.getHealth() == 16 && atlas.getFoodData().getFoodLevel() == 12, "Lost health or food");
    }

    private void command(String input) {
        run(input, true, LevelBasedPermissionSet.ADMIN);
        // Action fixtures issue precise orders and must start from rest. The colony
        // probe deliberately uses the production join defaults with no overrides.
        if (phase < 280 && phase != 27 && phase != 255 && !(phase >= 225 && phase <= 229) && phase != 220 && phase != 274 && !(phase >= 245 && phase <= 247) && input.startsWith("spawn ")) {
            String alias = input.substring("spawn ".length());
            run("mode " + alias + " manual", true, LevelBasedPermissionSet.ADMIN);
            run("combat " + alias + " false", true, LevelBasedPermissionSet.ADMIN);
        }
    }

    private void run(String input, boolean expected, LevelBasedPermissionSet permissions) {
        int[] result = {0};
        var source = server.createCommandSourceStack().withPermission(permissions)
                .withCallback((success, value) -> result[0] = success ? value : 0);
        server.getCommands().performPrefixedCommand(source, "olympus " + input);
        check(result[0] == (expected ? 1 : 0), "Unexpected result for " + input + " at " + permissions);
    }

    private void pass() throws IOException {
        // The crew replaces whoever drops out, so a house gets finished in spite of it. Six builders were lost that way after a restart, and the scene was green.
        check(errors.names.isEmpty(), "Residents thrown off their work by an error: " + errors.names);
        Files.writeString(Path.of("passed-" + phase), "OK");
        LOG.info("SMOKE PASSED phase={} ticks={}", phase, ticks);
        finished = true;
        server.halt(false);
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    /**
     * One tick of an ordinary body. The jump impulse of a sprint is checked apart from the way over the ground, as in
     * {@link WaypointProbe}: 0.42 up and no more than 0.65 along. On every other tick the old bound applies.
     */
    static void stride(ServerPlayer body, net.minecraft.world.phys.Vec3 previous, String message) {
        var delta = body.position().subtract(previous);
        boolean launch = body.isSprinting() && !body.onGround() && Math.abs(delta.y - .42) < 1e-5 && delta.horizontalDistance() < .65;
        check(delta.length() < 0.55 || launch, message + " delta=" + delta + " sprint=" + body.isSprinting() + " ground=" + body.onGround());
    }

    private final class ObserverConnection extends FakeClientConnection {
        private boolean added;
        private boolean removed;

        ObserverConnection() {
            super(PacketFlow.SERVERBOUND);
        }

        @Override
        public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
            if (packet instanceof ClientboundPlayerInfoUpdatePacket update) {
                var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
                try {
                    var codec = ClientboundPlayerInfoUpdatePacket.STREAM_CODEC;
                    codec.encode(bytes, update);
                    var decoded = codec.decode(bytes);
                    added |= decoded.newEntries().stream().anyMatch(entry -> entry.profileId().equals(ATLAS)
                            && entry.listed() && entry.profile().name().equals("AI.Atlas")
                            && entry.gameMode() == GameType.SURVIVAL);
                } finally {
                    bytes.release();
                }
            } else if (packet instanceof ClientboundPlayerInfoRemovePacket remove) {
                removed |= remove.profileIds().contains(ATLAS);
            }
        }
    }
}
