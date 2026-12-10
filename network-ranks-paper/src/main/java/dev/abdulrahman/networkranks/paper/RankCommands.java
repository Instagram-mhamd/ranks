package dev.abdulrahman.networkranks.paper;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class RankCommands implements TabExecutor {

    private final NetworkRanksPlugin plugin;

    public RankCommands(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);

        if (name.equals("ranks")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cهذا الأمر للاعبين فقط. استخدم /setrank من الكونسول."));
                return true;
            }
            plugin.getRanksGui().open(player);
            return true;
        }

        if (name.equals("ranksreload")) {
            if (!plugin.canManageRanks(sender)) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cليس لديك صلاحية تنفيذ هذا الأمر."));
                return true;
            }
            plugin.reloadConfig();
            plugin.getRankService().load();
            sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتمت إعادة تحميل ملفات الرتب والإعدادات بنجاح."));
            return true;
        }

        if (name.equals("ranksreset")) {
            if (!plugin.canManageRanks(sender)) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cليس لديك صلاحية تنفيذ هذا الأمر."));
                return true;
            }
            if (args.length < 1) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&eالاستخدام: &f/ranksreset <اللاعب|all>"));
                return true;
            }
            if (args[0].equalsIgnoreCase("all") || args[0].equals("*")) {
                plugin.getRankService().resetAllRanks();
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم تصفير جميع الرتب المخزنة وإرجاع جميع اللاعبين إلى رتبة Member عبر الشبكة."));
                return true;
            }
            OfflinePlayer target = plugin.getRankService().findPlayerByName(args[0]);
            if (target == null) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cلم يتم العثور على اللاعب: &f" + args[0]));
                return true;
            }
            plugin.getRankService().resetRank(target.getUniqueId());
            String resolved = target.getName() != null ? target.getName() : args[0];
            sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتمت إعادة رتبة &f" + resolved + " &aإلى الرتبة الافتراضية (Member) عبر الشبكة."));
            Player online = Bukkit.getPlayer(target.getUniqueId());
            if (online != null && online.isOnline() && online != sender) {
                online.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&eتمت إعادة رتبتك إلى الرتبة الافتراضية (Member)."));
            }
            return true;
        }

        if (name.equals("setrank")) {
            if (sender instanceof Player) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cأمر /setrank معطّل داخل اللعبة."));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&eالاستخدام: &f/setrank <اللاعب> <الرتبة>"));
                return true;
            }

            OfflinePlayer target = plugin.getRankService().findPlayerByName(args[0]);
            if (target == null) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cلم يتم العثور على اللاعب: &f" + args[0]));
                return true;
            }

            RankService.Rank rank = plugin.getRankService().getRankByName(args[1]);
            if (rank == null) {
                sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cالرتبة غير موجودة في ranks.yml: &f" + args[1]));
                return true;
            }

            plugin.getRankService().setRank(target.getUniqueId(), rank.getId());
            String resolved = target.getName() != null ? target.getName() : args[0];
            sender.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم منح رتبة " + rank.getDisplayName() + " &aللاعب &f" + resolved + " &aومزامنتها عبر جميع السيرفرات."));

            Player online = Bukkit.getPlayer(target.getUniqueId());
            if (online != null && online.isOnline()) {
                online.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتمت ترقيتك إلى رتبة " + rank.getDisplayName() + "&a!"));
            }
            return true;
        }

        return false;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                @NotNull String alias, @NotNull String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (cmd.equals("setrank") && sender instanceof Player) {
            return List.of();
        }
        if (!plugin.canManageRanks(sender)) {
            return List.of();
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (cmd.equals("ranksreset") && args.length == 1) {
            if ("all".startsWith(prefix)) out.add("all");
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(p.getName());
                }
            }
            return out;
        }
        if (!cmd.equals("setrank")) {
            return List.of();
        }
        if (args.length == 1) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(p.getName());
                }
            }
        } else if (args.length == 2) {
            for (RankService.Rank r : plugin.getRankService().getAllRanks()) {
                if (r.getId().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(r.getId());
                }
            }
        }
        return out;
    }
}
