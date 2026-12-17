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

    BaseProject(MinecraftServer server, Tasks tasks, List<Agent> crew, ServerPlayer owner, ControllerLink controller,
                BlueprintLibrary.Selection selected, ProjectJournal journal, LiveSnapshot live) {
        this.journal = journal;
        this.name = selected == null ? "Starter base" : selected.name();
        this.blueprint = selected == null ? Blueprint.starter("oak") : selected.plan();
        this.layout = new BuildLayout(blueprint, selected != null);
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

    static boolean requested(String input) {
        return input.strip().toLowerCase(Locale.ROOT)
                .matches("build (?:us )?a starter (?:base|shelter)(?: before nightfall)?[.!]?");
    }

    LiveSnapshot.Project snapshot() {
        var cells = blueprint.blocks().stream().map(block -> {
            var actual = placed.stream().filter(b -> b.x() == block.x() && b.y() == block.y() && b.z() == block.z())
                    .findFirst().orElse(block);
            return new LiveSnapshot.Block(actual.x(), actual.y(), actual.z(), actual.item(), actual.role().name());
        }).toList();
        var materials = new java.util.TreeMap<String, Integer>();
        cells.forEach(block -> materials.merge(block.item(), 1, Integer::sum));
        return new LiveSnapshot.Project(name, report == null ? phase.name().toLowerCase(Locale.ROOT) : report,
                crew.stream().map(Agent::alias).toList(), placed.size(), cells.size(), origin == null ? null : origin.getX(),
                origin == null ? null : origin.getY(), origin == null ? null : origin.getZ(), materials, cells);
    }

    private void checkpoint() {
        if (origin == null || placed.isEmpty() && phase == Phase.HALTED) return;
        var cells = new ArrayList<>(blueprint.blocks());
        var verified = new ArrayList<Integer>();
        for (var actual : placed) {
            for (int i = 0; i < cells.size(); ++i) {
                var plan = cells.get(i);
                if (actual.x() == plan.x() && actual.y() == plan.y() && actual.z() == plan.z()) {
                    cells.set(i, actual);
                    verified.add(i);
                    break;
                }
            }
        }
        String state = phase == Phase.COMPLETE ? "built" : phase == Phase.HALTED ? "halted" : "building";
        journal.record(new ProjectJournal.Entry(1, name, state, origin.getX(), origin.getY(), origin.getZ(),
                blueprint.width(), blueprint.depth(), crew.stream().map(Agent::alias).toList(), cells, verified));
    }

    private void verified(Blueprint.Block block) {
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
        private int supplyTicks;
        private int relievedBy = -1;
        private final SiteSurvey survey = new SiteSurvey(layout);
        private boolean exhausted;
        private BaseSupplies supplies;
        private BuildRow build;
        private int ticks;
        private boolean ready;
        private String cause;

        Worker(int index) {
            this.index = index;
            this.columns = new ArrayList<>(layout.columns(index));
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (!active()) return fail("project halted");
            if (++ticks > 10000) return fail("project deadline");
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
                    survey.stop(player);
                    phase = Phase.SUPPLY;
                    reports.site(index, origin);
                    Olympus.LOG.info("event=site origin={} workers={}", origin.toShortString(), crew.size());
                }
                return Outcome.RUNNING;
            }
            if (phase == Phase.SUPPLY) {
                if (ready) return Outcome.RUNNING;
                if (supplies == null) {
                    survey.stop(player);
                    if (!player.onGround()) return Outcome.RUNNING;
                    supplies = new BaseSupplies(tasks, origin, layout, index, reports, extraPlanks);
                }
                ++supplyTicks;
                var result = supplies.tick(player);
                if (result != Outcome.SUCCESS) {
                    if (supplies.seekingWood() && (result == Outcome.FAILED || supplyTicks > 1350 && emptyWood(player))
                            && reassign(player)) return Outcome.RUNNING;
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
                if (index == 0) {
                    doorWood = supplies.wood();
                    lit = supplies.lit();
                }
                ready = true;
                if (++supplied == 3) {
                    if (!layout.exact()) {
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
            if (finished < index) return Outcome.RUNNING;
            if (relievedBy >= 0) return Outcome.SUCCESS;
            if (build == null) build = new BuildRow(tasks, origin, columns.get(currentColumn), layout, BaseProject.this::verified);
            var result = build.tick(player);
            if (result != Outcome.SUCCESS || currentColumn + 1 == columns.size()) return result;
            build.stop(player);
            build = null;
            currentColumn++;
            return Outcome.RUNNING;
        }

        private boolean emptyWood(EntityPlayerMPFake player) {
            return MenuActions.inventory(player).stream().noneMatch(stack -> stack.id().endsWith("_planks")
                    || stack.id().endsWith("_log"));
        }

        /** Only a completed side supplier may take on an additional wall. No items change hands. */
        private boolean reassign(EntityPlayerMPFake player) {
            if (reassigned || index == 0 || layout.exact()) return false;
            var other = members[3 - index];
            if (!other.ready) return false;
            supplies.stop(player);
            relievedBy = other.index;
            reassigned = true;
            ready = true;
            // This worker stands down as the opposite supplier returns to work. The ready count is unchanged.
            other.ready = false;
            other.supplies = null;
            other.columns.addAll(columns);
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
            if (relievedBy >= 0) return "wall reassigned to " + crew.get(relievedBy).alias();
            if (build != null) return build.detail();
            if (ready) return "waiting for team";
            if (supplies != null) return supplies.detail();
            return "surveying starter base";
        }

        @Override public void stop(EntityPlayerMPFake player) {
            survey.stop(player);
            if (supplies != null) supplies.stop(player);
            if (build != null) build.stop(player);
        }
    }
}
