package dev.grach.lri;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Bookmarks, like JEI: whole items or one exact pinned recipe. Recipes are stored by a stable text key
 * (kind + slots + result), because recipe objects are rebuilt whenever the index reloads.
 */
final class Favorites {
    record Entry(ItemStack stack, String recipeKey) {
        boolean isRecipe() { return recipeKey != null; }

        RecipeIndex.Recipe recipe() {
            if (recipeKey == null) return null;
            for (var recipe : LriClient.RECIPES.forItem(stack, false)) {
                if (recipeKey.equals(key(recipe))) return recipe;
            }
            return null;
        }
    }

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("lri_favorites.json");
    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static boolean loaded;
    private static int version;

    private Favorites() {}

    static List<Entry> entries() {
        ensureLoaded();
        return ENTRIES;
    }

    /** Changes every time the list changes, so panels can cheaply notice. */
    static int version() { return version; }

    static String key(RecipeIndex.Recipe recipe) {
        var key = new StringBuilder().append(recipe.kind()).append('|').append(recipe.columns()).append('x').append(recipe.rows());
        for (var slot : recipe.ingredients()) {
            key.append('|');
            for (int i = 0; i < Math.min(slot.size(), 4); i++) key.append(i == 0 ? "" : ",").append(id(slot.get(i)));
        }
        key.append("|=");
        if (!recipe.result().isEmpty()) key.append(id(recipe.result().getFirst())).append('*').append(recipe.result().getFirst().getCount());
        return key.toString();
    }

    private static String id(ItemStack stack) {
        return stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    static int indexOf(ItemStack stack, String recipeKey) {
        var list = entries();
        for (int i = 0; i < list.size(); i++) {
            var entry = list.get(i);
            if (java.util.Objects.equals(entry.recipeKey(), recipeKey) && ItemStack.isSameItemSameComponents(entry.stack(), stack)) return i;
        }
        return -1;
    }

    static boolean hasRecipe(ItemStack result, RecipeIndex.Recipe recipe) { return indexOf(result, key(recipe)) >= 0; }
    static boolean hasItem(ItemStack stack) { return indexOf(stack, null) >= 0; }

    /** Returns true if the entry is now a favorite. */
    static boolean toggleRecipe(ItemStack result, RecipeIndex.Recipe recipe) { return toggle(result, key(recipe)); }
    static boolean toggleItem(ItemStack stack) { return toggle(stack, null); }

    private static boolean toggle(ItemStack stack, String recipeKey) {
        if (stack.isEmpty()) return false;
        int index = indexOf(stack, recipeKey);
        if (index >= 0) {
            ENTRIES.remove(index);
            changed();
            return false;
        }
        ENTRIES.add(new Entry(stack.copyWithCount(1), recipeKey));
        changed();
        return true;
    }

    static void remove(int index) {
        if (index < 0 || index >= entries().size()) return;
        ENTRIES.remove(index);
        changed();
    }

    static void move(int from, int to) {
        var list = entries();
        if (from < 0 || from >= list.size() || to < 0 || to >= list.size() || from == to) return;
        list.add(to, list.remove(from));
        changed();
    }

    private static void changed() {
        version++;
        save();
    }

    private static RegistryOps<com.google.gson.JsonElement> ops() {
        var level = Minecraft.getInstance().level;
        return level == null ? null : RegistryOps.create(JsonOps.INSTANCE, level.registryAccess());
    }

    /** Items need registries to decode, so the file is read the first time a world is open. */
    private static void ensureLoaded() {
        if (loaded) return;
        var ops = ops();
        if (ops == null) return;
        loaded = true;
        if (!Files.exists(FILE)) return;
        try {
            var root = JsonParser.parseString(Files.readString(FILE)).getAsJsonArray();
            for (var element : root) {
                var object = element.getAsJsonObject();
                var stack = ItemStack.CODEC.parse(ops, object.get("item")).result().orElse(ItemStack.EMPTY);
                if (stack.isEmpty()) continue;
                String recipe = object.has("recipe") ? object.get("recipe").getAsString() : null;
                ENTRIES.add(new Entry(stack, recipe));
            }
            version++;
        } catch (Exception error) {
            Lri.LOG.warn("Could not read {}", FILE, error);
        }
    }

    private static void save() {
        var ops = ops();
        if (ops == null) return;
        var root = new JsonArray();
        for (var entry : ENTRIES) {
            var json = ItemStack.CODEC.encodeStart(ops, entry.stack()).result();
            if (json.isEmpty()) continue;
            var object = new JsonObject();
            object.add("item", json.get());
            if (entry.recipeKey() != null) object.addProperty("recipe", entry.recipeKey());
            root.add(object);
        }
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(root));
        } catch (Exception error) {
            Lri.LOG.warn("Could not save {}", FILE, error);
        }
    }
}
