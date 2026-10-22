package dev.joost.autowalk.client;

import dev.joost.autowalk.cinematic.BiomeKind;
import dev.joost.autowalk.cinematic.ShotType;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * The cinematic shot mix: one slider per shot, showing the share of cuts it gets. A terrain picker shows how that share shifts per
 * biome (long lenses in the open, shoulder shots in forests, the leg shot only on plains). Sliders edit the base weight.
 */
public final class ShotMixScreen extends Screen {
    private static final int BTN = 20, ROW = 24, MAX_WEIGHT = 30;
    private static BiomeKind shown; // null = the base mix, no terrain

    private final Screen parent;
    private MixList list;
    private final List<MixSlider> sliders = new ArrayList<>();

    public ShotMixScreen(Screen parent) {
        super(Component.literal("Shot mix"));
        this.parent = parent;
    }

    static String label(ShotType t) {
        return switch (t) {
            case FIXED_AHEAD -> "Planted ahead";
            case FIXED_SIDE -> "Planted beside";
            case FIXED_HIGH -> "Planted high";
            case FIXED_LOW -> "Planted low";
            case FIXED_BEHIND -> "Planted behind";
            case FIXED_VISTA -> "Wide landscape";
            case FIXED_NEAR_MOB -> "Behind an animal";
            case FIXED_TATAMI -> "Tatami (low, still)";
            case FIXED_TELE -> "Telephoto";
            case FIXED_FAR -> "Far lookout";
            case FIXED_AXIS -> "Down the axis";
            case OVER_SHOULDER -> "Over the shoulder";
            case LEG_TRACK -> "Legs (plains only)";
            case CHASE_LOW -> "Chase";
            case CHASE_QUARTER -> "Chase, angled";
            case CHASE_HIGH -> "Chase, high";
            case SIDE -> "Alongside";
            case FRONT_LOW -> "Coming at you";
            case FRONT_HIGH -> "Front, high";
            case ORBIT -> "Orbit";
            case HEAD_CAM -> "Your eyes";
            case LONG_LENS -> "Long lens behind";
            case FIXED_SUN -> "Sunrise / sunset";
        };
    }

    private static String biomeLabel(BiomeKind b) {
        if (b == null) return "Base mix";
        String n = b.name().toLowerCase();
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    @Override
    protected void init() {
        sliders.clear();
        int panel = Math.min(width - 20, 320), left = (width - panel) / 2;
        List<String> names = new ArrayList<>();
        names.add(biomeLabel(null));
        for (BiomeKind b : BiomeKind.values()) names.add(biomeLabel(b));
        addRenderableWidget(CycleButton.<String>builder(n -> Component.literal(n)).withValues(names).withInitialValue(biomeLabel(shown))
                .withTooltip(b -> Tooltip.create(Component.literal("Shows the shares for this kind of terrain. The shots shift with the terrain by themselves: "
                        + "long lenses in the open, shoulder and eye-level shots among trees, the leg shot only on plains.")))
                .create(left, 24, panel, BTN, Component.literal("Terrain"), (btn, v) -> {
                    shown = null;
                    for (BiomeKind k : BiomeKind.values()) if (biomeLabel(k).equals(v)) shown = k;
                    refresh();
                }));
        list = new MixList(minecraft, panel, height - 36 - 60, 60, ROW);
        list.setX(left);
        List<MixRow> rows = new ArrayList<>();
        rows.add(new MixRow(null, "Planted cameras: the main look"));
        for (ShotType t : ShotType.values()) if (t.fixed && t != ShotType.FIXED_SUN) rows.add(new MixRow(slider(t, panel - 14), null));
        rows.add(new MixRow(null, "Following cameras: the occasional change of scene"));
        for (ShotType t : ShotType.values()) if (!t.fixed) rows.add(new MixRow(slider(t, panel - 14), null));
        list.setRows(rows);
        addRenderableWidget(list);
        int fw = Math.min(150, (width - 30) / 2);
        addRenderableWidget(Button.builder(Component.literal("Reset to default"), b -> {
            ShotType.resetWeights();
            AutowalkConfig.save();
            refresh();
            for (MixSlider s : sliders) s.syncFromWeight();
        }).bounds(width / 2 - fw - 4, height - 28, fw, BTN).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 + 4, height - 28, fw, BTN).build());
    }

    private MixSlider slider(ShotType t, int w) {
        MixSlider s = new MixSlider(t, w);
        sliders.add(s);
        return s;
    }

    private void refresh() {
        for (MixSlider s : sliders) s.refresh();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("Higher = more often. Applies from the next cut."), width / 2, 24 + BTN + 3, 0xA0A0A0);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private final class MixSlider extends AbstractSliderButton {
        private final ShotType shot;

        MixSlider(ShotType t, int w) {
            super(0, 0, w, BTN, Component.empty(), Math.min(1, t.weight / MAX_WEIGHT));
            this.shot = t;
            updateMessage();
        }

        void syncFromWeight() {
            value = Math.min(1, shot.weight / MAX_WEIGHT);
            updateMessage();
        }

        void refresh() {
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            double pct = ShotType.percent(shot, shown);
            boolean blocked = shown != null && shot.factor(shown) == 0;
            setMessage(Component.literal(label(shot) + ": " + (blocked ? "not here" : Math.round(pct) + "%")));
        }

        @Override
        protected void applyValue() {
            shot.weight = Math.round(value * MAX_WEIGHT * 2) / 2.0;
            AutowalkConfig.save();
            ShotMixScreen.this.refresh();
        }
    }

    private final class MixList extends ContainerObjectSelectionList<MixRow> {
        MixList(Minecraft mc, int w, int h, int y, int itemH) {
            super(mc, w, h, y, itemH);
        }

        @Override
        public int getRowWidth() {
            return width - 14;
        }

        void setRows(List<MixRow> rows) {
            replaceEntries(rows);
        }
    }

    private final class MixRow extends ContainerObjectSelectionList.Entry<MixRow> {
        private final MixSlider slider;
        private final String heading;

        MixRow(MixSlider slider, String heading) {
            this.slider = slider;
            this.heading = heading;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int w, int h, int mx, int my, boolean hover, float pt) {
            if (slider == null) {
                g.drawCenteredString(font, heading, left + w / 2, top + 8, 0xFFD27F);
                return;
            }
            slider.setRectangle(w, BTN, left, top);
            slider.render(g, mx, my, pt);
        }

        @Override public List<? extends GuiEventListener> children() { return slider == null ? List.of() : List.of(slider); }
        @Override public List<? extends NarratableEntry> narratables() { return slider == null ? List.of() : List.of(slider); }
    }
}
