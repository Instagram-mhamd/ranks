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
        server.getChannelRegistrar().register(CHANNEL);
        server.getCommandManager().register(
                server.getCommandManager().metaBuilder("netrank").plugin(this).build(),
                new SimpleCommand() {
                    @Override
                    public void execute(Invocation invocation) {
                        String[] args = invocation.arguments();
                        if (args.length == 1 && args[0].equalsIgnoreCase("resetall")) {
                            db.clearAllRanks();
                            broadcastPayload(ProxyRankDatabase.encodeResetAll());
                            invocation.source().sendMessage(Component.text("Cleared all stored network ranks across all servers.", NamedTextColor.GREEN));
                            return;
                        }
                        if (args.length < 2) {
                            invocation.source().sendMessage(Component.text("Usage: /netrank <player> <rank> OR /netrank resetall", NamedTextColor.YELLOW));
                            return;
                        }
                        String targetName = args[0];
                        String rankId = args[1];
                        UUID uuid = server.getPlayer(targetName)
                                .map(Player::getUniqueId)
                                .orElseGet(() -> db.findUuidByName(targetName));
                        if (uuid == null) {
                            db.setPendingNameRank(targetName, rankId);
                            invocation.source().sendMessage(Component.text("Queued rank [" + rankId + "] for " + targetName + " upon next join.", NamedTextColor.AQUA));
                            return;
                        }
                        db.setRank(uuid, rankId);
                        broadcastRank(uuid, rankId);
                        invocation.source().sendMessage(Component.text("Synced rank [" + rankId + "] for " + targetName + " across all servers.", NamedTextColor.GREEN));
                    }

                    @Override
                    public boolean hasPermission(Invocation invocation) {
                        return invocation.source().hasPermission("networkranks.admin");
                    }
                }
        );
        logger.info("NetworkRanks-Proxy (Velocity) enabled successfully.");
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        db.recordName(player.getUniqueId(), player.getUsername());
        String pending = db.consumePendingNameRank(player.getUsername());
        if (pending != null && !pending.isBlank()) {
            db.setRank(player.getUniqueId(), pending);
        }
        String stored = db.getRank(player.getUniqueId());
        if (stored == null || stored.isBlank()) return;

        server.getScheduler().buildTask(this, () -> player.getCurrentServer().ifPresent(conn ->
                conn.sendPluginMessage(CHANNEL, ProxyRankDatabase.encodeSync(player.getUniqueId(), stored))
        )).delay(250, TimeUnit.MILLISECONDS).schedule();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection sourceServer)) {
            return;
        }

        if (ProxyRankDatabase.isResetAll(event.getData())) {
            db.clearAllRanks();
            broadcastPayload(ProxyRankDatabase.encodeResetAll());
            return;
        }

        ProxyRankDatabase.RankNamePacket namePacket = ProxyRankDatabase.decodeNamePacket(event.getData());
        if (namePacket != null) {
            UUID resolved = server.getPlayer(namePacket.playerName())
                    .map(Player::getUniqueId)
                    .orElseGet(() -> db.findUuidByName(namePacket.playerName()));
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
                sourceServer.sendPluginMessage(CHANNEL, ProxyRankDatabase.encodeSync(packet.uuid(), stored));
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
        for (RegisteredServer srv : server.getAllServers()) {
            if (!srv.getPlayersConnected().isEmpty()) {
                srv.sendPluginMessage(CHANNEL, payload);
            }
        }
    }
}
