package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. A single reported tree cannot fill even one of the large crew's timber loads. */
public final class SpruceCrewPaymentProbe implements SiteLab {
    private static final String LOG = "spruce_log";
    private static final int BILL = 137, SIDE = 21;
    // Keep the whole crown beyond sight of either cardinal lane, including the off-center starts.
    private static final BlockPos START = new BlockPos(100, SiteStage.FLOOR, 372), ROOT = START.offset(112, 0, -112),
            CORNER = START.offset(-10, -1, -10);
    private static final List<Agent> PLAYERS = Roster.SLOTS.stream().limit(16).map(s -> new Agent(s, s)).toList();
    private static final List<Agent> CREW = PLAYERS.subList(0, 15);
    private static final Agent WITNESS = PLAYERS.getLast();
    private final HashSet<CrewGift> gifts = new HashSet<>();
    private record Cut(String by, int tick) {}
    private final Map<BlockPos, Cut> felled = new HashMap<>();
    private final List<Hand> hands = CREW.stream().map(Hand::new).toList();
    private Tasks tasks;
    private ForageMap.Patch report;
    private SchematicArchive archive;
    private SchematicPlan plan;
    private SchematicBuild site;
    private BlockPos violation;
    private int staged, witnessed, started, age, wideTrips, ordinaryTrips, cutMask;
    private int mined, fresh, picked, held, dropped, used, landed, guidedLanded, wideLanded, wideGuidedLanded;

    @Override public int limit() { return 6500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        int now = server.getTickCount();
        if (tasks == null) {
            tasks = StockProbe.tasks();
            check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty(),
                    "Expected a fresh disposable SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(100);
            for (var a : PLAYERS) {
                command.accept("spawn " + a.alias());
                command.accept("mode " + a.alias() + " manual");
            }
            return false;
        }
        if (site == null) {
            check(staged == 0 || now - staged < 700, "Setup miss, no stable witnessed crown " + report);
            if (SiteStage.here(server, PLAYERS)) stage(server, now);
            return false;
        }
        age = now - started;
        mined = fresh = picked = held = dropped = used = 0;
        for (var h : hands) h.observe(server);
        check(violation == null && mined == Integer.bitCount(cutMask) && fresh <= mined && site.prefilled() == 0,
                "Invalid cut or free credit at " + violation + " age=" + age + " mask=" + cutMask + " mined=" + mined);
        if (age == 200 || age % 1000 == 0) Olympus.LOG.info("LAB_PROGRESS spruceCrew {}", progress());
        int paid = site.stats().paid();
        if (age >= 5500 || !site.active() || paid == 4 && guidedLanded == 0) {
            String reason = paid == 0 ? "No verified payment" : paid <= landed - guidedLanded
                    ? "Verified payment without proof of guided partial payment" : "Payment accounting incomplete";
            throw new AssertionError(reason + " " + progress() + " actions=" + site.actions());
        }
        // Even if all other arrivals were spent first, at least one payment must come from a guided partial load.
        // A tree that somebody has reported is on the chart, and nobody has to go the wide round for it.
        if (wideTrips + ordinaryTrips == 0 || paid <= landed - guidedLanded || paid != used || picked < mined + dropped) return false;
        if (!balanced()) return false;
        check(fresh == mined && fresh == held + used && picked == fresh + dropped && site.verified() == paid
                && site.due().equals(Map.of(LOG, BILL - paid)), "Spruce imbalance " + progress());
        java.util.BitSet done = field(SchematicBuild.class, site, "done");
        java.util.BitSet receipts = field(SchematicBuild.class, site, "paidHere");
        for (int i = done.nextSetBit(0); i >= 0; i = done.nextSetBit(i + 1)) {
            var cell = site.at(plan.targets.get(i));
            check(receipts.get(i) && level.isLoaded(cell) && level.getBlockState(cell).equals(Blocks.SPRUCE_LOG.defaultBlockState()),
                    "Unpaid or missing upright at " + cell);
        }
        check(felled.size() == mined && hands.stream().noneMatch(h -> h.staleLegs > 0),
                "Missing cut evidence or post-cut outbound leg for an obsolete stem " + progress());
        Olympus.LOG.info("LAB_RESULT spruceCrewPayment minWideSpent={} {}", Math.max(0, used - (landed - wideGuidedLanded)), progress());
        for (var h : hands) if (tasks.current(h.agent, h.id)) tasks.cancel(h.agent, h.body);
        tasks.claims().releaseYard(site);
        archive.close();
        return true;
    }

    private static BlockPos start(int i) { return START.offset(2 * (i % 5 - 2), 0, 2 * (i / 5 - 1)); }

    /** Setup only. An eastern witness can see the attached leaves but snow screens the four logs. */
    private void stage(MinecraftServer server, int now) {
        var eye = player(server, WITNESS);
        var level = server.overworld();
        if (staged == 0) {
            for (int i = 0; i < hands.size(); i++) {
                var p = player(server, CREW.get(i));
                SiteStage.put(p, start(i));
                SiteStage.kit(p, Map.of("iron_axe", 1, "bread", 8));
            }
            SiteStage.put(eye, ROOT.east(6));
            level.getChunkAt(ROOT);
            check(level.isLoaded(ROOT.offset(-2, 4, -2)) && level.isLoaded(ROOT.offset(2, 4, 2)), "Unloaded stand");
            for (int y = 0; y < 4; y++) {
                level.setBlockAndUpdate(ROOT.above(y), Blocks.SPRUCE_LOG.defaultBlockState());
                level.setBlockAndUpdate(ROOT.east().above(y), Blocks.SNOW_BLOCK.defaultBlockState());
            }
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
                level.setBlockAndUpdate(ROOT.offset(x, 4, z), Blocks.SPRUCE_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(x) + Math.abs(z)));
            staged = now;
            return;
        }
        if (now - staged < 20) return;
        var seen = tasks.claims().vision.forage.lead(LOG, START.getX(), START.getZ(), START.getX(), START.getZ(),
                MaterialTrip.KNOWN, now);
        if (report == null) {
            if (seen == null) return;
            var at = new BlockPos(seen.x(), seen.y(), seen.z());
            check(seen.item().equals("spruce_leaves") && seen.seen() >= staged && at.getY() == ROOT.getY() + 4
                    && at.atY(ROOT.getY()).distSqr(ROOT) <= 8, "Wrong report " + seen);
            if (!Sight.sees(eye, at)) return;
            check(CanopyStep.natural(level.getBlockState(at)), "Detached crown");
            for (int y = 0; y < 4; y++) check(!Treetops.Tree.visible(eye, ROOT.above(y)), "Exposed stem");
            report = seen;
            witnessed = now;
            SiteStage.put(eye, ROOT.east(144));
            return;
        }
        if (now - witnessed < 20) return;
        check(report.equals(seen) && tasks.activeCount() == 0 && eye.getInventory().isEmpty(), "Setup changed");
        // Eight supported rows with a clear central work aisle. No recipes or other bills compete for the wood.
        var cells = new short[SIDE * SIDE * 2];
        Arrays.fill(cells, (short) -1);
        var model = new SchematicFile.Model("schem", SIDE, 2, SIDE, List.of("minecraft:spruce_log[axis=y]"),
                cells, BILL, 0, 0, 0, 1).withSections(null, 1);
        for (int z : List.of(1, 3, 5, 7, 13, 15, 17, 19)) for (int x = 2; x <= (z == 19 ? 19 : 18); x++)
            cells[model.index(x, 1, z)] = 0;
        var recipes = SchematicRecipes.capture(server);
        plan = SchematicPlan.analyze("Studio-Site-SpruceCrew.schem", model, recipes, Map.of());
        check(plan.targets.size() == BILL && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Invalid plan");
        archive = new SchematicArchive(Path.of("spruce-crew-payment.json"));
        site = new SchematicBuild(plan, CORNER, CREW, tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        check(site.due().equals(Map.of(LOG, BILL)), "Wrong bill " + site.due());
        started = now;
        for (int i = 0; i < hands.size(); i++) {
            var h = hands.get(i);
            h.body = player(server, h.agent);
            check(h.body.blockPosition().equals(start(i)) && h.body.getInventory().countItem(Items.SPRUCE_LOG) == 0,
                    "Unexpected starting pack or feet " + h.agent.alias());
            h.worker = site.member(h.agent);
            tasks.start(h.agent, h.body, h.id, h.worker, site::finished);
            check(tasks.assigned(h.agent, h.worker), "Missing site member " + h.agent.alias());
        }
        auditCuts();
        Olympus.LOG.info("LAB_PROGRESS spruceCrew workers={} due={} report={} site={}", hands.size(), BILL, report, START);
    }

    /** The report itself is what guides the trip, or the crown that the crew has drawn on its chart from it. */
    private boolean led(MaterialTrip trip) {
        GroveChart.Crown grove = field(MaterialTrip.class, trip, "grove");
        return report.equals(field(MaterialTrip.class, trip, "lead"))
                || grove != null && Math.abs(grove.x() - ROOT.getX()) <= 4 && Math.abs(grove.z() - ROOT.getZ()) <= 4;
    }

    private final class Hand {
        final Agent agent;
        final UUID id = UUID.randomUUID();
        EntityPlayerMPFake body;
        Skill worker;
        MaterialTrip trip;
        int due, before, cuts, fromTree, took, gave, spent, delivered;
        boolean wide, guided, returning;
        Walk lastWalk;
        ForageMap.Patch walkReport;
        int legs, staleLegs, unchanged, sampled;
        boolean stale;
        double lastX, lastZ, staleXZ;

        Hand(Agent agent) { this.agent = agent; }

        void observe(MinecraftServer server) {
            check(body == player(server, agent) && body.isAlive() && Survival.allowed(agent, body)
                    && body.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == 0, "Unsafe worker " + agent.alias());
            var feet = body.blockPosition();
            var stats = body.getStats();
            int pack = body.getInventory().countItem(Items.SPRUCE_LOG);
            int previous = took;
            took = stats.getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
            gave = stats.getValue(Stats.ITEM_DROPPED, Items.SPRUCE_LOG);
            spent = stats.getValue(Stats.ITEM_USED, Items.SPRUCE_LOG);
            check(cuts == stats.getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG), "Unconfirmed cut by " + agent.alias());
            mined += cuts;
            picked += took;
            dropped += gave;
            held += pack;
            used += spent;
            check(took == pack + gave + spent && stats.getValue(Stats.ITEM_CRAFTED, Items.SPRUCE_LOG) == 0,
                    "Unbalanced pack " + agent.alias() + " at " + feet + " picked=" + took + " held=" + pack
                            + " dropped=" + gave + " spent=" + spent);
            CrewGift gift = field(worker.getClass(), worker, "taking");
            if (gift != null && LOG.equals(gift.item())) gifts.add(gift);
            Skill job = field(worker.getClass(), worker, "child");
            if (job instanceof SiteErrand) job = field(SiteErrand.class, job, "child");
            if (job instanceof MaterialTrip t && LOG.equals(t.item()) && tasks.assigned(agent, worker)) {
                if (trip != t) {
                    trip = t;
                    check((field(MaterialTrip.class, t, "site") == site || site.corner().equals(field(MaterialTrip.class, t, "from")))
                            && tasks.current(agent, id), "Wrong trip owner");
                    wide = field(MaterialTrip.class, t, "wide");
                    due = field(MaterialTrip.class, t, "due");
                    if (wide) wideTrips++; else ordinaryTrips++;
                    guided = returning = false;
                    walkReport = null;
                    before = fromTree;
                    event("dispatch");
                }
                if (!t.homebound() && field(MaterialTrip.class, t, "child") instanceof Walk walk
                        && field(MaterialTrip.class, t, "step") instanceof Enum<?> step && step.name().equals("OUT"))
                    outbound(walk, server.getTickCount());
                if (!guided && led(t)
                        && report.distance(feet.getX(), feet.getZ()) > Sight.VIEW
                        && field(MaterialTrip.class, t, "child") instanceof Walk) {
                    guided = true;
                    event("report");
                }
                if (took > previous && feet.distSqr(ROOT) <= 12 * 12) {
                    fromTree += took - previous;
                    event("pickup");
                }
                if (!returning && t.homebound() && pack > 0 && fromTree > before && feet.distSqr(START) > Sight.VIEW * Sight.VIEW) {
                    returning = true;
                    event("turn");
                }
            }
            fresh += fromTree;
            if (fromTree > delivered && site.away(feet) <= CrewStock.YARD && body.onGround() && !body.isInLiquid()) {
                int load = fromTree - delivered;
                check(pack >= load && !body.isPassenger(), "Missing physical cargo " + agent.alias());
                landed += load;
                if (returning && load < due) {
                    if (wide) wideLanded += load;
                    if (guided) guidedLanded += load;
                    if (wide && guided) wideGuidedLanded += load;
                }
                delivered = fromTree;
                event("yard");
            }
        }

        // Patch.seen and AFTER use server ticks. Same-tick ordering is ambiguous, so exclude ties.
        private void outbound(Walk walk, int now) {
            ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
            if (walk != lastWalk) {
                lastWalk = walk;
                legs++;
                boolean same = lead != null && lead.equals(walkReport);
                walkReport = lead;
                Cut cut = lead != null && LOG.equals(lead.item()) ? felled.get(new BlockPos(lead.x(), lead.y(), lead.z())) : null;
                stale = cut != null && !cut.by().equals(agent.alias()) && lead.seen() < cut.tick() && cut.tick() < now;
                if (stale) {
                    staleLegs++;
                    if (same) unchanged++;
                }
                if (lead != null) Olympus.LOG.info("LAB_PROGRESS spruceCrew leg={} agent={} age={} tick={} feet={} lead={} same={} cut={} stale={}",
                        legs, agent.alias(), age, now, body.blockPosition(), lead, same, cut, stale);
            } else if (stale && sampled == now - 1 && walkReport.equals(lead)) {
                // Conservative distance only between consecutive samples of the same active walk and report.
                staleXZ += Math.hypot(body.getX() - lastX, body.getZ() - lastZ);
            }
            sampled = stale && walkReport.equals(lead) ? now : -1;
            lastX = body.getX();
            lastZ = body.getZ();
        }

        void event(String step) {
            Olympus.LOG.info("LAB_PROGRESS spruceCrew age={} agent={} step={} wide={} due={} guided={} fresh={} feet={}",
                    age, agent.alias(), step, wide, due, guided, fromTree - before, body.blockPosition());
        }

        String status() {
            return agent.alias() + "@" + body.blockPosition().toShortString() + " " + (wide ? "wide" : "ordinary")
                    + "/" + due + " guided=" + guided + " tripFresh=" + (fromTree - before)
                    + " cuts=" + cuts + " fresh=" + fromTree + " picked=" + took
                    + " given=" + gave + " used=" + spent + " held=" + body.getInventory().countItem(Items.SPRUCE_LOG)
                    + " outLegs=" + legs + " staleLegs=" + staleLegs + " staleSame=" + unchanged
                    + " staleXZ=" + staleXZ + " " + worker.detail();
        }
    }

    // CrewGift throws create a second pickup. Reconcile both players once the handoff has physically settled.
    private boolean balanced() {
        int transfers = 0;
        for (var h : hands) {
            int sent = 0, received = 0;
            for (var gift : gifts) {
                if (gift.ended() == 0 || gift.failed()) continue;
                int count = field(CrewGift.class, gift, "thrown");
                if (field(CrewGift.class, gift, "donor") == h.body) sent += count;
                if (gift.recipient() == h.body) received += count;
            }
            if (sent != h.gave || received + h.fromTree != h.took) return false;
            check(h.spent + sent <= h.delivered + received, "Spent before yard return " + h.agent.alias());
            transfers += sent;
        }
        return transfers == dropped;
    }

    private void auditCuts() {
        PlayerBlockBreakEvents.AFTER.register((world, actor, pos, state, entity) -> {
            if (!state.is(Blocks.SPRUCE_LOG)) return;
            for (var h : hands) if (actor == h.body) {
                var cut = new Cut(h.agent.alias(), h.body.level().getServer().getTickCount());
                felled.put(pos.immutable(), cut);
                Olympus.LOG.info("LAB_PROGRESS spruceCrew felled={} cut={}", pos, cut);
            }
        });
        PlayerBlockBreakEvents.BEFORE.register((world, actor, pos, state, entity) -> {
            if (!state.is(Blocks.SPRUCE_LOG)) return true;
            int y = pos.getY() - ROOT.getY();
            var h = hands.stream().filter(hand -> hand.body == actor).findFirst().orElse(null);
            if (h == null || !pos.atY(ROOT.getY()).equals(ROOT) || y < 0 || y >= 4 || (cutMask & 1 << y) != 0) {
                violation = pos.immutable();
                return true;
            }
            var p = h.body;
            var to = p.getEyePosition().add(p.getViewVector(1).scale(Math.min(4.5, p.blockInteractionRange())));
            if (!tasks.current(h.agent, h.id) || !p.onGround() || !Protection.permits(p, pos)
                    || !p.isWithinBlockInteractionRange(pos, 0) || !Sight.hits(Sight.ray(p, to, Sight.RANGE), pos)
                    || !tasks.claims().harvesting(p, pos)) violation = pos.immutable();
            else {
                cutMask |= 1 << y;
                h.cuts++;
            }
            return true;
        });
    }

    private String progress() {
        return "age=" + age + " wide=" + wideTrips + " ordinary=" + ordinaryTrips + " mined=" + mined + " fresh=" + fresh
                + " picked=" + picked + " dropped=" + dropped + " held=" + held + " yard=" + landed + " guidedPartial="
                + guidedLanded + " widePartial=" + wideLanded + " wideGuidedPartial=" + wideGuidedLanded
                + " used=" + used + " verified=" + site.verified()
                + " paid=" + site.stats().paid() + " due=" + site.due() + " scouts=" + hands.stream()
                .filter(h -> h.trip != null || h.took > 0).map(Hand::status).collect(Collectors.joining(" | "));
    }
}
