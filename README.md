# NetworkRanks (Lobby + Sub-Servers + Proxy)

Two lightweight, zero-database plugins built specifically for unified cross-server ranks across your **Proxy (Velocity / BungeeCord / Waterfall)**, **Lobby**, and **Sub-Servers**.

## Compiled Plugins (built automatically via GitHub Actions)
1. **`NetworkRanks-Proxy-1.0.0.jar`** -> Install ONLY in your **Proxy** `plugins/` folder (works on both Velocity and BungeeCord/Waterfall).
2. **`NetworkRanks-Paper-1.0.0.jar`** -> Install in your **Lobby** and **every Paper sub-server** `plugins/` folder.

## Features
- Zero MySQL database required — syncs live across all servers over `netranks:sync`.
- Centralized rank storage on the Proxy (`player-ranks.properties`) + local server cache (`data/ranks-cache.yml`).
- `/ranks` interactive GUI (OPs/Owners can click any rank -> Anvil prompt -> type player name to grant rank network-wide!).
- `/setrank <player> <rank>` on any Paper server, or `/netrank <player> <rank>` on Proxy console.
- Built-in Chat formatting, Tablist rank badges, Bukkit permission attachments per rank, and PlaceholderAPI placeholders (`%netranks_rank%`, `%netranks_prefix%`, `%netranks_color%`, `%netranks_weight%`).
