package com.magmaguy.magmacore.command;

import com.magmaguy.magmacore.command.arguments.ICommandArgument;
import com.magmaguy.magmacore.initialization.PluginInitializationManager;
import com.magmaguy.magmacore.initialization.PluginInitializationState;
import com.magmaguy.magmacore.util.Logger;
import lombok.Getter;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class CommandManager implements CommandExecutor, TabCompleter {
    @Getter
    private static final HashSet<CommandManager> commandManagers = new HashSet<>();
    public final List<AdvancedCommand> commands = new ArrayList<>();
    private final String commandExtension;

    public CommandManager(JavaPlugin javaPlugin, String commandExtension) {
        javaPlugin.getCommand(commandExtension).setExecutor(this);
        this.commandExtension = commandExtension;
        commandManagers.add(this);
    }

    CommandManager(String commandExtension) {
        this.commandExtension = commandExtension;
    }

    public static void shutdown() {
        commandManagers.forEach(CommandManager::clearAllCommands);
        commandManagers.clear();
    }

    public void clearAllCommands() {
        commands.clear();
    }

    public void registerCommand(AdvancedCommand command) {
        commands.add(command);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        // The previous executor remains bound until async reload registers its replacement.
        if (commands.isEmpty() && cmd instanceof PluginCommand pluginCommand
                && PluginInitializationManager.getState(pluginCommand.getPlugin().getName())
                == PluginInitializationState.INITIALIZING) {
            Logger.sendMessage(sender, "&eStill loading. Try /" + label + " again when initialization finishes.");
            return true;
        }
        // If no args, either run a no-args command if it exists, or list valid commands
        if (args.length == 0) {
            for (AdvancedCommand command : commands) {
                if (command.getAliases().isEmpty()) {
                    // Same sender-type and permission gates as the subcommand path
                    // below. The no-args command used to run ungated, so a console
                    // `/em` reached a raw Player cast and died in an unhandled
                    // ClassCastException — and skipped the permission check.
                    if (command.getSenderType() == SenderType.PLAYER && !(sender instanceof Player)) {
                        Logger.sendMessage(sender, "This command must be run as a player!");
                        return false;
                    }
                    if (!permissionCheck(sender, command)) {
                        Logger.sendMessage(sender, "You do not have permission to run this command!");
                        return false;
                    }
                    command.execute(new CommandData(sender, args, command));
                    return true;
                }
            }
            commands.stream().filter(command -> canSuggest(sender, command))
                    .forEach(command -> sender.sendMessage(command.getUsage()));
            return true;
        }

        AdvancedCommand command = findMatchingCommand(commands, args);
        if (command != null) {
            // Check sender type (e.g. command must be run by a player)
            if (command.getSenderType() == SenderType.PLAYER && !(sender instanceof Player)) {
                Logger.sendMessage(sender, "This command must be run as a player!");
                return false;
            }

            // Check permission
            if (!permissionCheck(sender, command)) {
                Logger.sendMessage(sender, "You do not have permission to run this command!");
                return false;
            }

            // Execute the command
            command.execute(new CommandData(sender, args, command));
            return true;
        }

        // If no matching subcommand was found, provide suggestions:
        List<AdvancedCommand> suggestions = findAliasSuggestions(commands, args[0]).stream()
                .filter(suggestion -> canSuggest(sender, suggestion)).toList();

        if (!suggestions.isEmpty()) {
            Logger.sendMessage(sender, "Unknown command! Did you mean one of the following?");
            for (AdvancedCommand suggestion : suggestions) {
                sender.sendMessage(" " + suggestion.getUsage());
            }
        } else {
            Logger.sendMessage(sender, "Unknown command!");
        }
        return false;
    }

    static AdvancedCommand findMatchingCommand(List<AdvancedCommand> commands, String[] args) {
        if (args.length == 0) return null;
        for (AdvancedCommand command : commands) {
            if (!command.isEnabled() || !command.aliasMatches(args[0])) continue;
            if (argumentsMatch(command, args)) return command;
        }
        return null;
    }

    static List<AdvancedCommand> findAliasSuggestions(List<AdvancedCommand> commands, String input) {
        List<AdvancedCommand> suggestions = new ArrayList<>();
        for (AdvancedCommand command : commands) {
            if (!command.isEnabled()) continue;
            if (command.aliasStartMatches(input)) suggestions.add(command);
        }
        return suggestions;
    }

    private static boolean argumentsMatch(AdvancedCommand command, String[] args) {
        List<ICommandArgument> definitions = command.getArgumentsList();
        int totalDefinitions = definitions.size();
        int requiredArguments = totalDefinitions;
        for (int i = 0; i < totalDefinitions; i++) {
            if (definitions.get(i).isOptional()) {
                requiredArguments = i;
                break;
            }
        }

        int providedArguments = args.length - 1;
        boolean acceptsExtraArguments =
                totalDefinitions > 0 && definitions.getLast().isVarargs();
        if (providedArguments < requiredArguments) return false;
        if (!acceptsExtraArguments && providedArguments > totalDefinitions) return false;

        // Non-literal definitions deliberately remain permissive here. Their
        // parsers provide command-specific validation, while literals select
        // between overloads which share a primary alias.
        for (int i = 0; i < providedArguments; i++) {
            ICommandArgument definition = definitionAt(command, i);
            if (definition == null) return false;
            if (definition.isLiteral() && !definition.matchesInput(args[i + 1])) return false;
        }
        return true;
    }

    static ICommandArgument definitionAt(AdvancedCommand command, int inputPosition) {
        List<ICommandArgument> definitions = command.getArgumentsList();
        if (inputPosition < definitions.size()) return definitions.get(inputPosition);
        if (!definitions.isEmpty() && definitions.getLast().isVarargs()) {
            return definitions.getLast();
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        return tabCompleteRestOfArguments(sender, args);
    }

    private List<String> tabCompleteRestOfArguments(CommandSender sender, String[] args) {
        if (args.length == 0 || args[0] == null) return List.of();

        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            for (AdvancedCommand command : commands) {
                if (canSuggest(sender, command) && command.aliasStartMatches(args[0]))
                    completions.addAll(command.getAliases());
            }
            return completions;
        }

        for (AdvancedCommand command : commands) {
            if (!command.aliasMatches(args[0])) continue;
            if (!canSuggest(sender, command)) continue;

            int currentArgumentIndex = args.length - 2;
            String currentArgument = args[args.length - 1];

            ICommandArgument currentDefinition = definitionAt(command, currentArgumentIndex);
            if (currentDefinition == null) continue;

            boolean argumentsSoFarValid = true;
            // Validate all previous arguments (0 to currentArgumentIndex - 1)
            for (int i = 0; i < currentArgumentIndex; i++) {
                ICommandArgument argDef = definitionAt(command, i);
                if (argDef == null) {
                    argumentsSoFarValid = false;
                    break;
                }
                if (!argDef.matchesInput(args[i + 1])) { // Check all argument types
                    argumentsSoFarValid = false;
                    break;
                }
            }
            if (!argumentsSoFarValid) continue;

            // The values typed for the earlier arguments, without the alias, for suggestions that depend on them.
            List<String> earlierArguments = List.of(args).subList(1, args.length - 1);
            completions.addAll(currentDefinition.getSuggestions(sender, currentArgument, earlierArguments));
        }

        return completions;
    }

    /** Page data only. Never pass shaded command objects to the shared menu presenter. */
    public static Map<String, String> helpFor(Player player) {
        var entries = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (CommandManager manager : commandManagers) {
            for (var command : manager.commands) {
                String usage = command.getUsage();
                if (usage == null || usage.isBlank() || !manager.canSuggest(player, command)) continue;
                String description = command.getDescription();
                if (description != null && description.startsWith("Internal ")) continue;
                entries.putIfAbsent(usage, description == null ? "" : description);
            }
        }
        return entries;
    }

    private boolean canSuggest(CommandSender sender, AdvancedCommand command) {
        return command.isEnabled()
                && (command.getSenderType() != SenderType.PLAYER || sender instanceof Player)
                && permissionCheck(sender, command);
    }

    private boolean permissionCheck(CommandSender commandSender, AdvancedCommand command) {
        return commandSender.hasPermission(command.getPermission()) ||
                command.getPermission().equalsIgnoreCase("") ||
                command.getPermission().equalsIgnoreCase(commandExtension + ".");
    }
}
