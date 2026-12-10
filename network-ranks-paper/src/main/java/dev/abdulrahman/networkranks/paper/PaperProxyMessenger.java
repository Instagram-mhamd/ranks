package dev.abdulrahman.networkranks.paper;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PaperProxyMessenger implements PluginMessageListener {

    public static final String CHANNEL = "netranks:sync";

    private final NetworkRanksPlugin plugin;
    private final Map<UUID, String> pendingPushes = new ConcurrentHashMap<>();
    private final Map<String, String> pendingNamePushes = new ConcurrentHashMap<>();
    private final Set<UUID> pendingResets = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean pendingResetAll = new AtomicBoolean(false);

    public PaperProxyMessenger(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        var messenger = Bukkit.getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
        messenger.registerIncomingPluginChannel(plugin, CHANNEL, this);
    }

    public void unregister() {
        var messenger = Bukkit.getMessenger();
        messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
        messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this);
    }

    public void requestRank(Player player) {
        if (player == null || !player.isOnline()) return;
        flushPending(player);
        byte[] payload = ("GET|" + player.getUniqueId() + "|" + player.getName()).getBytes(StandardCharsets.UTF_8);
        player.sendPluginMessage(plugin, CHANNEL, payload);
    }

    public void pushRank(UUID uuid, String playerName, String rankId) {
        if (uuid == null || rankId == null || rankId.isBlank()) return;
        pendingResets.remove(uuid);
        String safeName = (playerName == null || playerName.isBlank()) ? "-" : playerName.trim();
        Player carrier = Bukkit.getPlayer(uuid);
        if (carrier == null || !carrier.isOnline()) {
            carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        }
        if (carrier != null && carrier.isOnline()) {
            byte[] payload = ("SET|" + uuid + "|" + safeName + "|" + rankId).getBytes(StandardCharsets.UTF_8);
            carrier.sendPluginMessage(plugin, CHANNEL, payload);
        } else {
            pendingPushes.put(uuid, safeName + "|" + rankId);
        }
    }

    public void pushRankByName(Player carrierHint, String playerName, String rankId) {
        if (playerName == null || playerName.isBlank() || rankId == null || rankId.isBlank()) return;
        Player carrier = (carrierHint != null && carrierHint.isOnline())
                ? carrierHint
                : Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier != null && carrier.isOnline()) {
            byte[] payload = ("SETNAME|" + playerName.trim() + "|" + rankId).getBytes(StandardCharsets.UTF_8);
            carrier.sendPluginMessage(plugin, CHANNEL, payload);
        } else {
            pendingNamePushes.put(playerName.trim(), rankId);
        }
    }

    public void pushReset(UUID uuid, String playerName) {
        if (uuid == null) return;
        pendingPushes.remove(uuid);
        String safeName = (playerName == null || playerName.isBlank()) ? "-" : playerName.trim();
        Player carrier = Bukkit.getPlayer(uuid);
        if (carrier == null || !carrier.isOnline()) {
            carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        }
        if (carrier != null && carrier.isOnline()) {
            byte[] payload = ("RESET|" + uuid + "|" + safeName).getBytes(StandardCharsets.UTF_8);
            carrier.sendPluginMessage(plugin, CHANNEL, payload);
        } else {
            pendingResets.add(uuid);
        }
    }

    public void pushResetAll() {
        pendingPushes.clear();
        pendingNamePushes.clear();
        pendingResets.clear();
        Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier != null && carrier.isOnline()) {
            carrier.sendPluginMessage(plugin, CHANNEL, "RESETALL".getBytes(StandardCharsets.UTF_8));
        } else {
            pendingResetAll.set(true);
        }
    }

    private void flushPending(Player carrier) {
        if (carrier == null || !carrier.isOnline()) return;
        if (pendingResetAll.compareAndSet(true, false)) {
            carrier.sendPluginMessage(plugin, CHANNEL, "RESETALL".getBytes(StandardCharsets.UTF_8));
        }
        if (!pendingResets.isEmpty()) {
            for (UUID uuid : pendingResets) {
                carrier.sendPluginMessage(plugin, CHANNEL, ("RESET|" + uuid + "|-").getBytes(StandardCharsets.UTF_8));
                pendingResets.remove(uuid);
            }
        }
        if (!pendingPushes.isEmpty()) {
            for (Map.Entry<UUID, String> entry : pendingPushes.entrySet()) {
                byte[] payload = ("SET|" + entry.getKey() + "|" + entry.getValue()).getBytes(StandardCharsets.UTF_8);
                carrier.sendPluginMessage(plugin, CHANNEL, payload);
                pendingPushes.remove(entry.getKey(), entry.getValue());
            }
        }
        if (!pendingNamePushes.isEmpty()) {
            for (Map.Entry<String, String> entry : pendingNamePushes.entrySet()) {
                byte[] payload = ("SETNAME|" + entry.getKey() + "|" + entry.getValue()).getBytes(StandardCharsets.UTF_8);
                carrier.sendPluginMessage(plugin, CHANNEL, payload);
                pendingNamePushes.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, byte @NotNull [] message) {
        if (!CHANNEL.equals(channel)) return;
        String raw = new String(message, StandardCharsets.UTF_8).trim();
        String[] parts = raw.split("\\|");
        if (parts.length == 0) return;

        String action = parts[0].trim();
        if ("RESETALL".equals(action)) {
            long epoch = parts.length >= 2 ? parseEpoch(parts[1]) : System.currentTimeMillis();
            plugin.getRankService().applySyncedResetAll(epoch);
            return;
        }
        if (parts.length < 2) return;

        UUID targetUuid = parseUuid(parts[1]);
        if ("RESET".equals(action)) {
            String name = (parts.length >= 3 && !parts[2].trim().equals("-")) ? parts[2].trim() : "";
            long epoch = parts.length >= 4 ? parseEpoch(parts[3]) : 0L;
            plugin.getRankService().applySyncedReset(targetUuid, name, epoch);
            return;
        }
        if ("NONE".equals(action)) {
            String name = (parts.length >= 3 && !parts[2].trim().equals("-")) ? parts[2].trim() : "";
            long epoch = parts.length >= 4 ? parseEpoch(parts[3]) : 0L;
            plugin.getRankService().applySyncedNone(targetUuid, name, epoch);
            return;
        }
        if ("SYNC".equals(action)) {
            if (parts.length >= 4) {
                String name = parts[2].trim().equals("-") ? "" : parts[2].trim();
                String rankId = parts[3].trim();
                long epoch = parts.length >= 5 ? parseEpoch(parts[4]) : 0L;
                if (!rankId.isEmpty()) {
                    plugin.getRankService().applySyncedRank(targetUuid, name, rankId, epoch);
                }
            } else if (parts.length == 3) {
                String rankId = parts[2].trim();
                if (!rankId.isEmpty()) {
                    plugin.getRankService().applySyncedRank(targetUuid, "", rankId, 0L);
                }
            }
        }
    }

    private UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private long parseEpoch(String raw) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
