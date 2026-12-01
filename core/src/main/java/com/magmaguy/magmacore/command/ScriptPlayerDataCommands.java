package com.magmaguy.magmacore.command;

import com.magmaguy.magmacore.command.arguments.ListStringCommandArgument;
import com.magmaguy.magmacore.command.arguments.PlayerCommandArgument;
import com.magmaguy.magmacore.scripting.ScriptPlayerData;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * The admin commands for {@link ScriptPlayerData}, for a plugin to register under its own root command:
 * {@code playerdata clear <player> [key]}, {@code playerdata clearall <key>} and {@code playerdata wipe}. They act
 * on the space of the plugin that registers them.
 */
public final class ScriptPlayerDataCommands {
    private ScriptPlayerDataCommands() {
    }

    /** {@code root} is the plugin's command as typed, such as {@code em}. */
    public static List<AdvancedCommand> create(String root, String permission) {
        return List.of(new Clear(root, permission), new ClearAll(root, permission), new Wipe(root, permission));
    }

    private static final class Clear extends AdvancedCommand {
        private Clear(String root, String permission) {
            super(List.of("playerdata"));
            addLiteral("clear");
            addArgument("player", new PlayerCommandArgument());
            addOptionalArgument("key", new ListStringCommandArgument("<key>"));
            setUsage("/" + root + " playerdata clear <player> [key]");
            setPermission(permission);
            setDescription("Removes one key, or every key, that Lua scripts stored on an online player.");
        }

        @Override
        public void execute(CommandData commandData) {
            String name = commandData.getStringArgument("player");
            Player player = name == null ? null : Bukkit.getPlayerExact(name);
            if (player == null) {
                Logger.sendMessage(commandData.getCommandSender(), "&c" + name + " is not online. Script data of an "
                        + "offline player cannot be changed; clear the key for everyone with clearall instead.");
                return;
            }
            String key = commandData.getStringArgument("key");
            try {
                boolean removed = key == null ? ScriptPlayerData.clear(player) : ScriptPlayerData.remove(player, key);
                Logger.sendMessage(commandData.getCommandSender(), removed
                        ? "&aRemoved " + (key == null ? "all script data" : "'" + key + "'") + " from "
                        + player.getName() + "."
                        : "&e" + player.getName() + " had no " + (key == null ? "script data" : "'" + key + "'")
                        + ".");
            } catch (IllegalArgumentException invalidKey) {
                Logger.sendMessage(commandData.getCommandSender(), "&c" + invalidKey.getMessage());
            }
        }
    }

    private static final class ClearAll extends AdvancedCommand {
        private ClearAll(String root, String permission) {
            super(List.of("playerdata"));
            addLiteral("clearall");
            addArgument("key", new ListStringCommandArgument("<key>"));
            setUsage("/" + root + " playerdata clearall <key>");
            setPermission(permission);
            setDescription("Removes one key that Lua scripts stored from every player, online or offline.");
        }

        @Override
        public void execute(CommandData commandData) {
            String key = commandData.getStringArgument("key");
            try {
                Logger.sendMessage(commandData.getCommandSender(), ScriptPlayerData.clearForEveryone(key)
                        ? "&aCleared '" + key + "' for every player. Offline players lose it when they next join."
                        : "&cNo world is loaded to record the clear in.");
            } catch (IllegalArgumentException invalidKey) {
                Logger.sendMessage(commandData.getCommandSender(), "&c" + invalidKey.getMessage());
            }
        }
    }

    private static final class Wipe extends AdvancedCommand {
        private Wipe(String root, String permission) {
            super(List.of("playerdata"));
            addLiteral("wipe");
            setUsage("/" + root + " playerdata wipe");
            setPermission(permission);
            setDescription("Removes everything Lua scripts of this plugin stored on players, online or offline.");
        }

        @Override
        public void execute(CommandData commandData) {
            Logger.sendMessage(commandData.getCommandSender(), ScriptPlayerData.wipe()
                    ? "&aWiped all script player data of this plugin. Offline players lose theirs when they next join."
                    : "&cNo world is loaded to record the wipe in.");
        }
    }
}
