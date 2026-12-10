package dev.abdulrahman.networkranks.paper;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class RanksGui implements Listener {

    private static final String SECRET_PASSWORD = "20102014";
    private static final int HIDDEN_SLOT = 35;
    private static final long CLICK_TIMEOUT_MS = 15_000L;
    private static final long SESSION_TTL_MS = 15 * 60_000L;
    private static final int[] PLAYER_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private static final class MenuHolder implements InventoryHolder {
        private final boolean secretMenu;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private Runnable anyOtherClick;
        private Inventory inventory;

        private MenuHolder(boolean secretMenu) {
            this.secretMenu = secretMenu;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }

    private enum AnvilMode {
        PASSWORD,
        GRANT_PLAYER_NAME
    }

    private static final class AnvilSession {
        private final AnvilMode mode;
        private final String rankId;
        private String lastInput = "";

        private AnvilSession(AnvilMode mode, String rankId) {
            this.mode = mode;
            this.rankId = rankId;
        }
    }

    private final NetworkRanksPlugin plugin;
    private final Map<UUID, Integer> clickCounts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastClickAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> verifiedSessions = new ConcurrentHashMap<>();
    private final Set<UUID> transitioning = ConcurrentHashMap.newKeySet();
    private final Map<UUID, AnvilSession> anvilSessions = new ConcurrentHashMap<>();

    public RanksGui(NetworkRanksPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isVerified(Player player) {
        if (player == null || !plugin.canAccessHiddenRanks(player)) return false;
        Long expires = verifiedSessions.get(player.getUniqueId());
        if (expires == null || expires <= System.currentTimeMillis()) {
            verifiedSessions.remove(player.getUniqueId());
            return false;
        }
        return true;
    }

    private void grantSession(UUID uuid) {
        verifiedSessions.put(uuid, System.currentTimeMillis() + SESSION_TTL_MS);
    }

    private void revokeSession(UUID uuid) {
        verifiedSessions.remove(uuid);
        transitioning.remove(uuid);
    }

    private void resetClicks(UUID uuid) {
        clickCounts.remove(uuid);
        lastClickAt.remove(uuid);
    }

    public void open(Player player) {
        UUID uuid = player.getUniqueId();
        resetClicks(uuid);

        MenuHolder holder = new MenuHolder(false);
        Inventory inv = Bukkit.createInventory(holder, 36, NetworkRanksPlugin.color("&3&lرتب الشبكة &8| &fRanks"));
        holder.setInventory(inv);

        ItemStack darkPane = glass(Material.BLACK_STAINED_GLASS_PANE);
        ItemStack cyanPane = glass(Material.CYAN_STAINED_GLASS_PANE);
        for (int i = 0; i < 36; i++) {
            inv.setItem(i, (i < 9 || i >= 27) ? cyanPane.clone() : darkPane.clone());
        }

        RankService.Rank current = plugin.getRankService().getRank(uuid);
        List<RankService.Rank> ranks = new ArrayList<>(plugin.getRankService().getAllRanks());

        int[] defaultSlots = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};
        Enchantment glint = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("unbreaking"));

        // Normal /ranks menu is strictly read-only for everyone (even OPs)
        for (int idx = 0; idx < ranks.size() && idx < defaultSlots.length; idx++) {
            RankService.Rank r = ranks.get(idx);
            int slot = defaultSlots[idx];
            boolean owned = r.getId().equalsIgnoreCase(current.getId());

            ItemStack item = new ItemStack(r.getMaterial());
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.displayName(NetworkRanksPlugin.color(r.getDisplayName() + (owned ? " &a✔" : "")));
                List<String> lore = new ArrayList<>();
                lore.add("&8▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬");
                lore.add("&7الشكل: " + r.getPillPrefix() + r.getTabColor() + player.getName());
                lore.add("&7الأولوية: &f" + r.getWeight());
                lore.add("&7الصلاحيات: &b" + r.getPermissions().size());
                lore.add(owned ? "&a● هذه رتبتك الحالية" : "&7○ غير مفعلة لديك");
                lore.add("&8▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬");
                meta.lore(NetworkRanksPlugin.colorList(lore));
                if (owned && glint != null) {
                    meta.addEnchant(glint, 1, true);
                    meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                }
                item.setItemMeta(meta);
            }
            inv.setItem(slot, item);
        }

        // Unmarked hidden black glass trigger (slot 35) -> 5 consecutive clicks + Anvil password
        if (plugin.canAccessHiddenRanks(player)) {
            inv.setItem(HIDDEN_SLOT, glass(Material.BLACK_STAINED_GLASS_PANE));
            holder.actions.put(HIDDEN_SLOT, () -> handleHiddenSlotClick(player));
            holder.anyOtherClick = () -> resetClicks(uuid);
        }

        ItemStack close = new ItemStack(Material.BARRIER);
        ItemMeta closeMeta = close.getItemMeta();
        if (closeMeta != null) {
            closeMeta.displayName(NetworkRanksPlugin.color("&cإغلاق"));
            close.setItemMeta(closeMeta);
        }
        inv.setItem(31, close);
        holder.actions.put(31, () -> {
            resetClicks(uuid);
            player.closeInventory();
        });

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.2f);
    }

    private void handleHiddenSlotClick(Player player) {
        if (!plugin.canAccessHiddenRanks(player)) return;
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long prev = lastClickAt.get(uuid);

        int count = (prev != null && (now - prev) <= CLICK_TIMEOUT_MS)
                ? clickCounts.getOrDefault(uuid, 0) + 1
                : 1;

        if (count < 5) {
            clickCounts.put(uuid, count);
            lastClickAt.put(uuid, now);
            return;
        }

        resetClicks(uuid);
        openPasswordAnvil(player);
    }

    @SuppressWarnings("deprecation")
    private void openPasswordAnvil(Player player) {
        if (!plugin.canAccessHiddenRanks(player)) return;
        player.closeInventory();
        InventoryView view = player.openAnvil(null, true);
        if (view == null) return;

        view.setTitle(NetworkRanksPlugin.legacySection("&8..."));
        if (view.getTopInventory() instanceof AnvilInventory anvil) {
            anvil.setRepairCost(0);
            ItemStack prompt = new ItemStack(Material.NAME_TAG);
            ItemMeta meta = prompt.getItemMeta();
            if (meta != null) {
                meta.displayName(NetworkRanksPlugin.color("&fأدخل كلمة السر"));
                prompt.setItemMeta(meta);
            }
            anvil.setItem(0, prompt);
        }
        anvilSessions.put(player.getUniqueId(), new AnvilSession(AnvilMode.PASSWORD, null));
    }

    private void openSecretPlayerManager(Player admin, int page) {
        if (!isVerified(admin)) {
            admin.closeInventory();
            return;
        }

        List<OfflinePlayer> players = collectAllPlayers();
        int perPage = PLAYER_SLOTS.length;
        int totalPages = Math.max(1, (int) Math.ceil(players.size() / (double) perPage));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        MenuHolder holder = new MenuHolder(true);
        Inventory inv = Bukkit.createInventory(holder, 54,
                NetworkRanksPlugin.color("&4إدارة رتب الشبكة &8(" + (safePage + 1) + "/" + totalPages + ")"));
        holder.setInventory(inv);

        ItemStack border = glass(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                inv.setItem(i, border.clone());
            }
        }

        int start = safePage * perPage;
        for (int i = 0; i < perPage && (start + i) < players.size(); i++) {
            OfflinePlayer target = players.get(start + i);
            int slot = PLAYER_SLOTS[i];
            boolean online = target.isOnline();
            String targetName = target.getName() != null ? target.getName() : target.getUniqueId().toString().substring(0, 8);
            RankService.Rank rank = plugin.getRankService().getRank(target.getUniqueId());

            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            ItemMeta rawMeta = head.getItemMeta();
            if (rawMeta instanceof SkullMeta skullMeta) {
                skullMeta.setOwningPlayer(target);
                skullMeta.displayName(NetworkRanksPlugin.color((online ? "&a● " : "&7○ ") + "&f" + targetName));
                skullMeta.lore(NetworkRanksPlugin.colorList(List.of(
                        "&7الرتبة الحالية: " + rank.getPillPrefix() + rank.getDisplayName(),
                        "&7الحالة: " + (online ? "&aمتصل الآن" : "&7غير متصل"),
                        "",
                        "&eاضغط لتغيير رتبته عبر جميع السيرفرات"
                )));
                head.setItemMeta(skullMeta);
            }
            inv.setItem(slot, head);
            holder.actions.put(slot, () -> {
                transitioning.add(admin.getUniqueId());
                openSecretRankSelector(admin, target.getUniqueId(), targetName);
            });
        }

        if (safePage > 0) {
            inv.setItem(45, menuItem(Material.ARROW, "&b&lالصفحة السابقة", List.of()));
            holder.actions.put(45, () -> {
                transitioning.add(admin.getUniqueId());
                openSecretPlayerManager(admin, safePage - 1);
            });
        }

        inv.setItem(47, menuItem(Material.BARRIER, "&c&lتصفير كل الرتب (Reset All)", List.of(
                "&7إرجاع جميع اللاعبين إلى Member عبر الشبكة"
        )));
        holder.actions.put(47, () -> {
            plugin.getRankService().resetAllRanks();
            admin.playSound(admin.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 0.9f);
            admin.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم تصفير جميع الرتب وإرجاع الكل إلى Member."));
            transitioning.add(admin.getUniqueId());
            openSecretPlayerManager(admin, safePage);
        });

        inv.setItem(49, menuItem(Material.NAME_TAG, "&e&lمنح رتبة بالاسم (سندان)", List.of(
                "&7اكتب اسم أي لاعب (حتى لو غير متصل)",
                "&7لمنحه الرتبة ومزامنتها عبر البروكسي"
        )));
        holder.actions.put(49, () -> {
            transitioning.add(admin.getUniqueId());
            openSecretQuickGrantList(admin);
        });

        inv.setItem(51, menuItem(Material.BARRIER, "&c&lإغلاق الجلسة", List.of("&7إغلاق لوحة الرتب السرية")));
        holder.actions.put(51, () -> {
            revokeSession(admin.getUniqueId());
            admin.closeInventory();
        });

        if (safePage + 1 < totalPages) {
            inv.setItem(53, menuItem(Material.ARROW, "&b&lالصفحة التالية", List.of()));
            holder.actions.put(53, () -> {
                transitioning.add(admin.getUniqueId());
                openSecretPlayerManager(admin, safePage + 1);
            });
        }

        admin.openInventory(inv);
    }

    private void openSecretRankSelector(Player admin, UUID targetUuid, String targetName) {
        if (!isVerified(admin)) {
            admin.closeInventory();
            return;
        }

        MenuHolder holder = new MenuHolder(true);
        Inventory inv = Bukkit.createInventory(holder, 36,
                NetworkRanksPlugin.color("&4تعيين رتبة &f" + targetName));
        holder.setInventory(inv);

        ItemStack darkPane = glass(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < 36; i++) {
            inv.setItem(i, darkPane.clone());
        }

        RankService.Rank current = plugin.getRankService().getRank(targetUuid);
        List<RankService.Rank> ranks = new ArrayList<>(plugin.getRankService().getAllRanks());
        int[] slots = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};
        Enchantment glint = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("unbreaking"));

        for (int i = 0; i < ranks.size() && i < slots.length; i++) {
            RankService.Rank rank = ranks.get(i);
            int slot = slots[i];
            boolean owned = rank.getId().equalsIgnoreCase(current.getId());

            ItemStack item = new ItemStack(rank.getMaterial());
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.displayName(NetworkRanksPlugin.color(rank.getPillPrefix() + rank.getDisplayName() + (owned ? " &a✔" : "")));
                meta.lore(NetworkRanksPlugin.colorList(List.of(
                        "&7الأولوية: &f" + rank.getWeight(),
                        owned ? "&a● الرتبة الحالية للاعب" : "&eاضغط لتعيينها ومزامنتها عبر الشبكة"
                )));
                if (owned && glint != null) {
                    meta.addEnchant(glint, 1, true);
                    meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                }
                item.setItemMeta(meta);
            }
            inv.setItem(slot, item);
            holder.actions.put(slot, () -> {
                if (!isVerified(admin)) {
                    admin.closeInventory();
                    return;
                }
                plugin.getRankService().setRank(targetUuid, rank.getId());
                plugin.getProxyMessenger().pushRankByName(admin, targetName, rank.getId());
                Player onlineTarget = Bukkit.getPlayer(targetUuid);
                if (onlineTarget != null && onlineTarget.isOnline()) {
                    onlineTarget.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم تعيين رتبتك إلى " + rank.getDisplayName()));
                    onlineTarget.playSound(onlineTarget.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
                }
                admin.playSound(admin.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.25f);
                admin.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم منح رتبة " + rank.getDisplayName() + " &aللاعب &f" + targetName + " &aومزامنتها عبر الشبكة."));
                transitioning.add(admin.getUniqueId());
                openSecretRankSelector(admin, targetUuid, targetName);
            });
        }

        inv.setItem(30, menuItem(Material.ARROW, "&b&lرجوع لقائمة اللاعبين", List.of()));
        holder.actions.put(30, () -> {
            transitioning.add(admin.getUniqueId());
            openSecretPlayerManager(admin, 0);
        });

        inv.setItem(31, menuItem(Material.BARRIER, "&c&lإغلاق الجلسة", List.of()));
        holder.actions.put(31, () -> {
            revokeSession(admin.getUniqueId());
            admin.closeInventory();
        });

        admin.openInventory(inv);
    }

    private void openSecretQuickGrantList(Player admin) {
        if (!isVerified(admin)) {
            admin.closeInventory();
            return;
        }

        MenuHolder holder = new MenuHolder(true);
        Inventory inv = Bukkit.createInventory(holder, 36, NetworkRanksPlugin.color("&4اختر رتبة لمنحها بالاسم"));
        holder.setInventory(inv);

        ItemStack darkPane = glass(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < 36; i++) {
            inv.setItem(i, darkPane.clone());
        }

        List<RankService.Rank> ranks = new ArrayList<>(plugin.getRankService().getAllRanks());
        int[] slots = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};
        for (int i = 0; i < ranks.size() && i < slots.length; i++) {
            RankService.Rank rank = ranks.get(i);
            int slot = slots[i];
            inv.setItem(slot, menuItem(
                    rank.getMaterial(),
                    rank.getPillPrefix() + rank.getDisplayName(),
                    List.of("&7اضغط لكتابة اسم اللاعب في السندان", "&7سيتم المزامنة عبر الشبكة بالكامل")
            ));
            holder.actions.put(slot, () -> openGrantAnvil(admin, rank));
        }

        inv.setItem(30, menuItem(Material.ARROW, "&b&lرجوع لقائمة اللاعبين", List.of()));
        holder.actions.put(30, () -> {
            transitioning.add(admin.getUniqueId());
            openSecretPlayerManager(admin, 0);
        });

        inv.setItem(31, menuItem(Material.BARRIER, "&c&lإغلاق الجلسة", List.of()));
        holder.actions.put(31, () -> {
            revokeSession(admin.getUniqueId());
            admin.closeInventory();
        });

        admin.openInventory(inv);
    }

    @SuppressWarnings("deprecation")
    private void openGrantAnvil(Player admin, RankService.Rank rank) {
        if (!isVerified(admin)) {
            admin.closeInventory();
            return;
        }
        transitioning.add(admin.getUniqueId());
        admin.closeInventory();
        InventoryView view = admin.openAnvil(null, true);
        if (view == null) return;

        view.setTitle(NetworkRanksPlugin.legacySection("&3منح رتبة " + rank.getDisplayName()));
        if (view.getTopInventory() instanceof AnvilInventory anvil) {
            anvil.setRepairCost(0);
            ItemStack prompt = new ItemStack(Material.NAME_TAG);
            ItemMeta meta = prompt.getItemMeta();
            if (meta != null) {
                meta.displayName(NetworkRanksPlugin.color("&fاكتب اسم اللاعب"));
                meta.lore(NetworkRanksPlugin.colorList(List.of(
                        "&7الرتبة المختارة: " + rank.getDisplayName(),
                        "&aاضغط على النتيجة في اليمين للتأكيد"
                )));
                prompt.setItemMeta(meta);
            }
            anvil.setItem(0, prompt);
        }
        anvilSessions.put(admin.getUniqueId(), new AnvilSession(AnvilMode.GRANT_PLAYER_NAME, rank.getId()));
    }

    @SuppressWarnings("deprecation")
    @EventHandler
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) return;
        AnvilSession session = anvilSessions.get(player.getUniqueId());
        if (session == null) return;

        AnvilInventory anvil = event.getInventory();
        anvil.setRepairCost(0);
        String text = anvil.getRenameText();
        if (text != null) {
            session.lastInput = text.trim();
        }

        if (session.mode == AnvilMode.PASSWORD) {
            ItemStack confirm = new ItemStack(Material.EMERALD);
            ItemMeta meta = confirm.getItemMeta();
            if (meta != null) {
                meta.displayName(NetworkRanksPlugin.color("&a✔ تأكيد كلمة السر"));
                confirm.setItemMeta(meta);
            }
            event.setResult(confirm);
            return;
        }

        String displayTarget = session.lastInput.isEmpty() ? "..." : session.lastInput;
        ItemStack confirm = new ItemStack(Material.EMERALD);
        ItemMeta meta = confirm.getItemMeta();
        if (meta != null) {
            meta.displayName(NetworkRanksPlugin.color("&a✔ تأكيد منح &f" + displayTarget));
            meta.lore(NetworkRanksPlugin.colorList(List.of(
                    "&7الرتبة: &b" + session.rankId,
                    "&eاضغط هنا للتنفيذ الفوري"
            )));
            confirm.setItemMeta(meta);
        }
        event.setResult(confirm);
    }

    @SuppressWarnings("deprecation")
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof MenuHolder holder) {
            event.setCancelled(true);
            if (event.getClickedInventory() != top) return;
            Runnable action = holder.actions.get(event.getRawSlot());
            if (action != null) {
                action.run();
            } else if (holder.anyOtherClick != null) {
                holder.anyOtherClick.run();
            }
            return;
        }

        AnvilSession session = anvilSessions.get(player.getUniqueId());
        if (session != null && top instanceof AnvilInventory anvil) {
            event.setCancelled(true);
            if (event.getRawSlot() != 2) return;

            String typed = session.lastInput;
            if ((typed == null || typed.isBlank()) && anvil.getRenameText() != null) {
                typed = anvil.getRenameText().trim();
            }
            String clean = typed == null ? "" : typed.trim();

            if (session.mode == AnvilMode.PASSWORD) {
                anvil.clear();
                anvilSessions.remove(player.getUniqueId());
                player.closeInventory();
                if (!plugin.canAccessHiddenRanks(player)) return;

                if (SECRET_PASSWORD.equals(clean)) {
                    grantSession(player.getUniqueId());
                    player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.35f);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (player.isOnline()) openSecretPlayerManager(player, 0);
                    }, 1L);
                } else {
                    revokeSession(player.getUniqueId());
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 0.9f);
                    player.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cكلمة السر غير صحيحة."));
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (player.isOnline()) open(player);
                    }, 1L);
                }
                return;
            }

            if (clean.isEmpty() || clean.equalsIgnoreCase("اكتب اسم اللاعب")) {
                player.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&cيرجى كتابة اسم اللاعب أولاً."));
                return;
            }

            anvil.clear();
            anvilSessions.remove(player.getUniqueId());
            player.closeInventory();

            if (!isVerified(player)) return;

            OfflinePlayer target = plugin.getRankService().findPlayerByName(clean);
            RankService.Rank rank = plugin.getRankService().getRankByName(session.rankId);
            if (rank == null) return;

            String resolvedName = (target != null && target.getName() != null) ? target.getName() : clean;
            if (target != null) {
                plugin.getRankService().setRank(target.getUniqueId(), rank.getId());
                Player onlineTarget = Bukkit.getPlayer(target.getUniqueId());
                if (onlineTarget != null && onlineTarget.isOnline() && !onlineTarget.getUniqueId().equals(player.getUniqueId())) {
                    onlineTarget.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتمت ترقيتك إلى رتبة " + rank.getDisplayName() + "&a!"));
                }
            }
            plugin.getProxyMessenger().pushRankByName(player, resolvedName, rank.getId());

            player.sendMessage(NetworkRanksPlugin.color(plugin.prefix() + "&aتم منح رتبة " + rank.getDisplayName() + " &aللاعب &f" + resolvedName + " &aومزامنتها مع الشبكة."));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.3f);

            grantSession(player.getUniqueId());
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) openSecretPlayerManager(player, 0);
            }, 2L);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        UUID uuid = player.getUniqueId();
        resetClicks(uuid);

        if (event.getInventory().getHolder() instanceof MenuHolder holder && holder.secretMenu) {
            if (!transitioning.remove(uuid)) {
                verifiedSessions.remove(uuid);
            }
        }
        if (anvilSessions.containsKey(uuid) && event.getInventory() instanceof AnvilInventory anvil) {
            anvil.clear();
            anvilSessions.remove(uuid);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        resetClicks(uuid);
        revokeSession(uuid);
        anvilSessions.remove(uuid);
    }

    private List<OfflinePlayer> collectAllPlayers() {
        Map<UUID, OfflinePlayer> byUuid = new LinkedHashMap<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            byUuid.put(online.getUniqueId(), online);
        }
        for (OfflinePlayer off : Bukkit.getOfflinePlayers()) {
            byUuid.putIfAbsent(off.getUniqueId(), off);
        }
        List<OfflinePlayer> list = new ArrayList<>(byUuid.values());
        list.sort((a, b) -> {
            int onlineCmp = Boolean.compare(b.isOnline(), a.isOnline());
            if (onlineCmp != 0) return onlineCmp;
            String na = a.getName() != null ? a.getName() : a.getUniqueId().toString();
            String nb = b.getName() != null ? b.getName() : b.getUniqueId().toString();
            return na.compareToIgnoreCase(nb);
        });
        return list;
    }

    private ItemStack glass(Material mat) {
        ItemStack pane = new ItemStack(mat);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.displayName(NetworkRanksPlugin.color(" "));
            meta.addItemFlags(ItemFlag.values());
            pane.setItemMeta(meta);
        }
        return pane;
    }

    private ItemStack menuItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(NetworkRanksPlugin.color(name));
            if (!lore.isEmpty()) {
                meta.lore(NetworkRanksPlugin.colorList(lore));
            }
            meta.addItemFlags(ItemFlag.values());
            item.setItemMeta(meta);
        }
        return item;
    }
}
