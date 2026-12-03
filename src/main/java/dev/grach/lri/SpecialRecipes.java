package dev.grach.lri;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.*;

import java.util.ArrayList;
import java.util.List;

final class SpecialRecipes {
    private SpecialRecipes() {}

    static List<RecipeIndex.Recipe> expand(Recipe<?> recipe, RegistryOps<JsonElement> ops, JsonObject definition) {
        if (recipe instanceof BrewingRecipe brewing) {
            var input = RecipeVariants.brewingOptions(brewing.getInput());
            var reagent = RecipeVariants.brewingOptions(brewing.getReagent());
            if (input.isEmpty() || reagent.isEmpty()) return List.of();
            return List.of(new RecipeIndex.Recipe(RecipeIndex.Kind.BREWING, 2, 1, List.of(input, reagent),
                    List.of(brewing.getOutput().create()), List.of(Items.BREWING_STAND.getDefaultInstance()), 0));
        }
        if (recipe instanceof RepairItemRecipe) {
            var repairs = new ArrayList<RecipeIndex.Recipe>();
            for (var item : BuiltInRegistries.ITEM) {
                var repaired = item.getDefaultInstance();
                if (!repaired.isDamageableItem()) continue;
                var damaged = repaired.copy();
                damaged.setDamageValue(Math.max(1, damaged.getMaxDamage() / 2));
                repairs.add(craft(repaired, List.of(List.of(damaged), List.of(damaged))));
            }
            return repairs;
        }
        if (!(recipe instanceof FireworkRocketRecipe || recipe instanceof FireworkStarRecipe
                || recipe instanceof FireworkStarFadeRecipe || recipe instanceof DecoratedPotRecipe
                || recipe instanceof ShieldDecorationRecipe || recipe instanceof BookCloningRecipe
                || recipe instanceof BannerDuplicateRecipe || recipe instanceof MapExtendingRecipe)) return List.of();

        if (definition == null) definition = Recipe.DIRECT_CODEC.encodeStart(ops, recipe).getOrThrow().getAsJsonObject();
        var fields = new Fields(ops, definition);
        if (recipe instanceof MapExtendingRecipe) {
            var maps = fields.slot("map");
            var paper = fields.slot("material");
            var transmute = TransmuteResult.CODEC.parse(ops, definition.get("result")).getOrThrow();
            var results = maps.stream().map(map -> transmute.resolve(map.typeHolder()).create()).toList();
            return List.of(shaped(results, List.of(paper, paper, paper, paper, maps, paper, paper, paper, paper)));
        }
        ItemStack result = ItemStackTemplate.CODEC.parse(ops, definition.get("result")).getOrThrow().create();
        return switch (recipe) {
            case BookCloningRecipe ignored -> List.of(craft(result, fields.slots("source", "material")));
            case ShieldDecorationRecipe ignored -> List.of(craft(result, fields.slots("target", "banner")));
            case BannerDuplicateRecipe ignored -> fields.slot("banner").stream()
                    .map(banner -> craft(banner, List.of(List.of(banner), List.of(banner)))).toList();
            case DecoratedPotRecipe ignored -> List.of(shaped(List.of(result), List.of(List.of(), fields.slot("back"), List.of(),
                    fields.slot("left"), List.of(), fields.slot("right"), List.of(), fields.slot("front"), List.of())));
            case FireworkStarFadeRecipe ignored -> List.of(craft(result, fields.slots("target", "dye")));
            case FireworkRocketRecipe rocket -> rockets(rocket, fields);
            case FireworkStarRecipe star -> stars(star, fields);
            default -> List.of();
        };
    }

    private static List<RecipeIndex.Recipe> rockets(FireworkRocketRecipe recipe, Fields fields) {
        var variants = new ArrayList<RecipeIndex.Recipe>(6);
        for (int fuel = 1; fuel <= 3; fuel++) {
            var slots = new ArrayList<List<ItemStack>>();
            slots.add(fields.slot("shell"));
            for (int i = 0; i < fuel; i++) slots.add(fields.slot("fuel"));
            variants.add(example(recipe, slots));
            slots.add(fields.slot("star"));
            variants.add(example(recipe, slots));
        }
        return variants;
    }

    private static List<RecipeIndex.Recipe> stars(FireworkStarRecipe recipe, Fields fields) {
        var result = new ArrayList<RecipeIndex.Recipe>();
        var basics = fields.slots("fuel", "dye");
        result.add(example(recipe, basics));
        for (var modifier : fields.slots("trail", "twinkle")) {
            result.add(example(recipe, List.of(basics.get(0), basics.get(1), modifier)));
        }
        for (var shape : fields.definition().getAsJsonObject("shapes").entrySet()) {
            result.add(example(recipe, List.of(basics.get(0), basics.get(1), fields.ingredient(shape.getValue()))));
        }
        return result;
    }

    private static RecipeIndex.Recipe example(CraftingRecipe recipe, List<List<ItemStack>> slots) {
        var samples = slots.stream().map(slot -> slot.isEmpty() ? ItemStack.EMPTY : slot.getFirst()).toList();
        return craft(recipe.assemble(CraftingInput.of(samples.size(), 1, samples)), List.copyOf(slots));
    }

    private static RecipeIndex.Recipe craft(ItemStack result, List<List<ItemStack>> slots) {
        return new RecipeIndex.Recipe(RecipeIndex.Kind.SHAPELESS, 3, 3, slots, List.of(result),
                List.of(Items.CRAFTING_TABLE.getDefaultInstance()), 0);
    }

    private static RecipeIndex.Recipe shaped(List<ItemStack> results, List<List<ItemStack>> slots) {
        return new RecipeIndex.Recipe(RecipeIndex.Kind.SHAPED, 3, 3, slots, results,
                List.of(Items.CRAFTING_TABLE.getDefaultInstance()), 0);
    }

    private record Fields(RegistryOps<JsonElement> ops, JsonObject definition) {
        List<List<ItemStack>> slots(String... names) {
            return java.util.Arrays.stream(names).map(this::slot).toList();
        }

        List<ItemStack> slot(String name) { return ingredient(definition.get(name)); }

        List<ItemStack> ingredient(JsonElement json) {
            return Ingredient.CODEC.parse(ops, json).getOrThrow().items()
                    .map(holder -> holder.value().getDefaultInstance()).toList();
        }
    }
}

