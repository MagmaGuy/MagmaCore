package com.magmaguy.magmacore.nightbreak;

import com.magmaguy.magmacore.menus.ContentPackage;
import com.magmaguy.magmacore.menus.NightbreakSetupIcons;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.ItemStackGenerator;
import com.magmaguy.magmacore.util.Logger;
import com.magmaguy.magmacore.util.SpigotMessage;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

public final class NightbreakSetupMenuHelper {
    private static final String SEPARATOR = NightbreakChatStyle.separator();

    private NightbreakSetupMenuHelper() {
    }

    public static ItemStack createItem(String displayName,
                                       List<String> description,
                                       Material material,
                                       String modelId,
                                       List<String> stateLore) {
        List<String> lore = new ArrayList<>(stateLore);
        lore.addAll(description);
        ItemStack itemStack = ItemStackGenerator.generateItemStack(material, displayName, lore);
        ItemMeta itemMeta = itemStack.getItemMeta();
        if (itemMeta != null) {
            itemMeta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            itemMeta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            itemMeta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            itemStack.setItemMeta(itemMeta);
        }
        NightbreakSetupIcons.applyItemModel(itemStack, modelId);
        return itemStack;
    }

    /** Puts {@code lines} (colour codes allowed) at the top of the item's lore. */
    public static ItemStack prependLore(ItemStack itemStack, List<String> lines) {
        if (itemStack == null || lines == null || lines.isEmpty()) return itemStack;
        ItemMeta itemMeta = itemStack.getItemMeta();
        if (itemMeta == null) return itemStack;
        List<String> lore = new ArrayList<>(ChatColorConverter.convert(lines));
        if (itemMeta.getLore() != null) lore.addAll(itemMeta.getLore());
        itemMeta.setLore(lore);
        itemStack.setItemMeta(itemMeta);
        return itemStack;
    }

    public static ItemStack createInstalledItem(String displayName, List<String> description) {
        return createInstalledItem(displayName, description, true);
    }

    static ItemStack createInstalledItem(String displayName, List<String> description, boolean canDisable) {
        return createItem(displayName, description, Material.GREEN_STAINED_GLASS_PANE,
                NightbreakSetupIcons.MODEL_CHECKMARK,
                List.of("&aContent is installed and up to date.",
                        canDisable ? "&7Click to disable (confirmation required)." : "&7Click for removal instructions."));
    }

    public static ItemStack createPartiallyInstalledItem(String displayName, List<String> description) {
        return createItem(displayName, description, Material.ORANGE_STAINED_GLASS_PANE,
                NightbreakSetupIcons.MODEL_GRAY_X,
                List.of("&6Content is only partially installed!",
                        "&7Some files appear to be missing or disabled.",
                        "&7Click to redownload and repair this package."));
    }

    public static ItemStack createNotInstalledItem(String displayName, List<String> description) {
        return createItem(displayName, description, Material.YELLOW_STAINED_GLASS_PANE,
                NightbreakSetupIcons.MODEL_GRAY_X,
                List.of("&eContent is downloaded but disabled.", "&7Click to install it."));
    }

    public static ItemStack createNotDownloadedItem(String displayName,
                                                    List<String> description,
                                                    String slug,
                                                    NightbreakAccount.AccessInfo accessInfo) {
        return createNotDownloadedItem(displayName, description, slug, accessInfo,
                List.of("&eContent is not downloaded yet.", "&7Click to download it."));
    }

    public static ItemStack createNotDownloadedItem(String displayName,
                                                    List<String> description,
                                                    String slug,
                                                    NightbreakAccount.AccessInfo accessInfo,
                                                    List<String> downloadLore) {
        if (slug == null || slug.isBlank())
            return createItem(displayName, description, Material.YELLOW_STAINED_GLASS_PANE,
                    NightbreakSetupIcons.MODEL_UNLOCKED, downloadLore);
        var access = downloadAccess(slug, SetupContent.linked(), accessInfo);
        if (access == DownloadAccess.DENIED) return createNeedsAccessItem(displayName, description, accessInfo);
        var badge = badge(NightbreakSetup.freePack(slug), access);
        var lore = new ArrayList<String>();
        lore.add(badge.label());
        switch (access) {
            case UNLINKED -> lore.add("&7Click for a link or manual download.");
            case UNKNOWN -> lore.add("&7Click to check and download.");
            case AVAILABLE -> lore.addAll(downloadLore);
        }
        return createItem(displayName, description, badge.material(), badge.model(), lore);
    }

    enum DownloadAccess { AVAILABLE, UNLINKED, UNKNOWN, DENIED }

    record Badge(Material material, String model, String label) {}

    static Badge badge(Boolean free, DownloadAccess access) {
        String tier = free == null ? "" : free ? "Free · " : "Premium · ";
        return switch (access) {
            case UNLINKED -> Boolean.TRUE.equals(free)
                    ? new Badge(Material.LIME_STAINED_GLASS_PANE, NightbreakSetupIcons.MODEL_UNLOCKED,
                            "&aFree · Link to install")
                    : new Badge(Material.YELLOW_STAINED_GLASS_PANE, NightbreakSetupIcons.MODEL_LOCKED_UNLINKED,
                            "&e" + tier + "Link to check access");
            case AVAILABLE -> new Badge(Material.LIGHT_BLUE_STAINED_GLASS_PANE, NightbreakSetupIcons.MODEL_UNLOCKED,
                    "&a" + tier + "Available to install");
            case DENIED -> new Badge(Material.PURPLE_STAINED_GLASS_PANE, NightbreakSetupIcons.MODEL_LOCKED_UNPAID,
                    "&c" + tier + "Locked");
            case UNKNOWN -> new Badge(Material.CLOCK, null, "&7" + tier + "Access not verified yet");
        };
    }

    public static String lockedLabel(String slug) {
        return badge(NightbreakSetup.freePack(slug), DownloadAccess.DENIED).label();
    }

    static DownloadAccess downloadAccess(String slug, boolean linked, NightbreakAccount.AccessInfo info) {
        if (slug == null || slug.isEmpty()) return DownloadAccess.AVAILABLE;
        if (!linked) return DownloadAccess.UNLINKED;
        // A pending or failed check must still allow the normal click-to-check path.
        if (info == null || info.isError() || !slug.equals(info.slug)) return DownloadAccess.UNKNOWN;
        return info.hasAccess ? DownloadAccess.AVAILABLE : DownloadAccess.DENIED;
    }

    public static boolean accessDenied(String slug, NightbreakAccount.AccessInfo info) {
        return info != null && !info.hasAccess && downloadAccess(slug, SetupContent.linked(), info) == DownloadAccess.DENIED;
    }

    public static ItemStack createComingSoonItem(String displayName, List<String> description) {
        return createItem(displayName, description, Material.CLOCK, null,
                List.of("&bComing soon!", "&7This content isn't released yet."));
    }

    public static ItemStack createNeedsAccessItem(String displayName,
                                                  List<String> description,
                                                  NightbreakAccount.AccessInfo accessInfo) {
        List<String> stateLore = new ArrayList<>();
        stateLore.add(lockedLabel(accessInfo == null ? null : accessInfo.slug));
        stateLore.add("&7Click to view access links.");
        if (accessInfo != null) {
            if (accessInfo.patreonLink != null && !accessInfo.patreonLink.isEmpty()) {
                stateLore.add("&5Available on Patreon");
            }
            if (accessInfo.itchLink != null && !accessInfo.itchLink.isEmpty()) {
                stateLore.add("&5Available on itch.io");
            }
        }
        return createItem(displayName, description, Material.PURPLE_STAINED_GLASS_PANE,
                NightbreakSetupIcons.MODEL_LOCKED_UNPAID,
                stateLore);
    }

    public static ItemStack createOutOfDateUpdatableItem(String displayName,
                                                         List<String> description,
                                                         String slug) {
        String modelId;
        if (slug == null || slug.isEmpty()) {
            modelId = NightbreakSetupIcons.MODEL_UPDATE;
        } else if (!NightbreakAccount.hasToken()) {
            modelId = NightbreakSetupIcons.MODEL_UPDATE_UNLINKED;
        } else {
            modelId = NightbreakSetupIcons.MODEL_UPDATE;
        }
        return createItem(displayName, description, Material.YELLOW_STAINED_GLASS_PANE,
                modelId,
                List.of("&eAn update is available!", "&7Click to download the update."));
    }

    public static ItemStack createOutOfDateNoAccessItem(String displayName,
                                                        List<String> description) {
        return createItem(displayName, description, Material.ORANGE_STAINED_GLASS_PANE,
                NightbreakSetupIcons.MODEL_UPDATE_UNPAID,
                List.of("&6An update is available!",
                        "&7You need account access before you can update it.",
                        "&7Click to view access links."));
    }

    /**
     * Sends a line whose command, {@code /nightbreaklogin}, prints a link that
     * connects this server to a Nightbreak account. Players can click it.
     */
    public static void sendLinkCommand(CommandSender sender, String prefix) {
        if (sender instanceof Player player) {
            player.spigot().sendMessage(
                    SpigotMessage.simpleMessage(prefix),
                    SpigotMessage.commandHoverMessage("&a/nightbreaklogin",
                            "&7Click to get a link that connects this server to your Nightbreak account.",
                            "/nightbreaklogin"));
        } else {
            Logger.sendSimpleMessage(sender, prefix + "&a/nightbreaklogin");
        }
    }

    public static void sendNoTokenPrompt(Player player, String pluginName, String contentUrl) {
        Logger.sendSimpleMessage(player, SEPARATOR);
        Logger.sendSimpleMessage(player, "&6Connect this server so " + pluginName + " can install content and download plugin updates from in-game.");
        sendLinkCommand(player, "&2Link this server: ");
        player.spigot().sendMessage(
                SpigotMessage.simpleMessage("&2" + pluginName + " content: "),
                SpigotMessage.hoverLinkMessage("&a" + contentUrl,
                        "&7Click to browse content for " + pluginName + ".",
                        contentUrl));
        Logger.sendSimpleMessage(player, SEPARATOR);
    }

    public static void sendTokenUpdatePrompt(CommandSender sender, String pluginName) {
        if (sender == null) return;
        Logger.sendSimpleMessage(sender, SEPARATOR);
        Logger.sendSimpleMessage(sender, "&e[" + pluginName + "] The saved account token needs to be updated.");
        sendLinkCommand(sender, "&7Link this server again with ");
        Logger.sendSimpleMessage(sender, "&7then try again.");
        Logger.sendSimpleMessage(sender, SEPARATOR);
    }

    public static void sendFirstTimeSetupResources(Player player, NightbreakFirstTimeSetupSpec spec) {
        Logger.sendSimpleMessage(player, "&8&m-----------------------------------------------------");
        if (NightbreakAccount.hasToken()) {
            Logger.sendSimpleMessage(player, "&2Nightbreak account: &aconnected");
        } else {
            sendLinkCommand(player, "&2Link this server: ");
        }
        player.spigot().sendMessage(
                SpigotMessage.simpleMessage("&2Plugin page: "),
                SpigotMessage.hoverLinkMessage("&9&n" + spec.contentUrl(),
                        "&7Click to browse " + spec.pluginDisplayName() + " content.",
                        spec.contentUrl()));
        player.spigot().sendMessage(
                SpigotMessage.simpleMessage("&2Content browser: "),
                SpigotMessage.commandHoverMessage("&a" + spec.setupCommand(),
                        "&7Click to open the " + spec.pluginDisplayName() + " setup menu.",
                        spec.setupCommand()));
        String recommendedCommand = recommendedPluginsCommand(spec);
        if (!recommendedCommand.isBlank()) {
            player.spigot().sendMessage(
                    SpigotMessage.simpleMessage("&2Recommended plugins: "),
                    SpigotMessage.commandHoverMessage("&a" + recommendedCommand,
                            "&7Click to see plugins that work well with " + spec.pluginDisplayName() + ".",
                            recommendedCommand));
        }
        if (spec.supportUrl() != null && !spec.supportUrl().isEmpty()) {
            player.spigot().sendMessage(
                    SpigotMessage.simpleMessage("&2Support: "),
                    SpigotMessage.hoverLinkMessage("&9&n" + spec.supportUrl(),
                            "&7Click to open the support link.",
                            spec.supportUrl()));
        }
        Logger.sendSimpleMessage(player, "&8&m-----------------------------------------------------");
    }

    public static void sendRecommendedSetupInstructions(Player player, NightbreakFirstTimeSetupSpec spec) {
        Logger.sendSimpleMessage(player, "&8&m-----------------------------------------------------");
        Logger.sendSimpleMessage(player, "&a" + spec.pluginDisplayName() + " setup is now marked as complete.");
        boolean connected = NightbreakAccount.hasToken();
        if (!connected) sendLinkCommand(player, "&7Optional account linking: ");
        player.spigot().sendMessage(
                SpigotMessage.simpleMessage("&7Open the setup menu with "),
                SpigotMessage.commandHoverMessage("&a" + spec.setupCommand(),
                        "&7Click to open the " + spec.pluginDisplayName() + " setup menu.",
                        spec.setupCommand()));
        String recommendedCommand = recommendedPluginsCommand(spec);
        if (!recommendedCommand.isBlank()) {
            player.spigot().sendMessage(
                    SpigotMessage.simpleMessage("&7Recommended plugins: "),
                    SpigotMessage.commandHoverMessage("&a" + recommendedCommand,
                            "&7Click to see plugins that work well with " + spec.pluginDisplayName() + ".",
                            recommendedCommand));
        }
        for (String note : spec.recommendedNotes()) {
            Logger.sendSimpleMessage(player, note);
        }
        Logger.sendSimpleMessage(player, "&8&m-----------------------------------------------------");
    }

    public static void sendManualDownloadMessage(CommandSender sender,
                                                 String downloadLink,
                                                 String importsFolderName,
                                                 String reloadCommand) {
        Logger.sendSimpleMessage(sender, SEPARATOR);
        if (sender instanceof Player player) {
            player.spigot().sendMessage(
                    SpigotMessage.simpleMessage("&6Download this package here: "),
                    SpigotMessage.hoverLinkMessage("&9&n" + downloadLink,
                            "&7Click to open the download link.",
                            downloadLink));
        } else {
            Logger.sendSimpleMessage(sender, "&6Download this package here: &9&n" + downloadLink);
        }
        Logger.sendSimpleMessage(sender, "&7Then put the downloaded file in the &f" + importsFolderName + "&7 folder.");
        if (reloadCommand != null && !reloadCommand.isEmpty()) {
            Logger.sendSimpleMessage(sender, "&7Finish by running &a" + reloadCommand + "&7.");
        }
        Logger.sendSimpleMessage(sender, SEPARATOR);
    }

    public static void sendAccessInfo(Player player,
                                      String packageName,
                                      NightbreakAccount.AccessInfo accessInfo,
                                      String contentUrl) {
        Logger.sendSimpleMessage(player, SEPARATOR);
        Logger.sendSimpleMessage(player, "&6You do not currently have access to " + packageName + "&6.");
        player.spigot().sendMessage(
                SpigotMessage.simpleMessage("&2Browse the content page: "),
                SpigotMessage.hoverLinkMessage("&a" + contentUrl,
                        "&7Click to open the content page.",
                        contentUrl));
        if (accessInfo != null) {
            if (accessInfo.patreonLink != null && !accessInfo.patreonLink.isEmpty()) {
                player.spigot().sendMessage(
                        SpigotMessage.simpleMessage("&2Patreon: "),
                        SpigotMessage.hoverLinkMessage("&a" + accessInfo.patreonLink,
                                "&7Click to open Patreon.",
                                accessInfo.patreonLink));
            }
            if (accessInfo.itchLink != null && !accessInfo.itchLink.isEmpty()) {
                player.spigot().sendMessage(
                        SpigotMessage.simpleMessage("&2itch.io: "),
                        SpigotMessage.hoverLinkMessage("&a" + accessInfo.itchLink,
                                "&7Click to open itch.io.",
                                accessInfo.itchLink));
            }
        }
        if (!NightbreakAccount.hasToken()) {
            sendLinkCommand(player, "&2Link this server: ");
        }
        Logger.sendSimpleMessage(player, SEPARATOR);
    }

    public static String getSeparator() {
        return SEPARATOR;
    }

    private static String recommendedPluginsCommand(NightbreakFirstTimeSetupSpec spec) {
        if (spec == null || spec.setupCommand() == null || spec.setupCommand().isBlank()) return "";
        String setupCommand = spec.setupCommand().trim();
        if (!setupCommand.endsWith(" setup")) return "";
        return setupCommand.substring(0, setupCommand.length() - " setup".length()) + " recommendedplugins";
    }
}
