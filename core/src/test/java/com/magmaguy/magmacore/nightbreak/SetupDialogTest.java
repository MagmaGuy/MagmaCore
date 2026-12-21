package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magmaguy.magmacore.util.SpigotMessage;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.magmaguy.magmacore.nightbreak.NightbreakSetupMenuHelper.DownloadAccess.*;
import static com.magmaguy.magmacore.nightbreak.NightbreakSetupMenuHelper.downloadAccess;

class SetupDialogTest {
    @Test void inventoryChangelogsWrapLongWordsWithoutCuttingUnicodeOrLosingPages() {
        String word = "a".repeat(34) + "📦" + "x".repeat(70);
        var pages = SetupPage.textPages(word + "\r\n" + "note\n".repeat(5) + "last page");
        assertEquals(2, pages.size());
        var first = pages.getFirst().lines().toList();
        assertEquals(8, first.size());
        assertTrue(first.getFirst().endsWith("📦"));
        assertEquals(word, String.join("", first.subList(0, 3)));
        assertEquals("last page", pages.getLast());
        assertEquals("a".repeat(33) + "\nword", SetupPage.textPages("a".repeat(33) + " word").getFirst());
    }

    @Test void onlyAnExplicitDenialForThisPackShowsThePaidLock() {
        assertEquals(AVAILABLE, downloadAccess(null, false, null));
        assertEquals(UNLINKED, downloadAccess("shrines", false, null));
        assertEquals(UNKNOWN, downloadAccess("shrines", true, null));
        var info = new NightbreakAccount.AccessInfo();
        info.slug = "other";
        assertEquals(UNKNOWN, downloadAccess("shrines", true, info));
        info.slug = "shrines";
        info.error = "temporary";
        assertEquals(UNKNOWN, downloadAccess("shrines", true, info));
        info.error = null;
        assertEquals(DENIED, downloadAccess("shrines", true, info));
        info.hasAccess = true;
        assertEquals(AVAILABLE, downloadAccess("shrines", true, info));
        assertEquals(UNLINKED, downloadAccess("shrines", false, info));
    }

    @Test void buttonsAndBackUsePageBoundClicksInsteadOfCommands() {
        var page = new SetupPage("Setup", "Choose a play style", SetupCopy.styles(), 1);
        page.button("defaults", "Recommended defaults", Material.BOOK, "");
        page.button("back", "Back", Material.ARROW, "");
        var dialog = page.dialogBuilder().build();
        var action = dialog.getAsJsonArray("actions").get(0).getAsJsonObject().getAsJsonObject("action");
        assertEquals("custom", action.get("type").getAsString());
        assertEquals(page.actionId(0), action.get("id").getAsString());
        assertEquals(page.actionId(1), dialog.getAsJsonObject("exit_action").getAsJsonObject("action").get("id").getAsString());
        assertNotEquals(page.actionId(1), new SetupPage("Setup", "", "", 1).actionId(1));
        assertFalse(dialog.toString().contains("run_command"));
        assertTrue(dialog.toString().contains("\"bold\":true"));
        assertEquals(3, SetupCopy.styles().split("\n\n").length);
        SetupCopy.STYLES.values().forEach(p -> assertTrue(SetupCopy.styles().contains(p.label() + ":\n§r§f")));
    }

    @Test void dynamicClicksIncludeCheckboxesAndNeverSendACommand() {
        var page = new SetupPage("Setup", "Plugins", "", 2);
        page.choices.add(new SetupPage.Choice("betterstructures", "BetterStructures", "Shrines", false, true));
        page.choices.add(new SetupPage.Choice("resurrectionchest", "ResurrectionChest", "Death chests at home", true, false));
        page.button("install", "Install selected", Material.EMERALD, "");
        page.button("preview", "View plugins online", Material.MAP, "");
        page.button("back", "Back", Material.ARROW, "");
        var dialog = page.dialogBuilder().build();
        assertFalse(dialog.toString().contains("run_command"));
        assertEquals(3, dialog.toString().split("dynamic/custom", -1).length - 1);
        assertTrue(dialog.toString().contains("Also recommended"));
        assertFalse(dialog.getAsJsonArray("inputs").get(1).getAsJsonObject().get("initial").getAsBoolean());
        assertTrue(SetupRecommendations.collect(java.util.List.of("elitemobs"), entry -> true).additional("resurrectionchest"));
        assertFalse(NightbreakPluginInstaller.released("libsdisguises"));
        assertFalse(NightbreakPluginInstaller.released("packetevents"));
    }

    @Test void previewLinksStayOpenAndReturnToSetupWithoutDownloading() {
        var page = new SetupPage("Setup", "View plugins online", "", 1);
        page.preview = true;
        var plugin = NightbreakPluginCatalog.find("resurrectionchest").orElseThrow();
        page.link(plugin.displayName(), plugin.publicPageUrl(), "");
        page.button("back", "Back", Material.ARROW, "");
        var dialog = page.dialogBuilder().build();
        assertEquals("none", dialog.get("after_action").getAsString());
        JsonObject link = dialog.getAsJsonArray("actions").get(0).getAsJsonObject().getAsJsonObject("action");
        assertEquals("open_url", link.get("type").getAsString());
        assertEquals("https://nightbreak.io/plugin/resurrectionchest/", link.get("url").getAsString());
        assertFalse(dialog.toString().contains("run_command"));
    }

    @Test void onlyBooleanOrNbtByteInputsAreAccepted() {
        for (String value : new String[]{"true", "1", "false", "0"}) {
            var data = JsonParser.parseString("{\"p0\":" + value + "}");
            assertEquals(value.equals("true") || value.equals("1"), SetupDialogClicks.checkbox(data, "p0"));
            assertNull(SetupDialogClicks.checkbox(data, "p1"));
        }
        for (String value : new String[]{"null", "\"1\"", "[]", "{}", "-1", "2"})
            assertNull(SetupDialogClicks.checkbox(JsonParser.parseString("{\"p0\":" + value + "}"), "p0"));
        assertNull(SetupDialogClicks.checkbox(null, "p0"));
    }

    @Test void invitationUsesJustTheTotalAndOnlyOffersExistingPacks() {
        String normal = SetupCopy.invitation(14, "", false);
        assertTrue(normal.contains("our\ndungeons, shrines and models from in-game"));
        assertTrue(normal.contains("98 minutes"));
        assertFalse(normal.contains("7 minutes"));
        assertTrue(normal.contains("all 14 with §aone click!"));
        assertTrue(normal.contains("Linking is optional!"));
        assertTrue(SetupCopy.invitation(1, "", false).contains("install it with"));
        assertFalse(SetupCopy.invitation(0, "", false).contains("one click"));
        assertFalse(SetupCopy.invitation(-1, "", false).contains("minutes"));
    }

    @Test void signInHoverUsesGrayTextAndLeavesTheLinkIntact() {
        String url = "https://nightbreak.io/account/?a=1&b=2";
        String hint = "Click to sign in and approve this server.";
        var link = SpigotMessage.hoverLinkMessage("&9&nNightbreak", "&7" + hint, url);
        var hover = (Text) link.getHoverEvent().getContents().getFirst();
        var parts = (BaseComponent[]) hover.getValue();
        assertEquals(hint, BaseComponent.toPlainText(parts));
        assertEquals(ChatColor.GRAY, parts[0].getColor());
        assertEquals(ClickEvent.Action.OPEN_URL, link.getClickEvent().getAction());
        assertEquals(url, link.getClickEvent().getValue());
    }

    @Test void linkConfirmationPointsToPluginManagement() {
        assertTrue(SetupCopy.LINKED.startsWith("§aNightbreak account linked! "));
        assertTrue(SetupCopy.LINKED.contains("/nightbreak"));
        assertTrue(SetupCopy.LINKED.contains("/nb"));
        assertFalse(SetupCopy.LINKED.contains("logout"));
    }
}
