package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** One owner for every player's inputs. Task IDs survive the request/response boundary. */
final class Tasks {
    record Completion(UUID id, Agent agent, String status, String detail) {}
    private record Job(UUID id, ResourceKey<Level> dimension, Skill skill, Consumer<Completion> callback) {}
    private final LiveSnapshot live;
    private final ControllerLink controller;
    Tasks(LiveSnapshot live, ControllerLink controller, ProjectJournal journal) {
        this.claims = new Claims(journal);
        this.live = live;
        this.controller = controller;
    }

    private final Claims claims;
    private final StorageLedger storage = new StorageLedger();
    private final Map<Agent, Job> jobs = new HashMap<>();
    private final Map<Agent, String> last = new HashMap<>();

    Skill gather(int count, BlockPos pos) {
        return new Gather(claims, count, pos);
    }

    Skill nearbyWood(int count) { return new Gather(claims, count, null, 16); }

    Skill forage(Agent agent, EntityPlayerMPFake player, int count, int failures) {
        var server = player.level().getServer();
        if (player.level() != server.overworld()) return nearbyWood(count);
        var tip = claims.timberTip(player);
        int range = GroveMemory.radius(agent.slot(), failures);
        if (range == 16) return nearbyWood(count);
        var home = player.blockPosition().immutable();
        var goal = tip == null ? null : new BlockPos(tip.x(), tip.y(), tip.z());
        var trip = new Gather(claims, count, null, goal == null ? range : 16);
        return new JobSteps() {
            int stage;
            @Override String name() { return goal == null ? "scouting for wood" : "checking a shared timber site"; }
            @Override public String skillName() { return "forage"; }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (stage == 0) {
                    stage++;
                    if (goal != null) return new Walk(goal, 3.5);
                }
                if (stage++ == 1) return trip;
                if (stage == 3 && actor.position().distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(home)) > 64) {
                    return new Walk(home, 2.5);
                }
                return null;
            }
        };
    }

    Skill works(WorksPlan plan, BlockPos pos, String bearing) {
        return new Groundworks(claims, plan, pos, bearing);
    }

    Skill farm(BlockPos pos) { return new Farm(claims, pos); }
    Skill feed(BlockPos pos) { return new Feed(claims, pos); }

    Quarry quarry(int count) { return new Quarry(claims, count); }

    Skill craft(String recipe, int times) {
        var craft = new Craft(recipe, times);
        return Craft.needsTable(recipe) ? new Workbench(claims, craft) : craft;
    }

    Skill smelt(String recipe, int times, BlockPos furnace) {
        return new AtBlock(claims, furnace, new Smelt(recipe, times, furnace));
    }

    Skill assistedCraft(EntityPlayerMPFake player, String recipe, int times) {
        var requested = craft(recipe, times);
        if (times > 16 || !java.util.Set.of("crafting_table", "sticks", "planks").contains(recipe)) return requested;
        int boards = 0;
        int logs = 0;
        for (var stack : MenuActions.inventory(player)) {
            if (stack.id().contains(":")) continue;
            if (stack.id().endsWith("_planks")) boards += stack.count();
            if (stack.id().endsWith("_log")) logs += stack.count();
        }
        int needed = times * (recipe.equals("crafting_table") ? 4 : 2);
        int batches = recipe.equals("planks") ? times : Math.ceilDiv(Math.max(needed - boards, 0), 4);
        int missing = batches - logs;
        if (batches == 0 || missing <= 0 && recipe.equals("planks")) return requested;
        return new JobSteps() {
            int step;
            @Override public String skillName() { return "craft"; }
            @Override String name() { return "preparing " + recipe; }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (step == 0) {
                    step++;
                    if (missing > 0) return nearbyWood(missing);
                }
                if (step == 1) {
                    step++;
                    if (!recipe.equals("planks")) return craft("planks", batches);
                }
                return step++ == 2 ? requested : null;
            }
        };
    }

    Skill sleep(BlockPos bed) {
        return new AtBlock(claims, bed, new Sleep(bed));
    }

    Skill transfer(String item, int count, boolean deposit, BlockPos chest) {
        return new AtBlock(claims, chest, new Transfer(item, count, deposit, chest, storage));
    }

    StorageLedger storage() { return storage; }

    Handoff share(String item, int count, BlockPos chest) {
        return new Handoff(claims, storage, item, count, chest);
    }

    Skill checkEntrance(BlockPos pos) {
        return new DoorCheck(claims, pos);
    }

    Place place(String name, BlockPos pos) {
        return new Place(claims, name, pos);
    }

    Skill follow(EntityPlayerMPFake player, String name) {
        var follow = new Follow(player, player.level().getServer().getPlayerList().getPlayerByName(name));
        return new Skill() {
            private String detail = "following " + follow.name();

            @Override public Outcome tick(EntityPlayerMPFake walker) {
                return switch (follow.tick(walker)) {
                    case NEARBY, WALKING -> Outcome.RUNNING;
                    case LOST -> fail("lost target");
                    case TIMEOUT -> fail("timeout");
                    case STUCK, UNREACHABLE -> fail("unreachable");
                    case UNSAFE -> fail("unsafe");
                };
            }

            private Outcome fail(String cause) {
                detail = "follow " + cause;
                return Outcome.FAILED;
            }

            @Override public void stop(EntityPlayerMPFake walker) { Survival.inputs(walker).stopAll(); }
            @Override public String detail() { return detail; }
        };
    }

    void start(Agent agent, EntityPlayerMPFake player, UUID id, Skill skill, Consumer<Completion> callback) {
        cancel(agent, player);
        last.remove(agent);
        jobs.put(agent, new Job(id, player.level().dimension(), skill, callback));
        live.event(agent, skill.detail(), "started");
        Olympus.LOG.info("event=task_start id={} agent={} task={}", id, agent.alias(), skill.detail());
    }

    int activeCount() { return jobs.size(); }

    boolean busy(Agent agent) {
        return jobs.containsKey(agent);
    }

    String skill(Agent agent) {
        var job = jobs.get(agent);
        return job == null ? "idle" : job.skill().skillName();
    }

    String state(Agent agent) {
        var job = jobs.get(agent);
        return job == null ? "idle" : job.skill().detail();
    }

    String report(Agent agent) {
        return busy(agent) ? state(agent) : last.getOrDefault(agent, "idle");
    }

    void tick(Agent agent, EntityPlayerMPFake player) {
        var job = jobs.get(agent);
        if (job == null) return;
        if (job.dimension() != player.level().dimension() || Protection.blocked(player.level(), player.blockPosition())) {
            finish(agent, player, "failed", "dimension changed or inside protected area");
            return;
        }
        try {
            var result = job.skill().tick(player);
            if (result != Skill.Outcome.RUNNING) {
                finish(agent, player, result == Skill.Outcome.SUCCESS ? "succeeded" : "failed", job.skill().detail());
            }
        } catch (RuntimeException e) {
            Olympus.LOG.error("event=task_error agent={} id={}", agent.alias(), job.id(), e);
            finish(agent, player, "failed", "unexpected interaction error");
        }
    }

    UUID yieldForRetreat(Agent agent, EntityPlayerMPFake player) {
        var job = jobs.get(agent);
        if (job == null || job.dimension() != player.level().dimension() || !job.skill().yieldForRetreat(player)) return null;
        Survival.inputs(player).stopAll();
        live.event(agent, "Taking cover before resuming work", "paused");
        Olympus.LOG.info("event=task_yield agent={} id={} cause=retreat", agent.alias(), job.id());
        return job.id();
    }

    boolean current(Agent agent, UUID id) {
        var job = jobs.get(agent);
        return id != null && job != null && id.equals(job.id());
    }

    void cancel(Agent agent, EntityPlayerMPFake player) {
        finish(agent, player, "cancelled", state(agent));
        Survival.inputs(player).stopAll();
    }

    private void finish(Agent agent, EntityPlayerMPFake player, String status, String detail) {
        var job = jobs.remove(agent);
        if (job == null) return;
        try {
            job.skill().stop(player);
        } catch (RuntimeException e) {
            Olympus.LOG.error("event=cleanup_error agent={} id={}", agent.alias(), job.id(), e);
        } finally {
            claims.release(job.skill());
            Survival.inputs(player).stopAll();
        }
        last.put(agent, status + " " + detail);
        live.event(agent, detail, status);
        if (controller != null) controller.experience(agent, job.id(), job.skill().skillName(), status, detail,
                player.level().dimension().identifier().toString(), player.blockPosition(), java.util.List.of());
        Olympus.LOG.info("event=task_end agent={} id={} status={} detail={}", agent.alias(), job.id(), status, detail);
        job.callback().accept(new Completion(job.id(), agent, status, detail));
    }
}
