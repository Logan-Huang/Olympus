package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Independent construction orders. Each active lane has exactly one owner and one task handle. */
final class DistrictJobs {
    record View(String id, String name, String kind, String status, int x, int y, int z, String direction,
                int length, List<String> workers, int completed, int total, String detail) {}
    private static final class Job {
        final UUID id = UUID.randomUUID();
        // Keep the project stable in the dashboard. Each task reports a separate experience.
        UUID running;
        final DistrictLayout.Row row;
        final String name;
        Groundworks work;
        final WorksPlan plan;
        final UUID owner;
        Agent worker, previous;
        String state = "queued", detail = "Finding a nearby builder";
        int attempts, after;
        Job(DistrictLayout.Row row, String style, UUID owner, Tasks tasks) {
            this.row = row;
            this.name = title(style,row.kind());
            this.owner = owner;
            this.plan = row.plan().styled(style);
            reset(tasks);
        }
        void reset(Tasks tasks) { work = new Groundworks(tasks.claims(),plan,row.start(),row.direction().getName()); }
        boolean closed() { return state.equals("complete") || state.equals("stopped") || state.equals("blocked"); }
        View view(Tasks tasks) {
            var start = row.start();
            return new View(id.toString(), name, row.kind(), state, start.getX(),start.getY(),start.getZ(),
                    row.direction().getName(),row.length(),worker == null ? List.of() : List.of(worker.alias()),
                    work.progress(),plan.steps().size(),worker == null ? detail : tasks.state(worker));
        }
    }

    private final List<Job> jobs = new ArrayList<>();
    private final MinecraftServer server;
    private final Tasks tasks;
    private final LiveSnapshot live;
    private DistrictReview review;
    DistrictJobs(MinecraftServer server, Tasks tasks, LiveSnapshot live) {
        this.server = server;
        this.tasks = tasks;
        this.live = live;
    }

    boolean pending() { return review != null; }
    void submit(DistrictReview request) {
        if (pending()) throw new IllegalStateException("Astra is reviewing another area.");
        review = request;
    }

    private void tell(UUID owner, String message, String status) {
        live.event(null,message,status);
        var player = owner == null ? null : server.getPlayerList().getPlayer(owner);
        if (player != null) player.sendSystemMessage(Component.literal(message));
    }

    private void poll() {
        if (review == null || !review.ready()) return;
        var request = review;
        review = null;
        var vote = request.vote();
        if (vote == null) {
            request.finish("failed","No approved district vote");
            tell(request.owner,"Astra didn't return a valid town plan. Check your design connection and allowance.","failed");
            return;
        }
        var rows = vote.groups().stream().flatMap(id -> request.layout.rows.stream().filter(r -> r.group() == id)).toList();
        try {
            admit(rows, vote.style());
        } catch (IllegalStateException unavailable) {
            request.finish("failed","Site changed");
            tell(request.owner,unavailable.getMessage(),"failed");
            return;
        }
        for (var row : rows) jobs.add(new Job(row, vote.style(),request.owner,tasks));
        request.finish("succeeded","Approved " + rows.size() + " district sections");
        Olympus.LOG.info("event=district_approved focus={} groups={} sections={}",request.layout.focus,vote.groups(),rows.size());
        tell(request.owner,"Astra planned " + rows.size() + " sections for the " + request.layout.focus
                + ". Check Projects or ask for town progress.","started");
    }

    private static String title(String style,String kind) {
        return Character.toUpperCase(style.charAt(0)) + style.substring(1) + " " + switch(kind) {
            case "road" -> "footpath";
            case "wall" -> "town wall";
            case "lamps" -> "street lights";
            default -> kind;
        };
    }

    private void admit(List<DistrictLayout.Row> rows, String style) {
        for (var row : rows) {
            if (jobs.stream().anyMatch(j -> !j.closed() && j.row.intersects(row,0)))
                throw new IllegalStateException("Another crew is building on that route.");
            for (var step : row.plan().styled(style).steps()) {
                var pos = row.start().relative(row.direction(),step.along()).relative(row.direction().getClockWise(),step.depth()).above(step.height());
                if (Protection.blocked(server.overworld(),pos) || tasks.claims().inYard(pos)
                        || tasks.claims().building(pos) || !server.overworld().isInWorldBounds(pos)
                        || !server.overworld().getWorldBorder().isWithinBounds(pos))
                    throw new IllegalStateException("The route overlaps a protected building or active construction site.");
            }
        }
        if (jobs.size()+rows.size()>64) jobs.removeIf(Job::closed);
        if (jobs.size()+rows.size()>64) throw new IllegalStateException("Finish a few active town sections first.");
    }

    String direct(Agent agent, EntityPlayerMPFake player, String kind, BlockPos pos, String direction, int length) {
        WorksPlan.create(kind,length);
        if (!WorksPlan.BEARINGS.contains(direction)) throw new IllegalArgumentException("Select a cardinal direction.");
        var row = new DistrictLayout.Row(0,kind,pos,Direction.byName(direction),length);
        admit(List.of(row), "site");
        var job = new Job(row,"site",null,tasks);
        jobs.add(job);
        assign(job,agent,player,job.work);
        return agent.alias() + " " + job.work.detail();
    }

    private void assign(Job job, Agent agent, EntityPlayerMPFake player, Skill skill) {
        job.worker = agent;
        job.state = "working";
        job.running = UUID.randomUUID();
        tasks.start(agent,player,job.running,skill,result -> {
            if (!result.id().equals(job.running)) return;
            job.running = null;
            job.worker = null;
            job.detail = result.detail();
            if (result.status().equals("succeeded") && job.work.progress() == job.plan.steps().size()) {
                job.state = "complete";
                tell(job.owner,agent.alias() + " finished the " + job.row.kind() + " at " + job.row.start().toShortString() + ".","succeeded");
            } else if (result.status().equals("cancelled")) job.state = "stopped";
            else if (job.owner != null && job.work.progress() == 0 && ++job.attempts < 4) {
                job.previous = agent;
                job.reset(tasks);
                job.state = "queued";
                job.after = server.getTickCount()+40*job.attempts;
            } else {
                job.state = "blocked";
                if (job.owner != null) tell(job.owner,job.name + " at " + job.row.start().toShortString()
                        + " needs attention. " + job.detail,"failed");
            }
        });
    }

    void tick(List<Agent> available, Function<Agent,EntityPlayerMPFake> player) {
        poll();
        if (jobs.isEmpty()) return;
        int tick = server.getTickCount();
        for (var job : jobs) {
            if (job.worker != null && job.state.equals("resupplying")) {
                var builder = player.apply(job.worker);
                if (builder != null && job.work.missing(builder) == null) job.state = "working";
            }
        }
        if (!available.isEmpty() && jobs.stream().filter(j -> j.worker != null).count() < 5) {
            for (var job : jobs) {
                if (job.closed() || job.worker != null || tick < job.after || job.owner == null) continue;
                if (jobs.stream().anyMatch(other -> other.worker != null && other.row.intersects(job.row,1))) continue;
                var choice = available.stream().filter(a -> !tasks.busy(a) && player.apply(a).blockPosition().distSqr(job.row.start()) <= 128*128)
                        .min(Comparator.comparingDouble(a -> player.apply(a).blockPosition().distSqr(job.row.start())
                                + (a.equals(job.previous) ? 10000 : 0) + (job.work.missing(player.apply(a)) == null ? 0 : 5000))).orElse(null);
                if (choice == null) continue;
                var p = player.apply(choice);
                boolean supply = job.work.missing(p) != null;
                assign(job,choice,p,new DistrictWork(tasks,choice,job.row,job.work));
                if (supply) job.state = "resupplying";
                break;
            }
        }
        live.projects(jobs.stream().map(job -> job.view(tasks)).toList());
    }

    String status() {
        long complete = jobs.stream().filter(j -> j.state.equals("complete")).count();
        long blocked = jobs.stream().filter(j -> j.state.equals("blocked")).count();
        long working = jobs.stream().filter(j -> j.worker != null).count();
        return (pending() ? "Astra is reviewing an area. " : "") + complete + "/" + jobs.size()
                + " town sections finished, " + working + " under way, " + blocked + " blocked.";
    }

    void stop(Function<Agent,EntityPlayerMPFake> player) {
        if (review != null) review.finish("cancelled","Town planning stopped");
        review = null;
        for (var job : jobs) if (!job.closed()) {
            job.state = "stopped";
            if (job.worker != null && tasks.current(job.worker,job.running)) tasks.cancel(job.worker,player.apply(job.worker));
        }
        live.projects(jobs.stream().map(job -> job.view(tasks)).toList());
    }
}
