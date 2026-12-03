package dev.grach.lri;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.Locale;

final class ItemSearch {
    private static final int[] NONE = {};
    private final String[] texts;
    private final Long2ObjectOpenHashMap<int[]> postings = new Long2ObjectOpenHashMap<>();
    private final int[] all;

    ItemSearch(String[] texts) {
        this.texts = texts;
        all = new int[texts.length];
        var index = new Long2ObjectOpenHashMap<IntArrayList>();
        for (int id = 0; id < texts.length; id++) {
            all[id] = id;
            String text = texts[id];
            for (int offset = 0; offset < text.length(); offset++) {
                long key = 0;
                for (int end = offset; end < Math.min(offset + 3, text.length()); end++) {
                    key = (key << 16) | text.charAt(end);
                    long sizedKey = key | (long) (end - offset + 1) << 48;
                    var list = index.computeIfAbsent(sizedKey, ignored -> new IntArrayList());
                    if (list.isEmpty() || list.getInt(list.size() - 1) != id) list.add(id);
                }
            }
        }
        index.long2ObjectEntrySet().fastForEach(entry -> postings.put(entry.getLongKey(), entry.getValue().toIntArray()));
    }

    static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    /** True when every word of the query is in the item's text (used for inventory highlighting). */
    static boolean matches(String query, net.minecraft.world.item.ItemStack stack) {
        String q = normalize(query.strip()).replace('_', ' ');
        if (q.isEmpty()) return true;
        if (stack.isEmpty()) return false;
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
        String text = normalize(stack.getHoverName().getString() + " " + id).replace('_', ' ');
        for (String term : q.split("\\s+")) if (!text.contains(term)) return false;
        return true;
    }

    Cursor cursor() {
        return new Cursor();
    }

    final class Cursor {
        private String previous;
        private int[] result;

        int[] find(String raw) {
            String query = normalize(raw.strip()).replace('_', ' ');
            if (query.equals(previous)) return result;
            if (query.isEmpty()) {
                previous = query;
                return result = all;
            }

            String[] terms = query.split("\\s+");
            if (terms.length == 1 && terms[0].length() <= 3) {
                previous = query;
                return result = postings.getOrDefault(gram(terms[0], 0, terms[0].length()), NONE);
            }

            int[] rarest = null;
            for (String term : terms) {
                int length = Math.min(3, term.length());
                for (int i = 0; i + length <= term.length(); i++) {
                    var list = postings.get(gram(term, i, length));
                    if (list == null) {
                        previous = query;
                        return result = NONE;
                    }
                    if (rarest == null || list.length < rarest.length) rarest = list;
                }
            }

            // Extending a query can only narrow its previous results.
            int[] candidates = previous != null && query.startsWith(previous) ? result : all;
            int count = candidates.length;
            if (rarest != null && rarest.length < count) {
                candidates = rarest;
                count = rarest.length;
            }
            var found = new IntArrayList(Math.min(count, 128));
            scan:
            for (int i = 0; i < count; i++) {
                int id = candidates[i];
                for (String term : terms) {
                    if (!texts[id].contains(term)) continue scan;
                }
                found.add(id);
            }
            previous = query;
            return result = found.toIntArray();
        }
    }

    private static long gram(String text, int offset, int length) {
        long key = 0;
        for (int i = offset; i < offset + length; i++) key = (key << 16) | text.charAt(i);
        return key | (long) length << 48;
    }
}

