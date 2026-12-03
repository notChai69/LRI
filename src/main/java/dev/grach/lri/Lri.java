package dev.grach.lri;

import com.mojang.logging.LogUtils;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.recipe.v1.sync.RecipeSynchronization;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;

public final class Lri implements ModInitializer {
    static final String ID = "lri";
    static final Logger LOG = LogUtils.getLogger();

    @Override
    public void onInitialize() {
        for (var serializer : BuiltInRegistries.RECIPE_SERIALIZER) {
            if (BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer).getNamespace().equals("minecraft")) {
                RecipeSynchronization.synchronizeRecipeSerializer(serializer);
            }
        }
    }
}

