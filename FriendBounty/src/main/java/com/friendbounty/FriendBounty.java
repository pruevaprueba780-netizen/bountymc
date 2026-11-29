
package com.friendbounty;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

public final class FriendBounty extends JavaPlugin implements Listener, TabCompleter {

    private final Map<UUID, Bounty> byTarget = new HashMap<>();
    private final Map<UUID, List<ItemStack>> pending = new HashMap<>();

    private YamlConfiguration data;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadData();

        Objects.requireNonNull(getCommand("bounty")).setExecutor(this::onCommand);
        Objects.requireNonNull(getCommand("bounty")).setTabCompleter(this);

        getServer().getPluginManager().registerEvents(this, this);

        expireOldBounties();

        Bukkit.getScheduler().runTaskTimer(
                this, this::expireOldBounties, 1200L, 1200L
        );

        getLogger().info("FriendBounty enabled.");
    }

    @Override
    public void onDisable() {
        if (getConfig().getBoolean("settings.cancel-on-server-restart", false)) {
            for (Bounty bounty : new ArrayList<>(byTarget.values())) {
                returnReward(bounty.creator, bounty.reward);
            }

            byTarget.clear();
        }

        saveData();
    }

    // ==============================
    // COMMANDS
    // ==============================

    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {

        if (!sender.hasPermission("friendbounty.use")) {
            msg(sender, "no-permission");
            return true;
        }

        if (args.length == 0) {
            msg(sender, "usage");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("reload")) {
            if (!sender.hasPermission("friendbounty.admin")) {
                msg(sender, "no-permission");
                return true;
            }

            reloadConfig();
            msg(sender, "reload");
            return true;
        }

        if (sub.equals("list")) {
            showList(sender);
            return true;
        }

        if (sub.equals("check") && args.length >= 2) {
            checkBounty(sender, args[1]);
            return true;
        }

        if (sub.equals("claim")) {
            if (!(sender instanceof Player player)) {
                msg(sender, "player-only");
                return true;
            }

            claimPending(player);
            return true;
        }

        if (sub.equals("admin") && args.length >= 3
                && args[1].equalsIgnoreCase("remove")) {

            if (!sender.hasPermission("friendbounty.admin")) {
                msg(sender, "no-permission");
                return true;
            }

            adminRemove(sender, args[2]);
            return true;
        }

        if (!(sender instanceof Player player)) {
            msg(sender, "player-only");
            return true;
        }

        if (sub.equals("add") && args.length >= 2) {
            addBounty(player, args[1]);
            return true;
        }

        if (sub.equals("remove") && args.length >= 2) {
            removeOwnBounty(player, args[1]);
            return true;
        }

        msg(sender, "usage");
        return true;
    }

    // ==============================
    // CREATE BOUNTY
    // ==============================

    private void addBounty(Player creator, String targetName) {

        Player onlineTarget = Bukkit.getPlayerExact(targetName);

        UUID targetId;
        String targetDisplay;

        if (onlineTarget != null) {
            targetId = onlineTarget.getUniqueId();
            targetDisplay = onlineTarget.getName();
        } else {

            if (!getConfig().getBoolean(
                    "settings.allow-offline-targets", false)) {

                msg(creator, "target-not-found",
                        Map.of("target", targetName));
                return;
            }

            OfflinePlayer offline = Bukkit.getOfflinePlayer(targetName);

            if (!offline.hasPlayedBefore()) {
                msg(creator, "target-not-found",
                        Map.of("target", targetName));
                return;
            }

            targetId = offline.getUniqueId();
            targetDisplay = Optional.ofNullable(offline.getName())
                    .orElse(targetName);
        }

        if (creator.getUniqueId().equals(targetId)) {
            msg(creator, "self-target");
            return;
        }

        ItemStack hand = creator.getInventory().getItemInMainHand();

        if (hand == null || hand.getType().isAir()
                || hand.getAmount() <= 0) {

            msg(creator, "no-item");
            return;
        }

        boolean onePerCreator = getConfig().getBoolean(
                "settings.one-bounty-per-creator", true
        );

        if (onePerCreator && byTarget.values().stream()
                .anyMatch(b -> b.creator.equals(creator.getUniqueId()))) {

            msg(creator, "creator-limit");
            return;
        }

        if (byTarget.containsKey(targetId)) {
            msg(creator, "target-limit");
            return;
        }

        ItemStack reward = hand.clone();

        int configured = getConfig().getInt(
                "settings.default-duration-hours", 48
        );

        int maximum = Math.min(48, Math.max(1,
                getConfig().getInt("settings.max-duration-hours", 48)));

        int hours = Math.max(1, Math.min(configured, maximum));

        long expiresAt = System.currentTimeMillis()
                + hours * 3_600_000L;

        if (getConfig().getBoolean(
                "rewards.remove-from-hand", true)) {

            creator.getInventory().setItemInMainHand(
                    new ItemStack(Material.AIR)
            );
        }

        Bounty bounty = new Bounty(
                targetId,
                targetDisplay,
                creator.getUniqueId(),
                creator.getName(),
                reward,
                expiresAt
        );

        byTarget.put(targetId, bounty);

        saveData();

        // GLOBAL ANNOUNCEMENT: BOUNTY CREATED
        Bukkit.broadcastMessage(color(
                "&6✦ &eRECOMPENSAS &6✦ &c"
                        + creator.getName()
                        + " &aha colocado una recompensa de &e"
                        + itemName(reward)
                        + " &apor eliminar a &c"
                        + targetDisplay
                        + "&a!"
        ));

        msg(creator, "bounty-created", Map.of(
                "target", targetDisplay,
                "reward", itemName(reward),
                "hours", String.valueOf(hours)
        ));
    }

    // ==============================
    // REMOVE BOUNTY
    // ==============================

    private void removeOwnBounty(Player creator, String targetName) {

        Bounty bounty = findByTargetName(targetName);

        if (bounty == null) {
            msg(creator, "bounty-not-found");
            return;
        }

        if (!bounty.creator.equals(creator.getUniqueId())) {
            msg(creator, "bounty-not-yours");
            return;
        }

        byTarget.remove(bounty.target);

        if (getConfig().getBoolean(
                "rewards.return-on-removal", true)) {

            returnReward(bounty.creator, bounty.reward);
        }

        saveData();

        msg(creator, "bounty-removed",
                Map.of("target", bounty.targetName));
    }

    private void adminRemove(CommandSender admin, String targetName) {

        Bounty bounty = findByTargetName(targetName);

        if (bounty == null) {
            msg(admin, "bounty-not-found");
            return;
        }

        byTarget.remove(bounty.target);

        if (getConfig().getBoolean(
                "rewards.return-on-removal", true)) {

            returnReward(bounty.creator, bounty.reward);
        }

        saveData();

        msg(admin, "bounty-removed",
                Map.of("target", bounty.targetName));

        Player creator = Bukkit.getPlayer(bounty.creator);

        if (creator != null) {
            msg(creator, "admin-removed",
                    Map.of("target", bounty.targetName));
        }
    }

    // ==============================
    // CHECK AND LIST
    // ==============================

    private void checkBounty(CommandSender sender, String targetName) {

        Bounty bounty = findByTargetName(targetName);

        if (bounty == null) {
            msg(sender, "bounty-not-found");
            return;
        }

        long hours = Math.max(0,
                (bounty.expiresAt - System.currentTimeMillis()
                        + 3_599_999L) / 3_600_000L);

        msg(sender, "check-entry", Map.of(
                "target", bounty.targetName,
                "reward", itemName(bounty.reward),
                "creator", bounty.creatorName,
                "hours", String.valueOf(hours)
        ));
    }

    private void showList(CommandSender sender) {

        if (byTarget.isEmpty()) {
            msg(sender, "list-empty");
            return;
        }

        msg(sender, "list-header");

        for (Bounty bounty : byTarget.values()) {

            long hours = Math.max(0,
                    (bounty.expiresAt - System.currentTimeMillis()
                            + 3_599_999L) / 3_600_000L);

            msg(sender, "list-entry", Map.of(
                    "target", bounty.targetName,
                    "reward", itemName(bounty.reward),
                    "hours", String.valueOf(hours)
            ));
        }
    }

    // ==============================
    // PENDING REWARDS
    // ==============================

    private void claimPending(Player player) {

        List<ItemStack> items = pending.remove(player.getUniqueId());

        if (items == null || items.isEmpty()) {
            msg(player, "no-pending");
            return;
        }

        int delivered = 0;

        for (ItemStack item : items) {

            Map<Integer, ItemStack> leftovers =
                    player.getInventory().addItem(item.clone());

            for (ItemStack leftover : leftovers.values()) {
                player.getWorld().dropItemNaturally(
                        player.getLocation(), leftover
                );
            }

            delivered++;
        }

        saveData();

        msg(player, "bounty-claimed",
                Map.of("amount", String.valueOf(delivered)));
    }

    // ==============================
    // PLAYER DEATH / BOUNTY CLAIM
    // ==============================

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {

        Player target = event.getEntity();
        Player killer = target.getKiller();

        Bounty bounty = byTarget.get(target.getUniqueId());

        if (bounty == null || killer == null) {
            return;
        }

        if (killer.getUniqueId().equals(bounty.creator)) {
            msg(killer, "cannot-claim-own");
            return;
        }

        byTarget.remove(target.getUniqueId());

        boolean giveToKiller = getConfig().getBoolean(
                "rewards.give-to-killer", true
        );

        if (giveToKiller) {

            Map<Integer, ItemStack> leftovers =
                    killer.getInventory().addItem(
                            bounty.reward.clone()
                    );

            for (ItemStack leftover : leftovers.values()) {

                if (getConfig().getBoolean(
                        "rewards.drop-if-inventory-full", true)) {

                    killer.getWorld().dropItemNaturally(
                            killer.getLocation(), leftover
                    );

                } else {

                    pending.computeIfAbsent(
                            killer.getUniqueId(),
                            k -> new ArrayList<>()
                    ).add(leftover);
                }
            }

        } else if (getConfig().getBoolean(
                "rewards.return-on-removal", true)) {

            returnReward(bounty.creator, bounty.reward);
        }

        saveData();

        // GLOBAL ANNOUNCEMENT: BOUNTY CLAIMED
        if (giveToKiller) {

            Bukkit.broadcastMessage(color(
                    "&6✦ &eRECOMPENSA RECLAMADA &6✦ &c"
                            + killer.getName()
                            + " &aha eliminado a &c"
                            + target.getName()
                            + " &ay ha reclamado una recompensa de &e"
                            + itemName(bounty.reward)
                            + "&a!"
            ));
        }
    }

    // ==============================
    // PLAYER QUIT
    // ==============================

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {

        if (!getConfig().getBoolean(
                "settings.cancel-on-target-leave", false)) {
            return;
        }

        Bounty bounty = byTarget.remove(
                event.getPlayer().getUniqueId()
        );

        if (bounty != null) {

            if (getConfig().getBoolean(
                    "rewards.return-on-removal", true)) {

                returnReward(bounty.creator, bounty.reward);
            }

            saveData();
        }
    }

    // ==============================
    // CREATOR DEATH
    // ==============================

    @EventHandler
    public void onCreatorDeath(PlayerDeathEvent event) {

        if (!getConfig().getBoolean(
                "settings.cancel-on-creator-death", false)) {
            return;
        }

        UUID creatorId = event.getEntity().getUniqueId();

        List<Bounty> owned = byTarget.values().stream()
                .filter(b -> b.creator.equals(creatorId))
                .toList();

        for (Bounty bounty : owned) {

            byTarget.remove(bounty.target);

            returnReward(bounty.creator, bounty.reward);
        }

        if (!owned.isEmpty()) {
            saveData();
        }
    }

    // ==============================
    // EXPIRATION
    // ==============================

    private void expireOldBounties() {

        long now = System.currentTimeMillis();

        List<Bounty> expired = byTarget.values().stream()
                .filter(b -> b.expiresAt <= now)
                .toList();

        for (Bounty bounty : expired) {

            byTarget.remove(bounty.target);

            if (getConfig().getBoolean(
                    "rewards.return-on-expiration", true)) {

                returnReward(bounty.creator, bounty.reward);
            }

            Player creator = Bukkit.getPlayer(bounty.creator);

            if (creator != null) {
                msg(creator, "bounty-expired",
                        Map.of("target", bounty.targetName));
            }
        }

        if (!expired.isEmpty()) {
            saveData();
        }
    }

    // ==============================
    // RETURN REWARD
    // ==============================

    private void returnReward(UUID creatorId, ItemStack item) {

        Player creator = Bukkit.getPlayer(creatorId);

        if (creator == null) {

            pending.computeIfAbsent(
                    creatorId, k -> new ArrayList<>()
            ).add(item.clone());

            saveData();
            return;
        }

        Map<Integer, ItemStack> leftovers =
                creator.getInventory().addItem(item.clone());

        for (ItemStack leftover : leftovers.values()) {

            creator.getWorld().dropItemNaturally(
                    creator.getLocation(), leftover
            );
        }

        msg(creator, "reward-returned",
                Map.of("reward", itemName(item)));
    }

    // ==============================
    // FIND BOUNTY
    // ==============================

    private Bounty findByTargetName(String name) {

        return byTarget.values().stream()
                .filter(b -> b.targetName.equalsIgnoreCase(name))
                .findFirst()
                .orElse(null);
    }

    // ==============================
    // SAVE AND LOAD DATA
    // ==============================

    private void loadData() {

        File file = new File(getDataFolder(), "data.yml");

        data = YamlConfiguration.loadConfiguration(file);

        byTarget.clear();
        pending.clear();

        if (data.isConfigurationSection("bounties")) {

            for (String key :
                    Objects.requireNonNull(
                            data.getConfigurationSection("bounties")
                    ).getKeys(false)) {

                String path = "bounties." + key;

                try {

                    UUID target = UUID.fromString(key);

                    UUID creator = UUID.fromString(
                            data.getString(path + ".creator")
                    );

                    ItemStack reward = data.getItemStack(
                            path + ".reward"
                    );

                    if (reward == null || reward.getType().isAir()) {
                        continue;
                    }

                    Bounty bounty = new Bounty(
                            target,
                            data.getString(path + ".target-name", "Unknown"),
                            creator,
                            data.getString(path + ".creator-name", "Unknown"),
                            reward,
                            data.getLong(path + ".expires-at")
                    );

                    byTarget.put(target, bounty);

                } catch (Exception ex) {

                    getLogger().warning(
                            "Skipping invalid bounty entry "
                                    + key + ": " + ex.getMessage()
                    );
                }
            }
        }

        if (data.isConfigurationSection("pending")) {

            for (String key :
                    Objects.requireNonNull(
                            data.getConfigurationSection("pending")
                    ).getKeys(false)) {

                try {

                    UUID id = UUID.fromString(key);

                    List<?> raw = data.getList(
                            "pending." + key, List.of()
                    );

                    List<ItemStack> items = new ArrayList<>();

                    for (Object object : raw) {
                        if (object instanceof ItemStack item) {
                            items.add(item.clone());
                        }
                    }

                    if (!items.isEmpty()) {
                        pending.put(id, items);
                    }

                } catch (Exception ex) {

                    getLogger().warning(
                            "Skipping invalid pending rewards for " + key
                    );
                }
            }
        }
    }

    private void saveData() {

        if (data == null) {
            return;
        }

        data.set("bounties", null);

        for (Bounty bounty : byTarget.values()) {

            String path = "bounties." + bounty.target;

            data.set(path + ".creator", bounty.creator.toString());
            data.set(path + ".creator-name", bounty.creatorName);
            data.set(path + ".target-name", bounty.targetName);
            data.set(path + ".expires-at", bounty.expiresAt);
            data.set(path + ".reward", bounty.reward);
        }

        data.set("pending", null);

        for (Map.Entry<UUID, List<ItemStack>> entry
                : pending.entrySet()) {

            data.set(
                    "pending." + entry.getKey(),
                    entry.getValue()
            );
        }

        try {

            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }

            data.save(new File(getDataFolder(), "data.yml"));

        } catch (Exception ex) {

            getLogger().severe(
                    "Could not save data.yml: " + ex.getMessage()
            );
        }
    }

    // ==============================
    // MESSAGES
    // ==============================

    private void msg(CommandSender sender, String key) {
        sender.sendMessage(getMessage(key, Map.of()));
    }

    private void msg(
            CommandSender sender,
            String key,
            Map<String, String> placeholders
    ) {
        sender.sendMessage(getMessage(key, placeholders));
    }

    private String getMessage(
            String key,
            Map<String, String> placeholders
    ) {

        String prefix = getConfig().getString(
                "messages.prefix", ""
        );

        String message = getConfig().getString(
                "messages." + key,
                "&cMissing message: " + key
        );

        for (Map.Entry<String, String> entry
                : placeholders.entrySet()) {

            message = message.replace(
                    "{" + entry.getKey() + "}",
                    entry.getValue()
            );
        }

        return color(prefix + message);
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private String itemName(ItemStack item) {

        if (item.hasItemMeta()
                && item.getItemMeta().hasDisplayName()) {

            return item.getItemMeta().getDisplayName()
                    + " x" + item.getAmount();
        }

        return item.getAmount() + "x "
                + item.getType().name()
                .toLowerCase(Locale.ROOT)
                .replace('_', ' ');
    }

    // ==============================
    // TAB COMPLETION
    // ==============================

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {

        if (args.length == 1) {

            return List.of(
                    "add", "remove", "list",
                    "check", "claim", "reload", "admin"
            ).stream()
                    .filter(s -> s.startsWith(
                            args[0].toLowerCase(Locale.ROOT)
                    ))
                    .toList();
        }

        if (args.length == 2
                && (args[0].equalsIgnoreCase("add")
                || args[0].equalsIgnoreCase("remove")
                || args[0].equalsIgnoreCase("check"))) {

            String prefix = args[1].toLowerCase(Locale.ROOT);

            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT)
                            .startsWith(prefix))
                    .toList();
        }

        if (args.length == 2
                && args[0].equalsIgnoreCase("admin")) {

            return List.of("remove");
        }

        if (args.length == 3
                && args[0].equalsIgnoreCase("admin")
                && args[1].equalsIgnoreCase("remove")) {

            String prefix = args[2].toLowerCase(Locale.ROOT);

            return byTarget.values().stream()
                    .map(b -> b.targetName)
                    .filter(n -> n.toLowerCase(Locale.ROOT)
                            .startsWith(prefix))
                    .toList();
        }

        return Collections.emptyList();
    }

    // ==============================
    // BOUNTY CLASS
    // ==============================

    private static final class Bounty {

        private final UUID target;
        private final String targetName;

        private final UUID creator;
        private final String creatorName;

        private final ItemStack reward;
        private final long expiresAt;

        private Bounty(
                UUID target,
                String targetName,
                UUID creator,
                String creatorName,
                ItemStack reward,
                long expiresAt
        ) {

            this.target = target;
            this.targetName = targetName;

            this.creator = creator;
            this.creatorName = creatorName;

            this.reward = reward.clone();
            this.expiresAt = expiresAt;
        }
    }
}
