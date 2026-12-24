package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/** Bounded looks at nearby food animals: line of sight first, then the hunt's own protection checks. */
final class HerdSight {
    private HerdSight() {}

    private static final EntityTypeTest<Entity, Animal> ANIMALS = EntityTypeTest.forClass(Animal.class);
    static final int RANGE = 40;
    /** At most this many animals get a sight line per look; each check adds a few fence rays. */
    static final int LOOKS = 10;

    /** Visible food animals, nearest first, and what {@link HuntEthics} decides between. */
    record View(List<Animal> animals, List<HuntEthics.Candidate> candidates) {}

    /** {@code judge} adds the pen and protection checks, {@code target} the hunt's reach and state checks. */
    static View look(EntityPlayerMPFake p, Claims claims, Settlement town, int range, boolean judge, boolean target) {
        var found = new ArrayList<Animal>();
        p.level().getEntities(ANIMALS, p.getBoundingBox().inflate(range, 12, range),
                a -> a.isAlive() && Hunt.species(a) != null, found, 32);
        found.sort(Comparator.comparingDouble(p::distanceToSqr));
        var animals = new ArrayList<Animal>();
        var candidates = new ArrayList<HuntEthics.Candidate>();
        int rays = 0;
        for (var a : found) {
            if (rays >= LOOKS) break;
            double distance = Math.sqrt(p.distanceToSqr(a));
            if (distance > range || a.isInvisibleTo(p)
                    || !NavigationTerrain.loaded(p.level(), p.blockPosition(), a.blockPosition())) continue;
            rays++;
            if (!p.hasLineOfSight(a)) continue;
            boolean adult = !a.isBaby();
            boolean wild = judge && adult && !Hunt.kept(p, a, claims, town);
            boolean eligible = target && wild && Hunt.eligible(p, a, claims, town, range);
            animals.add(a);
            candidates.add(new HuntEthics.Candidate(Hunt.species(a), adult, wild, eligible, distance));
        }
        return new View(animals, candidates);
    }

    /** Tell the crew's herd memory what this player can see right now. Overworld only. */
    static void remember(EntityPlayerMPFake p, Claims claims, View view) {
        if (p.level() != p.level().getServer().overworld()) return;
        var groups = new HashMap<String, int[]>();
        for (int i = 0; i < view.animals().size(); i++) {
            var c = view.candidates().get(i);
            if (!c.wild()) continue;
            var a = view.animals().get(i);
            if (a instanceof net.minecraft.world.entity.animal.sheep.Sheep sheep
                    && !sheep.isSheared())
                claims.vision.forage.remember(sheep.getColor().getName() + "_wool", a.getBlockX(), a.getBlockY(), a.getBlockZ(),
                        p.level().getServer().getTickCount());
            if (c.species().equals("cow")) claims.vision.forage.remember("leather", a.getBlockX(), a.getBlockY(),
                    a.getBlockZ(), p.level().getServer().getTickCount());
            var sum = groups.computeIfAbsent(c.species(), ignored -> new int[4]);
            sum[0] += a.getBlockX();
            sum[1] += a.getBlockY();
            sum[2] += a.getBlockZ();
            sum[3]++;
        }
        long now = p.level().getGameTime();
        groups.forEach((species, s) -> claims.herds.remember(species, s[0] / s[3], s[1] / s[3], s[2] / s[3], s[3], now));
    }

    /** On the relief scout's staggered schedule: one teammate at a time. Wild adults only. */
    static void observe(EntityPlayerMPFake p, Claims claims, Settlement town) {
        if (p.level() != p.level().getServer().overworld() || !p.isAlive()) return;
        remember(p, claims, look(p, claims, town, RANGE, true, false));
        SquidPrey.look(p, claims, RANGE);
    }
}
