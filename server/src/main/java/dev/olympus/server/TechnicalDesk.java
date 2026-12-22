package dev.olympus.server;

import dev.olympus.server.TechBuild.SpawnerFarm;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One technical preview at a time. A model, the desktop or a console operator proposes a canonical
 * code. The owner reviews the generated plan and approves it before any file is written. Approval
 * exports a Sponge schematic into the blueprint folder for the survival schematic builder.
 * Server thread only, except the file write, which runs on its own virtual thread.
 */
final class TechnicalDesk {
    static final int PREVIEW_BLOCKS = 12_000;

    record Spawner(String dimension, int x, int y, int z, String mob, String witness, long tick) {}
    record Mark(String kind, int x, int y, int z) {}
    record Preview(String code, String title, String kind, int width, int height, int depth, List<LiveSnapshot.Block> blocks,
                   Map<String, Integer> materials, List<Mark> marks, List<String> notes, Integer x, Integer y, Integer z,
                   String meet, boolean approved, String file) {}
    record View(String status, Preview preview, List<Spawner> spawners, List<String> kinds) {}

    private record Active(TechPlan plan, BlockPos origin, boolean approved, String file) {}

    static final List<String> KINDS = List.of("creeper_farm", "spawner_xp", "cane_farm", "cobble_generator");

    private final Path config;
    private Active active;
    private Active approved;
    private volatile String status = "No technical build previewed";
    private volatile long revision;

    private synchronized long bump(String next) {
        status = next;
        return ++revision;
    }

    TechnicalDesk(Path config) { this.config = config; }

    /** Strictly parses the code and resolves a spawner anchor against the crew's sightings. */
    String preview(MinecraftServer server, String code) {
        var build = TechBuild.parse(code);
        BlockPos origin = null;
        if (build instanceof SpawnerFarm farm) {
            var known = KnownSpawners.of(server);
            KnownSpawners.Sighting sighting;
            if (farm.spawner() == null) {
                sighting = known.latest(server.overworld().dimension().identifier().toString(), farm.mob().id());
                if (sighting == null) throw new IllegalStateException("Nobody has seen a " + farm.mob().id() + " spawner yet");
            } else {
                var at = new BlockPos(farm.spawner().x(), farm.spawner().y(), farm.spawner().z());
                sighting = known.at(server.overworld().dimension().identifier().toString(), at);
                if (sighting == null) throw new IllegalStateException("Nobody has seen a spawner at " + at.toShortString());
                if (!sighting.mob().equals(farm.mob().id()))
                    throw new IllegalStateException("That spawner shows a " + sighting.mob() + ", not a " + farm.mob().id());
            }
            build = farm.at(new TechBuild.Anchor(sighting.x(), sighting.y(), sighting.z()));
            var plan = TechDesigns.plan(build);
            var mark = plan.mark("spawner");
            origin = sighting.pos().offset(-mark.x(), -mark.y(), -mark.z());
            if (origin.getY() < -64 || origin.getY() + plan.height() > 320)
                throw new IllegalStateException("The farm would leave the world height");
            active = new Active(plan, origin, false, null);
        } else {
            active = new Active(TechDesigns.plan(build), null, false, null);
        }
        bump("Previewing " + active.plan().title());
        Olympus.LOG.info("event=technical_preview code={} blocks={}", active.plan().code(), active.plan().cells().size());
        return receipt(active.plan(), origin);
    }

    static String receipt(TechPlan plan, BlockPos origin) {
        var text = new StringBuilder("Technical · ").append(plan.title()).append(" · ")
                .append(plan.width()).append('×').append(plan.depth()).append('×').append(plan.height());
        int shown = 0;
        for (var e : plan.materials().entrySet()) {
            if (shown++ == 0) text.append(" · needs ");
            else if (shown > 6) { text.append(" and more"); break; }
            else text.append(", ");
            text.append(e.getValue()).append(' ').append(e.getKey().replace('_', ' '));
        }
        if (origin != null) text.append(" · at ").append(origin.toShortString());
        return text.append(". Review the plan in Projects before approving it.").toString();
    }

    /** Writes the approved plan as a Sponge v3 schematic. Overwrites only its own code-derived file. */
    String approve() {
        var current = active;
        if (current == null) throw new IllegalStateException("Preview a technical build first");
        if (current.approved()) return status;
        var plan = current.plan();
        var name = TechSchematic.fileName(plan);
        byte[] bytes;
        try {
            bytes = TechSchematic.write(plan);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not encode the schematic");
        }
        var folder = config.resolve("olympus-blueprints");
        active = approved = new Active(plan, current.origin(), true, name);
        long mine = bump("Exporting " + name);
        Thread.ofVirtual().name("olympus-technical-export").start(() -> {
            String result;
            try {
                if (Files.isSymbolicLink(folder) || Files.exists(folder, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Blueprint folder is not a directory");
                Files.createDirectories(folder);
                var target = folder.resolve(name);
                if (Files.isSymbolicLink(target)) throw new IOException("Refusing a linked blueprint");
                var temporary = Files.createTempFile(folder, ".technical-", ".tmp");
                try {
                    Files.write(temporary, bytes);
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temporary);
                }
                result = "Approved " + plan.title() + " · saved " + name + ". Run olympus preview " + name + " to brief the crew";
                Olympus.LOG.info("event=technical_export file={} bytes={}", name, bytes.length);
            } catch (IOException | RuntimeException failure) {
                result = "Could not save " + name + ": " + failure.getClass().getSimpleName();
                Olympus.LOG.warn("event=technical_export_failed file={} type={}", name, failure.getClass().getSimpleName());
            }
            synchronized (this) {
                if (revision == mine) {
                    status = result;
                    revision++;
                }
            }
        });
        return "Approved " + plan.title() + ". Saving " + name;
    }

    String clear() {
        active = null;
        bump("No technical build previewed");
        return "Technical preview cleared";
    }

    String spawners(MinecraftServer server) {
        var all = KnownSpawners.of(server).all();
        if (all.isEmpty()) return "Nobody has seen a spawner yet";
        var text = new StringBuilder();
        for (var s : all.subList(0, Math.min(8, all.size()))) {
            if (!text.isEmpty()) text.append("; ");
            text.append(s.mob()).append(" at ").append(s.pos().toShortString()).append(" in ")
                    .append(s.dimension()).append(" seen by ").append(s.witness());
        }
        return text.toString();
    }

    /**
     * The site centre for the general builder when the previewed schematic is this desk's approved,
     * location-bound plan (a spawner farm), or null. The builder subtracts the same half-size offset,
     * so the crew builds around the sighted spawner rather than wherever its first worker stands.
     */
    BlockPos anchor(String file, int width, int height, int depth) {
        var farm = approved;
        if (farm == null || farm.origin() == null || !farm.file().equals(file)) return null;
        var plan = farm.plan();
        if (plan.width() != width || plan.height() != height || plan.depth() != depth) return null;
        return farm.origin().offset((plan.width() - 1) / 2, 0, (plan.depth() - 1) / 2);
    }

    /** The approved spawner farm's stand and kill cell in the world, or null. */
    KillSpot killSpot() {
        var farm = approved;
        if (farm == null || farm.origin() == null) throw new IllegalStateException("Approve a spawner XP farm first");
        var stand = farm.plan().mark("stand");
        var kill = farm.plan().mark("kill");
        return new KillSpot(farm.origin().offset(stand.x(), stand.y(), stand.z()),
                farm.origin().offset(kill.x(), kill.y(), kill.z()), KillSpot.SESSION);
    }

    long revision() { return revision; }

    View view(MinecraftServer server) {
        var spawners = new ArrayList<Spawner>();
        for (var s : KnownSpawners.of(server).all())
            spawners.add(new Spawner(s.dimension(), s.x(), s.y(), s.z(), s.mob(), s.witness(), s.tick()));
        var current = active;
        return new View(status, current == null ? null : preview(current), List.copyOf(spawners), KINDS);
    }

    private static Preview preview(Active current) {
        var plan = current.plan();
        var blocks = new ArrayList<LiveSnapshot.Block>();
        for (var c : plan.cells()) {
            if (c.state().equals(TechDesigns.AIR)) continue;
            if (blocks.size() >= PREVIEW_BLOCKS) break;
            // Desktop project blocks carry states without the namespace, like every other preview.
            blocks.add(new LiveSnapshot.Block(c.x(), c.y(), c.z(), TechPlan.block(c.state()), c.role(),
                    c.state().substring(c.state().indexOf(':') + 1)));
        }
        var marks = plan.marks().stream().map(m -> new Mark(m.kind(), m.x(), m.y(), m.z())).toList();
        var origin = current.origin();
        String meet = origin == null ? null : origin.offset((plan.width() - 1) / 2, 0, (plan.depth() - 1) / 2).toShortString();
        var code = plan.code();
        return new Preview(code, plan.title(), code.substring(0, code.indexOf('/')), plan.width(), plan.height(), plan.depth(),
                List.copyOf(blocks), plan.materials(), marks, plan.notes(), origin == null ? null : origin.getX(),
                origin == null ? null : origin.getY(), origin == null ? null : origin.getZ(), meet, current.approved(), current.file());
    }
}
