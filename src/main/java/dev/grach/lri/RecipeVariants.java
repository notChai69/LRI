package dev.grach.lri;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.crafting.PotionIngredient;

import java.util.List;

final class RecipeVariants {
    record PotionKey(Item item, Holder<Potion> potion) {}

    private RecipeVariants() {}

    static boolean hasPotions(Item item) {
        return item == Items.POTION || item == Items.SPLASH_POTION || item == Items.LINGERING_POTION || item == Items.TIPPED_ARROW;
    }

    static List<ItemStack> potionStacks(Item item) {
        return BuiltInRegistries.POTION.listElements().map(holder -> PotionContents.createItemStack(item, holder)).toList();
    }

    static List<ItemStack> brewingOptions(PotionIngredient ingredient) {
        return ingredient.ingredient().items().flatMap(holder -> {
            var item = holder.value();
            if (ingredient.potions().isEmpty()) return java.util.stream.Stream.of(item.getDefaultInstance());
            var selected = ingredient.potions().orElseThrow().potions();
            var candidates = selected.isPresent() ? selected.get().stream() : BuiltInRegistries.POTION.listElements();
            return candidates.map(potion -> PotionContents.createItemStack(item, potion)).filter(ingredient);
        }).toList();
    }

    static PotionKey key(ItemStack stack) {
        if (!hasPotions(stack.getItem())) return null;
        var contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null || contents.potion().isEmpty()) return null;
        return new PotionKey(stack.getItem(), contents.potion().get());
    }
}

