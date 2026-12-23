package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/** A yard that is nobody's blueprint: the ordinary way out of a hole in it, for one who builds there and for a passer-by. */
final class YardHole extends ConstructionJob {
    private final Agent builder;
    private final BlockPos corner;

    YardHole(Agent builder, BlockPos corner) { this.builder = builder; this.corner = corner; }

    AABB area() { return new AABB(corner).expandTowards(6, 4, 6); }

    @Override boolean digs(UUID player) { return builder != null && builder.id().equals(player); }
    @Override boolean active() { return true; }
    @Override boolean built() { return false; }
    @Override PortalCourt court() { return null; }
    @Override LiveSnapshot.Project snapshot() { return null; }
    @Override String status() { return "a yard"; }
    @Override Skill member(Agent agent) { throw new UnsupportedOperationException(); }
    @Override void finished(Tasks.Completion completion) {}
    @Override boolean working(Agent agent) { return agent.equals(builder); }
    @Override void transfer(Agent from, Agent to) {}
    @Override BlockPos rally() { return corner; }
    @Override int width() { return 7; }
    @Override int depth() { return 7; }
    @Override Skill volunteer(Agent agent, EntityPlayerMPFake player) { return null; }
}
