package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.item.Items;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

import static dev.grach.lri.ShelfGui.*;

final class Browser {
    private static final int CARD_GAP = 4, SLOT_SIZE = 18, BIG_SLOT = 26;
    private static final int TAB_W = 26;
    private static final int ARROW_BG = 0xff6a6a6a;
    private static final String[] FLAME_MASK = {
            "......#.......", ".....##.......", ".....###......", "....####...#..", "...#####..##..",
            "...######.##..", "..##########..", "..###########.", ".############.", ".############.",
            ".############.", "..##########..", "...########...", "....######...."};
    private static final List<ItemStack> FUELS = List.of(Items.COAL.getDefaultInstance(), Items.CHARCOAL.getDefaultInstance(),
            Items.COAL_BLOCK.getDefaultInstance(), Items.LAVA_BUCKET.getDefaultInstance(), Items.BLAZE_ROD.getDefaultInstance());

    private record Category(Object key, ItemStack icon, List<RecipeIndex.Recipe> recipes) {}
    private record Selection(ItemStack stack, boolean uses, Object category, int scroll) {}
    private record Display(RecipeIndex.Recipe recipe, ItemStack[] preferred, ItemStack result, String cookTime) {}

    private final Font font;
    private final ArrayDeque<Selection> history = new ArrayDeque<>();
    private ItemStack target;
    private boolean uses;
    private Object selected;
    private int cardHeight = 62;
    private List<RecipeIndex.Recipe> recipes;
    private List<Category> categories = List.of();
    private List<RecipeIndex.Recipe> filtered = List.of();
    private List<Display> cards = List.of();
    private int scroll, contentHeight, tabOffset, tabsPerPage;
    private Box body = new Box(0, 0, 0, 0);
    private int screenWidth, screenHeight;
    private List<RecipeIndex.Recipe> cardsFor;
    private Box frame = new Box(0, 0, 0, 0);
    private Box hotBox = frame;
    private ItemStack hotStack = ItemStack.EMPTY;
    private static final Object OBTAIN_TAB = new Object();
    private List<ObtainIndex.Source> sources = List.of();
    private ItemStack sourcesFor = ItemStack.EMPTY;

    private int areaLeft, fullWidth;

    /** Per-frame clickable bits of visible cards: favorite star and the "+" transfer button. */
    private record Controls(Box star, Box plus, Display card, ItemStack favorite) {}
    private final List<Controls> controls = new ArrayList<>();
    private Controls plusHover;
    private RecipeTransfer.Check plusCheck;
    private String focusKey;
    private String flashKey;
    private long flashUntil;

    /** Bare instance used only to draw recipe previews for the favorites panel. */
    private Browser(Font font) {
        this.font = font;
        target = ItemStack.EMPTY;
        recipes = List.of();
    }

    private static Browser previewer;

    /** Floating recipe card next to a favorite; x is the anchor edge (left edge when toRight, right edge otherwise). */
    static void preview(GuiGraphicsExtractor g, Font font, RecipeIndex.Recipe recipe, ItemStack result, int x, int y, boolean toRight) {
        if (previewer == null || previewer.font != font) previewer = new Browser(font);
        var p = previewer;
        var layout = layoutOf(recipe);
        int w = Math.max(layout.w() + 16, font.width(result.getHoverName()) + 34), h = layout.h() + 10 + 20;
        int left = toRight ? x : x - w;
        left = Math.clamp(left, 2, Math.max(2, g.guiWidth() - w - 2));
        int top = Math.clamp(y - 4, 2, Math.max(2, g.guiHeight() - h - 2));
        var box = new Box(left, top, w, h);
        g.nextStratum();
        box.fill(g, 0xf0101010);
        box.outline(g, ACCENT);
        stack(g, font, result, left + 4, top + 2, 17, false);
        label(g, font, result.getHoverName().getString(), left + 24, top + 7, w - 28, TEXT);
        p.target = result;
        p.uses = false;
        p.body = new Box(left + 4, top + 20, w - 8, layout.h() + 6);
        p.controls.clear();
        p.plusHover = null;
        String time = recipe.kind() == RecipeIndex.Kind.COOKING ? BigDecimal.valueOf(recipe.ticks())
                .divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString() : "";
        var card = new Display(recipe, new ItemStack[recipe.ingredients().size()], p.matching(recipe.result()), time);
        java.util.Arrays.fill(card.preferred(), ItemStack.EMPTY);
        int cycle = (int) (System.nanoTime() / (ShelfConfig.v.cycleTenths * 100_000_000L));
        p.drawCard(g, card, p.body, -1, -1, cycle, false);
    }

    /** Scroll to (and briefly outline) one exact recipe, e.g. when opened from favorites. */
    void focus(String recipeKey) {
        focusKey = recipeKey;
    }

    private void applyFocus() {
        if (focusKey == null || recipes == null || recipes.isEmpty()) return;
        String key = focusKey;
        focusKey = null;
        for (var category : categories) {
            for (int i = 0; i < category.recipes().size(); i++) {
                if (!key.equals(Favorites.key(category.recipes().get(i)))) continue;
                station(category.key());
                scroll = Math.clamp(i * (cardHeight + CARD_GAP), 0, maxScroll());
                flashKey = key;
                flashUntil = System.currentTimeMillis() + 1600;
                int position = categories.indexOf(category);
                if (position >= tabOffset + tabsPerPage) tabOffset = Math.max(0, position - tabsPerPage + 1);
                return;
            }
        }
    }

    Browser(Font font, ItemStack stack, boolean uses, int left, int right, int height) {
        this.font = font;
        target = stack.copy();
        this.uses = uses;
        areaLeft = left;
        fullWidth = right;
        sync(right - left, height);
    }

    private void sync(int width, int height) {
        var current = LriClient.RECIPES.forItem(target, uses);
        if (recipes != current) {
            recipes = current;
            buildCategories();
        }
        if (!uses && ShelfConfig.v.obtainTab && !craftable(recipes) && LriClient.RECIPES.ready()) {
            if (sourcesFor != target || sources.isEmpty()) {
                var found = LriClient.OBTAIN.forItem(target);
                sourcesFor = target;
                if (!found.equals(sources)) {
                    if (sources.isEmpty()) selected = null;
                    sources = found;
                    buildCategories();
                }
            }
        } else if (!sources.isEmpty()) {
            sources = List.of();
            buildCategories();
        }
        screenWidth = width;
        screenHeight = height;
        layout();
    }

    /** Repair-only recipes (two damaged copies → one) don't make an item craftable. */
    private boolean craftable(List<RecipeIndex.Recipe> list) {
        for (var recipe : list) {
            boolean repair = recipe.kind() == RecipeIndex.Kind.SHAPELESS && recipe.ingredients().size() == 2
                    && recipe.ingredients().stream().allMatch(slot -> slot.stream().anyMatch(stack -> ItemStack.isSameItem(stack, target)));
            if (!repair) return true;
        }
        return false;
    }

    private boolean showingSources() { return selected == OBTAIN_TAB && !sources.isEmpty(); }

    private void buildCategories() {
        var grouped = new LinkedHashMap<Object, Category>();
        if (!sources.isEmpty()) grouped.put(OBTAIN_TAB, new Category(OBTAIN_TAB, Items.KNOWLEDGE_BOOK.getDefaultInstance(), List.of()));
        for (var recipe : recipes) {
            var station = recipe.station().isEmpty() ? ItemStack.EMPTY : recipe.station().getFirst();
            Object key = station.isEmpty() ? recipe.kind() : station.getItem();
            grouped.computeIfAbsent(key, ignored -> new Category(key, station, new ArrayList<>())).recipes().add(recipe);
        }
        var sorted = new ArrayList<>(grouped.values());
        sorted.sort(Comparator.comparingInt(Browser::stationOrder));
        categories = List.copyOf(sorted);
        changeFilter();
    }

    private static int stationOrder(Category category) {
        if (category.key() == OBTAIN_TAB) return -1;
        var kind = category.recipes().getFirst().kind();
        if (category.key() == Items.CRAFTING_TABLE) return 0;
        return switch (kind) {
            case SHAPED, SHAPELESS -> 1;
            case COOKING -> category.key() == Items.FURNACE ? 2 : 3;
            case SMITHING -> 4;
            case STONECUTTING -> 5;
            case BREWING -> 6;
        };
    }

    private void changeFilter() {
        filtered = List.of();
        Category current = null;
        for (var category : categories) {
            if (category.key() == selected) current = category;
        }
        if (current == null && !categories.isEmpty()) current = categories.getFirst();
        if (current != null) {
            selected = current.key();
            filtered = current.recipes();
            if (!filtered.isEmpty()) cardHeight = layoutOf(current.recipes().getFirst()).h() + 10;
        }
        cardsFor = null;
        scroll = 0;
        hotStack = ItemStack.EMPTY;
    }

    private static final int SCROLL_STEP = 22;

    private void layout() {
        boolean sourcesMode = showingSources();
        int width = Math.min(Math.max(ShelfConfig.v.recipeWidth + (sourcesMode ? 30 : 0), tabsWidth()), screenWidth - 14);
        int innerWidth = width - 12;
        if (sourcesMode) {
            contentHeight = -CARD_GAP;
            for (var source : sources) contentHeight += sourceHeight(source, innerWidth) + CARD_GAP;
        } else if (!filtered.isEmpty()) {
            contentHeight = filtered.size() * (cardHeight + CARD_GAP) - CARD_GAP;
        } else {
            contentHeight = 40;
        }
        int maxBody = Math.max(40, Math.min(ShelfConfig.v.recipeHeight, screenHeight - 16) - 53);
        int height = 53 + Math.min(contentHeight, maxBody);
        int x = areaLeft + (screenWidth - width) / 2;
        int y = Math.max(3, (screenHeight - height) / 2);
        if (frame.x() != x || frame.y() != y || frame.w() != width || frame.h() != height) frame = new Box(x, y, width, height);
        boolean bar = contentHeight > maxBody;
        body = new Box(frame.x() + 6, frame.y() + 47, frame.w() - 12 - (bar ? 5 : 0), frame.h() - 53);
        if (restoreScroll >= 0 && recipes != null) {
            scroll = restoreScroll;
            restoreScroll = -1;
        }
        scroll = Math.clamp(scroll, 0, maxScroll());
        tabsPerPage = Math.max(1, (frame.w() - 54) / TAB_W);
        if (categories.size() <= (frame.w() - 12) / TAB_W) tabsPerPage = categories.size();
        tabOffset = Math.min(tabOffset, Math.max(0, categories.size() - tabsPerPage));
    }

    private int maxScroll() { return Math.max(0, contentHeight - body.h()); }

    private int tabsWidth() { return Math.min(categories.size(), 8) * TAB_W + 12; }

    private Box closeButton() { return new Box(frame.right() - 23, frame.y() + 5, 17, 17); }
    private Box itemStarButton() { return new Box(frame.right() - 42, frame.y() + 5, 17, 17); }
    private Box backButton() { return new Box(frame.x() + 6, frame.y() + 5, 17, 17); }
    private Box tab(int position) { return new Box(frame.x() + 6 + position * TAB_W, frame.y() + 26, TAB_W - 2, 19); }
    private Box tabBack() { return new Box(frame.right() - 41, frame.y() + 26, 16, 19); }
    private Box tabNext() { return new Box(frame.right() - 23, frame.y() + 26, 16, 19); }

    // ---- "how to get" list ----

    private List<net.minecraft.util.FormattedCharSequence> wrap(Component text, int width) {
        return font.split(text, Math.max(20, width));
    }

    private int sourceHeight(ObtainIndex.Source source, int width) {
        if (source.kind() == ObtainIndex.Kind.NOTE) return 10 + 10 * wrap(source.name(), width - 16).size();
        int textWidth = width - (source.entity() != null ? 54 : 34);
        int lines = 1 + (source.detail() == null ? 0 : Math.min(4, wrap(source.detail(), textWidth).size()));
        return Math.max(source.entity() != null ? 44 : 26, 8 + lines * 10);
    }

    private void drawSources(GuiGraphicsExtractor g, int mx, int my) {
        int y = body.y() - scroll;
        int width = body.w();
        for (var source : sources) {
            int h = sourceHeight(source, width);
            if (y + h >= body.y() && y <= body.bottom()) {
                var box = new Box(body.x(), y, width, h);
                box.fill(g, CARD);
                if (source.kind() == ObtainIndex.Kind.NOTE) {
                    int line = 0;
                    for (var text : wrap(source.name(), width - 16)) {
                        g.text(font, text, box.x() + 8, box.y() + 5 + line++ * 10, TEXT, false);
                    }
                } else {
                    int textX = box.x() + 28;
                    if (source.entity() != null) {
                        drawMob(g, source, new Box(box.x() + 2, box.y() + 2, 40, h - 4), mx, my);
                        textX = box.x() + 48;
                    } else if (!source.icon().isEmpty()) {
                        drawSlot(g, source.icon(), box.x() + 4, box.y() + (h - SLOT_SIZE) / 2, SLOT_SIZE, mx, my, false);
                    }
                    int textWidth = box.right() - textX - 6;
                    var lines = source.detail() == null ? List.<net.minecraft.util.FormattedCharSequence>of() : wrap(source.detail(), textWidth);
                    int count = 1 + Math.min(4, lines.size());
                    int textY = box.y() + (h - count * 10) / 2 + 1;
                    label(g, font, source.name().getString(), textX, textY, textWidth, TEXT);
                    for (int i = 0; i < Math.min(4, lines.size()); i++) {
                        g.text(font, lines.get(i), textX, textY + 10 + i * 10, MUTED, false);
                    }
                }
            }
            y += h + CARD_GAP;
        }
    }

    private final java.util.Map<net.minecraft.world.entity.EntityType<?>, net.minecraft.world.entity.LivingEntity> mobs = new java.util.HashMap<>();

    private void drawMob(GuiGraphicsExtractor g, ObtainIndex.Source source, Box box, int mx, int my) {
        g.fill(box.x(), box.y(), box.right(), box.bottom(), SLOT);
        // the 3D preview isn't clipped by scissor, so only draw it when fully inside the list
        if (box.y() < body.y() || box.bottom() > body.bottom()) return;
        var type = source.entity();
        if (!ShelfConfig.v.mobModels) {
            var egg = net.minecraft.world.item.SpawnEggItem.byId(type).map(h -> h.value().getDefaultInstance()).orElse(ItemStack.EMPTY);
            stack(g, font, egg, box.x() + (box.w() - 16) / 2, box.y() + (box.h() - 16) / 2, 16, false);
            if (box.contains(mx, my) && body.contains(mx, my)) g.setTooltipForNextFrame(type.getDescription(), mx, my);
            return;
        }
        var mob = mobs.computeIfAbsent(type, t -> {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            if (level == null) return null;
            try {
                if (!(t.create(level, new net.minecraft.world.entity.EntitySpawnRequest(net.minecraft.world.entity.EntitySpawnReason.LOAD, true))
                        instanceof net.minecraft.world.entity.LivingEntity living)) return null;
                living.setId(-100_000 - mobs.size());
                return living;
            } catch (RuntimeException error) {
                Lri.LOG.warn("Could not create {} for preview", t, error);
                return null;
            }
        });
        if (mob != null) {
            float size = Math.max(mob.getBbHeight(), mob.getBbWidth());
            if (net.minecraft.world.entity.EntityType.getKey(type).getPath().endsWith("ghast")) size *= 1.8f;
            int scale = Math.clamp(Math.round((box.h() - 6) / Math.max(0.5f, size)), 3, 30);
            try {
                net.minecraft.client.gui.screens.inventory.InventoryScreen.extractEntityInInventoryFollowsMouse(g,
                        box.x(), box.y(), box.right(), box.bottom(), scale, 0.0625f,
                        ShelfConfig.v.mobsFollowMouse ? mx : box.x() + box.w() / 2 + 30, ShelfConfig.v.mobsFollowMouse ? my : box.y() + 4, mob);
            } catch (RuntimeException error) {
                Lri.LOG.warn("Could not render {} preview", type, error);
                mobs.put(type, null);
            }
        } else {
            var egg = net.minecraft.world.item.SpawnEggItem.byId(type).map(h -> h.value().getDefaultInstance()).orElse(ItemStack.EMPTY);
            stack(g, font, egg, box.x() + (box.w() - 16) / 2, box.y() + (box.h() - 16) / 2, 16, false);
        }
        if (box.contains(mx, my) && body.contains(mx, my)) g.setTooltipForNextFrame(type.getDescription(), mx, my);
    }

    void draw(GuiGraphicsExtractor g, int left, int right, int fullWidth, int height, int mx, int my) {
        areaLeft = left;
        sync(right - left, height);
        applyFocus();
        hotStack = ItemStack.EMPTY;
        controls.clear();
        plusHover = null;
        plusCheck = null;
        g.nextStratum();
        if (ShelfConfig.v.dimBackground) g.fill(0, 0, fullWidth, height, 0x66000000);
        frame.fill(g, PANEL);
        frame.outline(g, BORDER);
        drawHeader(g, mx, my);
        if (!showingSources() && filtered.isEmpty()) {
            cards = List.of();
            String empty = !LriClient.RECIPES.ready() ? "loading_recipes" : uses ? "no_uses" : "no_recipes";
            label(g, font, text(empty).getString(), frame.x() + 12, frame.y() + 52, frame.w() - 24, MUTED);
            if (LriClient.RECIPES.partial()) {
                label(g, font, text("server_recipes").getString(), frame.x() + 12, frame.y() + 68, frame.w() - 24, MUTED);
            }
            return;
        }
        g.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        if (showingSources()) {
            cards = List.of();
            drawSources(g, mx, my);
        } else {
            prepareCards();
            int cycle = (int) (System.nanoTime() / (ShelfConfig.v.cycleTenths * 100_000_000L));
            for (int i = 0; i < cards.size(); i++) {
                int y = body.y() - scroll + i * (cardHeight + CARD_GAP);
                if (y + cardHeight < body.y() || y > body.bottom()) continue;
                drawCard(g, cards.get(i), new Box(body.x(), y, body.w(), cardHeight), mx, my, cycle, true);
            }
        }
        g.disableScissor();
        if (maxScroll() > 0) {
            int track = body.h();
            int thumb = Math.max(14, track * body.h() / Math.max(1, contentHeight));
            int top = body.y() + (track - thumb) * scroll / maxScroll();
            g.fill(body.right() + 2, body.y(), body.right() + 4, body.bottom(), 0xff202020);
            g.fill(body.right() + 2, top, body.right() + 4, top + thumb, 0xff6a6a6a);
        }
        if (plusHover != null) plusTooltip(g, mx, my);
        else if (!hotStack.isEmpty()) g.setTooltipForNextFrame(font, hotStack, mx, my);
        else for (var c : controls) {
            if (c.star().contains(mx, my) && body.contains(mx, my)) {
                g.setTooltipForNextFrame(text(Favorites.hasRecipe(c.favorite(), c.card().recipe()) ? "favorite.remove" : "favorite.add"), mx, my);
            }
        }
    }

    private void plusTooltip(GuiGraphicsExtractor g, int mx, int my) {
        var lines = new ArrayList<Component>();
        var check = plusCheck;
        switch (check.status()) {
            case READY -> {
                lines.add(text("transfer.ready"));
                lines.add(text("transfer.all").withColor(MUTED & 0xffffff));
            }
            case MISSING -> {
                lines.add(text("transfer.missing").withColor(0xff6b6b));
                for (var item : check.missingItems()) lines.add(Component.literal(" • ").append(item.getHoverName()).withColor(MUTED & 0xffffff));
            }
            case TOO_BIG -> lines.add(text("transfer.too_big").withColor(0xff6b6b));
            case NO_GRID -> lines.add(text("transfer.no_grid").withColor(MUTED & 0xffffff));
        }
        g.setComponentTooltipForNextFrame(font, lines, mx, my);
    }

    private void drawHeader(GuiGraphicsExtractor g, int mx, int my) {
        int left = frame.x() + 7;
        if (!history.isEmpty()) {
            button(g, font, backButton(), "‹", mx, my, false);
            left += 21;
        }
        stack(g, font, target, left, frame.y() + 5, 17, false);
        String title = target.getHoverName().getString() + " · " + text(uses ? "uses" : showingSources() ? "how_to_get" : "recipes").getString();
        label(g, font, title, left + 21, frame.y() + 10, frame.right() - left - 71, TEXT);
        button(g, font, closeButton(), "×", mx, my, false);
        boolean starred = Favorites.hasItem(target);
        button(g, font, itemStarButton(), "", mx, my, false);
        g.centeredText(font, starred ? "★" : "☆", itemStarButton().x() + 9, itemStarButton().y() + 5, starred ? ACCENT : TEXT);
        if (itemStarButton().contains(mx, my)) g.setTooltipForNextFrame(text(starred ? "favorite.item_remove" : "favorite.item_add"), mx, my);
        if (categories.isEmpty()) return;
        for (int i = 0; i < tabsPerPage && tabOffset + i < categories.size(); i++) {
            var category = categories.get(tabOffset + i);
            var box = tab(i);
            button(g, font, box, category.icon().isEmpty() ? "?" : "", mx, my, category.key() == selected);
            stack(g, font, category.icon(), box.x() + (box.w() - 18) / 2, box.y(), 18, false);
            if (box.contains(mx, my)) g.setTooltipForNextFrame(category.key() == OBTAIN_TAB ? text("how_to_get")
                    : category.icon().isEmpty() ? text("other_station") : category.icon().getHoverName(), mx, my);
        }
        if (tabsPerPage < categories.size()) {
            button(g, font, tabBack(), "‹", mx, my, false);
            button(g, font, tabNext(), "›", mx, my, false);
        }
    }

    private void prepareCards() {
        if (cardsFor == filtered) return;
        cardsFor = filtered;
        var next = new ArrayList<Display>(filtered.size());
        for (var recipe : filtered) {
            var preferred = new ItemStack[recipe.ingredients().size()];
            for (int slot = 0; slot < preferred.length; slot++) {
                preferred[slot] = uses ? matching(recipe.ingredients().get(slot)) : ItemStack.EMPTY;
            }
            String time = recipe.kind() == RecipeIndex.Kind.COOKING ? BigDecimal.valueOf(recipe.ticks())
                    .divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString() : "";
            next.add(new Display(recipe, preferred, uses ? ItemStack.EMPTY : matching(recipe.result()), time));
        }
        cards = next;
    }

    private record Layout(int w, int h) {}

    private static Layout layoutOf(RecipeIndex.Recipe recipe) {
        return switch (recipe.kind()) {
            case SHAPED, SHAPELESS -> new Layout(54 + 8 + 24 + 8 + BIG_SLOT, 54);
            case COOKING -> new Layout(SLOT_SIZE + 8 + 24 + 8 + BIG_SLOT, 54);
            case STONECUTTING -> new Layout(SLOT_SIZE + 8 + 24 + 8 + BIG_SLOT, BIG_SLOT);
            case SMITHING -> new Layout(54 + 8 + 24 + 8 + BIG_SLOT, BIG_SLOT);
            case BREWING -> new Layout(SLOT_SIZE + 8 + 24 + 8 + BIG_SLOT, 54);
        };
    }

    private Display drawing;
    private boolean[] drawingMissing;

    private void drawCard(GuiGraphicsExtractor g, Display card, Box box, int mx, int my, int cycle, boolean interactive) {
        box.fill(g, CARD);
        var recipe = card.recipe();
        drawing = card;
        drawingMissing = null;
        if (interactive) {
            var favorite = !card.result().isEmpty() ? card.result() : recipe.result().isEmpty() ? ItemStack.EMPTY : recipe.result().getFirst();
            var star = new Box(box.right() - 11, box.y() + 1, 10, 10);
            Box plus = null;
            if (RecipeTransfer.supports(recipe)) plus = new Box(box.right() - 13, box.bottom() - 13, 12, 12);
            var c = new Controls(star, plus, card, favorite);
            controls.add(c);
            boolean visible = body.contains(mx, my);
            boolean starred = Favorites.hasRecipe(favorite, recipe);
            boolean starOver = visible && star.contains(mx, my);
            g.text(font, starred ? "★" : "☆", star.x() + 1, star.y() + 1, starred ? ACCENT : starOver ? TEXT : 0xff7a7a7a, false);
            if (plus != null) {
                var check = RecipeTransfer.check(recipe);
                boolean over = visible && plus.contains(mx, my);
                int bg = check.ready() ? (over ? 0xff4f7a3a : 0xff3a5a2c) : check.status() == RecipeTransfer.Status.MISSING ? (over ? 0xff7a3a3a : 0xff4a2a2a) : 0xff333333;
                plus.fill(g, bg);
                plus.outline(g, 0xff111111);
                g.centeredText(font, "+", plus.x() + 6, plus.y() + 2, check.ready() || check.status() == RecipeTransfer.Status.MISSING ? TEXT : 0xff777777);
                if (over) {
                    plusHover = c;
                    plusCheck = check;
                    drawingMissing = check.missing();
                }
            }
            if (flashKey != null && System.currentTimeMillis() < flashUntil && flashKey.equals(Favorites.key(recipe))) box.outline(g, ACCENT);
        }
        var layout = layoutOf(recipe);
        int ox = box.x() + (box.w() - layout.w()) / 2, oy = box.y() + (box.h() - layout.h()) / 2;
        long now = ShelfConfig.v.animations ? System.currentTimeMillis() : 0;
        switch (recipe.kind()) {
            case SHAPED, SHAPELESS -> {
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 3; col++) {
                        int i = recipe.kind() == RecipeIndex.Kind.SHAPED
                                ? (col < recipe.columns() && row < recipe.rows() ? row * recipe.columns() + col : -1)
                                : row * 3 + col;
                        input(g, card, i, ox + col * SLOT_SIZE, oy + row * SLOT_SIZE, mx, my, cycle);
                    }
                }
                arrow(g, ox + 62, oy + 19, -1);
                result(g, card, ox + 94, oy + 14, mx, my, cycle);
                if (recipe.kind() == RecipeIndex.Kind.SHAPELESS) {
                    g.text(font, "⇄", box.x() + 3, box.y() + 3, MUTED, false);
                    if (mx >= box.x() + 2 && mx < box.x() + 12 && my >= box.y() + 2 && my < box.y() + 12) {
                        g.setTooltipForNextFrame(text("shapeless"), mx, my);
                    }
                }
            }
            case COOKING -> {
                long period = Math.max(1, recipe.ticks()) * 50L;
                float progress = (now % period) / (float) period;
                input(g, card, 0, ox, oy, mx, my, cycle);
                flame(g, ox + 2, oy + 20, 1 - progress);
                drawSlot(g, variant(FUELS, ItemStack.EMPTY, cycle), ox, oy + 36, SLOT_SIZE, mx, my, false);
                arrow(g, ox + 26, oy + 19, progress);
                label(g, font, text("cook_time", card.cookTime()).getString(), ox + 26, oy + 38, 30, MUTED);
                result(g, card, ox + 58, oy + 14, mx, my, cycle);
            }
            case STONECUTTING -> {
                input(g, card, 0, ox, oy + 4, mx, my, cycle);
                arrow(g, ox + 26, oy + 5, -1);
                result(g, card, ox + 58, oy, mx, my, cycle);
            }
            case SMITHING -> {
                for (int i = 0; i < 3; i++) input(g, card, i, ox + i * SLOT_SIZE, oy + 4, mx, my, cycle);
                arrow(g, ox + 62, oy + 5, -1);
                result(g, card, ox + 94, oy, mx, my, cycle);
            }
            case BREWING -> {
                float progress = (now % 20_000) / 20_000f;
                input(g, card, 1, ox, oy, mx, my, cycle);
                bubbles(g, ox + 2, oy + 20, now);
                input(g, card, 0, ox, oy + 36, mx, my, cycle);
                arrow(g, ox + 26, oy + 19, progress);
                label(g, font, text("cook_time", "20").getString(), ox + 26, oy + 38, 30, MUTED);
                result(g, card, ox + 58, oy + 14, mx, my, cycle);
            }
        }
    }

    private void input(GuiGraphicsExtractor g, Display card, int i, int x, int y, int mx, int my, int cycle) {
        var recipe = card.recipe();
        var stack = i >= 0 && i < recipe.ingredients().size()
                ? variant(recipe.ingredients().get(i), card.preferred()[i], cycle) : ItemStack.EMPTY;
        drawSlot(g, stack, x, y, SLOT_SIZE, mx, my, false);
        if (drawing == card && drawingMissing != null && i >= 0 && i < drawingMissing.length && drawingMissing[i]) {
            g.fill(x + 1, y + 1, x + SLOT_SIZE, y + SLOT_SIZE, 0x99d03030);
        }
    }

    private void result(GuiGraphicsExtractor g, Display card, int x, int y, int mx, int my, int cycle) {
        drawSlot(g, variant(card.recipe().result(), card.result(), cycle), x, y, BIG_SLOT, mx, my, !uses);
    }

    /** Flat pixel flame; the lit part shrinks from the top like a burning fuel bar. */
    private static void flame(GuiGraphicsExtractor g, int x, int y, float lit) {
        int litRows = Math.round(14 * Math.clamp(lit, 0f, 1f));
        for (int row = 0; row < 14; row++) {
            boolean on = row >= 14 - litRows;
            int color = !on ? 0xff3a3a3a : row < 5 ? 0xfff7d154 : row < 10 ? 0xfff09a2a : 0xffd8541e;
            var mask = FLAME_MASK[row];
            int start = -1;
            for (int col = 0; col <= 14; col++) {
                boolean filled = col < 14 && mask.charAt(col) == '#';
                if (filled && start < 0) start = col;
                if (!filled && start >= 0) {
                    g.fill(x + start, y + row, x + col, y + row + 1, color);
                    start = -1;
                }
            }
        }
    }

    /** Three dots rising and fading, instead of the vanilla bubble strip. */
    private static void bubbles(GuiGraphicsExtractor g, int x, int y, long now) {
        int[] columns = {2, 6, 10};
        int[] sizes = {2, 3, 2};
        for (int i = 0; i < 3; i++) {
            float phase = ((now % 1500) / 1500f + i / 3f) % 1f;
            int by = y + 12 - Math.round(phase * 12);
            int alpha = Math.round(255 * (1 - phase * 0.8f));
            g.fill(x + columns[i], by, x + columns[i] + sizes[i], by + sizes[i], (alpha << 24) | 0x9ec3e6);
        }
    }

    private static void arrow(GuiGraphicsExtractor g, int x, int y, float progress) {
        arrowShape(g, x, y, 22, ARROW_BG);
        if (progress < 0) return;
        int width = Math.round(22 * progress);
        if (width > 0) arrowShape(g, x, y, width, 0xffffffff);
    }

    private static void arrowShape(GuiGraphicsExtractor g, int x, int y, int width, int color) {
        int shaft = Math.min(width, 14);
        g.fill(x, y + 6, x + shaft, y + 10, color);
        for (int col = 14; col < width && col < 22; col++) {
            int half = 21 - col;
            g.fill(x + col, y + 8 - half, x + col + 1, y + 8 + half, color);
        }
    }

    private void drawSlot(GuiGraphicsExtractor g, ItemStack stack, int x, int y, int size, int mx, int my, boolean selected) {
        boolean hovered = !stack.isEmpty() && mx >= x && mx < x + size && my >= y && my < y + size && body.contains(mx, my);
        g.fill(x, y, x + size, y + size, hovered ? HOVER : selected ? SELECTED : SLOT);
        g.horizontalLine(x, x + size - 1, y, 0xff0f0f0f);
        g.verticalLine(x, y, y + size - 1, 0xff0f0f0f);
        if (selected) g.outline(x, y, size, size, 0xff858585);
        stack(g, font, stack, x, y, size, true);
        if (hovered) {
            hotBox = new Box(x, y, size, size);
            hotStack = stack;
        }
    }

    private ItemStack matching(List<ItemStack> options) {
        var potion = RecipeVariants.key(target);
        for (var option : options) {
            if (ItemStack.isSameItem(option, target) && (potion == null || potion.equals(RecipeVariants.key(option)))) return option;
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack variant(List<ItemStack> options, ItemStack preferred, int cycle) {
        if (!preferred.isEmpty()) return preferred;
        return options.isEmpty() ? ItemStack.EMPTY : options.get(Math.floorMod(cycle, options.size()));
    }

    void show(ItemStack stack, boolean nextUses) { choose(stack, nextUses); }

    private void choose(ItemStack stack, boolean nextUses) {
        if (ItemStack.isSameItemSameComponents(stack, target) && nextUses == uses) return;
        if (history.size() == 32) history.removeLast();
        history.push(new Selection(target, uses, selected, scroll));
        target = stack.copy();
        uses = nextUses;
        selected = null;
        tabOffset = scroll = 0;
        recipes = null;
        hotStack = ItemStack.EMPTY;
    }

    private void back() {
        if (history.isEmpty()) return;
        var prior = history.pop();
        target = prior.stack();
        uses = prior.uses();
        restoreScroll = prior.scroll();
        selected = prior.category();
        tabOffset = 0;
        recipes = null;
        hotStack = ItemStack.EMPTY;
    }

    private int restoreScroll = -1;

    private void station(Object key) {
        if (selected == key) return;
        selected = key;
        changeFilter();
        layout();
    }

    private void scrollBy(int pixels) {
        scroll = Math.clamp(scroll + pixels, 0, maxScroll());
        hotStack = ItemStack.EMPTY;
    }

    private void moveTabs(int delta) {
        tabOffset = Math.clamp(tabOffset + delta, 0, Math.max(0, categories.size() - tabsPerPage));
    }

    boolean key(KeyEvent event, double mx, double my) {
        int key = event.key();
        if (key == InputConstants.KEY_ESCAPE || LriClient.OPEN.matches(event)) return false;
        if (LriClient.RECIPE.matches(event) || LriClient.USES.matches(event)) {
            choose(hotBox.contains(mx, my) && !hotStack.isEmpty() ? hotStack : target, LriClient.USES.matches(event));
        } else if (key == InputConstants.KEY_BACKSPACE) {
            back();
        } else if (key == InputConstants.KEY_UP) {
            scrollBy(-SCROLL_STEP);
        } else if (key == InputConstants.KEY_DOWN) {
            scrollBy(SCROLL_STEP);
        } else if (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_PAGEUP) {
            scrollBy(-body.h());
        } else if (key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_PAGEDOWN) {
            scrollBy(body.h());
        }
        return true;
    }

    boolean click(MouseButtonEvent event) {
        double x = event.x(), y = event.y();
        boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        if (left) {
            if (closeButton().contains(x, y)) return false;
            if (itemStarButton().contains(x, y)) {
                Favorites.toggleItem(target);
                return true;
            }
            if (body.contains(x, y)) {
                for (var c : controls) {
                    if (c.star().contains(x, y)) {
                        Favorites.toggleRecipe(c.favorite(), c.card().recipe());
                        return true;
                    }
                    if (c.plus() != null && c.plus().contains(x, y)) {
                        // a successful transfer closes the window so the filled grid is visible
                        return !RecipeTransfer.transfer(c.card().recipe(), event.hasShiftDown());
                    }
                }
            }
            if (!history.isEmpty() && backButton().contains(x, y)) back();
            else if (categories.size() > tabsPerPage && tabBack().contains(x, y)) moveTabs(-1);
            else if (categories.size() > tabsPerPage && tabNext().contains(x, y)) moveTabs(1);
            else for (int i = 0; i < tabsPerPage && tabOffset + i < categories.size(); i++) {
                if (tab(i).contains(x, y)) {
                    station(categories.get(tabOffset + i).key());
                    break;
                }
            }
        }
        if (!hotStack.isEmpty() && hotBox.contains(x, y) && (left || event.button() == InputConstants.MOUSE_BUTTON_RIGHT)) {
            choose(hotStack, !left);
        }
        return true;
    }

    void scroll(double x, double y, double dy) {
        if (!frame.contains(x, y)) return;
        int delta = (int) Math.signum(-dy);
        if (y >= frame.y() + 26 && y < frame.y() + 45) moveTabs(delta);
        else scrollBy(delta * SCROLL_STEP);
    }

    ItemStack hovered(double mx, double my) {
        return hotBox.contains(mx, my) ? hotStack : ItemStack.EMPTY;
    }

    int visibleCards() {
        int count = 0;
        for (int i = 0; i < cards.size(); i++) {
            int y = body.y() - scroll + i * (cardHeight + CARD_GAP);
            if (y >= body.y() && y + cardHeight <= body.bottom()) count++;
        }
        return count;
    }

    int sourceCount() { return showingSources() ? sources.size() : 0; }

    Object selectedStation() { return selected; }

    int[] tabCenter(int position) {
        var box = tab(position);
        return new int[] {box.x() + box.w() / 2, box.y() + box.h() / 2};
    }
}

