package dev.grach.lri;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

final class ShelfGui {
    static final int TEXT = 0xffededed, MUTED = 0xffb0b0b0;
    static int PANEL = 0xff1a1a1a, CARD = 0xff252525;
    static final int SLOT = 0xff191919;
    static final int ACCENT = 0xffe8c35a;

    static void applyOpacity(int percent) {
        int alpha = Math.round(255 * percent / 100f) << 24;
        PANEL = alpha | 0x1a1a1a;
        CARD = (Math.min(255, Math.round(255 * Math.min(1f, percent / 100f + 0.1f))) << 24) | 0x252525;
    }
    static final int BORDER = 0xff464646, HOVER = 0xff3b3b3b, SELECTED = 0xff505050;

    record Box(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }

        int right() { return x + w; }
        int bottom() { return y + h; }

        void fill(GuiGraphicsExtractor g, int color) {
            g.fill(x, y, right(), bottom(), color);
        }

        void outline(GuiGraphicsExtractor g, int color) {
            g.outline(x, y, w, h, color);
        }
    }

    private ShelfGui() {}

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("lri." + key, args);
    }

    static void label(GuiGraphicsExtractor g, Font font, String label, int x, int y, int width, int color) {
        if (width <= 0) return;
        if (font.width(label) > width) label = font.plainSubstrByWidth(label, Math.max(0, width - 7)) + "…";
        g.text(font, label, x, y, color, false);
    }

    static void button(GuiGraphicsExtractor g, Font font, Box box, String label, int mx, int my, boolean selected) {
        box.fill(g, selected ? SELECTED : box.contains(mx, my) ? HOVER : CARD);
        if (selected) g.horizontalLine(box.x + 2, box.right() - 3, box.bottom() - 2, 0xffbcbcbc);
        if (label.isEmpty()) return;
        int x = box.x + Math.max(3, (box.w - font.width(label)) / 2);
        label(g, font, label, x, box.y + (box.h - 8) / 2, box.right() - x - 2, TEXT);
    }

    static void stack(GuiGraphicsExtractor g, Font font, ItemStack stack, int x, int y, int size, boolean count) {
        if (stack.isEmpty()) return;
        int inset = (size - 16) / 2;
        g.item(stack, x + inset, y + inset);
        if (count && stack.getCount() > 1) g.itemDecorations(font, stack, x + inset, y + inset);
    }

    static double mouseX(Minecraft mc) {
        return mc.mouseHandler.xpos() * mc.getWindow().getGuiScaledWidth() / mc.getWindow().getScreenWidth();
    }

    static double mouseY(Minecraft mc) {
        return mc.mouseHandler.ypos() * mc.getWindow().getGuiScaledHeight() / mc.getWindow().getScreenHeight();
    }
}

