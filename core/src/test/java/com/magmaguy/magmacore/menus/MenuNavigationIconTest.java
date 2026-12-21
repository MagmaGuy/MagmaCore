package com.magmaguy.magmacore.menus;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class MenuNavigationIconTest {
    @Test void eachButtonResolvesToItsOwnTransparentSprite() throws IOException {
        var ids = new HashSet<String>();
        for (MenuNavigationIcon icon : MenuNavigationIcon.values()) {
            String id = icon.model();
            assertTrue(ids.add(id), id);
            assertTrue(id.startsWith("nightbreak:ui/"), id);
            String path = id.substring("nightbreak:".length());
            try (var item = asset("items/" + path + ".json");
                 var model = asset("models/" + path + ".json");
                 var texture = asset("textures/" + path + ".png")) {
                var definition = JsonParser.parseReader(new InputStreamReader(item, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("model");
                assertEquals("minecraft:model", definition.get("type").getAsString());
                assertEquals(id, definition.get("model").getAsString());
                var layers = JsonParser.parseReader(new InputStreamReader(model, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("textures");
                assertEquals(id, layers.get("layer0").getAsString());
                var image = ImageIO.read(texture);
                assertEquals(32, image.getWidth());
                assertEquals(32, image.getHeight());
                assertEquals(0, image.getRGB(0, 0) >>> 24);
                int opaque = 0;
                for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++)
                    if (image.getRGB(x, y) >>> 24 == 255) opaque++;
                assertTrue(opaque > 0, id);
            }
        }
    }

    private static InputStream asset(String file) {
        var stream = MenuNavigationIconTest.class.getResourceAsStream("/nightbreak_rsp_defaults/assets/nightbreak/" + file);
        assertNotNull(stream, file);
        return stream;
    }
}
