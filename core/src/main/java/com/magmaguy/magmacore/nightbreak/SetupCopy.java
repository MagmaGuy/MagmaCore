package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

final class SetupCopy {
    static final Map<String, String> LANGUAGES = new LinkedHashMap<>();
    static final Map<String, Preset> STYLES = new LinkedHashMap<>();

    static String shorten(String text, int limit) {
        return text.codePointCount(0, text.length()) <= limit ? text
                : text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }

    record Preset(String label, Material icon, String detail) {}

    static {
        LANGUAGES.put("english", "English");
        LANGUAGES.put("spanish", "Español");
        LANGUAGES.put("french", "Français");
        LANGUAGES.put("german", "Deutsch");
        LANGUAGES.put("portuguese", "Português (PT)");
        LANGUAGES.put("portugueseBrazilian", "Português (BR)");
        LANGUAGES.put("italian", "Italiano");
        LANGUAGES.put("dutch", "Nederlands");
        LANGUAGES.put("polish", "Polski");
        LANGUAGES.put("czech", "Čeština");
        LANGUAGES.put("hungarian", "Magyar");
        LANGUAGES.put("romanian", "Română");
        LANGUAGES.put("russian", "Русский");
        LANGUAGES.put("turkish", "Türkçe");
        LANGUAGES.put("vietnamese", "Tiếng Việt");
        LANGUAGES.put("indonesian", "Bahasa Indonesia");
        LANGUAGES.put("chineseSimplified", "简体中文");
        LANGUAGES.put("chineseTraditional", "繁體中文");
        LANGUAGES.put("japanese", "日本語");
        LANGUAGES.put("korean", "한국어");

        STYLES.put("defaults", new Preset("§aRecommended defaults", Material.DIAMOND_SWORD,
                "Natural elite spawns, events, skills and loot."));
        STYLES.put("content", new Preset("§bContent only", Material.CHEST,
                "Skills and loot. No natural elite spawns or events."));
        STYLES.put("minimal", new Preset("§6No progression", Material.MAP,
                "Dungeons and shrines. No skills or EliteMobs loot.\nNo natural elite spawns or events."));
    }

    static String styles() {
        return STYLES.values().stream().map(p -> p.label + "\n§f" + p.detail).collect(Collectors.joining("\n"));
    }

    static String invitation(int count, String summary, boolean worldEdit) {
        String packs = count + " free pack" + (count == 1 ? "" : "s");
        String text = count < 0 ? "I couldn't check the catalog. Try /nightbreak setup later."
                : count == 0 ? "There are no missing free packs for your plugins."
                : "I figure it takes about 7 minutes to manually install a pack.\n"
                        + (count > 1 ? "For §b" + packs + "§f, that's " + estimate(count * 7) + ".\n" : "")
                        + "\nLink your server to a free Nightbreak account,\nthen install "
                        + (count > 1 ? "all " + count : "it") + " with one click.";
        text = "I made §bNightbreak.io§f so you can add my dungeons,\n"
                + "shrines and models right here in Minecraft.\n\n" + text + "\n\n§eLinking is optional!";
        if (!summary.isBlank()) text += "\n\n" + summary;
        if (worldEdit) text += "\n§eBetterStructures needs WorldEdit before you restart.";
        return text;
    }

    private static String estimate(int minutes) {
        if (minutes < 60) return "about " + minutes + " minutes";
        int hours = minutes / 60;
        int remainder = minutes % 60;
        if (remainder >= 45) return "nearly " + (hours + 1) + " hours";
        return "about " + hours + (hours == 1 ? " hour" : " hours")
                + (remainder < 5 ? "" : " and " + remainder + " minutes");
    }

    private SetupCopy() {}
}
