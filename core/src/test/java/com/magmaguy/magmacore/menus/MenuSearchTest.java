package com.magmaguy.magmacore.menus;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MenuSearchTest {
    @Test void onlyTextAnswersAreAccepted() {
        var input = JsonParser.parseString("{\"query\":\"Blue Bed\",\"flag\":true,\"n\":12,\"array\":[]}");
        assertEquals("Blue Bed", MenuSearch.read(input, "query"));
        for (String key : new String[]{"flag", "n", "array", "missing"}) assertNull(MenuSearch.read(input, key));
        assertNull(MenuSearch.read(null, "query"));
    }

    @Test void dialogPrefillsSearchAndKeepsTextOutOfCommands() {
        String id = "nightbreak:search/test";
        var dialog = MenuSearch.dialog(id, "Furniture", "Name", "/test \"bed\"", "Search", "Back").build();
        var input = dialog.getAsJsonArray("inputs").get(0).getAsJsonObject();
        assertEquals("query", input.get("key").getAsString());
        assertEquals(64, input.get("max_length").getAsInt());
        assertEquals("/test \"bed\"", input.get("initial").getAsString());
        var action = dialog.getAsJsonArray("actions").get(0).getAsJsonObject().getAsJsonObject("action");
        assertEquals("dynamic/custom", action.get("type").getAsString());
        assertEquals(id, action.get("id").getAsString());
        assertEquals(id + "/back", dialog.getAsJsonObject("exit_action").getAsJsonObject("action").get("id").getAsString());
        assertFalse(dialog.toString().contains("run_command"));
    }
}
