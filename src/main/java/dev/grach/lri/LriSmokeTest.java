package dev.grach.lri;

import com.mojang.blaze3d.platform.InputConstants;
import dev.grach.lri.mixin.ContainerScreenAccessor;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

final class LriSmokeTest {
    private static final long RUN = System.currentTimeMillis();
    private static int phase, wait, timeout, idle;
    private static BlockPos chest, table;
    private static AbstractContainerScreen<?> container;
    private static final RecipeIndex FALLBACK = new RecipeIndex();

    private LriSmokeTest() {}

    static void tick(Minecraft mc) {
        try {
            if (++timeout > 4000) throw new IllegalStateException("Client test timed out");
            if (phase == 0) {
                if (mc.gui.screen() instanceof AccessibilityOnboardingScreen) {
                    mc.options.onboardAccessibility = false;
                    mc.gui.setScreen(new TitleScreen());
                }
                if (!(mc.gui.screen() instanceof TitleScreen)) return;
                mc.options.pauseOnLostFocus = false;
                benchmark();
                var settings = new LevelSettings("Lri Verification", GameType.CREATIVE,
                        new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel("lri-test-" + RUN, settings,
                        new WorldOptions(41, false, false), registry ->
                                registry.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                        mc.gui.screen());
                phase++;
                return;
            }
            if (mc.player == null || mc.level == null || ++wait < 12) return;
            wait = 0;
            switch (phase) {
                case 1 -> {
                    var items = LriClient.ITEMS.snapshot();
                    var recipes = LriClient.RECIPES;
                    FALLBACK.tick(mc, false);
                    if (items == null || !recipes.ready() || mc.gui.screen() != null) return;
                    if (!FALLBACK.ready()) {
                        wait = 11;
                        return;
                    }
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    check(items.entries().size() > 1000, "index the complete item registry");
                    check(!recipes.partial() && recipes.size() > 1000, "receive recipes with Fabric sync");
                    check(FALLBACK.partial() && FALLBACK.size() > 1900,
                            "read the built-in recipe pack with recipe sync disabled (" + FALLBACK.size() + " displays)");
                    check(FALLBACK.forItem(Items.DIAMOND_PICKAXE.getDefaultInstance(), false).stream()
                            .anyMatch(recipe -> recipe.kind() == RecipeIndex.Kind.SHAPED), "show a locked vanilla recipe without full sync");
                    checkExtraRecipes(recipes);
                    checkExtraRecipes(FALLBACK);
                    check(items.search().cursor().find("potion swiftness").length > 0, "search named potion variants");
                    check(recipes.forItem(Items.DIAMOND_PICKAXE.getDefaultInstance(), false).stream()
                            .anyMatch(recipe -> recipe.kind() == RecipeIndex.Kind.SHAPED && recipe.columns() == 3
                                    && recipe.ingredients().stream().flatMap(java.util.Collection::stream)
                                            .anyMatch(stack -> stack.is(Items.DIAMOND))), "shaped diamond pickaxe result and slots");
                    check(recipes.forItem(Items.BIRCH_PLANKS.getDefaultInstance(), true).stream()
                            .anyMatch(recipe -> recipe.result().stream().anyMatch(stack -> stack.is(Items.STICK))),
                            "reverse index includes tag alternatives");
                    check(recipes.forItem(Items.IRON_INGOT.getDefaultInstance(), false).stream()
                            .anyMatch(recipe -> recipe.kind() == RecipeIndex.Kind.COOKING), "cooking display");
                    check(recipes.forItem(Items.STONE_STAIRS.getDefaultInstance(), false).stream()
                            .anyMatch(recipe -> recipe.kind() == RecipeIndex.Kind.STONECUTTING), "stonecutter display");
                    check(recipes.forItem(Items.NETHERITE_PICKAXE.getDefaultInstance(), false).stream()
                            .anyMatch(recipe -> recipe.kind() == RecipeIndex.Kind.SMITHING), "smithing display");
                    var matches = items.search().cursor().find("MINECRAFT:diamond pick");
                    check(matches.length == 1 && items.entries().get(matches[0]).stack().is(Items.DIAMOND_PICKAXE),
                            "search by namespace and partial item name");
                    Lri.LOG.info("[Lri test] {} item records, {} synchronized and {} fallback displays",
                            items.entries().size(), recipes.size(), FALLBACK.size());
                    chest = mc.player.blockPosition().offset(1, 0, 1);
                    var at = chest.getX() + " " + chest.getY() + " " + chest.getZ();
                    mc.player.connection.sendCommand("setblock " + at + " minecraft:chest");
                    mc.player.connection.sendCommand("item replace block " + at + " container.0 with minecraft:stick 8");
                    mc.player.connection.sendCommand("item replace block " + at + " container.1 with minecraft:diamond_pickaxe");
                    mc.player.connection.sendCommand("item replace block " + at + " container.2 with minecraft:stone_stairs");
                }
                case 2 -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(chest), Direction.UP, chest, false));
                case 3 -> {
                    check(mc.gui.screen() instanceof AbstractContainerScreen<?>, "open a real chest");
                    container = (AbstractContainerScreen<?>) mc.gui.screen();
                    photo(mc, "sidebar");
                    moveToSlot(mc, 1);
                }
                case 4 -> {
                    var slot = ((ContainerScreenAccessor) container).lri$hoveredSlot();
                    check(slot != null && slot.getItem().is(Items.DIAMOND_PICKAXE), "hover the chest item");
                    press(mc, InputConstants.KEY_R);
                    check(LriClient.showingOn(container), "R opens recipes above the chest");
                    move(mc, 4, 4);
                }
                case 5 -> {
                    photo(mc, "recipe");
                    press(mc, InputConstants.KEY_ESCAPE);
                    check(mc.gui.screen() == container && mc.player.containerMenu == container.getMenu()
                            && !LriClient.showingOn(container), "Escape returns to the same open chest");
                    moveToSlot(mc, 0);
                }
                case 6 -> {
                    var slot = ((ContainerScreenAccessor) container).lri$hoveredSlot();
                    check(slot != null && slot.getItem().is(Items.STICK), "hover the ingredient");
                    press(mc, InputConstants.KEY_U);
                    check(LriClient.showingOn(container), "U opens uses above the chest");
                    move(mc, 4, 4);
                }
                case 7 -> {
                    check(LriClient.visibleRecipesOn(container) > 1, "show multiple recipes on the same page");
                    photo(mc, "uses");
                    press(mc, InputConstants.KEY_RIGHT);
                }
                case 8 -> {
                    photo(mc, "uses-page-2");
                    press(mc, InputConstants.KEY_ESCAPE);
                    press(mc, InputConstants.KEY_I);
                    check(LriClient.searchFocusedOn(container), "I focuses the right-side search");
                    "minecraft:diamond pick".codePoints().forEach(cp ->
                            mc.keyboardHandler.charTyped(mc.getWindow().handle(), new CharacterEvent(cp)));
                }
                case 9 -> {
                    photo(mc, "search");
                    press(mc, InputConstants.KEY_RETURN);
                    check(LriClient.showingOn(container), "enter opens the first matched item recipe");
                }
                case 10 -> {
                    press(mc, InputConstants.KEY_ESCAPE);
                    var slot = container.getMenu().getSlot(0);
                    check(slot.getItem().is(Items.STICK) && slot.getItem().getCount() == 8
                            && mc.player.containerMenu == container.getMenu(), "overlay preserves the chest and its items");
                    moveToSlot(mc, 2);
                }
                case 11 -> {
                    press(mc, InputConstants.KEY_R);
                    move(mc, 4, 4);
                }
                case 12 -> {
                    check(LriClient.visibleRecipesOn(container) == 1
                            && LriClient.stationOn(container) == Items.CRAFTING_TABLE, "first station is the crafting table, no 'all' tab");
                    photo(mc, "stations");
                    int[] tab = LriClient.stationTabOn(container, 1);
                    click(mc, tab[0], tab[1]);
                }
                case 13 -> {
                    check(LriClient.visibleRecipesOn(container) == 1
                            && LriClient.stationOn(container) == Items.STONECUTTER, "station tab switches to the stonecutter");
                    photo(mc, "station-filter");
                    LriClient.openOn(container, Items.IRON_INGOT.getDefaultInstance(), false);
                    LriClient.stationTabClickOn(container, 1);
                }
                case 14 -> {
                    check(LriClient.stationOn(container) == Items.FURNACE, "furnace tab after crafting for iron ingot");
                    photo(mc, "furnace");
                    LriClient.openOn(container, Items.NETHERITE_PICKAXE.getDefaultInstance(), false);
                }
                case 15 -> {
                    photo(mc, "smithing");
                    LriClient.openOn(container, Items.NETHER_WART.getDefaultInstance(), true);
                    LriClient.stationTabClickOn(container, 1);
                }
                case 16 -> {
                    check(LriClient.stationOn(container) == Items.BREWING_STAND, "brewing tab for nether wart uses");
                    photo(mc, "brewing");
                    LriClient.openOn(container, Items.GUNPOWDER.getDefaultInstance(), false);
                }
                case 17 -> {
                    check(LriClient.sourcesOn(container) > 2, "gunpowder shows where it drops (" + LriClient.sourcesOn(container) + ")");
                    photo(mc, "obtain");
                    LriClient.openOn(container, Items.ELYTRA.getDefaultInstance(), false);
                }
                case 18 -> {
                    check(LriClient.sourcesOn(container) >= 1, "elytra shows a note; recipes=" + LriClient.RECIPES.forItem(Items.ELYTRA.getDefaultInstance(), false).stream()
                            .map(r -> r.kind() + ":" + r.ingredients().stream().map(l -> l.isEmpty() ? "-" : l.getFirst().getItem().toString()).toList()).toList());
                    photo(mc, "obtain-note");
                    LriClient.openOn(container, Items.TRIDENT.getDefaultInstance(), false);
                }
                case 19 -> {
                    check(LriClient.sourcesOn(container) >= 2, "trident: note + drowned (" + LriClient.sourcesOn(container) + ")");
                    photo(mc, "obtain-trident");
                    LriClient.openOn(container, Items.WITHER_SKELETON_SKULL.getDefaultInstance(), false);
                }
                case 20 -> {
                    photo(mc, "obtain-skull");
                    LriClient.openOn(container, Items.ENCHANTED_BOOK.getDefaultInstance(), false);
                }
                case 21 -> {
                    photo(mc, "obtain-book");
                    LriClient.closeOn(container);
                    ShelfConfig.v.searchHighlight = true;
                }
                case 22 -> {
                    photo(mc, "highlight");
                    LriClient.settingsOn(container);
                }
                case 23 -> {
                    photo(mc, "settings");
                    ShelfConfig.v.searchHighlight = false;
                    container.onClose();
                    var at = chest.getX() + " " + chest.getY() + " " + chest.getZ();
                    mc.player.connection.sendCommand("time set 6000");
                    mc.player.connection.sendCommand("weather clear");
                    String[] chestItems = {"diamond 12", "iron_ingot 37", "gold_ingot 9", "redstone 48", "oak_log 64", "cobblestone 64",
                            "glass 20", "obsidian 6", "nether_star", "blaze_rod 4", "ender_pearl 8", "string 15", "coal 30", "copper_ingot 22",
                            "emerald 5", "lapis_lazuli 18", "quartz 25", "slime_ball 7", "leather 11", "book 3", "feather 9", "gunpowder 6",
                            "bone 14", "nether_wart 10"};
                    for (int i = 0; i < chestItems.length; i++)
                        mc.player.connection.sendCommand("item replace block " + at + " container." + (i + 3) + " with minecraft:" + chestItems[i]);
                    String[] inv = {"air", "diamond_pickaxe", "bow", "torch 64", "bread 16", "oak_planks 48", "crafting_table", "furnace", "shield",
                            "iron_chestplate", "golden_apple 2", "arrow 40", "stone_bricks 64", "bucket", "water_bucket", "compass", "clock", "map",
                            "spyglass", "brewing_stand", "anvil", "enchanting_table", "potion", "flint_and_steel", "shears", "fishing_rod", "lantern 12"};
                    for (int i = 0; i < inv.length; i++)
                        mc.player.connection.sendCommand("item replace entity @s " + (i < 9 ? "hotbar." + i : "inventory." + (i - 9)) + " with minecraft:" + inv[i]);
                }
                case 24 -> {
                    if (++idle < 22) return; // let chat feedback and toasts fade out
                    mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(chest), Direction.UP, chest, false));
                }
                case 25 -> {
                    check(mc.gui.screen() instanceof AbstractContainerScreen<?>, "reopen the filled chest");
                    container = (AbstractContainerScreen<?>) mc.gui.screen();
                    LriClient.queryOn(container, "");
                    move(mc, 2, 2);
                }
                case 26 -> {
                    photo(mc, "show-sidebar");
                    LriClient.openOn(container, Items.BEACON.getDefaultInstance(), false);
                }
                case 27 -> {
                    photo(mc, "show-craft");
                    LriClient.openOn(container, Items.IRON_INGOT.getDefaultInstance(), true);
                }
                case 28 -> {
                    photo(mc, "show-uses");
                    LriClient.openOn(container, Items.IRON_INGOT.getDefaultInstance(), false);
                    LriClient.stationTabClickOn(container, 1);
                }
                case 29 -> {
                    photo(mc, "show-furnace");
                    LriClient.openOn(container, Items.NETHER_WART.getDefaultInstance(), true);
                    LriClient.stationTabClickOn(container, 1);
                }
                case 30 -> {
                    photo(mc, "show-brewing");
                    LriClient.openOn(container, Items.GUNPOWDER.getDefaultInstance(), false);
                }
                case 31 -> {
                    photo(mc, "show-obtain");
                    LriClient.openOn(container, Items.TRIDENT.getDefaultInstance(), false);
                }
                case 32 -> {
                    photo(mc, "show-trident");
                    LriClient.closeOn(container);
                    LriClient.queryOn(container, "алмаз");
                    ShelfConfig.v.searchHighlight = true;
                }
                case 33 -> {
                    photo(mc, "show-highlight");
                    ShelfConfig.v.searchHighlight = false;
                    LriClient.queryOn(container, "");
                    LriClient.settingsOn(container);
                }
                case 34 -> {
                    photo(mc, "show-settings");
                    container.onClose();
                    table = chest.offset(-2, 0, 0);
                    mc.player.connection.sendCommand("setblock " + table.getX() + " " + table.getY() + " " + table.getZ() + " minecraft:crafting_table");
                    mc.player.connection.sendCommand("give @s minecraft:stick 5");
                    idle = 0;
                }
                case 35 -> {
                    if (++idle < 10) return;
                    mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                            new BlockHitResult(Vec3.atCenterOf(table), Direction.UP, table, false));
                }
                case 36 -> {
                    check(mc.gui.screen() instanceof AbstractContainerScreen<?> s
                            && s.getMenu() instanceof net.minecraft.world.inventory.CraftingMenu, "open a crafting table");
                    container = (AbstractContainerScreen<?>) mc.gui.screen();
                    var pickaxe = Items.WOODEN_PICKAXE.getDefaultInstance();
                    var recipe = LriClient.RECIPES.forItem(pickaxe, false).stream()
                            .filter(r -> r.kind() == RecipeIndex.Kind.SHAPED).findFirst().orElseThrow();
                    var torch = LriClient.RECIPES.forItem(Items.BEACON.getDefaultInstance(), false).getFirst();
                    check(RecipeTransfer.check(recipe).ready(), "planks + sticks are enough for a wooden pickaxe");
                    check(RecipeTransfer.check(torch).status() == RecipeTransfer.Status.MISSING
                            && RecipeTransfer.check(torch).missingItems().stream().anyMatch(i -> i.is(Items.NETHER_STAR)), "beacon reports the missing nether star");
                    if (!Favorites.hasRecipe(pickaxe, recipe)) Favorites.toggleRecipe(pickaxe, recipe);
                    if (!Favorites.hasItem(Items.DIAMOND.getDefaultInstance())) Favorites.toggleItem(Items.DIAMOND.getDefaultInstance());
                    check(Favorites.hasRecipe(pickaxe, recipe), "pin the recipe to favorites");
                    check(LriClient.favoritesVisibleOn(container), "favorites panel is visible next to the crafting table");
                    LriClient.favoriteOn(container, pickaxe, Favorites.key(recipe));
                    move(mc, 4, 4);
                }
                case 37 -> {
                    check(LriClient.showingOn(container) && LriClient.stationOn(container) == Items.CRAFTING_TABLE, "favorite opens its pinned recipe");
                    photo(mc, "favorite-recipe");
                    var recipe = LriClient.RECIPES.forItem(Items.WOODEN_PICKAXE.getDefaultInstance(), false).stream()
                            .filter(r -> r.kind() == RecipeIndex.Kind.SHAPED).findFirst().orElseThrow();
                    check(RecipeTransfer.transfer(recipe, false), "transfer clicks the recipe into the grid");
                    LriClient.closeOn(container);
                }
                case 38 -> {
                    var menu = (net.minecraft.world.inventory.CraftingMenu) container.getMenu();
                    check(menu.getResultSlot().getItem().is(Items.WOODEN_PICKAXE), "the grid crafts a wooden pickaxe after the transfer");
                    check(menu.getCarried().isEmpty(), "nothing left on the cursor");
                    photo(mc, "transfer");
                    Lri.LOG.info("[Lri test] PASS");
                }
                case 39 -> mc.stop();
                default -> throw new IllegalStateException("Unexpected test phase " + phase);
            }
            phase++;
        } catch (Throwable error) {
            Lri.LOG.error("[Lri test] FAILED", error);
            mc.stop();
        }
    }

    private static void moveToSlot(Minecraft mc, int index) {
        var origin = (ContainerScreenAccessor) container;
        var slot = container.getMenu().getSlot(index);
        move(mc, origin.lri$leftPos() + slot.x + 8, origin.lri$topPos() + slot.y + 8);
    }

    private static void checkExtraRecipes(RecipeIndex index) {
        var potion = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION,
                net.minecraft.world.item.alchemy.Potions.AWKWARD);
        var brewing = index.forItem(potion, false);
        check(!brewing.isEmpty() && brewing.stream().allMatch(recipe -> recipe.kind() == RecipeIndex.Kind.BREWING)
                && brewing.stream().anyMatch(recipe -> recipe.ingredients().get(1).stream()
                        .anyMatch(stack -> stack.is(Items.NETHER_WART))), "index the exact Awkward Potion recipe");
        var rockets = index.forItem(Items.FIREWORK_ROCKET.getDefaultInstance(), false);
        for (int duration = 1; duration <= 3; duration++) {
            int fuel = duration;
            var variants = rockets.stream().filter(recipe -> recipe.ingredients().stream()
                    .filter(slot -> slot.stream().anyMatch(stack -> stack.is(Items.GUNPOWDER))).count() == fuel).toList();
            check(variants.stream().anyMatch(recipe -> recipe.ingredients().stream().flatMap(java.util.Collection::stream)
                    .anyMatch(stack -> stack.is(Items.FIREWORK_STAR))) && variants.stream().anyMatch(recipe -> recipe.ingredients().stream()
                    .flatMap(java.util.Collection::stream).noneMatch(stack -> stack.is(Items.FIREWORK_STAR))),
                    "show rockets with and without a star at flight duration " + duration);
        }
        check(index.forItem(Items.DECORATED_POT.getDefaultInstance(), false).stream()
                .anyMatch(recipe -> recipe.ingredients().size() == 9), "show the shaped decorated pot recipe");
        check(!index.forItem(Items.WRITTEN_BOOK.getDefaultInstance(), false).isEmpty(), "show book copying");
    }

    private static void move(Minecraft mc, int x, int y) {
        var window = mc.getWindow();
        mc.mouseHandler.onMove(window.handle(), x * (double) window.getScreenWidth() / window.getGuiScaledWidth(),
                y * (double) window.getScreenHeight() / window.getGuiScaledHeight(), 0, 0);
    }

    private static void press(Minecraft mc, int key) {
        var event = new KeyEvent(key, 0, 0);
        mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.PRESS, event);
        mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.RELEASE, event);
    }

    private static void click(Minecraft mc, int x, int y) {
        move(mc, x, y);
        var button = new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0);
        mc.mouseHandler.onButton(mc.getWindow().handle(), button, InputConstants.PRESS);
        mc.mouseHandler.onButton(mc.getWindow().handle(), button, InputConstants.RELEASE);
    }

    private static void photo(Minecraft mc, String name) {
        mc.gui.hud.getChat().clearMessages(false);
        mc.gui.toastManager().clear();
        Screenshot.grab(mc.gameDirectory, RUN + "-lri-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1, ignored -> {});
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new IllegalStateException(label);
        Lri.LOG.info("[Lri test] checked {}", label);
    }

    private static void benchmark() {
        final int size = 64_000;
        String[] texts = new String[size];
        String[] materials = {"diamond", "copper", "quartz", "netherite", "oak", "birch", "глина", "медь"};
        for (int i = 0; i < size; i++) {
            texts[i] = materials[i % materials.length] + (i % 7 == 0 ? " pickaxe" : " block") + " mod"
                    + i % 31 + ":" + materials[i % materials.length] + " " + i;
        }
        String[] queries = {"c", "co", "cop", "copp", "copper pick", "63219", "mod12:quartz", "медь block",
                "не существует", "netherite mod"};
        long start = System.nanoTime();
        var search = new ItemSearch(texts).cursor();
        long indexTime = System.nanoTime() - start;
        for (var query : queries) check(Arrays.equals(search.find(query), scan(texts, query)), "search matches baseline for " + query);
        for (int loop = 0; loop < 8; loop++) for (var query : queries) {
            search.find(query);
            scan(texts, query);
        }
        long[] indexed = new long[100], linear = new long[100];
        for (int i = 0; i < indexed.length; i++) {
            var query = queries[i % queries.length];
            start = System.nanoTime();
            int matchCount = search.find(query).length;
            indexed[i] = System.nanoTime() - start;
            start = System.nanoTime();
            if (scan(texts, query).length != matchCount) throw new IllegalStateException("Search benchmark mismatch");
            linear[i] = System.nanoTime() - start;
        }
        Arrays.sort(indexed);
        Arrays.sort(linear);
        Lri.LOG.info("[Lri benchmark] {} synthetic items, index {} ms, indexed p95 {} µs vs scan {} µs",
                size, indexTime / 1_000_000, indexed[94] / 1000, linear[94] / 1000);
    }

    private static int[] scan(String[] texts, String query) {
        String[] terms = ItemSearch.normalize(query).split(" ");
        var matches = new IntArrayList();
        scan:
        for (int i = 0; i < texts.length; i++) {
            for (var term : terms) if (!texts[i].contains(term)) continue scan;
            matches.add(i);
        }
        return matches.toIntArray();
    }
}

