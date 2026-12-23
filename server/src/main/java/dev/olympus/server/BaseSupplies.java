package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

/** Each builder supplies its own columns. The foreman owns the stations, entrance and light. */
final class BaseSupplies extends JobSteps {
    private enum Stage { COUNT, AXES, PLANKS, MILL, TABLE, STICKS, RETURN, INSTALL, SHOVEL, PICK, DOOR, QUARRY, HOME, FURNACE, SET, SMELT, TORCH, DONE }
    private final Tasks tasks;
    private final boolean leader;
    private final BlockPos origin;
    private final BuildLayout layout;
    private final int needed;
    private final CrewReports reports;
    private final int index;
    private final int coverage;
    private final String requestedRoof;
    private java.util.Map<Blueprint.Block, String> masonry = java.util.Map.of();
    private boolean studio;
    private final String shell;
    private boolean metCrew;
    private java.util.function.BooleanSupplier scouts = () -> false;
    private SandCrew sandCrew;
    private boolean offered;
    private int lastOffered;
    void assist(SandCrew crew, java.util.function.BooleanSupplier active) {
        sandCrew = crew;
        scouts = active;
    }
    private String finishShortage;
    private int finishAttempts;
    private boolean searched;
    private int preparations;
    private int shaftExits;
    private boolean canopyDetour;
    private boolean checkedCanopy;
    private final java.util.Set<BlockPos> timberVisits = new java.util.HashSet<>();
    private final java.util.Set<BlockPos> stockVisits = new java.util.HashSet<>();
    private boolean outfitted;
    private int batches;
    private Stage stage = Stage.COUNT;
    private String wood;
    private boolean lit;
    private boolean noStone;
    private boolean hearth;
    private HouseTimber timber;
    private java.util.Map<Blueprint.Block, String> stone = java.util.Map.of();
    private FrameKit kit;
    private int cut;
    private int nextMill;
    private int millVisits;
    private Skill millDeposit;
    private final java.util.Set<BlockPos> millDoors = new java.util.HashSet<>();

    private Skill assemble(String recipe, int times) {
        return timber != null && timber.exact() != null
                ? tasks.craft(timber.exact().assembly(recipe, times)) : tasks.craft(recipe, times);
    }

    BaseSupplies(Tasks tasks, BlockPos origin, BuildLayout layout, int index, CrewReports reports,
                 int extraPlanks, int coverage, String requestedRoof) {
        this.requestedRoof = requestedRoof;
        this.reports = reports;
        this.index = index;
        this.tasks = tasks;
        this.origin = origin;
        this.coverage = coverage;
        this.leader = index == 0 && coverage < 0;
        this.layout = layout;
        this.needed = layout.plankCount(index) + extraPlanks;
        this.shell = SandHouse.shell(layout.local());
    }

    @Override String name() {
        String subject = "supplying " + stage;
        return missingSpecies() == null ? subject : subject + " · need " + shortage() + " ·";
    }
    boolean harvesting() { return stage == Stage.COUNT || stage == Stage.PLANKS; }
    // Short tool-preparation trips and budgets over 64 logs also gather with COUNT pending.
    boolean seekingWood() { return harvesting() && !layout.exact() && finishShortage == null; }

    private SupplyTrip trip;
    private Skill expedition;
    boolean ranging() { return expedition != null; }
    boolean canHandOff() {
        return trip != null && trip.request != null && !trip.stopped && !trip.paused
                && !trip.request.holding() && !trip.request.delivered()
                && trip.harvest instanceof Gather gathering && gathering.collected() == 0 && gathering.canReceiveWood();
    }

    // A measured handoff point, with no unpaid drops, assigned tree or pending courier.
    boolean canFrame() {
        return seekingWood() && trip != null && trip.request != null && !trip.stopped && !trip.paused
                && !trip.request.holding() && !trip.request.delivered()
                && trip.harvest instanceof Gather gathering && gathering.canReceiveWood();
    }

    private GalleryFrame frame;
    void frame(GalleryFrame stage) { frame = stage; }

    private java.util.function.Predicate<Blueprint.Block> owed = b -> true;
    private int rungs;

    /** A crew that takes over a stopped house brings only what is missing, and rungs to get back on its walls. */
    void remaining(java.util.function.Predicate<Blueprint.Block> cells, int ladders) {
        owed = cells;
        rungs = ladders;
    }
    void masonry(java.util.Map<Blueprint.Block, String> finishes) {
        studio = true;
        masonry = finishes;
    }
    private int floorBoards;
    private int axeStops, axeTries, picks;
    private boolean armed;
    private net.minecraft.world.phys.Vec3 crowded;
    private int shovels;
    void floor(int count) { floorBoards = count; }

    private int outstanding;
    int logsMissing() { return outstanding; }
    String missingSpecies() {
        return timber != null && timber.exact() != null ? timber.exact().missing() : null;
    }
    String shortage() {
        if (missingSpecies() == null) return StudioTimber.describe(null, outstanding);
        if (trip != null && trip.species != null && outstanding > 0)
            return StudioTimber.describe(trip.species, outstanding);
        return timber.exact().shortage();
    }

    boolean lit() { return lit; }
    HouseTimber timber() { return timber; }
    java.util.Map<Blueprint.Block, String> stone() { return stone; }
    String wood() { return wood; }

    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        // A small crew may have no volunteers. Only leave once the local search and
        // reported alternatives are exhausted and there is no pending delivery.
        if (failed instanceof SupplyTrip dry && layout.house() && !layout.exact() && dry.stopped
                && dry.logs == 0 && !scouts.getAsBoolean() && p.onGround() && Farm.ready(p)
                && TimberRange.forHouse(p, dry.species)) {
            var builder = tasks.assignedBuilder(p);
            if (builder != null) {
                stage = Stage.COUNT;
                expedition = TimberRange.supply(tasks.claims(), builder, p, dry.requested, dry.species);
                return true;
            }
        }
        if (failed == millDeposit) {
            Olympus.LOG.info("event=mill_stow_failed agent={} reason={}", p.getScoreboardName(), failed.detail());
            // Storage is optional. Recount after a closed or changed chest,
            // and let the actual crafting menu report any remaining shortage.
            if (millDoors.isEmpty() || p.getInventory().getFreeSlot() >= 0) millVisits = 4;
            return Farm.ready(p) && p.containerMenu == p.inventoryMenu;
        }
        if (failed instanceof Armory) {
            // Dense trees leave no block for the workbench. Try again at the next stop somewhere else.
            crowded = p.position();
            if (++axeTries < 3) axeStops = 1;
            Olympus.LOG.info("event=first_axe_failed agent={} at={} try={} reason={}", p.getScoreboardName(),
                    crowded, axeTries, failed.detail());
        }
        // The axe is a convenience. COUNT prices the real bag again and Gather can cut by hand.
        if (failed instanceof Armory) return Farm.ready(p) && p.onGround() && p.containerMenu == p.inventoryMenu;
        if (failed instanceof StarterDescent)
            Olympus.LOG.info("event=starter_canopy_failed agent={} at={} reason={}", p.getScoreboardName(), p.position(), failed.detail());
        return failed instanceof StarterDescent && Farm.ready(p) && p.onGround();
    }

    /** Keep any named roof, trim and wall inputs, plus one general building
     * stack of each main rock. MenuActions marks modified items as reserved. */
    static String millStack(java.util.List<CraftPlan.Stack> bag, java.util.Set<String> materials) {
        if (bag.stream().filter(CraftPlan.Stack.EMPTY::equals).count() >= 4) return null;
        var counts = GalleryRoof.counts(bag);
        String best = null;
        int largest = 63;
        for (var stack : bag) {
            String id = stack.id();
            boolean main = id.equals("cobblestone") || id.equals("cobbled_deepslate");
            if (stack.count() != 64 || !main && !TransferPlan.QUARRY.contains(id)) continue;
            if (materials.contains(id) || materials.contains(id + "_stairs") || materials.contains(id + "_slab")
                    || id.equals("cobblestone") && materials.stream().anyMatch(s -> s.startsWith("stone_brick"))) continue;
            int spare = counts.get(id) - (main ? 64 : 0);
            if (spare > largest) {
                best = id;
                largest = spare;
            }
        }
        return best;
    }

    private Skill makeMillSpace(EntityPlayerMPFake player, java.util.List<CraftPlan.Stack> bag) {
        if (millVisits >= 4 || batches <= 0 || !layout.house()) return null;
        var protectedItems = new java.util.HashSet<>(layout.local().materials().keySet());
        protectedItems.addAll(stone.values());
        protectedItems.addAll(masonry.values());
        if (requestedRoof != null) protectedItems.add(requestedRoof);
        String rock = millStack(bag, protectedItems);
        if (rock == null) return null;
        var agent = tasks.assignedBuilder(player);
        if (agent == null) return null;
        millDeposit = tasks.furnishings.donate(agent, player, tasks, new HomeChest.Gift(rock, 64), millDoors);
        if (millDeposit != null) millVisits++;
        return millDeposit;
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child == expedition) {
            expedition = null;
            timberVisits.clear();
            if (shell == null) reports.supplied();
        }
        if (child == millDeposit) millDoors.clear();
        if (shell != null && (child instanceof MaterialTrip || child instanceof Craft || child instanceof SupplyTrip))
            reports.supplied();
    }

    @Override Skill next(EntityPlayerMPFake player) {
        if (expedition != null) return expedition;
        if (!checkedCanopy && !layout.house()) {
            checkedCanopy = true;
            if (StarterDescent.stranded(player, tasks.claims()))
                return new StarterDescent(tasks.claims(), player.blockPosition());
        }
        var inventory = MenuActions.inventory(player);
        var yard = SiteSurvey.at(origin, layout, layout.center(), 0, -3);
        var furnace = SiteSurvey.at(origin, layout, layout.center() + 2, 0, -3);
        while (true) {
            // Unload before walking to the mill. A loose pickup en route can
            // fill the last slot, in which case rejoin the yard after stowing.
            if (stage == Stage.PLANKS || stage == Stage.MILL && leader && nextMill == 0
                    && player.getInventory().getFreeSlot() < 0) {
                var trip = makeMillSpace(player, inventory);
                if (trip != null) {
                    stage = Stage.PLANKS;
                    return trip;
                }
            }
            switch (stage) {
                case COUNT -> {
                    if (layout.house() && layout.exact()) {
                        // BaseProject checks every assigned item before any member starts building.
                        // A generic wood budget can consume a required post or change a mixed palette.
                        if (kit == null) kit = FrameKit.prepare(layout.cost(index, owed), inventory);
                        if (kit.shortage() != null) return fail(kit.shortage());
                        if (cut < kit.batches().size()) {
                            var batch = kit.batches().get(cut++);
                            var craft = new Craft(batch);
                            return Craft.needsTable(batch.recipe()) ? new Workbench(tasks.claims(), craft) : craft;
                        }
                        var door = layout.local().door().item();
                        wood = door.substring(0, door.length() - 5);
                        return null;
                    }
                    if (layout.house()) {
                        var cost = new java.util.HashMap<>(layout.cost(index, owed));
                        if (rungs > 0) cost.merge("ladder", rungs, Integer::sum);
                        if (leader && floorBoards > 0) {
                            shovels = inventory.stream().anyMatch(s -> s.id().endsWith("_shovel"))
                                    || inventory.stream().filter(CraftPlan.Stack.EMPTY::equals).count() < 8
                                    ? 0 : Math.ceilDiv(floorBoards, 59);
                            cost.merge(layout.wood() + "_planks", floorBoards + (shovels > 0 ? 2 + shovels : 0), Integer::sum);
                        }
                        if (frame != null) frame.credit(index, cost);
                        if (coverage >= 0) layout.cost(coverage, owed).forEach((id, qty) -> cost.merge(id, qty, Integer::sum));
                        var columns = new java.util.ArrayList<>(layout.columns(index));
                        if (coverage >= 0) columns.addAll(layout.columns(coverage));
                        if (!studio && index > 0 && layout.local().galleries() && !layout.local().lodge()
                                && (masonry.isEmpty() || requestedRoof != null)) {
                            // A small optional stone run can improve both eaves. A requested full roof is binding.
                            String rock = requestedRoof == null ? "cobblestone" : requestedRoof;
                            var planned = GalleryRoof.intent(layout, rock, requestedRoof != null);
                            int owed = GalleryRoof.shortage(planned, columns, inventory, rock);
                            if (owed > 0) {
                                var visit = tasks.furnishings.withdraw(tasks.assignedBuilder(player), player, tasks,
                                        stockVisits, new StockRun.Need(0, 0, rock, owed));
                                if (visit != null) return visit;
                            }
                            boolean pick = Excavate.pick(player, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()) >= 0;
                            if (owed > 0 && requestedRoof != null && !pick && preparations++ < 8) {
                                int boards = inventory.stream().filter(s -> s.id().endsWith("_planks") && !s.id().contains(":"))
                                        .mapToInt(CraftPlan.Stack::count).sum();
                                if (boards < 9) {
                                    int logs = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                                            .mapToInt(CraftPlan.Stack::count).sum();
                                    if (logs < 3) return new SupplyTrip(3 - logs, 0, inventory);
                                    return tasks.craft("planks", 3);
                                }
                                if (player.getInventory().countItem(Items.STICK) < 2) return tasks.craft("sticks", 1);
                                return Workshop.craft(tasks, player, net.minecraft.core.Direction.NORTH, "wooden_pickaxe", 1);
                            }
                            if (owed > 0 && pick && !searched) {
                                searched = true;
                                return new RoofTrip(new Quarry(tasks.claims(), owed, rock.equals("cobbled_deepslate")));
                            }
                            if (requestedRoof != null) {
                                if (owed > 0) return fail("bring " + owed + " more " + rock + " for this side of the roof");
                                for (var b : planned.keySet()) if (columns.contains(b.x())) cost.merge(b.item(), -1, Integer::sum);
                            }
                        }
                        if (studio) {
                            var task = priceMasonry(player, inventory, columns);
                            if (task != null || finishShortage != null) return task;
                        } else if (shell == null) stone = BayHouse.stone(layout.local(), columns, inventory);
                        stone = stone.entrySet().stream().filter(e -> owed.test(e.getKey()) && (frame == null || !frame.paid(e.getKey())))
                                .collect(java.util.stream.Collectors.toUnmodifiableMap(java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
                        if (requestedRoof != null) {
                            // Reserve the paid roof before committing any matching wall or sill accents.
                            stone = stone.entrySet().stream().filter(e -> !requestedRoof.equals(e.getValue()))
                                    .collect(java.util.stream.Collectors.toUnmodifiableMap(java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
                        }
                        if (!studio) for (var b : stone.keySet()) cost.merge(b.item(), -1, Integer::sum);
                        // Budget two sticks recipes, a pickaxe, furnace fuel and two charcoal inputs.
                        hearth = leader && layout.local().galleries() && player.getInventory().countItem(Items.TORCH)
                                < layout.local().materials().getOrDefault("torch", 0);
                        if (hearth) {
                            cost.merge(layout.wood() + "_planks", 9, Integer::sum);
                            cost.merge(StudioTimber.log(layout.wood()), 2, Integer::sum);
                        }
                        timber = layout.reserve(cost, inventory, leader);
                        if (shell != null) {
                            // Request the few logs first so the foreman can receive deliveries in the yard.
                            finishShortage = null;
                            if (!metCrew) {
                                metCrew = true;
                                if (SandCrew.needsYard(player, yard))
                                    return new WorkYard(tasks, origin, layout, 1.5);
                            }
                            if (timber.logs() == 0) {
                                int missing = cost.getOrDefault(shell, 0) - Procure.stock(player, shell);
                                if (sandCrew != null) sandCrew.need(index, missing);
                                if (missing > 0) {
                                    String grain = FieldMaterials.substitute(shell);
                                    int loose = Procure.stock(player, grain);
                                    finishShortage = missing + " " + shell;
                                    if (loose >= 4) return tasks.craft(shell, Math.min(missing, loose / 4));
                                    if (sandCrew != null && (!offered || missing < lastOffered) && Procure.stock(player, shell) > 0) {
                                        lastOffered = missing;
                                        offered = true;
                                        return sandCrew.receive(player, missing);
                                    }
                                    offered = false;
                                    return MaterialTrip.sand(tasks.claims(), player, grain, Math.min(64, 4 * missing - loose), origin);
                                }
                            }
                        }
                        if (timber.logs() > 0) {
                            var need = timber.exact() == null
                                    ? new StockRun.Need(timber.logs(), timber.boardShortage(cost, inventory), "", 0)
                                    : new StockRun.Need(0, 0, timber.exact().needs());
                            var visit = tasks.furnishings.withdraw(tasks.assignedBuilder(player), player, tasks, stockVisits, need);
                            if (visit != null) return visit;
                        }
                        batches = timber.batches();
                        var tool = firstTools(player, inventory);
                        if (tool != null) return tool;
                        if (index > 0 && layout.local().galleries() && !outfitted && timber.logs() >= 35) {
                            // Keep existing tools and enough cargo space for the timber run. COUNT
                            // reprices the actual posts and boards after any optional tool expenses.
                            int raw = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                                    .mapToInt(CraftPlan.Stack::count).sum();
                            if (inventory.stream().anyMatch(s -> s.id().endsWith("_axe"))
                                    || raw >= 3 && loggingRecipe(inventory, batches) == null) outfitted = true;
                            else if (raw >= 3 && reports.bookYard(index)) {
                                stage = Stage.AXES;
                                return new LoggingTools();
                            } else if (raw < 40) {
                                String species = missingSpecies();
                                int count = species == null ? 12 : Math.min(12, timber.exact().needs().get(StudioTimber.log(species)));
                                return new SupplyTrip(count, 0, inventory, species);
                            }
                        }
                        if (timber.exact() != null && timber.logs() > 0) {
                            var contract = timber.exact();
                            String species = contract.missing();
                            int missing = contract.needs().get(StudioTimber.log(species));
                            return new SupplyTrip(Math.min(64, missing), contract.needs().getOrDefault(species + "_planks",0),
                                    inventory, species);
                        }
                        stage = timber.logs() > 64 || shell != null && timber.logs() > 0 ? Stage.COUNT : Stage.PLANKS;
                        if (timber.logs() > 0) return new SupplyTrip(Math.min(64, timber.logs()), batches * 4, inventory);
                        continue;
                    }
                    int planks = inventory.stream().filter(s -> s.id().endsWith("_planks") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    String door = inventory.stream().map(CraftPlan.Stack::id)
                            .filter(id -> id.endsWith("_door") && !id.contains(":")).findFirst().orElse(null);
                    if (leader && door != null && planks >= needed) {
                        wood = door.substring(0, door.length() - 5);
                        lit = layout.local().light() != null && player.getInventory().countItem(Items.TORCH) > 0;
                        return null;
                    }
                    if (!leader && planks >= needed) return null;
                    int logs = inventory.stream().filter(s -> s.id().endsWith("_log") && !s.id().contains(":"))
                            .mapToInt(CraftPlan.Stack::count).sum();
                    // Table, sticks, pickaxe, door batch and one plank of furnace fuel.
                    int extras = leader ? (layout.local().light() != null ? 16 : 15) : 0;
                    batches = Math.max(0, Math.ceilDiv(needed + extras - planks, 4));
                    int missing = batches + (leader && layout.local().light() != null ? 1 : 0) - logs;
                    stage = Stage.PLANKS;
                    if (missing > 0) return new SupplyTrip(missing, Math.max(0, needed + extras - planks), inventory);
                }
                case AXES -> {
                    reports.leaveYard(index);
                    outfitted = true;
                    stage = Stage.COUNT;
                }
                case PLANKS -> {
                    stage = Stage.MILL;
                    // The last loose log or a falling sapling can change inventory during a craft.
                    if (leader && layout.house()) return new WorkYard(tasks, origin, layout, 0.6);
                }
                case MILL -> {
                    if (timber != null && timber.exact() != null) {
                        var cuts = timber.exact().milling();
                        if (nextMill < cuts.size()) return tasks.craft(cuts.get(nextMill++));
                        batches = 0;
                    }
                    stage = leader ? Stage.TABLE : layout.house() ? Stage.STICKS : Stage.DONE;
                    if (batches > 64) {
                        stage = Stage.MILL;
                        batches -= 64;
                        return tasks.craft("planks", 64);
                    }
                    if (batches > 0) return tasks.craft("planks", batches);
                }
                case TABLE -> {
                    stage = Stage.STICKS;
                    if (timber != null && !timber.table()) continue;
                    return assemble("crafting_table", 1);
                }
                case STICKS -> {
                    stage = leader ? layout.house() ? Stage.INSTALL : Stage.RETURN : Stage.DONE;
                    if (timber != null) {
                        int sticks = timber.sticks() + (hearth ? 2 : 0) + (shovels > 0 ? 1 : 0);
                        if (sticks > 0) return assemble("sticks", sticks);
                        continue;
                    }
                    return tasks.craft("sticks", 1);
                }
                case RETURN -> {
                    stage = Stage.INSTALL;
                    return new Walk(yard, 0.6);
                }
                case INSTALL -> {
                    stage = Stage.SHOVEL;
                    // A crew returning to a stopped site finds the yard workbench the first crew placed.
                    if (player.level().getBlockState(SiteSurvey.at(origin, layout, layout.center() - 2, 0, -3))
                            .is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE)) continue;
                    return tasks.place("crafting_table", SiteSurvey.at(origin, layout, layout.center() - 2, 0, -3))
                            .approachFrom(SiteSurvey.at(origin, layout, layout.center() - 1, 0, -3));
                }
                case SHOVEL -> {
                    stage = timber == null || hearth ? Stage.PICK : timber.door() ? Stage.DOOR : Stage.QUARRY;
                    if (shovels > 0) return assemble("wooden_shovel", shovels);
                }
                case PICK -> {
                    stage = hearth && !timber.door() ? Stage.QUARRY : Stage.DOOR;
                    // Whoever already carries a pickaxe may not craft a second one and needs none.
                    if (FieldTools.redundant(player, "wooden_pickaxe")) continue;
                    return assemble("wooden_pickaxe", 1);
                }
                case DOOR -> {
                    stage = Stage.QUARRY;
                    return assemble("door", 1);
                }
                case QUARRY -> {
                    var door = inventory.stream().map(CraftPlan.Stack::id)
                            .filter(id -> id.endsWith("_door") && !id.contains(":")
                                    && (!layout.lockedWood() || id.equals(layout.local().door().item()))).findFirst();
                    if (door.isEmpty()) return fail("door batch missing");
                    wood = door.get().substring(0, door.get().length() - 5);
                    if (!hearth && (layout.local().galleries() || layout.local().light() == null)) {
                        stage = Stage.DONE;
                        continue;
                    }
                    stage = Stage.HOME;
                    return new StoneSearch(tasks.quarry(8));
                }
                case HOME -> {
                    stage = noStone ? Stage.DONE : Stage.FURNACE;
                    return new Walk(yard, 0.6);
                }
                case FURNACE -> {
                    stage = Stage.SET;
                    // The first crew's yard furnace still stands at a resumed site.
                    if (player.level().getBlockState(furnace).is(net.minecraft.world.level.block.Blocks.FURNACE)) {
                        stage = Stage.SMELT;
                        continue;
                    }
                    return tasks.craft("furnace", 1);
                }
                case SET -> {
                    stage = Stage.SMELT;
                    return tasks.place("furnace", furnace)
                            .approachFrom(SiteSurvey.at(origin, layout, layout.center() + 1, 0, -3));
                }
                case SMELT -> {
                    stage = Stage.TORCH;
                    if (layout.lockedWood()) return new AtBlock(tasks.claims(), furnace,
                            new Smelt("charcoal", hearth ? 2 : 1, furnace, layout.wood()));
                    return tasks.smelt("charcoal", hearth ? 2 : 1, furnace);
                }
                case TORCH -> {
                    stage = Stage.DONE;
                    return tasks.craft("torch", hearth ? 2 : 1);
                }
                case DONE -> {
                    if (leader && layout.local().galleries()) reports.openYard();
                    lit = layout.local().light() != null && player.getInventory().countItem(Items.TORCH) > 0;
                    return null;
                }
            }
        }
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (sandCrew != null) sandCrew.need(index, 0);
        reports.leaveYard(index);
        super.stop(player);
    }

    /** Recount after every chest visit, pickup or craft. A design is never evidence of inventory. */
    private Skill priceMasonry(EntityPlayerMPFake player, java.util.List<CraftPlan.Stack> bag,
                               java.util.List<Integer> columns) {
        stone = java.util.Map.of();
        var work = new java.util.HashMap<Blueprint.Block, String>();
        masonry.forEach((b, material) -> {
            if (columns.contains(b.y() > 2 && b.x() == layout.center() ? layout.center() + 1 : layout.lowerColumn(b))
                    && owed.test(b) && (frame == null || !frame.paid(b))
                    && (requestedRoof == null || b.role() != Blueprint.Role.ROOF)) work.put(b, material);
        });
        if (work.isEmpty()) return null;
        // Do not borrow the commissioned roof's inputs or an occupied slot for a new stack of bricks.
        boolean room = bag.contains(CraftPlan.Stack.EMPTY);
        var stock = bag.stream().filter(s -> !s.id().equals(requestedRoof)).toList();
        var bid = StudioMasonry.quote(work, stock, room);
        if (room && requestedRoof == null && !bid.needs().isEmpty()) {
            var visit = tasks.furnishings.withdraw(tasks.assignedBuilder(player), player, tasks,
                    stockVisits, new StockRun.Need(0, 0, bid.needs()));
            if (visit != null) return visit;
        }
        if (!searched && bid.quarry() > 0 && requestedRoof == null && !leader) {
            int count = Math.min(12, bid.quarry());
            var quarry = tasks.quarry(count);
            if (quarry.supplied(player, count)) {
                searched = true;
                return new RoofTrip(quarry);
            }
        }
        // Panes need the crew's 3x3 table installed during framing. Save glass for that cut.
        for (var cut : new java.util.TreeMap<>(bid.crafts()).entrySet())
            if (!cut.getKey().equals("glass_pane")) return tasks.craft(cut.getKey(), Math.min(64, cut.getValue()));
        if (!bid.needs().isEmpty() || bid.cells().size() != work.size()) {
            if (room && requestedRoof == null && finishAttempts < 16) {
                var held = GalleryRoof.counts(stock);
                for (String id : java.util.List.of("glass", "stone", "cobblestone", "cobbled_deepslate",
                        "sandstone", "red_sandstone")) {
                    if (!bid.needs().containsKey(id)) continue;
                    int desired = held.getOrDefault(id, 0) + bid.needs().get(id);
                    var step = CustomSupply.fetch(tasks, tasks.assignedBuilder(player), player, id, desired, finishAttempts++);
                    if (step != null) return step;
                }
            }
            finishShortage = "need exact Studio materials " + new java.util.TreeMap<>(bid.needs());
            return fail(finishShortage);
        }
        stone = bid.cells();
        return null;
    }

    /** Every builder's first tree pays for an axe and a pickaxe, before the long order. A trip of a few logs needs none. */
    private Skill firstTools(EntityPlayerMPFake player, java.util.List<CraftPlan.Stack> bag) {
        if (timber.logs() < FirstAxe.TRIP) return null;
        if (crowded != null && player.position().distanceToSqr(crowded) < 36) return null;
        if (Armory.armed(player)) {
            armed = true;
            var pick = picks > 0 ? null : Armory.pick(tasks, player);
            if (pick != null) picks++;
            return pick;
        }
        // A wooden one is worn out after some fifty logs, and a house takes more.
        if (armed) axeStops = 0;
        armed = false;
        if (axeStops >= 2) return null;
        var axe = Armory.axe(tasks, player);
        if (axe != null) {
            axeStops = 2;
            return axe;
        }
        if (axeStops++ > 0 || !bag.contains(CraftPlan.Stack.EMPTY)) return null;
        var contract = timber.exact();
        String species = contract == null ? null : contract.missing();
        int due = species == null ? timber.logs() : contract.needs().get(StudioTimber.log(species));
        return new SupplyTrip(Math.min(FirstAxe.LOGS, due), 0, bag, species);
    }

    /** Plan just the next optional output. Assume every conversion may need its own
     * stack (different woods), and never count on consuming the last ingredient. */
    static String loggingRecipe(java.util.List<CraftPlan.Stack> stock, int milling) {
        int free = 0, sticks = 0, boards = 0;
        for (var stack : stock) {
            if (stack.equals(CraftPlan.Stack.EMPTY)) free++;
            else if (stack.id().endsWith("_axe")) return null;
            else if (stack.id().equals("stick")) sticks += stack.count();
            else if (HouseEnvelope.family(stack.id(), "_planks")) boards += stack.count();
        }
        int cargo = Math.max(1, Math.ceilDiv(milling, 16));
        int binders = sticks >= 2 ? 0 : 1;
        int logs = Math.ceilDiv(Math.max(0, 3 + binders * 2 - boards), 4);
        if (free < cargo + 1 + binders + logs) return null;
        if (logs > 0) {
            var plans = CraftPlan.prepare("planks", logs, 2, stock);
            if (plans.isEmpty() || plans.get().stream().anyMatch(plan -> plan.amount() != 4)) return null;
            return "planks";
        }
        return binders > 0 ? "sticks" : "wooden_axe";
    }

    private final class LoggingTools extends JobSteps {
        private int step;

        @Override String name() { return "equipping for the timber run"; }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            var outcome = super.tick(player);
            // A stopped walk has no pending menu action. Skip this optional detour only at
            // that checkpoint. COUNT will re-price the real bag and Gather can cut by hand.
            if (outcome != Outcome.FAILED || step != 1 || !player.onGround() || !Farm.ready(player))
                return outcome;
            Olympus.LOG.info("event=timber_tools_skipped agent={} reason=workbench_approach",
                    player.getScoreboardName());
            return Outcome.SUCCESS;
        }

        @Override Skill next(EntityPlayerMPFake player) {
            if (step++ == 0) return new WorkYard(tasks, origin, layout, 0.42, true);
            var stock = MenuActions.inventory(player);
            var recipe = loggingRecipe(stock, batches);
            if (recipe != null && step <= 6 && !FieldTools.redundant(player, recipe)) return tasks.craft(recipe, 1);
            Olympus.LOG.info("event=timber_tools agent={} axes={}", player.getScoreboardName(),
                    stock.stream().filter(s -> s.id().endsWith("_axe")).count());
            return null;
        }
    }

    // A report from the forest floor can leave the foreman on the canopy after a
    // partial descent. There is no spare leader to take over his shelter shift.
    static int timberVisitLimit(boolean house, boolean leader, int aboveYard) {
        return house ? 3 : leader && aboveYard >= 3 ? 2 : 1;
    }

    static boolean resurveyTimber(boolean openedCrown, double reportDistanceSquared) {
        // A newly opened canopy just changed the local view, even when the other
        // worker harvested beyond sight. Gather still needs its own visible target.
        return openedCrown || reportDistanceSquared < 10 * 10;
    }

    /** Follow only a reported harvest or a corner of the surveyed plot, then inventory the actual pickup. */
    private final class SupplyTrip implements Skill {
        private final Skill harvest;
        private final int requested, boards, initialLogs;
        private final String species;
        private int nextInventoryCheck;
        private WoodPool.Request request;
        private boolean paused;
        private Walk walk;
        private LoadedReturn escape;
        private BlockPos lastFooting;
        private BlockPos report;
        private int waiting;
        private int scoutWait;
        private int logs;
        private boolean stopped;
        private int settled;
        private java.util.List<CraftPlan.Stack> gathered;

        private int timberCount(java.util.List<CraftPlan.Stack> bag) {
            return bag.stream().filter(s -> HouseEnvelope.log(s.id()) && StudioTimber.accepts(s.id(), species))
                    .mapToInt(CraftPlan.Stack::count).sum();
        }

        SupplyTrip(int requested, int boards, java.util.List<CraftPlan.Stack> inventory) {
            this(requested, boards, inventory, null);
        }

        SupplyTrip(int requested, int boards, java.util.List<CraftPlan.Stack> inventory, String species) {
            this.species = species;
            this.requested = requested;
            initialLogs = timberCount(inventory);
            outstanding = requested;
            trip = this;
            this.boards = boards;
            harvest = species != null ? new Gather(tasks.claims(), requested, null).forCrew().ofWood(species)
                    : layout.local().galleries() ? new Gather(tasks.claims(), requested, null).forCrew()
                    : !layout.house() ? new Gather(tasks.claims(), requested, null).forStarter()
                    : tasks.gather(requested, null);
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (gathered != null) {
                if (!MenuActions.canUseMenu(player) || ++waiting > 60) return Outcome.FAILED;
                var now = MenuActions.inventory(player);
                if (!gathered.equals(now)) {
                    settled = 0;
                    gathered = now;
                }
                return ++settled >= 10 ? Outcome.SUCCESS : Outcome.RUNNING;
            }
            // A supplier can be knocked into a shaft or resume an interrupted
            // assignment there. Clear it before publishing a new meeting point.
            if (escape == null && walk == null && shaftExits < 2 && player.onGround()
                    && !player.blockPosition().equals(lastFooting) && Farm.ready(player)
                    && (request == null || !request.delivered() && !request.holding())
                    && (stopped || harvest instanceof Gather g && g.canReceiveWood())) {
                lastFooting = player.blockPosition().immutable();
                if (CaveAscent.minePassage(player)) {
                    shaftExits++;
                    if (request != null) request.close();
                    if (!stopped) harvest.stop(player);
                    stopped = true;
                    escape = LoadedReturn.passage(tasks, origin, true);
                }
            }
            if (escape != null) {
                var status = escape.tick(player);
                if (status == Outcome.SUCCESS) stage = Stage.COUNT;
                return status;
            }
            if (request == null) request = reports.wood.new Request(player, species);
            if (request.delivered()) {
                outstanding = 0;
                // Reprice from actual stock. Planks cannot cover the posts in a frame.
                stage = Stage.COUNT;
                return Outcome.SUCCESS;
            }
            if (request.holding()) {
                if (!paused && !stopped && !harvest.yieldForRetreat(player)) request.close();
                else {
                    paused = true;
                    return Outcome.RUNNING;
                }
            }
            paused = false;
            // A player or another worker may have dropped the missing logs directly.
            // Keep Gather's private harvest receipts separate. Recount the actual bag only
            // between trunks, never while swinging, handling a courier or waiting for drops.
            if (layout.house() && ++nextInventoryCheck >= 10 && MenuActions.canUseMenu(player)
                    && (stopped || harvest instanceof Gather gathering && gathering.canReceiveWood())) {
                nextInventoryCheck = 0;
                int gain = timberCount(MenuActions.inventory(player)) - initialLogs;
                if (gain >= requested && gain > logs) {
                    outstanding = 0;
                    stage = Stage.COUNT;
                    Olympus.LOG.info("event=timber_repriced agent={} acquired={} harvested={}",
                            player.getScoreboardName(), gain, logs);
                    return Outcome.SUCCESS;
                }
            }
            if (!stopped) {
                if ((scouts.getAsBoolean() || shell != null && ++scoutWait <= 60) && logs == 0
                        && harvest instanceof Gather gather && gather.canReceiveWood() && gather.yieldForRetreat(player)) {
                    request.post(requested, boards, true);
                    return Outcome.RUNNING;
                }
                var result = harvest.tick(player);
                if (harvest instanceof Gather gathering)
                    request.post(requested - gathering.collected(), boards, result == Outcome.RUNNING && gathering.canReceiveWood());
                if (harvest instanceof Gather gathering && gathering.collected() > logs) {
                    if (layout.house()) reports.pickup(index, player.blockPosition());
                    logs = gathering.collected();
                    outstanding = Math.max(0, requested - logs);
                }
                if (result == Outcome.RUNNING) return result;
                if (result == Outcome.SUCCESS) {
                    if (layout.house()) timberVisits.clear();
                    reports.harvested(index, player.blockPosition());
                    if (layout.house() && !leader) {
                        harvest.stop(player);
                        stopped = true;
                        gathered = MenuActions.inventory(player);
                        return Outcome.RUNNING;
                    }
                    return Outcome.SUCCESS;
                }
                if (!player.isAlive() || player.getHealth() <= 6 || player.isInLiquid()
                        || player.isOnFire() || !MenuActions.canUseMenu(player) || player.getInventory().getFreeSlot() < 0) {
                    return Outcome.FAILED;
                }
                harvest.stop(player);
                stopped = true;
                if (layout.house() && logs > 0) {
                    // The trip stopped short, but the next count can spend only logs actually in the pack.
                    timberVisits.clear();
                    stage = Stage.COUNT;
                    gathered = MenuActions.inventory(player);
                    return Outcome.RUNNING;
                }
            }
            if (walk == null) {
                request.post(requested - logs, boards, true);
                boolean house = layout.house();
                var here = player.blockPosition();
                int limit = canopyDetour ? 2 : timberVisitLimit(house, leader, here.getY() - origin.getY());
                if (timberVisits.size() >= limit || waiting++ > (house ? 180 : 500)) return Outcome.FAILED;
                if (waiting % 20 != 1) return Outcome.RUNNING;
                var suggestion = reports.suggestion(index, here, timberVisits);
                if ((house || limit > 1 && !timberVisits.isEmpty()) && (suggestion == null || timberVisits.contains(suggestion))) {
                    var tip = house ? tasks.claims().timberTip(player) : null;
                    suggestion = tip == null ? null : new BlockPos(tip.x(), tip.y(), tip.z());
                    if (waiting >= 60 && (suggestion == null || timberVisits.contains(suggestion))) {
                        // A spent grove or another player's blocked aisle is not reason to
                        // cancel the whole district. Try either end of the known work site.
                        int end = layout.local().width() - 1;
                        for (int x : new int[]{index == 2 ? end : 0, index == 2 ? 0 : end}) {
                            var yard = SiteSurvey.at(origin, layout, x, 0, layout.local().depth() - 1);
                            if (timberVisits.contains(yard) || yard.closerThan(here, 5)) continue;
                            suggestion = yard;
                            break;
                        }
                    }
                }
                if (suggestion == null || !timberVisits.add(suggestion)) return Outcome.RUNNING;
                report = suggestion;
                request.close();
                walk = new Walk(suggestion, 2.5).timberTrip(here, tasks.claims());
            }
            var result = walk.tick(player);
            if (result == Outcome.SUCCESS) stage = Stage.COUNT;
            if (result == Outcome.FAILED && walk.obstructed()
                    && player.onGround() && player.getHealth() > 6 && !player.isInLiquid() && !player.isOnFire()) {
                // The reported location may be occupied or under an impassable canopy. A nearby
                // vantage is enough for a fresh search. Credit only real inventory on recount.
                // timberVisits bounds this fallback even if the site has no remaining trees.
                if (report != null && resurveyTimber(walk.openedCrown(), report.distSqr(player.blockPosition()))) {
                    stage = Stage.COUNT;
                    Olympus.LOG.info("event=wood_report_vantage agent={} at={}", player.getScoreboardName(),
                            player.blockPosition().toShortString());
                    return Outcome.SUCCESS;
                }
                if (!layout.house()) {
                    // A worker who already inherited another wall cannot pass it
                    // back. Re-scan from the canopy, then try a different report
                    // or a surveyed corner once, with the real bag recounted.
                    var below = player.blockPosition().below();
                    if (canopyDetour || timberVisits.size() != 1 || !Sight.sees(player, below)
                            || !player.level().getBlockState(below).is(net.minecraft.tags.BlockTags.LEAVES))
                        return Outcome.FAILED;
                    canopyDetour = true;
                }
                // A pickup report is only a lead. Recheck local stock and the visible
                // forest before asking for a different stand, including small houses.
                Olympus.LOG.info("event=timber_detour agent={} at={} report={} reason={}", player.getScoreboardName(),
                        player.blockPosition().toShortString(), report.toShortString(), walk.detail());
                stage = Stage.COUNT;
                return Outcome.SUCCESS;
            }
            return result;
        }

        @Override public void stop(EntityPlayerMPFake player) {
            if (request != null) request.close();
            if (escape != null) escape.stop(player);
            if (!stopped) harvest.stop(player);
            if (walk != null) walk.stop(player);
        }

        @Override public String detail() {
            if (escape != null) return escape.detail();
            if (scouts.getAsBoolean() && !paused && logs == 0) return "waiting for the timber scouts";
            if (paused) return "waiting for the crew's wood delivery";
            if (gathered != null) return "checking collected supplies";
            if (walk != null) return "following a wood report " + walk.detail();
            return stopped && waiting <= (layout.house() ? 180 : 500)
                    && timberVisits.size() < (canopyDetour ? 2 : timberVisitLimit(layout.house(), leader, 0))
                    ? "asking the crew for a new location" : harvest.detail();
        }
    }

    private final class RoofTrip implements Skill {
        private final Quarry quarry;
        RoofTrip(Quarry quarry) { this.quarry = quarry; }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            var outcome = quarry.tick(player);
            // Only a safe, exhausted search may downgrade an optional palette. Recount paid drops next tick.
            if (outcome == Outcome.FAILED && quarry.exhausted()) return Outcome.SUCCESS;
            return outcome;
        }

        @Override public String detail() { return "gathering roof stone " + quarry.detail(); }
        @Override public void stop(EntityPlayerMPFake player) { quarry.stop(player); }
    }

    private final class StoneSearch implements Skill {
        private Quarry search;
        private int retries;
        StoneSearch(Quarry search) { this.search = search; }
        @Override public Outcome tick(EntityPlayerMPFake player) {
            // A late pickup can finish the furnace stock without another cut.
            if (search.betweenCuts() && player.getInventory().countItem(Items.COBBLESTONE) >= 8) return Outcome.SUCCESS;
            var result = search.tick(player);
            if (result == Outcome.FAILED && search.missingDrop() && retries++ < 2) {
                search.stop(player);
                int remaining = 8 - player.getInventory().countItem(Items.COBBLESTONE);
                if (remaining <= 0) return Outcome.SUCCESS;
                search = tasks.quarry(remaining);
                return Outcome.RUNNING;
            }
            if (result == Outcome.FAILED && (search.exhausted() || search.missingDrop())) {
                noStone = true;
                return Outcome.SUCCESS;
            }
            return result;
        }
        @Override public void stop(EntityPlayerMPFake player) { search.stop(player); }
        @Override public String detail() { return search.detail(); }
    }
}
