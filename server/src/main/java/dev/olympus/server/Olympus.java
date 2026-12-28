package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.CommandOrigin;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Supplier;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.suggestions.SuggestionContext.suggest;
import static net.minecraft.commands.suggestions.SuggestionProviders.serverOnly;

public final class Olympus implements DedicatedServerModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("olympus");
    private static AgentManager manager;
    private static final java.util.Set<String> OWNERS = java.util.Arrays.stream(
            System.getenv().getOrDefault("OLYMPUS_OWNER_IDS", "").split(","))
            .map(String::trim).filter(value -> !value.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private Roster roster;
    private static java.util.Set<java.util.UUID> workers = java.util.Set.of();

    @Override
    public void onInitializeServer() {
        try {
            var config = FabricLoader.getInstance().getConfigDir();
            workers = WorkPermits.read(config.resolve("olympus-requests.txt"));
            roster = Roster.read(config.resolve("olympus.properties"));
            Protection.configure(ProtectedArea.read(config.resolve("olympus-protected.txt")));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read Olympus configuration", e);
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> register(dispatcher));
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, parameters) -> {
            if (!message.hasSignatureFrom(sender.getUUID()) || message.hasExpiredServer(java.time.Instant.now())) return;
            String text = message.signedContent();
            boolean endSpar = text.strip().equalsIgnoreCase("stop sparring");
            PlayerChat chat = PlayerChat.parse(text);
            String body = chat == null ? text : chat.body();
            // Requests: "@crew build a house" starts the house flow too, not only the unaddressed phrase.
            boolean starter = BaseProject.requested(text) || chat != null && isCrew(chat.alias()) && BaseProject.requested(body);
            String district = TownRequest.parse(body);
            boolean beside = PlainRequest.portalBeside(body);
            WorkOrder order = beside ? WorkOrder.NETHER_PORTAL : WorkOrder.parse(body);
            SupplyRequest supply = SupplyRequest.parse(body);
            int powder = PlayerChat.gunpowder(body);
            SupplyKit kit = starter || order != null || supply != null || district != null ? null : kit(chat, body);
            boolean unmatched = supply == null && kit == null && SupplyRequest.resembles(body);
            // An existing hand-over request ("give me 8 string") keeps its meaning. Drops are a hunt.
            MobDrops.Request drops = powder > 0 || supply != null || kit != null ? null : MobDrops.parse(body);
            boolean cancel = "cancel my request".equalsIgnoreCase(text.strip());
            boolean status = "my request".equalsIgnoreCase(text.strip());
            // Requests: house phrases, places and a help reply for anything else that reads like an instruction.
            // Addressed talk and the existing factual answers ("where is the house?") keep their own routes.
            PlainRequest plain = starter || order != null || supply != null || kit != null || drops != null || powder > 0 || district != null
                    || cancel || status || endSpar ? null : PlainRequest.route(body, chat != null, PlayerChat.factual(body));
            var server = sender.level().getServer();
            server.execute(() -> {
                if (manager == null || server.getPlayerList().getPlayer(sender.getUUID()) != sender) return;
                boolean owner = authorized(sender);
                if (!owner && !canChat(sender)) return;
                var triage = manager.triage();
                String name = sender.getGameProfile().name();
                try {
                    if (district != null) {
                        sender.sendSystemMessage(Component.literal(manager.district(sender,district)));
                        return;
                    }
                    if (chat != null && chat.alias() != null && !chat.alias().equalsIgnoreCase("crew")
                            && !chat.alias().equalsIgnoreCase("everyone") && roster.find(chat.alias()).isEmpty()) {
                        sender.sendSystemMessage(Component.literal(roster.unknown(chat.alias())));
                        return;
                    }
                    if (chat != null && PlayerChat.finishHome(body) || plain != null && plain.kind() == PlainRequest.Kind.FINISH_HOUSE) {
                        sender.sendSystemMessage(Component.literal(manager.finishHome(sender)));
                        return;
                    }
                    if (chat != null && PlayerChat.rally(body)) {
                        sender.sendSystemMessage(Component.literal(manager.rally(sender, chat.alias())));
                        return;
                    }
                    if (chat != null && PlayerChat.escort(body)) {
                        sender.sendSystemMessage(Component.literal(manager.escort(sender, chat.alias(), PlayerChat.endEscort(body))));
                        return;
                    }
                    if (endSpar || chat != null && chat.alias() != null && PlayerChat.challenge(body)) {
                        sender.sendSystemMessage(Component.literal(manager.challenge(sender, endSpar ? null : chat.alias(), endSpar)));
                        return;
                    }
                    if (order != null || supply != null || kit != null || powder > 0 || drops != null || cancel || status) {
                        if (!canRequest(sender)) {
                            sender.sendSystemMessage(Component.literal("Crew work needs a local request permit."));
                            return;
                        }
                        String target = chat == null ? null : chat.alias();
                        // "mine 5 diamonds": only a 1-2 digit count is read from the sentence.
                        if (order == WorkOrder.DIAMONDS && supply == null && drops == null && powder == 0)
                            manager.diamondCount(DiamondOrder.count(body));
                        String reply = powder > 0 ? manager.gunpowder(sender, target, powder)
                                : drops != null ? manager.drops(sender, target, drops)
                                : supply != null ? manager.supply(sender,target,supply)
                                : kit != null ? manager.supply(sender,target,kit)
                                : order == null ? manager.requestStatus(sender, cancel)
                                : beside ? manager.portalBeside(sender, target)
                                : order == WorkOrder.BLAZE_RODS ? manager.rods(sender, target, WorkOrder.rods(body))
                                : manager.request(sender, target, order, WorkOrder.count(body));
                        sender.sendSystemMessage(Component.literal(reply));
                        return;
                    }
                    if (starter) {
                        // "build a starter base" keeps the three-agent shelter; "build a house near me" builds the
                        // owner's newest Studio design (or a rotating cottage) on level ground in front of them.
                        boolean shelter = ChatIntent.shelter(text) || chat != null && ChatIntent.shelter(body);
                        sender.sendSystemMessage(Component.literal(!owner ? manager.greet(sender, "house progress")
                                : shelter ? manager.starterRequest(sender, text) : manager.houseNear(sender,
                                        PlainRequest.simpleHouse(chat == null ? text : body), PlainRequest.housePortal(body),
                                        PlainRequest.houseHere(chat == null ? text : body))));
                        return;
                    }
                    if (plain != null && plain.kind() == PlainRequest.Kind.PLACE) {
                        sender.sendSystemMessage(Component.literal(place(sender, chat == null ? null : chat.alias(), plain.subject())));
                        return;
                    }
                    if (chat == null || unmatched && !PlayerChat.factual(body) && !(owner && chat.alias() != null)) {
                        String problem = plain != null || unmatched ? SupplyKit.problem(body) : null;
                        if (problem != null) {
                            sender.sendSystemMessage(Component.literal(problem));
                            return;
                        }
                        if (!triage.enabled()) {
                            if (plain != null || unmatched) sender.sendSystemMessage(Component.literal(PlainRequest.help()));
                            return;
                        }
                        // No recognized action. Only speech is allowed for this channel, even for the owner.
                        triage.begin(name, text, false);
                        var answer = manager.localChat(sender, text);
                        triage.dispatched();
                        if (!answer.isEmpty()) sender.sendSystemMessage(Component.literal(answer));
                        return;
                    }
                    // Recognized jobs have already been admitted above. Do not let an
                    // unrelated conversation invent a status for an unsupported fetch.
                    if (PlayerChat.supplyInstruction(body) && !PlayerChat.factual(body)
                            && !(owner && ChatIntent.parse(body) == ChatIntent.ORDER)) {
                        sender.sendSystemMessage(Component.literal(body.toLowerCase(java.util.Locale.ROOT).contains("gunpowder")
                                ? "No order started. Ask for 1 to 64 gunpowder, for example @Atlas get 5 gunpowder."
                                : MobDrops.mentions(body) ? "No order started. Ask for 1 to 64 of one mob drop, for example @Atlas get 8 bones."
                                : java.util.Objects.requireNonNullElse(SupplyKit.problem(body),
                                        "I haven’t started that order. I don’t have a matching job for it.")));
                        return;
                    }
                    String recipient = chat.alias();
                    String result;
                    boolean crew = recipient == null || recipient.equalsIgnoreCase("everyone") || recipient.equalsIgnoreCase("crew");
                    boolean everyone = crew && owner && recipient != null && !chat.greeting() && !PlayerChat.factual(body);
                    triage.begin(name, text, everyone);
                    if (crew) {
                        if (PlayerChat.tasks(body) || recipient != null && PlayerChat.statusQuestion(body)) {
                            sender.sendSystemMessage(Component.literal(manager.crewReport(sender)));
                            triage.dispatched();
                            return;
                        }
                        result = everyone
                                ? manager.group(a -> manager.talk(a, sender, chat.body()))
                                : manager.greet(sender, chat.body());
                    } else {
                        var target = roster.find(recipient);
                        if (target.isEmpty()) return;
                        result = owner ? manager.mention(target.get(), sender, chat.body())
                                : manager.playerChat(target.get(), sender, chat.body());
                    }
                    triage.dispatched();
                    if (!result.isEmpty()) sender.sendSystemMessage(Component.literal(result));
                } catch (IllegalArgumentException | IllegalStateException rejected) {
                    sender.sendSystemMessage(Component.literal(rejected.getMessage()));
                } finally {
                    triage.finishRoute(name, text);
                }
            });
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> manager = new AgentManager(server, roster));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> ReadAhead.start());
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity, cause) -> {
            if (manager != null && entity instanceof ServerPlayer player && !(player instanceof EntityPlayerMPFake))
                manager.protectDrops(player);
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) manager.close();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> manager = null);
    }

    static Performance performance() { return manager == null ? null : manager.performance; }

    /** One named agent keeps its own crafting orders, such as "@Atlas craft sticks". Sets and lists are the crew's. */
    private static SupplyKit kit(PlayerChat chat, String body) {
        var kit = SupplyKit.parse(body);
        return kit != null && kit.parts().size() == 1 && chat != null && !isCrew(chat.alias())
                && ChatIntent.parse(body) == ChatIntent.ORDER ? null : kit;
    }

    private static boolean isCrew(String alias) {
        return alias == null || alias.equalsIgnoreCase("crew") || alias.equalsIgnoreCase("everyone");
    }

    /** Requests: a named place. A registered job by name, a known landmark answer, or an honest reply. Server thread. */
    private static String place(ServerPlayer sender, String alias, String place) {
        String job = PlainRequest.PLACE_JOBS.get(place);
        if (job != null && WorkOrder.ids().contains(job)) {
            if (!canRequest(sender)) return "Crew work needs a local request permit.";
            return manager.request(sender, isCrew(alias) ? null : alias, WorkOrder.named(job));
        }
        if (place.equals("nether_portal")) return manager.portal(sender);
        String question = PlainRequest.landmarkQuestion(place);
        return question != null ? manager.greet(sender, question) : PlainRequest.unsupported(place);
    }

    static boolean canChat(ServerPlayer sender) {
        return sender != null && !(sender instanceof EntityPlayerMPFake)
                && sender.level().getServer().usesAuthentication()
                && sender.level().getServer().getPlayerList().getWhiteList().isWhiteListed(sender.nameAndId());
    }

    static boolean canRequest(ServerPlayer sender) {
        return canChat(sender) && (workers.contains(sender.getUUID()) || authorized(sender));
    }

    static boolean authorized(ServerPlayer sender) {
        return sender != null && !(sender instanceof EntityPlayerMPFake)
                && OWNERS.contains(sender.getUUID().toString())
                && Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS).test(sender.createCommandSourceStack());
    }

    public static boolean owns(EntityPlayerMPFake player) {
        return manager != null && manager.owns(player);
    }

    private void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("olympus")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
                .then(literal("spawn").then(agentArgument().executes(c -> run(c, () -> manager.spawn(agent(c))))))
                .then(literal("remove").then(agentArgument().executes(c -> run(c, () -> manager.remove(agent(c))))))
                .then(literal("work").then(agentArgument().then(argument("job", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(WorkOrder.ids(), builder)))
                        .executes(c -> run(c, () -> manager.work(agent(c), WorkOrder.named(
                                StringArgument.getString(c, "job")), null)))
                        // Counted jobs (blaze_rods, ender_pearls, eyes_of_ender) take an optional amount,
                        // for example /olympus work Hades blaze_rods 3.
                        .then(argument("count", IntegerArgument.integer(1, 64))
                                .executes(c -> run(c, () -> manager.work(agent(c), WorkOrder.named(
                                        StringArgument.getString(c, "job")), null, IntegerArgument.getInteger(c, "count"))))))))
                .then(literal("diamonds").then(agentArgument().then(argument("count", IntegerArgument.integer(1, DiamondOrder.MAX))
                        .executes(c -> run(c, () -> manager.diamonds(agent(c), IntegerArgument.getInteger(c, "count"), null))))))
                .then(literal("list").executes(c -> run(c, () -> manager.list())))
                .then(literal("status").executes(c -> run(c, () -> manager.status())))
                .then(literal("packfurnace").executes(c -> run(c, () -> manager.packFurnace(c.getSource().getPlayer()))))
                .then(literal("inspect").then(agentArgument().executes(c -> run(c, () -> manager.inspect(agent(c))))))
                .then(literal("profile").then(argument("profile", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Performance.PROFILES, builder)))
                        .executes(c -> run(c, () -> manager.profile(StringArgument.getString(c, "profile"))))))
                .then(literal("mode").then(agentArgument().then(argument("level", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Initiative.MODES, builder)))
                        .executes(c -> run(c, () -> manager.mode(agent(c), StringArgument.getString(c, "level")))))))
                .then(literal("priority").then(agentArgument().then(argument("focus", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Initiative.PRIORITIES, builder)))
                        .executes(c -> run(c, () -> manager.priority(agent(c), StringArgument.getString(c, "focus")))))))
                .then(literal("sethome").then(agentArgument().executes(c -> run(c, () -> manager.setHome(agent(c))))))
                .then(literal("home").then(agentArgument().executes(c -> run(c, () -> manager.home(agent(c))))))
                .then(literal("travel").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.travel(agent(c), BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("equip").then(agentArgument().executes(c -> run(c, () -> manager.equip(agent(c))))))
                .then(literal("combat").then(agentArgument().then(argument("allowed", BooleanArgument.bool())
                        .executes(c -> run(c, () -> manager.combat(agent(c), BooleanArgument.getBool(c, "allowed")))))))
                .then(literal("spar").then(agentArgument().then(agentArgument("partner")
                        .executes(c -> run(c, () -> manager.spar(agent(c), agent(c, "partner")))))))
                .then(literal("inbox").then(agentArgument().then(argument("payload", StringArgument.greedyString())
                        .executes(c -> run(c, () -> {
                            if (c.getSource().getEntity() != null) {
                                throw new IllegalStateException("Desktop requests require the local console");
                            }
                            return manager.inbox(agent(c), StringArgument.getString(c, "payload"));
                        })))))
                .then(literal("architect").then(agentArgument().then(argument("brief", StringArgument.greedyString())
                        .executes(c -> run(c, () -> manager.architect(agent(c), c.getSource().getPlayer(),
                                StringArgument.getString(c, "brief")))))))
                .then(literal("talk").then(agentArgument().then(argument("message", StringArgument.greedyString())
                        .executes(c -> run(c, () -> manager.talk(agent(c), c.getSource().getPlayer(),
                                StringArgument.getString(c, "message")))))))
                .then(literal("ask").then(agentArgument().then(argument("instruction", StringArgument.greedyString())
                        .executes(c -> run(c, () -> manager.ask(agent(c), c.getSource().getPlayer(),
                                StringArgument.getString(c, "instruction")))))))
                .then(literal("sleep").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.sleep(agent(c), BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("preview").then(argument("file", StringArgument.word())
                        .executes(c -> run(c, () -> manager.preview(StringArgument.getString(c, "file"))))))
                .then(literal("substitute").then(argument("from", StringArgument.word())
                        .then(argument("to", StringArgument.word())
                                .executes(c -> run(c, () -> manager.substitute(StringArgument.getString(c, "from"),
                                        StringArgument.getString(c, "to")))))))
                .then(technicalCommand())
                .then(literal("design").then(argument("width", IntegerArgument.integer(3, 16))
                        .then(argument("depth", IntegerArgument.integer(3, 16))
                                .then(argument("wood", StringArgument.word())
                                        .suggests(serverOnly((server, context, builder) -> suggest(CraftPlan.woods(), builder)))
                                        .then(argument("turns", IntegerArgument.integer(0, 3))
                                                .executes(c -> run(c, () -> manager.design(
                                                        IntegerArgument.getInteger(c, "width"),
                                                        IntegerArgument.getInteger(c, "depth"),
                                                        StringArgument.getString(c, "wood"),
                                                        IntegerArgument.getInteger(c, "turns")))))))))
                .then(houseCommand())
                .then(literal("hallcrew").then(argument("names",StringArgument.word())
                        .executes(c -> run(c, () -> manager.hallCrew(StringArgument.getString(c,"names"),null)))
                        .then(literal("near").then(argument("pos",BlockPosArgument.blockPos())
                                .executes(c -> run(c, () -> manager.hallCrew(StringArgument.getString(c,"names"),
                                        BlockPosArgument.getBlockPos(c,"pos"))))))))
                .then(literal("build").then(agentArgument().then(agentArgument("left").then(agentArgument("right")
                        .executes(c -> run(c, () -> manager.build(agent(c), agent(c, "left"), agent(c, "right"),
                                c.getSource().getPlayer())))
                        .then(literal("near").then(argument("pos", BlockPosArgument.blockPos())
                                .executes(c -> run(c, () -> manager.buildNear(agent(c), agent(c, "left"), agent(c, "right"),
                                        c.getSource().getPlayer(), BlockPosArgument.getBlockPos(c, "pos"))))))))))
                .then(literal("construction").then(argument("action", StringArgument.word())
                        .then(argument("pos", BlockPosArgument.blockPos())
                        .then(argument("fingerprint", StringArgument.word())
                        .executes(c -> run(c, () -> manager.construction(StringArgument.getString(c, "action"),
                                BlockPosArgument.getBlockPos(c, "pos"), StringArgument.getString(c, "fingerprint"))))
                        .then(argument("section", IntegerArgument.integer(0, MegabasePlan.MAX_PARTS - 1))
                        .executes(c -> run(c, () -> manager.construction(StringArgument.getString(c, "action"),
                                BlockPosArgument.getBlockPos(c, "pos"), StringArgument.getString(c, "fingerprint"),
                                IntegerArgument.getInteger(c, "section")))))))))
                .then(literal("project").executes(c -> run(c, () -> manager.projectStatus()))
                        // Stop the active project for the owner's own design. Receipts stay for "finish the house".
                        .then(literal("replace").executes(c -> run(c, () -> manager.replaceProject()))))
                .then(literal("base").then(agentArgument().then(agentArgument("left").then(agentArgument("right")
                        .executes(c -> run(c, () -> manager.base(agent(c), agent(c, "left"), agent(c, "right"),
                                c.getSource().getPlayer())))))))
                .then(literal("maintain").then(agentArgument().then(argument("allowed", BooleanArgument.bool())
                        .executes(c -> run(c, () -> manager.maintain(agent(c), BooleanArgument.getBool(c, "allowed")))))))
                .then(literal("roof").then(agentArgument().executes(c -> run(c, () -> manager.finishRoof(agent(c))))))
                .then(literal("gallery").then(agentArgument().then(argument("count", IntegerArgument.integer(0, Blueprint.MAX_ESTATE_BLOCKS - 1))
                        .executes(c -> run(c, () -> manager.continueGallery(agent(c), IntegerArgument.getInteger(c, "count")))))))
                .then(literal("repair").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.repair(agent(c), BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("quarry").then(agentArgument().then(argument("count", IntegerArgument.integer(1, 64))
                        .executes(c -> run(c, () -> manager.quarry(agent(c), IntegerArgument.getInteger(c, "count")))))))
                .then(literal("gather").then(agentArgument().then(argument("count", IntegerArgument.integer(1, 64))
                        .executes(c -> run(c, () -> manager.gather(agent(c), IntegerArgument.getInteger(c, "count"), null))))))
                .then(worksCommand())
                .then(literal("expand").then(argument("count", IntegerArgument.integer(0, 5))
                        .executes(c -> run(c, () -> manager.expand(IntegerArgument.getInteger(c, "count"))))))
                .then(literal("farm").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.farm(agent(c), BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("feed").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.feed(agent(c), BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("mine").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> run(c, () -> manager.gather(agent(c), 1, BlockPosArgument.getBlockPos(c, "pos")))))))
                .then(literal("place").then(agentArgument().then(argument("item", StringArgument.word())
                        .then(argument("pos", BlockPosArgument.blockPos())
                                .executes(c -> run(c, () -> manager.place(agent(c), StringArgument.getString(c, "item"),
                                        BlockPosArgument.getBlockPos(c, "pos"))))))))
                .then(literal("craft").then(agentArgument().then(argument("recipe", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Craft.recipes(), builder)))
                        .executes(c -> run(c, () -> manager.craft(agent(c), StringArgument.getString(c, "recipe"), 1)))
                        .then(argument("times", IntegerArgument.integer(1, 64))
                                .executes(c -> run(c, () -> manager.craft(agent(c), StringArgument.getString(c, "recipe"),
                                        IntegerArgument.getInteger(c, "times"))))))))
                .then(literal("stock").executes(c -> run(c, () -> manager.stock())))
                .then(literal("sharehouse").executes(c -> run(c, () -> manager.shareHouse(c.getSource().getPlayer()))))
                .then(literal("share").then(agentArgument().then(agentArgument("recipient")
                        .then(argument("item", StringArgument.word())
                                .suggests(serverOnly((server, context, builder) -> suggest(Transfer.items(), builder)))
                                .then(argument("count", IntegerArgument.integer(1, 64))
                                        .then(argument("pos", BlockPosArgument.blockPos())
                                                .executes(c -> run(c, () -> manager.share(agent(c), agent(c, "recipient"),
                                                        StringArgument.getString(c, "item"),
                                                        IntegerArgument.getInteger(c, "count"),
                                                        BlockPosArgument.getBlockPos(c, "pos"))))))))))
                .then(transferCommand(true))
                .then(transferCommand(false))
                .then(literal("smelt").then(agentArgument().then(argument("recipe", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Smelt.recipes(), builder)))
                        .then(argument("times", IntegerArgument.integer(1, 64))
                                .then(argument("pos", BlockPosArgument.blockPos())
                                        .executes(c -> run(c, () -> manager.smelt(agent(c), StringArgument.getString(c, "recipe"),
                                                IntegerArgument.getInteger(c, "times"), BlockPosArgument.getBlockPos(c, "pos")))))))))
                .then(literal("follow").then(agentArgument().then(argument("player", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(server.getPlayerList().getPlayers()
                                .stream().map(player -> player.getGameProfile().name()), builder)))
                        .executes(c -> run(c, () -> manager.follow(agent(c), StringArgument.getString(c, "player")))))))
                .then(literal("cancel").executes(c -> run(c, () -> manager.cancelAll()))
                        .then(agentArgument().executes(c -> run(c, () -> manager.cancel(agent(c))))))
                .then(groupCommand())
                .then(literal("stop").executes(c -> run(c, () -> manager.stop()))
                        .then(agentArgument().executes(c -> run(c, () -> manager.stop(agent(c))))))
                .then(literal("resume").executes(c -> run(c, () -> manager.resume()))
                        .then(agentArgument().executes(c -> run(c, () -> manager.resume(agent(c)))))));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> worksCommand() {
        var count = argument("length", IntegerArgument.integer(1, 12)).executes(c -> run(c, () ->
                manager.works(agent(c), StringArgument.getString(c, "kind"), BlockPosArgument.getBlockPos(c, "pos"),
                        StringArgument.getString(c, "direction"), IntegerArgument.getInteger(c, "length"))));
        var direction = argument("direction", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(WorksPlan.BEARINGS, builder))).then(count);
        return literal("works").then(agentArgument().then(argument("kind", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(WorksPlan.KINDS, builder)))
                .then(argument("pos", BlockPosArgument.blockPos()).then(direction))));
    }

    /** Closed technical designs. The code is parsed by TechBuild and never reaches another dispatcher. */
    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> technicalCommand() {
        return literal("technical")
                .then(literal("preview").then(argument("code", StringArgument.greedyString())
                        .executes(c -> run(c, () -> manager.technicalPreview(StringArgument.getString(c, "code"))))))
                .then(literal("approve").executes(c -> run(c, () -> manager.technicalApprove())))
                .then(literal("clear").executes(c -> run(c, () -> manager.technicalClear())))
                .then(literal("spawners").executes(c -> run(c, () -> manager.technicalSpawners())))
                .then(literal("kill").then(agentArgument().executes(c -> run(c, () -> manager.technicalKill(agent(c))))))
                .then(literal("generator").then(agentArgument().then(argument("pos", BlockPosArgument.blockPos())
                        .then(argument("count", IntegerArgument.integer(1, GeneratorShift.MAX))
                                .executes(c -> run(c, () -> manager.technicalGenerator(agent(c),
                                        BlockPosArgument.getBlockPos(c, "pos"), IntegerArgument.getInteger(c, "count"))))))));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> houseCommand() {
        var turns = argument("turns", IntegerArgument.integer(-1, 3)).executes(c -> run(c, () ->
                manager.house(StringArgument.getString(c, "style"), IntegerArgument.getInteger(c, "width"),
                        IntegerArgument.getInteger(c, "depth"), StringArgument.getString(c, "wood"),
                        IntegerArgument.getInteger(c, "turns"))));
        turns.then(argument("panel", IntegerArgument.integer(0,4096)).then(argument("tile", IntegerArgument.integer(0,4096))
                .executes(c -> run(c, () -> manager.house(StringArgument.getString(c,"style"),
                        IntegerArgument.getInteger(c,"width"),IntegerArgument.getInteger(c,"depth"),
                        StringArgument.getString(c,"wood"),IntegerArgument.getInteger(c,"turns"),
                        IntegerArgument.getInteger(c,"panel"),IntegerArgument.getInteger(c,"tile"))))
                .then(argument("decor", IntegerArgument.integer(0,26)).executes(c -> run(c, () ->
                        manager.house(StringArgument.getString(c,"style"), IntegerArgument.getInteger(c,"width"),
                                IntegerArgument.getInteger(c,"depth"), StringArgument.getString(c,"wood"),
                                IntegerArgument.getInteger(c,"turns"), IntegerArgument.getInteger(c,"panel"),
                                IntegerArgument.getInteger(c,"tile"), Protocol.StudioDecor.from(IntegerArgument.getInteger(c,"decor"))))))));
        var wood = argument("wood", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> {
                    var species = CraftPlan.woods().stream();
                    if (!StudioHouses.STYLES.contains(StringArgument.getString(context,"style")))
                        species = java.util.stream.Stream.concat(species, java.util.stream.Stream.of("local"));
                    return suggest(species, builder);
                })).then(turns);
        return literal("house").then(argument("style", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(StudioHouses.allStyles(), builder)))
                .then(argument("width", IntegerArgument.integer(5, 64))
                        .then(argument("depth", IntegerArgument.integer(5, 64)).then(wood))));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> groupCommand() {
        return literal("group")
                .then(literal("talk").then(argument("message", StringArgument.greedyString()).executes(c ->
                        run(c, () -> manager.group(a -> manager.talk(a, c.getSource().getPlayer(),
                                StringArgument.getString(c, "message")))))))
                .then(literal("combat").then(argument("allowed", BooleanArgument.bool())
                        .executes(c -> run(c, () -> manager.group(a -> manager.combat(a, BooleanArgument.getBool(c, "allowed")))))))
                .then(literal("home").executes(c -> run(c, () -> manager.group(manager::home))))
                .then(literal("resume").executes(c -> run(c, () -> manager.group(manager::resume))))
                .then(literal("follow").then(argument("player", StringArgument.word())
                        .executes(c -> run(c, () -> manager.group(a -> manager.follow(a, StringArgument.getString(c, "player")))))))
                .then(literal("mode").then(argument("level", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Initiative.MODES, builder)))
                        .executes(c -> run(c, () -> manager.group(a -> manager.mode(a, StringArgument.getString(c, "level")))))))
                .then(literal("priority").then(argument("focus", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(Initiative.PRIORITIES, builder)))
                        .executes(c -> run(c, () -> manager.group(a -> manager.priority(a, StringArgument.getString(c, "focus")))))));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> transferCommand(boolean deposit) {
        return literal(deposit ? "deposit" : "withdraw").then(agentArgument().then(argument("item", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(Transfer.items(), builder)))
                .then(argument("count", IntegerArgument.integer(1, 64))
                        .then(argument("pos", BlockPosArgument.blockPos())
                                .executes(c -> run(c, () -> manager.transfer(agent(c), StringArgument.getString(c, "item"),
                                        IntegerArgument.getInteger(c, "count"), deposit, BlockPosArgument.getBlockPos(c, "pos"))))))));
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> agentArgument() {
        return agentArgument("agent");
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> agentArgument(String key) {
        return argument(key, StringArgument.word()).suggests(serverOnly((server, context, builder) ->
                suggest(roster.members().stream().map(Agent::alias), builder)));
    }

    private Agent agent(CommandContext<CommandSourceStack> context) {
        return agent(context, "agent");
    }

    private Agent agent(CommandContext<CommandSourceStack> context, String key) {
        return roster.find(StringArgument.getString(context, key))
                .orElseThrow(() -> new IllegalStateException("Unknown agent. Use /olympus list."));
    }

    private static int run(CommandContext<CommandSourceStack> context, Supplier<String> action) {
        var source = context.getSource();
        var origin = ((CommandOrigin) source).olympus$origin();
        boolean console = source.getEntity() == null && origin == source.getServer();
        boolean human = source.getEntity() instanceof ServerPlayer player && !(player instanceof EntityPlayerMPFake)
                && origin == player.commandSource();
        if (manager == null || (!console && !human)) {
            source.sendFailure(Component.literal("Olympus requires a ready server and a human administrator"));
            return 0;
        }
        try {
            String result = action.get();
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (IllegalStateException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }
}
