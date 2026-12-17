package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Three workers share one surveyed site. Each carries a disjoint portion of the materials. */
final class BaseProject {
    private enum Phase { SURVEY, SUPPLY, BUILD, COMPLETE, HALTED }

    private final MinecraftServer server;
    private final Tasks tasks;
    private final ControllerLink controller;
    private final List<Agent> crew;
    private final UUID owner;
    private final long nightfall;
    private int exhaustedSurveys;
    private final String name;
    private final ProjectJournal journal;
    private final CrewReports reports;
    private BuildLayout layout;
    private final List<Blueprint.Block> placed = new ArrayList<>();
    private Blueprint blueprint;
    private Phase phase = Phase.SURVEY;
    private BlockPos origin;
    private final Worker[] members = new Worker[3];
    private boolean reassigned;
    private int supplied;
    private int finished;
    private String report;
    private String doorWood;
    private boolean lit;
    private final java.util.Set<Integer> lampColumns = new java.util.HashSet<>();
    private final java.util.Set<Integer> foremanLamps = new java.util.HashSet<>();
    private int spareTorches;
    private boolean waitingForVerandas;

    BaseProject(MinecraftServer server, Tasks tasks, List<Agent> crew, ServerPlayer owner, ControllerLink controller,
                BlueprintLibrary.Selection selected, ProjectJournal journal, LiveSnapshot live) {
        this.journal = journal;
        this.name = selected == null ? "Starter base" : selected.name();
        this.blueprint = selected == null ? Blueprint.starter("oak") : selected.plan();
        this.layout = new BuildLayout(blueprint, selected != null && !blueprint.house());
        if (!layout.supported()) throw new IllegalArgumentException("Unsupported work layout. See the preview rules.");
        this.controller = controller;
        this.server = server;
        this.tasks = tasks;
        this.crew = List.copyOf(crew);
        this.owner = owner == null ? null : owner.getUUID();
        this.reports = new CrewReports(server, live, crew, this.owner);
        long time = server.overworld().getOverworldClockTime();
        nightfall = time - Math.floorMod(time, 24000) + 12000;
    }

    static boolean requested(String input) { return ChatIntent.starter(input); }

    private record Progress(List<Blueprint.Block> cells, List<Integer> verified) {}

    private Progress progress() {
        var built = new java.util.HashMap<Long, Blueprint.Block>();
        for (var b : placed) built.put(BlockPos.asLong(b.x(), b.y(), b.z()), b);
        var cells = new ArrayList<>(blueprint.blocks());
        var verified = new ArrayList<Integer>();
        for (int i = 0; i < cells.size(); ++i) {
            var block = cells.get(i);
            var actual = built.get(BlockPos.asLong(block.x(), block.y(), block.z()));
            if (actual != null) {
                cells.set(i, actual);
                verified.add(i);
            }
        }
        return new Progress(cells, verified);
    }

    LiveSnapshot.Project snapshot() {
        var progress = progress();
        var cells = progress.cells().stream().map(b ->
                new LiveSnapshot.Block(b.x(), b.y(), b.z(), b.item(), b.role().name())).toList();
        var materials = new java.util.TreeMap<String, Integer>();
        cells.forEach(block -> materials.merge(block.item(), 1, Integer::sum));
        return new LiveSnapshot.Project(name, report == null ? phase.name().toLowerCase(Locale.ROOT) : report,
                crew.stream().map(Agent::alias).toList(), progress.verified().size(), cells.size(),
                origin == null ? null : origin.getX(), origin == null ? null : origin.getY(),
                origin == null ? null : origin.getZ(), materials, cells, progress.verified(), blueprint.automatic());
    }

    private void checkpoint() {
        if (origin == null || placed.isEmpty() && phase == Phase.HALTED) return;
        var progress = progress();
        String state = phase == Phase.COMPLETE ? "built" : phase == Phase.HALTED ? "halted" : "building";
        journal.record(new ProjectJournal.Entry(1, name, state, origin.getX(), origin.getY(), origin.getZ(),
                blueprint.width(), blueprint.depth(), crew.stream().map(Agent::alias).toList(), progress.cells(), progress.verified()));
    }

    private void verified(int index, Blueprint.Block block) {
        if (layout.house()) {
            var planned = blueprint.blocks().stream().filter(b -> b.x() == block.x() && b.y() == block.y()
                    && b.z() == block.z()).findFirst().orElseThrow();
            if (!planned.item().equals(block.item())) reports.material(index, planned.item(), block.item());
        }
        placed.add(block);
        if (placed.size() % 4 == 0) checkpoint();
    }

    boolean active() { return phase != Phase.HALTED && phase != Phase.COMPLETE; }

    String status() {
        String site = origin == null ? "" : " at " + origin.toShortString();
        return name + " " + (report == null ? phase.name().toLowerCase(Locale.ROOT) : report)
                + " | " + placed.size() + "/" + blueprint.blocks().size() + " placements" + site;
    }

    Skill member(Agent agent) {
        int index = crew.indexOf(agent);
        return members[index] = new Worker(index);
    }

    void finished(Tasks.Completion result) {
        if (!active()) return;
        if (!result.status().equals("succeeded")) {
            phase = Phase.HALTED;
            report = "halted by " + result.agent().alias() + " " + result.status() + " " + result.detail();
        } else if (++finished == 3) {
            if (placed.size() != blueprint.blocks().size()) {
                phase = Phase.HALTED;
                report = "incomplete inventory or placement evidence";
            } else {
                phase = Phase.COMPLETE;
                report = "built " + (lit ? "with a torch" : "without lighting")
                        + (server.overworld().getOverworldClockTime() < nightfall ? " before nightfall" : " after dusk");
            }
        } else return;
        checkpoint();
        Olympus.LOG.info("event=project_end result={}", status());
        if (controller != null && origin != null) {
            for (var agent : crew) {
                controller.experience(agent, UUID.randomUUID(), "construction",
                        phase == Phase.COMPLETE ? "succeeded" : result.status().equals("cancelled") ? "cancelled" : "failed",
                        status(), "minecraft:overworld", origin,
                        crew.stream().filter(other -> !other.equals(agent)).map(Agent::id).toList());
            }
        }
        var player = owner == null ? null : server.getPlayerList().getPlayer(owner);
        if (player != null) player.sendSystemMessage(Component.literal(status()));
    }

    private final class Worker implements Skill {
        private final int index;
        private final List<Integer> columns;
        private int currentColumn;
        private int extraPlanks;
        private int coverage = -1;
        private int supportWait;
        private int supplyTicks;
        private Walk returnTrip;
        private boolean returned;
        private int retreats;
        private int relievedBy = -1;
        private final SiteSurvey survey = new SiteSurvey(layout);
        private boolean exhausted;
        private BaseSupplies supplies;
        private BuildRow build;
        private HouseWork preparation;
        private HousePalette palette;
        private HouseWork roof;
        private LadderAccess access;
        private VerandaLights lighting;
        private int ticks;
        private boolean ready;
        private String cause;

        Worker(int index) {
            this.index = index;
            this.columns = new ArrayList<>(layout.columns(index));
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (!active()) return fail("project halted");
            if (++ticks > (layout.local().lodge() ? 56000 : 10000)) return fail("project deadline");
            if (phase == Phase.SURVEY) {
                if (ticks < 25 * index || exhausted) return Outcome.RUNNING;
                var result = survey.tick(player);
                if (result == Outcome.FAILED) {
                    exhausted = true;
                    survey.stop(player);
                    if (++exhaustedSurveys == crew.size()) return fail(survey.detail());
                    return Outcome.RUNNING;
                }
                if (result == Outcome.SUCCESS) {
                    origin = survey.origin();
                    if (layout.house()) {
                        blueprint = survey.plan();
                        layout = new BuildLayout(blueprint, false);
                    }
                    survey.stop(player);
                    phase = Phase.SUPPLY;
                    reports.site(index, origin, (int) blueprint.blocks().stream().filter(b -> b.y() == -1).count());
                    Olympus.LOG.info("event=site origin={} workers={}", origin.toShortString(), crew.size());
                }
                return Outcome.RUNNING;
            }
            if (phase == Phase.SUPPLY) {
                if (ready) return waitForCrew(player);
                endReturnTrip(player);
                if (supplies == null) {
                    survey.stop(player);
                    if (!player.onGround()) return Outcome.RUNNING;
                    supplies = new BaseSupplies(tasks, origin, layout, index, reports, extraPlanks, coverage);
                }
                ++supplyTicks;
                var result = supplies.tick(player);
                if (result != Outcome.SUCCESS) {
                    if (supplies.seekingWood() && (result == Outcome.FAILED || supplyTicks > 1350 && emptyWood(player))
                            && reassign(player)) return Outcome.RUNNING;
                    if (result == Outcome.FAILED && supplies.seekingWood() && layout.house()
                            && !layout.local().tower() && index > 0 && !reassigned && !members[0].ready
                            && ++supportWait <= 600) return Outcome.RUNNING;
                    return result;
                }
                if (layout.exact()) {
                    var stock = new java.util.HashMap<String, Integer>();
                    MenuActions.inventory(player).forEach(stack -> stock.merge(stack.id(), stack.count(), Integer::sum));
                    for (var need : layout.cost(index).entrySet()) {
                        int missing = need.getValue() - stock.getOrDefault(need.getKey(), 0);
                        if (missing > 0) return fail("exact plan needs " + missing + " more " + need.getKey());
                    }
                }
                if (index == 0 && coverage < 0) {
                    doorWood = supplies.wood();
                    lit = supplies.lit();
                }
                if (layout.local().lodge()) {
                    int torches = player.getInventory().countItem(net.minecraft.world.item.Items.TORCH);
                    for (var b : layout.local().blocks()) {
                        if (b.role() == Blueprint.Role.LIGHT && columns.contains(b.x()) && torches > 0) {
                            lampColumns.add(b.x());
                            torches--;
                        }
                    }
                    if (index == 0) spareTorches = torches;
                }
                ready = true;
                if (++supplied == 3) {
                    if (layout.local().lodge()) {
                        for (var b : layout.local().blocks()) {
                            if (b.role() == Blueprint.Role.LIGHT && b.z() == 0 && spareTorches > 0 && lampColumns.add(b.x())) {
                                foremanLamps.add(b.x());
                                spareTorches--;
                            }
                        }
                        blueprint = blueprint.litColumns(lampColumns);
                        layout = new BuildLayout(blueprint, false);
                        lit = !lampColumns.isEmpty();
                    }
                    if (!layout.exact() && !layout.house()) {
                        blueprint = Blueprint.starter(doorWood, lit);
                        layout = new BuildLayout(blueprint, false);
                    }
                    reports.ready(index, lit);
                    phase = Phase.BUILD;
                    checkpoint();
                }
                return Outcome.RUNNING;
            }
            // Stagger approaches so that no worker crosses another builder's jump path.
            if (finished + (waitingForVerandas ? 1 : 0) < index) return waitForCrew(player);
            endReturnTrip(player);
            if (index == 0 && waitingForVerandas) {
                if (finished < 2) return Outcome.RUNNING;
                if (lighting == null) lighting = new VerandaLights(tasks, layout, origin, foremanLamps, this::placedBlock);
                return lighting.tick(player);
            }
            if (relievedBy >= 0) return Outcome.SUCCESS;
            if (layout.house()) {
                if (preparation == null) preparation = new HouseWork(tasks, layout, origin, this::placedBlock,
                        index, supplies.timber(), false);
                if (!preparation.done()) {
                    var state = preparation.tick(player);
                    return state == Outcome.FAILED ? state : Outcome.RUNNING;
                }
                if (palette == null) {
                    palette = HousePalette.plan(layout.local(), columns, MenuActions.inventory(player));
                }
                // Enter through the unfinished side, climb the new ladder, roof the lookout, then close that wall.
                if (layout.local().tower() && index == 2 && currentColumn == columns.size() - 1) {
                    if (access == null) access = new LadderAccess(tasks, layout, origin, this::placedBlock);
                    if (!access.done()) return progress(access.tick(player));
                    if (roof == null) roof = new HouseWork(tasks, layout, origin, this::placedBlock,
                            index, supplies.timber(), true);
                    if (!roof.done()) return progress(roof.tick(player));
                }
                if (currentColumn == columns.size()) {
                    if (index == 0 && coverage < 0) return finishStructure();
                    if (roof == null) roof = new HouseWork(tasks, layout, origin, this::placedBlock,
                            coverage < 0 ? index : coverage, supplies.timber(), true);
                    var result = roof.tick(player);
                    return result == Outcome.SUCCESS ? finishStructure() : result;
                }
            }
            if (build == null) build = new BuildRow(tasks, origin, columns.get(currentColumn), layout, palette, this::placedBlock, foremanLamps);
            var result = build.tick(player);
            if (result != Outcome.SUCCESS || !layout.house() && currentColumn + 1 == columns.size()) return result;
            build.stop(player);
            build = null;
            currentColumn++;
            return Outcome.RUNNING;
        }

        // Long timber trips can leave helpers in the forest through nightfall. Follow the
        // surveyed rotation back to separate ends of the yard while the foreman works.
        private Outcome waitForCrew(EntityPlayerMPFake player) {
            if (!layout.local().lodge() || index == 0 || relievedBy >= 0 || returned) return Outcome.RUNNING;
            if (returnTrip == null) {
                var corner = SiteSurvey.at(origin, layout, index == 1 ? 1 : layout.local().width() - 2, 0, -3);
                if (player.blockPosition().distSqr(corner) <= 100) {
                    returned = true;
                    return Outcome.RUNNING;
                }
                returnTrip = new Walk(corner, 1.25);
            }
            // If blocked, the normal approach to the workbench can still try another aisle.
            if (returnTrip.tick(player) != Outcome.RUNNING) {
                endReturnTrip(player);
                returned = true;
            }
            return Outcome.RUNNING;
        }

        private void endReturnTrip(EntityPlayerMPFake player) {
            if (returnTrip != null) returnTrip.stop(player);
            returnTrip = null;
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake player) {
            if (!active() || !layout.local().lodge() || retreats >= 12 || player.getHealth() <= 8) return false;
            if (phase == Phase.SUPPLY && !ready && (supplies == null || supplies.harvesting())) {
                // Abort a partial swing or search. Recalculate the deficit from the real inventory.
                if (supplies != null) supplies.stop(player);
                supplies = null;
            } else if (!(phase == Phase.SUPPLY && ready || phase == Phase.BUILD &&
                    (preparation == null || index == 0 && waitingForVerandas && lighting == null))) {
                return false;
            }
            endReturnTrip(player);
            returned = false;
            retreats++;
            return true;
        }

        private Outcome finishStructure() {
            if (index != 0 || foremanLamps.isEmpty()) return Outcome.SUCCESS;
            waitingForVerandas = true;
            return Outcome.RUNNING;
        }

        private void placedBlock(Blueprint.Block block) { verified(index, block); }

        private boolean emptyWood(EntityPlayerMPFake player) {
            return MenuActions.inventory(player).stream().noneMatch(stack -> stack.id().endsWith("_planks")
                    || stack.id().endsWith("_log"));
        }

        private Outcome progress(Outcome result) { return result == Outcome.FAILED ? result : Outcome.RUNNING; }

        /** The foreman can take on one pitched side after finishing the table. No items change hands. */
        private boolean reassign(EntityPlayerMPFake player) {
            if (reassigned || index == 0 || layout.exact() || layout.local().tower()) return false;
            var other = members[layout.house() ? 0 : 3 - index];
            if (!other.ready) return false;
            supplies.stop(player);
            relievedBy = other.index;
            reassigned = true;
            ready = true;
            // This worker stands down as the opposite supplier returns to work. The ready count is unchanged.
            other.ready = false;
            other.supplies = null;
            other.columns.addAll(columns);
            if (layout.house()) other.coverage = index;
            other.extraPlanks = layout.plankCount(index);
            reports.cover(other.index, index);
            Olympus.LOG.info("event=project_reassigned from={} to={} extraBoards={}", crew.get(index).alias(),
                    crew.get(other.index).alias(), other.extraPlanks);
            return true;
        }

        private Outcome fail(String message) {
            cause = message;
            return Outcome.FAILED;
        }

        @Override public String skillName() { return relievedBy >= 0 ? "coordination" : "building"; }

        @Override public String detail() {
            if (cause != null) return cause;
            if (returnTrip != null) return "returning to the lodge yard, " + returnTrip.detail();
            if (lighting != null) return lighting.detail();
            if (index == 0 && waitingForVerandas) return "waiting to light the verandas";
            if (relievedBy >= 0) return "wall reassigned to " + crew.get(relievedBy).alias();
            if (supportWait > 0 && supportWait <= 600) return "requesting help with timber";
            if (access != null && !access.done()) return access.detail();
            if (roof != null && !roof.done()) return roof.detail();
            if (preparation != null && !preparation.done()) return preparation.detail();
            if (build != null) return build.detail();
            if (ready) return currentColumn == columns.size() ? "construction complete" : "waiting for team";
            if (supplies != null) return supplies.detail();
            if (phase == Phase.SUPPLY) return "checking supplies";
            return layout.house() ? "surveying " + name : "surveying starter base";
        }

        @Override public void stop(EntityPlayerMPFake player) {
            survey.stop(player);
            if (supplies != null) supplies.stop(player);
            if (build != null) build.stop(player);
            if (preparation != null) preparation.stop(player);
            if (roof != null) roof.stop(player);
            if (access != null) access.stop(player);
            endReturnTrip(player);
            if (lighting != null) lighting.stop(player);
        }
    }
}
