package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Eight builders on flat ground. Each has a crafting table and the wood for one pickaxe, sets the table down, makes the pickaxe and packs the table
 * again, as at the start of a house. {@code near} has them two blocks apart and {@code apart} twelve. At lodges of the 26th one to five tables a house
 * were gone after that, and whoever had lost one stood there for 120 ticks. Every table that changes hands goes into the log.
 * In {@code guest} every second one has boards for a table of its own and none in the pack, and begins when the one beside it has just set one down.
 * That one is packed again at once. At 17 lodges of the 26th 34 tries for a shovel ended at such a table that was gone.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class BenchPackProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "near,apart,guest").split(","));
    private static final List<String> NAMES = List.of("Iris", "Atlas", "Hermes", "Ares", "Hestia", "Apollo", "Athena", "Orion");
    private static final int ROUNDS = 5, BUDGET = 500, SOON = 130, LATER = 14;

    private static final class Seat {
        final Agent agent;
        Skill skill;
        Tasks.Completion end;
        int done, tables;
        boolean failed;

        Seat(String name) { agent = new Agent(name, name); }
    }

    private final List<Seat> seats = NAMES.stream().map(Seat::new).toList();
    private int ticks, age = -1, round;
    private int packs, lost, slow, longest, without;
    private final List<String> wrong = new ArrayList<>();

    @Override public int limit() { return CASES.size() * ROUNDS * (BUDGET + 20) + 400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks == 0 && age == -1) {
            age = 0;
            // Before they join. Whoever is free for two seconds joins a house of the town, and that crew calls again later and takes the ground for its yard.
            seats.forEach(seat -> command.accept("mode " + seat.agent.alias() + " manual"));
            seats.forEach(seat -> command.accept("spawn " + seat.agent.alias()));
        }
        if (seats.stream().anyMatch(seat -> player(server, seat) == null)) return false;
        if (++ticks < 60) return false;
        String test = CASES.get(round / ROUNDS);
        if (age == 0) stage(server, test);
        // On their feet first.
        if (++age < 20) return false;
        for (int i = 0; i < seats.size(); i++) if (!guest(test, i) || age >= 20 + LATER) work(server, seats.get(i), test);
        if (seats.stream().anyMatch(seat -> seat.done == 0) && age < BUDGET) return false;
        for (var seat : seats) {
            packs++;
            int own = count(player(server, seat), Items.CRAFTING_TABLE);
            if (own == 0) lost++;
            if (count(player(server, seat), Items.WOODEN_PICKAXE) == 0) without++;
            if (seat.done == 0 || seat.done > SOON) slow++;
            longest = Math.max(longest, seat.done == 0 ? BUDGET : seat.done);
            LOG.info("LAB_BENCH case={} round={} agent={} ticks={} tables={} pickaxes={} failed={} end=\"{}\"", test, round % ROUNDS, seat.agent.alias(), seat.done, own,
                    count(player(server, seat), Items.WOODEN_PICKAXE), seat.failed, seat.skill == null ? "-" : seat.skill.detail());
            StockProbe.tasks().cancel(seat.agent, player(server, seat));
        }
        age = 0;
        if (++round % ROUNDS != 0) return false;
        LOG.info("LAB_RESULT bench-pack case={} packs={} without_table={} without_pickaxe={} slow={} longest={}", test, packs, lost, without, slow, longest);
        if (lost > 0 || without > 0 || slow > 0) wrong.add(test + ": " + lost + " without a table, " + without + " without a pickaxe, " + slow + " over " + SOON + " ticks");
        packs = lost = slow = longest = without = 0;
        if (round < CASES.size() * ROUNDS) return false;
        if (!REPORT && !wrong.isEmpty()) throw new AssertionError("Bench pack: " + String.join("; ", wrong));
        return true;
    }

    private void work(MinecraftServer server, Seat seat, String test) {
        var p = player(server, seat);
        int tables = count(p, Items.CRAFTING_TABLE);
        if (tables != seat.tables) LOG.info("LAB_TABLE case={} age={} agent={} tables={} before={} at={} doing=\"{}\"", test, age, seat.agent.alias(), tables, seat.tables,
                p.blockPosition().toShortString(), seat.done > 0 || seat.skill == null ? "nothing" : seat.skill.detail());
        seat.tables = tables;
        if (seat.end != null && seat.done == 0) {
            seat.done = age;
            seat.failed = !seat.end.status().equals("succeeded");
        }
        if (seat.skill != null) return;
        seat.skill = Workshop.craft(StockProbe.tasks(), p, p.getDirection(), ToolWood.PICK, 1);
        StockProbe.tasks().start(seat.agent, p, UUID.randomUUID(), seat.skill, done -> seat.end = done);
    }

    private static boolean guest(String test, int i) { return test.equals("guest") && i % 2 == 1; }

    private void stage(MinecraftServer server, String test) {
        int apart = test.equals("near") ? 2 : test.equals("guest") ? 3 : 12;
        var level = server.overworld();
        // Nothing of the round before is left lying or standing here.
        for (var drop : level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(base(0, apart)).inflate(80))) drop.discard();
        for (int i = 0; i < seats.size(); i++) {
            var seat = seats.get(i);
            var p = player(server, seat);
            var at = base(i, apart);
            for (var cell : BlockPos.betweenClosed(at.offset(-6, 0, -6), at.offset(6, 2, 6)))
                if (level.getBlockState(cell).is(Blocks.CRAFTING_TABLE)) level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            p.getInventory().clearContent();
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            p.snapTo(Vec3.atBottomCenterOf(at));
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
            boolean guest = guest(test, i);
            if (!guest) p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
            p.getInventory().add(new ItemStack(Items.OAK_PLANKS, guest ? 7 : 3));
            p.getInventory().add(new ItemStack(Items.STICK, 2));
            seat.skill = null;
            seat.end = null;
            seat.done = 0;
            seat.tables = guest ? 0 : 1;
            seat.failed = false;
        }
    }

    /** Two rows of four. */
    private static BlockPos base(int i, int apart) { return new BlockPos(40 + i % 4 * apart, -51, 40 + i / 4 * apart); }

    private static int count(EntityPlayerMPFake p, Item item) { return p.getInventory().countItem(item); }

    private static EntityPlayerMPFake player(MinecraftServer server, Seat seat) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(seat.agent.id()); }
}
