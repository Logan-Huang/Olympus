package dev.olympus.server;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Disposable phases 93 to 96. A schematic file is written into this test world's blueprint folder,
 * previewed through the owner's path and built by the crew in survival.
 * 93: a supplied mixed house with impossible blocks that must be reported and skipped.
 * 94: a small oak hut from empty inventories beside fixture trees.
 * 95: a large Studio-style hall, supplied in refills, for throughput.
 * 96: the mixed house across a restart (boot "save" stops part way, boot "resume" finishes).
 */
public final class SchematicProbe {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int PHASE = Integer.getInteger("olympus.test.phase", 0);
    private static final String BOOT = System.getProperty("olympus.test.schematicBoot", "");
    private static final int CREW_SIZE = Math.clamp(Integer.getInteger("olympus.test.schematicCrew", 3), 1, 5);
    private static final int BUDGET = Integer.getInteger("olympus.test.schematicTicks", 0);
    private static final BlockPos ORIGIN = new BlockPos(0, -60, 0);
    private static final List<Agent> ALL = List.of(new Agent("Atlas", "Atlas"), new Agent("Hermes", "Hermes"),
            new Agent("Athena", "Athena"), new Agent("Ares", "Ares"), new Agent("Apollo", "Apollo"));
    private static final List<String> SCAFFOLD = List.of("dirt");

    private final List<Agent> crew = ALL.subList(0, CREW_SIZE);
    private final Map<String, Integer> supplied = new HashMap<>();
    private int joined, ticks, started;
    private AgentManager manager;
    private BlueprintLibrary library;
    private Spec spec;
    private SchematicPlan plan;
    private SchematicBuild build;
    private boolean launched;
    private int lastVerified = -1, lastChange;

    /** Scenario tick limit for ServerScenario. */
    public static int limit() { return PHASE == 95 ? 400_000 : 160_000; }

    record Spec(String name, int w, int h, int l, Map<BlockPos, String> blocks) {}

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var world = server.overworld();
        var list = server.getPlayerList();
        if (joined < crew.size()) {
            if (list.getPlayerCount() != joined) return false;
            world.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            var pos = ORIGIN.offset(1 + 2 * joined, 0, -4);
            world.setRespawnData(LevelData.RespawnData.of(world.dimension(), pos, 0, 0));
            command.accept("spawn " + crew.get(joined++).alias());
            return false;
        }
        if (list.getPlayerCount() != crew.size() || ticks == 0 && list.getPlayers().stream().anyMatch(p -> !p.onGround()))
            return false;
        if (++ticks == 1) return setup(server, world, command);
        if (plan == null) {
            check(ticks < 1200, "No schematic preview: " + manager.projectStatus());
            if (!manager.projectStatus().contains("preview ready")) return false;
            plan = library.schematic();
            check(plan != null, "Preview did not load a general schematic: " + manager.projectStatus());
            report();
            kit(list);
            var center = ORIGIN.offset((plan.width() - 1) / 2, 0, (plan.length() - 1) / 2);
            String names = String.join("+", crew.stream().map(Agent::alias).toList());
            LOG.info("SCHEMATIC_START {}", manager.hallCrew(names, center));
            build = manager.schematicBuild();
            check(build != null && build.origin.equals(ORIGIN), "Unexpected schematic origin");
            started = server.getTickCount();
            launched = true;
            return false;
        }
        if (PHASE == 95 && ticks % 10 == 0) refill(list);
        String status = build.status();
        if (ticks % 200 == 0 || status.contains("stopped"))
            LOG.info("SCHEMATIC_PROGRESS tick={} status={} clicks={} workers={}", ticks, status, build.clicks(),
                    list.getPlayers().stream().map(p -> p.getScoreboardName() + " " + p.blockPosition().toShortString()
                            + " " + StockProbe.tasks().state(crew.stream().filter(a -> a.id().equals(p.getUUID()))
                            .findFirst().orElseThrow())).toList());
        if (build.verified() != lastVerified) { lastVerified = build.verified(); lastChange = ticks; }
        if (ticks - lastChange > 8000) {
            dump(world, list);
            if (PHASE == 95) throughput(world, "stalled");
            throw new AssertionError("No verified placement for 8000 ticks: " + status);
        }
        check(!status.contains("stopped"), "Schematic build stopped: " + status);
        if (PHASE == 96 && BOOT.equals("save") && build.verified() * 5 >= build.total() * 2) {
            LOG.info("SCHEMATIC_SAVE verified={} total={} clicks={} ticks={}", build.verified(), build.total(),
                    build.clicks(), build.ticks());
            return true;
        }
        if (PHASE == 95 && BUDGET > 0 && build.ticks() >= BUDGET) {
            throughput(world, "budget");
            return true;
        }
        if (!status.contains("built")) return false;
        verify(world, list);
        if (PHASE == 95) throughput(world, "built");
        return true;
    }

    private boolean setup(MinecraftServer server, ServerLevel world, Consumer<String> command) {
        server.tickRateManager().setTickRate(PHASE == 95 ? 400.0f : 200.0f);
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            manager = (AgentManager) field.get(null);
            var books = AgentManager.class.getDeclaredField("library");
            books.setAccessible(true);
            library = (BlueprintLibrary) books.get(manager);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        spec = switch (PHASE) {
            case 94 -> hut();
            case 95 -> hall();
            default -> mixed(PHASE == 93);
        };
        var folder = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints");
        try {
            write(folder.resolve(spec.name() + ".schem"), spec);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        if (PHASE == 94) for (int i = 0; i < 8; i++) tree(world, ORIGIN.offset(-6 + (i % 4) * 5, 0, -12 - (i / 4) * 5), 5);
        for (var agent : crew) {
            command.accept("mode " + agent.alias() + " manual");
            // The restart boot keeps what the saved players carried.
            if (!BOOT.equals("resume")) server.getPlayerList().getPlayer(agent.id()).getInventory().clearContent();
        }
        LOG.info("SCHEMATIC_FIXTURE phase={} name={} size={}x{}x{} blocks={} boot={}", PHASE, spec.name(), spec.w(),
                spec.h(), spec.l(), spec.blocks().size(), BOOT);
        LOG.info("SCHEMATIC_PREVIEW {}", manager.preview(spec.name() + ".schem"));
        return false;
    }

    private void report() {
        var r = plan.report;
        LOG.info("SCHEMATIC_REPORT blocks={} targets={} buildable={} supplied={} unsupported={} impossible={} temporary={} effort={} skipped={} notes={} top={}",
                r.blocks(), r.targets(), r.buildable(), r.supplied(), r.unsupported(), r.impossible(), r.temporary(),
                r.effortTicks(), r.skipped(), r.notes(), r.materials().stream().limit(12).toList());
        if (PHASE == 93) {
            check(r.impossible() == 3, "Expected three impossible blocks, got " + r.impossible());
            var skipped = r.skipped().stream().map(SchematicPlan.Issue::block).toList();
            for (var id : List.of("bedrock", "command_block", "infested_stone"))
                check(skipped.stream().anyMatch(s -> s.contains(id)), "Missing impossible report for " + id + " in " + skipped);
            check(r.unsupported() == 0, "Unexpected unsupported blocks " + r.skipped());
            check(plan.targets.size() == spec.blocks().size() - 3 - 2, "Doors and beds are one target each, impossible blocks none");
        }
        if (PHASE == 94) check(r.supplied() == 0 && r.impossible() == 0, "The oak hut should be buildable from trees: " + r.materials());
    }

    /** Supplied phases: split the bill across the crew. Large builds get rolling refills instead. */
    private void kit(net.minecraft.server.players.PlayerList list) {
        if (BOOT.equals("resume")) return;
        // Pillaring and mining make workers hungry. The navigator refuses discretionary walks when starving,
        // so every crew carries food, as a player would. Food is never a building material here.
        for (var agent : crew) give(list.getPlayer(agent.id()), "bread", 24);
        if (PHASE == 94) return;
        int k = 0;
        for (var line : plan.bill.entrySet()) {
            int total = line.getValue();
            for (int i = 0; i < crew.size(); i++) {
                int share = total / crew.size() + (i < total % crew.size() ? 1 : 0);
                if (PHASE == 95) share = Math.min(share, 64);
                give(list.getPlayer(crew.get((i + k) % crew.size()).id()), line.getKey(), share);
            }
            k++;
        }
        for (var agent : crew) for (var block : SCAFFOLD) give(list.getPlayer(agent.id()), block, 64);
        LOG.info("SCHEMATIC_KIT bill={} supplied={}", plan.bill, supplied);
    }

    private void refill(net.minecraft.server.players.PlayerList list) {
        var due = build.due();
        for (var agent : crew) {
            var p = list.getPlayer(agent.id());
            for (var line : due.entrySet()) {
                if (line.getValue() <= 0) continue;
                var item = item(line.getKey());
                if (p.getInventory().countItem(item) >= 16) continue;
                give(p, line.getKey(), Math.min(48, line.getValue()));
            }
            if (p.getInventory().countItem(item("dirt")) < 16) give(p, "dirt", 48);
        }
    }

    private void give(net.minecraft.server.level.ServerPlayer p, String id, int count) {
        var item = item(id);
        int left = count;
        while (left > 0) {
            var stack = new ItemStack(item, Math.min(left, new ItemStack(item).getMaxStackSize()));
            int n = stack.getCount();
            check(p.getInventory().add(stack), "Cannot carry " + id + " for " + p.getScoreboardName());
            left -= n;
        }
        supplied.merge(id, count, Integer::sum);
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
    }

    /** Every target matches, impossible blocks were skipped and no scaffold remains. */
    private void verify(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        int exact = 0, tolerated = 0;
        for (var t : plan.targets) {
            var pos = ORIGIN.offset(t.x(), t.y(), t.z());
            var actual = world.getBlockState(pos);
            var target = plan.state(t);
            var match = SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(target)),
                    SchematicRules.State.parse(BlockStateParser.serialize(actual)));
            check(match != SchematicRules.Match.WRONG, "Expected " + BlockStateParser.serialize(target) + " at "
                    + pos.toShortString() + ", found " + BlockStateParser.serialize(actual));
            if (match == SchematicRules.Match.EXACT) exact++; else tolerated++;
            var partner = SchematicPlan.partner(target, pos);
            if (partner != null) check(world.getBlockState(partner).is(target.getBlock()), "Missing second half at " + partner);
        }
        for (var e : spec.blocks().entrySet()) {
            String id = SchematicRules.State.parse(e.getValue()).id();
            if (SchematicRules.impossible(id) == null) continue;
            var pos = ORIGIN.offset(e.getKey().getX(), e.getKey().getY(), e.getKey().getZ());
            check(world.getBlockState(pos).isAir(), "Impossible block cell was filled at " + pos.toShortString());
        }
        // No pillar or temporary support is left inside or around the site.
        for (int y = 0; y <= plan.height() + 1; y++) for (int x = -4; x < plan.width() + 4; x++) for (int z = -4; z < plan.length() + 4; z++) {
            var pos = ORIGIN.offset(x, y, z);
            var s = world.getBlockState(pos);
            boolean inside = x >= 0 && z >= 0 && y < plan.height() && x < plan.width() && z < plan.length();
            if (inside) continue;
            if (PHASE == 94 && (s.is(Blocks.OAK_LOG) || s.is(Blocks.OAK_LEAVES) || s.is(Blocks.CRAFTING_TABLE))) continue;
            check(s.isAir(), "Leftover " + BlockStateParser.serialize(s) + " at " + pos.toShortString());
        }
        check(build.outstandingTemporary() == 0 && build.pillars().isEmpty(), "Temporary blocks remain");
        if (PHASE != 94 && !BOOT.equals("resume")) {
            for (var line : plan.bill.entrySet()) {
                var item = item(line.getKey());
                int left = list.getPlayers().stream().mapToInt(p -> p.getInventory().countItem(item)).sum();
                int paid = supplied.getOrDefault(line.getKey(), 0) - left;
                check(paid == line.getValue(), "Debit for " + line.getKey() + " was " + paid + ", expected " + line.getValue());
            }
        }
        if (PHASE == 94) crewReport(world, list);
        LOG.info("SCHEMATIC_BUILT phase={} boot={} targets={} exact={} tolerated={} clicks={} prefilled={} ticks={} serverTicks={} workers={}",
                PHASE, BOOT, plan.targets.size(), exact, tolerated, build.clicks(), build.prefilled(), build.ticks(),
                world.getServer().getTickCount() - started, crew.size());
        if (BOOT.equals("resume"))
            check(build.prefilled() * 5 >= plan.targets.size() * 2, "The restart did not resume from built work: prefilled "
                    + build.prefilled());
    }

    /** Diagnostics for a stall: every cell that differs from the plan, and what each worker stands on. */
    private void dump(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        var cells = plan.model.cells();
        for (int y = -1; y <= plan.height() + 1; y++) for (int z = -2; z < plan.length() + 2; z++) for (int x = -2; x < plan.width() + 2; x++) {
            var pos = ORIGIN.offset(x, y, z);
            var actual = world.getBlockState(pos);
            boolean inside = x >= 0 && z >= 0 && y >= 0 && y < plan.height() && x < plan.width() && z < plan.length();
            String want = inside && cells[(y * plan.length() + z) * plan.width() + x] >= 0
                    ? BlockStateParser.serialize(plan.entries[cells[(y * plan.length() + z) * plan.width() + x]].state()) : y < 0 ? null : "minecraft:air";
            if (want == null) continue;
            String have = BlockStateParser.serialize(actual);
            if (!have.equals(want)) LOG.info("SCHEMATIC_DIFF {} {} want={} have={}", x + "," + y + "," + z, pos.toShortString(), want, have);
        }
        crewReport(world, list);
    }

    /** What each worker stands on and carries. For the hut, what is left of the wood. */
    private void crewReport(ServerLevel world, net.minecraft.server.players.PlayerList list) {
        for (var p : list.getPlayers()) {
            var carried = new java.util.TreeMap<String, Integer>();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                var stack = p.getInventory().getItem(i);
                if (!stack.isEmpty()) carried.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(),
                        stack.getCount(), Integer::sum);
            }
            LOG.info("SCHEMATIC_WORKER {} at {} on {} pos={} carrying={}", p.getScoreboardName(), p.blockPosition().toShortString(),
                    BlockStateParser.serialize(world.getBlockState(p.blockPosition().below())), p.position(), carried);
        }
        if (PHASE == 94) {
            // What is left of the fixture forest, and loose wood lying around.
            int logs = 0;
            var tables = new java.util.ArrayList<String>();
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-8, 0, -19), ORIGIN.offset(11, 6, -10)))
                if (world.getBlockState(pos).is(Blocks.OAK_LOG)) logs++;
            for (var pos : BlockPos.betweenClosed(ORIGIN.offset(-24, -1, -24), ORIGIN.offset(28, 6, 28)))
                if (world.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) tables.add(pos.subtract(ORIGIN).toShortString());
            var loose = new java.util.TreeMap<String, Integer>();
            for (var item : world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(ORIGIN).inflate(40)))
                loose.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).getPath(),
                        item.getItem().getCount(), Integer::sum);
            LOG.info("SCHEMATIC_FOREST logs={} tables={} loose={}", logs, tables, loose);
        }
    }

    private void throughput(ServerLevel world, String end) {
        int ticks = Math.max(1, build.ticks());
        LOG.info("SCHEMATIC_THROUGHPUT end={} verified={} total={} clicks={} ticks={} perMinute={} workers={}", end,
                build.verified(), build.total(), build.clicks(), ticks, build.verified() * 1200L / ticks, crew.size());
        check(build.verified() > 0, "No verified placements");
    }

    // ---- Fixtures written into this disposable world only ----

    static void write(Path file, Spec spec) throws IOException {
        var palette = new LinkedHashMap<String, Integer>();
        palette.put("minecraft:air", 0);
        var data = new ByteArrayOutputStream();
        for (int y = 0; y < spec.h(); y++) for (int z = 0; z < spec.l(); z++) for (int x = 0; x < spec.w(); x++) {
            String state = spec.blocks().getOrDefault(new BlockPos(x, y, z), "minecraft:air");
            Integer id = palette.get(state);
            if (id == null) {
                id = palette.size();
                palette.put(state, id);
            }
            int v = id;
            while ((v & ~0x7f) != 0) {
                data.write(v & 0x7f | 0x80);
                v >>>= 7;
            }
            data.write(v);
        }
        var table = new CompoundTag();
        palette.forEach(table::putInt);
        var blocks = new CompoundTag();
        blocks.put("Palette", table);
        blocks.putByteArray("Data", data.toByteArray());
        blocks.put("BlockEntities", new ListTag());
        var schematic = new CompoundTag();
        schematic.putInt("Version", 3);
        schematic.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        schematic.putShort("Width", (short) spec.w());
        schematic.putShort("Height", (short) spec.h());
        schematic.putShort("Length", (short) spec.l());
        schematic.putIntArray("Offset", new int[3]);
        schematic.put("Blocks", blocks);
        var root = new CompoundTag();
        root.put("Schematic", schematic);
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(root, file);
    }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) {
        b.put(new BlockPos(x, y, z), "minecraft:" + state);
    }

    /** Stairs, slabs of three kinds, a door, a bed, torches, a hanging lantern, panes, fences, a ladder, a trapdoor and a porch overhang. */
    static Spec mixed(boolean impossible) {
        var b = new HashMap<BlockPos, String>();
        int w = 7, h = 6, l = 8;
        for (int x = 0; x < w; x++) {
            // The navigator walks slabs but not stair treads, so the step sits beside the door path.
            put(b, x, 0, 0, x == 0 || x == 6 ? "oak_planks" : x == 1
                    ? "oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]" : "spruce_slab[type=bottom,waterlogged=false]");
            for (int z = 1; z < l; z++) put(b, x, 0, z, x == 0 || x == 6 || z == 1 || z == 7 ? "cobblestone" : "oak_planks");
        }
        for (int y = 1; y <= 3; y++) for (int x = 0; x < w; x++) for (int z = 1; z < l; z++) {
            if (x != 0 && x != 6 && z != 1 && z != 7) continue;
            put(b, x, y, z, (x == 0 || x == 6) && (z == 1 || z == 7) ? "oak_log[axis=y]" : "cobblestone");
        }
        put(b, 3, 1, 1, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, 3, 2, 1, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        for (int x : new int[]{1, 5}) put(b, x, 2, 1, "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]");
        put(b, 3, 2, 7, "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]");
        for (int x : new int[]{0, 6}) put(b, x, 2, 4, "glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]");
        for (int x : new int[]{0, 6}) {
            for (int y = 1; y <= 2; y++) put(b, x, y, 0, "oak_fence[east=false,north=false,south=true,waterlogged=false,west=false]");
            put(b, x, 3, 0, "oak_log[axis=y]");
        }
        for (int x = 1; x <= 5; x++) put(b, x, 3, 0, "spruce_slab[type=top,waterlogged=false]");
        for (int x = 0; x < w; x++) for (int z = 1; z < l; z++) {
            put(b, x, 4, z, z == 1 ? "oak_log[axis=x]" : "oak_planks");
            put(b, x, 5, z, "oak_slab[type=bottom,waterlogged=false]");
        }
        put(b, 5, 4, 2, "oak_trapdoor[facing=north,half=top,open=false,powered=false,waterlogged=false]");
        for (int y = 1; y <= 3; y++) put(b, 5, y, 2, "ladder[facing=west,waterlogged=false]");
        put(b, 1, 1, 5, "red_bed[facing=south,occupied=false,part=foot]");
        put(b, 1, 1, 6, "red_bed[facing=south,occupied=false,part=head]");
        put(b, 3, 1, 6, "chest[facing=north,type=single,waterlogged=false]");
        put(b, 4, 1, 6, "spruce_slab[type=double,waterlogged=false]");
        put(b, 5, 1, 6, "torch");
        put(b, 2, 2, 2, "wall_torch[facing=south]");
        put(b, 5, 3, 4, "wall_torch[facing=west]");
        put(b, 3, 3, 4, "lantern[hanging=true,waterlogged=false]");
        if (impossible) {
            put(b, 2, 5, 4, "command_block[conditional=false,facing=up]");
            put(b, 3, 5, 4, "bedrock");
            put(b, 4, 5, 4, "infested_stone");
        }
        return new Spec(impossible ? "mixed" : "restart", w, h, l, b);
    }

    /** An oak hut the crew can gather, craft and build from nothing. */
    static Spec hut() {
        var b = new HashMap<BlockPos, String>();
        int w = 5, h = 4, l = 5;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            put(b, x, 0, z, "oak_planks");
            put(b, x, 3, z, "oak_slab[type=bottom,waterlogged=false]");
            if (x != 0 && x != 4 && z != 0 && z != 4) continue;
            for (int y = 1; y <= 2; y++)
                put(b, x, y, z, (x == 0 || x == 4) && (z == 0 || z == 4) ? "oak_log[axis=y]" : "oak_planks");
        }
        put(b, 2, 1, 0, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, 2, 2, 0, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        put(b, 1, 1, 3, "crafting_table");
        put(b, 3, 1, 3, "oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]");
        return new Spec("hut", w, h, l, b);
    }

    /** A Studio-style hall: plinth, log frame, paned bays, three floors, lanterns and a stepped stair roof. */
    static Spec hall() {
        var b = new HashMap<BlockPos, String>();
        int w = 35, l = 35, walls = 13, h = walls + l / 2 + 1;
        for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            put(b, x, 0, z, "stone_bricks");
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == l - 1;
            if (!edge) {
                put(b, x, 1, z, "spruce_planks");
                put(b, x, 5, z, (x + z) % 2 == 0 ? "oak_planks" : "spruce_planks");
                put(b, x, 9, z, "spruce_planks");
            }
        }
        for (int y = 1; y < walls; y++) for (int x = 0; x < w; x++) for (int z = 0; z < l; z++) {
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == l - 1;
            if (!edge) continue;
            int along = x == 0 || x == w - 1 ? z : x;
            boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == l - 1);
            String block;
            if (corner || along % 6 == 0) block = "spruce_log[axis=y]";
            else if (y == 5 || y == 9) block = "stripped_spruce_log[axis=" + (x == 0 || x == w - 1 ? "z" : "x") + "]";
            else if ((y == 2 || y == 3 || y == 6 || y == 7 || y == 10 || y == 11) && along % 3 != 0)
                block = x == 0 || x == w - 1 ? "glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]"
                        : "glass_pane[east=true,north=false,south=false,waterlogged=false,west=true]";
            else block = y == 1 ? "cobblestone" : "white_terracotta";
            if (z == 0 && x == w / 2 && y >= 2 && y <= 3) block = "air";
            put(b, x, y, z, block);
        }
        put(b, w / 2, 2, 0, "oak_door[facing=south,half=lower,hinge=left,open=false,powered=false]");
        put(b, w / 2, 3, 0, "oak_door[facing=south,half=upper,hinge=left,open=false,powered=false]");
        put(b, w / 2, 1, 0, "spruce_planks");
        for (int x = 5; x < w - 4; x += 6) for (int z = 5; z < l - 4; z += 6)
            for (int y : new int[]{4, 8, 12}) put(b, x, y, z, "lantern[hanging=true,waterlogged=false]");
        // A stepped gable of stairs and a slab ridge over solid planks.
        for (int k = 0; k <= l / 2; k++) {
            int y = walls + k;
            for (int x = 0; x < w; x++) {
                int north = k, south = l - 1 - k;
                if (north > south) break;
                if (north == south) put(b, x, y, north, "spruce_slab[type=bottom,waterlogged=false]");
                else {
                    put(b, x, y, north, "spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
                    put(b, x, y, south, "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
                    if (x == 0 || x == w - 1) for (int z = north + 1; z < south; z++) put(b, x, y, z, "spruce_planks");
                    else if (k == 0) for (int z = north + 1; z < south; z++) put(b, x, y, z, "spruce_planks");
                }
            }
        }
        b.entrySet().removeIf(e -> e.getValue().equals("minecraft:air"));
        return new Spec("hall", w, h, l, b);
    }

    private static void tree(ServerLevel level, BlockPos base, int height) {
        for (int y = 0; y < height; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(base.above(height), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.DISTANCE, 1));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
