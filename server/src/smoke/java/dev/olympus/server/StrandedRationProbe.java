package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable first exit outside the only yard. walk supplies the short destination, gap removes its first tread. */
public final class StrandedRationProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(136, 95, 408);
    private static final BlockPos END = START.north(3), GAP = START.north().below(), GROVE = START.south(4);
    private static final Vec3 CENTER = Vec3.atBottomCenterOf(START);
    private final String scene = System.getProperty("olympus.test.labCase", "auto");
    private final boolean manual = scene.equals("walk"), gap = scene.equals("gap");
    private final boolean roll = scene.equals("packedRoll"), packed = roll || scene.equals("packed");
    private final Agent patient = new Agent("Ares", "Ares");
    private final Map<BlockPos, BlockState> staged = new HashMap<>();
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private SchematicBuild site;
    private BlockPos approach;
    private Reflexes reflexes;
    private Map<Agent, ?> states;
    private List<ItemStack> cargo;
    private Walk control;
    private boolean arrived;
    private float hp = 7.75f;
    private int age = -1, active, jumps, drops, hungerHits, elapsed, deadline, attempted, blocked, late, first, settled;
    private int placed, batch, freed, recovered;
    private ItemEntity benchDrop;
    private int qualified, dispatched, moved;
    private RecoverySearch.YardStep rollStep;
    private double farthest;

    @Override public int limit() { return 3100; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (age < 0) {
            command.accept("spawn Ares");
            age = 0;
            return false;
        }
        if (p == null) {
            if (!SiteStage.here(server, List.of(patient))) return false;
            command.accept("mode Ares manual");
            stage(server);
        }
        if (++age < 10) return false;
        if (age == 10) {
            begin();
            if (!manual) command.accept("mode Ares civilization");
            return false;
        }
        verify(server);
        String response = reflexes.state(patient);
        if (active == 0 && response.isEmpty() && age < 30) return false;
        check(response.startsWith("survival RECOVER") && reflexes.requestsFood(patient) == !manual,
                "Unexpected response " + response + " requestsFood=" + reflexes.requestsFood(patient));
        active++;
        if (packed) payment();
        if (manual) walk();
        else observe();

        double gain = CENTER.z - p.getZ();
        farthest = Math.max(farthest, gain);
        if (first == 0 && gain >= .75) {
            check(!gap && (manual || blocked > 0) && p.blockPosition().distSqr(approach) < START.distSqr(approach),
                    "Movement before a verified miss or away from crew at " + p.position());
            first = active;
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} firstStep={} feet={} hp={} hungerHits={}",
                    scene, first, p.position(), hp, hungerHits);
        }
        boolean reached = manual ? arrived && END.equals(p.blockPosition()) : first > 0 && gain >= .75;
        settled = reached && p.getDeltaMovement().horizontalDistance() < .025 ? settled + 1 : 0;
        if (settled < 5 && active < 1800) return false;
        unchanged();
        Olympus.LOG.info("LAB_RESULT scene=strandedRation case={} active={} search={} attempt={} blocked={} lateIdle={} "
                        + "firstStep={} settled={} farthest={} feet={} hp={} hungerHits={} otherDamage=0 stairs=39 free={} state={}",
                scene, active, elapsed, attempted, blocked, late, first, settled, farthest, p.position(), hp, hungerHits,
                p.getInventory().getFreeSlot(), response);
        if (control != null) control.stop(p);
        tasks.claims().releaseYard(site);
        if (!manual) {
            if (packed) {
                check(placed > 0, "Full pack and no bench attempt by " + active + ", blocked=" + blocked);
                check(batch > placed && freed > batch, "Missing two paid arrow batches, first=" + batch + " freed=" + freed);
                if (roll) {
                    check(qualified > freed && dispatched > qualified && moved >= dispatched && recovered >= moved
                            && recovered < dispatched + 24 && START.north().equals(p.blockPosition()),
                            "Missing roll pickup or safe arrival, qualified=" + qualified + " dispatched=" + dispatched
                                    + " moved=" + moved + " recovered=" + recovered);
                } else check(recovered > freed && (first == 0 || first > recovered), "Missing table pickup and release before step");
            }
            check(blocked > 0, "Missing genuine blocked forage search");
            if (first == 0) {
                check(late >= 2, "Insufficient stable decisions after blocked search, late=" + late);
                if (gap) return true;
                throw new AssertionError("No supported yardward step after blocked search and " + late + " late idle decisions");
            }
        }
        check(settled >= 5, "Did not settle on a dry tread at " + p.position());
        if (roll) Olympus.LOG.info("LAB_RESULT scene=strandedRation case=packedRoll outcome=ROLL_PICKUP "
                        + "qualified={} dispatched={} moved={} pickup={} tables=5 stairs=39",
                qualified, dispatched, moved, recovered);
        return true;
    }

    // This separate control starts in manual mode. Let ordinary hunger run through the same late window.
    private void walk() {
        if (active < 1400 || arrived) return;
        if (control == null) {
            witness();
            control = Walk.toSafety(p, END, .35);
        }
        var result = control.tick(p);
        if (result == Skill.Outcome.RUNNING) return;
        control.stop(p);
        check(result == Skill.Outcome.SUCCESS, "Ordinary control failed " + control.detail() + " at " + p.position());
        control = null;
        arrived = true;
    }

    // Observe normal recovery only. A search can be dispatched and refused in a single tick.
    private void observe() {
        var state = states.get(patient);
        RecoverySearch search = field(state.getClass(), state, "search");
        RecoveryProgress progress = field(RecoverySearch.class, search, "progress");
        elapsed = field(RecoveryProgress.class, progress, "elapsed");
        int now = field(state.getClass(), state, "now");
        int gain = field(RecoverySearch.class, search, "lastGain");
        int next = field(RecoverySearch.class, search, "nextWalk");
        Skill action = field(RecoverySearch.class, search, "action");
        check(field(RecoverySearch.class, search, "helper") == null, "Unexpected relief");
        if (roll && qualified != 0) observeRoll(search, now, action);
        if (attempted == 0 && gain > 0) {
            check(tasks.claims().vision.crowns(p, 12).stream().anyMatch(at -> at.atY(START.getY()).equals(GROVE)),
                    "Missing fresh canopy sighting before first route");
            attempted = active;
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} attempt={} search={} action={}",
                    scene, attempted, elapsed, search.detail());
        }
        if (blocked == 0) {
            ForageCircuit circuit = field(RecoverySearch.class, search, "circuit");
            Map<NavigationRoute.Cell, ?> misses = field(ForageCircuit.class, circuit, "blocked");
            if (misses.containsKey(new NavigationRoute.Cell(GROVE.getX(), GROVE.getZ()))) {
                check(attempted > 0 && START.equals(field(ForageCircuit.class, circuit, "landing"))
                        && p.position().distanceToSqr(CENTER) < 1e-6, "Wrong blocked landing");
                blocked = active;
                Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} blocked={} nextIn={} at={}",
                        scene, blocked, next - now, p.position());
            }
        }
        if (gap && action instanceof Walk)
            check(TwinSitesProbe.<Boolean>field(RecoverySearch.class, search, "foraging"), "Departure across the gap");
        if (blocked > 0 && next != deadline && next == now + 90 && action == null && active - blocked >= 1200
                && p.position().distanceToSqr(CENTER) < 1e-6 && p.hurtTime == 0) {
            witness();
            late++;
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} idle={} search={} sinceBlock={} hp={} free={}",
                    scene, late, elapsed, active - blocked, hp, p.getInventory().getFreeSlot());
        }
        deadline = next;
    }

    private void stage(MinecraftServer server) {
        p = SiteStage.player(server, patient);
        tasks = StockProbe.tasks();
        var level = server.overworld();
        check(level.getSeed() == 20261217L && tasks.claims().sites().isEmpty() && tasks.settlement.completed().isEmpty()
                && tasks.storage().entries().isEmpty() && p.getInventory().isEmpty(), "Expected empty disposable SiteLab");
        server.tickRateManager().setTickRate(100);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        AgentManager manager = field(Olympus.class, null, "manager");
        reflexes = field(AgentManager.class, manager, "reflexes");
        states = field(Reflexes.class, reflexes, "states");

        // A real reservation with an absent owner and 19 stairs due. No house, pantry or second resident.
        var cells = new short[37 * 29 * 26];
        for (int x = 9; x < 28; x++) cells[(13 * 29 + 14) * 37 + x] = 1;
        var model = new SchematicFile.Model("schem", 37, 26, 29, List.of("minecraft:air",
                "minecraft:cobbled_deepslate_stairs[facing=north]"), cells, 19, 0, 0, 0, 1).withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-Stranded.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, START.offset(-18, -1, -300), List.of(new Agent("Atlas", "Atlas")),
                tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        approach = tasks.claims().crewApproach(START);
        level.getChunkAt(START);
        for (int i = 0; i <= 3; i++) {
            var support = START.north(i).below();
            if (gap && support.equals(GAP)) level.setBlock(GAP.below(), Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
            else level.setBlock(support, Blocks.STONE.defaultBlockState(), 2);
        }
        var leaves = SiteStage.state("oak_leaves[distance=1,persistent=false]");
        for (int y = 2; y <= 6; y++) {
            level.setBlock(GROVE.above(y).south(), Blocks.OAK_LOG.defaultBlockState(), 2);
            level.setBlock(GROVE.above(y), leaves, 2);
        }
        for (var at : BlockPos.betweenClosed(END.below(2), GROVE.south().above(6)))
            staged.put(at.immutable(), level.getBlockState(at));
        SiteStage.put(p, START);
    }

    private void begin() {
        check(approach != null && approach.getX() == START.getX() && START.getZ() - approach.getZ() > 256
                && site.due().getOrDefault("cobbled_deepslate_stairs", 0) == 19 && !tasks.claims().inYard(START)
                && p.onGround() && Sight.sees(p, GROVE.above(2)), "Invalid distant yard or canopy");
        witness();
        // Existing controls start after fletching. The packed case begins before either recipe.
        var stock = new ItemStack[] {
                new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.DIAMOND_AXE),
                new ItemStack(Items.JUNGLE_LOG,14), new ItemStack(Items.EGG,4), new ItemStack(Items.STONE,4),
                new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS,39), new ItemStack(Items.GUNPOWDER,5), new ItemStack(Items.LEATHER,3),
                new ItemStack(Items.STONE_SHOVEL), new ItemStack(Items.DANDELION), new ItemStack(Items.OAK_LOG,14),
                new ItemStack(Items.PHANTOM_MEMBRANE,16), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.FLINT,15),
                new ItemStack(Items.IRON_BOOTS), new ItemStack(Items.SMOOTH_BASALT,4), new ItemStack(Items.RAW_GOLD,9),
                new ItemStack(Items.STRING,8), new ItemStack(Items.CRAFTING_TABLE,5), new ItemStack(Items.REDSTONE,64),
                new ItemStack(Items.COBBLESTONE,64), ItemStack.EMPTY, new ItemStack(Items.COAL,18),
                new ItemStack(Items.FURNACE,3), new ItemStack(Items.ARROW,22), new ItemStack(Items.DIRT,30),
                new ItemStack(Items.OAK_PLANKS), new ItemStack(Items.GRASS_BLOCK), new ItemStack(Items.WOODEN_SWORD),
                new ItemStack(Items.WOODEN_AXE), new ItemStack(Items.RAW_IRON), new ItemStack(Items.STICK,22),
                new ItemStack(Items.OAK_SAPLING,24), new ItemStack(Items.BONE,17), new ItemStack(Items.COBBLED_DEEPSLATE,28)
        };
        if (packed) {
            stock[14] = new ItemStack(Items.FLINT, 17);
            stock[22] = new ItemStack(Items.FEATHER, 2);
            stock[25] = new ItemStack(Items.ARROW, 14);
            stock[32] = new ItemStack(Items.STICK, 24);
        } else stock[2].setDamageValue(1);
        for (int i = 0; i < stock.length; i++) p.getInventory().setItem(i, stock[i]);
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        check(Craft.select(p, 2) && MealRun.portions(p) == 0, "Expected foodless carrier");
        if (packed) check(p.getInventory().getFreeSlot() < 0 && !MenuActions.hasRoom(p, new ItemStack(Items.BREAD))
                && Workshop.withinReach(p, Blocks.CRAFTING_TABLE, ignored -> true) == null
                && Place.support(p, START.north(), true) != null, "Expected full pack and bare legal bench tread");
        cargo = RecoveryPack.inventory(p).stream().map(ItemStack::copy).toList();
        p.setHealth(hp);
        p.getFoodData().setFoodLevel(0);
        p.getFoodData().setSaturation(0);
        jumps = p.getStats().getValue(Stats.CUSTOM, Stats.JUMP);
        drops = p.getStats().getValue(Stats.CUSTOM, Stats.DROP);
        Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} origin={} approach={} exit={} gap={} hp={} food=0",
                scene, START, approach, END, gap, hp);
    }

    private void witness() {
        var terrain = new NavigationTerrain(p);
        for (int i = 0; i <= 3; i++) {
            var at = START.north(i);
            check(Protection.permits(p, at) && !tasks.claims().inYard(at)
                    && tasks.claims().availableStation(p, at), "Protected or claimed tread " + at);
            if (gap && i == 1) {
                var hole = Sight.soil(p, Vec3.atBottomCenterOf(at).add(0, -.005, 0));
                var hazard = Sight.soil(p, Vec3.atBottomCenterOf(GAP).add(0, -.005, -.35));
                check(hole != null && hole.getType() == HitResult.Type.MISS && Sight.hits(hazard, GAP.below())
                        && hazard.getDirection() == Direction.UP && p.level().getBlockState(GAP.below()).is(Blocks.MAGMA_BLOCK),
                        "Expected missing first tread above visible magma");
            } else check(terrain.landing(at, Direction.NORTH, 2), "No observed dry supported step at " + at);
        }
    }

    private void verify(MinecraftServer server) {
        check(SiteStage.player(server, patient) == p && Survival.allowed(patient, p) && p.isAlive()
                && server.getPlayerList().getPlayerCount() == 1 && tasks.activeCount() == 0
                && tasks.claims().sites().size() == 1 && tasks.claims().sites().contains(site) && site.active()
                && !site.working(patient) && !site.volunteers(patient) && Math.floorMod(p.level().getOverworldClockTime(),24000) < 12000,
                "Lost daylight, player, yard or isolated recovery");
        if (hp != p.getHealth()) {
            var source = p.getLastDamageSource(2);
            check(p.getHealth() < hp && source != null && source.is(DamageTypes.STARVE),
                    "Non-hunger health change at " + p.position() + " source=" + source);
            hungerHits++;
            hp = p.getHealth();
        }
        var at = p.blockPosition();
        check(at.getX() == START.getX() && at.getZ() <= START.getZ() && at.getZ() >= END.getZ()
                && p.onGround() && p.getY() == START.getY() && p.fallDistance == 0 && !p.isSprinting()
                && !p.isInLiquid() && !p.isOnFire() && p.level().getBlockState(at.below()).is(Blocks.STONE)
                && p.getStats().getValue(Stats.CUSTOM, Stats.JUMP) == jumps, "Unsafe movement at " + p.position());
        if (gap) check(at.equals(START) && p.getBoundingBox().minZ > GAP.getZ() + 1, "Entered missing tread");
        check(p.getFoodData().getFoodLevel() == 0 && p.getStats().getValue(Stats.CUSTOM, Stats.DROP) == drops
                && p.inventoryMenu.getCarried().isEmpty(), "Food, drops or cursor changed");
        if (!packed) check(p.getInventory().getFreeSlot() == 22 && p.containerMenu == p.inventoryMenu
                && RecoveryPack.unchanged(cargo, RecoveryPack.inventory(p)),
                "Cargo, food or menu changed");
        if (age % 80 == 0) unchanged();
    }

    // Observe the sole supported neighboring cell. No bench, menu or room is supplied by this case.
    private void payment() {
        var table = START.north();
        var stats = p.getStats();
        int used = stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE);
        int cut = stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE);
        int back = stats.getValue(Stats.ITEM_PICKED_UP, Items.CRAFTING_TABLE);
        int made = stats.getValue(Stats.ITEM_CRAFTED, Items.ARROW);
        check(back <= cut && cut <= used && used <= 1 && (made == 0 || made == 4 || made == 8)
                && (made == 0 || used == 1) && (cut == 0 || made == 8)
                && stats.getValue(Stats.ITEM_USED, Items.CHEST) == 0 && tasks.storage().entries().isEmpty(),
                "Unexpected payment at " + active + " used=" + used + " crafted=" + made + " cut=" + cut + " back=" + back);
        boolean free = tasks.claims().availableStation(p, table);
        check(p.level().getBlockState(table).is(used > cut ? Blocks.CRAFTING_TABLE : Blocks.AIR)
                && (used == cut || !free) && (recovered == 0 || free), "Wrong table or claim at " + active);
        check(p.containerMenu == p.inventoryMenu || used > cut && made < 8 && p.containerMenu instanceof CraftingMenu menu
                && menu.getCarried().isEmpty() && !menu.getResultSlot().hasItem()
                && menu.getInputGridSlots().stream().noneMatch(s -> s.hasItem()), "Unexpected menu at " + active);
        var loose = p.level().getEntitiesOfClass(ItemEntity.class, new AABB(START).inflate(5), ItemEntity::isAlive);
        boolean accounted = loose.size() == cut - back && (loose.isEmpty()
                || ItemStack.matches(loose.getFirst().getItem(), new ItemStack(Items.CRAFTING_TABLE)));
        // Follow only the witnessed drop. Its last position can distinguish a fall out of
        // the fixed evidence box from removal. Neither is a receipt.
        boolean firstDrop = benchDrop == null && accounted && cut > back;
        if (firstDrop) benchDrop = loose.getFirst();
        if (!accounted || firstDrop || back == 1 && recovered == 0
                || cut > back && benchDrop != null && benchDrop.getAge() == 10) {
            RecoverySearch search = field(states.get(patient).getClass(), states.get(patient), "search");
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} benchTick={} cut={} back={} held={} "
                            + "unclaimed={} feet={} step={} loose={} nearby={} tracked={}",
                    scene, active, cut, back, p.getInventory().countItem(Items.CRAFTING_TABLE), free, p.position(),
                    field(RecoverySearch.class, search, "step") != null, loose.size(),
                    loose.stream().limit(3).map(e -> e.getItem() + "@" + e.position()).toList(),
                    benchDrop == null ? "none" : benchDrop.position() + " velocity=" + benchDrop.getDeltaMovement()
                            + " ground=" + benchDrop.onGround() + " delay=" + benchDrop.hasPickUpDelay()
                            + " contact=" + p.getBoundingBox().inflate(1, .5, 1).intersects(benchDrop.getBoundingBox())
                            + " removal=" + benchDrop.getRemovalReason());
        }
        if (roll && qualified == 0 && cut > back && loose.isEmpty() && benchDrop != null
                && benchDrop.isAlive() && benchDrop.getY() < START.getY()) unqualified("edgeFall");
        check(accounted, "Unexpected loose supply or lost bench at " + active);
        if (roll && cut > back) check(benchDrop == loose.getFirst(), "Replaced table drop at " + active);

        // Compare every inventory and equipment slot, allowing only the table swap, two payments and one axe use.
        var expected = new ArrayList<>(cargo);
        if (used == 1) {
            expected.set(0, cargo.get(19).copyWithCount(4 + back));
            expected.set(19, cargo.get(0));
            var axe = cargo.get(2).copy();
            axe.setDamageValue(cut);
            expected.set(2, axe);
        }
        int runs = made / 4;
        expected.set(14, cargo.get(14).copyWithCount(17 - runs));
        expected.set(22, cargo.get(22).copyWithCount(2 - runs));
        expected.set(25, cargo.get(25).copyWithCount(14 + made));
        expected.set(32, cargo.get(32).copyWithCount(24 - runs));
        check(RecoveryPack.unchanged(expected, RecoveryPack.inventory(p))
                && p.getInventory().getFreeSlot() == (made == 8 ? 22 : -1), "Cargo or vacancy mismatch at " + active);
        if (qualified == 0 && recovered == 0)
            check(p.position().distanceToSqr(CENTER) < 1e-6, "Moved before table recovery at " + active);
        if (used == 1 && placed == 0) placed = active;
        if (made == 4 && batch == 0) batch = active;
        if (made == 8 && freed == 0) freed = active;
        if (back == 1 && free && recovered == 0) recovered = active;
        if (active == 1 || active == placed || active == batch || active == freed || active == recovered)
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case={} active={} placed={} crafted={} free={} "
                            + "freed={} recovered={} blocked={} hp={} stairs=39", scene, active, placed, made,
                    p.getInventory().getFreeSlot(), freed, recovered, blocked, hp);
        if (roll && qualified == 0 && cut == 1 && free) {
            if (back == 1) unqualified("stationaryPickup");
            check(benchDrop != null && freed > batch && batch > placed && placed > blocked && blocked > 0,
                    "Missing observed cut after blocked forage and two paid crafts");
            if (!START.north(2).equals(benchDrop.blockPosition())) unqualified("offBrakingTread");
            var contact = p.getBoundingBox().inflate(1, .5, 1);
            if (contact.intersects(benchDrop.getBoundingBox())
                    || !contact.move(0, 0, -1).intersects(benchDrop.getBoundingBox())) unqualified("outsideRollWindow");
            witness();
            check(settledDrop(), "Bench on braking tread is not a stable, visible, unclaimed drop");
            qualified = active;
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case=packedRoll outcome=QUALIFIED release={} "
                    + "drop={} free=22 back=0", qualified, benchDrop.position());
        }
    }

    private void unqualified(String reason) {
        Olympus.LOG.info("LAB_RESULT scene=strandedRation case=packedRoll outcome=NOT_EXERCISED reason={} active={} drop={}",
                reason, active, benchDrop == null ? "none" : benchDrop.position());
        throw new AssertionError("packedRoll NOT_EXERCISED " + reason + " at " + active);
    }

    private boolean settledDrop() {
        return benchDrop.onGround() && !benchDrop.hasPickUpDelay() && benchDrop.getDeltaMovement().horizontalDistance() < .025
                && START.north(2).equals(benchDrop.blockPosition()) && Provisions.visible(p, benchDrop)
                && !tasks.claims().salvage.protectedDrop(benchDrop);
    }

    // Only the independently scheduled late crew step may close the gap. Never steer toward the drop.
    private void observeRoll(RecoverySearch search, int now, Skill action) {
        RecoverySearch.YardStep step = field(RecoverySearch.class, search, "step");
        check(tasks.claims().availableStation(p, START.north()) && p.containerMenu == p.inventoryMenu
                && (p.blockPosition().equals(START) || p.blockPosition().equals(START.north()))
                && Math.abs(p.getX() - CENTER.x) < .05, "Lost released station or lane at " + active);
        if (step != null && rollStep == null) {
            check(late > 0 && now >= deadline && active > qualified && step.started() == now
                    && step.site() == site && step.yard().equals(approach) && step.from().equals(START)
                    && step.goal().equals(START.north()), "Unexpected roll approach at " + active);
            witness();
            rollStep = step;
            dispatched = active;
            Olympus.LOG.info("LAB_PROGRESS scene=strandedRation case=packedRoll dispatched={} late={} goal={}",
                    dispatched, late, step.goal());
        }
        if (step != null || action instanceof Walk)
            check(step != null && step == rollStep && action instanceof Walk && step.inLane(p.blockPosition(), now)
                    && p.hurtTime == 0 && !p.horizontalCollision, "Extra or unsafe walk at " + active);
        if (moved == 0 && p.position().distanceToSqr(CENTER) >= 1e-6) {
            check(step != null && p.getZ() < CENTER.z, "Motion outside the crew step at " + active);
            moved = active;
        }
        if (recovered == 0) check(settledDrop(), "Lost qualified drop at " + active);
        else if (recovered == active)
            check(moved != 0 && benchDrop.isRemoved() && p.getBoundingBox().inflate(1, .5, 1).intersects(benchDrop.getBoundingBox())
                    && p.getInventory().countItem(Items.CRAFTING_TABLE) == 5, "Missing physical roll pickup at " + active);
    }

    private void unchanged() {
        staged.forEach((at, state) -> {
            if (packed && at.equals(START.north())) return; // Checked each turn in payment.
            check(p.level().getBlockState(at).equals(state), "Changed block " + at);
        });
    }
}
