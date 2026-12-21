package com.magmaguy.magmacore.menus;

import org.bukkit.ChatColor;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** A chest board with translated controls. Hosts own pack detection and session lifetime. */
public class MenuPanel {
    public interface Host {
        boolean skin();
        PagedMenu.View create(String title, int rows);
        void show(PagedMenu.View view);
    }

    public record Option(String label, int count, boolean selected, Supplier<ItemStack> icon, Runnable select) {}
    public record Navigation(String back, String previous, String next) {}

    private final Host owner;
    private final String heading;
    protected final MenuCanvas.Board board;
    protected final int rows;
    private final List<Consumer<PagedMenu.View>> buttons = new ArrayList<>();
    public final boolean skin;
    public final MenuCanvas canvas;

    public MenuPanel(Host owner, MenuCanvas.Board board, String heading) {
        this.owner = owner;
        this.board = board;
        this.heading = heading;
        this.rows = board.rows();
        this.skin = owner.skin();
        this.canvas = new MenuCanvas(board);
    }

    public void button(int slot, ItemStack item, Runnable click) {
        buttons.add(view -> view.button(slot, item, click));
    }

    public void region(int x, int y, int w, int h, int slot, ItemStack item, Runnable click) {
        buttons.add(view -> view.region(x, y, w, h, slot, item, click));
    }

    public void nav(int slot, MenuNavigationIcon icon, String label, Runnable click, String... lore) {
        button(slot, icon.item(label, lore), click);
    }

    public PagedMenu.View build() {
        var view = owner.create(skin ? canvas.title(heading) : heading, rows);
        buttons.forEach(button -> button.accept(view));
        return view;
    }

    public void show() {
        owner.show(build());
    }

    /** Keep the footer available for the host's relevant recovery actions. */
    public static MenuPanel empty(Host host, String title, ItemStack icon, String message, String detail) {
        var panel = new MenuPanel(host, MenuCanvas.Board.EMPTY, title);
        panel.button(13, icon, null);
        panel.canvas.label(96, 2, 150, message, ChatColor.GOLD).label(96, 3, 150, detail);
        return panel;
    }

    /** A named row spanning the inventory, with an icon and a right-aligned total. */
    public void row(int row, String name, int count, boolean selected, ItemStack icon, Runnable select) {
        canvas.label(89, row, 109, name, selected ? ChatColor.GOLD : ChatColor.WHITE)
                .label(160, row, 30, Integer.toString(count), ChatColor.GOLD);
        region(0, row, 9, 1, row * 9, icon, select);
    }

    /** Five whole-row choices per page, with lazy icons and a count for each filter. */
    public static void picker(Host host, String title, List<Option> options, Navigation labels, Runnable back) {
        int selected = 0;
        for (int i = 0; i < options.size(); i++)
            if (options.get(i).selected()) { selected = i; break; }
        picker(host, title, List.copyOf(options), labels, back, selected / 5);
    }

    private static void picker(Host host, String title, List<Option> options, Navigation labels, Runnable back, int page) {
        var panel = new MenuPanel(host, MenuCanvas.Board.PICKER, title);
        int start = page * 5;
        for (int i = start; i < Math.min(start + 5, options.size()); i++) {
            var option = options.get(i);
            int row = i - start;
            String name = (option.selected ? "> " : "") + option.label;
            String count = Integer.toString(option.count);
            var icon = option.icon.get().clone();
            var meta = icon.getItemMeta();
            meta.setDisplayName(name + ChatColor.GRAY + " (" + count + ")");
            icon.setItemMeta(meta);
            panel.row(row, MenuCanvas.fits(name, 109) ? name : option.label, option.count, option.selected, icon, option.select);
        }
        panel.nav(45, MenuNavigationIcon.BACK, labels.back, back);
        int pages = Math.max(1, (options.size() + 4) / 5);
        if (page > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, labels.previous,
                () -> picker(host, title, options, labels, back, page - 1));
        if (page + 1 < pages) panel.nav(50, MenuNavigationIcon.NEXT, labels.next,
                () -> picker(host, title, options, labels, back, page + 1));
        panel.canvas.label(96, 5, 34, (page + 1) + "/" + pages);
        panel.show();
    }
}
