package de.goldrausch;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class Goldrausch extends JavaPlugin implements Listener, TabExecutor {

    private static final String GUI_TITLE = "§6§lGoldrausch §8» §7Rangliste";

    private static final String[] BOOK_ENCHANTS = {
            "efficiency", "unbreaking", "fortune", "mending", "sharpness",
            "protection", "looting", "power", "feather_falling", "silk_touch"
    };

    private final Map<UUID, PlayerData> data = new HashMap<>();
    private final Set<String> placedOres = new HashSet<>();
    private final Random random = new Random();

    private File dataFile;
    private int target;
    private double bookChance;

    /** Gespeicherte Daten pro Spieler. */
    private static class PlayerData {
        String name = "?";
        int count = 0;
        boolean rewarded = false;
    }

    /** Markiert unser GUI, damit wir Klicks darin abbrechen können. */
    private static class GuiHolder implements InventoryHolder {
        private Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    // ------------------------------------------------------------------
    // Start / Stop
    // ------------------------------------------------------------------

    @Override
    public void onEnable() {
        saveDefaultConfig();
        target = Math.max(1, getConfig().getInt("target", 5000));
        bookChance = getConfig().getDouble("book-chance-percent", 0.3);

        dataFile = new File(getDataFolder(), "data.yml");
        loadData();

        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("goldrausch")).setExecutor(this);

        // Alle 2 Minuten automatisch speichern
        Bukkit.getScheduler().runTaskTimer(this, this::saveDataAsync, 20L * 120, 20L * 120);
        getLogger().info("Goldrausch aktiviert! Ziel: " + target + " Erze.");
    }

    @Override
    public void onDisable() {
        writeFile(snapshot());
    }

    // ------------------------------------------------------------------
    // Speichern / Laden
    // ------------------------------------------------------------------

    private void loadData() {
        data.clear();
        if (!dataFile.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = yaml.getConfigurationSection("players");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                PlayerData d = new PlayerData();
                d.name = sec.getString(key + ".name", "?");
                d.count = sec.getInt(key + ".count", 0);
                d.rewarded = sec.getBoolean(key + ".rewarded", false);
                data.put(id, d);
            } catch (IllegalArgumentException ignored) {
                // ungültige UUID überspringen
            }
        }
    }

    private String snapshot() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, PlayerData> e : data.entrySet()) {
            String path = "players." + e.getKey();
            yaml.set(path + ".name", e.getValue().name);
            yaml.set(path + ".count", e.getValue().count);
            yaml.set(path + ".rewarded", e.getValue().rewarded);
        }
        return yaml.saveToString();
    }

    private void saveDataAsync() {
        String content = snapshot();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> writeFile(content));
    }

    private synchronized void writeFile(String content) {
        try {
            getDataFolder().mkdirs();
            Files.writeString(dataFile.toPath(), content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            getLogger().warning("Konnte data.yml nicht speichern: " + ex.getMessage());
        }
    }

    private PlayerData getData(Player p) {
        PlayerData d = data.computeIfAbsent(p.getUniqueId(), id -> new PlayerData());
        d.name = p.getName();
        return d;
    }

    // ------------------------------------------------------------------
    // Erze zählen
    // ------------------------------------------------------------------

    private boolean isOre(Material m) {
        return m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    private String key(Block b) {
        return b.getWorld().getUID() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    /** Selbst platzierte Erze zählen nicht (verhindert Farmen durch Setzen und Abbauen). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block b = event.getBlockPlaced();
        if (isOre(b.getType())) {
            if (placedOres.size() > 50000) placedOres.clear();
            placedOres.add(key(b));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isOre(block.getType())) return;
        if (placedOres.remove(key(block))) return;

        Player player = event.getPlayer();
        GameMode mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return;

        PlayerData d = getData(player);
        d.count++;
        showProgress(player, d);

        if (d.count == target && !d.rewarded) {
            giveReward(player, d);
        }
        maybeDropBook(block, player);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerData d = getData(player);
        if (d.count >= target && !d.rewarded) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !d.rewarded) giveReward(player, d);
            }, 40L);
        }
    }

    // ------------------------------------------------------------------
    // Fortschrittsanzeige
    // ------------------------------------------------------------------

    private String fmt(int n) {
        return String.format(Locale.GERMANY, "%,d", n);
    }

    private String bar(int count) {
        int size = 20;
        int filled = (int) Math.round(Math.min(1.0, (double) count / target) * size);
        StringBuilder sb = new StringBuilder("§a");
        for (int i = 0; i < size; i++) {
            if (i == filled) sb.append("§7");
            sb.append("█");
        }
        return sb.toString();
    }

    private void showProgress(Player player, PlayerData d) {
        String msg;
        if (d.count >= target) {
            msg = "§6⛏ Goldrausch §8| §a✔ Ziel erreicht §7(" + fmt(d.count) + " Erze)";
        } else {
            msg = "§6⛏ Goldrausch §8| " + bar(d.count) + " §e" + fmt(d.count) + "§7/§e" + fmt(target);
        }
        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(msg));
    }

    // ------------------------------------------------------------------
    // Belohnungen
    // ------------------------------------------------------------------

    /** Gibt die Star Pickaxe über den Befehl des StarTools-Plugins. */
    private boolean giveReward(Player player, PlayerData d) {
        Plugin starTools = Bukkit.getPluginManager().getPlugin("StarTools");
        if (starTools == null || !starTools.isEnabled()) {
            player.sendMessage("§cDas Plugin StarTools fehlt auf dem Server. Sag einem Admin Bescheid!");
            getLogger().warning("StarTools nicht gefunden - Belohnung für " + player.getName() + " steht aus.");
            return false;
        }

        boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                "startools give " + player.getName() + " pickaxe");
        if (!ok) {
            getLogger().warning("Befehl /startools give ist fehlgeschlagen. Ist StarTools aktuell?");
            return false;
        }

        d.rewarded = true;
        Bukkit.broadcastMessage("§6§l⛏ " + player.getName() + " §ehat §6" + fmt(target)
                + " Erze §eabgebaut und die §6★ Star Pickaxe §efreigeschaltet!");
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        return true;
    }

    /** Sehr kleine Chance auf ein verzaubertes Buch. */
    private void maybeDropBook(Block block, Player player) {
        if (bookChance <= 0) return;
        if (random.nextDouble() * 100.0 >= bookChance) return;

        String name = BOOK_ENCHANTS[random.nextInt(BOOK_ENCHANTS.length)];
        Enchantment enchant = Enchantment.getByKey(NamespacedKey.minecraft(name));
        if (enchant == null) return;

        int level = 1 + random.nextInt(enchant.getMaxLevel());

        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        EnchantmentStorageMeta meta = (EnchantmentStorageMeta) book.getItemMeta();
        meta.addStoredEnchant(enchant, level, true);
        book.setItemMeta(meta);

        block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), book);
        player.sendMessage("§d✦ Glück gehabt! §7Beim Abbauen hast du ein §dverzaubertes Buch §7gefunden.");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);
    }

    // ------------------------------------------------------------------
    // GUI
    // ------------------------------------------------------------------

    private ItemStack named(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(Arrays.asList(lore));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }

    private List<Map.Entry<UUID, PlayerData>> ranking() {
        List<Map.Entry<UUID, PlayerData>> list = new ArrayList<>(data.entrySet());
        list.removeIf(e -> e.getValue().count <= 0);
        list.sort((a, b) -> Integer.compare(b.getValue().count, a.getValue().count));
        return list;
    }

    private ItemStack rankItem(int rank, UUID id, PlayerData d) {
        String color = rank == 1 ? "§6" : rank == 2 ? "§f" : rank == 3 ? "§c" : "§e";
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        meta.setDisplayName(color + "§l#" + rank + " §f" + d.name);

        List<String> lore = new ArrayList<>();
        lore.add("§7Erze abgebaut: §e" + fmt(d.count));
        if (d.rewarded) lore.add("§a✔ Star Pickaxe freigeschaltet");
        meta.setLore(lore);
        head.setItemMeta(meta);
        return head;
    }

    private void openGui(Player viewer) {
        GuiHolder holder = new GuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 45, GUI_TITLE);
        holder.inv = inv;

        ItemStack filler = named(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);

        List<Map.Entry<UUID, PlayerData>> top = ranking();
        int[] slots = {4, 12, 14, 19, 20, 21, 22, 23, 24, 25};
        for (int i = 0; i < slots.length; i++) {
            if (i < top.size()) {
                Map.Entry<UUID, PlayerData> e = top.get(i);
                inv.setItem(slots[i], rankItem(i + 1, e.getKey(), e.getValue()));
            } else {
                inv.setItem(slots[i], named(Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                        "§7#" + (i + 1) + " §8- noch frei"));
            }
        }

        // Eigener Fortschritt
        PlayerData own = data.get(viewer.getUniqueId());
        int count = own == null ? 0 : own.count;
        boolean rewarded = own != null && own.rewarded;
        int rank = -1;
        for (int i = 0; i < top.size(); i++) {
            if (top.get(i).getKey().equals(viewer.getUniqueId())) {
                rank = i + 1;
                break;
            }
        }

        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta sm = (SkullMeta) head.getItemMeta();
        sm.setOwningPlayer(viewer);
        sm.setDisplayName("§a§lDein Fortschritt");
        List<String> lore = new ArrayList<>();
        lore.add("§7Rang: §e" + (rank > 0 ? "#" + rank : "-"));
        lore.add("§7Erze: §e" + fmt(count) + "§7/§e" + fmt(target));
        lore.add(bar(count));
        if (rewarded) {
            lore.add("§a✔ Star Pickaxe freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, target - count)) + " §7bis zur §6★ Star Pickaxe");
        }
        sm.setLore(lore);
        head.setItemMeta(sm);
        inv.setItem(40, head);

        inv.setItem(38, named(Material.NETHERITE_PICKAXE, "§6§lBelohnung",
                "§7Bei genau §e" + fmt(target) + " §7Erzen:",
                "§6★ Star Pickaxe §7(3x3 abbauen)",
                " ",
                "§7Außerdem gibt es eine sehr kleine",
                "§7Chance auf §dverzauberte Bücher§7."));

        inv.setItem(42, named(Material.CLOCK, "§eAktualisieren", "§7Klicke, um die Rangliste neu zu laden."));

        viewer.openInventory(inv);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof GuiHolder)) return;
        event.setCancelled(true);
        if (event.getRawSlot() == 42 && event.getWhoClicked() instanceof Player clicker) {
            openGui(clicker);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof GuiHolder) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------
    // Befehl: /goldrausch   und   /goldrausch set <Spieler> <Anzahl>
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("set")) {
            if (!sender.hasPermission("goldrausch.admin")) {
                sender.sendMessage("§cDazu hast du keine Berechtigung.");
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage("§cBenutzung: /goldrausch set <Spieler> <Anzahl>");
                return true;
            }
            Player target0 = Bukkit.getPlayerExact(args[1]);
            if (target0 == null) {
                sender.sendMessage("§cSpieler nicht gefunden: " + args[1]);
                return true;
            }
            int amount;
            try {
                amount = Math.max(0, Integer.parseInt(args[2]));
            } catch (NumberFormatException ex) {
                sender.sendMessage("§cBitte eine Zahl angeben.");
                return true;
            }
            PlayerData d = getData(target0);
            d.count = amount;
            if (amount < target) d.rewarded = false;
            sender.sendMessage("§a" + target0.getName() + " hat jetzt " + fmt(amount) + " Erze.");
            if (d.count >= target && !d.rewarded) giveReward(target0, d);
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("Nur Spieler können die Rangliste öffnen.");
            return true;
        }
        if (!player.hasPermission("goldrausch.use")) {
            player.sendMessage("§cDazu hast du keine Berechtigung.");
            return true;
        }
        openGui(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("goldrausch.admin")) return Collections.emptyList();

        if (args.length == 1) {
            return "set".startsWith(args[0].toLowerCase()) ? List.of("set") : Collections.emptyList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) names.add(p.getName());
            }
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
            return List.of(String.valueOf(target - 1), String.valueOf(target));
        }
        return Collections.emptyList();
    }
}
