package com.magmaguy.magmacore.nightbreak;

import org.junit.jupiter.api.Test;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.magmaguy.magmacore.nightbreak.NightbreakPluginCatalog.RelationType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SetupRecommendationsTest {
    private static SetupRecommendations forPlugins(String... slugs) {
        var owners = List.of(slugs);
        return SetupRecommendations.collect(owners, entry -> !owners.contains(entry.slug()));
    }

    @Test void onlyDirectRecommendationsAppearAndOptionalChoicesStartOff() {
        var packManager = forPlugins("resourcepackmanager");
        assertEquals(Set.of("freeminecraftmodels"), packManager.candidates());
        assertTrue(packManager.additional("freeminecraftmodels"));
        var models = forPlugins("freeminecraftmodels");
        assertEquals(List.of("resourcepackmanager", "betterstructures", "elitemobs"),
                List.copyOf(models.plugins().keySet()));
        assertFalse(models.additional("resourcepackmanager"));
        assertTrue(models.additional("betterstructures"));
        assertTrue(models.additional("elitemobs"));
        assertTrue(models.links().isEmpty());
        assertTrue(forPlugins("betterfood").candidates().isEmpty());
    }

    @Test void managerAloneHasAnExplicitOptionalStepWithoutAnAutomaticInvite() {
        var player = mock(Player.class);
        var plugins = mock(PluginManager.class);
        when(plugins.getPlugins()).thenReturn(new Plugin[0]);
        var state = new YamlConfiguration();
        var owner = new NightbreakSetup.Peer("resourcepackmanager",
                (sender, request) -> Map.of("manage", "rspm", "noInitialization", "true"));
        try (var services = mockStatic(NightbreakSetup.class); var bukkit = mockStatic(Bukkit.class)) {
            services.when(NightbreakSetup::peers).thenReturn(List.of(owner));
            bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
            assertFalse(new SetupPlan(player, state, Map.of()).optionalSetup);
            when(player.hasPermission("nightbreak.install")).thenReturn(true);
            var plan = new SetupPlan(player, state, Map.of());
            assertTrue(plan.optionalSetup);
            assertTrue(plan.pending.isEmpty());
            assertTrue(plan.recommendations.additional("freeminecraftmodels"));
            state.set("declined.freeminecraftmodels", true);
            assertFalse(new SetupPlan(player, state, Map.of()).optionalSetup);
            state.set("declined.freeminecraftmodels", null);
            var models = mock(Plugin.class);
            when(plugins.getPlugin("FreeMinecraftModels")).thenReturn(models);
            assertFalse(new SetupPlan(player, state, Map.of()).optionalSetup);
        }
    }

    @Test void strongestTierWinsRegardlessOfRegistrationOrder() {
        var combined = forPlugins("resourcepackmanager", "betterstructures", "cannonrtp");
        assertEquals(combined, forPlugins("cannonrtp", "betterstructures", "resourcepackmanager"));
        assertEquals(List.of("freeminecraftmodels", "elitemobs"), List.copyOf(combined.plugins().keySet()));
        assertFalse(combined.additional("freeminecraftmodels"));
        assertEquals(Set.of("worldguard"), combined.links().keySet());
        assertEquals(ENCOURAGED, combined.links().get("worldguard").relationType());
        assertFalse(combined.candidates().contains("worldedit"));
        var models = forPlugins("freeminecraftmodels", "betterstructures");
        assertFalse(models.additional("elitemobs"));
        assertEquals(models, forPlugins("betterstructures", "freeminecraftmodels"));
    }

    @Test void externalLinksAndTheirDependenciesNeverEnterTheInstallList() {
        var td = forPlugins("eternaltd");
        assertEquals(ENCOURAGED, td.links().get("libsdisguises").relationType());
        var combined = forPlugins("eternaltd", "elitemobs");
        assertEquals(combined, forPlugins("elitemobs", "eternaltd"));
        assertEquals(1, combined.links().size());
        var disguise = combined.links().get("libsdisguises");
        assertEquals(RECOMMENDED, disguise.relationType());
        assertEquals(REQUIRED, disguise.dependencyNotes().getFirst().relationType());
        assertTrue(combined.candidates().contains("packetevents"));
        assertFalse(combined.plugins().containsKey("packetevents"));
        assertFalse(combined.plugins().containsKey("libsdisguises"));
        var filtered = SetupRecommendations.collect(List.of("elitemobs"),
                entry -> !Set.of("resurrectionchest", "resourcepackmanager", "packetevents").contains(entry.slug()));
        assertEquals(Set.of("betterstructures", "freeminecraftmodels", "libsdisguises"), filtered.candidates());
        assertTrue(filtered.links().get("libsdisguises").dependencyNotes().isEmpty());
        assertFalse(SetupRecommendations.collect(List.of("elitemobs"),
                entry -> !entry.slug().equals("libsdisguises")).candidates().contains("packetevents"));
    }

    @Test void togglingAndRedrawingKeepOneSectionHeadingAndTheOriginalTier() {
        var page = new SetupPage("Setup", "Free plugins", "", 2);
        page.button("install", "Install selected", org.bukkit.Material.EMERALD, "");
        var plan = forPlugins("freeminecraftmodels");
        plan.plugins().forEach((slug, item) -> page.choices.add(new SetupPage.Choice(
                slug, SetupWizard.name(slug), "", plan.additional(slug), !plan.additional(slug))));
        page.choices.set(1, page.choices.get(1).toggled());
        assertTrue(page.choices.get(1).additional());
        var dialog = page.dialogBuilder().build();
        assertEquals(1, dialog.toString().split("Also recommended", -1).length - 1);
        var inputs = dialog.getAsJsonArray("inputs");
        assertTrue(inputs.get(0).getAsJsonObject().get("initial").getAsBoolean());
        assertTrue(inputs.get(1).getAsJsonObject().get("initial").getAsBoolean());
        assertFalse(inputs.get(2).getAsJsonObject().get("initial").getAsBoolean());
    }
}
