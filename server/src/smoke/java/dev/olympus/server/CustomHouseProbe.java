package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

/** Disposable phase 90. The large variant tracks each refill in the total inventory debit. */
public final class CustomHouseProbe {
    private static final boolean MILL="mill".equals(System.getProperty("olympus.test.customHands"));
    private static final boolean HANDS=MILL || Boolean.getBoolean("olympus.test.customHands");
    private static final boolean SOLO=Boolean.getBoolean("olympus.test.customSolo");
    private static final Agent EXTRA=new Agent("Ares","Ares");
    private static final List<Agent> CREW = List.of(new Agent("Atlas", "Atlas"),
            new Agent("Hermes", "Hermes"), new Agent("Athena", "Athena"),EXTRA).subList(0,SOLO?1:HANDS?4:3);
    private boolean helped;
    private final SupplyProbe supplies=Boolean.getBoolean("olympus.test.supplyRequests")?new SupplyProbe():null;
    private static final BlockPos ORIGIN = new BlockPos(0, -60, 0);
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private int joined, ticks;
    private AgentManager manager;
    private Tasks tasks;
    private CustomHouse design;
    private boolean launched;
    private final boolean hall=Boolean.getBoolean("olympus.test.customHall");
    private final int width=hall?19:8, depth=hall?34:7;
    private final String wood=hall?"spruce":"oak";
    private final BlockPos center=ORIGIN.offset((width-1)/2,0,(depth-1)/2);
    private final java.util.Map<String,Integer> supplied=new java.util.HashMap<>();

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var world = server.overworld();
        var list = server.getPlayerList();
        if (joined < CREW.size()) {
            if (list.getPlayerCount() != joined) return false;
            world.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            var pos = ORIGIN.offset(2 + 2 * joined, 0, -3);
            world.setRespawnData(LevelData.RespawnData.of(world.dimension(), pos, 0, 0));
            command.accept("spawn " + CREW.get(joined++).alias());
            return false;
        }
        if (list.getPlayerCount() != CREW.size() || ticks == 0 && list.getPlayers().stream().anyMatch(p -> !p.onGround()))
            return false;
        if (supplies!=null) return supplies.tick(server,command,CREW);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(hall ? 320.0f : 100.0f);
            try {
                var field = Olympus.class.getDeclaredField("manager");
                field.setAccessible(true);
                manager = (AgentManager)field.get(null);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
            tasks = StockProbe.tasks();
            design = CustomHouse.create("hearth",width,depth,wood,null,null);
            check(design.origin(center).equals(ORIGIN), "Unexpected preview center");
            for (var agent : CREW) {
                command.accept("mode " + agent.alias() + " manual");
                var bag = list.getPlayer(agent.id()).getInventory();
                bag.clearContent();
                for (var line : design.cost().entrySet()) {
                    var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(line.getKey()));
                    int initial=hall?Math.min(64,line.getValue()):line.getValue();
                    if (MILL && agent.equals(EXTRA)) initial=line.getKey().equals(wood+"_log") ? 1 : 0;
                    int remaining = initial;
                    supplied.merge(line.getKey(),initial,Integer::sum);
                    while (remaining > 0) {
                        var stack = new ItemStack(item, Math.min(remaining, new ItemStack(item).getMaxStackSize()));
                        remaining -= stack.getCount();
                        check(bag.add(stack), "Cannot carry " + line);
                    }
                    check(bag.countItem(item) == initial, "Kit short " + line);
                }
            }
            LOG.info("CUSTOM_KIT orders={} costs={}", design.cells().size(), design.cost());
            manager.house("hearth",width,depth,wood,0);
            return false;
        }
        if (hall && ticks%10==0) {
            for (var agent:CREW) {
                var bag=list.getPlayer(agent.id()).getInventory();
                for (var line:design.cost().entrySet()) {
                    if (line.getValue()<=64) continue;
                    var item=BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(line.getKey()));
                    if (bag.countItem(item)>=16) continue;
                    check(bag.add(new ItemStack(item,48)),"No space for test supply "+line);
                    supplied.merge(line.getKey(),48,Integer::sum);
                }
            }
        }
        String status = manager.projectStatus();
        if (!launched) {
            check(ticks < 400, "No preview " + status);
            if (!status.contains("preview ready")) return false;
            if (SOLO) manager.launchCustom(new CrewOrder<>(CREW,java.util.Map.of(),java.util.Set.of()),center);
            else if (HANDS) command.accept("hallcrew Atlas+Hermes+Athena near "
                    +center.getX()+" "+center.getY()+" "+center.getZ());
            else LOG.info("CUSTOM_START {}", manager.buildNear(CREW.get(0), CREW.get(1), CREW.get(2), null, center));
            launched = true;
            if (HANDS) command.accept("mode Ares civilization");
            return false;
        }
        if (HANDS && !helped && !tasks.busy(EXTRA)) {
            var bag=list.getPlayer(EXTRA.id()).getInventory();
            if (MILL ? bag.countItem(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(wood+"_log")))==0
                    && list.getPlayer(EXTRA.id()).getStats().getValue(net.minecraft.stats.Stats.ITEM_USED,
                    BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(wood+"_planks")))>0
                    : design.cost().entrySet().stream().anyMatch(line -> bag.countItem(
                    BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(line.getKey()))) < line.getValue())) {
                helped=true;
                command.accept("mode Ares manual");
                LOG.info("CUSTOM_EXTRA Ares contributed tick={}",ticks);
            }
        }
        if (ticks % 100 == 0 || status.contains("stopped"))
            LOG.info("CUSTOM_PROGRESS tick={} status={} workers={}", ticks, status, list.getPlayers().stream()
                    .map(p -> p.getScoreboardName() + " " + p.position() + " " + tasks.state(CREW.stream()
                            .filter(agent -> agent.id().equals(p.getUUID())).findFirst().orElseThrow())).toList());
        check(!status.contains("stopped") && !status.contains("halted"), "Custom project stalled " + status);
        if (!status.contains("built")) return false;
        check(!HANDS || helped,"Fourth worker never paid for a block");
        if (HANDS) {
            var b=design.cells().getFirst();
            var material=tasks.claims().halls().repairItem(ORIGIN.offset(b.x(),b.y(),b.z()));
            if (material==null && ticks<8000) return false;
            check(b.item().equals(material),"Missing exact repair record");
        }
        if (MILL) {
            int boards = list.getPlayer(EXTRA.id()).getStats().getValue(net.minecraft.stats.Stats.ITEM_CRAFTED,
                    BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(wood + "_planks")));
            check(boards == 4, "Expected an exact four-board batch");
            supplied.merge(wood + "_log", -1, Integer::sum);
            supplied.merge(wood + "_planks", boards, Integer::sum);
        }
        for (var c : design.cells()) {
            var pos = ORIGIN.offset(c.x(), c.y(), c.z());
            var actual = world.getBlockState(pos);
            String id = BuiltInRegistries.BLOCK.getKey(actual.getBlock()).getPath();
            check(c.item().equals(id), "Expected " + c.state() + " at " + pos + ", found " + actual);
            int bracket = c.state().indexOf('[');
            if (bracket >= 0) {
                for (String setting : c.state().substring(bracket + 1, c.state().length() - 1).split(",")) {
                    String[] pair = setting.split("=");
                    var property = actual.getBlock().getStateDefinition().getProperty(pair[0]);
                    check(property != null && actual.getValue(property).toString().equals(pair[1]),
                            "Expected " + c.state() + " at " + pos + ", found " + actual);
                }
            }
            if (c.role().equals("door")) {
                var upper = world.getBlockState(pos.above());
                check(upper.is(actual.getBlock()) && upper.getValue(net.minecraft.world.level.block.DoorBlock.HALF)
                        == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER, "Missing door top");
            }
            if (c.item().equals("white_bed")) {
                var head=world.getBlockState(pos.relative(actual.getValue(net.minecraft.world.level.block.BedBlock.FACING)));
                check(head.is(actual.getBlock()) && head.getValue(net.minecraft.world.level.block.BedBlock.PART)
                        == net.minecraft.world.level.block.state.properties.BedPart.HEAD, "Missing bed head at "+pos);
            }
        }
        for (var line : design.cost().entrySet()) {
            var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(line.getKey()));
            int left = list.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item)).sum();
            check(left == supplied.get(line.getKey()) - line.getValue(), "Wrong total debit " + line + " left " + left);
        }
        LOG.info("CUSTOM_HOUSE width={} depth={} paid={} furniture={} ticks={}",
                width,depth,design.cells().size(), design.furniture(), ticks);
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
