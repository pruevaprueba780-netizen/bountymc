package com.mostwanted;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

public final class MostWanted extends JavaPlugin implements Listener, CommandExecutor {

    private final Map<UUID, Bounty> byTarget = new HashMap<>();
    private final Map<UUID, List<ItemStack>> pending = new HashMap<>();

    private YamlConfiguration data;

    private static final int[] CONTENT_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private enum MenuType {
        MAIN, TARGETS, OWN, ACTIVE, CONFIRM_ADD, CONFIRM_REMOVE
    }

    private static final class MenuHolder implements InventoryHolder {
        final UUID owner;
        final MenuType type;
        final UUID target;
        final int page;
        Inventory inventory;

        MenuHolder(UUID owner, MenuType type, UUID target, int page) {
            this.owner = owner;
            this.type = type;
            this.target = target;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private record TargetEntry(UUID id, String name, OfflinePlayer player) {}

    private record Bounty(
            UUID target,
            String targetName,
            UUID creator,
            String creatorName,
            ItemStack reward,
            long expiresAt
    ) {
        Bounty {
            reward = reward.clone();
        }
    }

    // --------------------------------------------------
    // ACTIVACIÓN Y DESACTIVACIÓN
    // --------------------------------------------------

    @Override
    public void onEnable() {
        migrateLegacyFiles();

        saveDefaultConfig();
        loadData();

        Objects.requireNonNull(getCommand("bounty"),
                "El comando bounty no está definido en plugin.yml")
                .setExecutor(this);

        getServer().getPluginManager().registerEvents(this, this);

        expireOldBounties();

        Bukkit.getScheduler().runTaskTimer(
                this,
                this::expireOldBounties,
                1200L,
                1200L
        );

        getLogger().info("MostWanted 2.0.0 enabled.");
    }

    @Override
    public void onDisable() {
        if (getConfig().getBoolean("settings.cancel-on-server-restart", false)) {
            for (Bounty bounty : new ArrayList<>(byTarget.values())) {
                returnReward(bounty.creator(), bounty.reward());
            }

            byTarget.clear();
        }

        saveData();
    }

    private void migrateLegacyFiles() {
        File current = getDataFolder();
        File legacy = new File(current.getParentFile(), "FriendBounty");

        if (!legacy.exists() || legacy.equals(current)) {
            return;
        }

        if (!current.exists() && !current.mkdirs()) {
            getLogger().warning("No se pudo crear la carpeta de MostWanted.");
            return;
        }

        for (String fileName : List.of("config.yml", "data.yml")) {
            File oldFile = new File(legacy, fileName);
            File newFile = new File(current, fileName);

            if (!oldFile.isFile() || newFile.exists()) {
                continue;
            }

            try {
                Files.copy(oldFile.toPath(), newFile.toPath());
                getLogger().info("Archivo antiguo migrado: " + fileName);
            } catch (Exception exception) {
                getLogger().warning(
                        "No se pudo migrar " + fileName + ": "
                                + exception.getMessage()
                );
            }
        }
    }

    // --------------------------------------------------
    // COMANDO
    // --------------------------------------------------

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("friendbounty.admin")
                    && !sender.hasPermission("mostwanted.admin")) {
                msg(sender, "no-permission");
                return true;
            }

            reloadConfig();
            msg(sender, "reload");
            return true;
        }

        if (!(sender instanceof Player player)) {
            msg(sender, "player-only");
            return true;
        }

        if (!player.hasPermission("friendbounty.use")
                && !player.hasPermission("mostwanted.use")) {
            msg(player, "no-permission");
            return true;
        }

        openMain(player);
        return true;
    }

    // --------------------------------------------------
    // MENÚS
    // --------------------------------------------------

    private void open(
            Player player,
            MenuType type,
            String title,
            int size,
            UUID target,
            int page
    ) {
        MenuHolder holder = new MenuHolder(
                player.getUniqueId(),
                type,
                target,
                page
        );

        Inventory inventory = Bukkit.createInventory(
                holder,
                size,
                color(title)
        );

        holder.inventory = inventory;

        decorate(inventory, size);

        switch (type) {
            case MAIN -> buildMainMenu(player, inventory);
            case TARGETS -> buildTargetsMenu(player, inventory, page);
            case OWN -> buildOwnMenu(player, inventory, page);
            case ACTIVE -> buildActiveMenu(player, inventory, page);
            case CONFIRM_ADD -> buildAddConfirmation(player, inventory, target);
            case CONFIRM_REMOVE -> buildRemoveConfirmation(inventory, target);
        }

        player.openInventory(inventory);
    }

    private void decorate(Inventory inventory, int size) {
        ItemStack frame = item(
                Material.BROWN_STAINED_GLASS_PANE,
                "&8 ",
                "&7MostWanted"
        );

        ItemStack gold = item(
                Material.YELLOW_STAINED_GLASS_PANE,
                "&6 ",
                "&7Tablón de contratos"
        );

        for (int slot = 0; slot < size; slot++) {
            boolean edge = slot < 9
                    || slot >= size - 9
                    || slot % 9 == 0
                    || slot % 9 == 8;

            if (edge) {
                inventory.setItem(slot, frame);
            }
        }

        inventory.setItem(4, item(
                Material.GOLD_INGOT,
                "&6&l✦ MOSTWANTED ✦",
                "&7Tablón de buscados"
        ));

        // Estos espacios solo existen en inventarios de 54 casillas.
        if (size >= 54) {
            inventory.setItem(45, gold);
            inventory.setItem(53, gold);
        }
    }

    private void buildMainMenu(Player player, Inventory inventory) {
        inventory.setItem(10, item(
                Material.WRITABLE_BOOK,
                "&6&lPublicar contrato",
                "&7Ofrece un objeto por la cabeza",
                "&7de otro jugador.",
                "",
                "&eSelecciona un objetivo."
        ));

        inventory.setItem(12, item(
                Material.BOOK,
                "&6&lMis contratos",
                "&7Consulta tus contratos activos.",
                "&7También puedes retirarlos."
        ));

        inventory.setItem(14, item(
                Material.FILLED_MAP,
                "&6&lTablón de buscados",
                "&7Consulta las recompensas",
                "&7publicadas por otros jugadores."
        ));

        int count = pending.getOrDefault(
                player.getUniqueId(),
                List.of()
        ).size();

        inventory.setItem(16, item(
                Material.CHEST,
                "&6&lRecompensas pendientes",
                "&7Objetos pendientes: &f" + count,
                "",
                "&eHaz clic para recogerlos."
        ));

        inventory.setItem(22, item(
                Material.KNOWLEDGE_BOOK,
                "&e&lInformación",
                "&7Cada objetivo puede tener",
                "&7un solo contrato activo.",
                "&7Duración máxima: 48 horas.",
                "",
                "&8MostWanted 2.0.0"
        ));
    }

    private void buildTargetsMenu(
            Player player,
            Inventory inventory,
            int page
    ) {
        List<TargetEntry> targets = getAvailableTargets(player);

        renderPage(
                inventory,
                targets,
                page,
                entry -> {
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    SkullMeta meta = (SkullMeta) head.getItemMeta();

                    meta.setOwningPlayer(entry.player());
                    meta.setDisplayName(color("&6&l" + entry.name()));

                    meta.setLore(List.of(
                            color("&7Jugador: &f" + entry.name()),
                            color("&7Estado: " + (
                                    entry.player().isOnline()
                                            ? "&aConectado"
                                            : "&cDesconectado"
                            )),
                            color(""),
                            color("&eClic para seleccionar")
                    ));

                    head.setItemMeta(meta);
                    return head;
                },
                page,
                targets.size()
        );
    }

    private List<TargetEntry> getAvailableTargets(Player viewer) {
        Map<UUID, TargetEntry> targets = new HashMap<>();

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getUniqueId().equals(viewer.getUniqueId())) {
                continue;
            }

            OfflinePlayer offline = Bukkit.getOfflinePlayer(
                    online.getUniqueId()
            );

            targets.put(
                    online.getUniqueId(),
                    new TargetEntry(
                            online.getUniqueId(),
                            online.getName(),
                            offline
                    )
            );
        }

        if (getConfig().getBoolean("settings.allow-offline-targets", false)) {
            for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
                if (offline.getName() == null
                        || offline.getUniqueId().equals(viewer.getUniqueId())) {
                    continue;
                }

                targets.putIfAbsent(
                        offline.getUniqueId(),
                        new TargetEntry(
                                offline.getUniqueId(),
                                offline.getName(),
                                offline
                        )
                );
            }
        }

        return targets.values().stream()
                .sorted(Comparator.comparing(
                        TargetEntry::name,
                        String.CASE_INSENSITIVE_ORDER
                ))
                .toList();
    }

    private void buildOwnMenu(
            Player player,
            Inventory inventory,
            int page
    ) {
        List<Bounty> own = getOwnBounties(player);

        renderPage(
                inventory,
                own,
                page,
                bounty -> bountyIcon(
                        bounty,
                        "&cClic para retirar este contrato"
                ),
                page,
                own.size()
        );
    }

    private void buildActiveMenu(
            Player player,
            Inventory inventory,
            int page
    ) {
        List<Bounty> active = getActiveBounties();

        renderPage(
                inventory,
                active,
                page,
                bounty -> bountyIcon(
                        bounty,
                        "&7Publicado por: &f" + bounty.creatorName()
                ),
                page,
                active.size()
        );
    }

    private <T> void renderPage(
            Inventory inventory,
            List<T> entries,
            int page,
            java.util.function.Function<T, ItemStack> iconFactory,
            int currentPage,
            int total
    ) {
        int maxPages = Math.max(
                1,
                (int) Math.ceil((double) total / CONTENT_SLOTS.length)
        );

        int safePage = Math.max(
                0,
                Math.min(currentPage, maxPages - 1)
        );

        int start = safePage * CONTENT_SLOTS.length;

        for (int i = 0; i < CONTENT_SLOTS.length; i++) {
            int index = start + i;

            if (index >= entries.size()) {
                break;
            }

            inventory.setItem(
                    CONTENT_SLOTS[i],
                    iconFactory.apply(entries.get(index))
            );
        }

        if (safePage > 0) {
            inventory.setItem(45, item(
                    Material.ARROW,
                    "&e&lPágina anterior",
                    "&7Volver a la página " + safePage
            ));
        }

        inventory.setItem(49, item(
                Material.BARRIER,
                "&c&lVolver",
                "&7Regresar al menú principal"
        ));

        if (safePage < maxPages - 1) {
            inventory.setItem(53, item(
                    Material.ARROW,
                    "&e&lPágina siguiente",
                    "&7Ir a la página " + (safePage + 2)
            ));
        }

        inventory.setItem(4, item(
                Material.GOLD_INGOT,
                "&6&l✦ MOSTWANTED ✦",
                "&7Página &f" + (safePage + 1) + " &7de &f" + maxPages,
                "&7Elementos: &f" + total
        ));
    }

    private List<Bounty> getOwnBounties(Player player) {
        return byTarget.values().stream()
                .filter(b -> b.creator().equals(player.getUniqueId()))
                .sorted(Comparator.comparing(
                        Bounty::targetName,
                        String.CASE_INSENSITIVE_ORDER
                ))
                .toList();
    }

    private List<Bounty> getActiveBounties() {
        return byTarget.values().stream()
                .sorted(Comparator.comparing(
                        Bounty::targetName,
                        String.CASE_INSENSITIVE_ORDER
                ))
                .toList();
    }

    private void buildAddConfirmation(
            Player player,
            Inventory inventory,
            UUID targetId
    ) {
        OfflinePlayer target = Bukkit.getOfflinePlayer(targetId);
        String targetName = target.getName() == null
                ? "Desconocido"
                : target.getName();

        ItemStack hand = player.getInventory().getItemInMainHand();

        inventory.setItem(13, item(
                Material.PAPER,
                "&6&lContrato para " + targetName,
                "&7Recompensa:",
                "&f" + (hand.getType().isAir()
                        ? "Ninguna"
                        : itemName(hand)),
                "",
                "&7Comprueba el objeto antes",
                "&7de confirmar."
        ));

        inventory.setItem(11, item(
                Material.LIME_WOOL,
                "&a&lConfirmar contrato",
                "&7Publicar la recompensa"
        ));

        inventory.setItem(15, item(
                Material.RED_WOOL,
                "&c&lCancelar",
                "&7Volver a los objetivos"
        ));
    }

    private void buildRemoveConfirmation(
            Inventory inventory,
            UUID targetId
    ) {
        Bounty bounty = byTarget.get(targetId);

        if (bounty != null) {
            inventory.setItem(13, bountyIcon(
                    bounty,
                    "&7Se te devolverá el objeto."
            ));
        }

        inventory.setItem(11, item(
                Material.LIME_WOOL,
                "&a&lSí, retirar contrato"
        ));

        inventory.setItem(15, item(
                Material.RED_WOOL,
                "&c&lCancelar"
        ));
    }

    private void openMain(Player player) {
        open(
                player,
                MenuType.MAIN,
                getConfig().getString(
                        "gui.title",
                        "&8✦ &6&lMOSTWANTED &8✦"
                ),
                27,
                null,
                0
        );
    }

    private void openTargets(Player player, int page) {
        open(
                player,
                MenuType.TARGETS,
                getConfig().getString(
                        "gui.target-title",
                        "&8✦ &6Selecciona un objetivo"
                ),
                54,
                null,
                page
        );
    }

    private void openOwn(Player player, int page) {
        open(
                player,
                MenuType.OWN,
                getConfig().getString(
                        "gui.own-title",
                        "&8✦ &6Tus contratos"
                ),
                54,
                null,
                page
        );
    }

    private void openActive(Player player, int page) {
        open(
                player,
                MenuType.ACTIVE,
                getConfig().getString(
                        "gui.list-title",
                        "&8✦ &6Contratos activos"
                ),
                54,
                null,
                page
        );
    }

    // --------------------------------------------------
    // CLICS Y NAVEGACIÓN
    // --------------------------------------------------

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false)
                instanceof MenuHolder holder)) {
            return;
        }

        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)
                || !holder.owner.equals(player.getUniqueId())) {
            return;
        }

        if (event.getClickedInventory() == null
                || event.getClickedInventory()
                != event.getView().getTopInventory()) {
            return;
        }

        int slot = event.getRawSlot();

        switch (holder.type) {
            case MAIN -> handleMainClick(player, slot);

            case TARGETS -> handleTargetsClick(player, holder, slot);

            case OWN -> handleOwnClick(player, holder, slot);

            case ACTIVE -> handleActiveClick(player, holder, slot);

            case CONFIRM_ADD -> handleAddConfirmation(player, holder, slot);

            case CONFIRM_REMOVE -> handleRemoveConfirmation(player, holder, slot);
        }
    }

    private void handleMainClick(Player player, int slot) {
        switch (slot) {
            case 10 -> openTargets(player, 0);

            case 12 -> openOwn(player, 0);

            case 14 -> openActive(player, 0);

            case 16 -> {
                claimPending(player);
                openMain(player);
            }
        }
    }

    private void handleTargetsClick(
            Player player,
            MenuHolder holder,
            int slot
    ) {
        if (slot == 49) {
            openMain(player);
            return;
        }

        if (slot == 45 && holder.page > 0) {
            openTargets(player, holder.page - 1);
            return;
        }

        List<TargetEntry> targets = getAvailableTargets(player);

        if (slot == 53) {
            int nextPage = holder.page + 1;

            if (nextPage * CONTENT_SLOTS.length < targets.size()) {
                openTargets(player, nextPage);
            }

            return;
        }

        int index = getPageIndex(holder.page, slot);

        if (index < 0 || index >= targets.size()) {
            return;
        }

        TargetEntry target = targets.get(index);

        if (byTarget.containsKey(target.id())) {
            msg(player, "target-limit");
            openTargets(player, holder.page);
            return;
        }

        open(
                player,
                MenuType.CONFIRM_ADD,
                getConfig().getString(
                        "gui.confirm-title",
                        "&8Confirmar contrato"
                ),
                27,
                target.id(),
                0
        );
    }

    private void handleOwnClick(
            Player player,
            MenuHolder holder,
            int slot
    ) {
        if (slot == 49) {
            openMain(player);
            return;
        }

        if (slot == 45 && holder.page > 0) {
            openOwn(player, holder.page - 1);
            return;
        }

        List<Bounty> own = getOwnBounties(player);

        if (slot == 53) {
            int nextPage = holder.page + 1;

            if (nextPage * CONTENT_SLOTS.length < own.size()) {
                openOwn(player, nextPage);
            }

            return;
        }

        int index = getPageIndex(holder.page, slot);

        if (index < 0 || index >= own.size()) {
            return;
        }

        Bounty bounty = own.get(index);

        open(
                player,
                MenuType.CONFIRM_REMOVE,
                getConfig().getString(
                        "gui.confirm-title",
                        "&8Confirmar"
                ),
                27,
                bounty.target(),
                0
        );
    }

    private void handleActiveClick(
            Player player,
            MenuHolder holder,
            int slot
    ) {
        if (slot == 49) {
            openMain(player);
            return;
        }

        if (slot == 45 && holder.page > 0) {
            openActive(player, holder.page - 1);
            return;
        }

        List<Bounty> active = getActiveBounties();

        if (slot == 53) {
            int nextPage = holder.page + 1;

            if (nextPage * CONTENT_SLOTS.length < active.size()) {
                openActive(player, nextPage);
            }
        }
    }

    private void handleAddConfirmation(
            Player player,
            MenuHolder holder,
            int slot
    ) {
        if (slot == 15) {
            openTargets(player, 0);
            return;
        }

        if (slot != 11) {
            return;
        }

        UUID targetId = holder.target;

        if (targetId == null) {
            openTargets(player, 0);
            return;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayer(targetId);

        if (!target.isOnline()
                && !getConfig().getBoolean(
                        "settings.allow-offline-targets",
                        false
                )) {
            msg(player, "target-not-found", Map.of(
                    "target",
                    target.getName() == null ? "desconocido" : target.getName()
            ));

            openTargets(player, 0);
            return;
        }

        String targetName = target.getName();

        if (targetName == null) {
            msg(player, "target-not-found", Map.of(
                    "target",
                    "desconocido"
            ));

            openTargets(player, 0);
            return;
        }

        addBounty(player, targetId, targetName);
        openMain(player);
    }

    private void handleRemoveConfirmation(
            Player player,
            MenuHolder holder,
            int slot
    ) {
        if (slot == 15) {
            openOwn(player, 0);
            return;
        }

        if (slot == 11) {
            removeOwnBounty(player, holder.target);
            openOwn(player, 0);
        }
    }

    private int getPageIndex(int page, int slot) {
        for (int i = 0; i < CONTENT_SLOTS.length; i++) {
            if (CONTENT_SLOTS[i] == slot) {
                return page * CONTENT_SLOTS.length + i;
            }
        }

        return -1;
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false)
                instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    // --------------------------------------------------
    // CREACIÓN Y RETIRADA DE CONTRATOS
    // --------------------------------------------------

    private void addBounty(
            Player creator,
            UUID targetId,
            String targetName
    ) {
        if (creator.getUniqueId().equals(targetId)) {
            msg(creator, "self-target");
            return;
        }

        ItemStack hand = creator.getInventory().getItemInMainHand();

        if (hand.getType().isAir() || hand.getAmount() <= 0) {
            msg(creator, "no-item");
            return;
        }

        if (getConfig().getBoolean(
                "settings.one-bounty-per-creator",
                true
        ) && byTarget.values().stream().anyMatch(
                bounty -> bounty.creator().equals(creator.getUniqueId())
        )) {
            msg(creator, "creator-limit");
            return;
        }

        if (byTarget.containsKey(targetId)) {
            msg(creator, "target-limit");
            return;
        }

        ItemStack reward = hand.clone();

        int configured = getConfig().getInt(
                "settings.default-duration-hours",
                48
        );

        int maximum = Math.min(
                48,
                Math.max(
                        1,
                        getConfig().getInt(
                                "settings.max-duration-hours",
                                48
                        )
                )
        );

        int hours = Math.max(
                1,
                Math.min(configured, maximum)
        );

        long expiresAt = System.currentTimeMillis()
                + hours * 3_600_000L;

        if (getConfig().getBoolean(
                "rewards.remove-from-hand",
                true
        )) {
            creator.getInventory().setItemInMainHand(
                    new ItemStack(Material.AIR)
            );
        }

        Bounty bounty = new Bounty(
                targetId,
                targetName,
                creator.getUniqueId(),
                creator.getName(),
                reward,
                expiresAt
        );

        byTarget.put(targetId, bounty);
        saveData();

        Bukkit.broadcastMessage(color(
                "&8[&6✦ CONTRATO PUBLICADO ✦&8] "
                        + "&c&l" + creator.getName()
                        + " &7ha puesto precio a la cabeza de "
                        + "&c&l" + targetName
                        + " &8| &6" + itemName(reward)
        ));

        msg(creator, "bounty-created", Map.of(
                "target", targetName,
                "reward", itemName(reward)
        ));
    }

    private void removeOwnBounty(Player creator, UUID targetId) {
        Bounty bounty = byTarget.get(targetId);

        if (bounty == null) {
            msg(creator, "bounty-not-found");
            return;
        }

        if (!bounty.creator().equals(creator.getUniqueId())) {
            msg(creator, "bounty-not-yours");
            return;
        }

        byTarget.remove(targetId);

        if (getConfig().getBoolean(
                "rewards.return-on-removal",
                true
        )) {
            returnReward(bounty.creator(), bounty.reward());
        }

        saveData();

        msg(creator, "bounty-removed", Map.of(
                "target",
                bounty.targetName()
        ));
    }

    // --------------------------------------------------
    // ICONOS E INVENTARIOS
    // --------------------------------------------------

    private ItemStack bountyIcon(Bounty bounty, String extra) {
        ItemStack icon = new ItemStack(Material.PAPER);
        ItemMeta meta = icon.getItemMeta();

        meta.setDisplayName(color(
                "&6&l" + bounty.targetName()
        ));

        long hours = Math.max(
                0,
                (bounty.expiresAt() - System.currentTimeMillis()
                        + 3_599_999L) / 3_600_000L
        );

        meta.setLore(List.of(
                color("&7Recompensa: &f" + itemName(bounty.reward())),
                color("&7Creador: &f" + bounty.creatorName()),
                color("&7Tiempo restante: &6" + hours + "h"),
                color(""),
                color(extra)
        ));

        icon.setItemMeta(meta);
        return icon;
    }

    private ItemStack item(
            Material material,
            String name,
            String... lore
    ) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();

        meta.setDisplayName(color(name));

        meta.setLore(
                Arrays.stream(lore)
                        .map(this::color)
                        .toList()
        );

        stack.setItemMeta(meta);
        return stack;
    }

    // --------------------------------------------------
    // ENTREGA DE RECOMPENSAS
    // --------------------------------------------------

    private void claimPending(Player player) {
        List<ItemStack> items = pending.remove(
                player.getUniqueId()
        );

        if (items == null || items.isEmpty()) {
            msg(player, "no-pending");
            return;
        }

        for (ItemStack item : items) {
            Map<Integer, ItemStack> leftovers =
                    player.getInventory().addItem(item.clone());

            for (ItemStack leftover : leftovers.values()) {
                player.getWorld().dropItemNaturally(
                        player.getLocation(),
                        leftover
                );
            }
        }

        saveData();

        msg(player, "bounty-claimed", Map.of(
                "amount",
                String.valueOf(items.size())
        ));
    }

    private void returnReward(UUID creatorId, ItemStack item) {
        Player creator = Bukkit.getPlayer(creatorId);

        if (creator == null) {
            pending.computeIfAbsent(
                    creatorId,
                    ignored -> new ArrayList<>()
            ).add(item.clone());

            saveData();
            return;
        }

        Map<Integer, ItemStack> leftovers =
                creator.getInventory().addItem(item.clone());

        for (ItemStack leftover : leftovers.values()) {
            creator.getWorld().dropItemNaturally(
                    creator.getLocation(),
                    leftover
            );
        }

        msg(creator, "reward-returned", Map.of(
                "reward",
                itemName(item)
        ));
    }

    // --------------------------------------------------
    // MUERTES Y COBRO DE CONTRATOS
    // --------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player target = event.getEntity();

        Bounty bounty = byTarget.get(target.getUniqueId());

        if (bounty == null) {
            return;
        }

        Player killer = resolveKiller(event);

        if (killer == null) {
            return;
        }

        if (killer.getUniqueId().equals(bounty.creator())) {
            msg(killer, "cannot-claim-own");
            return;
        }

        byTarget.remove(target.getUniqueId());

        if (getConfig().getBoolean(
                "rewards.give-to-killer",
                true
        )) {
            Map<Integer, ItemStack> leftovers =
                    killer.getInventory().addItem(
                            bounty.reward().clone()
                    );

            for (ItemStack leftover : leftovers.values()) {
                if (getConfig().getBoolean(
                        "rewards.drop-if-inventory-full",
                        true
                )) {
                    killer.getWorld().dropItemNaturally(
                            killer.getLocation(),
                            leftover
                    );
                } else {
                    pending.computeIfAbsent(
                            killer.getUniqueId(),
                            ignored -> new ArrayList<>()
                    ).add(leftover);
                }
            }
        } else if (getConfig().getBoolean(
                "rewards.return-on-removal",
                true
        )) {
            returnReward(
                    bounty.creator(),
                    bounty.reward()
            );
        }

        saveData();

        playClaimAnnouncement(
                killer,
                target.getName()
        );
    }

    private Player resolveKiller(PlayerDeathEvent event) {
        // La API moderna de Paper identifica la entidad responsable
        // incluso cuando el daño procede de un proyectil.

        Entity causingEntity = event.getDamageSource()
                .getCausingEntity();

        if (causingEntity instanceof Player player) {
            return player;
        }

        if (causingEntity instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();

            if (shooter instanceof Player player) {
                return player;
            }
        }

        if (causingEntity instanceof TNTPrimed tnt
                && tnt.getSource() instanceof Player player) {
            return player;
        }

        // Compatibilidad adicional con el método tradicional.
        return event.getEntity().getKiller();
    }

    private void playClaimAnnouncement(
            Player hunter,
            String targetName
    ) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.playSound(
                    online.getLocation(),
                    Sound.ENTITY_LIGHTNING_BOLT_THUNDER,
                    0.85f,
                    1.0f
            );
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                online.playSound(
                        online.getLocation(),
                        Sound.ITEM_GOAT_HORN_SOUND_6,
                        1.0f,
                        1.0f
                );
            }

            Bukkit.broadcastMessage(color(
                    "&8[&6✦ CONTRATO CUMPLIDO ✦&8] "
                            + "&c&l" + hunter.getName()
                            + " &7ha cobrado la recompensa por la cabeza de "
                            + "&c&l" + targetName
                            + "&7."
            ));
        }, 8L);
    }

    // --------------------------------------------------
    // OTROS EVENTOS
    // --------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onCreatorDeath(PlayerDeathEvent event) {
        if (!getConfig().getBoolean(
                "settings.cancel-on-creator-death",
                false
        )) {
            return;
        }

        UUID creatorId = event.getEntity().getUniqueId();

        List<Bounty> owned = byTarget.values().stream()
                .filter(bounty -> bounty.creator().equals(creatorId))
                .toList();

        for (Bounty bounty : owned) {
            byTarget.remove(bounty.target());

            returnReward(
                    bounty.creator(),
                    bounty.reward()
            );
        }

        if (!owned.isEmpty()) {
            saveData();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (!getConfig().getBoolean(
                "settings.cancel-on-target-leave",
                false
        )) {
            return;
        }

        Bounty bounty = byTarget.remove(
                event.getPlayer().getUniqueId()
        );

        if (bounty != null) {
            if (getConfig().getBoolean(
                    "rewards.return-on-removal",
                    true
            )) {
                returnReward(
                        bounty.creator(),
                        bounty.reward()
                );
            }

            saveData();
        }
    }

    // --------------------------------------------------
    // EXPIRACIÓN
    // --------------------------------------------------

    private void expireOldBounties() {
        long now = System.currentTimeMillis();

        List<Bounty> expired = byTarget.values().stream()
                .filter(bounty -> bounty.expiresAt() <= now)
                .toList();

        for (Bounty bounty : expired) {
            byTarget.remove(bounty.target());

            if (getConfig().getBoolean(
                    "rewards.return-on-expiration",
                    true
            )) {
                returnReward(
                        bounty.creator(),
                        bounty.reward()
                );
            }

            Player creator = Bukkit.getPlayer(
                    bounty.creator()
            );

            if (creator != null) {
                msg(creator, "bounty-expired", Map.of(
                        "target",
                        bounty.targetName()
                ));
            }
        }

        if (!expired.isEmpty()) {
            saveData();
        }
    }

    // --------------------------------------------------
    // GUARDADO Y CARGA DE DATOS
    // --------------------------------------------------

    private void loadData() {
        File file = new File(
                getDataFolder(),
                "data.yml"
        );

        data = YamlConfiguration.loadConfiguration(file);

        byTarget.clear();
        pending.clear();

        if (data.isConfigurationSection("bounties")) {
            for (String key : Objects.requireNonNull(
                    data.getConfigurationSection("bounties")
            ).getKeys(false)) {
                try {
                    UUID target = UUID.fromString(key);

                    UUID creator = UUID.fromString(
                            data.getString(
                                    "bounties." + key + ".creator"
                            )
                    );

                    ItemStack reward = data.getItemStack(
                            "bounties." + key + ".reward"
                    );

                    if (reward == null || reward.getType().isAir()) {
                        continue;
                    }

                    Bounty bounty = new Bounty(
                            target,
                            data.getString(
                                    "bounties." + key + ".target-name",
                                    "Unknown"
                            ),
                            creator,
                            data.getString(
                                    "bounties." + key + ".creator-name",
                                    "Unknown"
                            ),
                            reward,
                            data.getLong(
                                    "bounties." + key + ".expires-at"
                            )
                    );

                    byTarget.put(target, bounty);

                } catch (Exception exception) {
                    getLogger().warning(
                            "Entrada de recompensa inválida "
                                    + key + ": "
                                    + exception.getMessage()
                    );
                }
            }
        }

        if (data.isConfigurationSection("pending")) {
            for (String key : Objects.requireNonNull(
                    data.getConfigurationSection("pending")
            ).getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);

                    List<?> raw = data.getList(
                            "pending." + key,
                            List.of()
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

                } catch (Exception exception) {
                    getLogger().warning(
                            "Recompensas pendientes inválidas para "
                                    + key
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
            String path = "bounties." + bounty.target();

            data.set(
                    path + ".creator",
                    bounty.creator().toString()
            );

            data.set(
                    path + ".creator-name",
                    bounty.creatorName()
            );

            data.set(
                    path + ".target-name",
                    bounty.targetName()
            );

            data.set(
                    path + ".expires-at",
                    bounty.expiresAt()
            );

            data.set(
                    path + ".reward",
                    bounty.reward()
            );
        }

        data.set("pending", null);

        for (var entry : pending.entrySet()) {
            data.set(
                    "pending." + entry.getKey(),
                    entry.getValue()
            );
        }

        try {
            data.save(new File(
                    getDataFolder(),
                    "data.yml"
            ));
        } catch (Exception exception) {
            getLogger().severe(
                    "No se pudo guardar data.yml: "
                            + exception.getMessage()
            );
        }
    }

    // --------------------------------------------------
    // MENSAJES Y UTILIDADES
    // --------------------------------------------------

    private void msg(CommandSender sender, String key) {
        sender.sendMessage(message(key, Map.of()));
    }

    private void msg(
            CommandSender sender,
            String key,
            Map<String, String> values
    ) {
        sender.sendMessage(message(key, values));
    }

    private String message(
            String key,
            Map<String, String> values
    ) {
        String text = getConfig().getString(
                "messages.prefix",
                ""
        ) + getConfig().getString(
                "messages." + key,
                "&c" + key
        );

        for (var entry : values.entrySet()) {
            text = text.replace(
                    "{" + entry.getKey() + "}",
                    entry.getValue()
            );
        }

        return color(text);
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

        return item.getAmount()
                + "x "
                + item.getType().name()
                .toLowerCase(Locale.ROOT)
                .replace('_', ' ');
    }
}
