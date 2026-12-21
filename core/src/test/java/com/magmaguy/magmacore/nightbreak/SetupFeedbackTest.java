package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.magmaguy.magmacore.nightbreak.NightbreakPluginUpdater.*;
import static com.magmaguy.magmacore.nightbreak.NightbreakSetupMenuHelper.DownloadAccess.*;
import static com.magmaguy.magmacore.nightbreak.NightbreakSetupMenuHelper.badge;
import static org.junit.jupiter.api.Assertions.*;

class SetupFeedbackTest {
    @Test void publicPricesStaySeparateFromAccountAccess() {
        var catalog = SetupContent.parseCatalog("""
                {"dlc":[
                  {"slug":"christmas-events-free","pluginSlug":"elitemobs","hasFile":true,"accessSource":"free"},
                  {"slug":"christmas-events-premium","pluginSlug":"elitemobs","hasFile":true,"accessSource":null}
                ]}""", true);
        var free = badge(catalog.get("christmas-events-free").free(), UNLINKED);
        var premium = badge(catalog.get("christmas-events-premium").free(), UNLINKED);
        assertNotEquals(free.material(), premium.material());
        assertNotEquals(free.model(), premium.model());
        assertTrue(free.label().contains("Free · Link to install"));
        assertTrue(premium.label().contains("Premium · Link to check access"));
        assertTrue(badge(false, AVAILABLE).label().contains("Premium · Available to install"));
        assertTrue(badge(false, DENIED).label().contains("Premium · Locked"));
        assertEquals(Material.CLOCK, badge(false, UNKNOWN).material());
        assertFalse(badge(false, UNKNOWN).label().contains("Locked"));
        assertFalse(badge(null, UNLINKED).label().contains("Premium"));
    }

    @Test void openingUpdatesJoinsExistingChecksAndRetriesUnavailableServicesSooner() {
        var current = new PluginUpdateCheck(false, true, false, "1", "1", "", null);
        var fallback = new PluginUpdateCheck(false, false, true, "1", "1", "", null);
        var failed = new PluginUpdateCheck(false, false, false, "1", null, "", null);
        long now = 1_000_000;
        assertTrue(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(null, false, 0), now));
        assertFalse(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(null, true, 0), now));
        for (var success : List.of(current, fallback)) {
            assertNull(new CachedPluginUpdateCheck(success, true, now).settledCheck());
            assertSame(success, new CachedPluginUpdateCheck(success, false, now).settledCheck());
            assertFalse(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(success, false, now - 60_000), now));
            assertTrue(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(success, false, now - 300_000), now));
        }
        assertFalse(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(failed, false, now - 1_000), now));
        assertTrue(SetupUpdateChecks.shouldRefresh(new CachedPluginUpdateCheck(failed, false, now - 15_000), now));
    }

    @Test void failedChecksHaveTheirOwnSummaryEvenWithPendingChecks() {
        String text = new SetupUpdateChecks(List.of("EliteMobs"), List.of("BetterFood")).summary();
        assertTrue(text.contains("Still checking EliteMobs"));
        assertTrue(text.contains("Couldn't check BetterFood"));
        assertTrue(new SetupUpdateChecks(List.of(), List.of()).summary().isEmpty());
    }

    @Test void downloadErrorsExplainTheCauseWithoutReflectingServerResponses() {
        for (int status : List.of(0, 404, 429, 503)) {
            var result = new NightbreakAccount.PluginDownloadResult(false, status, "private", "private", "private", null);
            String message = FirstInstall.transferFailure(result);
            assertFalse(message.contains("private"));
            assertTrue(message.contains(switch (status) {
                case 404 -> "release";
                case 429 -> "Too many";
                case 503 -> "unavailable";
                default -> "connection";
            }));
        }
    }
}
