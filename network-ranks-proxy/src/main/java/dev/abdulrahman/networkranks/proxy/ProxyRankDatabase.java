package dev.abdulrahman.networkranks.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

public final class ProxyRankDatabase {

    public static final String CHANNEL = "netranks:sync";
    public static final String SMPCORE_CHANNEL = "smpcore:ranks";

    public record RankPacket(String action, UUID uuid, String playerName, String rankId) {
    }

    public record RankNamePacket(String action, String playerName, String rankId) {
    }

    private final Path ranksFile;
    private final Path nameRanksFile;
    private final Path namesFile;
    private final Path pendingNamesFile;
    private final Path metaFile;
    private final Properties ranksProps = new Properties();
    private final Properties nameRanksProps = new Properties();
    private final Properties namesProps = new Properties();
    private final Properties pendingNamesProps = new Properties();
    private final Properties metaProps = new Properties();

    public ProxyRankDatabase(Path dataDir) {
        this.ranksFile = dataDir.resolve("player-ranks.properties");
        this.nameRanksFile = dataDir.resolve("name-ranks.properties");
        this.namesFile = dataDir.resolve("player-names.properties");
        this.pendingNamesFile = dataDir.resolve("pending-name-ranks.properties");
        this.metaFile = dataDir.resolve("sync-meta.properties");
        load();
    }

    public synchronized void load() {
        try {
            Files.createDirectories(ranksFile.getParent());
            loadProps(ranksFile, ranksProps);
            loadProps(nameRanksFile, nameRanksProps);
            loadProps(namesFile, namesProps);
            loadProps(pendingNamesFile, pendingNamesProps);
            loadProps(metaFile, metaProps);
        } catch (IOException ignored) {
        }
    }

    private void loadProps(Path path, Properties target) throws IOException {
        if (Files.exists(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                target.load(in);
            }
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(ranksFile.getParent());
            saveProps(ranksFile, ranksProps, "NetworkRanks Centralized Proxy Storage (UUID -> Rank)");
            saveProps(nameRanksFile, nameRanksProps, "NetworkRanks Name Rank Storage (lowercase name -> Rank)");
            saveProps(namesFile, namesProps, "NetworkRanks Known Player Names (lowercase name -> UUID)");
            saveProps(pendingNamesFile, pendingNamesProps, "NetworkRanks Pending Name Ranks (lowercase name -> Rank)");
            saveProps(metaFile, metaProps, "NetworkRanks Sync Metadata (reset-epoch)");
        } catch (IOException ignored) {
        }
    }

    private void saveProps(Path path, Properties src, String comment) throws IOException {
        try (OutputStream out = Files.newOutputStream(path)) {
            src.store(out, comment);
        }
    }

    public synchronized long getResetEpoch() {
        String raw = metaProps.getProperty("reset-epoch", "0");
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    public synchronized long incrementResetEpoch() {
        long next = Math.max(getResetEpoch() + 1L, System.currentTimeMillis());
        metaProps.setProperty("reset-epoch", String.valueOf(next));
        save();
        return next;
    }

    public synchronized void recordName(UUID uuid, String playerName) {
        if (uuid == null || playerName == null || playerName.isBlank()) return;
        String key = playerName.trim().toLowerCase(Locale.ROOT);
        boolean changed = false;
        if (!uuid.toString().equals(namesProps.getProperty(key))) {
            namesProps.setProperty(key, uuid.toString());
            changed = true;
        }
        String byName = nameRanksProps.getProperty(key);
        if (byName != null && !byName.isBlank() && ranksProps.getProperty(uuid.toString()) == null) {
            ranksProps.setProperty(uuid.toString(), byName);
            changed = true;
        }
        if (changed) save();
    }

    public synchronized UUID findUuidByName(String playerName) {
        if (playerName == null || playerName.isBlank()) return null;
        String raw = namesProps.getProperty(playerName.trim().toLowerCase(Locale.ROOT));
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public synchronized String getRank(UUID uuid, String playerName) {
        if (uuid != null) {
            String byUuid = ranksProps.getProperty(uuid.toString());
            if (byUuid != null && !byUuid.isBlank()) return byUuid;
        }
        if (playerName != null && !playerName.isBlank()) {
            String byName = nameRanksProps.getProperty(playerName.trim().toLowerCase(Locale.ROOT));
            if (byName != null && !byName.isBlank()) {
                if (uuid != null) {
                    ranksProps.setProperty(uuid.toString(), byName);
                    save();
                }
                return byName;
            }
        }
        return null;
    }

    public synchronized void setRank(UUID uuid, String playerName, String rankId) {
        if (rankId == null || rankId.isBlank()) return;
        String cleanRank = rankId.trim();
        if (cleanRank.equalsIgnoreCase("Member")) {
            removeRank(uuid, playerName);
            return;
        }
        if (uuid != null) {
            ranksProps.setProperty(uuid.toString(), cleanRank);
        }
        if (playerName != null && !playerName.isBlank()) {
            String key = playerName.trim().toLowerCase(Locale.ROOT);
            nameRanksProps.setProperty(key, cleanRank);
            if (uuid != null) {
                namesProps.setProperty(key, uuid.toString());
            }
            pendingNamesProps.remove(key);
        }
        save();
    }

    public synchronized void removeRank(UUID uuid, String playerName) {
        boolean changed = false;
        if (uuid != null && ranksProps.remove(uuid.toString()) != null) {
            changed = true;
        }
        if (playerName != null && !playerName.isBlank()) {
            String key = playerName.trim().toLowerCase(Locale.ROOT);
            if (nameRanksProps.remove(key) != null) changed = true;
            if (pendingNamesProps.remove(key) != null) changed = true;
        }
        if (changed) save();
    }

    public synchronized long clearAllRanks() {
        ranksProps.clear();
        nameRanksProps.clear();
        pendingNamesProps.clear();
        return incrementResetEpoch();
    }

    public synchronized void setPendingNameRank(String playerName, String rankId) {
        if (playerName == null || playerName.isBlank() || rankId == null || rankId.isBlank()) return;
        String key = playerName.trim().toLowerCase(Locale.ROOT);
        String cleanRank = rankId.trim();
        if (cleanRank.equalsIgnoreCase("Member")) {
            removeRank(findUuidByName(playerName), playerName);
            return;
        }
        nameRanksProps.setProperty(key, cleanRank);
        pendingNamesProps.setProperty(key, cleanRank);
        save();
    }

    public synchronized String consumePendingNameRank(String playerName) {
        if (playerName == null || playerName.isBlank()) return null;
        String key = playerName.trim().toLowerCase(Locale.ROOT);
        Object removed = pendingNamesProps.remove(key);
        if (removed == null) return null;
        save();
        return removed.toString();
    }

    public static byte[] encodeSync(UUID uuid, String playerName, String rankId, long epoch) {
        String safeName = (playerName == null || playerName.isBlank()) ? "-" : playerName.trim();
        return ("SYNC|" + uuid + "|" + safeName + "|" + rankId + "|" + epoch).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] encodeNone(UUID uuid, String playerName, long epoch) {
        String safeName = (playerName == null || playerName.isBlank()) ? "-" : playerName.trim();
        return ("NONE|" + uuid + "|" + safeName + "|" + epoch).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] encodeReset(UUID uuid, String playerName, long epoch) {
        String safeName = (playerName == null || playerName.isBlank()) ? "-" : playerName.trim();
        return ("RESET|" + uuid + "|" + safeName + "|" + epoch).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] encodeResetAll(long epoch) {
        return ("RESETALL|" + epoch).getBytes(StandardCharsets.UTF_8);
    }

    public static boolean isResetAll(byte[] data) {
        if (data == null || data.length == 0) return false;
        String raw = new String(data, StandardCharsets.UTF_8).trim();
        return raw.equals("RESETALL") || raw.startsWith("RESETALL|");
    }

    public static RankPacket decode(byte[] data) {
        if (data == null || data.length == 0) return null;
        String raw = new String(data, StandardCharsets.UTF_8).trim();
        String[] parts = raw.split("\\|");
        if (parts.length < 2) return null;
        String action = parts[0].trim();
        try {
            UUID uuid = UUID.fromString(parts[1].trim());
            if ("GET".equals(action)) {
                String name = (parts.length >= 3 && !parts[2].trim().equals("-")) ? parts[2].trim() : "";
                return new RankPacket(action, uuid, name, "");
            }
            if ("RESET".equals(action)) {
                String name = (parts.length >= 3 && !parts[2].trim().equals("-")) ? parts[2].trim() : "";
                return new RankPacket(action, uuid, name, "");
            }
            if ("SET".equals(action)) {
                if (parts.length >= 4) {
                    String name = parts[2].trim().equals("-") ? "" : parts[2].trim();
                    return new RankPacket(action, uuid, name, parts[3].trim());
                }
                if (parts.length == 3) {
                    return new RankPacket(action, uuid, "", parts[2].trim());
                }
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static RankNamePacket decodeNamePacket(byte[] data) {
        if (data == null || data.length == 0) return null;
        String raw = new String(data, StandardCharsets.UTF_8).trim();
        String[] parts = raw.split("\\|", 3);
        if (parts.length < 3 || !"SETNAME".equals(parts[0].trim())) return null;
        String name = parts[1].trim();
        String rankId = parts[2].trim();
        if (name.isEmpty() || rankId.isEmpty()) return null;
        return new RankNamePacket(parts[0].trim(), name, rankId);
    }
}
