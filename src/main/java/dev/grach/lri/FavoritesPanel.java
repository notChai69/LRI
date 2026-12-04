package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.function.BiConsumer;

import static dev.grach.lri.ShelfGui.*;

/**
 * The bookmark list on the side opposite to the item list (JEI's left panel). Items and pinned recipes;
 * click opens, right click shows uses, drag reorders, Shift+click / middle click / A removes.
 */
final class FavoritesPanel {
    private static final int HEADER = 20;
    private final Font font;
    private final BiConsumer<Favorites.Entry, Boolean> onOpen;
    private Box bounds = new Box(0, 0, 0, 0);
    private int columns, rows, gridX, gridY, page, cell = 19;
    private int pressed = -1, dropAt = -1;
    private double pressX, pressY;
    private boolean dragging;

    FavoritesPanel(Font font, BiConsumer<Favorites.Entry, Boolean> onOpen) {
        this.font = font;
        this.onOpen = onOpen;
    }

    void layout(int edge, boolean leftSide, int available, int height) {
        var config = ShelfConfig.v;
        cell = config.cell;
        int width = config.favorites ? Math.max(0, Math.min(available, config.favoriteColumns * cell + 4)) : 0;
        bounds = new Box(leftSide ? edge : edge - width, 7, width, Math.max(0, height - 14));
        columns = width / cell;
        rows = Math.max(0, (bounds.h() - HEADER - 20) / cell);
        gridX = bounds.x() + (bounds.w() - columns * cell) / 2;
        gridY = bounds.y() + HEADER + 2;
        page = Math.clamp(page, 0, pages() - 1);
    }

    boolean visible() { return ShelfConfig.v.favorites && columns >= 3 && rows >= 1; }
    boolean contains(double x, double y) { return visible() && bounds.contains(x, y); }
    int left() { return bounds.x(); }
    int right() { return bounds.right(); }
    boolean busy() { return pressed >= 0; }

    private int capacity() { return Math.max(1, columns * rows); }
    private int pages() { return Math.max(1, (Favorites.entries().size() + capacity() - 1) / capacity()); }
    private Box prev() { return new Box(bounds.x(), bounds.bottom() - 16, 17, 16); }
    private Box next() { return new Box(bounds.right() - 17, bounds.bottom() - 16, 17, 16); }

    int indexAt(double mx, double my) {
        if (!visible() || mx < gridX || mx >= gridX + columns * cell || my < gridY || my >= gridY + rows * cell) return -1;
        int index = page * capacity() + (int) (my - gridY) / cell * columns + (int) (mx - gridX) / cell;
        return index < Favorites.entries().size() ? index : -1;
    }

    Favorites.Entry entryAt(double mx, double my) {
        int index = indexAt(mx, my);
        return index < 0 ? null : Favorites.entries().get(index);
    }

    void draw(GuiGraphicsExtractor g, int mx, int my) {
        if (!visible()) return;
        var list = Favorites.entries();
        page = Math.clamp(page, 0, pages() - 1);
        g.nextStratum();
        var header = new Box(bounds.x(), bounds.y(), bounds.w(), 18);
        header.fill(g, PANEL);
        header.outline(g, BORDER);
        String title = "★ " + text("favorites").getString() + (list.isEmpty() ? "" : " · " + list.size());
        label(g, font, title, header.x() + 6, header.y() + 5, header.w() - 10, ACCENT);
        if (list.isEmpty()) {
            int y = gridY + 3;
            for (var line : font.split(text("favorites.empty"), Math.max(20, bounds.w() - 8))) {
                g.text(font, line, bounds.x() + 4, y, MUTED, false);
                y += 10;
            }
            return;
        }
        int start = page * capacity();
        int count = Math.min(list.size() - start, capacity());
        Favorites.Entry hovered = null;
        int hoveredX = 0, hoveredY = 0;
        for (int i = 0; i < count; i++) {
            int index = start + i;
            var entry = list.get(index);
            int x = gridX + i % columns * cell, y = gridY + i / columns * cell;
            boolean over = mx >= x && mx < x + cell && my >= y && my < y + cell;
            if (dragging && index == pressed) {
                g.fill(x, y, x + cell, y + cell, 0x55000000);
                continue;
            }
            if (over) g.fill(x, y, x + cell, y + cell, 0x88525252);
            if (dragging && index == dropAt) g.outline(x, y, cell, cell, ACCENT);
            stack(g, font, entry.stack(), x, y, cell, false);
            if (entry.isRecipe()) {
                // pinned recipe marker: small gold corner
                g.fill(x + 1, y + 1, x + 5, y + 2, ACCENT);
                g.fill(x + 1, y + 2, x + 2, y + 5, ACCENT);
            }
            if (over && !dragging) {
                hovered = entry;
                hoveredX = x;
                hoveredY = y;
            }
        }
        if (pages() > 1) {
            button(g, font, prev(), "‹", mx, my, false);
            button(g, font, next(), "›", mx, my, false);
            g.centeredText(font, (page + 1) + " / " + pages(), bounds.x() + bounds.w() / 2, prev().y() + 4, TEXT);
        }
        if (dragging && pressed >= 0 && pressed < list.size()) {
            g.nextStratum();
            stack(g, font, list.get(pressed).stack(), mx - cell / 2, my - cell / 2, cell, false);
        } else if (hovered != null) {
            var recipe = hovered.recipe();
            if (recipe != null) {
                boolean leftSide = bounds.x() < g.guiWidth() / 2;
                Browser.preview(g, font, recipe, hovered.stack(), leftSide ? bounds.right() + 4 : bounds.x() - 4, hoveredY, leftSide);
            } else {
                g.setTooltipForNextFrame(font, hovered.stack(), mx, my);
            }
        }
    }

    void click(MouseButtonEvent event) {
        double x = event.x(), y = event.y();
        int button = event.button();
        if (button == InputConstants.MOUSE_BUTTON_LEFT && pages() > 1) {
            if (prev().contains(x, y)) { page(-1); return; }
            if (next().contains(x, y)) { page(1); return; }
        }
        int index = indexAt(x, y);
        if (index < 0) return;
        if (button == InputConstants.MOUSE_BUTTON_MIDDLE || button == InputConstants.MOUSE_BUTTON_LEFT && event.hasShiftDown()) {
            Favorites.remove(index);
        } else if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            onOpen.accept(Favorites.entries().get(index), true);
        } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            pressed = index;
            pressX = x;
            pressY = y;
            dragging = false;
            dropAt = index;
        }
    }

    void drag(MouseButtonEvent event) {
        if (pressed < 0) return;
        if (!dragging && Math.abs(event.x() - pressX) + Math.abs(event.y() - pressY) > 4) dragging = true;
        if (dragging) {
            int over = indexAt(event.x(), event.y());
            if (over >= 0) dropAt = over;
        }
    }

    void release(MouseButtonEvent event) {
        if (pressed < 0) return;
        int from = pressed;
        pressed = -1;
        if (dragging) {
            dragging = false;
            Favorites.move(from, dropAt);
        } else if (from < Favorites.entries().size()) {
            onOpen.accept(Favorites.entries().get(from), false);
        }
    }

    void page(int delta) { page = Math.clamp(page + delta, 0, pages() - 1); }
}
