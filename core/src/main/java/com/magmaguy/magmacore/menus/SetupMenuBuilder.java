package com.magmaguy.magmacore.menus;

import com.magmaguy.magmacore.util.ItemStackGenerator;
import com.magmaguy.magmacore.util.Logger;
import com.magmaguy.magmacore.nightbreak.DownloadAllContentPackage;
import com.magmaguy.magmacore.nightbreak.NightbreakPluginSpec;
import com.magmaguy.magmacore.nightbreak.NightbreakSetup;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Fluent wrapper around {@link SetupMenu}. Removes the boilerplate of constructing the
 * info button, filter list and bulk-action package by hand at every call site.
 *
 * <p>Method chaining returns {@code this}. {@link #open()} builds and shows the menu.
 */
public class SetupMenuBuilder {

    public static final String MENU_SKIN_PREFIX = "󰻱󰸋󰻵          ";

    private final JavaPlugin plugin;
    private final Player player;

    private String title = "Setup menu";
    private String titleIconPrefix = MENU_SKIN_PREFIX;
    private MenuButton infoButton = null;
    private List<? extends ContentPackage> packages = null;
    private final List<ContentPackage> prependedPackages = new ArrayList<>();
    private final List<ContentPackage> appendedPackages = new ArrayList<>();
    private final List<FilterDefinition> filterDefinitions = new ArrayList<>();
    private final List<MenuButton> toolbarButtons = new ArrayList<>();
    private NightbreakPluginSpec management;

    public SetupMenuBuilder management(NightbreakPluginSpec spec) {
        this.management = spec;
        return this;
    }

    public SetupMenuBuilder(JavaPlugin plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
    }

    public SetupMenuBuilder title(String title) {
        this.title = title;
        return this;
    }

    public SetupMenuBuilder titleIconPrefix(String prefix) {
        this.titleIconPrefix = prefix;
        return this;
    }

    public SetupMenuBuilder infoButton(MenuButton infoButton) {
        this.infoButton = infoButton;
        return this;
    }

    public SetupMenuBuilder packages(List<? extends ContentPackage> packages) {
        this.packages = packages;
        return this;
    }

    public SetupMenuBuilder prependPackage(ContentPackage extraPackage) {
        if (extraPackage != null) {
            this.prependedPackages.add(extraPackage);
        }
        return this;
    }

    public SetupMenuBuilder appendPackage(ContentPackage extraPackage) {
        if (extraPackage != null) {
            this.appendedPackages.add(extraPackage);
        }
        return this;
    }

    public SetupMenuBuilder addToolbarButton(MenuButton toolbarButton) {
        if (toolbarButton != null) {
            this.toolbarButtons.add(toolbarButton);
        }
        return this;
    }

    public SetupMenuBuilder addFilter(Material material, String name, Predicate<? extends ContentPackage> predicate) {
        filterDefinitions.add(new FilterDefinition(material, name, predicate));
        return this;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private List<ContentPackage> filterPackages(List<ContentPackage> released, Predicate<? extends ContentPackage> predicate) {
        List<ContentPackage> result = new ArrayList<>(prependedPackages);
        Predicate rawPredicate = predicate;
        for (ContentPackage pkg : released) {
            if (rawPredicate.test(pkg)) result.add(pkg);
        }
        return result;
    }

    private static ItemStack comingSoonCategoryItem(int count) {
        return ItemStackGenerator.generateItemStack(Material.CLOCK, "&bComing soon",
                List.of("&7" + count + " package" + (count == 1 ? " isn't" : "s aren't") + " released yet.",
                        "&7Click to see what's coming."));
    }

    public SetupMenu open() {
        if (packages == null) {
            Logger.warn("SetupMenuBuilder.open() called without packages set; aborting menu open.");
            return null;
        }
        if (infoButton == null) {
            Logger.warn("SetupMenuBuilder.open() called without infoButton set; aborting menu open.");
            return null;
        }

        MenuButton bulk = null;
        List<ContentPackage> extras = new ArrayList<>();
        for (ContentPackage extra : appendedPackages) {
            if (management != null && extra instanceof DownloadAllContentPackage<?>) bulk = extra;
            else extras.add(extra);
        }

        // Re-evaluate the same package instances when the asynchronous catalog check finishes.
        List<? extends ContentPackage> snapshot = List.copyOf(packages);
        return new SetupMenu(plugin, player, infoButton, () -> group(snapshot, extras), toolbarButtons, menuTitle(),
                management, bulk);
    }

    private SetupMenu.ContentGroups group(List<? extends ContentPackage> packages, List<ContentPackage> extras) {
        List<ContentPackage> released = new ArrayList<>();
        List<ContentPackage> comingSoon = new ArrayList<>();
        for (ContentPackage pkg : packages) (pkg.isComingSoon() ? comingSoon : released).add(pkg);

        List<SetupMenu.SetupMenuFilter> filters = new ArrayList<>();
        for (FilterDefinition filterDefinition : filterDefinitions) {
            ItemStack filterItem = ItemStackGenerator.generateItemStack(filterDefinition.material(), filterDefinition.name());
            List<ContentPackage> filtered = filterPackages(released, filterDefinition.predicate());
            filters.add(new SetupMenu.SetupMenuFilter(filterItem, filtered));
        }
        if (!comingSoon.isEmpty())
            filters.add(new SetupMenu.SetupMenuFilter(comingSoonCategoryItem(comingSoon.size()), comingSoon));

        List<ContentPackage> finalPackages = new ArrayList<>(prependedPackages);
        finalPackages.addAll(released);
        finalPackages.addAll(extras);
        return new SetupMenu.ContentGroups(finalPackages, filters);
    }

    private String menuTitle() {
        String finalTitle = title;
        if (management != null && management.hasContentPackages()) {
            // Fit the narrow title area of the existing five-row resource pack.
            String name = management.displayName();
            finalTitle = name.length() <= 10 ? name + " | Content" : name;
        }
        if (titleIconPrefix != null && !titleIconPrefix.isEmpty() && !NightbreakSetup.needsVanillaIcons(player)
                && (!MENU_SKIN_PREFIX.equals(titleIconPrefix) || NightbreakSetupIcons.hasUsableResourcePack())) {
            finalTitle = ChatColor.WHITE + titleIconPrefix + finalTitle;
        }

        return finalTitle;
    }

    private record FilterDefinition(Material material,
                                    String name,
                                    Predicate<? extends ContentPackage> predicate) {
    }
}
