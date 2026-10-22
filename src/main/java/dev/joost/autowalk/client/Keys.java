package dev.joost.autowalk.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.joost.autowalk.Autowalk;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/** Key bindings (rebindable in Options > Controls > Autowalk). */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class Keys {
    public static final KeyMapping HOMES = new KeyMapping("key.autowalk.homes", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, "key.categories.autowalk");
    public static final KeyMapping STOP = new KeyMapping("key.autowalk.stop", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "key.categories.autowalk");

    private Keys() {}

    @SubscribeEvent
    static void register(RegisterKeyMappingsEvent event) {
        event.register(HOMES);
        event.register(STOP);
    }

    /** Called every client tick (in game, no screen open). */
    static void poll(Minecraft mc) {
        while (HOMES.consumeClick()) {
            if (mc.screen == null) AutowalkScreen.open();
        }
        while (STOP.consumeClick()) AutowalkClient.stop();
    }
}
