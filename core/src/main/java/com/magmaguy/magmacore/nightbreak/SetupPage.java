package com.magmaguy.magmacore.nightbreak;

import com.google.gson.JsonElement;
import com.magmaguy.magmacore.dialog.DialogManager;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.menus.NightbreakSetupIcons;
import com.magmaguy.magmacore.util.VersionChecker;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.DyeColor;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.*;

import static com.magmaguy.magmacore.dialog.DialogManager.*;

/** A single page definition feeds both the native Java dialog and the chest menu. */
final class SetupPage implements InventoryHolder {
    static final String ACTION_PREFIX = "nightbreak:setup/";
    record Button(String id, String label, String detail, Material icon, String url) {}
    record Choice(String slug, String name, String benefit, boolean additional, boolean selected) {
        Choice toggled() {
            return new Choice(slug, name, benefit, additional, !selected);
        }
    }

    final String token = UUID.randomUUID().toString();
    final List<Button> actions = new ArrayList<>();
    final List<Choice> choices = new ArrayList<>();
    final List<JsonElement> sections = new ArrayList<>();
    final Map<Integer, String> slots = new HashMap<>();
    private final String title;
    private final String heading;
    private final String body;
    private final int columns;
    String intro = "";
    boolean preview;
    private Inventory inventory;

    SetupPage(String title, String heading, String body, int columns) {
        this.title = title;
        this.heading = heading;
        this.body = body;
        this.columns = columns;
    }

    void button(String id, String label, Material icon, String detail) {
        actions.add(new Button(id, label, detail, icon, null));
    }

    void link(String label, String url, String detail) {
        actions.add(new Button("url" + actions.size(), label, detail, Material.MAP, url));
    }

    static boolean inventoryClient(Player player) {
        if (VersionChecker.serverVersionOlderThan(21, 6)) return true;
        if (api(player, "floodgate", "org.geysermc.floodgate.api.FloodgateApi", "getInstance", "isFloodgatePlayer")
                || api(player, "Geyser-Spigot", "org.geysermc.geyser.api.GeyserApi", "api", "isBedrockPlayer")) return true;
        var via = Bukkit.getPluginManager().getPlugin("ViaVersion");
        if (via != null && via.isEnabled()) {
            try {
                var loader = via.getClass().getClassLoader();
                Object api = Class.forName("com.viaversion.viaversion.api.Via", false, loader).getMethod("getAPI").invoke(null);
                Object protocol = api.getClass().getMethod("getPlayerVersion", UUID.class).invoke(api, player.getUniqueId());
                if (protocol instanceof Integer version && version < 771) return true;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // Optional API. The explicit inventory command also works behind a proxy.
            }
        }
        // Floodgate's default UUID range is also used when the bridge runs only on the proxy.
        return player.getUniqueId().getMostSignificantBits() == 0;
    }

    private static boolean api(Player player, String pluginName, String name, String accessor, String method) {
        var bridge = Bukkit.getPluginManager().getPlugin(pluginName);
        if (bridge == null || !bridge.isEnabled()) return false;
        try {
            var type = Class.forName(name, false, bridge.getClass().getClassLoader());
            Object api = type.getMethod(accessor).invoke(null);
            return Boolean.TRUE.equals(type.getMethod(method, UUID.class).invoke(api, player.getUniqueId()));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return false;
        }
    }

    void dialog(Player player) {
        DialogManager.sendDialog(player, dialogBuilder(), this);
    }

    String actionId(int index) {
        return ACTION_PREFIX + token + "/" + index;
    }

    MultiActionDialogBuilder dialogBuilder() {
        // A separate footer would push the actions off a 240px-tall GUI with four checkboxes.
        boolean compact = choices.size() >= 3;
        int across = compact ? 3 : columns;
        var dialog = new MultiActionDialogBuilder().title("§6§lNightbreak  §7|  §f" + title)
                .canCloseWithEscape(true).pause(false).columns(across);
        if (preview) dialog.afterAction(AfterAction.NONE);
        // The client centers the entire dialog using its widest row, including the body.
        // Keep it within the 320 GUI pixels available at Minecraft's largest automatic scale.
        dialog.addBody(PlainMessageBody.of((intro.isBlank() ? "" : "§f" + intro + (compact ? "\n" : "\n\n"))
                + "§e" + heading + (body.isBlank() ? "" : "\n\n§f" + body)).width(276));
        for (var section : sections) dialog.addBody(PlainMessageBody.of(section).width(276));
        for (int i = 0; i < choices.size(); i++) {
            Choice choice = choices.get(i);
            String key = "p" + i;
            boolean startsAdditional = i > 0 && choice.additional && !choices.get(i - 1).additional;
            String label = (startsAdditional ? "§eAlso recommended:\n§b" : "§b") + choice.name;
            dialog.addInput(BooleanInput.of(key, label + " §8• §f" + choice.benefit).initial(choice.selected));
        }
        for (int i = 0; i < actions.size(); i++) {
            Button button = actions.get(i);
            Action action = button.url != null ? new OpenUrlAction(button.url)
                    : choices.isEmpty() ? new CustomAction(actionId(i)) : new DynamicCustomAction(actionId(i));
            int width = switch (across) {
                case 3 -> 96;
                case 2 -> 136;
                default -> 220;
            };
            String label = compact ? switch (button.id) {
                case "preview" -> "§bView online";
                case "libsdisguises" -> "§bLibsDisguises";
                default -> button.label;
            } : button.label;
            var control = ActionButton.of(label, action).width(width);
            if (!SetupCopy.LANGUAGES.containsKey(button.id) && !button.detail.isBlank() && !body.contains(button.detail))
                control.tooltip(button.detail);
            // A multi-action dialog needs at least one regular button, even on an empty list.
            if (!compact && button.id.equals("back") && actions.size() > 1) dialog.exitAction(control);
            else dialog.addAction(control);
        }
        return dialog;
    }

    void chest(Player player) {
        String pageName = heading.startsWith("Choose a language") ? "Language"
                : heading.startsWith("Choose a play style") ? "Play style"
                : !choices.isEmpty() ? "Free plugins"
                : heading.equals("Save server setup") ? "Save setup"
                : heading.startsWith("Easily install") ? "Link account" : title.split("  §b")[0];
        String counter = title.contains("  §b") ? title.substring(title.indexOf("  §b")).replace("§b", "§3") : "";
        inventory = Bukkit.createInventory(this, 54, "§6Nightbreak §8· " + pageName + counter);
        draw(player);
        player.openInventory(inventory);
    }

    void draw(Player player) {
        inventory.clear();
        slots.clear();
        inventory.setItem(4, item(Material.WRITABLE_BOOK, "§e" + heading,
                intro.isBlank() ? body : intro + (body.isBlank() ? "" : "\n\n" + body)));
        int size = choices.size();
        for (int i = 0; i < size; i++) {
            Choice choice = choices.get(i);
            int slot = centered(i, size, 2);
            slots.put(slot, "toggle" + i);
            inventory.setItem(slot, item(choice.selected ? Material.LIME_DYE : Material.GRAY_DYE,
                    (choice.selected ? "§a✓ " : "§7○ ") + choice.name,
                    (choice.additional ? "§eAlso recommended\n" : "") + choice.benefit
                            + (choice.slug.equals("resurrectionchest") ? "\n" + SetupCopy.RESURRECTION_CHEST : "")
                            + "\n\n" + (choice.selected ? "§aSelected · Tap to remove" : "§7Tap to select")));
        }
        var buttons = actions.stream().filter(b -> !b.id.equals("back")).toList();
        for (Button button : actions) {
            int i = buttons.indexOf(button);
            int slot = i < 0 ? 45 : buttons.size() > (size > 0 ? 5 : 4) ? 10 + i / 7 * 9 + i % 7
                    : centered(i, buttons.size(), size > 0 ? 4 : 3);
            slots.put(slot, button.id);
            MenuNavigationIcon navigation = switch (button.id) {
                case "back" -> MenuNavigationIcon.BACK;
                case "next" -> MenuNavigationIcon.NEXT;
                case "previous" -> MenuNavigationIcon.PREVIOUS;
                default -> null;
            };
            if (navigation != null) inventory.setItem(slot, NightbreakSetupIcons.forViewer(player,
                    navigation.item("§r" + button.label, button.detail)));
            else inventory.setItem(slot, SetupCopy.LANGUAGES.containsKey(button.id) ? languageItem(button)
                    : item(button.icon, button.label, button.detail));
        }
    }

    // Vanilla banner patterns give touch users visual cues even before they inspect an item.
    private static ItemStack languageItem(Button button) {
        return switch (button.id) {
            case "english" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.STRAIGHT_CROSS);
            case "spanish" -> banner(button, Material.YELLOW_BANNER, DyeColor.RED, PatternType.STRIPE_TOP, DyeColor.RED, PatternType.STRIPE_BOTTOM);
            case "french" -> banner(button, Material.WHITE_BANNER, DyeColor.BLUE, PatternType.STRIPE_LEFT, DyeColor.RED, PatternType.STRIPE_RIGHT);
            case "german" -> banner(button, Material.RED_BANNER, DyeColor.BLACK, PatternType.STRIPE_TOP, DyeColor.YELLOW, PatternType.STRIPE_BOTTOM);
            case "portuguese" -> banner(button, Material.RED_BANNER, DyeColor.GREEN, PatternType.HALF_VERTICAL, DyeColor.YELLOW, PatternType.CIRCLE);
            case "portugueseBrazilian" -> banner(button, Material.GREEN_BANNER, DyeColor.YELLOW, PatternType.RHOMBUS, DyeColor.BLUE, PatternType.CIRCLE);
            case "italian" -> banner(button, Material.WHITE_BANNER, DyeColor.GREEN, PatternType.STRIPE_LEFT, DyeColor.RED, PatternType.STRIPE_RIGHT);
            case "dutch" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.STRIPE_TOP, DyeColor.BLUE, PatternType.STRIPE_BOTTOM);
            case "polish" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.HALF_HORIZONTAL_BOTTOM);
            case "czech" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.HALF_HORIZONTAL_BOTTOM, DyeColor.BLUE, PatternType.TRIANGLE_TOP);
            case "hungarian" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.STRIPE_TOP, DyeColor.GREEN, PatternType.STRIPE_BOTTOM);
            case "romanian" -> banner(button, Material.YELLOW_BANNER, DyeColor.BLUE, PatternType.STRIPE_LEFT, DyeColor.RED, PatternType.STRIPE_RIGHT);
            case "russian" -> banner(button, Material.BLUE_BANNER, DyeColor.WHITE, PatternType.STRIPE_TOP, DyeColor.RED, PatternType.STRIPE_BOTTOM);
            case "turkish" -> banner(button, Material.RED_BANNER, DyeColor.WHITE, PatternType.CIRCLE);
            case "vietnamese" -> banner(button, Material.RED_BANNER, DyeColor.YELLOW, PatternType.RHOMBUS);
            case "indonesian" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.HALF_HORIZONTAL);
            case "chineseSimplified" -> banner(button, Material.RED_BANNER, DyeColor.YELLOW, PatternType.SQUARE_TOP_LEFT);
            case "chineseTraditional" -> banner(button, Material.RED_BANNER, DyeColor.BLUE, PatternType.SQUARE_TOP_LEFT);
            case "japanese" -> banner(button, Material.WHITE_BANNER, DyeColor.RED, PatternType.CIRCLE);
            case "korean" -> banner(button, Material.WHITE_BANNER, DyeColor.BLUE, PatternType.CIRCLE, DyeColor.RED, PatternType.STRIPE_MIDDLE);
            default -> item(button.icon, button.label, button.detail);
        };
    }

    private static ItemStack banner(Button button, Material base, DyeColor first, PatternType pattern) {
        return banner(button, base, first, pattern, null, null);
    }

    private static ItemStack banner(Button button, Material base, DyeColor first, PatternType pattern,
                                    DyeColor second, PatternType overlay) {
        var stack = item(base, button.label, button.detail);
        BannerMeta meta = (BannerMeta) stack.getItemMeta();
        meta.addPattern(new Pattern(first, pattern));
        if (second != null) meta.addPattern(new Pattern(second, overlay));
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        stack.setItemMeta(meta);
        return stack;
    }

    private static int centered(int index, int count, int row) {
        return row * 9 + 4 + (2 * index - count + 1);
    }

    /** Keep inventory changelog text readable in the book's tooltip even on a small screen. */
    static List<String> textPages(String text) {
        var pages = new ArrayList<String>();
        var lines = new ArrayList<String>();
        for (String line : text.strip().split("\\R")) {
            int start = 0;
            do {
                int end = start;
                for (int i = 0; i < 35 && end < line.length(); i++)
                    end += Character.charCount(line.codePointAt(end));
                if (end < line.length()) {
                    int space = end;
                    while (space > start && line.charAt(space) != ' ') space--;
                    if (space > start) end = space;
                }
                lines.add(line.substring(start, end));
                start = end;
                while (start < line.length() && Character.isWhitespace(line.charAt(start))) start++;
                if (lines.size() == 8) {
                    pages.add(String.join("\n", lines));
                    lines.clear();
                }
            } while (start < line.length());
        }
        if (!lines.isEmpty()) pages.add(String.join("\n", lines));
        return pages;
    }

    private static ItemStack item(Material material, String name, String detail) {
        var stack = new ItemStack(material);
        var meta = stack.getItemMeta();
        meta.setDisplayName("§r" + name);
        var lore = new ArrayList<String>();
        for (String line : detail.split("\n")) {
            String color = "§7";
            while (line.length() > 35) {
                int space = line.lastIndexOf(' ', 35);
                if (space <= 0) break;
                String part = color + line.substring(0, space);
                lore.add(part);
                color = ChatColor.getLastColors(part);
                line = line.substring(space + 1);
            }
            lore.add(color + line);
        }
        meta.setLore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    @Override public Inventory getInventory() {
        return inventory;
    }
}
