package dev.abdulrahman.networkranks.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public final class NetworkRanksPlugin extends JavaPlugin {

    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();

    private RankService rankService;
    private PaperProxyMessenger proxyMessenger;
    private RanksGui ranksGui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new java.io.File(getDataFolder(), "ranks.yml").exists()) {
            saveResource("ranks.yml", false);
        }

        this.rankService = new RankService(this);
        this.proxyMessenger = new PaperProxyMessenger(this);
        this.proxyMessenger.register();
        this.ranksGui = new RanksGui(this);

        var pm = Bukkit.getPluginManager();
        pm.registerEvents(new RankListener(this), this);
        pm.registerEvents(ranksGui, this);

        RankCommands commands = new RankCommands(this);
        for (String name : new String[]{"ranks", "setrank", "ranksreload", "ranksreset"}) {
            var cmd = getCommand(name);
            if (cmd != null) {
                cmd.setExecutor(commands);
                cmd.setTabCompleter(commands);
            }
        }

        if (pm.getPlugin("PlaceholderAPI") != null) {
            new RanksPapiHook(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%netranks_*%).");
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            rankService.applyPermissionsAndVisuals(online);
        }

        getLogger().info("NetworkRanks (Paper) enabled successfully.");
    }

    @Override
    public void onDisable() {
        if (proxyMessenger != null) {
            proxyMessenger.unregister();
        }
        if (rankService != null) {
            rankService.clearAllAttachments();
            rankService.save();
        }
    }

    public String prefix() {
        return getConfig().getString("prefix", "&3&lNetworkRanks &8» ");
    }

    public boolean canAccessHiddenRanks(Player player) {
        if (player == null) return false;
        if (player.isOp()) return true;
        String id = rankService.getRank(player.getUniqueId()).getId();
        return id.equalsIgnoreCase("Owner");
    }

    public boolean canManageRanks(CommandSender sender) {
        if (!(sender instanceof Player player)) return true;
        return canAccessHiddenRanks(player);
    }

    public static Component color(String text) {
        if (text == null) return Component.empty();
        return AMPERSAND.deserialize(text)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static List<Component> colorList(List<String> lines) {
        List<Component> out = new ArrayList<>(lines.size());
        for (String l : lines) out.add(color(l));
        return out;
    }

    public static String legacySection(String text) {
        if (text == null) return "";
        return SECTION.serialize(AMPERSAND.deserialize(text));
    }

    public static String strip(String text) {
        if (text == null) return "";
        return PlainTextComponentSerializer.plainText().serialize(AMPERSAND.deserialize(text));
    }

    public RankService getRankService() { return rankService; }
    public PaperProxyMessenger getProxyMessenger() { return proxyMessenger; }
    public RanksGui getRanksGui() { return ranksGui; }
}
