package dev.joost.autowalk.client;

import dev.joost.autowalk.Autowalk;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

/**
 * The walk readout: two short lines of plain shadowed text in the bottom-right corner ("ETA 4:15" over "612 blocks"; the top line says what
 * the walker is busy with instead when it is: "Rowing", "Eating"...), a hairline under them that fills as the walk progresses, gone a few seconds after arriving. It moves up above the
 * status bars when the window is too narrow for it to sit beside the hotbar, and is fainter while the movie camera films.
 */
@EventBusSubscriber(modid = Autowalk.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class EtaHud {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Autowalk.MOD_ID, "eta");

    private EtaHud() {}

    @SubscribeEvent
    static void register(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ID, (g, d) -> {
            long t0 = dev.joost.autowalk.core.PerfMeter.start();
            g.drawManaged(() -> render(g, d)); // one batch: each drawString/fill otherwise flushes its own draw call
            dev.joost.autowalk.core.PerfMeter.stop(dev.joost.autowalk.core.PerfMeter.Section.HUD, t0);
        });
    }

    private static final double SLIDE = 0.55, HOLD = 4.0, OUT = 0.5, RISE_PX = 10;

    /** The last ETA text shown, kept so it can float away when the walk ends. */
    private static String lastHead, lastTail;
    private static long etaEndedAt;
    private static AutowalkClient.EtaView cachedView;
    private static long viewTick = Long.MIN_VALUE;

    private static double ease(double t) {
        t = Math.max(0, Math.min(1, t));
        return 1 - Math.pow(1 - t, 3);
    }

    private static int withAlpha(int rgb, double a) {
        int al = (int) Math.round(255 * Math.max(0, Math.min(1, a)));
        return al <= 3 ? 0 : (al << 24) | (rgb & 0xFFFFFF);
    }

    /** Top of the readout: in the bottom-right corner beside the hotbar if it fits there, else above the hearts and hunger. */
    private static int top(GuiGraphics g, int width) {
        var mc = Minecraft.getInstance();
        boolean offhandRight = mc.options.mainHand().get() == net.minecraft.world.entity.HumanoidArm.LEFT;
        int clearOfHotbar = g.guiWidth() / 2 + 91 + (offhandRight ? 29 : 0) + 6;
        return g.guiWidth() - width - 6 >= clearOfHotbar ? g.guiHeight() - 27 : g.guiHeight() - 84;
    }

    /**
     * The readout, right-aligned: {@code head} (what is going on: "ETA 4:15", "Rowing"...) above {@code tail} (the distance, grey), and when
     * {@code progress} >= 0 a hairline under it that fills as the walk goes on.
     */
    private static void line(GuiGraphics g, String head, String tail, int headRgb, double dy, double alpha, double progress) {
        boolean filming = CinematicCamera.active();
        if (filming) alpha *= 0.8;
        if (alpha <= 0.02) return;
        var font = Minecraft.getInstance().font;
        int w = Math.max(font.width(head), font.width(tail));
        int right = g.guiWidth() - 6, y = top(g, w) + (int) Math.round(dy);
        if (tail.isEmpty()) y += 11; // a single line (the result) sits on the bottom row
        // while filming there is no hotbar to frame it and the light grey text vanished over sunlit grass and flowers: a faint dark backing
        if (filming) g.fill(right - w - 4, y - 3, right + 3, y + (tail.isEmpty() ? 10 : progress >= 0 ? 24 : 21), withAlpha(0x000000, 0.4 * alpha));
        g.drawString(font, head, right - font.width(head), y, withAlpha(headRgb, alpha), true);
        if (!tail.isEmpty()) g.drawString(font, tail, right - font.width(tail), y + 11, withAlpha(0xAAAAAA, alpha), true);
        if (progress >= 0) {
            int fill = (int) Math.round(w * Math.max(0, Math.min(1, progress)));
            g.fill(right - w, y + 21, right, y + 22, withAlpha(0x000000, 0.35 * alpha));
            if (fill > 0) g.fill(right - w, y + 21, right - w + fill, y + 22, withAlpha(0x80FF20, 0.85 * alpha)); // XP green, fills left to right
        }
    }

    /** What the walker is busy with right now, if not simply walking. */
    private static String activity() {
        if (AutoBed.active()) return "Sleeping";
        if (AutoBoat.active()) return "Rowing";
        if (JumpAssist.active()) return "Jumping";
        if (AutoShield.active()) return "Shielding";
        if (AutoFight.hunting()) return "Hunting";
        if (AutoFight.active()) return "Fighting";
        if (AutoEat.busy()) return "Eating";
        return null;
    }

    /** A short heads-up (boat could not be placed, no food...): small plain text on a dark strip just above the hotbar, fading in and out. */
    private static void drawNotice(GuiGraphics g) {
        String text = AutowalkClient.noticeText();
        if (text == null) return;
        double age = AutowalkClient.noticeAgeSeconds(), total = 5.0;
        if (age > total) return;
        double a = Math.min(ease(age / 0.25), 1 - ease((age - (total - 0.5)) / 0.5));
        var font = Minecraft.getInstance().font;
        float scale = 0.75f;
        int w = font.width(text);
        g.pose().pushPose();
        g.pose().translate(g.guiWidth() / 2f, g.guiHeight() - 70 + (1 - a) * 4, 0);
        g.pose().scale(scale, scale, 1);
        g.fill(-w / 2 - 4, -3, w / 2 + 4, 10, withAlpha(0x000000, 0.45 * a));
        g.drawString(font, text, -w / 2, 0, withAlpha(0xFFFFFF, a), false);
        g.pose().popPose();
    }

    /**
     * While walking: "ETA 4:15" over "612 blocks" ("Finding the way" until there is an estimate, "Rowing"/"Eating"/... while busy). When the walk ends the ETA floats up and fades out, and the result ("Arrived") rises
     * into its place, stays a few seconds, then drifts up and fades too. Nothing goes to chat.
     */
    private static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || !AutowalkConfig.eta) return;
        drawNotice(g);
        long now = System.nanoTime();
        // the numbers change once per game tick, frames come ~3x as often: format the text once per tick
        long tick = mc.level == null ? -1 : mc.level.getGameTime();
        if (tick != viewTick || tick < 0) {
            cachedView = AutowalkClient.etaView();
            viewTick = tick;
        }
        AutowalkClient.EtaView v = cachedView;
        AutowalkClient.EndNote note = AutowalkClient.endNote();
        boolean live = v != null && !v.arrived();

        if (live) {
            String doing = activity();
            boolean unknown = v.time().startsWith("--");
            var pl = mc.player;
            boolean moving = pl != null && pl.getDeltaMovement().horizontalDistanceSqr() > 0.0025; // the ETA waits until the pace is known
            lastHead = doing != null ? doing : !unknown ? "ETA " + v.time() : moving ? "Walking" : "Finding the way";
            lastTail = v.distance();
            etaEndedAt = 0;
            line(g, lastHead, lastTail, doing != null ? 0xFFE080 : unknown ? 0xCCCCCC : 0xFFFFFF, 0, 1, v.progress());
            return;
        }
        if (lastHead != null && etaEndedAt == 0) etaEndedAt = now; // the walk just ended
        double since = etaEndedAt == 0 ? 99 : (now - etaEndedAt) / 1e9;
        if (lastHead != null && since < SLIDE) { // the ETA flows up and loses its opacity
            double e = ease(since / SLIDE);
            line(g, lastHead, lastTail, 0xFFFFFF, -RISE_PX * e, 1 - e, -1);
        } else if (since >= SLIDE) {
            lastHead = null;
        }
        if (note == null) return;
        double age = (now - note.atNanos()) / 1e9;
        if (age < 0.12) return;
        age -= 0.12;
        if (age < SLIDE) { // the result rises into the ETA's place
            double e = ease(age / SLIDE);
            line(g, note.text(), "", note.rgb(), RISE_PX * (1 - e), e, -1);
        } else if (age < HOLD) {
            line(g, note.text(), "", note.rgb(), 0, 1, -1);
        } else if (age < HOLD + OUT) {
            double e = ease((age - HOLD) / OUT);
            line(g, note.text(), "", note.rgb(), -RISE_PX * e, 1 - e, -1);
        }
    }
}
