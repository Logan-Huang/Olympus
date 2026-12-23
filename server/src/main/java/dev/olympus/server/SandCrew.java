package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import java.util.function.BooleanSupplier;

/** One project, with separate orders for each mason. Only delivered blocks reduce the next bill. */
final class SandCrew {
    private final WoodPool deliveries = new WoodPool();
    private final String shell;
    private final BooleanSupplier active;
    private final int[] remaining = new int[3];
    private int committed, crafted;

    SandCrew(String shell, BooleanSupplier active) {
        this.shell = shell;
        this.active = active;
    }

    void need(int index, int count) { remaining[index] = Math.max(0, count); }

    /** A scout must be able to hand over the wood outside spawn protection. */
    static boolean needsYard(EntityPlayerMPFake p, BlockPos yard) {
        return p.blockPosition().distSqr(yard) > 12 * 12 || !Protection.permits(p, p.blockPosition());
    }

    Skill offer(Tasks tasks, EntityPlayerMPFake p, BlockPos origin) {
        if (Procure.stock(p, shell) > 0) return deliveries.offer(p, active);
        // A full first load makes sixteen per wing. Reserve at most two additional batches per side,
        // including stock held by returning volunteers between delivery attempts.
        int unassigned = Math.min(48 - crafted, Math.max(0, remaining[1] - 16) + Math.max(0, remaining[2] - 16)) - committed;
        if (unassigned <= 0 || p.getFoodData().getFoodLevel() < 14) return null;
        int batch = Math.min(12, unassigned);
        committed += batch;
        return new JobSteps() {
            boolean visited, milled, delivered;
            boolean released;
            @Override String name() { return "making " + shell + " for the house"; }
            @Override public String skillName() { return "build"; }
            @Override void completed(EntityPlayerMPFake actor, Skill child) {
                if (child instanceof Craft) crafted += Math.min(batch, Procure.stock(actor, shell));
            }
            @Override Skill next(EntityPlayerMPFake actor) {
                if (!active.getAsBoolean()) return null;
                String grain = FieldMaterials.substitute(shell);
                int loose = Procure.stock(actor, grain);
                if (!visited && loose < batch * 4) {
                    visited = true;
                    return MaterialTrip.sand(tasks.claims(), actor, grain, batch * 4 - loose, origin);
                }
                if (!milled && loose >= 4) {
                    visited = milled = true;
                    return tasks.craft(shell, Math.min(batch, loose / 4));
                }
                if (delivered) return null;
                delivered = true;
                return deliveries.offer(actor, active);
            }
            @Override public void stop(EntityPlayerMPFake actor) {
                super.stop(actor);
                if (!released) {
                    committed -= batch;
                    released = true;
                }
            }
        };
    }

    /** At the yard, allow time for volunteers to respond, then take another sand trip if needed. */
    Skill receive(EntityPlayerMPFake p, int missing) {
        var request = deliveries.new Request(p);
        return new Skill() {
            int ticks;
            @Override public String detail() { return "receiving " + shell + " for the house"; }
            @Override public Outcome tick(EntityPlayerMPFake actor) {
                if (request.delivered() || !active.getAsBoolean()) return Outcome.SUCCESS;
                if (!request.holding() && ++ticks > 120) return Outcome.SUCCESS;
                request.stone(shell, missing);
                return Outcome.RUNNING;
            }
            @Override public void stop(EntityPlayerMPFake actor) { request.close(); }
        };
    }
}
