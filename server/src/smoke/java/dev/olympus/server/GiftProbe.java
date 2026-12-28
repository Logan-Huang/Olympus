package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * One resident brings another three logs, in the places where that takes long on a building site. The scene builds the
 * ground and puts both on their marks, the shipped gift does the rest. {@code open} is level ground, {@code close} starts
 * side by side, {@code ledge} and {@code hollow} have the recipient a block higher and lower, {@code slope} rises a block with
 * every cell, {@code corridor} is one cell wide between walls, {@code corner} has a wall between the two and a crew of which
 * somebody has walked past its end, {@code crowd} a neighbour who waits beside the recipient, {@code drop} another log on the ground just out
 * of reach. {@code walk} goes on for four seconds before it stands still. {@code away} never stops, and round the {@code wall}
 * nobody knows a way: those gifts have to end soon and say why. {@code house} is the lodge of the 25th: the donor
 * stands in a long room, the recipient some steps behind its wall, the door is ten blocks along the same wall or in the one on the far
 * side, and somebody of the crew has walked out of it and round. {@code snow} is level ground with up to three layers on it, as
 * in the yard of a site in the taiga, where the two stand on cells with one layer or none.
 * In {@code pass} the third one goes to and fro right past the recipient all the time, as people do in the yard of a site with twenty-five
 * of them, half of the times at a run. An item on the ground belongs to whoever is there first when it can be picked up.
 * The donor of {@code open}, {@code close} and {@code ledge} has other work to go on with once it has thrown: {@code hands} are the ticks from its last
 * throw until it is free for that, and then it walks back to its mark. Both packs and what is counted as flying make up what there was at the start,
 * in each tick of such a gift.
 * {@code -PlabCase=house,corner} runs only those, and a case that is named twice has twice as many gifts.
 * {@code -PlabReport=true} only counts.
 */
public final class GiftProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int FEET = -51, REPEATS = 6, LOGS = 3, SOON = 160;
    /** For "wall" alone: two throws take about 90 ticks, and each has a walk before it to look round the corner. Set after a
     * run in which one of six gave up at 168 with "it fell back twice". */
    private static final int WALL = 240;
    /** Cases without a third one close by, in which the donor goes on by itself afterwards, and the ticks after a throw for which it may still stand there. */
    private static final java.util.Set<String> FREE = java.util.Set.of("open", "close", "ledge");
    private static final int HANDS = 5;
    private static final List<List<String>> CREWS = List.of(List.of("Atlas", "Hermes", "Athena"),
            List.of("Apollo", "Hephaestus", "Hades"), List.of("Demeter", "Artemis", "Ares"));
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "open,close,ledge,hollow,slope,corridor,corner,wall,crowd,drop,walk,away,house,snow,pass").split(","));

    private record Trip(String name, int turn) {}

    private static final class Lane {
        final List<String> crew;
        final BlockPos mark;
        Trip trip;
        CrewGift gift;
        Skill give, receive;
        /** Of the corner case. */
        Crew site;
        int settle, ticks, beside, thrown, freed, had;
        Skill.Outcome outcome;
        boolean west;
        Lane(List<String> crew, BlockPos mark) { this.crew = crew; this.mark = mark; }
    }

    private final List<Trip> trips = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final TreeMap<String, List<String>> ends = new TreeMap<>();
    private final TreeMap<String, int[]> sums = new TreeMap<>();
    private final List<String> wrong = new ArrayList<>();
    private boolean called;
    private int waited, next, over;

    @Override public int limit() { return 90_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            for (int turn = 0; turn < REPEATS; turn++) for (var name : CASES) trips.add(new Trip(name, turn));
            for (var crew : CREWS) for (var alias : crew) command.accept("spawn " + alias);
            return false;
        }
        if (lanes.isEmpty()) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (list.getPlayerCount() < 9 || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            for (int i = 0; i < CREWS.size(); i++) {
                for (var alias : CREWS.get(i)) {
                    command.accept("mode " + alias + " manual");
                    command.accept("combat " + alias + " false");
                }
                lanes.add(new Lane(CREWS.get(i), new BlockPos(-60 + 60 * i, FEET, -40)));
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) step(server, lane);
        if (over < trips.size()) return false;
        ends.forEach((name, seen) -> {
            var sum = sums.get(name);
            LOG.info("LAB_RESULT scene=gift case={} delivered={}/{} meanTicks={} meanStandingBeside={} meanHands={} {}", name, sum[0], seen.size(),
                    sum[1] / seen.size(), sum[2] / seen.size(), sum[3] / Math.max(1, sum[4]), seen);
        });
        LOG.info("LAB_RESULT scene=gift wrong={} {}", wrong.size(), wrong);
        TwinStage.check(REPORT || wrong.isEmpty(), "Gifts ended the wrong way: " + wrong);
        return true;
    }

    private static EntityPlayerMPFake body(MinecraftServer server, String alias) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + alias);
        TwinStage.check(p != null, alias + " has left");
        return p;
    }

    private void step(MinecraftServer server, Lane lane) {
        var donor = body(server, lane.crew.get(0));
        if (lane.trip == null) {
            if (next == trips.size()) return;
            lane.trip = trips.get(next++);
            lane.settle = -1;
        }
        // Of two who reach an item in the same tick the one who joined first gets it. In "pass" that is not the recipient.
        boolean pass = lane.trip.name.equals("pass");
        var recipient = body(server, lane.crew.get(pass ? 2 : 1));
        var third = body(server, lane.crew.get(pass ? 1 : 2));
        if (lane.settle < 0) {
            stage(donor.level(), lane, donor, recipient, third);
            lane.settle = 10;
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        if (lane.trip.name.equals("corner") || lane.trip.name.equals("house")) {
            if (lane.site == null) lane.site = new Crew(server, lane);
            if (!lane.site.look(donor, recipient, third) && lane.gift == null) return;
        }
        if (pass) traffic(third, lane);
        if (lane.gift == null) {
            lane.gift = new CrewGift(donor, recipient, "oak_log", LOGS, false);
            var site = lane.site;
            lane.give = site == null ? lane.gift.give() : lane.gift.give(to -> {
                var way = site.build.before(donor, to);
                LOG.info("LAB_WAY case={} from={} to={} known={}", lane.trip.name, donor.blockPosition().subtract(lane.mark).toShortString(),
                        to.subtract(lane.mark).toShortString(), way != null);
                return way;
            }, false);
            lane.receive = lane.gift.receive();
            lane.ticks = lane.beside = lane.thrown = lane.freed = 0;
            lane.outcome = Skill.Outcome.RUNNING;
            lane.had = Procure.stock(donor, "oak_log") + Procure.stock(recipient, "oak_log");
        }
        lane.ticks++;
        int held = Procure.stock(donor, "oak_log");
        // Whoever walks on has other things to do first. Its job for the gift waits.
        boolean walks = lane.trip.name.equals("away") || lane.trip.name.equals("walk") && lane.ticks <= 80;
        if (walks) stroll(recipient, lane);
        else lane.receive.tick(recipient);
        if (lane.outcome == Skill.Outcome.RUNNING) {
            lane.outcome = lane.give.tick(donor);
            if (lane.outcome != Skill.Outcome.RUNNING) {
                lane.freed = lane.ticks;
                lane.give.stop(donor);
            }
        } else if (lane.outcome == Skill.Outcome.SUCCESS && FREE.contains(lane.trip.name)) back(donor, lane);
        if (Procure.stock(donor, "oak_log") < held) lane.thrown = lane.ticks;
        // Twice in the count and somebody waits for what is not there, not at all and somebody makes it again.
        int counted = Procure.stock(donor, "oak_log") + Procure.stock(recipient, "oak_log") + lane.gift.flying();
        if (FREE.contains(lane.trip.name) && lane.gift.result() == null && counted != lane.had && wrong.size() < 40)
            wrong.add(lane.trip.name + "#" + lane.trip.turn + " counted " + counted + " of " + lane.had + " at " + lane.ticks);
        var gap = recipient.position().subtract(donor.position());
        if (lane.thrown == 0 && gap.horizontalDistance() <= 2.4 && donor.getDeltaMovement().horizontalDistance() < 0.02) lane.beside++;
        if ((lane.outcome == Skill.Outcome.RUNNING || lane.gift.result() == null) && lane.ticks < 1_000) return;
        boolean done = Boolean.TRUE.equals(lane.gift.result());
        int hands = lane.thrown == 0 ? -1 : lane.freed - lane.thrown;
        String name = lane.trip.name, why = done ? "" : " " + lane.give.detail().replaceFirst("^.* · ", "");
        ends.computeIfAbsent(name, n -> new ArrayList<>()).add((done ? "delivered@" : "failed@") + lane.ticks + " thrown@" + lane.thrown
                + " hands=" + hands + " beside=" + lane.beside + why);
        var sum = sums.computeIfAbsent(name, n -> new int[5]);
        if (done) sum[0]++;
        sum[1] += lane.ticks;
        sum[2] += lane.beside;
        if (hands >= 0) {
            sum[3] += hands;
            sum[4]++;
        }
        // A gift to somebody who never stops may arrive or not. It must not take long.
        if (name.equals("away") || name.equals("wall") ? !done && lane.ticks > (name.equals("wall") ? WALL : SOON) : name.equals("pass") ? !done : !done || lane.beside > 60) wrong.add(name + "#" + lane.trip.turn + (done ? " slow" : why));
        if (FREE.contains(name) && hands > HANDS) wrong.add(name + "#" + lane.trip.turn + " stood there for " + hands + " after the throw");
        if (lane.outcome == Skill.Outcome.RUNNING) lane.give.stop(donor);
        lane.receive.stop(recipient);
        lane.trip = null;
        lane.gift = null;
        lane.site = null;
        over++;
    }

    /**
     * A crew with a site at the wall. The third of them walks past the end of the wall and looks around as every member of a
     * crew does in each tick. The way round it then comes from what they have seen, as on any site.
     */
    private static final class Crew {
        private final SchematicBuild build;
        private final Navigator path = new Navigator();
        private final List<BlockPos> stroll;
        private int next, ticks;

        Crew(MinecraftServer server, Lane lane) {
            var recipes = SchematicRecipes.capture(server);
            var floor = new HashMap<BlockPos, String>();
            boolean house = lane.trip.name.equals("house");
            int width = house ? 13 : 5, length = house ? 6 : 5;
            for (int x = 0; x < width; x++) for (int z = 0; z < length; z++) floor.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            build = new SchematicBuild(SiteStage.plan(server, new SchematicProbe.Spec("gift-yard", width, 1, length, floor)), house ? lane.mark.offset(-2, -1, -4) : lane.mark.offset(-2, 0, 10), lane.crew.stream().map(a -> new Agent(a, a)).toList(),
                    StockProbe.tasks(), new SchematicArchive(Path.of("gift-yard.json")), recipes, null);
            stroll = house && lane.trip.turn % 2 == 0 ? List.of(lane.mark.offset(10, 0, 0), lane.mark.offset(10, 0, 4), lane.mark.offset(5, 0, 6))
                    : house ? List.of(lane.mark.offset(10, 0, -3), lane.mark.offset(10, 0, -7), lane.mark.offset(14, 0, -7), lane.mark.offset(14, 0, 4), lane.mark.offset(5, 0, 6))
                    : List.of(lane.mark.offset(4, 0, 6), lane.mark.offset(4, 0, 9), lane.mark.offset(6, 0, 10));
        }

        /** @return whether the one who walks past has come to the end */
        boolean look(EntityPlayerMPFake... crew) {
            for (var p : crew) pump(build, p);
            var walker = crew[2];
            if (next == stroll.size()) return true;
            TwinStage.check(++ticks < 800, "Nobody got past the wall");
            var result = path.leg(walker, Vec3.atBottomCenterOf(stroll.get(next)), false);
            if (result == Navigator.Result.ARRIVED && ++next == stroll.size()) path.stop(walker);
            return false;
        }

        private static void pump(SchematicBuild build, EntityPlayerMPFake p) {
            try {
                var pump = SchematicBuild.class.getDeclaredMethod("pump", EntityPlayerMPFake.class);
                pump.setAccessible(true);
                pump.invoke(build, p);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }
    }

    /** Across the lane and back, one block in front of the recipient or behind them. */
    private static void traffic(EntityPlayerMPFake p, Lane lane) {
        double from = p.getX() - lane.mark.getX() - 0.5;
        if (from >= 7) lane.west = true;
        else if (from <= -7) lane.west = false;
        Survival.inputs(p).setSprinting(lane.trip.turn % 2 == 1).look(lane.west ? 90 : -90, 0).setStrafing(0).setForward(1);
    }

    /** Whoever has given its logs away goes back to where it came from. */
    private static void back(EntityPlayerMPFake p, Lane lane) {
        boolean there = p.getZ() < lane.mark.getZ() + 0.5;
        Survival.inputs(p).setSprinting(!there).look(180, 0).setStrafing(0).setForward(there ? 0 : 1);
    }

    /** Along the lane and back, at a walk. */
    private static void stroll(EntityPlayerMPFake p, Lane lane) {
        boolean back = lane.ticks / 60 % 2 == 1;
        Survival.inputs(p).setSprinting(false).look(back ? 180 : 0, 0).setStrafing(0).setForward(1);
    }

    /** Test staging only: fresh ground for this case, everybody on a mark with the logs of the case. */
    private static void stage(ServerLevel level, Lane lane, EntityPlayerMPFake donor, EntityPlayerMPFake recipient, EntityPlayerMPFake third) {
        String name = lane.trip.name;
        int turn = lane.trip.turn;
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(lane.mark).inflate(40, 12, 40))) item.discard();
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 24; z++) {
            int top = switch (name) {
                case "ledge" -> z >= 8 && Math.abs(x) <= 1 && z <= 10 ? 1 : 0;
                case "hollow" -> z >= 7 && z <= 9 && Math.abs(x) <= 1 ? -1 : 0;
                case "slope" -> Math.clamp(z - 2, 0, 9);
                default -> 0;
            };
            boolean wall = name.equals("corridor") && Math.abs(x) == 1 && z >= 2 && z <= 12
                    || (name.equals("corner") || name.equals("wall")) && z == 7 && x >= -2 && x <= 1
                    || name.equals("house") && x >= -3 && z >= -5 && z <= 2 && (x == -3 || x == 12 || z == 2 || z == -5) && !(x == 10 && z == (turn % 2 == 0 ? 2 : -5));
            for (int y = -1; y <= 12; y++) {
                var state = y < top ? Blocks.DIRT : wall && y < top + 3 ? Blocks.OAK_PLANKS : Blocks.AIR;
                level.setBlock(lane.mark.offset(x, y, z), state.defaultBlockState(), 2);
            }
            int layers = name.equals("snow") ? Math.floorMod(3 * x + 5 * z + turn, 4) : 0;
            if (x == 0 && (z == 0 || z == 8)) layers = Math.min(1, layers);
            if (layers > 0) level.setBlock(lane.mark.offset(x, 0, z), Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers), 2);
        }
        put(donor, lane, 0, 0, name.equals("close") ? 7 : 0, 0);
        // Not always the middle of the cell: residents stop somewhere on it.
        double off = 0.06 * (turn - 2.5);
        boolean house = name.equals("house");
        put(recipient, lane, off, name.equals("ledge") ? 1 : name.equals("hollow") ? -1 : name.equals("slope") ? 6 : 0, house ? 7 : 8, off / 2);
        boolean crowd = name.equals("crowd");
        boolean corner = name.equals("corner");
        boolean pass = name.equals("pass");
        put(third, lane, pass ? turn - 6 : crowd ? turn % 2 == 0 ? 1 : -1 : corner ? 4 : house ? 2 : 11, 0, pass ? turn % 3 == 1 ? 9 : 7 : crowd ? 8 + turn % 3 : corner ? 2 : house ? -3 : -11, 0);
        donor.getInventory().add(new ItemStack(Items.OAK_LOG, turn % 2 == 0 ? LOGS : 8));
        if (name.equals("drop")) {
            // Its pick-up delay never ends, like a log that a full pack leaves behind.
            var log = new ItemEntity(level, recipient.getX() + 1.6, recipient.getY(), recipient.getZ(), new ItemStack(Items.OAK_LOG));
            log.setNeverPickUp();
            log.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(log);
        }
    }

    private static void put(EntityPlayerMPFake p, Lane lane, double x, int y, int z, double dz) {
        var start = Vec3.atBottomCenterOf(lane.mark.offset(0, y, z)).add(x, 0, dz);
        p.getInventory().clearContent();
        Survival.inputs(p).stopMovement();
        p.snapTo(start, 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setHealth(20);
        p.getFoodData().setFoodLevel(20);
    }
}
