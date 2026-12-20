package com.magmaguy.magmacore.nightbreak;

/**
 * Player-facing text used by the shared Nightbreak changelog inbox.
 * <p>
 * Consumer plugins may supply configuration-backed or translated values through
 * {@link NightbreakPluginSpec}. Release-note bodies are deliberately not part of
 * this contract: they are remote, versioned content and are always rendered as
 * literal text.
 * <p>
 * Supported placeholders are {@code $plugin}, {@code $command}, {@code $prefix},
 * {@code $count}, {@code $component}, and {@code $version}, where relevant.
 */
public record NightbreakChangelogMessages(
        String prefix,
        String pendingNotice,
        String viewButton,
        String viewHover,
        String noUnread,
        String dialogTitle,
        String dialogExternalTitle,
        String omittedDialog,
        String releaseHeader,
        String dismissButton,
        String disableButton,
        String disableTooltip,
        String chatHeader,
        String omittedChat,
        String chatInstructions,
        String dismissedPage,
        String viewNextButton,
        String viewNextHover,
        String dismissedAll,
        String disabled,
        String unavailable,
        String adminOnly,
        String commandDescription,
        String commandUsage) {

    public NightbreakChangelogMessages {
        prefix = valueOrDefault(prefix, "§8[§6$plugin§8] §f");
        pendingNotice = valueOrDefault(pendingNotice, "$prefix§eNew changelogs are available. ");
        viewButton = valueOrDefault(viewButton, "§a§l[VIEW CHANGELOG]");
        viewHover = valueOrDefault(viewHover, "§7See what changed since your last review");
        noUnread = valueOrDefault(noUnread, "$prefix§7There are no unread changelogs.");
        dialogTitle = valueOrDefault(dialogTitle, "§6§l$plugin Changelogs");
        dialogExternalTitle = valueOrDefault(dialogExternalTitle, "$plugin Changelog");
        omittedDialog = valueOrDefault(omittedDialog,
                "§7$count older tracked release(s) were omitted to keep this digest readable.");
        releaseHeader = valueOrDefault(releaseHeader, "$component $version\n");
        dismissButton = valueOrDefault(dismissButton, "§aMark as read");
        disableButton = valueOrDefault(disableButton, "§cMute this plugin's changelogs");
        disableTooltip = valueOrDefault(disableTooltip,
                "§7Permanently hide changelog reminders for this plugin");
        chatHeader = valueOrDefault(chatHeader,
                "§8§m---------------- §6§l$plugin Changelogs §8§m----------------");
        omittedChat = valueOrDefault(omittedChat,
                "§7$count older release(s) were omitted from this digest.");
        chatInstructions = valueOrDefault(chatInstructions,
                "§7Use §f/$command dismiss §7to mark these changelogs as read, or §f/$command disable §7to permanently mute this plugin's changelogs.");
        dismissedPage = valueOrDefault(dismissedPage,
                "$prefix§7Changelogs marked as read. Older changelogs remain. ");
        viewNextButton = valueOrDefault(viewNextButton, "§a§l[VIEW NEXT]");
        viewNextHover = valueOrDefault(viewNextHover,
                "§7Open the next page of unread changelogs");
        dismissedAll = valueOrDefault(dismissedAll,
                "$prefix§7All changelogs marked as read.");
        disabled = valueOrDefault(disabled,
                "$prefix§7Changelog reminders have been permanently disabled for you.");
        unavailable = valueOrDefault(unavailable,
                "§cThe changelog service is not currently available.");
        adminOnly = valueOrDefault(adminOnly,
                "§cThis command is only available to plugin administrators in-game.");
        commandDescription = valueOrDefault(commandDescription,
                "Views unread $plugin changelogs.");
        commandUsage = valueOrDefault(commandUsage,
                "/$command [dismiss|disable]");
    }

    public static NightbreakChangelogMessages defaults() {
        return new NightbreakChangelogMessages(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }
}
