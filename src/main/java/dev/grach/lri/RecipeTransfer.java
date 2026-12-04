package dev.grach.lri;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * JEI-style "+" button: checks whether the open crafting grid fits a recipe and the inventory has the items,
 * then lays it out with ordinary slot clicks (works on any server, no server mod needed).
 */
final class RecipeTransfer {
    enum Status { NO_GRID, TOO_BIG, MISSING, READY }

    /** missing[i] is true for ingredient slots the inventory can't fill. */
    record Check(Status status, boolean[] missing, List<ItemStack> missingItems, int gridWidth) {
        boolean ready() { return status == Status.READY; }
    }

    private record Placement(int ingredient, Slot target) {}

    private RecipeTransfer() {}

    static boolean supports(RecipeIndex.Recipe recipe) {
        return recipe.kind() == RecipeIndex.Kind.SHAPED || recipe.kind() == RecipeIndex.Kind.SHAPELESS;
    }

    private static AbstractCraftingMenu menu() {
        var mc = Minecraft.getInstance();
        return mc.player != null && mc.gui.screen() instanceof AbstractContainerScreen<?> screen
                && screen.getMenu() instanceof AbstractCraftingMenu menu && mc.player.containerMenu == menu ? menu : null;
    }

    static Check check(RecipeIndex.Recipe recipe) {
        var empty = new boolean[recipe.ingredients().size()];
        var menu = menu();
        if (menu == null) return new Check(Status.NO_GRID, empty, List.of(), 0);
        var placements = placements(recipe, menu);
        if (placements == null) return new Check(Status.TOO_BIG, empty, List.of(), menu.getGridWidth());
        var stock = stock(menu, true);
        var missing = new boolean[recipe.ingredients().size()];
        var missingItems = new ArrayList<ItemStack>();
        boolean any = false;
        for (var placement : placements) {
            var options = recipe.ingredients().get(placement.ingredient());
            if (take(stock, options, 1) == null) {
                missing[placement.ingredient()] = true;
                any = true;
                if (!options.isEmpty() && missingItems.stream().noneMatch(s -> ItemStack.isSameItem(s, options.getFirst()))) {
                    missingItems.add(options.getFirst());
                }
            }
        }
        return new Check(any ? Status.MISSING : Status.READY, missing, missingItems, menu.getGridWidth());
    }

    /** Grid slot for every non-empty ingredient, or null when the recipe doesn't fit this grid. */
    private static List<Placement> placements(RecipeIndex.Recipe recipe, AbstractCraftingMenu menu) {
        int width = menu.getGridWidth(), height = menu.getGridHeight();
        var grid = menu.getInputGridSlots();
        var result = new ArrayList<Placement>();
        var ingredients = recipe.ingredients();
        if (recipe.kind() == RecipeIndex.Kind.SHAPED) {
            for (int i = 0; i < ingredients.size(); i++) {
                if (ingredients.get(i).isEmpty()) continue;
                int col = i % recipe.columns(), row = i / recipe.columns();
                if (col >= width || row >= height) return null;
                result.add(new Placement(i, grid.get(row * width + col)));
            }
        } else {
            int cell = 0;
            for (int i = 0; i < ingredients.size(); i++) {
                if (ingredients.get(i).isEmpty()) continue;
                if (cell >= grid.size()) return null;
                result.add(new Placement(i, grid.get(cell++)));
            }
        }
        return result;
    }

    private static final class Stock {
        final ItemStack type;
        int count;
        Stock(ItemStack type, int count) { this.type = type; this.count = count; }
    }

    /** Items the player owns: main inventory + hotbar (+ whatever already sits in the grid, it gets returned first). */
    private static List<Stock> stock(AbstractCraftingMenu menu, boolean withGrid) {
        var list = new ArrayList<Stock>();
        var grid = menu.getInputGridSlots();
        for (var slot : menu.slots) {
            boolean storage = slot.container instanceof Inventory && slot.getContainerSlot() < Inventory.INVENTORY_SIZE;
            if (!storage && !(withGrid && grid.contains(slot))) continue;
            var item = slot.getItem();
            if (item.isEmpty()) continue;
            Stock same = null;
            for (var s : list) if (ItemStack.isSameItemSameComponents(s.type, item)) same = s;
            if (same == null) list.add(new Stock(item.copyWithCount(1), item.getCount()));
            else same.count += item.getCount();
        }
        return list;
    }

    private static Stock take(List<Stock> stock, List<ItemStack> options, int amount) {
        Stock best = null;
        for (var s : stock) {
            if (s.count < amount) continue;
            boolean fits = false;
            for (var option : options) if (ItemStack.isSameItem(option, s.type)) fits = true;
            if (fits && (best == null || s.count > best.count)) best = s;
        }
        if (best != null) best.count -= amount;
        return best;
    }

    /** Lays the recipe into the grid; all = as many crafts as the items allow. Returns false if nothing was moved. */
    static boolean transfer(RecipeIndex.Recipe recipe, boolean all) {
        var mc = Minecraft.getInstance();
        var menu = menu();
        if (menu == null || mc.gameMode == null || mc.player == null || !menu.getCarried().isEmpty()) return false;
        var placements = placements(recipe, menu);
        if (placements == null || !check(recipe).ready()) return false;
        var player = mc.player;
        int id = menu.containerId;

        // 1. empty the grid back into the inventory
        for (var slot : menu.getInputGridSlots()) {
            if (slot.hasItem()) mc.gameMode.handleContainerInput(id, slot.index, 0, ContainerInput.QUICK_MOVE, player);
        }
        for (var slot : menu.getInputGridSlots()) {
            if (slot.hasItem()) {
                player.sendOverlayMessage(ShelfGui.text("transfer.full"));
                return false;
            }
        }

        // 2. choose one item type per ingredient and how many crafts we can afford
        var stock = stock(menu, false);
        var chosen = new ArrayList<ItemStack>();
        for (var placement : placements) {
            var picked = take(stock, recipe.ingredients().get(placement.ingredient()), 1);
            if (picked == null) return false;
            chosen.add(picked.type);
        }
        int sets = 1;
        if (all) {
            sets = 64;
            for (int i = 0; i < placements.size(); i++) {
                var type = chosen.get(i);
                int uses = 0, have = 0;
                for (var t : chosen) if (ItemStack.isSameItemSameComponents(t, type)) uses++;
                for (var s : stock(menu, false)) if (ItemStack.isSameItemSameComponents(s.type, type)) have = s.count;
                sets = Math.min(sets, Math.min(have / uses, Math.min(type.getMaxStackSize(), placements.get(i).target().getMaxStackSize())));
            }
            sets = Math.max(1, sets);
        }

        // 3. carry items from inventory slots into the grid
        for (int i = 0; i < placements.size(); i++) {
            var target = placements.get(i).target();
            var type = chosen.get(i);
            int need = sets;
            while (need > 0) {
                Slot source = null;
                for (var slot : menu.slots) {
                    if (slot.container instanceof Inventory && slot.getContainerSlot() < Inventory.INVENTORY_SIZE
                            && ItemStack.isSameItemSameComponents(slot.getItem(), type)) {
                        source = slot;
                        break;
                    }
                }
                if (source == null) return true;
                mc.gameMode.handleContainerInput(id, source.index, 0, ContainerInput.PICKUP, player);
                int carried = menu.getCarried().getCount();
                if (carried <= need) {
                    mc.gameMode.handleContainerInput(id, target.index, 0, ContainerInput.PICKUP, player);
                    need -= carried;
                } else {
                    for (int n = 0; n < need; n++) mc.gameMode.handleContainerInput(id, target.index, 1, ContainerInput.PICKUP, player);
                    need = 0;
                }
                if (!menu.getCarried().isEmpty()) mc.gameMode.handleContainerInput(id, source.index, 0, ContainerInput.PICKUP, player);
                if (!menu.getCarried().isEmpty()) return true; // something odd happened: stop, never lose items
            }
        }
        return true;
    }
}
