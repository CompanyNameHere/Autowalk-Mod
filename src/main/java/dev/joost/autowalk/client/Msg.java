package dev.joost.autowalk.client;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Chat output in one vanilla-looking house style: a gold [Autowalk] tag, then plain text with the key bits in aqua. */
final class Msg {
    private Msg() {}

    static MutableComponent line(String text) {
        return Component.literal("[Autowalk] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.WHITE));
    }

    static MutableComponent debug(String text) {
        return Component.literal("[Autowalk] ").withStyle(ChatFormatting.DARK_GRAY).append(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    static MutableComponent error(String text) {
        return Component.literal("[Autowalk] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.RED));
    }
}
