package dev.grach.lri;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * "How to get it" for items without a crafting recipe. Built from the vanilla data pack (loot tables with their
 * conditions and chances, villager trades) plus hand-written facts the data doesn't contain (mob equipment, notes).
 */
final class ObtainIndex {
    enum Kind { NOTE, MOB, EQUIPMENT, BLOCK, HARVEST, TRADE, CHEST, ARCHAEOLOGY, FISHING, TRIAL, OTHER }

    /** One way to get an item. entity != null → draw the mob model, otherwise draw icon. */
    record Source(Kind kind, Component name, Component detail, ItemStack icon, EntityType<?> entity) {}

    /** A drop inside a table: chance (0..1, or -1 unknown) and condition codes. */
    private record Drop(double chance, List<String> conditions) {}

    private record Table(Map<String, Drop> drops, Set<String> refs) {}

    private record Trade(String profession, String level, String item, int count, String wants, int price) {}

    private record Raw(Map<String, Table> tables, List<Trade> trades) {}

    private static final Set<String> CREATIVE_ONLY = Set.of("command_block", "chain_command_block", "repeating_command_block",
            "command_block_minecart", "structure_block", "structure_void", "jigsaw", "barrier", "light", "debug_stick",
            "knowledge_book", "test_block", "test_instance_block", "petrified_oak_slab");
    private static final Set<String> NOTES = Set.of(
            "elytra",
            "dragon_egg",
            "dragon_head",
            "dragon_breath",
            "experience_bottle",
            "honey_bottle",
            "milk_bucket",
            "water_bucket",
            "lava_bucket",
            "powder_snow_bucket",
            "enchanted_book",
            "goat_horn",
            "ominous_bottle",
            "filled_map",
            "bell",
            "budding_amethyst",
            "bedrock",
            "end_portal_frame",
            "reinforced_deepslate",
            "spawner",
            "trial_spawner",
            "vault",
            "frogspawn",
            "turtle_egg",
            "farmland",
            "dirt_path",
            "chorus_plant",
            "player_head",
            "suspicious_sand",
            "suspicious_gravel",
            "written_book",
            "sniffer_egg",
            "potion",
            "splash_potion",
            "lingering_potion",
            "heavy_core",
            "cobweb",
            "pufferfish_bucket",
            "salmon_bucket",
            "cod_bucket",
            "tropical_fish_bucket",
            "axolotl_bucket",
            "tadpole_bucket",
            "pointed_dripstone",
            "amethyst_shard",
            "disc_fragment_5",
            "trident",
            "egg",
            "blue_egg",
            "brown_egg",
            "glow_berries",
            "honeycomb",
            "resin_clump",
            "dried_ghast");

    /** Items mobs spawn holding or wearing; dropped on death (better with Looting). Not part of loot tables. */
    private static final Map<String, List<String>> EQUIPMENT = Map.ofEntries(
            Map.entry("trident", List.of("drowned")),
            Map.entry("fishing_rod", List.of("drowned")),
            Map.entry("nautilus_shell", List.of("drowned")),
            Map.entry("bow", List.of("skeleton", "stray", "bogged", "parched")),
            Map.entry("crossbow", List.of("pillager", "piglin")),
            Map.entry("golden_sword", List.of("piglin", "zombified_piglin")),
            Map.entry("golden_axe", List.of("piglin_brute")),
            Map.entry("iron_axe", List.of("vindicator")),
            Map.entry("stone_sword", List.of("wither_skeleton")),
            Map.entry("iron_sword", List.of("zombie", "husk", "zombie_villager", "vex")),
            Map.entry("iron_shovel", List.of("zombie", "husk", "zombie_villager")),
            Map.entry("iron_spear", List.of("zombie", "husk")),
            Map.entry("copper_spear", List.of("zombie", "husk")),
            Map.entry("chainmail_helmet", List.of("zombie", "husk", "skeleton", "stray", "zombie_villager", "zombified_piglin")),
            Map.entry("chainmail_chestplate", List.of("zombie", "husk", "skeleton", "stray", "zombie_villager", "zombified_piglin")),
            Map.entry("chainmail_leggings", List.of("zombie", "husk", "skeleton", "stray", "zombie_villager", "zombified_piglin")),
            Map.entry("chainmail_boots", List.of("zombie", "husk", "skeleton", "stray", "zombie_villager", "zombified_piglin")),
            Map.entry("golden_helmet", List.of("piglin", "zombie", "skeleton")),
            Map.entry("golden_chestplate", List.of("piglin", "zombie", "skeleton")),
            Map.entry("golden_leggings", List.of("piglin", "zombie", "skeleton")),
            Map.entry("golden_boots", List.of("piglin", "zombie", "skeleton")),
            Map.entry("iron_helmet", List.of("zombie", "skeleton")),
            Map.entry("diamond_helmet", List.of("zombie", "skeleton")),
            Map.entry("leather_helmet", List.of("zombie", "skeleton")));

    private CompletableFuture<Raw> raw;
    private Level builtFor;
    private Map<Item, List<Source>> byItem = Map.of();

    void preload() {
        if (raw == null) raw = CompletableFuture.supplyAsync(ObtainIndex::load).exceptionally(error -> {
            Lri.LOG.warn("Could not load loot tables", error);
            return new Raw(Map.of(), List.of());
        });
    }

    boolean ready() { return raw != null && raw.isDone(); }

    void invalidate() { builtFor = null; }

    List<Source> forItem(ItemStack stack) {
        preload();
        var mc = Minecraft.getInstance();
        if (!raw.isDone() || mc.level == null || stack.isEmpty()) return List.of();
        if (builtFor != mc.level) {
            builtFor = mc.level;
            byItem = build(raw.join());
        }
        var item = stack.getItem();
        var found = new ArrayList<Source>();
        String id = BuiltInRegistries.ITEM.getKey(item).getPath();
        if (CREATIVE_ONLY.contains(id) || id.endsWith("_spawn_egg")) {
            found.add(note("creative"));
        } else if (NOTES.contains(id) && net.minecraft.locale.Language.getInstance().has("lri.how.item." + id)) {
            found.add(note("item." + id));
        }
        found.addAll(byItem.getOrDefault(item, List.of()));
        if (found.isEmpty()) found.add(note(item instanceof net.minecraft.world.item.BlockItem ? "world" : "creative"));
        return found;
    }

    private static Source note(String key) {
        return new Source(Kind.NOTE, Component.translatableWithFallback("lri.how." + key, ""), null, ItemStack.EMPTY, null);
    }

    // ---- loading (worker thread) ----

    private static Raw load() {
        var pack = ServerPacksSource.createVanillaPackSource().fullResources();
        var tables = new HashMap<String, Table>();
        var trades = new ArrayList<Trade>();
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(pack))) {
            for (var entry : resources.listResources("loot_table", id -> id.getPath().endsWith(".json")).entrySet()) {
                var path = entry.getKey().getPath();
                var name = path.substring("loot_table/".length(), path.length() - ".json".length());
                try (var reader = entry.getValue().openAsReader()) {
                    var table = new Table(new LinkedHashMap<>(), new LinkedHashSet<>());
                    var json = JsonParser.parseReader(reader).getAsJsonObject();
                    for (var pool : array(json.get("pools"))) {
                        var p = pool.getAsJsonObject();
                        var conditions = new ArrayList<String>();
                        double chance = conditions(p, conditions);
                        entries(array(p.get("entries")), average(p.get("rolls")), conditions, chance, table);
                    }
                    tables.put(name, table);
                } catch (Exception error) {
                    Lri.LOG.warn("Could not read loot table {}", name, error);
                }
            }
            for (var entry : resources.listResources("villager_trade", id -> id.getPath().endsWith(".json")).entrySet()) {
                var path = entry.getKey().getPath().substring("villager_trade/".length()).replace(".json", "").split("/");
                if (!entry.getKey().getNamespace().equals("minecraft")) continue;
                try (var reader = entry.getValue().openAsReader()) {
                    var json = JsonParser.parseReader(reader).getAsJsonObject();
                    var gives = json.getAsJsonObject("gives");
                    var wants = json.getAsJsonObject("wants");
                    if (gives == null || wants == null) continue;
                    trades.add(new Trade(path[0], path.length > 2 ? path[1] : "", strip(gives.get("id").getAsString()),
                            gives.has("count") ? gives.get("count").getAsInt() : 1, strip(wants.get("id").getAsString()),
                            wants.has("count") ? wants.get("count").getAsInt() : 1));
                } catch (Exception error) {
                    Lri.LOG.warn("Could not read trade {}", entry.getKey(), error);
                }
            }
        }
        return new Raw(tables, trades);
    }

    private static List<JsonElement> array(JsonElement json) {
        if (json == null) return List.of();
        if (json.isJsonArray()) {
            var out = new ArrayList<JsonElement>();
            json.getAsJsonArray().forEach(out::add);
            return out;
        }
        return List.of(json);
    }

    private static double average(JsonElement rolls) {
        if (rolls == null) return 1;
        if (rolls.isJsonPrimitive()) return rolls.getAsDouble();
        var o = rolls.getAsJsonObject();
        if (o.has("min") && o.has("max") && o.get("min").isJsonPrimitive() && o.get("max").isJsonPrimitive()) {
            return (o.get("min").getAsDouble() + o.get("max").getAsDouble()) / 2;
        }
        if (o.has("value") && o.get("value").isJsonPrimitive()) return o.get("value").getAsDouble();
        return 1;
    }

    private static void entries(List<JsonElement> list, double rolls, List<String> conditions, double chance, Table table) {
        double total = 0;
        for (var e : list) total += weight(e);
        for (var e : list) {
            if (!e.isJsonObject()) continue;
            var o = e.getAsJsonObject();
            var conds = new ArrayList<>(conditions);
            double c = chance * conditions(o, conds);
            double pick = total <= 0 ? 1 : weight(e) / total;
            double p = rolls >= 1 ? 1 - Math.pow(1 - pick, rolls) : pick * rolls;
            String type = strip(string(o, "type"));
            switch (type) {
                case "item" -> {
                    String name = strip(string(o, "name"));
                    // a plain book with random enchantments is an enchanted book
                    String functions = String.valueOf(o.get("functions")) + o.get("modifier");
                    if (name.equals("book") && functions.contains("enchant_")) name = "enchanted_book";
                    add(table, name, c * p, conds);
                }
                case "tag" -> {
                    String tag = o.has("name") ? string(o, "name") : string(o, "items");
                    add(table, "#" + strip(tag.replace("#", "")), c * p, conds);
                }
                case "loot_table" -> {
                    if (o.get("value") != null && o.get("value").isJsonPrimitive()) table.refs().add(strip(string(o, "value")));
                    else if (o.get("value") != null && o.get("value").isJsonObject()) {
                        for (var pool : array(o.getAsJsonObject("value").get("pools"))) {
                            var nested = new ArrayList<>(conds);
                            double nc = conditions(pool.getAsJsonObject(), nested);
                            entries(array(pool.getAsJsonObject().get("entries")), average(pool.getAsJsonObject().get("rolls")), nested, c * p * nc, table);
                        }
                    }
                }
                case "alternatives", "group", "sequence" -> entries(array(o.get("children")), 1, conds, c * p, table);
                default -> {}
            }
        }
    }

    private static double weight(JsonElement e) {
        if (!e.isJsonObject() || !e.getAsJsonObject().has("weight")) return 1;
        return e.getAsJsonObject().get("weight").getAsDouble();
    }

    private static void add(Table table, String drop, double chance, List<String> conditions) {
        if (drop.isEmpty() || chance <= 0) return;
        var existing = table.drops().get(drop);
        // prefer the easiest way (fewest conditions, then highest chance)
        if (existing == null || conditions.size() < existing.conditions().size()
                || conditions.size() == existing.conditions().size() && chance > existing.chance()) {
            table.drops().put(drop, new Drop(Math.min(1, chance), List.copyOf(new LinkedHashSet<>(conditions))));
        }
    }

    /** Reads "condition"/"conditions" of an entry or pool into condition codes; returns the chance multiplier. */
    private static double conditions(JsonObject o, List<String> out) {
        double chance = 1;
        for (var key : new String[] {"condition", "conditions"}) {
            for (var c : array(o.get(key))) chance *= condition(c, out, false);
        }
        return chance;
    }

    private static double condition(JsonElement json, List<String> out, boolean inverted) {
        if (json.isJsonPrimitive()) {
            String ref = json.getAsString();
            if (ref.contains("silk_touch")) out.add(inverted ? "no_silk" : "silk");
            else if (ref.contains("shears")) out.add(inverted ? "no_shears" : "shears");
            return 1;
        }
        if (!json.isJsonObject()) return 1;
        var o = json.getAsJsonObject();
        String type = strip(o.has("type") ? string(o, "type") : string(o, "condition"));
        String text = o.toString();
        switch (type) {
            case "all_of", "any_of" -> {
                double chance = 1;
                for (var term : array(o.get("terms"))) chance *= condition(term, out, inverted);
                return chance;
            }
            case "inverted" -> condition(o.get("term"), out, !inverted);
            case "killed_by_player" -> { if (!inverted) out.add("player"); }
            case "random_chance" -> { if (!inverted) return number(o.get("chance"), 1); }
            case "random_chance_with_enchanted_bonus" -> {
                if (!inverted) {
                    out.add("looting");
                    return number(o.get("unenchanted_chance"), 1);
                }
            }
            case "table_bonus" -> { if (!inverted) out.add("fortune"); }
            case "match_tool" -> {
                if (text.contains("silk_touch")) out.add(inverted ? "no_silk" : "silk");
                else if (text.contains("shears")) out.add(inverted ? "no_shears" : "shears");
                else if (!inverted) {
                    var items = o.getAsJsonObject("predicate") == null ? null : o.getAsJsonObject("predicate").get("items");
                    if (items != null && items.isJsonPrimitive()) out.add("tool:" + strip(items.getAsString()));
                }
            }
            case "entity_properties" -> {
                String entity = string(o, "entity");
                var predicate = o.getAsJsonObject("predicate");
                if (predicate == null || inverted) return 1;
                if (entity.contains("attacker")) {
                    var t = predicate.has("minecraft:entity_type") ? predicate.get("minecraft:entity_type") : predicate.get("type");
                    if (t != null && t.isJsonPrimitive()) out.add("killer:" + t.getAsString() + variant(predicate));
                } else if (text.contains("is_on_fire")) {
                    out.add("fire");
                } else if (text.contains("is_baby")) {
                    out.add("baby");
                } else if (text.contains("cube_mob")) {
                    out.add("big_cube");
                }
            }
            case "damage_source_properties" -> {
                var predicate = o.getAsJsonObject("predicate");
                if (predicate != null && predicate.has("source_entity") && !inverted) {
                    var source = predicate.getAsJsonObject("source_entity");
                    var t = source.has("minecraft:entity_type") ? source.get("minecraft:entity_type") : source.get("type");
                    if (t != null && t.isJsonPrimitive()) out.add("killer:" + t.getAsString() + variant(source));
                }
            }
            case "block_state_property" -> { if (!inverted) out.add("state"); }
            case "location_check" -> { if (!inverted) out.add("location"); }
            default -> {}
        }
        return 1;
    }

    private static String variant(JsonObject predicate) {
        var text = predicate.toString();
        int i = text.indexOf("/variant\":\"");
        if (i < 0) return "";
        int start = i + "/variant\":\"".length();
        int end = text.indexOf('"', start);
        return end > start ? "|" + strip(text.substring(start, end)) : "";
    }

    private static double number(JsonElement json, double fallback) {
        return json != null && json.isJsonPrimitive() ? json.getAsDouble() : fallback;
    }

    private static String string(JsonObject o, String key) {
        var e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static String strip(String id) {
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    // ---- building (client thread, needs tags) ----

    private static Map<Item, List<Source>> build(Raw raw) {
        var result = new HashMap<Item, LinkedHashMap<String, Source>>();
        var tagCache = new HashMap<String, List<Item>>();
        var tables = raw.tables();
        for (var name : tables.keySet().stream().sorted().toList()) {
            for (var entry : flatten(name, tables, new HashSet<>()).entrySet()) {
                for (var item : resolve(entry.getKey(), tagCache)) {
                    if (item == Items.AIR) continue;
                    var source = describe(name, item, entry.getValue());
                    if (source == null) continue;
                    String key = source.kind() + "|" + source.name().getString() + "|" + (source.detail() == null ? "" : source.detail().getString());
                    result.computeIfAbsent(item, ignored -> new LinkedHashMap<>()).putIfAbsent(key, source);
                }
            }
        }
        var grouped = new LinkedHashMap<String, List<Trade>>();
        for (var trade : raw.trades()) grouped.computeIfAbsent(trade.item() + "|" + trade.profession() + "|" + trade.wants(), k -> new ArrayList<>()).add(trade);
        for (var group : grouped.values()) {
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(group.getFirst().item())).orElse(Items.AIR);
            if (item == Items.AIR || item == Items.EMERALD) continue;
            var source = tradeSource(group);
            if (source == null) continue;
            String key = "trade|" + source.name().getString() + "|" + source.detail().getString();
            result.computeIfAbsent(item, ignored -> new LinkedHashMap<>()).putIfAbsent(key, source);
        }
        EQUIPMENT.forEach((itemId, mobs) -> {
            var item = BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(itemId)).orElse(Items.AIR);
            if (item == Items.AIR) return;
            for (var mob : mobs) {
                var type = entity(mob);
                if (type == null) continue;
                var source = new Source(Kind.EQUIPMENT, type.getDescription(), ShelfGui.text("src.equipment"), ItemStack.EMPTY, type);
                result.computeIfAbsent(item, ignored -> new LinkedHashMap<>()).putIfAbsent("equip|" + mob, source);
            }
        });
        var out = new HashMap<Item, List<Source>>();
        result.forEach((item, sources) -> {
            var list = new ArrayList<>(sources.values());
            list.sort(Comparator.comparing(Source::kind));
            out.put(item, List.copyOf(list));
        });
        return out;
    }

    private static Map<String, Drop> flatten(String name, Map<String, Table> tables, Set<String> visiting) {
        var table = tables.get(name);
        if (table == null || !visiting.add(name)) return Map.of();
        var all = new LinkedHashMap<>(table.drops());
        for (var ref : table.refs()) flatten(ref, tables, visiting).forEach(all::putIfAbsent);
        return all;
    }

    private static List<Item> resolve(String drop, Map<String, List<Item>> tagCache) {
        if (!drop.startsWith("#")) {
            return BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(drop)).map(List::of).orElse(List.of());
        }
        return tagCache.computeIfAbsent(drop, tag -> {
            var key = TagKey.create(Registries.ITEM, Identifier.withDefaultNamespace(tag.substring(1)));
            var items = new ArrayList<Item>();
            for (var item : BuiltInRegistries.ITEM) if (item.builtInRegistryHolder().is(key)) items.add(item);
            return items;
        });
    }

    private static EntityType<?> entity(String id) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace(id)).orElse(null);
    }

    private static ItemStack itemOf(String id) {
        var block = BuiltInRegistries.BLOCK.getOptional(Identifier.withDefaultNamespace(id)).orElse(Blocks.AIR);
        if (block != Blocks.AIR && block.asItem() != Items.AIR) return block.asItem().getDefaultInstance();
        return BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(id)).map(Item::getDefaultInstance).orElse(ItemStack.EMPTY);
    }

    private static Component tableName(String table) {
        return Component.translatableWithFallback("lri.loot." + table.replace('/', '.'), pretty(table.substring(table.lastIndexOf('/') + 1)));
    }

    private static String pretty(String id) {
        var out = new StringBuilder();
        for (var word : id.split("_")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    /** "Dropped when killed · only by a player · 2.5%" */
    private static Component detail(String base, Drop drop, boolean showChance) {
        MutableComponent text = ShelfGui.text(base);
        for (var code : drop.conditions()) {
            var part = conditionText(code);
            if (part != null) text = text.append(" · ").append(part);
        }
        if (showChance && ShelfConfig.v.showChances && drop.chance() > 0 && drop.chance() < 0.995) text = text.append(" · ").append(percent(drop.chance()));
        return text;
    }

    private static String percent(double chance) {
        double p = chance * 100;
        return (p >= 10 ? String.format(Locale.ROOT, "%.0f", p) : p >= 1 ? String.format(Locale.ROOT, "%.1f", p)
                : String.format(Locale.ROOT, "%.2f", p)).replaceAll("\\.?0+$", "") + "%";
    }

    private static Component conditionText(String code) {
        if (code.startsWith("killer:")) {
            var parts = code.substring("killer:".length()).split("\\|");
            Component who;
            if (parts[0].startsWith("#")) {
                who = Component.translatableWithFallback("lri.group." + strip(parts[0].substring(1)), pretty(strip(parts[0].substring(1))));
            } else {
                var type = entity(strip(parts[0]));
                who = type == null ? Component.literal(parts[0]) : type.getDescription();
            }
            var text = ShelfGui.text("cond.killer", who);
            if (parts.length > 1) text = text.append(" (").append(Component.translatableWithFallback("lri.variant." + parts[1], parts[1])).append(")");
            return text;
        }
        if (code.startsWith("tool:")) {
            var tool = itemOf(code.substring("tool:".length()));
            return ShelfGui.text("cond.tool", tool.isEmpty() ? Component.literal(code.substring(5)) : tool.getHoverName());
        }
        return switch (code) {
            case "player", "looting", "fortune", "silk", "no_silk", "shears", "fire", "baby", "big_cube", "state", "location" -> ShelfGui.text("cond." + code);
            default -> null;
        };
    }

    private static Source mob(Kind kind, String id, Component detail) {
        var type = entity(id);
        if (type == null) return null;
        return new Source(kind, type.getDescription(), detail, ItemStack.EMPTY, type);
    }

    private static Source describe(String table, Item item, Drop drop) {
        var parts = table.split("/");
        String head = parts[0];
        String last = parts[parts.length - 1];
        return switch (head) {
            case "entities" -> parts.length > 1 && !last.equals("player") && !last.equals("armor_stand") && !last.equals("mannequin")
                    ? mob(Kind.MOB, parts[1], detail("src.mob_drop", drop, true)) : null;
            case "shearing" -> parts.length > 1 ? mob(Kind.MOB, parts[1], detail("src.shearing", drop, false)) : null;
            case "charged_creeper" -> parts.length > 1 && !last.equals("root")
                    ? mob(Kind.MOB, last, detail("src.charged_creeper", drop, false)) : null;
            case "brush" -> mob(Kind.MOB, last, detail("src.brush", drop, false));
            case "blocks" -> {
                var icon = itemOf(last);
                if (icon.isEmpty()) yield null;
                boolean self = icon.getItem() == item;
                if (self && drop.conditions().isEmpty()) yield null; // plain "block drops itself"
                yield new Source(Kind.BLOCK, icon.getHoverName(), detail(self ? "src.block_self" : "src.block", drop, !self), icon, null);
            }
            case "harvest", "till", "carve" -> {
                var icon = itemOf(switch (last) {
                    case "cave_vine" -> "cave_vines";
                    case "rooted_dirt" -> "rooted_dirt";
                    default -> last;
                });
                if (icon.isEmpty()) icon = itemOf(last);
                yield icon.isEmpty() ? null : new Source(Kind.HARVEST, icon.getHoverName(), detail("src." + head, drop, false), icon, null);
            }
            case "chests", "barrels", "dispensers", "pots" -> new Source(Kind.CHEST, tableName(table), detail("src." + head, drop, true),
                    switch (head) {
                        case "barrels" -> Items.BARREL.getDefaultInstance();
                        case "dispensers" -> Items.DISPENSER.getDefaultInstance();
                        case "pots" -> Items.DECORATED_POT.getDefaultInstance();
                        default -> Items.CHEST.getDefaultInstance();
                    }, null);
            case "archaeology" -> new Source(Kind.ARCHAEOLOGY, tableName(table), detail("src.archaeology", drop, true),
                    (last.contains("desert") || last.contains("warm") ? Items.SUSPICIOUS_SAND : Items.SUSPICIOUS_GRAVEL).getDefaultInstance(), null);
            case "spawners", "equipment" -> new Source(Kind.TRIAL, Items.TRIAL_SPAWNER.getDefaultInstance().getHoverName(),
                    detail(table.contains("ominous") ? "src.ominous_spawner" : head.equals("equipment") ? "src.trial_equipment" : "src.spawner", drop, false),
                    Items.TRIAL_SPAWNER.getDefaultInstance(), null);
            case "gameplay" -> gameplay(table, parts, drop);
            default -> null;
        };
    }

    private static Source gameplay(String table, String[] parts, Drop drop) {
        String what = parts.length > 1 ? parts[1] : "";
        return switch (what) {
            case "fishing" -> new Source(Kind.FISHING, ShelfGui.text("src.fishing"),
                    detail("src.fishing." + (parts.length > 2 ? parts[2] : "any"), drop, parts.length > 2), Items.FISHING_ROD.getDefaultInstance(), null);
            case "piglin_bartering" -> mob(Kind.TRADE, "piglin", detail("src.bartering", drop, true));
            case "hero_of_the_village" -> mob(Kind.TRADE, "villager", ShelfGui.text("src.hero",
                    Component.translatableWithFallback("lri.profession." + parts[parts.length - 1].replace("_gift", ""), pretty(parts[parts.length - 1].replace("_gift", "")))));
            case "sniffer_digging" -> mob(Kind.MOB, "sniffer", detail("src.sniffer", drop, true));
            case "cat_morning_gift" -> mob(Kind.MOB, "cat", detail("src.cat_gift", drop, true));
            case "panda_sneeze" -> mob(Kind.MOB, "panda", detail("src.panda", drop, false));
            case "armadillo_shed" -> mob(Kind.MOB, "armadillo", detail("src.shed", drop, false));
            case "chicken_lay" -> mob(Kind.MOB, "chicken", detail("src.lay", drop, false));
            case "turtle_grow" -> mob(Kind.MOB, "turtle", detail("src.turtle", drop, false));
            default -> new Source(Kind.OTHER, tableName(table), null, ItemStack.EMPTY, null);
        };
    }

    private static Source tradeSource(List<Trade> trades) {
        var first = trades.getFirst();
        var price = itemOf(first.wants());
        Component currency = price.isEmpty() ? Component.literal(first.wants()) : price.getHoverName();
        int min = trades.stream().mapToInt(Trade::price).min().orElse(0);
        int max = trades.stream().mapToInt(Trade::price).max().orElse(0);
        Component priceText = max <= 0 ? ShelfGui.text("src.trade_price_varies", currency)
                : Component.literal((min == max || min <= 0 ? String.valueOf(max) : min + "–" + max) + "× ").append(currency);
        if (first.profession().equals("wandering_trader")) {
            return mob(Kind.TRADE, "wandering_trader", ShelfGui.text("src.trade_wandering", priceText));
        }
        var villager = entity("villager");
        if (villager == null) return null;
        var levels = trades.stream().map(Trade::level).filter(l -> !l.isEmpty()).distinct().sorted().toList();
        MutableComponent levelText = Component.empty();
        for (int i = 0; i < levels.size(); i++) {
            if (i > 0) levelText.append(", ");
            levelText.append(Component.translatableWithFallback("merchant.level." + levels.get(i), levels.get(i)));
        }
        Component profession = Component.translatableWithFallback("entity.minecraft.villager." + first.profession(), pretty(first.profession()));
        return new Source(Kind.TRADE, ShelfGui.text("src.trade_villager", profession), ShelfGui.text("src.trade_level", levelText, priceText),
                ItemStack.EMPTY, villager);
    }
}
