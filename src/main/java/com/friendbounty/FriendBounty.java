package com.friendbounty;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.stream.Collectors;

public final class FriendBounty extends JavaPlugin implements Listener, CommandExecutor {
    private final Map<UUID, Bounty> byTarget = new HashMap<>();
    private final Map<UUID, List<ItemStack>> pending = new HashMap<>();
    private YamlConfiguration data;

    private enum MenuType { MAIN, TARGETS, OWN, ACTIVE, CONFIRM_ADD, CONFIRM_REMOVE }
    private static final class MenuHolder implements InventoryHolder {
        final UUID owner;
        final MenuType type;
        final UUID target;
        Inventory inventory;
        MenuHolder(UUID owner, MenuType type, UUID target) {
            this.owner = owner; this.type = type; this.target = target;
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    @Override public void onEnable() {
        migrateLegacyFiles();
        saveDefaultConfig();
        loadData();
        Objects.requireNonNull(getCommand("bounty")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        expireOldBounties();
        Bukkit.getScheduler().runTaskTimer(this, this::expireOldBounties, 1200L, 1200L);
        getLogger().info("MostWanted 2.0.0 enabled.");
    }

    private void migrateLegacyFiles() {
        File legacy = new File(getDataFolder().getParentFile(), "FriendBounty");
        File current = getDataFolder();
        if (!legacy.exists() || legacy.equals(current)) return;
        if (!current.exists() && !current.mkdirs()) {
            getLogger().warning("No se pudo crear la carpeta de MostWanted para migrar los datos.");
            return;
        }
        for (String fileName : List.of("config.yml", "data.yml")) {
            File oldFile = new File(legacy, fileName);
            File newFile = new File(current, fileName);
            if (oldFile.isFile() && !newFile.exists()) {
                try {
                    if (fileName.endsWith(".yml")) {
                        String contents = Files.readString(oldFile.toPath());
                        contents = contents.replace("FriendBounty", "MostWanted");
                        Files.writeString(newFile.toPath(), contents);
                    } else {
                        Files.copy(oldFile.toPath(), newFile.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
                    }
                    getLogger().info("Archivo antiguo migrado: " + fileName);
                } catch (Exception ex) {
                    getLogger().warning("No se pudo migrar " + fileName + ": " + ex.getMessage());
                }
            }
        }
    }

    @Override public void onDisable() {
        if (getConfig().getBoolean("settings.cancel-on-server-restart", false)) {
            for (Bounty b : new ArrayList<>(byTarget.values())) returnReward(b.creator, b.reward);
            byTarget.clear();
        }
        saveData();
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("friendbounty.admin") && !sender.hasPermission("mostwanted.admin")) { msg(sender, "no-permission"); return true; }
            reloadConfig();
            msg(sender, "reload");
            return true;
        }
        if (!(sender instanceof Player player)) { msg(sender, "player-only"); return true; }
        if (!player.hasPermission("friendbounty.use") && !player.hasPermission("mostwanted.use")) { msg(player, "no-permission"); return true; }
        openMain(player);
        return true;
    }

    private void open(Player p, MenuType type, String title, int size, UUID target) {
        MenuHolder holder = new MenuHolder(p.getUniqueId(), type, target);
        Inventory inv = Bukkit.createInventory(holder, size, color(title));
        holder.inventory = inv;
        ItemStack frame = item(Material.BROWN_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < size; i++) {
            boolean edge = i < 9 || i >= size - 9 || i % 9 == 0 || i % 9 == 8;
            if (edge) inv.setItem(i, frame);
        }
        switch (type) {
            case MAIN -> {
                inv.setItem(10, item(Material.WRITABLE_BOOK, "&6&lPublicar contrato",
                        "&7Ofrece un objeto por la cabeza de otro jugador.", "&6Selecciona un objetivo."));
                inv.setItem(12, item(Material.BARRIER, "&c&lMis contratos",
                        "&7Consulta o retira tus contratos activos."));
                inv.setItem(14, item(Material.GOLD_INGOT, "&6&lTablon de buscados",
                        "&7Consulta los jugadores con precio por su cabeza."));
                int count = pending.getOrDefault(p.getUniqueId(), List.of()).size();
                inv.setItem(16, item(Material.CHEST, "&6&lReclamar recompensas",
                        "&7Entregas pendientes: &f" + count, "&6Recoge tus objetos."));
                inv.setItem(22, item(Material.BOOK, "&6Información",
                        "&7Cada objetivo puede tener un solo contrato.",
                        "&7Los contratos duran hasta 48 horas."));
            }
            case TARGETS -> {
                int slot = 0;
                for (Player targetPlayer : Bukkit.getOnlinePlayers().stream()
                        .filter(x -> !x.getUniqueId().equals(p.getUniqueId()))
                        .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList()) {
                    if (slot >= 45) break;
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    SkullMeta meta = (SkullMeta) head.getItemMeta();
                    meta.setOwningPlayer(targetPlayer);
                    meta.setDisplayName(color("&6" + targetPlayer.getName()));
                    meta.setLore(List.of(color("&7Seleccionar como objetivo"), color("&aClic para continuar")));
                    head.setItemMeta(meta);
                    inv.setItem(slot++, head);
                }
                inv.setItem(49, item(Material.ARROW, "&cVolver"));
            }
            case OWN -> {
                int slot = 0;
                for (Bounty b : byTarget.values().stream().filter(x -> x.creator.equals(p.getUniqueId()))
                        .sorted(Comparator.comparing(x -> x.targetName, String.CASE_INSENSITIVE_ORDER)).toList()) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, bountyIcon(b, "&cClic para retirar esta recompensa"));
                }
                if (slot == 0) inv.setItem(22, item(Material.GRAY_DYE, "&7No tienes recompensas activas."));
                inv.setItem(49, item(Material.ARROW, "&cVolver"));
            }
            case ACTIVE -> {
                int slot = 0;
                for (Bounty b : byTarget.values().stream()
                        .sorted(Comparator.comparing(x -> x.targetName, String.CASE_INSENSITIVE_ORDER)).toList()) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, bountyIcon(b, "&7Publicada por: &f" + b.creatorName));
                }
                if (slot == 0) inv.setItem(22, item(Material.GRAY_DYE, "&7No hay recompensas activas."));
                inv.setItem(49, item(Material.ARROW, "&cVolver"));
            }
            case CONFIRM_ADD -> {
                Bounty preview = null;
                Player targetPlayer = Bukkit.getPlayer(target);
                inv.setItem(13, targetPlayer == null
                        ? item(Material.BARRIER, "&cJugador desconectado")
                        : item(Material.PLAYER_HEAD, "&6Objetivo: " + targetPlayer.getName(),
                            "&7Recompensa: &f" + itemName(p.getInventory().getItemInMainHand())));
                inv.setItem(11, item(Material.LIME_WOOL, "&a&lConfirmar", "&7Publicar recompensa"));
                inv.setItem(15, item(Material.RED_WOOL, "&c&lCancelar"));
            }
            case CONFIRM_REMOVE -> {
                Bounty b = byTarget.get(target);
                if (b != null) inv.setItem(13, bountyIcon(b, "&7Se te devolverá el objeto."));
                inv.setItem(11, item(Material.LIME_WOOL, "&a&lSí, retirar"));
                inv.setItem(15, item(Material.RED_WOOL, "&c&lCancelar"));
            }
        }
        p.openInventory(inv);
    }

    private void openMain(Player p) { open(p, MenuType.MAIN, getConfig().getString("gui.title", "&8✦ &6&lMOSTWANTED &8✦"), 27, null); }
    private void openTargets(Player p) { open(p, MenuType.TARGETS, getConfig().getString("gui.target-title", "&8✦ &6Selecciona un objetivo"), 54, null); }
    private void openOwn(Player p) { open(p, MenuType.OWN, getConfig().getString("gui.own-title", "&8✦ &6Tus contratos"), 54, null); }
    private void openActive(Player p) { open(p, MenuType.ACTIVE, getConfig().getString("gui.list-title", "&8✦ &6Contratos activos"), 54, null); }

    @EventHandler public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof MenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || !holder.owner.equals(p.getUniqueId())) return;
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        switch (holder.type) {
            case MAIN -> {
                if (slot == 10) openTargets(p);
                else if (slot == 12) openOwn(p);
                else if (slot == 14) openActive(p);
                else if (slot == 16) { claimPending(p); openMain(p); }
            }
            case TARGETS -> {
                if (slot == 49) { openMain(p); return; }
                ItemStack clicked = event.getCurrentItem();
                if (clicked == null || !(clicked.getItemMeta() instanceof SkullMeta meta)
                        || meta.getOwningPlayer() == null) return;
                UUID targetId = meta.getOwningPlayer().getUniqueId();
                open(p, MenuType.CONFIRM_ADD, getConfig().getString("gui.confirm-title", "&8Confirmar"), 27, targetId);
            }
            case OWN -> {
                if (slot == 49) { openMain(p); return; }
                ItemStack clicked = event.getCurrentItem();
                if (clicked == null || !clicked.hasItemMeta()) return;
                Bounty found = byTarget.values().stream().filter(b ->
                        b.creator.equals(p.getUniqueId()) &&
                        clicked.getItemMeta().getLore() != null &&
                        clicked.getItemMeta().getLore().contains(color("&0" + b.target.toString())))
                        .findFirst().orElse(null);
                if (found != null) open(p, MenuType.CONFIRM_REMOVE, getConfig().getString("gui.confirm-title", "&8Confirmar"), 27, found.target);
            }
            case ACTIVE -> { if (slot == 49) openMain(p); }
            case CONFIRM_ADD -> {
                if (slot == 15) { openTargets(p); return; }
                if (slot == 11) {
                    Player target = Bukkit.getPlayer(holder.target);
                    if (target == null) { msg(p, "target-not-found", Map.of("target", "desconectado")); openTargets(p); return; }
                    addBounty(p, target);
                    openMain(p);
                }
            }
            case CONFIRM_REMOVE -> {
                if (slot == 15) { openOwn(p); return; }
                if (slot == 11) { removeOwnBounty(p, holder.target); openOwn(p); }
            }
        }
    }

    @EventHandler public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuHolder) event.setCancelled(true);
    }

    private void addBounty(Player creator, Player target) {
        UUID targetId = target.getUniqueId();
        if (creator.getUniqueId().equals(targetId)) { msg(creator, "self-target"); return; }
        ItemStack hand = creator.getInventory().getItemInMainHand();
        if (hand.getType().isAir() || hand.getAmount() <= 0) { msg(creator, "no-item"); return; }
        if (getConfig().getBoolean("settings.one-bounty-per-creator", true) &&
                byTarget.values().stream().anyMatch(b -> b.creator.equals(creator.getUniqueId()))) {
            msg(creator, "creator-limit"); return;
        }
        if (byTarget.containsKey(targetId)) { msg(creator, "target-limit"); return; }

        ItemStack reward = hand.clone();
        int configured = getConfig().getInt("settings.default-duration-hours", 48);
        int maximum = Math.min(48, Math.max(1, getConfig().getInt("settings.max-duration-hours", 48)));
        int hours = Math.max(1, Math.min(configured, maximum));
        long expiresAt = System.currentTimeMillis() + hours * 3_600_000L;
        if (getConfig().getBoolean("rewards.remove-from-hand", true))
            creator.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        byTarget.put(targetId, new Bounty(targetId, target.getName(), creator.getUniqueId(),
                creator.getName(), reward, expiresAt));
        saveData();
        Bukkit.broadcastMessage(color("&8[&6✦ &6NUEVO CONTRATO &6✦&8] &6" + creator.getName()
                + " &7ha puesto precio a la cabeza de &6&l" + target.getName()
                + " &8| &6" + itemName(reward)));
        msg(creator, "bounty-created", Map.of("target", target.getName(), "reward", itemName(reward)));
    }

    private void removeOwnBounty(Player creator, UUID targetId) {
        Bounty b = byTarget.get(targetId);
        if (b == null) { msg(creator, "bounty-not-found"); return; }
        if (!b.creator.equals(creator.getUniqueId())) { msg(creator, "bounty-not-yours"); return; }
        byTarget.remove(targetId);
        if (getConfig().getBoolean("rewards.return-on-removal", true)) returnReward(b.creator, b.reward);
        saveData();
        msg(creator, "bounty-removed", Map.of("target", b.targetName));
    }

    private ItemStack bountyIcon(Bounty b, String extra) {
        ItemStack icon = new ItemStack(Material.PAPER);
        ItemMeta meta = icon.getItemMeta();
        meta.setDisplayName(color("&6" + b.targetName));
        long hours = Math.max(0, (b.expiresAt - System.currentTimeMillis() + 3_599_999L) / 3_600_000L);
        meta.setLore(List.of(color("&7Recompensa: &f" + itemName(b.reward)),
                color("&7Creador: &f" + b.creatorName), color("&7Tiempo restante: &6" + hours + "h"),
                color(extra), color("&0" + b.target.toString())));
        icon.setItemMeta(meta);
        return icon;
    }

    private ItemStack item(Material material, String name, String... lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(color(name));
        meta.setLore(Arrays.stream(lore).map(this::color).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private void claimPending(Player player) {
        List<ItemStack> items = pending.remove(player.getUniqueId());
        if (items == null || items.isEmpty()) { msg(player, "no-pending"); return; }
        for (ItemStack item : items) {
            Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item.clone());
            for (ItemStack leftover : leftovers.values()) player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
        saveData();
        msg(player, "bounty-claimed", Map.of("amount", String.valueOf(items.size())));
    }

    @EventHandler public void onDeath(PlayerDeathEvent event) {
        Player target = event.getEntity();
        Bounty b = byTarget.get(target.getUniqueId());
        if (b == null) return;
        Player killer = resolveKiller(target);
        if (killer == null) return;
        if (killer.getUniqueId().equals(b.creator)) { msg(killer, "cannot-claim-own"); return; }

        byTarget.remove(target.getUniqueId());
        if (getConfig().getBoolean("rewards.give-to-killer", true)) {
            Map<Integer, ItemStack> leftovers = killer.getInventory().addItem(b.reward.clone());
            for (ItemStack leftover : leftovers.values()) {
                if (getConfig().getBoolean("rewards.drop-if-inventory-full", true))
                    killer.getWorld().dropItemNaturally(killer.getLocation(), leftover);
                else pending.computeIfAbsent(killer.getUniqueId(), k -> new ArrayList<>()).add(leftover);
            }
        } else if (getConfig().getBoolean("rewards.return-on-removal", true)) returnReward(b.creator, b.reward);
        saveData();
        playClaimAnnouncement(killer, target.getName(), b);
    }

    private void playClaimAnnouncement(Player hunter, String targetName, Bounty bounty) {
        // La secuencia se reproduce individualmente para cada jugador conectado.
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.playSound(online.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.85f, 1.0f);
        }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                // Sound variant 6 corresponde al cuerno de cabra "Yearn".
                online.playSound(online.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_6, 1.0f, 1.0f);
            }
            Bukkit.broadcastMessage(color("&8[&6✦ &6CONTRATO CUMPLIDO &6✦&8] &6&l"
                    + hunter.getName() + " &7ha cobrado la recompensa por la cabeza de &c&l"
                    + targetName + "&7."));
        }, 8L);
    }

    private Player resolveKiller(Player target) {
        Player killer = target.getKiller();
        if (killer != null) return killer;
        if (target.getLastDamageCause() instanceof EntityDamageByEntityEvent damage) {
            Entity damager = damage.getDamager();
            if (damager instanceof Player p) return p;
            if (damager instanceof Projectile projectile) {
                ProjectileSource shooter = projectile.getShooter();
                if (shooter instanceof Player p) return p;
            }
            if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p;
        }
        return null;
    }

    @EventHandler public void onCreatorDeath(PlayerDeathEvent event) {
        if (!getConfig().getBoolean("settings.cancel-on-creator-death", false)) return;
        UUID creatorId = event.getEntity().getUniqueId();
        List<Bounty> owned = byTarget.values().stream().filter(b -> b.creator.equals(creatorId)).toList();
        for (Bounty b : owned) {
            byTarget.remove(b.target);
            returnReward(b.creator, b.reward);
        }
        if (!owned.isEmpty()) saveData();
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        if (!getConfig().getBoolean("settings.cancel-on-target-leave", false)) return;
        Bounty b = byTarget.remove(event.getPlayer().getUniqueId());
        if (b != null) {
            if (getConfig().getBoolean("rewards.return-on-removal", true)) returnReward(b.creator, b.reward);
            saveData();
        }
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        // Pending items can be collected from the GUI.
    }

    private void expireOldBounties() {
        long now = System.currentTimeMillis();
        List<Bounty> expired = byTarget.values().stream().filter(b -> b.expiresAt <= now).toList();
        for (Bounty b : expired) {
            byTarget.remove(b.target);
            if (getConfig().getBoolean("rewards.return-on-expiration", true)) returnReward(b.creator, b.reward);
            Player creator = Bukkit.getPlayer(b.creator);
            if (creator != null) msg(creator, "bounty-expired", Map.of("target", b.targetName));
        }
        if (!expired.isEmpty()) saveData();
    }

    private void returnReward(UUID creatorId, ItemStack item) {
        Player creator = Bukkit.getPlayer(creatorId);
        if (creator == null) {
            pending.computeIfAbsent(creatorId, k -> new ArrayList<>()).add(item.clone());
            saveData(); return;
        }
        Map<Integer, ItemStack> leftovers = creator.getInventory().addItem(item.clone());
        for (ItemStack leftover : leftovers.values()) creator.getWorld().dropItemNaturally(creator.getLocation(), leftover);
        msg(creator, "reward-returned", Map.of("reward", itemName(item)));
    }

    private void loadData() {
        File file = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(file);
        byTarget.clear(); pending.clear();
        if (data.isConfigurationSection("bounties")) {
            for (String key : Objects.requireNonNull(data.getConfigurationSection("bounties")).getKeys(false)) {
                try {
                    UUID target = UUID.fromString(key);
                    UUID creator = UUID.fromString(data.getString("bounties." + key + ".creator"));
                    ItemStack reward = data.getItemStack("bounties." + key + ".reward");
                    if (reward == null || reward.getType().isAir()) continue;
                    Bounty b = new Bounty(target, data.getString("bounties." + key + ".target-name", "Unknown"),
                            creator, data.getString("bounties." + key + ".creator-name", "Unknown"),
                            reward, data.getLong("bounties." + key + ".expires-at"));
                    byTarget.put(target, b);
                } catch (Exception ex) { getLogger().warning("Entrada de recompensa inválida " + key + ": " + ex.getMessage()); }
            }
        }
        if (data.isConfigurationSection("pending")) {
            for (String key : Objects.requireNonNull(data.getConfigurationSection("pending")).getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    List<?> raw = data.getList("pending." + key, List.of());
                    List<ItemStack> items = raw.stream().filter(ItemStack.class::isInstance)
                            .map(ItemStack.class::cast).map(ItemStack::clone).collect(Collectors.toCollection(ArrayList::new));
                    if (!items.isEmpty()) pending.put(id, items);
                } catch (Exception ex) { getLogger().warning("Recompensas pendientes inválidas para " + key); }
            }
        }
    }

    private void saveData() {
        if (data == null) return;
        data.set("bounties", null);
        for (Bounty b : byTarget.values()) {
            String path = "bounties." + b.target;
            data.set(path + ".creator", b.creator.toString());
            data.set(path + ".creator-name", b.creatorName);
            data.set(path + ".target-name", b.targetName);
            data.set(path + ".expires-at", b.expiresAt);
            data.set(path + ".reward", b.reward);
        }
        data.set("pending", null);
        for (var entry : pending.entrySet()) data.set("pending." + entry.getKey(), entry.getValue());
        try { data.save(new File(getDataFolder(), "data.yml")); }
        catch (Exception ex) { getLogger().severe("No se pudo guardar data.yml: " + ex.getMessage()); }
    }

    private void msg(CommandSender sender, String key) { sender.sendMessage(message(key, Map.of())); }
    private void msg(CommandSender sender, String key, Map<String,String> values) { sender.sendMessage(message(key, values)); }
    private String message(String key, Map<String,String> values) {
        String text = getConfig().getString("messages.prefix", "") + getConfig().getString("messages." + key, "&c" + key);
        for (var e : values.entrySet()) text = text.replace("{" + e.getKey() + "}", e.getValue());
        return color(text);
    }
    private String color(String text) { return ChatColor.translateAlternateColorCodes('&', text); }
    private String itemName(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName())
            return item.getItemMeta().getDisplayName() + " x" + item.getAmount();
        return item.getAmount() + "x " + item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private record Bounty(UUID target, String targetName, UUID creator, String creatorName,
                          ItemStack reward, long expiresAt) {
        Bounty { reward = reward.clone(); }
    }
}
