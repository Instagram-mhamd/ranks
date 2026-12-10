package dev.abdulrahman.networkranks.paper;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public final class RanksPapiHook extends PlaceholderExpansion {

    private final NetworkRanksPlugin plugin;

    public RanksPapiHook(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "netranks";
    }

    @Override
    public @NotNull String getAuthor() {
        return "DEV ABDULRAHMAN";
    }

    @Override
    public @NotNull String getVersion() {
        return "1.0.0";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) return "";
        RankService.Rank rank = plugin.getRankService().getRank(player.getUniqueId());
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "rank" -> rank.getId();
            case "display" -> NetworkRanksPlugin.legacySection(rank.getDisplayName());
            case "prefix" -> NetworkRanksPlugin.legacySection(rank.getPillPrefix());
            case "color" -> NetworkRanksPlugin.legacySection(rank.getTabColor());
            case "weight" -> String.valueOf(rank.getWeight());
            default -> null;
        };
    }
}
