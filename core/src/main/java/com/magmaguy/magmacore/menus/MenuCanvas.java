package com.magmaguy.magmacore.menus;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.ChatColor;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Chest artwork and captions. Coordinates are relative to the 192 px board.
 * Its first slot begins at (15,31), and the vanilla title begins at (16,20).
 * Install into the generated pack once before opening skinned inventories.
 */
public final class MenuCanvas {
    public enum Board {
        SHORT2, SHORT3, WIDE2, WIDE3, SPLIT2, SPLIT3, GALLERY1, GALLERY2, GALLERY3,
        PROFILE, PROFILE_ACTIONS, SHELF, RECIPE, GUIDE, CONFIRM, PLAIN, SUMMARY, PICKER, EMPTY, GRID, MATERIALS,
        EDITOR, EDITOR_INACTIVE, CHOICES, KEYPAD, KEYPAD_ADD, REVIEW, DECISION, ROWS;

        public int rows() { return this == SHORT2 || this == SHORT3 || this == SUMMARY ? 4 : 6; }
        private int height() { return 45 + rows() * 18; }
        private char glyph() { return (char) (0xec40 + ordinal()); }
    }

    /** The advance is the rightmost painted pixel plus spacing (Minecraft trims transparent columns). */
    public record Sprite(char glyph, String resource, int height, int top, int advance) {}

    private static final int LETTERS = 0xed00;
    private static final int[] BASELINES = {36, 54, 72, 90, 108, 126, 117, 81, 93, 63, 112, 86, 94, 104};
    private static final int[] WIDTHS = widths();
    private final StringBuilder title = new StringBuilder();
    private int x = 16;

    public MenuCanvas(Board board) {
        stamp(0, board.glyph(), 193);
    }

    public MenuCanvas sprite(int left, Sprite sprite) {
        return stamp(left, sprite.glyph(), sprite.advance());
    }

    public MenuCanvas stamp(int left, char glyph, int advance) {
        move(left);
        title.append(ChatColor.WHITE).append(glyph);
        x += advance;
        return this;
    }

    private void move(int target) {
        int base = target < x ? 0xec08 : 0xec00;
        for (int n = Math.abs(target - x), i = 0; n > 0; n >>= 1, i++)
            if ((n & 1) != 0) title.append((char) (base + i));
        x = target;
    }

    public MenuCanvas label(int center, int row, int width, String text) {
        return label(center, row, width, text, ChatColor.WHITE);
    }

    /** Rows 0-5 are slot centers. 6-13 are intermediate caption positions on the boards. */
    public MenuCanvas label(int center, int row, int width, String text, ChatColor color) {
        if (row < 0 || row >= BASELINES.length) throw new IllegalArgumentException("Invalid caption row");
        String plain = plain(text);
        int length = 0;
        StringBuilder chars = new StringBuilder();
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c < 32 || c > 126) c = '?';
            if (length + WIDTHS[c] > width) {
                while (length + 6 > width && !chars.isEmpty()) {
                    int last = chars.charAt(chars.length() - 1);
                    length -= WIDTHS[last == ' ' ? 32 : last - LETTERS - row * 96 + 33];
                    chars.setLength(chars.length() - 1);
                }
                chars.append(String.valueOf((char) (LETTERS + row * 96 + '.' - 33)).repeat(3));
                length += 6;
                break;
            }
            length += WIDTHS[c];
            chars.append(c == ' ' ? ' ' : (char) (LETTERS + row * 96 + c - 33));
        }
        move(center - length / 2);
        title.append(color).append(chars);
        x += length;
        return this;
    }

    public MenuCanvas caption(int center, int width, String text) {
        if (!tryCaption(center, 3, width, text, ChatColor.WHITE)) label(center, 3, width, text);
        return this;
    }

    /** Paint the entire value or nothing, so a price can never look smaller through truncation. */
    public boolean tryCaption(int center, int row, int width, String text, ChatColor color) {
        String value = clean(text);
        if (fits(value, width)) {
            label(center, row, width, value, color);
            return true;
        }
        // Rows 3 and 4 have extra glyphs four pixels above and below their usual baseline.
        if (row != 3 && row != 4) return false;
        for (int i = value.indexOf(' '); i >= 0; i = value.indexOf(' ', i + 1)) {
            String first = value.substring(0, i), second = value.substring(i + 1);
            if (fits(first, width) && fits(second, width)) {
                label(center, row == 3 ? 11 : 13, width, first, color);
                label(center, row == 3 ? 12 : 10, width, second, color);
                return true;
            }
        }
        return false;
    }

    public static boolean fits(String text, int limit) {
        int pixels = 0;
        for (char c : plain(text).toCharArray()) {
            if (c < 32 || c > 126) return false;
            pixels += WIDTHS[c];
        }
        return pixels <= limit;
    }

    private static String plain(String s) {
        return Normalizer.normalize(clean(s), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }

    private static String clean(String s) {
        return ChatColor.stripColor(s).replaceAll("[\\p{Cntrl}\\p{Co}]", "").trim();
    }

    /** Emit vanilla text last so names can use the client's own language fonts. */
    public String title(String heading) {
        StringBuilder name = new StringBuilder();
        int width = 0;
        for (int cp : clean(heading).codePoints().toArray()) {
            int advance = switch (cp) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case 'l', '\'' -> 3;
                case ' ', 't', 'I', '[', ']' -> 4;
                case 'f', 'k', '<', '>' -> 5;
                default -> cp > 255 ? 9 : 6;
            };
            if (width + advance > 136) break;
            width += advance;
            name.appendCodePoint(cp);
        }
        move(96 - width / 2);
        return title.toString() + ChatColor.GOLD + name;
    }

    private static InputStream asset(String name) throws IOException {
        var input = MenuCanvas.class.getResourceAsStream("/menu-ui/" + name + ".png");
        if (input == null) throw new IOException("Missing menu-ui/" + name + ".png");
        return input;
    }

    private static int[] widths() {
        int[] widths = new int[127];
        widths[32] = 4;
        try (var in = asset("letters")) {
            var image = ImageIO.read(in);
            for (int i = 0; i < 94; i++)
                for (int col = 0; col < 8; col++)
                    for (int row = 0; row < 8; row++)
                        if ((image.getRGB(i % 16 * 8 + col, i / 16 * 8 + row) >>> 24) != 0)
                            widths[i + 33] = col + 2;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return widths;
    }

    /** Append to an existing default font, preserving the host's other providers. */
    public static void install(Path assets, List<Sprite> sprites) throws IOException {
        Path font = assets.resolve("minecraft/font/default.json");
        Files.createDirectories(font.getParent());
        JsonObject json = Files.exists(font) ? JsonParser.parseString(Files.readString(font)).getAsJsonObject() : new JsonObject();
        JsonArray providers = json.has("providers") ? json.getAsJsonArray("providers") : new JsonArray();
        json.add("providers", providers);
        JsonObject spaces = new JsonObject(), moves = new JsonObject();
        spaces.addProperty("type", "space");
        spaces.add("advances", moves);
        for (int i = 0; i < 8; i++) {
            moves.addProperty(Character.toString(0xec00 + i), 1 << i);
            moves.addProperty(Character.toString(0xec08 + i), -(1 << i));
        }
        providers.add(spaces);
        Path folder = Files.createDirectories(assets.resolve("nightbreak/textures/gui/menu"));
        for (Board board : Board.values()) {
            String name = board.name().toLowerCase(Locale.ROOT);
            copy(folder, name);
            bitmap(providers, "nightbreak:gui/menu/" + name + ".png", board.height(), 0, List.of("" + board.glyph()));
        }
        copy(folder, "letters");
        for (int row = 0; row < BASELINES.length; row++) {
            List<String> lines = new ArrayList<>();
            for (int line = 0; line < 6; line++) {
                StringBuilder letters = new StringBuilder();
                for (int i = 0; i < 16; i++) {
                    int c = line * 16 + i;
                    letters.append(c < 94 ? (char) (LETTERS + row * 96 + c) : '\0');
                }
                lines.add(letters.toString());
            }
            bitmap(providers, "nightbreak:gui/menu/letters.png", 8, BASELINES[row], lines);
        }
        for (var sprite : sprites)
            bitmap(providers, sprite.resource(), sprite.height(), sprite.top(), List.of("" + sprite.glyph()));
        Files.writeString(font, json.toString());
    }

    private static void copy(Path folder, String name) throws IOException {
        try (var in = asset(name)) {
            Files.copy(in, folder.resolve(name + ".png"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void bitmap(JsonArray providers, String path, int height, int top, List<String> chars) {
        var bitmap = new JsonObject();
        bitmap.addProperty("type", "bitmap");
        bitmap.addProperty("file", path);
        bitmap.addProperty("height", height);
        bitmap.addProperty("ascent", 27 - top);
        var lines = new JsonArray();
        chars.forEach(lines::add);
        bitmap.add("chars", lines);
        providers.add(bitmap);
    }
}
