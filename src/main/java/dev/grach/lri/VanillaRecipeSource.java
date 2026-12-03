package dev.grach.lri;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class VanillaRecipeSource {
    record Definition(Identifier file, JsonElement json) {}

    private VanillaRecipeSource() {}

    static CompletableFuture<List<Definition>> load() {
        return CompletableFuture.supplyAsync(() -> {
            var pack = ServerPacksSource.createVanillaPackSource().fullResources();
            try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
                var files = resources.listResources("recipe", id ->
                        id.getNamespace().equals("minecraft") && id.getPath().endsWith(".json"));
                var definitions = new ArrayList<Definition>(files.size());
                files.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).forEach(entry -> {
                    try (var reader = entry.getValue().openAsReader()) {
                        definitions.add(new Definition(entry.getKey(), JsonParser.parseReader(reader)));
                    } catch (IOException | RuntimeException error) {
                        Lri.LOG.warn("Could not read vanilla recipe {}", entry.getKey(), error);
                    }
                });
                return List.copyOf(definitions);
            }
        });
    }
}

