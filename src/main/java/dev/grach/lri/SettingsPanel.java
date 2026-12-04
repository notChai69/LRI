package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static dev.grach.lri.ShelfGui.*;

/** Settings overlay drawn on top of the current screen (a separate Screen would close open containers). */
final class SettingsPanel {
    private static final int ROW = 22, WIDTH = 310, HEADER = 28, FOOTER = 30;

    private sealed interface Row permits Section, Toggle, Slider, Choice {}
    private record Section(String key) implements Row {}
    private record Toggle(String key, Supplier<Boolean> get, Consumer<Boolean> set) implements Row {}
    private record Slider(String key, int min, int max, IntSupplier get, IntConsumer set, IntFunction<String> format) implements Row {}
    private record Choice(String key, Supplier<String> label, Runnable next) implements Row {}

    private final Font font;
    private final List<Row> rows = new ArrayList<>();
    private ShelfGui.Box frame = new ShelfGui.Box(0, 0, 0, 0), body = frame;
    private int scroll, contentHeight;
    private Slider dragging;

    SettingsPanel(Font font) {
        this.font = font;
        var c = ShelfConfig.v;
        rows.add(new Section("settings.list"));
        rows.add(new Toggle("settings.sidebar", () -> ShelfConfig.v.sidebar, b -> ShelfConfig.v.sidebar = b));
        rows.add(new Choice("settings.side", () -> text(ShelfConfig.v.side == ShelfConfig.Side.RIGHT ? "settings.side.right" : "settings.side.left").getString(),
                () -> ShelfConfig.v.side = ShelfConfig.v.side == ShelfConfig.Side.RIGHT ? ShelfConfig.Side.LEFT : ShelfConfig.Side.RIGHT));
        rows.add(new Slider("settings.columns", 3, 24, () -> ShelfConfig.v.columns, i -> ShelfConfig.v.columns = i, String::valueOf));
        rows.add(new Slider("settings.cell", 17, 26, () -> ShelfConfig.v.cell, i -> ShelfConfig.v.cell = i, i -> i + " px"));
        rows.add(new Toggle("settings.remember", () -> ShelfConfig.v.rememberSearch, b -> ShelfConfig.v.rememberSearch = b));
        rows.add(new Toggle("settings.highlight", () -> ShelfConfig.v.searchHighlight, b -> ShelfConfig.v.searchHighlight = b));
        rows.add(new Slider("settings.dim", 20, 95, () -> ShelfConfig.v.highlightDim, i -> ShelfConfig.v.highlightDim = i, i -> i + "%"));
        rows.add(new Section("settings.favorites"));
        rows.add(new Toggle("settings.favorites_panel", () -> ShelfConfig.v.favorites, b -> ShelfConfig.v.favorites = b));
        rows.add(new Slider("settings.favorite_columns", 3, 24, () -> ShelfConfig.v.favoriteColumns, i -> ShelfConfig.v.favoriteColumns = i, String::valueOf));
        rows.add(new Section("settings.recipes"));
        rows.add(new Slider("settings.recipe_width", 180, 420, () -> ShelfConfig.v.recipeWidth, i -> ShelfConfig.v.recipeWidth = i, i -> i + " px"));
        rows.add(new Slider("settings.recipe_height", 120, 480, () -> ShelfConfig.v.recipeHeight, i -> ShelfConfig.v.recipeHeight = i, i -> i + " px"));
        rows.add(new Toggle("settings.dim_background", () -> ShelfConfig.v.dimBackground, b -> ShelfConfig.v.dimBackground = b));
        rows.add(new Toggle("settings.animations", () -> ShelfConfig.v.animations, b -> ShelfConfig.v.animations = b));
        rows.add(new Slider("settings.cycle", 5, 50, () -> ShelfConfig.v.cycleTenths, i -> ShelfConfig.v.cycleTenths = i,
                i -> (i / 10) + "." + (i % 10) + " " + text("settings.seconds").getString()));
        rows.add(new Section("settings.obtain"));
        rows.add(new Toggle("settings.obtain_tab", () -> ShelfConfig.v.obtainTab, b -> ShelfConfig.v.obtainTab = b));
        rows.add(new Toggle("settings.mob_models", () -> ShelfConfig.v.mobModels, b -> ShelfConfig.v.mobModels = b));
        rows.add(new Toggle("settings.mobs_follow", () -> ShelfConfig.v.mobsFollowMouse, b -> ShelfConfig.v.mobsFollowMouse = b));
        rows.add(new Toggle("settings.chances", () -> ShelfConfig.v.showChances, b -> {
            ShelfConfig.v.showChances = b;
            LriClient.OBTAIN.invalidate();
        }));
        rows.add(new Section("settings.look"));
        rows.add(new Slider("settings.opacity", 40, 100, () -> ShelfConfig.v.opacity, i -> {
            ShelfConfig.v.opacity = i;
            ShelfGui.applyOpacity(i);
        }, i -> i + "%"));
    }

    private void layout(int width, int height) {
        int w = Math.min(WIDTH, width - 14);
        contentHeight = rows.size() * ROW;
        int h = Math.min(height - 14, HEADER + contentHeight + FOOTER);
        frame = new ShelfGui.Box((width - w) / 2, (height - h) / 2, w, h);
        body = new ShelfGui.Box(frame.x() + 6, frame.y() + HEADER, frame.w() - 12 - (contentHeight > h - HEADER - FOOTER ? 5 : 0),
                frame.h() - HEADER - FOOTER);
        scroll = Math.clamp(scroll, 0, Math.max(0, contentHeight - body.h()));
    }

    private ShelfGui.Box close() { return new ShelfGui.Box(frame.right() - 23, frame.y() + 5, 17, 17); }
    private ShelfGui.Box resetButton() { return new ShelfGui.Box(frame.x() + 6, frame.bottom() - 24, 90, 18); }
    private ShelfGui.Box doneButton() { return new ShelfGui.Box(frame.right() - 96, frame.bottom() - 24, 90, 18); }
    private ShelfGui.Box rowBox(int i) { return new ShelfGui.Box(body.x(), body.y() - scroll + i * ROW, body.w(), ROW - 2); }
    private ShelfGui.Box control(ShelfGui.Box row) { return new ShelfGui.Box(row.right() - 112, row.y() + 3, 108, row.h() - 6); }

    void draw(GuiGraphicsExtractor g, int width, int height, int mx, int my) {
        layout(width, height);
        g.nextStratum();
        g.fill(0, 0, width, height, 0x88000000);
        frame.fill(g, 0xff1a1a1a);
        frame.outline(g, BORDER);
        g.text(font, text("settings.title"), frame.x() + 9, frame.y() + 10, TEXT, false);
        button(g, font, close(), "×", mx, my, false);
        String tooltip = null;
        g.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        for (int i = 0; i < rows.size(); i++) {
            var row = rowBox(i);
            if (row.bottom() < body.y() || row.y() > body.bottom()) continue;
            var item = rows.get(i);
            if (item instanceof Section section) {
                g.text(font, text(section.key()), row.x() + 2, row.y() + 8, ACCENT, false);
                g.horizontalLine(row.x() + 4 + font.width(text(section.key())), row.right() - 2, row.y() + 11, BORDER);
                continue;
            }
            boolean hover = row.contains(mx, my) && body.contains(mx, my);
            row.fill(g, hover ? 0xff2c2c2c : 0xff222222);
            String key = switch (item) {
                case Toggle t -> t.key();
                case Slider s -> s.key();
                case Choice c -> c.key();
                default -> "";
            };
            label(g, font, text(key).getString(), row.x() + 7, row.y() + 6, row.w() - 125, TEXT);
            if (hover && net.minecraft.locale.Language.getInstance().has("lri." + key + ".hint")) tooltip = key + ".hint";
            var control = control(row);
            switch (item) {
                case Toggle t -> drawToggle(g, control, t.get().get());
                case Slider s -> drawSlider(g, control, s);
                case Choice c -> button(g, font, control, c.label().get(), mx, my, false);
                default -> {}
            }
        }
        g.disableScissor();
        if (contentHeight > body.h()) {
            int thumb = Math.max(14, body.h() * body.h() / contentHeight);
            int top = body.y() + (body.h() - thumb) * scroll / Math.max(1, contentHeight - body.h());
            g.fill(body.right() + 2, body.y(), body.right() + 4, body.bottom(), 0xff202020);
            g.fill(body.right() + 2, top, body.right() + 4, top + thumb, 0xff6a6a6a);
        }
        button(g, font, resetButton(), text("settings.reset").getString(), mx, my, false);
        button(g, font, doneButton(), text("settings.done").getString(), mx, my, true);
        if (tooltip != null) g.setTooltipForNextFrame(text(tooltip), mx, my);
    }

    private void drawToggle(GuiGraphicsExtractor g, ShelfGui.Box control, boolean on) {
        int w = 24, h = 12;
        int x = control.right() - w, y = control.y() + (control.h() - h) / 2;
        g.fill(x, y, x + w, y + h, on ? ACCENT : 0xff3a3a3a);
        int knob = on ? x + w - h + 1 : x + 1;
        g.fill(knob, y + 1, knob + h - 2, y + h - 1, on ? 0xff1a1a1a : 0xffb0b0b0);
    }

    private void drawSlider(GuiGraphicsExtractor g, ShelfGui.Box control, Slider s) {
        String value = s.format().apply(s.get().getAsInt());
        int valueWidth = 42;
        int trackX = control.x(), trackW = control.w() - valueWidth - 4;
        int y = control.y() + control.h() / 2;
        float t = (s.get().getAsInt() - s.min()) / (float) (s.max() - s.min());
        int fill = Math.round(trackW * t);
        g.fill(trackX, y - 1, trackX + trackW, y + 2, 0xff3a3a3a);
        g.fill(trackX, y - 1, trackX + fill, y + 2, ACCENT);
        g.fill(trackX + fill - 2, y - 5, trackX + fill + 2, y + 6, 0xffededed);
        g.text(font, value, control.right() - font.width(value), control.y() + (control.h() - 8) / 2, MUTED, false);
    }

    private void setSlider(Slider s, double mx) {
        var control = control(rowBox(rows.indexOf(s)));
        int trackW = control.w() - 46;
        double t = Math.clamp((mx - control.x()) / trackW, 0, 1);
        s.set().accept((int) Math.round(s.min() + t * (s.max() - s.min())));
    }

    /** @return false when the panel should close. */
    boolean click(MouseButtonEvent event) {
        double x = event.x(), y = event.y();
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
        if (close().contains(x, y) || doneButton().contains(x, y)) {
            ShelfConfig.save();
            return false;
        }
        if (resetButton().contains(x, y)) {
            ShelfConfig.reset();
            return true;
        }
        if (!frame.contains(x, y)) {
            ShelfConfig.save();
            return false;
        }
        if (!body.contains(x, y)) return true;
        for (int i = 0; i < rows.size(); i++) {
            var row = rowBox(i);
            if (!row.contains(x, y)) continue;
            switch (rows.get(i)) {
                case Toggle t -> t.set().accept(!t.get().get());
                case Choice c -> c.next().run();
                case Slider s -> {
                    if (control(row).contains(x, y)) {
                        dragging = s;
                        setSlider(s, x);
                    }
                }
                default -> {}
            }
        }
        return true;
    }

    void drag(MouseButtonEvent event) {
        if (dragging != null) setSlider(dragging, event.x());
    }

    void release() { dragging = null; }

    void scroll(double dy) {
        scroll = Math.clamp(scroll - (int) Math.signum(dy) * ROW, 0, Math.max(0, contentHeight - body.h()));
    }

    /** @return false when the panel should close. */
    boolean key(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            ShelfConfig.save();
            return false;
        }
        return true;
    }
}
