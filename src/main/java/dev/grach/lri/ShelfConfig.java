package dev.grach.lri;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** All user settings. Plain fields so the GUI can read them cheaply every frame; saved as config/lri.json. */
final class ShelfConfig {
    enum Side { RIGHT, LEFT }

    static final class Values {
        // item list
        boolean sidebar = true;
        Side side = Side.RIGHT;
        int columns = 9;
        int cell = 19;
        boolean rememberSearch = true;
        boolean searchHighlight = false;
        int highlightDim = 75;
        // favorites (bookmarks) on the other side
        boolean favorites = true;
        int favoriteColumns = 9;
        // recipe window
        int recipeWidth = 220;
        int recipeHeight = 240;
        boolean dimBackground = false;
        boolean animations = true;
        boolean mobModels = true;
        boolean mobsFollowMouse = true;
        boolean showChances = true;
        boolean obtainTab = true;
        int cycleTenths = 16;
        // look
        int opacity = 100;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("lri.json");

    static Values v = new Values();

    private ShelfConfig() {}

    static void load() {
        try {
            if (Files.exists(FILE)) {
                var loaded = GSON.fromJson(Files.readString(FILE), Values.class);
                if (loaded != null) v = loaded;
            }
        } catch (Exception error) {
            Lri.LOG.warn("Could not read {}, using defaults", FILE, error);
        }
        sanitize();
        ShelfGui.applyOpacity(v.opacity);
    }

    static void save() {
        sanitize();
        ShelfGui.applyOpacity(v.opacity);
        LriClient.OBTAIN.invalidate();
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(v));
        } catch (Exception error) {
            Lri.LOG.warn("Could not save {}", FILE, error);
        }
    }

    static void reset() {
        boolean highlight = v.searchHighlight;
        v = new Values();
        v.searchHighlight = highlight;
        save();
    }

    private static void sanitize() {
        if (v.side == null) v.side = Side.RIGHT;
        v.columns = Math.clamp(v.columns, 3, 24);
        v.cell = Math.clamp(v.cell, 17, 26);
        v.favoriteColumns = Math.clamp(v.favoriteColumns, 3, 24);
        v.highlightDim = Math.clamp(v.highlightDim, 20, 95);
        v.recipeWidth = Math.clamp(v.recipeWidth, 180, 420);
        v.recipeHeight = Math.clamp(v.recipeHeight, 120, 480);
        v.cycleTenths = Math.clamp(v.cycleTenths, 5, 50);
        v.opacity = Math.clamp(v.opacity, 40, 100);
    }
}
