package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.item.ItemStack;

import static dev.grach.lri.ShelfGui.*;

final class ItemSidebar {
    private static final int[] EMPTY = {};
    private final Font font;
    private final EditBox search;
    private ItemCatalogue.Snapshot catalogue;
    private ItemSearch.Cursor cursor;
    private int[] results = EMPTY;
    private Box bounds = new Box(0, 0, 0, 0);
    private int columns, rows, gridX, gridY, page, cell = 19;
    private long lastFieldClick;

    private final Runnable onSettings;

    ItemSidebar(Font font, String query, Runnable onSettings) {
        this.font = font;
        this.onSettings = onSettings;
        search = new EditBox(font, 0, 0, 100, 16, text("search"));
        search.setBordered(false);
        search.setTextColor(TEXT);
        search.setMaxLength(120);
        search.setValue(query);
        search.setResponder(value -> {
            page = 0;
            LriClient.rememberQuery(value);
            if (cursor != null) results = cursor.find(value);
        });
        sync();
    }

    /** edge = screen edge x (right edge for RIGHT side, left edge for LEFT side). */
    void layout(int edge, boolean leftSide, int available, int height, boolean force) {
        var config = ShelfConfig.v;
        int nextCell = config.cell;
        int width = config.sidebar || force ? Math.max(0, Math.min(available, config.columns * nextCell + 4)) : 0;
        var next = new Box(leftSide ? edge : edge - width, 7, width, Math.max(0, height - 14));
        if (next.equals(bounds) && nextCell == cell) return;
        bounds = next;
        cell = nextCell;
        columns = width / cell;
        rows = Math.max(0, (bounds.h() - 42) / cell);
        gridX = bounds.x() + (bounds.w() - columns * cell) / 2;
        gridY = bounds.y() + 22;
        search.setRectangle(Math.max(0, width - 12 - 18), 14, bounds.x() + 6, bounds.y() + 4);
        search.setCursorPosition(search.getCursorPosition());
        search.setHint(text(width < 106 ? "search_short" : "search").withColor(MUTED & 0xffffff));
        page = Math.min(page, pages() - 1);
        if (!visible()) blur();
    }

    void sync() {
        var newest = LriClient.ITEMS.snapshot();
        if (newest == catalogue) return;
        catalogue = newest;
        cursor = newest == null ? null : newest.search().cursor();
        results = cursor == null ? EMPTY : cursor.find(search.getValue());
        page = Math.min(page, pages() - 1);
    }

    int left() { return bounds.x(); }
    int right() { return bounds.right(); }
    String query() { return search.getValue(); }
    boolean visible() { return columns >= 3 && rows >= 1; }
    boolean contains(double x, double y) { return visible() && bounds.contains(x, y); }
    boolean focused() { return search.isFocused(); }
    void focus() { if (visible()) search.setFocused(true); }
    void blur() { search.setFocused(false); }
    void setQuery(String value) {
        search.setValue(value);
        search.moveCursorToStart(false);
    }

    private Box field() { return new Box(bounds.x(), bounds.y(), bounds.w() - 19, 18); }
    private Box gear() { return new Box(bounds.right() - 18, bounds.y(), 18, 18); }
    private Box prev() { return new Box(bounds.x(), bounds.bottom() - 16, 17, 16); }
    private Box next() { return new Box(bounds.right() - 17, bounds.bottom() - 16, 17, 16); }

    private int capacity() { return Math.max(1, columns * rows); }
    private int pages() { return Math.max(1, (results.length + capacity() - 1) / capacity()); }

    void draw(GuiGraphicsExtractor g, int mx, int my, float partial) {
        if (!visible()) return;
        sync();
        g.nextStratum();
        field().fill(g, PANEL);
        boolean highlight = ShelfConfig.v.searchHighlight;
        field().outline(g, highlight ? ACCENT : focused() ? 0xff9b9b9b : BORDER);
        search.extractRenderState(g, mx, my, partial);
        button(g, font, gear(), "⚙", mx, my, false);
        if (gear().contains(mx, my)) g.setTooltipForNextFrame(text("settings.title"), mx, my);
        else if (field().contains(mx, my) && !focused()) g.setTooltipForNextFrame(text(highlight ? "highlight_on" : "highlight_hint"), mx, my);
        int start = page * capacity();
        int count = Math.min(results.length - start, capacity());
        for (int i = 0; i < count; i++) {
            var stack = catalogue.entries().get(results[start + i]).stack();
            int x = gridX + i % columns * cell, y = gridY + i / columns * cell;
            if (mx >= x && mx < x + cell && my >= y && my < y + cell) {
                g.fill(x, y, x + cell, y + cell, 0x88525252);
            }
            stack(g, font, stack, x, y, cell, false);
        }
        if (count == 0) {
            label(g, font, text(catalogue == null ? "loading_items" : "no_items").getString(),
                    bounds.x() + 2, gridY + 3, bounds.w() - 4, TEXT);
        }
        if (pages() > 1) {
            button(g, font, prev(), "‹", mx, my, false);
            button(g, font, next(), "›", mx, my, false);
            g.centeredText(font, (page + 1) + " / " + pages(), bounds.x() + bounds.w() / 2, prev().y() + 4, TEXT);
        }
        var hovered = itemAt(mx, my);
        if (!hovered.isEmpty()) g.setTooltipForNextFrame(font, hovered, mx, my);
    }

    ItemStack itemAt(double mx, double my) {
        if (!visible() || catalogue == null || mx < gridX || mx >= gridX + columns * cell
                || my < gridY || my >= gridY + rows * cell) return ItemStack.EMPTY;
        int index = page * capacity() + (int) (my - gridY) / cell * columns + (int) (mx - gridX) / cell;
        return index < results.length ? catalogue.entries().get(results[index]).stack() : ItemStack.EMPTY;
    }

    ItemStack first() {
        sync();
        int index = page * capacity();
        return index < results.length ? catalogue.entries().get(results[index]).stack() : ItemStack.EMPTY;
    }

    void click(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && gear().contains(event.x(), event.y())) {
            blur();
            onSettings.run();
            return;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && field().contains(event.x(), event.y())) {
            long now = System.currentTimeMillis();
            if (now - lastFieldClick < 350) {
                // double click toggles inventory highlighting, like EMI
                ShelfConfig.v.searchHighlight = !ShelfConfig.v.searchHighlight;
                ShelfConfig.save();
                lastFieldClick = 0;
            } else {
                lastFieldClick = now;
            }
            focus();
            search.mouseClicked(event, false);
            return;
        }
        blur();
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || pages() <= 1) return;
        if (prev().contains(event.x(), event.y())) page(-1);
        else if (next().contains(event.x(), event.y())) page(1);
    }

    void page(int delta) {
        page = Math.clamp(page + delta, 0, pages() - 1);
    }

    void key(KeyEvent event) { search.keyPressed(event); }
    void type(CharacterEvent event) { search.charTyped(event); }
    void drag(MouseButtonEvent event, double dx, double dy) { search.mouseDragged(event, dx, dy); }
    void release(MouseButtonEvent event) { search.mouseReleased(event); }
}

