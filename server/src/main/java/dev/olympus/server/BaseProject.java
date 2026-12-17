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
    private final SiteSurvey survey = new SiteSurvey();
    private final List<Blueprint.Block> placed = new ArrayList<>();
    private Blueprint blueprint = Blueprint.starter("oak");
    private Phase phase = Phase.SURVEY;
    private BlockPos origin;
    private int supplied;
    private int finished;
    private String report;
    private String doorWood;
    private boolean lit;

    BaseProject(MinecraftServer server, Tasks tasks, List<Agent> crew, ServerPlayer owner, ControllerLink controller) {
        this.controller = controller;
        this.server = server;
        this.tasks = tasks;
        this.crew = List.copyOf(crew);
        this.owner = owner == null ? null : owner.getUUID();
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
        return new LiveSnapshot.Project("Starter base", report == null ? phase.name().toLowerCase(Locale.ROOT) : report,
                crew.stream().map(Agent::alias).toList(), placed.size(), cells.size(), origin == null ? null : origin.getX(),
                origin == null ? null : origin.getY(), origin == null ? null : origin.getZ(), materials, cells);
    }

    boolean active() { return phase != Phase.HALTED && phase != Phase.COMPLETE; }

    String status() {
        String site = origin == null ? "" : " at " + origin.toShortString();
        return "Starter base " + (report == null ? phase.name().toLowerCase(Locale.ROOT) : report)
                + " | " + placed.size() + "/" + blueprint.blocks().size() + " placements" + site;
    }

    Skill member(Agent agent) { return new Worker(crew.indexOf(agent)); }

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
                report = "built " + (lit ? "with a torch" : "without lighting, no exposed stone")
                        + (server.overworld().getOverworldClockTime() < nightfall ? " before nightfall" : " after dusk");
            }
        } else return;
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
        private final int column;
        private BaseSupplies supplies;
        private BuildRow build;
        private int ticks;
        private boolean ready;
        private String cause;

        Worker(int index) {
            this.index = index;
            this.column = switch (index) {
                case 0 -> 1;
                case 1 -> 0;
                case 2 -> 2;
                default -> throw new IllegalArgumentException("Unassigned worker");
            };
        }

        @Override public Outcome tick(EntityPlayerMPFake player) {
            if (!active()) return fail("project halted");
            if (++ticks > 10000) return fail("project deadline");
            if (phase == Phase.SURVEY) {
                if (index != 0) return Outcome.RUNNING;
                var result = survey.tick(player);
                if (result == Outcome.FAILED) return fail(survey.detail());
                if (result == Outcome.SUCCESS) {
                    origin = survey.origin();
                    phase = Phase.SUPPLY;
                    Olympus.LOG.info("event=site origin={} workers={}", origin.toShortString(), crew.size());
                }
                return Outcome.RUNNING;
            }
            if (phase == Phase.SUPPLY) {
                if (ready) return Outcome.RUNNING;
                if (supplies == null) supplies = new BaseSupplies(tasks, origin, index == 0);
                var result = supplies.tick(player);
                if (result != Outcome.SUCCESS) return result;
                if (index == 0) {
                    doorWood = supplies.wood();
                    lit = supplies.lit();
                }
                ready = true;
                if (++supplied == 3) {
                    blueprint = Blueprint.starter(doorWood, lit);
                    phase = Phase.BUILD;
                }
                return Outcome.RUNNING;
            }
            // Stagger approaches so that no worker crosses another builder's jump path.
            if (finished < index) return Outcome.RUNNING;
            if (build == null) build = new BuildRow(tasks, origin, column, blueprint, placed::add);
            return build.tick(player);
        }

        private Outcome fail(String message) {
            cause = message;
            return Outcome.FAILED;
        }

        @Override public String detail() {
            if (cause != null) return cause;
            if (build != null) return build.detail();
            if (ready) return "waiting for team";
            if (supplies != null) return supplies.detail();
            return "surveying starter base";
        }

        @Override public void stop(EntityPlayerMPFake player) {
            if (supplies != null) supplies.stop(player);
            if (build != null) build.stop(player);
        }
    }
}
