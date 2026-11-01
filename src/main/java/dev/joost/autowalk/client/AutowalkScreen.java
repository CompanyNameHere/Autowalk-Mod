package dev.joost.autowalk.client;

import dev.joost.autowalk.backend.BaritoneLoader;
import dev.joost.autowalk.core.Eta;
import dev.joost.autowalk.core.Homes;
import dev.joost.autowalk.core.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * The Autowalk screen (default key H), in four tabs so nothing is cluttered:
 * <ul>
 *   <li><b>Places</b>: your saved places (double-click to walk there), save where you stand, or walk to typed coordinates.</li>
 *   <li><b>Travel</b>: the basics (fast mode, parkour, eat, boat, bed, armor, fight back, arrival time), and under "More options" the
 *       fine print (when to eat, boat length, food saving, hunting, monsters, shield, what takes control back).</li>
 *   <li><b>Camera</b>: the movie camera and the route line.</li>
 *   <li><b>Advanced</b>: developer mode, and with it the tuning tools (shot readout, debug chat, pathfinder, shot mix, animals, cut buttons).</li>
 * </ul>
 * Every control has an {@code /autowalk ...} command twin and calls the same code; settings are saved as they change.
 */
public final class AutowalkScreen extends Screen {
    private static boolean pending;
    private static int lastTab;

    private final TabManager tabManager = new TabManager(this::addRenderableWidget, this::removeWidget);
    private TabNavigationBar tabBar;
    private final List<PanelTab> tabs = new ArrayList<>();

    private HomeList list;
    private EditBox nameBox, xBox, zBox;
    private Button walk, remove, stop;
    private Component status = CommonComponents.EMPTY;
    private long statusUntil;

    private AutowalkScreen() {
        super(Component.translatable("autowalk.screen.title"));
    }

    /** Opens on the next tick (a command runs while the chat screen is still up). */
    static void requestOpen() {
        pending = true;
    }

    static void tickPending(Minecraft mc) {
        if (pending && (mc.screen == null)) {
            pending = false;
            open();
        }
    }

    static void open() {
        Minecraft.getInstance().setScreen(new AutowalkScreen());
    }

    /** Test seam: show or hide Travel's "More options". */
    public void showTravelMore(boolean on) {
        travelMore = on;
        rebuildWidgets();
        tabBar.selectTab(1, false);
    }

    /** Test seam: switch tab (0 Places, 1 Travel, 2 Camera, 3 Advanced). */
    public void selectTab(int i) {
        tabBar.selectTab(i, false);
    }

    // ---- a tab = some widgets plus how to lay them out in the tab area ----

    private static final class PanelTab implements Tab {
        final Component title;
        final List<AbstractWidget> widgets = new ArrayList<>();
        final Consumer<ScreenRectangle> layout;
        ScreenRectangle area = new ScreenRectangle(0, 0, 0, 0);

        PanelTab(String title, Consumer<ScreenRectangle> layout) {
            this.title = Component.literal(title);
            this.layout = layout;
        }

        @Override public Component getTabTitle() { return title; }
        @Override public void visitChildren(Consumer<AbstractWidget> v) { widgets.forEach(v); }

        @Override
        public void doLayout(ScreenRectangle r) {
            area = r;
            layout.accept(r);
        }
    }

    private static final int ROW = 24, BTN = 20;

    @Override
    protected void init() {
        tabs.clear();
        tabs.add(placesTab());
        tabs.add(travelTab());
        tabs.add(cameraTab());
        tabs.add(advancedTab());
        tabBar = TabNavigationBar.builder(tabManager, width).addTabs(tabs.toArray(Tab[]::new)).build();
        addRenderableWidget(tabBar);

        int fw = Math.min(150, (width - 30) / 2);
        stop = addRenderableWidget(Button.builder(Component.literal("Stop walking"), b -> {
            AutowalkClient.stop();
            flash(Component.literal("Stopped").withStyle(ChatFormatting.GRAY));
        }).bounds(width / 2 - fw - 4, height - 28, fw, BTN).tooltip(Tooltip.create(Component.literal(
                "Stops the current walk. Pressing any movement key does the same."))).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 + 4, height - 28, fw, BTN).build());

        tabBar.selectTab(Math.min(lastTab, tabs.size() - 1), false);
        repositionElements();
        refreshButtons();
    }

    @Override
    protected void repositionElements() {
        if (tabBar == null) return;
        tabBar.setWidth(width);
        tabBar.arrangeElements();
        int top = tabBar.getRectangle().bottom();
        tabManager.setTabArea(new ScreenRectangle(0, top, width, height - 36 - top));
    }

    private static int panelWidth(ScreenRectangle r) {
        return Math.min(r.width() - 20, 320);
    }

    // ---- Places ----

    private PanelTab placesTab() {
        list = new HomeList(minecraft, 300, 60, 0, 26);
        reloadList(null);
        walk = Button.builder(Component.literal("Walk there"), b -> walkToSelected()).size(100, BTN)
                .tooltip(Tooltip.create(Component.literal("Walk to the selected place. Tip: double-click a place to go right away."))).build();
        remove = Button.builder(Component.literal("Delete"), b -> removeSelected()).size(100, BTN).build();
        nameBox = new EditBox(font, 0, 0, 100, BTN, Component.literal("Name"));
        nameBox.setMaxLength(Homes.MAX_NAME);
        nameBox.setHint(Component.literal("Name this spot, e.g. base").withStyle(ChatFormatting.DARK_GRAY));
        Button save = Button.builder(Component.literal("Save this spot"), b -> save()).size(100, BTN)
                .tooltip(Tooltip.create(Component.literal("Remembers where you are standing now under that name."))).build();
        xBox = new EditBox(font, 0, 0, 60, BTN, Component.literal("X"));
        xBox.setHint(Component.literal("X").withStyle(ChatFormatting.DARK_GRAY));
        xBox.setFilter(AutowalkScreen::coordinateLike);
        zBox = new EditBox(font, 0, 0, 60, BTN, Component.literal("Z"));
        zBox.setHint(Component.literal("Z").withStyle(ChatFormatting.DARK_GRAY));
        zBox.setFilter(AutowalkScreen::coordinateLike);
        Button go = Button.builder(Component.literal("Go to X Z"), b -> goToTyped()).size(80, BTN)
                .tooltip(Tooltip.create(Component.literal("Walk to these coordinates (any height). Press F3 in game to see where you are."))).build();

        PanelTab tab = new PanelTab("Places", r -> {
            int panel = panelWidth(r), left = (width - panel) / 2;
            int y3 = r.bottom() - BTN - 4, y2 = y3 - ROW, y1 = y2 - ROW;
            int listTop = r.top() + (r.height() >= 150 ? 16 : 2);
            list.updateSizeAndPosition(panel, Math.max(30, y1 - 4 - listTop), listTop);
            list.setX(left);
            int half = (panel - 4) / 2;
            walk.setRectangle(half, BTN, left, y1);
            remove.setRectangle(half, BTN, left + half + 4, y1);
            nameBox.setRectangle(panel - 104, BTN, left, y2);
            save.setRectangle(100, BTN, left + panel - 100, y2);
            int box = (panel - 84 - 8) / 2;
            xBox.setRectangle(box, BTN, left, y3);
            zBox.setRectangle(box, BTN, left + box + 4, y3);
            go.setRectangle(84, BTN, left + panel - 84, y3);
        });
        tab.widgets.addAll(List.of(list, walk, remove, nameBox, save, xBox, zBox, go));
        return tab;
    }

    private static boolean coordinateLike(String s) {
        return s.matches("[-~]?\\d{0,8}");
    }

    private void reloadList(String select) {
        list.setEntries(HomeBook.homes().all().stream().map(HomeEntry::new).toList());
        if (select != null) {
            for (HomeEntry e : list.children()) if (e.home.name().equalsIgnoreCase(select)) list.setSelected(e);
        }
        refreshButtons();
    }

    private void refreshButtons() {
        if (walk == null) return;
        boolean sel = list.getSelected() != null;
        walk.active = sel;
        remove.active = sel;
        // greyed out with no word why read as broken: say what to do (the subtitle that says it is replaced while a walk runs)
        walk.setMessage(Component.literal(sel ? "Walk there" : list.children().isEmpty() ? "No places saved yet" : "Pick a place above"));
        if (stop != null) stop.active = AutowalkClient.session() != null;
    }

    private void flash(Component c) {
        status = c;
        statusUntil = System.currentTimeMillis() + 4000;
    }

    private void save() {
        String name = nameBox.getValue().trim();
        String err = HomeBook.set(name, null, null, null);
        if (err != null) {
            flash(Component.literal(err).withStyle(ChatFormatting.RED));
        } else {
            flash(Component.literal((HomeBook.lastReplaced ? "Moved " : "Saved ") + name).withStyle(ChatFormatting.GREEN));
            reloadList(name);
            nameBox.setValue("");
        }
    }

    private void walkToSelected() {
        HomeEntry e = list.getSelected();
        if (e == null) return;
        String err = HomeBook.go(e.home.name());
        if (err != null) flash(Component.literal(err).withStyle(ChatFormatting.RED));
        else onClose();
    }

    private void removeSelected() {
        HomeEntry e = list.getSelected();
        if (e == null) return;
        HomeBook.remove(e.home.name());
        flash(Component.literal("Deleted " + e.home.name()).withStyle(ChatFormatting.GRAY));
        reloadList(null);
    }

    private void goToTyped() {
        var p = minecraft.player;
        Integer x = coordinate(xBox.getValue(), p == null ? 0 : p.getBlockX()), z = coordinate(zBox.getValue(), p == null ? 0 : p.getBlockZ());
        if (x == null || z == null) {
            flash(Component.literal("Type both X and Z (a number, or ~ for here)").withStyle(ChatFormatting.RED));
            return;
        }
        AutowalkClient.start(Pos.anyY(x, z), 1);
        onClose();
    }

    /** "120", "-40", "~" (here) or "~50" (50 from here). */
    private static Integer coordinate(String s, int here) {
        s = s.trim();
        try {
            if (s.startsWith("~")) return here + (s.length() == 1 ? 0 : Integer.parseInt(s.substring(1)));
            return s.isEmpty() || s.equals("-") ? null : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---- Travel ----

    private record Choice(int value, String label) {}

    private static final Choice[] EAT_AT = {new Choice(17, "Almost full"), new Choice(14, "3/4 full"), new Choice(10, "Half"), new Choice(6, "Nearly empty")};
    private static final Choice[] BOAT_MIN = {new Choice(30, "30 blocks"), new Choice(50, "50 blocks"), new Choice(80, "80 blocks"), new Choice(120, "120 blocks")};
    private static final Choice[] MOUSE = {new Choice(0, "Never"), new Choice(900, "Big moves"), new Choice(450, "Normal"), new Choice(220, "Small moves")};
    private static final Choice[] SHOT_LEN = {new Choice(10, "Short"), new Choice(15, "Normal"), new Choice(22, "Long"), new Choice(30, "Very long")};

    /** The preset closest to the current value (values set by command need not be one of the presets). */
    private static Choice nearest(Choice[] cs, int v) {
        Choice best = cs[0];
        for (Choice c : cs) if (Math.abs(c.value - v) < Math.abs(best.value - v)) best = c;
        return best;
    }

    private static CycleButton<Choice> choice(Choice[] cs, int current, String label, String tip, Consumer<Integer> set) {
        return CycleButton.<Choice>builder(c -> Component.literal(c.label())).withValues(cs).withInitialValue(nearest(cs, current))
                .withTooltip(c -> Tooltip.create(Component.literal(tip)))
                .create(0, 0, 150, BTN, Component.literal(label), (b, v) -> {
                    set.accept(v.value());
                    AutowalkConfig.save();
                });
    }

    private static CycleButton<Boolean> toggle(boolean current, String label, String tip, Consumer<Boolean> set) {
        return CycleButton.onOffBuilder(current).withTooltip(v -> Tooltip.create(Component.literal(tip)))
                .create(0, 0, 150, BTN, Component.literal(label), (b, v) -> {
                    set.accept(v);
                    AutowalkConfig.save();
                });
    }

    /**
     * Controls in a scrolling list (two columns when there is room, one when narrow), so every GUI scale works. Optional footnote
     * lines are appended as plain text rows.
     */
    private PanelTab gridTab(String title, java.util.function.Supplier<List<Component>> notes, AbstractWidget... cells) {
        return gridTab(title, notes, () -> cells);
    }

    /** As above, with cells that may change (the grid is refilled on every layout: {@link #repositionElements()}). */
    private PanelTab gridTab(String title, java.util.function.Supplier<List<Component>> notes, java.util.function.Supplier<AbstractWidget[]> cells) {
        return gridTab(title, notes, cells, false);
    }

    /** {@code notesAfterFirst}: the footnotes go under the first row, not at the very end (a long list hid them below its bottom edge). */
    private PanelTab gridTab(String title, java.util.function.Supplier<List<Component>> notes, java.util.function.Supplier<AbstractWidget[]> cells, boolean notesAfterFirst) {
        GridList grid = new GridList(minecraft);
        PanelTab tab = new PanelTab(title, r -> {
            int panel = panelWidth(r), left = (width - panel) / 2;
            boolean tall = r.height() >= 150;
            int top = r.top() + (tall ? 18 : 2);
            grid.updateSizeAndPosition(panel, Math.max(30, r.bottom() - top), top);
            grid.setX(left);
            grid.fill(panel >= 300 ? 2 : 1, cells.get(), notes.get(), notesAfterFirst);
        });
        tab.widgets.add(grid);
        return tab;
    }

    /** Cells that always take a whole row (section switches). */
    private final java.util.Set<AbstractWidget> wide = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private final class GridList extends ContainerObjectSelectionList<GridRow> {
        GridList(Minecraft mc) {
            super(mc, 300, 100, 0, ROW);
        }

        @Override
        public int getRowWidth() {
            return width - 14;
        }

        void fill(int cols, AbstractWidget[] cells, List<Component> notes, boolean notesAfterFirst) {
            List<GridRow> rows = new ArrayList<>();
            List<AbstractWidget> row = new ArrayList<>();
            for (AbstractWidget w : cells) {
                if (w == null) continue;
                if (wide.contains(w)) { // a row of its own
                    if (!row.isEmpty()) rows.add(new GridRow(row, null));
                    rows.add(new GridRow(List.of(w), null));
                    row = new ArrayList<>();
                    continue;
                }
                row.add(w);
                if (row.size() == cols) {
                    rows.add(new GridRow(row, null));
                    row = new ArrayList<>();
                }
            }
            if (!row.isEmpty()) rows.add(new GridRow(row, null));
            int at = notesAfterFirst ? Math.min(1, rows.size()) : rows.size();
            for (Component n : notes) rows.add(at++, new GridRow(List.of(), n));
            replaceEntries(rows);
        }
    }

    private final class GridRow extends ContainerObjectSelectionList.Entry<GridRow> {
        private final List<AbstractWidget> ws;
        private final Component text;

        GridRow(List<AbstractWidget> ws, Component text) {
            this.ws = List.copyOf(ws);
            this.text = text;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int w, int h, int mx, int my, boolean hover, float pt) {
            if (text != null) {
                g.drawCenteredString(font, text, left + w / 2, top + 6, 0xA0A0A0);
                return;
            }
            int n = ws.size(), colW = n == 1 ? w : (w - 6 * (n - 1)) / n;
            for (int i = 0; i < n; i++) {
                AbstractWidget c = ws.get(i);
                c.setRectangle(colW, BTN, left + i * (colW + 6), top);
                c.render(g, mx, my, pt);
            }
        }

        @Override public List<? extends GuiEventListener> children() { return ws; }
        @Override public List<? extends NarratableEntry> narratables() { return ws; }
    }

    /** Travel's fine print is shown (remembered while the game runs). */
    private static boolean travelMore;

    private PanelTab travelTab() {
        AbstractWidget[] basic = {
                toggle(AutowalkConfig.fast, "Fast mode", "Sprint-jumps along straight stretches of the way, like a player in a hurry: up and down single steps too, and over ice, where it is fastest. Never in water, over bigger drops, next to lava or cactus, or just before a turn. Uses more food.",
                        v -> AutowalkConfig.fast = v),
                toggle(AutowalkConfig.parkour, "Parkour", "Jumps gaps whenever that is quicker than walking round, like a player in a hurry, but never a jump that would hurt. Turn it on for jumpy terrain or a parkour map; off by default.",
                        v -> AutowalkConfig.parkour = v),
                toggle(AutowalkConfig.autoEat, "Auto-eat", "Eats safe food from your inventory when you get hungry while walking, and puts your hotbar back afterwards. Never eats rotten flesh, spider eyes, raw chicken, pufferfish or golden apples.",
                        v -> {
                            AutowalkConfig.autoEat = v;
                            if (!v) AutoEat.cancel();
                        }),
                toggle(AutowalkConfig.autoBoat, "Auto-boat", "When the way leads across a lake, river or sea, and you carry a boat, it puts the boat in, rows across, and takes the boat along again. Without a boat it swims.",
                        v -> AutowalkConfig.autoBoat = v),
                toggle(AutowalkConfig.autoBed, "Auto-bed", "When night falls during a walk and you carry a bed, it puts the bed down, sleeps until morning, and takes the bed along again. Off by default: sleeping also moves your spawn point to that spot.",
                        v -> AutowalkConfig.autoBed = v),
                toggle(AutowalkConfig.autoArmor, "Auto-armor", "Puts on the best armor from your inventory while walking, since armor is what cuts the damage when something does hit you.",
                        v -> AutowalkConfig.autoArmor = v),
                toggle(AutowalkConfig.fightBack, "Fight back", "When a zombie, spider or similar monster gets within reach, stops, faces it and hits it with the best sword or axe you carry, then walks on. Never fights creepers.",
                        v -> AutowalkConfig.fightBack = v),
                toggle(AutowalkConfig.autoShield, "Auto-shield", "With a shield in your off hand, it raises the shield for the moment an arrow is coming or a creeper is about to blow, facing it, and lowers it again. Walking slows down while the shield is up, so it is never held longer than needed.",
                        v -> AutowalkConfig.autoShield = v)};
        AbstractWidget[] more = {
                choice(EAT_AT, AutowalkConfig.autoEatAt, "Eat when", "How empty the hunger bar may get before eating. Also eats a little earlier when you are hurt, so you heal.",
                        v -> AutowalkConfig.autoEatAt = v),
                choice(BOAT_MIN, AutowalkConfig.autoBoatMin, "Boat for over", "Only get the boat out for water at least this long. Shorter stretches are swum.",
                        v -> AutowalkConfig.autoBoatMin = v),
                toggle(AutowalkConfig.saveFood, "Save food", "Sprinting uses a lot of food, walking uses none. On a long trip with little food it walks, so there is food left to heal with, and only sprints to get away from monsters or once the food is enough for the rest of the way.",
                        v -> AutowalkConfig.saveFood = v),
                toggle(AutowalkConfig.hunt, "Hunt for food", "When the food you carry runs low and no monster is near, it kills a cow, pig, sheep, chicken or rabbit close to the way and picks up the meat. Off by default: it never attacks animals unless you turn this on.",
                        v -> AutowalkConfig.hunt = v),
                toggle(AutowalkConfig.takePaths, "Take paths", "Keeps to roads and paths people built (village streets, planks, cobblestone, bricks) where they lead roughly the right way, like a traveller would. Never a long way round just to stay on a road. Off by default.",
                        v -> AutowalkConfig.takePaths = v),
                toggle(AutowalkConfig.avoidMonsters, "Avoid monsters", "Plans the route around hostile creatures it can see (zombies, skeletons, creepers, spiders).",
                        v -> AutowalkConfig.avoidMonsters = v),
                toggle(AutowalkConfig.keyCancel, "Keys stop walk", "Pressing a movement key (W, A, S, D) or sneak hands control back to you. Off: only the mouse, the Stop button or /autowalk stop end a walk.",
                        v -> AutowalkConfig.keyCancel = v),
                choice(MOUSE, AutowalkConfig.mouseCancelPx, "Mouse stops walk", "Moving the mouse a lot means you want control back. How big a move it takes.",
                        v -> AutowalkConfig.mouseCancelPx = v)};
        Button toggleMore = Button.builder(Component.literal(travelMore ? "Fewer options" : "More options..."), b -> {
            travelMore = !travelMore;
            b.setMessage(Component.literal(travelMore ? "Fewer options" : "More options..."));
            repositionElements();
        }).size(150, BTN).tooltip(Tooltip.create(Component.literal("When to eat, how long water must be for the boat, saving food, hunting, roads, monsters, and what hands control back to you."))).build();
        wide.add(toggleMore);
        return gridTab("Travel", this::travelNotes, () -> {
            var cells = new ArrayList<AbstractWidget>(List.of(basic));
            if (travelMore) cells.addAll(List.of(more));
            cells.add(toggleMore); // last, a row of its own
            return cells.toArray(AbstractWidget[]::new);
        });
    }

    private List<Component> travelNotes() {
        var p = minecraft == null ? null : minecraft.player;
        if (p == null) return List.of();
        int boats = AutoBoat.boatCount(p), food = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).getFoodProperties(p) != null) food += p.getInventory().getItem(i).getCount();
        int beds = AutoBed.bedCount(p);
        return List.of(Component.literal("You carry " + (boats == 0 ? "no boat" : boats == 1 ? "1 boat" : boats + " boats") + ", "
                + (beds == 0 ? "no bed" : beds == 1 ? "1 bed" : beds + " beds") + " and " + (food == 0 ? "no food" : food + " food")));
    }

    private PanelTab cameraTab() {
        // shot length and subjects only mean something while the movie camera is on: greyed out otherwise
        AbstractWidget length = choice(SHOT_LEN, (int) Math.round(AutowalkConfig.shotLength * 10), "Shot length", "How long the camera stays on one shot before cutting. Shots still end early when the walker gets too close or too far away.",
                v -> AutowalkConfig.shotLength = AutowalkConfig.applyLength(v / 10.0));
        AbstractWidget films = CycleButton.<AutowalkConfig.CinematicTarget>builder(v -> Component.literal(v == AutowalkConfig.CinematicTarget.NEARBY ? "Me + animals" : "Just me"))
                .withValues(AutowalkConfig.CinematicTarget.values()).withInitialValue(AutowalkConfig.cinematicTarget)
                .withTooltip(v -> Tooltip.create(Component.literal("What the movie camera films: only you, or now and then a friendly animal nearby too.")))
                .create(0, 0, 150, BTN, Component.literal("Films"), (b, v) -> {
                    AutowalkConfig.cinematicTarget = v;
                    AutowalkConfig.save();
                });
        length.active = films.active = AutowalkConfig.cinematic;
        return gridTab("Camera", List::of,
                toggle(AutowalkConfig.cinematic, "Movie camera", "Films your walk from far-away cameras, like a movie, cutting between shots. Your view comes back when you arrive or press a key. Which shots, and how often, is under Advanced.",
                        v -> {
                            AutowalkConfig.cinematic = v;
                            length.active = films.active = v;
                            if (!v) CinematicCamera.stop();
                            else if (AutowalkClient.session() != null) CinematicCamera.start();
                        }),
                toggle(AutowalkConfig.eta, "Arrival time", "A small readout in the bottom-right corner with the time and distance left. The time is worked out as you go from how fast you are really getting closer, so it starts as a rough guess and gets more accurate the longer the walk goes on. Hills, ice and water can still change it.",
                        v -> AutowalkConfig.eta = v),
                length,
                films,
                toggle(AutowalkConfig.showRoute, "Show route line", "Draws the planned way as a line on the ground and marks the destination with a pillar. Off keeps the view clean. Always hidden while the movie camera films.",
                        v -> AutowalkConfig.showRoute = v));
    }

    private PanelTab advancedTab() {
        AbstractWidget devToggle = toggle(AutowalkConfig.devMode, "Developer mode", "Tools for tuning the mod: a readout of what the movie camera is doing, debug chat, the pathfinder, the shot mix, and buttons to cut to any shot. Off for normal play.",
                v -> {
                    AutowalkConfig.devMode = v;
                    repositionElements();
                });
        wide.add(devToggle);
        AbstractWidget[] devTools = {
                toggle(AutowalkConfig.devOverlay, "Shot readout", "Top-left while the movie camera films: the shot, its share of cuts here, how long it has been on and will last, how it was chosen, camera distance and lens, how much of you is in sight, why the last shot ended, and totals.",
                        v -> AutowalkConfig.devOverlay = v),
                toggle(AutowalkConfig.debug, "Debug chat", "Explains in chat what the walker is thinking: routes, replans, boats, meals, cuts.", v -> AutowalkConfig.debug = v),
                CycleButton.<AutowalkConfig.Backend>builder(v -> Component.literal(switch (v) {
                            case AUTO -> "Automatic";
                            case BARITONE -> "Baritone";
                            case OWN -> "Built-in";
                        })).withValues(AutowalkConfig.Backend.values()).withInitialValue(AutowalkConfig.backend)
                        .withTooltip(v -> Tooltip.create(Component.literal("Who finds the way. Automatic uses Baritone when it is installed (best), otherwise the built-in pathfinder.")))
                        .create(0, 0, 150, BTN, Component.literal("Pathfinder"), (b, v) -> {
                            AutowalkConfig.backend = v;
                            AutowalkConfig.save();
                        }),
                Button.builder(Component.literal("Shot mix..."), b -> minecraft.setScreen(new ShotMixScreen(this))).size(150, BTN)
                        .tooltip(Tooltip.create(Component.literal("Which cinematic shots are used and how often, also per kind of terrain."))).build(),
                Button.builder(Component.literal("Animals to film..."), b -> minecraft.setScreen(new AnimalsScreen(this))).size(150, BTN)
                        .tooltip(Tooltip.create(Component.literal("Choose which animals the cinematic camera may follow. Bats, fish and similar are left out by default."))).build(),
                Button.builder(Component.literal("Cut now"), b -> CinematicCamera.cut(null)).size(150, BTN)
                        .tooltip(Tooltip.create(Component.literal("The movie camera picks a new shot right away (while a walk is being filmed)."))).build(),
                CycleButton.<dev.joost.autowalk.cinematic.ShotType>builder(v -> Component.literal(v.name().toLowerCase()))
                        .withValues(dev.joost.autowalk.cinematic.ShotType.values()).withInitialValue(dev.joost.autowalk.cinematic.ShotType.FIXED_AHEAD)
                        .withTooltip(v -> Tooltip.create(Component.literal("Click to cut to this shot now (it gets 8 tries to find a spot). Same as /autowalk cinematic cut <shot>.")))
                        .create(0, 0, 150, BTN, Component.literal("Cut to"), (b, v) -> CinematicCamera.cut(v)),
                Button.builder(Component.literal("Reset shot counts"), b -> CinematicCamera.resetCounts()).size(150, BTN)
                        .tooltip(Tooltip.create(Component.literal("Starts the readout's totals (cuts per minute, hidden time, shots used) afresh."))).build()};
        return gridTab("Advanced", this::advancedNotes, () -> {
            var cells = new ArrayList<AbstractWidget>();
            cells.add(devToggle);
            if (AutowalkConfig.devMode) cells.addAll(List.of(devTools));
            return cells.toArray(AbstractWidget[]::new);
        }, true);
    }

    private List<Component> advancedNotes() {
        return List.of(Component.literal(BaritoneLoader.available() ? "Baritone is installed" : BaritoneLoader.wrongJar()
                        ? "This Baritone jar can't be used by mods: install " + BaritoneLoader.API_JAR : "Baritone is not installed"),
                Component.literal("Everything here is also a command: type /autowalk"));
    }

    // ---- render ----

    @Override
    public void tick() {
        super.tick();
        refreshButtons();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.blit(Screen.FOOTER_SEPARATOR, 0, height - 36 - 2, 0, 0, width, 2, 32, 2);
        Tab cur = tabManager.getCurrentTab();
        int idx = tabs.indexOf(cur);
        if (idx >= 0) lastTab = idx;
        if (!(cur instanceof PanelTab t)) return;
        int y = t.area.top() + 5;
        if (t.area.height() < 150) {
            // small window / big GUI scale: no headline, only a flash message
            if (System.currentTimeMillis() < statusUntil) g.drawCenteredString(font, status, width / 2, t.area.bottom() - 10, 0xFFFFFF);
        } else if (System.currentTimeMillis() < statusUntil) {
            g.drawCenteredString(font, status, width / 2, y, 0xFFFFFF);
        } else {
            g.drawCenteredString(font, headline(idx), width / 2, y, 0xA0A0A0);
        }
        if (idx == 0 && list.children().isEmpty()) {
            g.drawCenteredString(font, Component.translatable("autowalk.screen.none"), width / 2, list.getY() + list.getHeight() / 2 - 4, 0x808080);
        }
    }

    /** One line at the top of each tab: what is going on, or what the tab is for. */
    private Component headline(int tab) {
        var s = AutowalkClient.session();
        if (tab == 0 && s != null) {
            var eta = AutowalkClient.etaView();
            String where = s.goal().x() + ", " + s.goal().z();
            for (Homes.Home h : HomeBook.homes().all()) if (h.x() == s.goal().x() && h.z() == s.goal().z()) where = h.name();
            String doing = AutowalkClient.boating() ? "Boating" : "Walking";
            return Component.literal(doing + " to " + where + (eta != null && !eta.arrived() ? "  ·  " + eta.distance() + (eta.time().startsWith("-") ? "" : "  ·  ETA " + eta.time()) : ""))
                    .withStyle(ChatFormatting.AQUA);
        }
        return Component.literal(switch (tab) {
            case 0 -> "Pick a place and press Walk there, or save where you stand";
            case 1 -> "What happens on the way";
            case 2 -> "What you see while walking";
            default -> "For the curious";
        });
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (tabBar.keyPressed(key)) return true;
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- list ----

    private final class HomeList extends ObjectSelectionList<HomeEntry> {
        HomeList(Minecraft mc, int w, int h, int y, int itemH) {
            super(mc, w, h, y, itemH);
        }

        void setEntries(java.util.Collection<HomeEntry> es) {
            replaceEntries(es);
        }

        @Override
        public int getRowWidth() {
            return width - 12;
        }

        @Override
        public void setSelected(HomeEntry e) {
            super.setSelected(e);
            refreshButtons();
        }
    }

    private final class HomeEntry extends ObjectSelectionList.Entry<HomeEntry> {
        final Homes.Home home;
        private long lastClick;

        HomeEntry(Homes.Home h) {
            this.home = h;
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int w, int h, int mx, int my, boolean hover, float pt) {
            g.drawString(font, home.name(), left + 4, top + 3, 0xFFFFFF, false);
            g.drawString(font, home.x() + ", " + home.y() + ", " + home.z(), left + 4, top + 14, 0x909090, false);
            int d = HomeBook.distance(home);
            String right = d >= 0 ? Eta.formatDistance(d) + " away" : "in " + HomeBook.shortDim(home.dimension());
            g.drawString(font, right, left + w - 4 - font.width(right), top + 8, d >= 0 ? 0x55FFFF : 0xFFAA00, false);
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            long now = System.currentTimeMillis();
            boolean twice = list.getSelected() == this && now - lastClick < 350;
            lastClick = now;
            list.setSelected(this);
            if (twice) walkToSelected();
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.literal(home.name());
        }
    }
}
