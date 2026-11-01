package dev.joost.autowalk.backend;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

/**
 * {@code /autowalk setting search|get|set|reset}: every Baritone setting, live, with tab completion of names.
 * Our walker profile (no breaking, no placing, ...) is applied once at launch, so changes made here stick.
 */
final class BaritoneSettingsCommand {
    /** Settings that let Baritone change the world or your inventory; we warn when they are switched on. */
    private static final Set<String> WORLD_CHANGING = Set.of("allowbreak", "allowplace", "allowinventory", "allowwaterbucketfall",
            "autotool", "allowparkour", "allowparkourplace");

    private BaritoneSettingsCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> build() {
        SuggestionProvider<CommandSourceStack> names = (ctx, b) ->
                SharedSuggestionProvider.suggest(BaritoneAPI.getSettings().byLowerName.keySet(), b);
        return Commands.literal("setting")
                .then(Commands.literal("search").then(Commands.argument("text", StringArgumentType.word()).executes(c -> {
                    String text = StringArgumentType.getString(c, "text").toLowerCase(java.util.Locale.ROOT);
                    var hits = BaritoneAPI.getSettings().byLowerName.keySet().stream().filter(n -> n.contains(text)).sorted().toList();
                    say(c.getSource(), hits.size() + " settings match '" + text + "': "
                            + hits.stream().limit(40).collect(Collectors.joining(", ")) + (hits.size() > 40 ? ", ..." : ""));
                    return hits.size();
                })))
                .then(Commands.literal("get").then(Commands.argument("name", StringArgumentType.word()).suggests(names).executes(c -> {
                    Settings.Setting<?> s = find(c.getSource(), StringArgumentType.getString(c, "name"));
                    if (s == null) return 0;
                    say(c.getSource(), s.getName() + " = " + s.value + "   (default " + s.defaultValue + ", " + s.getValueClass().getSimpleName() + ")");
                    return 1;
                })))
                .then(Commands.literal("set").then(Commands.argument("name", StringArgumentType.word()).suggests(names)
                        .then(Commands.argument("value", StringArgumentType.greedyString()).executes(c -> set(c.getSource(),
                                StringArgumentType.getString(c, "name"), StringArgumentType.getString(c, "value"))))))
                .then(Commands.literal("reset").then(Commands.argument("name", StringArgumentType.word()).suggests(names).executes(c -> {
                    Settings.Setting<?> s = find(c.getSource(), StringArgumentType.getString(c, "name"));
                    if (s == null) return 0;
                    BaritoneOverrides.reset(s);
                    say(c.getSource(), s.getName() + " reset to " + s.value + " (the walker profile)");
                    return 1;
                })));
    }

    private static Settings.Setting<?> find(CommandSourceStack src, String name) {
        BaritoneSession.configure(); // make sure we show/modify the settings after our walker profile, not before
        Settings.Setting<?> s = BaritoneAPI.getSettings().byLowerName.get(name.toLowerCase(java.util.Locale.ROOT));
        if (s == null) say(src, "no such Baritone setting: " + name + " (try /autowalk setting search <text>)");
        return s;
    }

    @SuppressWarnings("unchecked")
    private static int set(CommandSourceStack src, String name, String raw) {
        Settings.Setting<Object> s = (Settings.Setting<Object>) find(src, name);
        if (s == null) return 0;
        Class<?> t = s.getValueClass();
        Object v;
        try {
            if (t == Boolean.class) {
                String r = raw.trim().toLowerCase(java.util.Locale.ROOT);
                if (!r.equals("true") && !r.equals("false")) {
                    say(src, s.getName() + " is true/false, not '" + raw + "'");
                    return 0;
                }
                v = Boolean.parseBoolean(r);
            }
            else if (t == Integer.class) v = Integer.parseInt(raw.trim());
            else if (t == Long.class) v = Long.parseLong(raw.trim());
            else if (t == Double.class) v = Double.parseDouble(raw.trim());
            else if (t == Float.class) v = Float.parseFloat(raw.trim());
            else if (t == String.class) v = raw;
            else {
                say(src, s.getName() + " is a " + t.getSimpleName() + "; only true/false, numbers and text can be set from here");
                return 0;
            }
        } catch (NumberFormatException e) {
            say(src, "'" + raw + "' is not a valid " + t.getSimpleName());
            return 0;
        }
        s.value = v;
        BaritoneOverrides.remember(s);
        say(src, s.getName() + " = " + v + (WORLD_CHANGING.contains(s.getName().toLowerCase(java.util.Locale.ROOT)) && Boolean.TRUE.equals(v)
                ? "   (warning: this lets Baritone change the world or your inventory)" : ""));
        return 1;
    }

    private static void say(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal("[autowalk] " + msg), false);
    }
}
