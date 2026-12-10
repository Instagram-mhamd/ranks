package dev.abdulrahman.networkranks.paper;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class RankService {

    public static final class Rank {
        private final String id;
        private final int weight;
        private final String displayName;
        private final String pillPrefix;
        private final String tabColor;
        private final Material material;
        private final List<String> permissions;

        public Rank(String id, int weight, String displayName, String pillPrefix,
                    String tabColor, Material material, List<String> permissions) {
            this.id = id;
            this.weight = weight;
            this.displayName = displayName;
            this.pillPrefix = pillPrefix;
            this.tabColor = tabColor;
            this.material = material;
            this.permissions = permissions;
        }

        public String getId() { return id; }
        public int getWeight() { return weight; }
        public String getDisplayName() { return displayName; }
        public String getPillPrefix() { return pillPrefix; }
        public String getTabColor() { return tabColor; }
        public Material getMaterial() { return material; }
        public List<String> getPermissions() { return permissions; }
    }

    private final NetworkRanksPlugin plugin;
    private final Map<String, Rank> ranks = new LinkedHashMap<>();
    private final Map<UUID, String> playerRanks = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private String defaultRankId = "Member";
    private long lastResetEpoch = 0L;

    private File cacheFile;
    private FileConfiguration cacheConfig;

    public RankService(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        File ranksFile = new File(plugin.getDataFolder(), "ranks.yml");
        if (!ranksFile.exists()) {
            plugin.saveResource("ranks.yml", false);
        }
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(ranksFile);
        defaultRankId = cfg.getString("default-rank", "Member");

        ranks.clear();
        ConfigurationSection sec = cfg.getConfigurationSection("ranks");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection r = sec.getConfigurationSection(key);
                if (r == null) continue;
                int weight = r.getInt("weight", 1);
                String displayName = r.getString("display-name", "&7" + key);
                String pillPrefix = r.getString("pill-prefix", "&7▌&8&l " + key.toUpperCase(Locale.ROOT) + " &7▐ ");
                String tabColor = r.getString("tab-color", "&7");
                Material mat = Material.matchMaterial(r.getString("material", "IRON_INGOT"));
                if (mat == null) mat = Material.IRON_INGOT;
                List<String> perms = r.getStringList("permissions");
                ranks.put(key.toLowerCase(Locale.ROOT),
                        new Rank(key, weight, displayName, pillPrefix, tabColor, mat, perms));
            }
        }

        cacheFile = new File(plugin.getDataFolder(), "data/ranks-cache.yml");
        if (!cacheFile.exists()) {
            cacheFile.getParentFile().mkdirs();
            try {
                cacheFile.createNewFile();
            } catch (IOException ignored) {
            }
        }
        cacheConfig = YamlConfiguration.loadConfiguration(cacheFile);
        lastResetEpoch = cacheConfig.getLong("reset-epoch", 0L);
        playerRanks.clear();
        ConfigurationSection playersSec = cacheConfig.getConfigurationSection("players");
        if (playersSec != null) {
            for (String uuidStr : playersSec.getKeys(false)) {
                try {
                    playerRanks.put(UUID.fromString(uuidStr), playersSec.getString(uuidStr, defaultRankId));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void save() {
        if (cacheConfig == null || cacheFile == null) return;
        cacheConfig.set("reset-epoch", lastResetEpoch);
        cacheConfig.set("players", null);
        for (Map.Entry<UUID, String> entry : playerRanks.entrySet()) {
            cacheConfig.set("players." + entry.getKey(), entry.getValue());
        }
        try {
            cacheConfig.save(cacheFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save ranks-cache.yml: " + e.getMessage());
        }
    }

    public Rank getRank(UUID uuid) {
        String assigned = playerRanks.get(uuid);
        if (assigned != null) {
            Rank r = ranks.get(assigned.toLowerCase(Locale.ROOT));
            if (r != null) return r;
        }
        Rank def = ranks.get(defaultRankId.toLowerCase(Locale.ROOT));
        if (def != null) return def;
        return ranks.values().stream().findFirst()
                .orElse(new Rank("Member", 1, "&7Member", "&7▌&8&l MEMBER &7▐ ", "&7", Material.IRON_INGOT, List.of()));
    }

    public Rank getRankByName(String name) {
        if (name == null) return null;
        return ranks.get(name.toLowerCase(Locale.ROOT));
    }

    public Collection<Rank> getAllRanks() {
        List<Rank> list = new ArrayList<>(ranks.values());
        list.sort(Comparator.comparingInt(Rank::getWeight));
        return list;
    }

    private UUID resolveLocalUuid(UUID uuid, String playerName) {
        if (playerName != null && !playerName.isBlank()) {
            Player exact = Bukkit.getPlayerExact(playerName);
            if (exact != null) return exact.getUniqueId();
            OfflinePlayer off = findPlayerByName(playerName);
            if (off != null && (off.hasPlayedBefore() || off.isOnline())) {
                return off.getUniqueId();
            }
        }
        if (uuid != null && (uuid.getMostSignificantBits() != 0L || uuid.getLeastSignificantBits() != 0L)) {
            return uuid;
        }
        return null;
    }

    private String resolvePlayerName(UUID uuid, String hint) {
        if (hint != null && !hint.isBlank()) return hint;
        if (uuid == null) return "";
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        OfflinePlayer off = Bukkit.getOfflinePlayer(uuid);
        return off.getName() != null ? off.getName() : "";
    }

    private void checkEpoch(long remoteEpoch) {
        if (remoteEpoch > lastResetEpoch) {
            lastResetEpoch = remoteEpoch;
            playerRanks.clear();
            save();
            for (Player online : Bukkit.getOnlinePlayers()) {
                applyPermissionsAndVisuals(online);
            }
            mirrorResetAllToSMPCore(remoteEpoch);
        }
    }

    public void setRank(UUID uuid, String rankId) {
        Rank r = getRankByName(rankId);
        if (r == null) return;
        String name = resolvePlayerName(uuid, "");
        if (r.getId().equalsIgnoreCase(defaultRankId)) {
            playerRanks.remove(uuid);
        } else {
            playerRanks.put(uuid, r.getId());
        }
        save();
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
        mirrorSetToSMPCore(uuid, name, r.getId());
        if (plugin.getConfig().getBoolean("proxy-sync", true) && plugin.getProxyMessenger() != null) {
            if (r.getId().equalsIgnoreCase(defaultRankId)) {
                plugin.getProxyMessenger().pushReset(uuid, name);
            } else {
                plugin.getProxyMessenger().pushRank(uuid, name, r.getId());
            }
        }
    }

    public void resetRank(UUID uuid) {
        if (uuid == null) return;
        String name = resolvePlayerName(uuid, "");
        playerRanks.remove(uuid);
        save();
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
        mirrorResetToSMPCore(uuid, name);
        if (plugin.getConfig().getBoolean("proxy-sync", true) && plugin.getProxyMessenger() != null) {
            plugin.getProxyMessenger().pushReset(uuid, name);
        }
    }

    public void resetAllRanks() {
        lastResetEpoch = Math.max(lastResetEpoch + 1L, System.currentTimeMillis());
        playerRanks.clear();
        save();
        for (Player online : Bukkit.getOnlinePlayers()) {
            applyPermissionsAndVisuals(online);
        }
        mirrorResetAllToSMPCore(lastResetEpoch);
        if (plugin.getConfig().getBoolean("proxy-sync", true) && plugin.getProxyMessenger() != null) {
            plugin.getProxyMessenger().pushResetAll();
        }
    }

    public void applySyncedRank(UUID uuid, String playerName, String rankId, long epoch) {
        checkEpoch(epoch);
        Rank r = getRankByName(rankId);
        UUID local = resolveLocalUuid(uuid, playerName);
        if (r == null || local == null) return;
        if (r.getId().equalsIgnoreCase(defaultRankId)) {
            applySyncedReset(local, playerName, epoch);
            return;
        }
        String prev = playerRanks.put(local, r.getId());
        if (!r.getId().equalsIgnoreCase(prev)) {
            save();
        }
        Player online = Bukkit.getPlayer(local);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void applySyncedReset(UUID uuid, String playerName, long epoch) {
        checkEpoch(epoch);
        UUID local = resolveLocalUuid(uuid, playerName);
        if (local == null) return;
        if (playerRanks.remove(local) != null) {
            save();
        }
        Player online = Bukkit.getPlayer(local);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void applySyncedNone(UUID uuid, String playerName, long epoch) {
        checkEpoch(epoch);
        UUID local = resolveLocalUuid(uuid, playerName);
        if (local == null) return;
        if (playerRanks.remove(local) != null) {
            save();
        }
        Player online = Bukkit.getPlayer(local);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void applySyncedResetAll(long epoch) {
        if (epoch > lastResetEpoch) {
            lastResetEpoch = epoch;
        }
        playerRanks.clear();
        save();
        for (Player online : Bukkit.getOnlinePlayers()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void mirrorFromSMPCore(UUID uuid, String playerName, String rankId) {
        UUID local = resolveLocalUuid(uuid, playerName);
        if (local == null) return;
        if (rankId == null || rankId.equalsIgnoreCase(defaultRankId)) {
            if (playerRanks.remove(local) != null) save();
        } else {
            Rank r = getRankByName(rankId);
            if (r != null) {
                playerRanks.put(local, r.getId());
                save();
            }
        }
        Player online = Bukkit.getPlayer(local);
        if (online != null && online.isOnline()) {
            applyPermissionsAndVisuals(online);
        }
    }

    public void mirrorResetAllFromSMPCore(long epoch) {
        if (epoch > lastResetEpoch) lastResetEpoch = epoch;
        playerRanks.clear();
        save();
        for (Player online : Bukkit.getOnlinePlayers()) {
            applyPermissionsAndVisuals(online);
        }
    }

    private void mirrorSetToSMPCore(UUID uuid, String name, String rankId) {
        try {
            Plugin smp = Bukkit.getPluginManager().getPlugin("UltimateSMPCore");
            if (smp == null || !smp.isEnabled()) return;
            Object rm = smp.getClass().getMethod("getRankManager").invoke(smp);
            if (rm == null) return;
            Method m = rm.getClass().getMethod("mirrorFromNetworkRanks", UUID.class, String.class, String.class);
            m.invoke(rm, uuid, name, rankId);
        } catch (Throwable ignored) {
        }
    }

    private void mirrorResetToSMPCore(UUID uuid, String name) {
        mirrorSetToSMPCore(uuid, name, defaultRankId);
    }

    private void mirrorResetAllToSMPCore(long epoch) {
        try {
            Plugin smp = Bukkit.getPluginManager().getPlugin("UltimateSMPCore");
            if (smp == null || !smp.isEnabled()) return;
            Object rm = smp.getClass().getMethod("getRankManager").invoke(smp);
            if (rm == null) return;
            Method m = rm.getClass().getMethod("mirrorResetAllFromNetworkRanks", long.class);
            m.invoke(rm, epoch);
        } catch (Throwable ignored) {
        }
    }

    public void applyPermissionsAndVisuals(Player player) {
        if (player == null || !player.isOnline()) return;
        Rank rank = getRank(player.getUniqueId());

        PermissionAttachment old = attachments.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (!rank.getPermissions().isEmpty()) {
            PermissionAttachment att = player.addAttachment(plugin);
            for (String perm : rank.getPermissions()) {
                if (perm != null && !perm.isBlank()) {
                    att.setPermission(perm.trim(), true);
                }
            }
            attachments.put(player.getUniqueId(), att);
        }
        player.recalculatePermissions();

        if (plugin.getConfig().getBoolean("tablist-format", true)) {
            player.playerListName(NetworkRanksPlugin.color(rank.getPillPrefix() + rank.getTabColor() + player.getName()));
        }
    }

    public void removeAttachment(UUID uuid) {
        PermissionAttachment old = attachments.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (old != null && player != null) {
            try {
                player.removeAttachment(old);
                player.recalculatePermissions();
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void clearAllAttachments() {
        for (UUID uuid : new ArrayList<>(attachments.keySet())) {
            removeAttachment(uuid);
        }
    }

    @SuppressWarnings("deprecation")
    public OfflinePlayer findPlayerByName(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        for (OfflinePlayer off : Bukkit.getOfflinePlayers()) {
            if (off.getName() != null && off.getName().equalsIgnoreCase(name)) {
                return off;
            }
        }
        return Bukkit.getOfflinePlayer(name);
    }
}
