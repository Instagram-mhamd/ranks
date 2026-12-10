package dev.abdulrahman.networkranks.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Plugin(
        id = "networkranks-proxy",
        name = "NetworkRanks-Proxy",
        version = "1.0.0",
        authors = {"DEV ABDULRAHMAN"},
        description = "Dedicated Cross-Server Ranks Proxy Plugin (Zero Database)"
)
public final class VelocityRanksProxy {

    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(ProxyRankDatabase.CHANNEL);
    private static final MinecraftChannelIdentifier SMPCORE_CHANNEL = MinecraftChannelIdentifier.from(ProxyRankDatabase.SMPCORE_CHANNEL);

    private final ProxyServer server;
    private final Logger logger;
    private final ProxyRankDatabase db;

    @Inject
    public VelocityRanksProxy(ProxyServer server, Logger logger, @DataDirectory Path dataDir) {
        this.server = server;
        this.logger = logger;
        this.db = new ProxyRankDatabase(dataDir);
    }

    @Subscribe
    public void onProxyInit(ProxyInitializeEvent event) {
        server.getChannelRegistrar().register(CHANNEL, SMPCORE_CHANNEL);
        server.getCommandManager().register(
                server.getCommandManager().metaBuilder("netrank").plugin(this).build(),
                new SimpleCommand() {
                    @Override
                    public void execute(Invocation invocation) {
                        String[] args = invocation.arguments();
                        if (args.length == 1 && args[0].equalsIgnoreCase("resetall")) {
                            long epoch = db.clearAllRanks();
                            broadcastPayload(ProxyRankDatabase.encodeResetAll(epoch));
                            invocation.source().sendMessage(Component.text("Cleared all stored network ranks across all servers.", NamedTextColor.GREEN));
                            return;
                        }
                        if (args.length < 2) {
                            invocation.source().sendMessage(Component.text("Usage: /netrank <player> <rank> OR /netrank resetall", NamedTextColor.YELLOW));
                            return;
                        }
                        String targetName = args[0];
                        String rankId = args[1];
                        Player online = server.getPlayer(targetName).orElse(null);
                        UUID uuid = online != null ? online.getUniqueId() : db.findUuidByName(targetName);
                        String exactName = online != null ? online.getUsername() : targetName;
                        if (rankId.equalsIgnoreCase("Member")) {
                            db.removeRank(uuid, exactName);
                            broadcastPayload(ProxyRankDatabase.encodeReset(
                                    uuid != null ? uuid : new UUID(0L, 0L), exactName, db.getResetEpoch()));
                            invocation.source().sendMessage(Component.text("Reset rank for " + exactName + " to Member across all servers.", NamedTextColor.GREEN));
                            return;
                        }
                        if (uuid == null) {
                            db.setPendingNameRank(exactName, rankId);
                            broadcastPayload(ProxyRankDatabase.encodeSync(new UUID(0L, 0L), exactName, rankId, db.getResetEpoch()));
                            invocation.source().sendMessage(Component.text("Queued rank [" + rankId + "] for " + exactName + " across network.", NamedTextColor.AQUA));
                            return;
                        }
                        db.setRank(uuid, exactName, rankId);
                        broadcastRank(uuid, exactName, rankId);
                        invocation.source().sendMessage(Component.text("Synced rank [" + rankId + "] for " + exactName + " across all servers.", NamedTextColor.GREEN));
                    }

                    @Override
                    public boolean hasPermission(Invocation invocation) {
                        return invocation.source().hasPermission("networkranks.admin");
                    }
                }
        );
        logger.info("NetworkRanks-Proxy (Velocity) enabled successfully (channels: netranks:sync & smpcore:ranks).");
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        db.recordName(player.getUniqueId(), player.getUsername());
        String pending = db.consumePendingNameRank(player.getUsername());
        if (pending != null && !pending.isBlank()) {
            db.setRank(player.getUniqueId(), player.getUsername(), pending);
        }

        Runnable pushTask = () -> {
            String stored = db.getRank(player.getUniqueId(), player.getUsername());
            long epoch = db.getResetEpoch();
            byte[] payload = (stored != null && !stored.isBlank())
                    ? ProxyRankDatabase.encodeSync(player.getUniqueId(), player.getUsername(), stored, epoch)
                    : ProxyRankDatabase.encodeNone(player.getUniqueId(), player.getUsername(), epoch);
            player.getCurrentServer().ifPresent(conn -> sendBoth(conn, payload));
        };

        server.getScheduler().buildTask(this, pushTask).delay(500, TimeUnit.MILLISECONDS).schedule();
        server.getScheduler().buildTask(this, pushTask).delay(1500, TimeUnit.MILLISECONDS).schedule();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier()) && !SMPCORE_CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection sourceServer)) {
            return;
        }

        if (ProxyRankDatabase.isResetAll(event.getData())) {
            long epoch = db.clearAllRanks();
            broadcastPayload(ProxyRankDatabase.encodeResetAll(epoch));
            return;
        }

        ProxyRankDatabase.RankNamePacket namePacket = ProxyRankDatabase.decodeNamePacket(event.getData());
        if (namePacket != null) {
            Player online = server.getPlayer(namePacket.playerName()).orElse(null);
            UUID resolved = online != null ? online.getUniqueId() : db.findUuidByName(namePacket.playerName());
            String exactName = online != null ? online.getUsername() : namePacket.playerName();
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

        Player onlineByUuid = server.getPlayer(packet.uuid()).orElse(null);
        String resolvedName = !packet.playerName().isEmpty()
                ? packet.playerName()
                : (onlineByUuid != null ? onlineByUuid.getUsername() : "");

        if (!resolvedName.isEmpty()) {
            db.recordName(packet.uuid(), resolvedName);
        }

        if ("GET".equals(packet.action())) {
            String stored = db.getRank(packet.uuid(), resolvedName);
            long epoch = db.getResetEpoch();
            byte[] payload = (stored != null && !stored.isBlank())
                    ? ProxyRankDatabase.encodeSync(packet.uuid(), resolvedName, stored, epoch)
                    : ProxyRankDatabase.encodeNone(packet.uuid(), resolvedName, epoch);
            sendBoth(sourceServer, payload);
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

    private void sendBoth(ServerConnection conn, byte[] payload) {
        conn.sendPluginMessage(CHANNEL, payload);
        conn.sendPluginMessage(SMPCORE_CHANNEL, payload);
    }

    private void broadcastRank(UUID uuid, String playerName, String rankId) {
        broadcastPayload(ProxyRankDatabase.encodeSync(uuid, playerName, rankId, db.getResetEpoch()));
    }

    private void broadcastPayload(byte[] payload) {
        for (RegisteredServer srv : server.getAllServers()) {
            if (!srv.getPlayersConnected().isEmpty()) {
                srv.sendPluginMessage(CHANNEL, payload);
                srv.sendPluginMessage(SMPCORE_CHANNEL, payload);
            }
        }
    }
}
