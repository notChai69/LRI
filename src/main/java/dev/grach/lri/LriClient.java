package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import dev.grach.lri.mixin.ContainerScreenAccessor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import static dev.grach.lri.ShelfGui.*;

public final class LriClient implements ClientModInitializer {
    static final ItemCatalogue ITEMS = new ItemCatalogue();
    static final RecipeIndex RECIPES = new RecipeIndex();
    static final ObtainIndex OBTAIN = new ObtainIndex();

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath(Lri.ID, "controls"));
    static final KeyMapping OPEN = new KeyMapping("key.lri.open", InputConstants.KEY_I, CATEGORY);
    static final KeyMapping RECIPE = new KeyMapping("key.lri.recipe", InputConstants.KEY_R, CATEGORY);
    static final KeyMapping USES = new KeyMapping("key.lri.uses", InputConstants.KEY_U, CATEGORY);
    static final KeyMapping FAVORITE = new KeyMapping("key.lri.favorite", InputConstants.KEY_A, CATEGORY);

    private static View containerView;
    private static String lastQuery = "";

    @Override
    public void onInitializeClient() {
        ShelfConfig.load();
        KeyMappingHelper.registerKeyMapping(OPEN);
        KeyMappingHelper.registerKeyMapping(RECIPE);
        KeyMappingHelper.registerKeyMapping(USES);
        KeyMappingHelper.registerKeyMapping(FAVORITE);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            ITEMS.tick(mc);
            RECIPES.tick(mc);
            if (mc.level != null) OBTAIN.preload();
            while (OPEN.consumeClick()) {
                if (mc.level != null && mc.gui.screen() == null) mc.gui.setScreen(new CatalogueScreen());
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> ITEMS.stop());
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> {
            if (client) Minecraft.getInstance().execute(RECIPES::invalidate);
        });
        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> container) register(container);
        });
        if (Boolean.getBoolean("lri.selftest")) ClientTickEvents.END_CLIENT_TICK.register(LriSmokeTest::tick);
    }

    static void rememberQuery(String query) { lastQuery = query; }

    public static boolean showingOn(Screen screen) {
        return containerView != null && containerView.screen == screen && containerView.modal();
    }

    static boolean searchFocusedOn(Screen screen) {
        return containerView != null && containerView.screen == screen && containerView.sidebar.focused();
    }

    static int visibleRecipesOn(Screen screen) {
        if (containerView == null || containerView.screen != screen || containerView.recipe == null) return 0;
        return containerView.recipe.visibleCards();
    }

    static Object stationOn(Screen screen) {
        return containerView == null || containerView.screen != screen || containerView.recipe == null ? null : containerView.recipe.selectedStation();
    }

    static void openOn(Screen screen, net.minecraft.world.item.ItemStack stack, boolean uses) {
        if (containerView != null && containerView.screen == screen) {
            containerView.recipe = null;
            containerView.open(stack, uses);
        }
    }

    static void stationTabClickOn(Screen screen, int position) {
        int[] c = containerView.recipe.tabCenter(position);
        containerView.recipe.click(new net.minecraft.client.input.MouseButtonEvent(c[0], c[1],
                new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0)));
    }

    static void queryOn(Screen screen, String query) {
        if (containerView != null && containerView.screen == screen) containerView.sidebar.setQuery(query);
    }

    static void favoriteOn(Screen screen, net.minecraft.world.item.ItemStack stack, String recipeKey) {
        if (containerView != null && containerView.screen == screen) {
            containerView.openFavorite(new Favorites.Entry(stack, recipeKey), false);
        }
    }

    static boolean favoritesVisibleOn(Screen screen) {
        return containerView != null && containerView.screen == screen && containerView.favorites.visible();
    }

    static void closeOn(Screen screen) {
        if (containerView != null && containerView.screen == screen) containerView.recipe = null;
    }

    static void settingsOn(Screen screen) {
        if (containerView != null && containerView.screen == screen) containerView.settings = new SettingsPanel(screen.getFont());
    }

    static int sourcesOn(Screen screen) {
        return containerView == null || containerView.screen != screen || containerView.recipe == null ? 0 : containerView.recipe.sourceCount();
    }

    static int[] stationTabOn(Screen screen, int position) {
        return containerView.recipe.tabCenter(position);
    }

    private static void register(AbstractContainerScreen<?> screen) {
        if (containerView == null || containerView.screen != screen) containerView = new View(screen);
        View view = containerView;
        ScreenEvents.remove(screen).register(old -> {
            if (containerView == view) containerView = null;
        });
        ScreenEvents.afterExtract(screen).register((ignored, g, mx, my, partial) -> view.draw(g, mx, my, partial));
        ScreenKeyboardEvents.allowKeyPress(screen).register((ignored, event) -> !view.key(event));
        ScreenKeyboardEvents.allowCharType(screen).register((ignored, event) -> !view.type(event));
        ScreenMouseEvents.allowMouseClick(screen).register((ignored, event) -> !view.click(event));
        ScreenMouseEvents.allowMouseRelease(screen).register((ignored, event) -> !view.release(event));
        ScreenMouseEvents.allowMouseDrag(screen).register((ignored, event, dx, dy) -> !view.drag(event, dx, dy));
        ScreenMouseEvents.allowMouseScroll(screen).register((ignored, mx, my, dx, dy) -> !view.scroll(mx, my, dy));
    }

    private static final class View {
        private final Screen screen;
        private final ContainerScreenAccessor container;
        private final ItemSidebar sidebar;
        private final FavoritesPanel favorites;
        private Browser recipe;
        private SettingsPanel settings;
        private boolean drawer;
        private int capturedButtons;

        View(Screen screen) {
            this.screen = screen;
            this.container = screen instanceof AbstractContainerScreen<?> ? (ContainerScreenAccessor) screen : null;
            sidebar = new ItemSidebar(screen.getFont(), ShelfConfig.v.rememberSearch ? lastQuery : "", () -> settings = new SettingsPanel(screen.getFont()));
            favorites = new FavoritesPanel(screen.getFont(), this::openFavorite);
            layout();
        }

        private void layout() {
            boolean left = ShelfConfig.v.side == ShelfConfig.Side.LEFT;
            int available;
            if (container == null || drawer) available = screen.width - 14;
            else if (left) available = container.lri$leftPos() - 6 - 7;
            else available = screen.width - 7 - container.lri$leftPos() - container.lri$imageWidth() - 6;
            sidebar.layout(left ? 7 : screen.width - 7, left, available, screen.height, container == null || drawer);
            // favorites live on the opposite side
            int favAvailable;
            if (drawer) favAvailable = 0;
            else if (container == null) favAvailable = screen.width - 14 - (sidebar.visible() ? sidebar.right() - sidebar.left() + 8 : 0);
            else if (left) favAvailable = screen.width - 7 - container.lri$leftPos() - container.lri$imageWidth() - 6;
            else favAvailable = container.lri$leftPos() - 6 - 7;
            favorites.layout(left ? screen.width - 7 : 7, !left, favAvailable, screen.height);
        }

        /** Recipe window area: the screen minus the item list and the favorites. */
        private int recipeLeft() {
            boolean left = ShelfConfig.v.side == ShelfConfig.Side.LEFT;
            if (left) return sidebar.visible() ? sidebar.right() + 4 : 0;
            return favorites.visible() ? favorites.right() + 4 : 0;
        }

        private int recipeRight() {
            boolean left = ShelfConfig.v.side == ShelfConfig.Side.LEFT;
            if (!left) return sidebar.visible() ? sidebar.left() - 4 : screen.width;
            return favorites.visible() ? favorites.left() - 4 : screen.width;
        }

        void openFavorite(Favorites.Entry entry, boolean uses) {
            open(entry.stack(), uses);
            if (!uses && entry.isRecipe() && recipe != null) recipe.focus(entry.recipeKey());
        }

        /** A key: bookmark whatever item is under the mouse (list, favorites, recipe window, container slot). */
        private boolean favoriteKey(double mx, double my) {
            int index = favorites.indexAt(mx, my);
            if (index >= 0) {
                Favorites.remove(index);
                return true;
            }
            var listed = sidebar.itemAt(mx, my);
            if (!listed.isEmpty()) {
                Favorites.toggleItem(listed);
                return true;
            }
            if (recipe != null) {
                var hot = recipe.hovered(mx, my);
                if (!hot.isEmpty()) Favorites.toggleItem(hot);
                return true;
            }
            if (container != null) {
                var slot = container.lri$hoveredSlot();
                if (slot != null && slot.hasItem()) {
                    Favorites.toggleItem(slot.getItem());
                    return true;
                }
            }
            return false;
        }

        /** EMI-style search highlight: darken container slots whose item doesn't match the query. */
        private void highlight(GuiGraphicsExtractor g) {
            if (!ShelfConfig.v.searchHighlight || !(screen instanceof AbstractContainerScreen<?> containerScreen)) return;
            String query = sidebar.query();
            if (query.isBlank()) return;
            int dim = Math.round(255 * ShelfConfig.v.highlightDim / 100f) << 24 | 0x0c0c0c;
            int left = container.lri$leftPos(), top = container.lri$topPos();
            for (var slot : containerScreen.getMenu().slots) {
                if (!slot.isActive()) continue;
                if (ItemSearch.matches(query, slot.getItem())) continue;
                int x = left + slot.x, y = top + slot.y;
                g.fill(x, y, x + 16, y + 16, dim);
            }
        }

        boolean modal() { return recipe != null || drawer || settings != null; }

        private Box drawerButton() { return new Box(screen.width - 24, 7, 17, 17); }

        void draw(GuiGraphicsExtractor g, int mx, int my, float partial) {
            layout();
            highlight(g);
            if (settings != null) {
                if (recipe != null) recipe.draw(g, recipeLeft(), recipeRight(), screen.width, screen.height, -1, -1);
                else if (sidebar.visible()) sidebar.draw(g, -1, -1, partial);
                if (recipe == null) favorites.draw(g, -1, -1);
                settings.draw(g, screen.width, screen.height, mx, my);
                return;
            }
            if (recipe != null) {
                if (sidebar.visible()) sidebar.draw(g, mx, my, partial);
                recipe.draw(g, recipeLeft(), recipeRight(), screen.width, screen.height, mx, my);
                favorites.draw(g, mx, my);
                return;
            }
            if (sidebar.visible()) {
                sidebar.draw(g, mx, my, partial);
                favorites.draw(g, mx, my);
            } else {
                g.nextStratum();
                var box = drawerButton();
                button(g, screen.getFont(), box, "⌕", mx, my, false);
                if (box.contains(mx, my)) g.setTooltipForNextFrame(text("open"), mx, my);
            }
        }

        private void open(ItemStack stack, boolean uses) {
            sidebar.blur();
            if (recipe != null) {
                recipe.show(stack, uses);
                return;
            }
            recipe = new Browser(screen.getFont(), stack, uses, recipeLeft(), recipeRight(), screen.height);
        }

        private void focusSearch() {
            layout();
            if (!sidebar.visible()) {
                drawer = true;
                layout();
            }
            screen.setFocused(null);
            sidebar.focus();
        }

        boolean key(KeyEvent event) {
            var mc = Minecraft.getInstance();
            if (settings != null) {
                if (!settings.key(event)) settings = null;
                return true;
            }
            if (recipe != null) {
                if (sidebar.focused()) {
                    if (event.key() == InputConstants.KEY_ESCAPE) sidebar.blur();
                    else if (event.key() == InputConstants.KEY_RETURN) {
                        var first = sidebar.first();
                        if (!first.isEmpty()) open(first, false);
                    } else sidebar.key(event);
                    return true;
                }
                if (FAVORITE.matches(event) && favoriteKey(mouseX(mc), mouseY(mc))) return true;
                if (USES.matches(event) || RECIPE.matches(event)) {
                    var listed = sidebar.itemAt(mouseX(mc), mouseY(mc));
                    if (!listed.isEmpty()) {
                        open(listed, USES.matches(event));
                        return true;
                    }
                }
                if (!recipe.key(event, mouseX(mc), mouseY(mc))) recipe = null;
                return true;
            }
            if (event.key() == InputConstants.KEY_ESCAPE && (sidebar.focused() || drawer)) {
                sidebar.blur();
                drawer = false;
                return true;
            }
            boolean uses = USES.matches(event);
            boolean lookup = uses || RECIPE.matches(event);
            if (lookup) {
                var listed = sidebar.itemAt(mouseX(mc), mouseY(mc));
                var favorite = favorites.entryAt(mouseX(mc), mouseY(mc));
                if (listed.isEmpty() && favorite != null) listed = favorite.stack();
                if (!listed.isEmpty()) {
                    open(listed, uses);
                    return true;
                }
            }
            if (sidebar.focused()) {
                if (event.key() == InputConstants.KEY_RETURN) {
                    var first = sidebar.first();
                    if (!first.isEmpty()) open(first, false);
                    else sidebar.blur();
                } else {
                    sidebar.key(event);
                }
                return true;
            }
            if (screen.isInputCaptured() || screen.getFocused() instanceof EditBox box && box.isFocused()) return false;
            if (FAVORITE.matches(event) && favoriteKey(mouseX(mc), mouseY(mc))) return true;
            if (OPEN.matches(event) || event.key() == InputConstants.KEY_F && event.hasControlDown()) {
                focusSearch();
                return true;
            }
            if (lookup && container != null) {
                var slot = container.lri$hoveredSlot();
                if (slot != null && slot.hasItem()) {
                    open(slot.getItem(), uses);
                    return true;
                }
            }
            return drawer;
        }

        boolean type(CharacterEvent event) {
            if (settings != null) return true;
            if (sidebar.focused()) {
                sidebar.type(event);
                return true;
            }
            return drawer || recipe != null;
        }

        boolean click(MouseButtonEvent event) {
            boolean consume = true;
            if (settings != null) {
                if (!settings.click(event)) settings = null;
            } else if (favorites.contains(event.x(), event.y())) {
                screen.setFocused(null);
                sidebar.blur();
                favorites.click(event);
            } else if (sidebar.contains(event.x(), event.y())) {
                screen.setFocused(null);
                var item = sidebar.itemAt(event.x(), event.y());
                if (!item.isEmpty() && event.button() == InputConstants.MOUSE_BUTTON_LEFT) open(item, false);
                else if (!item.isEmpty() && event.button() == InputConstants.MOUSE_BUTTON_RIGHT) open(item, true);
                else sidebar.click(event);
            } else if (recipe != null) {
                sidebar.blur();
                if (!recipe.click(event)) recipe = null;
            } else if (!sidebar.visible() && drawerButton().contains(event.x(), event.y())
                    && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                focusSearch();
            } else if (drawer) {
                drawer = false;
                sidebar.blur();
            } else {
                sidebar.blur();
                consume = false;
            }
            if (consume && event.button() >= 0 && event.button() < Integer.SIZE) capturedButtons |= 1 << event.button();
            return consume;
        }

        boolean release(MouseButtonEvent event) {
            int mask = 1 << event.button();
            boolean captured = (capturedButtons & mask) != 0;
            capturedButtons &= ~mask;
            if (settings != null) settings.release();
            if (captured && favorites.busy()) favorites.release(event);
            if (captured && sidebar.focused()) sidebar.release(event);
            return captured || modal();
        }

        boolean drag(MouseButtonEvent event, double dx, double dy) {
            boolean captured = (capturedButtons & (1 << event.button())) != 0;
            if (settings != null) settings.drag(event);
            if (captured && favorites.busy()) favorites.drag(event);
            if (captured && sidebar.focused()) sidebar.drag(event, dx, dy);
            return captured || modal();
        }

        boolean scroll(double x, double y, double dy) {
            if (settings != null) {
                settings.scroll(dy);
                return true;
            }
            if (sidebar.contains(x, y)) {
                sidebar.page((int) Math.signum(-dy));
                return true;
            }
            if (favorites.contains(x, y)) {
                favorites.page((int) Math.signum(-dy));
                return true;
            }
            if (recipe != null) {
                recipe.scroll(x, y, dy);
                return true;
            }
            return drawer;
        }
    }

    private static final class CatalogueScreen extends Screen {
        private View view;

        CatalogueScreen() { super(text("open")); }

        @Override protected void init() {
            if (view == null) {
                view = new View(this);
                view.focusSearch();
            }
        }

        @Override public boolean isPauseScreen() { return false; }

        @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
            view.draw(g, mx, my, partial);
        }

        @Override public boolean keyPressed(KeyEvent event) {
            return view.key(event) || super.keyPressed(event);
        }

        @Override public boolean charTyped(CharacterEvent event) { return view.type(event); }
        @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) { return view.click(event); }
        @Override public boolean mouseReleased(MouseButtonEvent event) { return view.release(event); }
        @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return view.drag(event, dx, dy); }
        @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) { return view.scroll(mx, my, dy); }
    }
}

