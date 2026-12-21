package com.magmaguy.magmacore.menus;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.List;

/** Unsigned decimal input for the keypad boards. Hosts own Apply, Cancel and the subject portrait. */
public final class MenuNumberInput {
    private final BigDecimal maximum;
    private final int decimals;
    private String value;
    private boolean replace = true;

    public MenuNumberInput(BigDecimal initial, BigDecimal maximum, int decimals) {
        this.maximum = maximum;
        this.decimals = decimals;
        value = initial.stripTrailingZeros().toPlainString();
    }

    public String display() { return value; }
    public BigDecimal amount() { return new BigDecimal(value); }

    /** Reject the entire keystroke on overflow. Never round a typed price. */
    public boolean press(String key) {
        String next = switch (key) {
            case "del" -> value.length() > 1 ? value.substring(0, value.length() - 1) : "0";
            case "clear" -> "0";
            case "." -> replace ? "0." : value + ".";
            case "-10", "-1", "+1", "+10" -> amount().add(new BigDecimal(key)).max(BigDecimal.ZERO).toPlainString();
            default -> {
                if (key.length() != 1 || key.charAt(0) < '0' || key.charAt(0) > '9')
                    throw new IllegalArgumentException("Invalid keypad key");
                yield replace || value.equals("0") ? key : value + key;
            }
        };
        if (key.equals(".") && (decimals == 0 || !replace && value.contains("."))) return false;
        BigDecimal number = new BigDecimal(next);
        if (number.scale() > decimals || number.compareTo(maximum) > 0) return false;
        value = next;
        replace = key.equals("clear") || key.startsWith("+") || key.startsWith("-");
        return true;
    }

    public void draw(MenuPanel panel, String clear, String delete, Runnable redraw, Runnable rejected) {
        var keys = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", decimals == 0 ? "clear" : ".", "0", "del");
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            String label = key.equals("del") ? delete : key.equals("clear") ? clear : key;
            button(panel, 3 + i % 3 * 2, i / 3, 2, key, label, ChatColor.WHITE, redraw, rejected);
        }
        for (String key : List.of("-10", "-1", "+1", "+10")) {
            int x = switch (key) { case "-10" -> 0; case "-1" -> 2; case "+1" -> 5; default -> 7; };
            button(panel, x, 4, 2, key, key, x < 3 ? ChatColor.GOLD : ChatColor.GREEN, redraw, rejected);
        }
        if (decimals > 0) button(panel, 1, 5, 3, "clear", clear, ChatColor.WHITE, redraw, rejected);
        if (!panel.skin || !panel.canvas.tryCaption(42, 3, 50, value, ChatColor.GOLD))
            panel.button(28, item(value), null);
    }

    private void button(MenuPanel panel, int x, int y, int w, String key, String label, ChatColor color,
                        Runnable redraw, Runnable rejected) {
        panel.canvas.label(15 + x * 18 + w * 9, y, w * 18 - 3, label, color);
        panel.region(x, y, w, 1, y * 9 + x + w / 2, panel.skin ? null : item(label), () -> {
            if (press(key)) redraw.run();
            else rejected.run();
        });
    }

    private static ItemStack item(String label) {
        var icon = new ItemStack(Material.PAPER);
        var meta = icon.getItemMeta();
        meta.setDisplayName(label);
        icon.setItemMeta(meta);
        return icon;
    }
}
