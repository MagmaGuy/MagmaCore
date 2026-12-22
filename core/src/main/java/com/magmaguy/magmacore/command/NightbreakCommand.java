package com.magmaguy.magmacore.command;

import com.magmaguy.magmacore.nightbreak.NightbreakCatalogMenu;
import com.magmaguy.magmacore.nightbreak.NightbreakSetup;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public class NightbreakCommand extends AdvancedCommand {
    private final JavaPlugin plugin;

    public NightbreakCommand(JavaPlugin plugin) {
        super(new ArrayList<>());
        this.plugin = plugin;
        setUsage("/nightbreak [setup [inventory]|later|content|updates|new [on|off]|changelogs [on|off]|plugins|settings|notifications|attention|explore]");
        setDescription("Manage plugins, discover new packs, review updates and read changelogs.");
        setSenderType(SenderType.ANY);
    }

    @Override
    public void execute(CommandData commandData) {
        String[] args = commandData.getArgs();
        if (args.length == 0 || !"plugins".equalsIgnoreCase(args[0])) {
            if (commandData.getCommandSender() instanceof Player player) NightbreakSetup.command(player, args);
            else Logger.sendMessage(commandData.getCommandSender(), "&eUsage: /nightbreak plugins");
            return;
        }
        if (!commandData.getCommandSender().hasPermission("nightbreak.plugins")) {
            Logger.sendMessage(commandData.getCommandSender(), "&cYou need nightbreak.plugins to browse plugins.");
            return;
        }

        if (commandData.getCommandSender() instanceof Player player) {
            NightbreakCatalogMenu.openGlobalCatalog(plugin, player);
            return;
        }

        NightbreakCatalogMenu.sendGlobalCatalog(commandData.getCommandSender());
    }

    @Override
    public List<String> onTabComplete(String[] args) {
        if (args.length == 1) return List.of("setup", "later", "content", "updates", "new", "changelogs", "plugins", "settings", "notifications", "attention", "explore").stream()
                .filter(name -> name.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 2 && (args[0].equalsIgnoreCase("changelogs") || args[0].equalsIgnoreCase("new")))
            return List.of("on", "off", "inventory").stream()
                    .filter(name -> name.startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 2 && (args[0].equalsIgnoreCase("setup") || args[0].equalsIgnoreCase("updates")))
            return List.of("inventory");
        return List.of();
    }
}
