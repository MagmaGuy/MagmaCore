package com.magmaguy.magmacore.menus;

import com.google.gson.JsonParser;
import org.bukkit.ChatColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MenuCanvasTest {
    @Test void installsCompleteBoardsAndDistinctCaptions(@TempDir Path assets) throws Exception {
        Path font = assets.resolve("minecraft/font/default.json");
        Files.createDirectories(font.getParent());
        Files.writeString(font, "{\"providers\":[{\"type\":\"space\",\"advances\":{\"x\":4}}]}");
        MenuCanvas.install(assets, List.of());
        var providers = JsonParser.parseString(Files.readString(font)).getAsJsonObject().getAsJsonArray("providers");
        assertTrue(providers.get(0).getAsJsonObject().getAsJsonObject("advances").has("x"));
        var glyphs = new HashSet<Character>();
        for (var entry : providers) {
            var def = entry.getAsJsonObject();
            if (!def.has("file")) continue;
            var image = ImageIO.read(assets.resolve(def.get("file").getAsString()
                    .replace("nightbreak:", "nightbreak/textures/")).toFile());
            var lines = def.getAsJsonArray("chars");
            assertEquals(image.getHeight(), lines.size() * def.get("height").getAsInt());
            for (var line : lines)
                for (char c : line.getAsString().toCharArray())
                    if (c != 0) assertTrue(glyphs.add(c));
        }
        for (var board : MenuCanvas.Board.values()) {
            var title = new MenuCanvas(board).label(42, 3, 54, "Furniture").title("Example");
            assertTrue(title.chars().anyMatch(c -> c >= 0xec40 && c < 0xed00 && glyphs.contains((char)c)));
            assertTrue(title.endsWith("Example"));
        }
        assertTrue(MenuCanvas.fits("Furniture", 54));
        assertFalse(MenuCanvas.fits("$123456789.99", 50));
    }

    @Test void visibleNamesWrapButPricesMustFitInFull() {
        var title = new MenuCanvas(MenuCanvas.Board.GALLERY3).caption(42, 51, "Blue Penguin").title("Pets");
        assertTrue(title.contains(Character.toString(0xed00 + 96 * 11 + 'B' - 33)));
        assertTrue(title.contains(Character.toString(0xed00 + 96 * 12 + 'P' - 33)));
        var shelf = new MenuCanvas(MenuCanvas.Board.SHELF);
        assertTrue(shelf.tryCaption(150, 4, 50, "100.00 credits", ChatColor.GOLD));
        assertFalse(shelf.tryCaption(150, 4, 34, "123456789.99", ChatColor.GOLD));
        var lines = shelf.title("Shop");
        assertTrue(lines.contains(Character.toString(0xed00 + 96 * 13 + '1' - 33)));
        assertTrue(lines.contains(Character.toString(0xed00 + 96 * 10 + 'c' - 33)));
        assertFalse(lines.contains(Character.toString(0xed00 + 96 * 4 + '1' - 33)));
        assertEquals(4, MenuCanvas.Board.SUMMARY.rows());
        assertEquals(4, MenuCanvas.Board.SHORT2.rows());
        assertEquals(6, MenuCanvas.Board.GALLERY1.rows());
    }
}
