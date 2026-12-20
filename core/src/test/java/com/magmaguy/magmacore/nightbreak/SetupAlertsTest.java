package com.magmaguy.magmacore.nightbreak;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SetupAlertsTest {
    private final Player player = mock(Player.class);

    @Test void eachShortcutRunsItsOwnCommandOnOneLine() {
        var line = javaLine(1, 1, true);
        assertEquals("Nightbreak · [1 setup issue] [1 new pack] [Changelogs]", line.toPlainText());
        var links = line.getExtra().stream().filter(c -> c.getClickEvent() != null).toList();
        assertEquals(List.of("/nightbreak attention", "/nightbreak new", "/nightbreak changelogs"),
                links.stream().map(c -> c.getClickEvent().getValue()).toList());
        for (var link : links) {
            assertEquals(ClickEvent.Action.RUN_COMMAND, link.getClickEvent().getAction());
            assertNotNull(link.getHoverEvent());
        }
    }

    @Test void pluralLabelsAndOnlyTheRequestedCategoriesAppear() {
        assertEquals("Nightbreak · [2 setup issues] [12 new packs]", javaLine(2, 12, false).toPlainText());
    }

    @Test void emptySummaryDoesNotSendAPrefix() {
        SetupAlerts.send(player, 0, 0, false);
        verifyNoInteractions(player);
    }

    @Test void inventoryPlayersGetOneUsableCommandWithoutClickableText() {
        try (var page = mockStatic(SetupPage.class)) {
            page.when(() -> SetupPage.inventoryClient(player)).thenReturn(true);
            SetupAlerts.send(player, 1, 3, true);
            SetupAlerts.send(player, 0, 0, true);
            var message = ArgumentCaptor.forClass(String.class);
            verify(player, times(2)).sendMessage(message.capture());
            assertEquals(List.of("Nightbreak · 1 setup issue · 3 new packs · Changelogs /nb",
                            "Nightbreak · Changelogs /nb changelogs"),
                    message.getAllValues().stream().map(ChatColor::stripColor).toList());
            verify(player, never()).spigot();
        }
    }

    private BaseComponent javaLine(int issues, int packs, boolean changes) {
        var spigot = mock(Player.Spigot.class);
        when(player.spigot()).thenReturn(spigot);
        try (var page = mockStatic(SetupPage.class)) {
            page.when(() -> SetupPage.inventoryClient(player)).thenReturn(false);
            SetupAlerts.send(player, issues, packs, changes);
        }
        var line = ArgumentCaptor.forClass(BaseComponent.class);
        verify(spigot).sendMessage(line.capture());
        return line.getValue();
    }
}
