package dev.joost.autowalk.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

/** Which creatures the cinematic camera may film: click an animal to switch between "Film" and "Never". */
public final class AnimalsScreen extends Screen {
    private static final int BTN = 20, ROW = 24;
    private final Screen parent;

    public AnimalsScreen(Screen parent) {
        super(Component.literal("Animals to film"));
        this.parent = parent;
    }

    /** Ids of every non-hostile living creature type, sorted. */
    static Set<String> animalIds() {
        Set<String> ids = new TreeSet<>();
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            MobCategory c = t.getCategory();
            if (c == MobCategory.MONSTER || c == MobCategory.MISC) continue;
            ids.add(BuiltInRegistries.ENTITY_TYPE.getKey(t).toString());
        }
        return ids;
    }

    @Override
    protected void init() {
        int panel = Math.min(width - 20, 320), left = (width - panel) / 2;
        List<Row> rows = new ArrayList<>();
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            MobCategory c = t.getCategory();
            if (c == MobCategory.MONSTER || c == MobCategory.MISC) continue;
            rows.add(new Row(t, panel - 14));
        }
        rows.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        AnimalList list = new AnimalList(minecraft, panel, height - 36 - 34, 30);
        list.setX(left);
        list.setRows(rows);
        addRenderableWidget(list);
        int fw = Math.min(150, (width - 30) / 2);
        addRenderableWidget(Button.builder(Component.literal("Reset to default"), b -> {
            AutowalkConfig.resetIgnoredMobs();
            AutowalkConfig.save();
            rows.forEach(Row::refresh);
        }).bounds(width / 2 - fw - 4, height - 28, fw, BTN).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 + 4, height - 28, fw, BTN).build());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("Click an animal to switch Film / Never"), width / 2, 19, 0xA0A0A0);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private static final class AnimalList extends ContainerObjectSelectionList<Row> {
        AnimalList(Minecraft mc, int w, int h, int y) {
            super(mc, w, h, y, ROW);
        }

        @Override
        public int getRowWidth() {
            return width - 14;
        }

        void setRows(List<Row> rows) {
            replaceEntries(rows);
        }
    }

    private static final class Row extends ContainerObjectSelectionList.Entry<Row> {
        final String name, id;
        final Button button;

        Row(EntityType<?> t, int w) {
            this.name = t.getDescription().getString();
            this.id = BuiltInRegistries.ENTITY_TYPE.getKey(t).toString();
            this.button = Button.builder(Component.empty(), b -> {
                if (!AutowalkConfig.ignoredMobs.remove(id)) AutowalkConfig.ignoredMobs.add(id);
                AutowalkConfig.save();
                refresh();
            }).size(w, BTN).build();
            refresh();
        }

        void refresh() {
            button.setMessage(Component.literal(name + ": " + (AutowalkConfig.ignoredMobs.contains(id) ? "Never" : "Film")));
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int w, int h, int mx, int my, boolean hover, float pt) {
            button.setRectangle(w, BTN, left, top);
            button.render(g, mx, my, pt);
        }

        @Override public List<? extends GuiEventListener> children() { return List.of(button); }
        @Override public List<? extends NarratableEntry> narratables() { return List.of(button); }
    }
}
