package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

import java.util.List;

/** Use only the recorded door on a completed starter. Never replay a click or close on another entity. */
final class ShelterExit implements Skill {
    private final BlockPos door;
    private final String expected;
    private final Claims claims;
    private final Walk walk;
    private int ticks;
    private boolean opened;

    private ShelterExit(BlockPos door, String expected, Claims claims) {
        this.door = door;
        this.expected = expected;
        this.claims = claims;
        walk = new Walk(door.north(), 0.32);
    }

    static Civilization.Decision plan(EntityPlayerMPFake player, Settlement settlement, Claims claims) {
        var pos = player.blockPosition();
        for (var home : settlement.completed()) {
            if (!home.name().equals("Starter base") || home.width() != 3 || home.depth() != 4
                    || pos.getY() != home.y() || pos.getX() != home.x() + 1
                    || pos.getZ() <= home.z() || pos.getZ() >= home.z() + 3) continue;
            var door = new BlockPos(home.x() + 1, home.y(), home.z());
            var entry = home.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR
                    && b.x() == 1 && b.y() == 0 && b.z() == 0).findFirst();
            if (entry.isPresent()) return new Civilization.Decision(new Civilization.Goal("Leave the shelter",
                    List.of("Open the door, step outside and close it"), 0, "Heading to the yard", ""),
                    new ShelterExit(door, entry.get().item(), claims));
        }
        return null;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 120 || p.isInLiquid() || p.isOnFire() || p.isShiftKeyDown() || !MenuActions.canUseMenu(p)
                || p.containerMenu != p.inventoryMenu || !Protection.permits(p, door) || !Protection.permits(p, door.above())
                || !Protection.permits(p, door.north()) || !claims.acquire(p, door, this)
                || !claims.acquire(p, door.above(), this)) return Outcome.FAILED;
        if (opened) {
            var result = walk.tick(p);
            if (result != Outcome.SUCCESS) return result;
        }
        if (!p.onGround() || !p.level().getEntities(p, new AABB(door).expandTowards(0, 1, 0),
                other -> other.isAlive() && other.isPickable()).isEmpty()) return Outcome.FAILED;
        if (!p.getMainHandItem().isEmpty()) {
            int slot = p.getInventory().getFreeSlot();
            if (slot < 0 || !Craft.select(p, slot) || !p.getMainHandItem().isEmpty()) return Outcome.FAILED;
        }
        if (!DoorCheck.toggle(p, door, opened, expected)) return Outcome.FAILED;
        if (opened) return Outcome.SUCCESS;
        opened = true;
        return Outcome.RUNNING;
    }

    @Override public String detail() { return opened ? "leaving the shelter" : "opening the shelter door"; }
    @Override public void stop(EntityPlayerMPFake player) { walk.stop(player); claims.release(this); }
}
