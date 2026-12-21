package com.magmaguy.magmacore.menus;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/** Navigation shared by menus using MagmaCore.exportSharedAssets. Hosts supply their translated labels. */
public enum MenuNavigationIcon {
    PREVIOUS(Material.ARROW, "previous"),
    NEXT(Material.ARROW, "next"),
    BACK(Material.OAK_DOOR, "back"),
    SEARCH(Material.SPYGLASS, "search"),
    FILTER(Material.HOPPER, "filter"),
    TYPES(Material.CHEST, "types"),
    CLEAR(Material.MILK_BUCKET, "gray_x");

    private final Material fallback;
    private final String model;

    MenuNavigationIcon(Material fallback, String texture) {
        this.fallback = fallback;
        this.model = "nightbreak:ui/" + texture;
    }

    public String model() {
        return model;
    }

    /** A fresh button with the caller's formatted name and lore. Preserve the vanilla item without a pack. */
    public ItemStack item(String name, String... lore) {
        ItemStack item = new ItemStack(fallback);
        var meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(List.of(lore));
        item.setItemMeta(meta);
        NightbreakSetupIcons.applyItemModel(item, model);
        return item;
    }
}
