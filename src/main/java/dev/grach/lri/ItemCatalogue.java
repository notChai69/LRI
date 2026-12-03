package dev.grach.lri;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

final class ItemCatalogue {
    record Entry(ItemStack stack, String text) {}
    record Snapshot(List<Entry> entries, ItemSearch search) {}

    private static final long SLICE_NS = 1_000_000;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("Lri search index").daemon().factory());
    private Language language;
    private ClientPacketListener connection;
    private int registrySize = -1;
    private Iterator<Item> remaining;
    private ArrayList<Entry> entries;
    private CompletableFuture<Snapshot> pending;
    private Snapshot snapshot;

    Snapshot snapshot() {
        return snapshot;
    }

    void tick(Minecraft mc) {
        var activeConnection = mc.getConnection();
        if (activeConnection != connection) {
            connection = activeConnection;
            remaining = null;
            entries = null;
            pending = null;
            snapshot = null;
            registrySize = -1;
        }
        if (activeConnection == null || mc.level == null || mc.player == null) return;
        var current = Language.getInstance();
        int size = BuiltInRegistries.ITEM.size();
        if (language != current || size != registrySize) {
            language = current;
            registrySize = size;
            remaining = BuiltInRegistries.ITEM.iterator();
            entries = new ArrayList<>(size);
            pending = null;
            snapshot = null;
        }
        if (remaining != null) {
            long deadline = System.nanoTime() + SLICE_NS;
            do {
                Item item = remaining.next();
                if (item != Items.AIR) {
                    ItemStack stack = item.getDefaultInstance();
                    var id = BuiltInRegistries.ITEM.getKey(item);
                    String text = ItemSearch.normalize(stack.getHoverName().getString() + " " + id).replace('_', ' ');
                    entries.add(new Entry(stack, text));
                    if (RecipeVariants.hasPotions(item)) {
                        for (var potion : RecipeVariants.potionStacks(item)) {
                            var key = RecipeVariants.key(potion);
                            String potionId = key == null ? "" : key.potion().unwrapKey().map(k -> k.identifier().toString()).orElse("");
                            String potionText = ItemSearch.normalize(potion.getHoverName().getString() + " " + id + " " + potionId).replace('_', ' ');
                            entries.add(new Entry(potion, potionText));
                        }
                    }
                }
            } while (remaining.hasNext() && System.nanoTime() < deadline);
            if (!remaining.hasNext()) {
                var captured = entries;
                remaining = null;
                entries = null;
                pending = CompletableFuture.supplyAsync(() -> {
                    var texts = captured.stream().map(Entry::text).toArray(String[]::new);
                    return new Snapshot(captured, new ItemSearch(texts));
                }, worker);
            }
        }
        if (pending != null && pending.isDone()) {
            try {
                snapshot = pending.join();
            } catch (java.util.concurrent.CompletionException error) {
                Lri.LOG.error("Could not index items", error);
            }
            pending = null;
        }
    }

    void stop() {
        worker.shutdownNow();
    }
}

