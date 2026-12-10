package dev.abdulrahman.networkranks.paper;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class RankListener implements Listener {

    private final NetworkRanksPlugin plugin;

    public RankListener(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getRankService().applyPermissionsAndVisuals(player);

        if (plugin.getConfig().getBoolean("proxy-sync", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    plugin.getProxyMessenger().requestRank(player);
                }
            }, 15L);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    plugin.getProxyMessenger().requestRank(player);
                }
            }, 40L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getRankService().removeAttachment(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!plugin.getConfig().getBoolean("chat-format", true)) return;
        RankService.Rank rank = plugin.getRankService().getRank(event.getPlayer().getUniqueId());
        event.renderer((source, sourceDisplayName, message, viewer) ->
                NetworkRanksPlugin.color(rank.getPillPrefix() + rank.getTabColor() + source.getName() + " &8» &f")
                        .append(message)
        );
    }
}
