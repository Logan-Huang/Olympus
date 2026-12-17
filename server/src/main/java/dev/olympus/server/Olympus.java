package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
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
    private Roster roster;

    @Override
    public void onInitializeServer() {
        try {
            roster = Roster.read(FabricLoader.getInstance().getConfigDir().resolve("olympus.properties"));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read Olympus roster", e);
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> manager = new AgentManager(server, roster));
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) manager.stop();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> manager = null);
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
                .then(literal("follow").then(agentArgument().then(argument("player", StringArgument.word())
                        .suggests(serverOnly((server, context, builder) -> suggest(server.getPlayerList().getPlayers()
                                .stream().map(player -> player.getGameProfile().name()), builder)))
                        .executes(c -> run(c, () -> manager.follow(agent(c), StringArgument.getString(c, "player")))))))
                .then(literal("stop").executes(c -> run(c, () -> manager.stop()))
                        .then(agentArgument().executes(c -> run(c, () -> manager.stop(agent(c))))))
                .then(literal("resume").executes(c -> run(c, () -> manager.resume()))));
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> agentArgument() {
        return argument("agent", StringArgument.word()).suggests(serverOnly((server, context, builder) ->
                suggest(roster.members().stream().map(Agent::alias), builder)));
    }

    private Agent agent(CommandContext<CommandSourceStack> context) {
        return roster.find(StringArgument.getString(context, "agent"))
                .orElseThrow(() -> new IllegalStateException("Unknown agent. Use /olympus list."));
    }

    private static int run(CommandContext<CommandSourceStack> context, Supplier<String> action) {
        var source = context.getSource();
        if (manager == null || source.getEntity() instanceof EntityPlayerMPFake) {
            source.sendFailure(Component.literal("Olympus requires a ready server and a human administrator"));
            return 0;
        }
        try {
            String result = action.get();
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }
}
