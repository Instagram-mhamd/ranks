package dev.abdulrahman.networkranks.proxy;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.event.EventHandler;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class BungeeRanksProxy extends Plugin implements Listener {

    private ProxyRankDatabase db;

    @Override
    public void onEnable() {
        this.db = new ProxyRankDatabase(getDataFolder().toPath());
        getProxy().registerChannel(ProxyRankDatabase.CHANNEL);
        getProxy().getPluginManager().registerListener(this, this);
        getProxy().getPluginManager().registerCommand(this, new Command("netrank", "networkranks.admin") {
            @Override
            public void execute(CommandSender sender, String[] args) {
                if (args.length == 1 && args[0].equalsIgnoreCase("resetall")) {
                    db.clearAllRanks();
                    broadcastPayload(ProxyRankDatabase.encodeResetAll());
                    sender.sendMessage(new TextComponent(ChatColor.GREEN + "Cleared all stored network ranks across all servers."));
                    return;
                }
                if (args.length < 2) {
                    sender.sendMessage(new TextComponent(ChatColor.YELLOW + "Usage: /netrank <player> <rank> OR /netrank resetall"));
                    return;
                }
                String targetName = args[0];
                String rankId = args[1];
                ProxiedPlayer online = getProxy().getPlayer(targetName);
                UUID uuid = online != null ? online.getUniqueId() : db.findUuidByName(targetName);
                if (uuid == null) {
                    db.setPendingNameRank(targetName, rankId);
                    sender.sendMessage(new TextComponent(ChatColor.AQUA + "Queued rank [" + rankId + "] for " + targetName + " upon next join."));
                    return;
                }
                db.setRank(uuid, rankId);
                broadcastRank(uuid, rankId);
                sender.sendMessage(new TextComponent(ChatColor.GREEN + "Synced rank [" + rankId + "] for " + targetName + " across all servers."));
            }
        });
        getLogger().info("NetworkRanks-Proxy (BungeeCord/Waterfall) enabled successfully.");
    }

    @EventHandler
    public void onServerConnected(ServerConnectedEvent event) {
        ProxiedPlayer player = event.getPlayer();
        db.recordName(player.getUniqueId(), player.getName());
        String pending = db.consumePendingNameRank(player.getName());
        if (pending != null && !pending.isBlank()) {
            db.setRank(player.getUniqueId(), pending);
        }
        String stored = db.getRank(player.getUniqueId());
        if (stored == null || stored.isBlank()) return;

        ServerInfo info = event.getServer().getInfo();
        getProxy().getScheduler().schedule(this, () -> {
            if (!info.getPlayers().isEmpty()) {
                info.sendData(ProxyRankDatabase.CHANNEL, ProxyRankDatabase.encodeSync(player.getUniqueId(), stored));
            }
        }, 250, TimeUnit.MILLISECONDS);
    }

    @EventHandler
    public void onPluginMessage(PluginMessageEvent event) {
        if (!ProxyRankDatabase.CHANNEL.equals(event.getTag())) return;
        event.setCancelled(true);

        if (!(event.getSender() instanceof Server sourceServer)) {
            return;
        }

        if (ProxyRankDatabase.isResetAll(event.getData())) {
            db.clearAllRanks();
            broadcastPayload(ProxyRankDatabase.encodeResetAll());
            return;
        }

        ProxyRankDatabase.RankNamePacket namePacket = ProxyRankDatabase.decodeNamePacket(event.getData());
        if (namePacket != null) {
            ProxiedPlayer online = getProxy().getPlayer(namePacket.playerName());
            UUID resolved = online != null ? online.getUniqueId() : db.findUuidByName(namePacket.playerName());
            if (resolved != null) {
                db.setRank(resolved, namePacket.rankId());
                broadcastRank(resolved, namePacket.rankId());
            } else {
                db.setPendingNameRank(namePacket.playerName(), namePacket.rankId());
            }
            return;
        }

        ProxyRankDatabase.RankPacket packet = ProxyRankDatabase.decode(event.getData());
        if (packet == null) return;

        if ("GET".equals(packet.action())) {
            String stored = db.getRank(packet.uuid());
            if (stored != null && !stored.isBlank()) {
                sourceServer.getInfo().sendData(ProxyRankDatabase.CHANNEL, ProxyRankDatabase.encodeSync(packet.uuid(), stored));
            }
        } else if ("RESET".equals(packet.action())) {
            db.removeRank(packet.uuid());
            broadcastPayload(ProxyRankDatabase.encodeReset(packet.uuid()));
        } else if ("SET".equals(packet.action()) && !packet.rankId().isEmpty()) {
            db.setRank(packet.uuid(), packet.rankId());
            broadcastRank(packet.uuid(), packet.rankId());
        }
    }

    private void broadcastRank(UUID uuid, String rankId) {
        broadcastPayload(ProxyRankDatabase.encodeSync(uuid, rankId));
    }

    private void broadcastPayload(byte[] payload) {
        for (ServerInfo info : getProxy().getServers().values()) {
            if (!info.getPlayers().isEmpty()) {
                info.sendData(ProxyRankDatabase.CHANNEL, payload);
            }
        }
    }
}
