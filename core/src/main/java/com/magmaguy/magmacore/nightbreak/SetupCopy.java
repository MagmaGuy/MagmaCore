package com.magmaguy.magmacore.nightbreak;

import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

final class SetupCopy {
    static final String RESURRECTION_CHEST = "The only death chest plugin built for temporary EliteMobs worlds. "
            + "Build a chest at home to recover your drops even if the dungeon disappears when you die.";
    static final String LINKED = "§aNightbreak account linked! §7Manage your plugins with §f/nightbreak §7or §f/nb§7.";
    static final String PLUGIN_UPDATES = "Plugin updates are free to install manually. "
            + "A Nightbreak or Patreon subscription helps pay for our servers and enables in-game auto-updates "
            + "without a restart where supported.";

    static final Map<String, Language> LANGUAGES = new LinkedHashMap<>();
    static final Map<String, Preset> STYLES = new LinkedHashMap<>();

    static String shorten(String text, int limit) {
        return text.codePointCount(0, text.length()) <= limit ? text
                : text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }

    record Preset(String label, Material icon, String detail) {}

    // The target language files may not be installed until the player confirms.
    record Language(String label, String english, String question, String save, String back) {
        String heading() {
            return bilingual(english, label);
        }

        String prompt() {
            String text = "Switch to " + english + " on the next server restart?";
            return question.isEmpty() ? text : text + "\n\n" + question;
        }

        String saveLabel() {
            return bilingual("Save language", save);
        }

        String backLabel() {
            return bilingual("Back", back);
        }

        private static String bilingual(String first, String second) {
            return second.isEmpty() || first.equals(second) ? first : first + " / " + second;
        }
    }

    static {
        LANGUAGES.put("english", new Language("English", "English", "", "", ""));
        LANGUAGES.put("spanish", new Language("Español", "Spanish",
                "¿Cambiar a español al reiniciar el servidor?", "Guardar", "Volver"));
        LANGUAGES.put("french", new Language("Français", "French",
                "Passer au français au prochain redémarrage du serveur ?", "Enregistrer", "Retour"));
        LANGUAGES.put("german", new Language("Deutsch", "German",
                "Beim nächsten Serverneustart auf Deutsch wechseln?", "Speichern", "Zurück"));
        LANGUAGES.put("portuguese", new Language("Português (PT)", "Portuguese (PT)",
                "Mudar para português de Portugal ao reiniciar o servidor?", "Guardar", "Voltar"));
        LANGUAGES.put("portugueseBrazilian", new Language("Português (BR)", "Portuguese (BR)",
                "Mudar para português do Brasil ao reiniciar o servidor?", "Salvar", "Voltar"));
        LANGUAGES.put("italian", new Language("Italiano", "Italian",
                "Passare all’italiano al prossimo riavvio del server?", "Salva", "Indietro"));
        LANGUAGES.put("dutch", new Language("Nederlands", "Dutch",
                "Overschakelen naar het Nederlands zodra de server opnieuw opstart?", "Opslaan", "Terug"));
        LANGUAGES.put("polish", new Language("Polski", "Polish",
                "Zmienić język na polski po ponownym uruchomieniu serwera?", "Zapisz", "Wstecz"));
        LANGUAGES.put("czech", new Language("Čeština", "Czech",
                "Přepnout po příštím restartu serveru na češtinu?", "Uložit", "Zpět"));
        LANGUAGES.put("hungarian", new Language("Magyar", "Hungarian",
                "Átváltasz magyarra a szerver következő újraindításakor?", "Mentés", "Vissza"));
        LANGUAGES.put("romanian", new Language("Română", "Romanian",
                "Treci la limba română la următoarea repornire a serverului?", "Salvează", "Înapoi"));
        LANGUAGES.put("russian", new Language("Русский", "Russian",
                "Перейти на русский язык после перезапуска сервера?", "Сохранить", "Назад"));
        LANGUAGES.put("turkish", new Language("Türkçe", "Turkish",
                "Sunucu yeniden başlatıldığında Türkçeye geçilsin mi?", "Kaydet", "Geri"));
        LANGUAGES.put("vietnamese", new Language("Tiếng Việt", "Vietnamese",
                "Chuyển sang tiếng Việt khi máy chủ khởi động lại?", "Lưu", "Quay lại"));
        LANGUAGES.put("indonesian", new Language("Bahasa Indonesia", "Indonesian",
                "Beralih ke bahasa Indonesia saat server dimulai ulang?", "Simpan", "Kembali"));
        LANGUAGES.put("chineseSimplified", new Language("简体中文", "Simplified Chinese",
                "下次服务器重启时切换到简体中文吗？", "保存", "返回"));
        LANGUAGES.put("chineseTraditional", new Language("繁體中文", "Traditional Chinese",
                "下次伺服器重新啟動時切換至繁體中文嗎？", "儲存", "返回"));
        LANGUAGES.put("japanese", new Language("日本語", "Japanese",
                "次回のサーバー再起動時に日本語に切り替えますか？", "保存", "戻る"));
        LANGUAGES.put("korean", new Language("한국어", "Korean",
                "다음 서버 재시작 시 한국어로 변경할까요?", "저장", "뒤로"));

        STYLES.put("defaults", new Preset("§a§lRecommended defaults", Material.DIAMOND_SWORD,
                "Natural elite spawns, events, skills and loot."));
        STYLES.put("content", new Preset("§b§lContent only", Material.CHEST,
                "Skills and loot. No natural elite spawns or events."));
        STYLES.put("minimal", new Preset("§6§lNo progression", Material.MAP,
                "Dungeons and shrines only. No skills or elite loot."));
    }

    static String styles() {
        return STYLES.values().stream().map(p -> p.label + ":\n§r§f" + p.detail).collect(Collectors.joining("\n\n"));
    }

    static String invitation(int count, String summary, boolean worldEdit) {
        String packs = count + " free pack" + (count == 1 ? "" : "s");
        String text = count < 0 ? "I couldn't check the catalog. Try /nightbreak setup later."
                : count == 0 ? "There are no missing free packs for your plugins."
                : "Manually installing §b" + packs + "§f takes\nabout §e" + (count * 7L) + " minutes§f.\n\n"
                        + "If you link your server to a free Nightbreak account, you can install "
                        + (count > 1 ? "all " + count : "it") + " with §aone click!";
        text = "I made §bNightbreak.io§f so you can install our\ndungeons, shrines and models from in-game.\n\n"
                + text + "\n§eLinking is optional!";
        if (!summary.isBlank()) text += "\n\n" + summary;
        if (worldEdit) text += "\n§eAdd WorldEdit first for BetterStructures.";
        return text;
    }

    private SetupCopy() {}
}
