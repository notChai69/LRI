package dev.grach.lri;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SelectableRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.item.crafting.display.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

final class RecipeIndex {
    private static final long SLICE_NS = 1_000_000;
    private static final SlotDisplay STONECUTTER = new SlotDisplay.ItemSlotDisplay(Items.STONECUTTER.builtInRegistryHolder());

    enum Kind { SHAPED, SHAPELESS, COOKING, STONECUTTING, SMITHING, BREWING }

    record Recipe(Kind kind, int columns, int rows, List<List<ItemStack>> ingredients, List<ItemStack> result,
                  List<ItemStack> station, int ticks) {}

    private ClientPacketListener connection;
    private Object synchronizedSource;
    private List<RecipeCollection> bookSource;
    private SelectableRecipe.SingleInputSet<StonecutterRecipe> stonecutterSource;
    private CompletableFuture<List<VanillaRecipeSource.Definition>> vanillaDefinitions;
    private List<Recipe> vanillaCache;
    private Build building;
    private Build published;
    private int delay;
    private boolean dirty;

    boolean ready() { return published != null; }
    boolean partial() { return published != null && published.partial; }
    int size() { return published == null ? 0 : published.count; }

    void invalidate() {
        vanillaCache = null;
        schedule();
    }

    private void schedule() {
        building = null;
        delay = 3;
        dirty = true;
    }

    List<Recipe> forItem(ItemStack stack, boolean uses) {
        if (published == null || stack.isEmpty()) return List.of();
        var key = RecipeVariants.key(stack);
        if (key != null) return (uses ? published.potionInputs : published.potionResults).getOrDefault(key, List.of());
        return (uses ? published.byIngredient : published.byResult)
                .getOrDefault(BuiltInRegistries.ITEM.getId(stack.getItem()), List.of());
    }

    void tick(Minecraft mc) { tick(mc, true); }

    void tick(Minecraft mc, boolean useSync) {
        var current = mc.getConnection();
        if (current != connection) {
            connection = current;
            synchronizedSource = null;
            bookSource = null;
            stonecutterSource = null;
            vanillaCache = null;
            building = published = null;
            schedule();
        }
        if (current == null || mc.level == null || mc.player == null) return;

        var synced = current.recipes().getSynchronizedRecipes();
        var definitions = useSync ? synced.recipes() : List.<RecipeHolder<?>>of();
        boolean partial = definitions.isEmpty();
        var book = partial ? mc.player.getRecipeBook().getCollections() : null;
        var stonecutting = partial ? current.recipes().stonecutterRecipes() : null;
        if (synced != synchronizedSource || book != bookSource || stonecutting != stonecutterSource) {
            synchronizedSource = synced;
            bookSource = book;
            stonecutterSource = stonecutting;
            schedule();
        }
        if (partial && vanillaDefinitions == null) {
            vanillaDefinitions = VanillaRecipeSource.load().exceptionally(error -> {
                Lri.LOG.warn("Could not load built-in Minecraft recipes", error);
                return List.of();
            });
        }
        if (delay > 0) delay--;
        if (delay == 0 && dirty && building == null && (!partial || vanillaDefinitions.isDone())) {
            Stream<RecipeDisplay> displays = partial
                    ? Stream.concat(book.stream().flatMap(collection -> collection.getRecipes().stream().map(RecipeDisplayEntry::display)),
                            stonecutting.entries().stream().map(entry -> new StonecutterRecipeDisplay(
                                    entry.input().display(), entry.recipe().optionDisplay(), STONECUTTER)))
                    : Stream.empty();
            var vanilla = partial && vanillaCache == null ? vanillaDefinitions.join() : List.<VanillaRecipeSource.Definition>of();
            building = new Build(displays.iterator(), definitions.iterator(), vanilla.iterator(),
                    partial && vanillaCache != null ? vanillaCache : List.of(),
                    SlotDisplayContext.fromLevel(mc.level), RegistryOps.create(JsonOps.INSTANCE, mc.level.registryAccess()),
                    mc.level.enabledFeatures(), partial);
        }
        if (building != null && building.step()) {
            if (partial && vanillaCache == null) vanillaCache = List.copyOf(building.resolvedVanilla);
            published = building;
            building = null;
            dirty = false;
        }
    }

    private record StackKey(ItemStack stack) {
        @Override public boolean equals(Object obj) {
            return obj instanceof StackKey other && ItemStack.matches(stack, other.stack);
        }
        @Override public int hashCode() {
            return 31 * ItemStack.hashItemAndComponents(stack) + stack.getCount();
        }
    }

    private record DisplayKey(Kind kind, int columns, int rows, List<List<StackKey>> inputs, List<StackKey> results,
                              List<StackKey> stations, int ticks) {
        static DisplayKey of(Recipe recipe) {
            return new DisplayKey(recipe.kind(), recipe.columns(), recipe.rows(),
                    recipe.ingredients().stream().map(DisplayKey::keys).toList(), keys(recipe.result()), keys(recipe.station()), recipe.ticks());
        }
        private static List<StackKey> keys(List<ItemStack> stacks) { return stacks.stream().map(StackKey::new).toList(); }
    }

    private static final class Build {
        private Iterator<RecipeDisplay> displays;
        private Iterator<RecipeHolder<?>> definitions;
        private Iterator<VanillaRecipeSource.Definition> vanilla;
        private Iterator<Recipe> cachedVanilla;
        private ContextMap context;
        private RegistryOps<JsonElement> ops;
        private final FeatureFlagSet features;
        private final boolean partial;
        private final ArrayList<Recipe> resolvedVanilla = new ArrayList<>();
        private Set<DisplayKey> seen;
        private final Int2ObjectOpenHashMap<List<Recipe>> byIngredient = new Int2ObjectOpenHashMap<>();
        private final Int2ObjectOpenHashMap<List<Recipe>> byResult = new Int2ObjectOpenHashMap<>();
        private final Map<RecipeVariants.PotionKey, List<Recipe>> potionInputs = new HashMap<>();
        private final Map<RecipeVariants.PotionKey, List<Recipe>> potionResults = new HashMap<>();
        private final HashMap<SlotDisplay, List<ItemStack>> reusableSlots = new HashMap<>();
        private int count;
        private final Set<String> logged = new HashSet<>();

        Build(Iterator<RecipeDisplay> displays, Iterator<RecipeHolder<?>> definitions,
              Iterator<VanillaRecipeSource.Definition> vanilla, List<Recipe> cachedVanilla,
              ContextMap context, RegistryOps<JsonElement> ops, FeatureFlagSet features, boolean partial) {
            this.displays = displays;
            this.definitions = definitions;
            this.vanilla = vanilla;
            this.cachedVanilla = cachedVanilla.iterator();
            this.context = context;
            this.ops = ops;
            this.features = features;
            this.partial = partial;
            if (partial) seen = new HashSet<>();
        }

        boolean step() {
            long deadline = System.nanoTime() + SLICE_NS;
            do {
                String source = "server recipe book";
                try {
                    if (displays.hasNext()) {
                        publish(resolve(displays.next()));
                    } else if (definitions.hasNext()) {
                        var holder = definitions.next();
                        source = holder.id().identifier().toString();
                        addDefinition(holder.value(), null);
                    } else if (cachedVanilla.hasNext()) {
                        publish(cachedVanilla.next());
                    } else if (vanilla.hasNext()) {
                        var file = vanilla.next();
                        source = file.file().toString();
                        var recipe = net.minecraft.world.item.crafting.Recipe.DIRECT_CODEC.parse(ops, file.json()).getOrThrow();
                        addDefinition(recipe, file.json());
                    } else {
                        displays = null;
                        definitions = null;
                        vanilla = null;
                        cachedVanilla = null;
                        context = null;
                        ops = null;
                        seen = null;
                        reusableSlots.clear();
                        return true;
                    }
                } catch (RuntimeException error) {
                    if (logged.size() < 5 && logged.add(source)) Lri.LOG.warn("Could not display recipe {}", source, error);
                }
            } while (System.nanoTime() < deadline);
            return false;
        }

        private void addDefinition(net.minecraft.world.item.crafting.Recipe<?> recipe, JsonElement json) {
            var displays = recipe.display();
            if (displays.isEmpty()) {
                for (var special : SpecialRecipes.expand(recipe, ops, json == null ? null : json.getAsJsonObject())) {
                    append(special, json != null);
                }
            } else {
                for (var display : displays) append(resolve(display), json != null);
            }
        }

        private void append(Recipe recipe, boolean local) {
            if (recipe == null || recipe.result().stream().allMatch(ItemStack::isEmpty)) return;
            if (local) resolvedVanilla.add(recipe);
            publish(recipe);
        }

        private void publish(Recipe recipe) {
            if (recipe == null || seen != null && !seen.add(DisplayKey.of(recipe))) return;
            for (var slot : recipe.ingredients()) add(slot, byIngredient, potionInputs, recipe);
            add(recipe.result(), byResult, potionResults, recipe);
            count++;
        }

        private static void add(List<ItemStack> stacks, Int2ObjectOpenHashMap<List<Recipe>> index,
                                Map<RecipeVariants.PotionKey, List<Recipe>> potions, Recipe recipe) {
            for (var stack : stacks) {
                if (stack.isEmpty()) continue;
                int id = BuiltInRegistries.ITEM.getId(stack.getItem());
                appendOnce(index.computeIfAbsent(id, ignored -> new ArrayList<>(1)), recipe);
                var key = RecipeVariants.key(stack);
                if (key != null) appendOnce(potions.computeIfAbsent(key, ignored -> new ArrayList<>(1)), recipe);
            }
        }

        private static void appendOnce(List<Recipe> matches, Recipe recipe) {
            if (matches.isEmpty() || matches.getLast() != recipe) matches.add(recipe);
        }

        private Recipe resolve(RecipeDisplay display) {
            if (!display.isEnabled(features)) return null;
            List<ItemStack> result = resolveSlot(display.result());
            if (result.isEmpty()) return null;
            List<ItemStack> station = resolveSlot(display.craftingStation());
            return switch (display) {
                case ShapedCraftingRecipeDisplay shaped -> new Recipe(Kind.SHAPED, shaped.width(), shaped.height(),
                        resolveSlots(shaped.ingredients()), result, station, 0);
                case ShapelessCraftingRecipeDisplay shapeless -> new Recipe(Kind.SHAPELESS, 3, 3,
                        resolveSlots(shapeless.ingredients()), result, station, 0);
                case FurnaceRecipeDisplay furnace -> new Recipe(Kind.COOKING, 1, 1,
                        List.of(resolveSlot(furnace.ingredient())), result, station, furnace.duration());
                case StonecutterRecipeDisplay stonecutter -> new Recipe(Kind.STONECUTTING, 1, 1,
                        List.of(resolveSlot(stonecutter.input())), result, station, 0);
                case SmithingRecipeDisplay smithing -> new Recipe(Kind.SMITHING, 3, 1,
                        resolveSlots(List.of(smithing.template(), smithing.base(), smithing.addition())), result, station, 0);
                default -> null;
            };
        }

        private List<List<ItemStack>> resolveSlots(List<SlotDisplay> slots) {
            return slots.stream().map(this::resolveSlot).toList();
        }

        private List<ItemStack> resolveSlot(SlotDisplay slot) {
            if (slot instanceof SlotDisplay.ItemSlotDisplay || slot instanceof SlotDisplay.TagSlotDisplay) {
                return reusableSlots.computeIfAbsent(slot, key -> key.resolveForStacks(context));
            }
            return slot.resolveForStacks(context);
        }
    }
}

