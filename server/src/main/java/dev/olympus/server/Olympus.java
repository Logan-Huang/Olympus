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

    @Override
    public void onInitializeServer() {
        try {
            var config = FabricLoader.getInstance().getConfigDir();
            roster = Roster.read(config.resolve("olympus.properties"));
            Protection.configure(ProtectedArea.read(config.resolve("olympus-protected.txt")));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read Olympus configuration", e);
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> register(dispatcher));
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, parameters) -> {
            if (!message.hasSignatureFrom(sender.getUUID()) || message.hasExpiredServer(java.time.Instant.now())) return;
            String text = message.signedContent();
            int split = text.indexOf(' ');
            boolean starter = BaseProject.requested(text);
            if (!starter && (!text.startsWith("@") || split < 2)) return;
            var server = sender.level().getServer();
            server.execute(() -> {
                if (manager == null || server.getPlayerList().getPlayer(sender.getUUID()) != sender || !authorized(sender)) return;
                if (starter) {
                    try {
                        sender.sendSystemMessage(Component.literal(manager.starterRequest(sender, text)));
                    } catch (IllegalStateException | IllegalArgumentException rejected) {
                        sender.sendSystemMessage(Component.literal(rejected.getMessage()));
                    }
                    return;
                }
                String recipient = text.substring(1, split);
                if (recipient.equalsIgnoreCase("everyone")) {
                    try {
                        sender.sendSystemMessage(Component.literal(manager.group(a ->
                                manager.talk(a, sender, text.substring(split + 1)))));
                    } catch (IllegalArgumentException | IllegalStateException rejected) {
                        sender.sendSystemMessage(Component.literal(rejected.getMessage()));
                    }
                    return;
                }
                roster.find(recipient).ifPresent(agent -> {
                    try {
                        sender.sendSystemMessage(Component.literal(manager.mention(agent, sender, text.substring(split + 1))));
                    } catch (IllegalArgumentException | IllegalStateException rejected) {
                        sender.sendSystemMessage(Component.literal(rejected.getMessage()));
                    }
                });
            });
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> manager = new AgentManager(server, roster));
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) manager.close();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> manager = null);
    }

    static Performance performance() { return manager == null ? null : manager.performance; }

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
                .then(literal("list").executes(c -> run(c, () -> manager.list())))
                .then(literal("status").executes(c -> run(c, () -> manager.status())))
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
                .then(literal("equip").then(agentArgument().executes(c -> run(c, () -> manager.equip(agent(c))))))
                .then(literal("combat").then(agentArgument().then(argument("allowed", BooleanArgument.bool())
                        .executes(c -> run(c, () -> manager.combat(agent(c), BooleanArgument.getBool(c, "allowed")))))))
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
                .then(literal("build").then(agentArgument().then(agentArgument("left").then(agentArgument("right")
                        .executes(c -> run(c, () -> manager.build(agent(c), agent(c, "left"), agent(c, "right"),
                                c.getSource().getPlayer())))))))
                .then(literal("project").executes(c -> run(c, () -> manager.projectStatus())))
                .then(literal("base").then(agentArgument().then(agentArgument("left").then(agentArgument("right")
                        .executes(c -> run(c, () -> manager.base(agent(c), agent(c, "left"), agent(c, "right"),
                                c.getSource().getPlayer())))))))
                .then(literal("maintain").then(agentArgument().then(argument("allowed", BooleanArgument.bool())
                        .executes(c -> run(c, () -> manager.maintain(agent(c), BooleanArgument.getBool(c, "allowed")))))))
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

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> houseCommand() {
        var turns = argument("turns", IntegerArgument.integer(-1, 3)).executes(c -> run(c, () ->
                manager.house(StringArgument.getString(c, "style"), IntegerArgument.getInteger(c, "width"),
                        IntegerArgument.getInteger(c, "depth"), StringArgument.getString(c, "wood"),
                        IntegerArgument.getInteger(c, "turns"))));
        var wood = argument("wood", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(CraftPlan.woods(), builder))).then(turns);
        return literal("house").then(argument("style", StringArgument.word())
                .suggests(serverOnly((server, context, builder) -> suggest(HouseStyle.STYLES, builder)))
                .then(argument("width", IntegerArgument.integer(5, 15))
                        .then(argument("depth", IntegerArgument.integer(5, 9)).then(wood))));
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> groupCommand() {
        return literal("group")
                .then(literal("talk").then(argument("message", StringArgument.greedyString()).executes(c ->
                        run(c, () -> manager.group(a -> manager.talk(a, c.getSource().getPlayer(),
                                StringArgument.getString(c, "message")))))))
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
