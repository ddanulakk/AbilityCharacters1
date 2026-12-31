package com.abilitycharacters;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AbilityCommand implements CommandExecutor, TabCompleter {

    private final AbilityCharacters plugin;

    public AbilityCommand(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            msg(sender, "Usage: /" + label + " <1|2|info>", NamedTextColor.GRAY);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);

        switch (sub) {
            case "1", "2" -> {
                if (!(sender instanceof Player p)) {
                    msg(sender, "Players only.", NamedTextColor.RED);
                    return true;
                }
                plugin.abilities().use(p, Integer.parseInt(sub));
            }
            case "info" -> {
                if (!(sender instanceof Player p)) {
                    msg(sender, "Players only.", NamedTextColor.RED);
                    return true;
                }
                info(p);
            }
            case "set" -> {
                if (!admin(sender)) return true;
                if (args.length < 3) {
                    msg(sender, "Usage: /" + label + " set <player> <void|flux|rime|bolt|gamble|gravity>", NamedTextColor.GRAY);
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                CharacterType type = CharacterType.fromId(args[2]);
                if (target == null || type == null) {
                    msg(sender, "Unknown player or character.", NamedTextColor.RED);
                    return true;
                }
                plugin.characters().setCharacter(target, type);
                msg(sender, target.getName() + " is now " + type.displayName() + ".", NamedTextColor.GREEN);
            }
            case "givereroll" -> {
                if (!admin(sender)) return true;
                Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1])
                        : (sender instanceof Player self ? self : null);
                if (target == null) {
                    msg(sender, "Unknown player.", NamedTextColor.RED);
                    return true;
                }
                target.getInventory().addItem(plugin.characters().createRerollToken())
                        .values().forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
                msg(sender, "Gave a reroll to " + target.getName() + ".", NamedTextColor.GREEN);
            }
            case "reload" -> {
                if (!admin(sender)) return true;
                plugin.reloadConfig();
                msg(sender, "Config reloaded.", NamedTextColor.GREEN);
            }
            default -> msg(sender, "Unknown subcommand.", NamedTextColor.RED);
        }
        return true;
    }

    private void info(Player p) {
        CharacterType t = plugin.characters().getCharacter(p);
        if (t == null) {
            msg(p, "You don't have a character yet.", NamedTextColor.RED);
            return;
        }
        p.sendMessage(Component.text("Character: ", NamedTextColor.GRAY).append(Component.text(t.displayName(), t.color())));
        p.sendMessage(Component.text("1 (offhand key): ", NamedTextColor.GOLD)
                .append(Component.text(t.ability1Name() + " - " + t.ability1Desc(), NamedTextColor.GRAY)));
        p.sendMessage(Component.text("2 (sneak + offhand key): ", NamedTextColor.GOLD)
                .append(Component.text(t.ability2Name() + " - " + t.ability2Desc(), NamedTextColor.GRAY)));
        if (t.passiveName() != null) {
            p.sendMessage(Component.text("Passive: ", NamedTextColor.GREEN)
                    .append(Component.text(t.passiveName() + " - " + t.passiveDesc(), NamedTextColor.GRAY)));
        }

        boolean bedrock = plugin.platform().isBedrock(p);
        int proto = plugin.platform().viaProtocol(p);
        String platform = (bedrock ? "Bedrock (via Geyser)" : "Java")
                + (proto > 0 ? ", client protocol " + proto + " (ViaVersion)" : "");
        p.sendMessage(Component.text("Platform: " + platform, NamedTextColor.DARK_GRAY));
    }

    private boolean admin(CommandSender s) {
        if (s.hasPermission("abilitycharacters.admin")) return true;
        msg(s, "You don't have permission.", NamedTextColor.RED);
        return false;
    }

    private static void msg(CommandSender s, String text, NamedTextColor color) {
        s.sendMessage(Component.text(text, color));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("1", "2", "info"));
            if (sender.hasPermission("abilitycharacters.admin")) out.addAll(List.of("set", "givereroll", "reload"));
        } else if (args.length == 2 && sender.hasPermission("abilitycharacters.admin")
                && (args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("givereroll"))) {
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("set") && sender.hasPermission("abilitycharacters.admin")) {
            for (CharacterType t : CharacterType.values()) out.add(t.id());
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(prefix));
        return out;
    }
}
