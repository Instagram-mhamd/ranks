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
        getProxy().registerChannel(ProxyRankDatabase.SMPCORE_CHANNEL);
        getProxy().getPluginManager().registerListener(this, this);
        getProxy().getPluginManager().registerCommand(this, new Command("netrank", "networkranks.admin") {
            @Override
            public void execute(CommandSender sender, String[] args) {
                if (args.length == 1 && args[0].equalsIgnoreCase("resetall")) {
                    long epoch = db.clearAllRanks();
                    broadcastPayload(ProxyRankDatabase.encodeResetAll(epoch));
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
                String exactName = online != null ? online.getName() : targetName;
                if (rankId.equalsIgnoreCase("Member")) {
                    db.removeRank(uuid, exactName);
                    broadcastPayload(ProxyRankDatabase.encodeReset(
                            uuid != null ? uuid : new UUID(0L, 0L), exactName, db.getResetEpoch()));
                    sender.sendMessage(new TextComponent(ChatColor.GREEN + "Reset rank for " + exactName + " to Member across all servers."));
                    return;
                }
                if (uuid == null) {
                    db.setPendingNameRank(exactName, rankId);
                    broadcastPayload(ProxyRankDatabase.encodeSync(new UUID(0L, 0L), exactName, rankId, db.getResetEpoch()));
                    sender.sendMessage(new TextComponent(ChatColor.AQUA + "Queued rank [" + rankId + "] for " + exactName + " across network."));
                    return;
                }
                db.setRank(uuid, exactName, rankId);
                broadcastRank(uuid, exactName, rankId);
                sender.sendMessage(new TextComponent(ChatColor.GREEN + "Synced rank [" + rankId + "] for " + exactName + " across all servers."));
            }
        });
        getLogger().info("NetworkRanks-Proxy (BungeeCord/Waterfall) enabled successfully (netranks:sync & smpcore:ranks).");
    }

    @EventHandler
    public void onServerConnected(ServerConnectedEvent event) {
        ProxiedPlayer player = event.getPlayer();
        db.recordName(player.getUniqueId(), player.getName());
        String pending = db.consumePendingNameRank(player.getName());
        if (pending != null && !pending.isBlank()) {
            db.setRank(player.getUniqueId(), player.getName(), pending);
        }

        ServerInfo info = event.getServer().getInfo();
        Runnable pushTask = () -> {
            if (info.getPlayers().isEmpty()) return;
            String stored = db.getRank(player.getUniqueId(), player.getName());
            long epoch = db.getResetEpoch();
            byte[] payload = (stored != null && !stored.isBlank())
                    ? ProxyRankDatabase.encodeSync(player.getUniqueId(), player.getName(), stored, epoch)
                    : ProxyRankDatabase.encodeNone(player.getUniqueId(), player.getName(), epoch);
            sendBoth(info, payload);
        };

        getProxy().getScheduler().schedule(this, pushTask, 500, TimeUnit.MILLISECONDS);
        getProxy().getScheduler().schedule(this, pushTask, 1500, TimeUnit.MILLISECONDS);
    }

    @EventHandler
    public void onPluginMessage(PluginMessageEvent event) {
        if (!ProxyRankDatabase.CHANNEL.equals(event.getTag())
                && !ProxyRankDatabase.SMPCORE_CHANNEL.equals(event.getTag())) return;
        event.setCancelled(true);

        if (!(event.getSender() instanceof Server sourceServer)) {
            return;
        }

        if (ProxyRankDatabase.isResetAll(event.getData())) {
            long epoch = db.clearAllRanks();
            broadcastPayload(ProxyRankDatabase.encodeResetAll(epoch));
            return;
        }

        ProxyRankDatabase.RankNamePacket namePacket = ProxyRankDatabase.decodeNamePacket(event.getData());
        if (namePacket != null) {
            ProxiedPlayer online = getProxy().getPlayer(namePacket.playerName());
            UUID resolved = online != null ? online.getUniqueId() : db.findUuidByName(namePacket.playerName());
            String exactName = online != null ? online.getName() : namePacket.playerName();
            if (namePacket.rankId().equalsIgnoreCase("Member")) {
                db.removeRank(resolved, exactName);
                broadcastPayload(ProxyRankDatabase.encodeReset(
                        resolved != null ? resolved : new UUID(0L, 0L), exactName, db.getResetEpoch()));
                return;
            }
            if (resolved != null) {
                db.setRank(resolved, exactName, namePacket.rankId());
                broadcastRank(resolved, exactName, namePacket.rankId());
            } else {
                db.setPendingNameRank(exactName, namePacket.rankId());
                broadcastPayload(ProxyRankDatabase.encodeSync(new UUID(0L, 0L), exactName, namePacket.rankId(), db.getResetEpoch()));
            }
            return;
        }

        ProxyRankDatabase.RankPacket packet = ProxyRankDatabase.decode(event.getData());
        if (packet == null) return;

        ProxiedPlayer onlineByUuid = getProxy().getPlayer(packet.uuid());
        String resolvedName = !packet.playerName().isEmpty()
                ? packet.playerName()
                : (onlineByUuid != null ? onlineByUuid.getName() : "");

        if (!resolvedName.isEmpty()) {
            db.recordName(packet.uuid(), resolvedName);
        }

        if ("GET".equals(packet.action())) {
            String stored = db.getRank(packet.uuid(), resolvedName);
            long epoch = db.getResetEpoch();
            byte[] payload = (stored != null && !stored.isBlank())
                    ? ProxyRankDatabase.encodeSync(packet.uuid(), resolvedName, stored, epoch)
                    : ProxyRankDatabase.encodeNone(packet.uuid(), resolvedName, epoch);
            sendBoth(sourceServer.getInfo(), payload);
        } else if ("RESET".equals(packet.action())) {
            db.removeRank(packet.uuid(), resolvedName);
            broadcastPayload(ProxyRankDatabase.encodeReset(packet.uuid(), resolvedName, db.getResetEpoch()));
        } else if ("SET".equals(packet.action()) && !packet.rankId().isEmpty()) {
            if (packet.rankId().equalsIgnoreCase("Member")) {
                db.removeRank(packet.uuid(), resolvedName);
                broadcastPayload(ProxyRankDatabase.encodeReset(packet.uuid(), resolvedName, db.getResetEpoch()));
            } else {
                db.setRank(packet.uuid(), resolvedName, packet.rankId());
                broadcastRank(packet.uuid(), resolvedName, packet.rankId());
            }
        }
    }

    private void sendBoth(ServerInfo info, byte[] payload) {
        info.sendData(ProxyRankDatabase.CHANNEL, payload);
        info.sendData(ProxyRankDatabase.SMPCORE_CHANNEL, payload);
    }

    private void broadcastRank(UUID uuid, String playerName, String rankId) {
        broadcastPayload(ProxyRankDatabase.encodeSync(uuid, playerName, rankId, db.getResetEpoch()));
    }

    private void broadcastPayload(byte[] payload) {
        for (ServerInfo info : getProxy().getServers().values()) {
            if (!info.getPlayers().isEmpty()) {
                sendBoth(info, payload);
            }
        }
    }
}
