package dev.joost.autowalk.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.joost.autowalk.core.Homes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;

/** {@code /autowalk home ...}: everything the homes screen can do, as commands (so it can be driven and tested without a mouse). */
final class HomeCommands {
    private HomeCommands() {}

    private static final com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> NAMES = (ctx, b) ->
            SharedSuggestionProvider.suggest(HomeBook.homes().all().stream().map(Homes.Home::name), b);

    static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("home")
                .executes(c -> list(c.getSource()))
                .then(Commands.literal("list").executes(c -> list(c.getSource())))
                .then(Commands.literal("set")
                        .then(Commands.argument("name", StringArgumentType.word())
                                .executes(c -> set(c.getSource(), name(c), null, null))
                                .then(Commands.argument("pos", ColumnPosArgument.columnPos())
                                        .executes(c -> set(c.getSource(), name(c), ColumnPosArgument.getColumnPos(c, "pos"), null))
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .executes(c -> set(c.getSource(), name(c), ColumnPosArgument.getColumnPos(c, "pos"),
                                                        IntegerArgumentType.getInteger(c, "y")))))))
                .then(Commands.literal("go")
                        .then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES).executes(c -> {
                            String err = HomeBook.go(name(c));
                            if (err != null) {
                                c.getSource().sendSuccess(() -> Msg.error(err), false);
                                return 0;
                            }
                            return 1;
                        })))
                .then(Commands.literal("remove")
                        .then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES).executes(c -> {
                            boolean gone = HomeBook.remove(name(c));
                            c.getSource().sendSuccess(() -> gone ? Msg.line("removed home " + name(c)) : Msg.error("no home called " + name(c)), false);
                            return gone ? 1 : 0;
                        })))
                .then(Commands.literal("rename")
                        .then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES)
                                .then(Commands.argument("to", StringArgumentType.word()).executes(c -> {
                                    String err = HomeBook.rename(name(c), StringArgumentType.getString(c, "to"));
                                    c.getSource().sendSuccess(() -> err == null
                                            ? Msg.line("renamed " + name(c) + " to " + StringArgumentType.getString(c, "to")) : Msg.error(err), false);
                                    return err == null ? 1 : 0;
                                }))))
                .then(Commands.literal("clear").executes(c -> {
                    HomeBook.clear();
                    c.getSource().sendSuccess(() -> Msg.line("all homes removed"), false);
                    return 1;
                }));
    }

    private static String name(com.mojang.brigadier.context.CommandContext<CommandSourceStack> c) {
        return StringArgumentType.getString(c, "name");
    }

    private static int set(CommandSourceStack src, String name, net.minecraft.server.level.ColumnPos cp, Integer y) {
        String err = HomeBook.set(name, cp == null ? null : cp.x(), y, cp == null ? null : cp.z());
        if (err != null) {
            src.sendSuccess(() -> Msg.error(err), false);
            return 0;
        }
        var h = HomeBook.homes().get(name).orElseThrow();
        src.sendSuccess(() -> Msg.line((HomeBook.lastReplaced ? "moved home " : "saved home ") + HomeBook.describe(h)), false);
        return 1;
    }

    private static int list(CommandSourceStack src) {
        var all = HomeBook.homes().all();
        if (all.isEmpty()) {
            src.sendSuccess(() -> Msg.line("no homes yet: /autowalk home set <name> saves where you stand"), false);
            return 1;
        }
        src.sendSuccess(() -> Msg.line(all.size() + (all.size() == 1 ? " home:" : " homes:")), false);
        for (Homes.Home h : all) {
            int d = HomeBook.distance(h);
            src.sendSuccess(() -> net.minecraft.network.chat.Component.literal("  " + HomeBook.describe(h) + (d >= 0 ? "  " + dev.joost.autowalk.core.Eta.formatDistance(d) : ""))
                    .withStyle(net.minecraft.ChatFormatting.AQUA), false);
        }
        return all.size();
    }
}
