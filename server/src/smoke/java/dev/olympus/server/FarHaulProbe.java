package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Collectors with an ordinary iron-age kit, each beside a lit portal of its own on the flat ground. Beyond it lies the
 * generated Nether of this seed, untouched, with its own monsters. {@code -PlabCase=quartz:64@0,netherrack:256+quartz:32@1}
 * is one collector per entry, up to ten: what to bring, and at which spot. Spots are 800 blocks apart, so each one opens on
 * another part of the Nether. {@code -PlabRepeat=2} sends everybody a second time. {@code -PlabCut=2000} drops every trip after so
 * many ticks in the Nether, as a restart does: the way back is no longer known, and the shipped way home has to manage.
 * Spot 9 is a staged cavern with somebody's hut of blackstone and glowstone beside the portal and wild blocks of both far off.
 */
public final class FarHaulProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 24_000);
    private static final int ROUNDS = Integer.getInteger("olympus.test.labRepeat", 1);
    private static final int CUT = Integer.getInteger("olympus.test.labCut", 0);
    private static final boolean MOBS = !"false".equals(System.getProperty("olympus.test.labMobs"));

    private static final int HUT = 300 + 800 * 9;

    private static final class Haul {
        final Agent agent;
        final Map<String, Integer> load = new LinkedHashMap<>();
        final BlockPos gate;
        final List<String> ends = new ArrayList<>();
        int away;
        float lowest = 20;
        boolean busy, cut;

        Haul(String name, String text) {
            agent = new Agent(name, name);
            int at = text.indexOf('@');
            for (var part : (at < 0 ? text : text.substring(0, at)).split("\\+"))
                load.put(part.substring(0, part.indexOf(':')), Integer.parseInt(part.substring(part.indexOf(':') + 1)));
            gate = new BlockPos(300 + 800 * (at < 0 ? 0 : Integer.parseInt(text.substring(at + 1))), SiteStage.FLOOR, 40);
        }
    }

    private final List<Haul> hauls = new ArrayList<>();
    private final List<Agent> crew;
    private final Map<BlockPos, net.minecraft.world.level.block.Block> hut = new LinkedHashMap<>();
    private Tasks tasks;
    private int age = -100;

    public FarHaulProbe() { this(System.getProperty("olympus.test.labCase", "quartz:64@0"), 0); }

    FarHaulProbe(String cases, int first) {
        for (var text : cases.split(",")) hauls.add(new Haul(Roster.SLOTS.get(first + hauls.size()), text));
        crew = hauls.stream().map(h -> h.agent).toList();
    }

    @Override public int limit() { return BUDGET + 600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        age++;
        if (age == -99) for (var agent : crew) command.accept("spawn " + agent.alias());
        if (age == -51 && !SiteStage.here(server, crew)) age--;
        if (age == -50) for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
        if (age == -30) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            tasks = StockProbe.tasks();
            var level = server.overworld();
            level.getGameRules().set(GameRules.SPAWN_MOBS, MOBS, server);
            for (var haul : hauls) {
                if (haul.gate.getX() == HUT && hut.isEmpty()) hut(server.getLevel(Level.NETHER));
                if (level.getBlockState(haul.gate.north(6)).isAir()) portal(level, haul.gate.north(6));
                var p = SiteStage.player(server, haul.agent);
                SiteStage.kit(p, Map.of("iron_pickaxe", 2, "iron_axe", 1, "bread", 24, "cobblestone", 48, "crafting_table", 1, "flint_and_steel", 1,
                        "iron_sword", 1, "oak_planks", 16));
                armor(p);
                SiteStage.put(p, haul.gate.east(2 * (hauls.indexOf(haul) % 3)));
            }
        }
        if (age < 0) return false;
        boolean open = false;
        for (var haul : hauls) {
            var p = SiteStage.player(server, haul.agent);
            if (p == null) continue;
            if (!haul.busy && haul.ends.size() < ROUNDS && p.isAlive() && age % 40 == 0) {
                haul.busy = true;
                tasks.start(haul.agent, p, UUID.randomUUID(), new QuartzTrip(tasks, haul.agent, p, haul.load), result -> {
                    haul.busy = false;
                    haul.ends.add(age + ":" + result.status() + ":" + result.detail());
                });
            }
            open |= haul.busy || haul.ends.size() < ROUNDS;
            haul.lowest = Math.min(haul.lowest, p.getHealth());
            if (p.level().dimension() == Level.NETHER) haul.away++;
            if (CUT > 0 && haul.away == CUT && haul.busy && !haul.cut) {
                haul.cut = true;
                Olympus.LOG.info("LAB_CUT age={} agent={} at={} pack={}", age, haul.agent.alias(), p.blockPosition().toShortString(), pack(p));
                tasks.cancel(haul.agent, p);
                haul.busy = true;
                tasks.start(haul.agent, p, UUID.randomUUID(), new NetherReturn(tasks).escape(), result -> {
                    haul.busy = false;
                    haul.ends.add(age + ":way home " + result.status() + ":" + result.detail());
                });
            }
            if (age % 400 == 0 && haul.busy) Olympus.LOG.info("LAB_HAUL age={} agent={} dim={} at={} have={} hp={} food={} doing=\"{}\"", age, haul.agent.alias(),
                    p.level().dimension().identifier().getPath(), p.blockPosition().toShortString(), pack(p), p.getHealth(),
                    p.getFoodData().getFoodLevel(), tasks.state(haul.agent));
        }
        if (open && age < BUDGET) return false;
        if (!hut.isEmpty()) {
            var nether = server.getLevel(Level.NETHER);
            Olympus.LOG.info("LAB_HUT cells={} standing={}", hut.size(), hut.entrySet().stream().filter(e -> nether.getBlockState(e.getKey()).is(e.getValue())).count());
        }
        for (var haul : hauls) {
            var p = SiteStage.player(server, haul.agent);
            Olympus.LOG.info("LAB_RESULT agent={} gate={} wanted={} ends={} home={} pack={} away={} lowest={} deaths={} quartzOre={}", haul.agent.alias(),
                    haul.gate.getX(), haul.load, haul.ends, p.level() == server.overworld(), pack(p), haul.away, haul.lowest,
                    p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS)), p.getStats().getValue(Stats.BLOCK_MINED, Blocks.NETHER_QUARTZ_ORE));
        }
        return true;
    }

    /** A closed cavern around the other end of the portal, before anybody has been there. */
    private void hut(ServerLevel nether) {
        var foot = new BlockPos(HUT / 8, 70, 4);
        for (var pos : BlockPos.betweenClosed(foot.offset(-14, -2, -16), foot.offset(50, 6, 24))) {
            boolean shell = pos.getY() < 70 || pos.getY() > 74 || pos.getX() == foot.getX() - 14 || pos.getX() == foot.getX() + 50
                    || pos.getZ() == foot.getZ() - 16 || pos.getZ() == foot.getZ() + 24;
            nether.setBlock(pos, (shell ? Blocks.NETHERRACK : Blocks.AIR).defaultBlockState(), 2);
        }
        portal(nether, foot);
        // Seven by seven, lamps in the corners of the walls and of the roof, the door toward the portal.
        var corner = foot.offset(3, 0, 6);
        for (int x = 0; x < 7; x++) for (int y = 0; y < 4; y++) for (int z = 0; z < 7; z++) {
            boolean edge = x == 0 || x == 6 || z == 0 || z == 6, post = (x == 0 || x == 6) && (z == 0 || z == 6);
            if (!edge && y < 3) continue;
            var pos = corner.offset(x, y, z);
            hut.put(pos, post && y == 1 || !edge && x % 2 == 1 && z % 2 == 1 ? Blocks.GLOWSTONE : Blocks.BLACKSTONE);
        }
        for (var e : hut.entrySet()) nether.setBlock(e.getKey(), e.getValue().defaultBlockState(), 2);
        for (int y = 0; y < 2; y++) {
            var pos = corner.offset(3, y, 0);
            hut.put(pos, Blocks.WARPED_DOOR);
            nether.setBlock(pos, Blocks.WARPED_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.HALF, y == 0
                    ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 2);
        }
        for (var pos : BlockPos.betweenClosed(foot.offset(38, 3, 0), foot.offset(41, 4, 3))) nether.setBlock(pos, Blocks.GLOWSTONE.defaultBlockState(), 2);
        for (var pos : BlockPos.betweenClosed(foot.offset(36, 0, 12), foot.offset(40, 2, 15))) nether.setBlock(pos, Blocks.BLACKSTONE.defaultBlockState(), 2);
    }

    static void armor(EntityPlayerMPFake p) {
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
    }

    private static String pack(EntityPlayerMPFake p) {
        var out = new ArrayList<String>();
        for (var material : NetherMaterial.values()) {
            int n = p.getInventory().countItem(material.drop);
            if (n > 0) out.add(material.id + "=" + n);
        }
        return String.join(",", out);
    }

    /** A standing, lit frame of the smallest size, as any crew builds. */
    static void portal(ServerLevel level, BlockPos foot) {
        level.getChunk(foot.getX() >> 4, foot.getZ() >> 4);
        for (int x = -1; x <= 2; x++) for (int y = -1; y <= 3; y++) {
            boolean edge = x == -1 || x == 2 || y == -1 || y == 3;
            level.setBlock(foot.offset(x, y, 0), (edge ? Blocks.OBSIDIAN : Blocks.AIR).defaultBlockState(), 2);
        }
        level.setBlockAndUpdate(foot, Blocks.FIRE.defaultBlockState());
        SiteStage.check(level.getBlockState(foot).is(Blocks.NETHER_PORTAL), "Failed to light the portal");
    }
}
