package com.dominiontrademarketing.kingdomcore.wild;

import java.util.function.Function;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Game events and commands for wild sites and the journal. */
public final class Wild {
    private Wild() {}

    public static void register(IEventBus bus) {
        bus.addListener(Wild::onCommands);
        bus.addListener(Wild::onTick);
        bus.addListener(WildSites::onChangeTarget);
        bus.addListener(WildSites::onIncomingDamage);
        bus.addListener(WildSites::onGuardDeath);
        bus.addListener(WildSites::onGuardLeave);
        bus.addListener(OldLandSites::onChunkLoad);
        bus.addListener(OldLandSites::onTick);
        bus.addListener(Watchtowers::onTick);
        bus.addListener(Watchtowers::onUseBlock);
        bus.addListener(WildRoads::onTick);
    }

    private static void onTick(ServerTickEvent.Post event) {
        WildSites.tick(event.getServer());
        WildSites.tickSearches(event.getServer());
        CaveFinds.tick(event.getServer());
    }

    private static void onCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("kingdom")
                .then(Commands.literal("journal").executes(c -> reply(c, WildSites::openJournal)))
                .then(Commands.literal("admin").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("wild")
                                .then(Commands.literal("info").executes(c -> reply(c, WildSites::adminInfo)))
                                .then(Commands.literal("reset").executes(c -> reply(c, WildSites::adminReset)))
                                .then(Commands.literal("oldland").executes(c -> reply(c, OldLandSites::adminInfo)))
                                .then(Commands.literal("towers").executes(c -> reply(c, Watchtowers::adminInfo))
                                        .then(Commands.literal("build").executes(c -> reply(c, Watchtowers::adminBuild)))
                                        .then(Commands.literal("top").executes(c -> reply(c, Watchtowers::adminTop))))
                                .then(Commands.literal("roads").executes(c -> reply(c, WildRoads::adminInfo))
                                        .then(Commands.literal("build").executes(c -> reply(c, WildRoads::adminBuild)))
                                        .then(Commands.literal("bridge").executes(c -> reply(c, WildRoads::adminBridge)))
                                        .then(Commands.literal("reach").executes(c -> reply(c, WildRoads::adminReach))))
                                .then(Commands.literal("find").then(siteArg().executes(c -> reply(c, p -> WildSites.adminFind(p, StringArgumentType.getString(c, "site"))))))
                                .then(Commands.literal("place").then(siteArg().executes(c -> reply(c, p -> WildSites.adminPlace(p, StringArgumentType.getString(c, "site"))))))
                                .then(Commands.literal("set").then(siteArg().executes(c -> reply(c, p -> WildSites.adminSet(p, StringArgumentType.getString(c, "site")))))))));
        d.register(Commands.literal("journal").executes(c -> reply(c, WildSites::openJournal)));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> siteArg() {
        return Commands.argument("site", StringArgumentType.word())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(WildSites.settings().sites().keySet(), b));
    }

    private static int reply(CommandContext<CommandSourceStack> c, Function<ServerPlayer, Component> action) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        Component msg = action.apply(player);
        if (msg != null && !msg.getString().isEmpty()) c.getSource().sendSuccess(() -> msg, false);
        return 1;
    }
}
