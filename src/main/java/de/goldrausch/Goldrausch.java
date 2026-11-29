package de.goldrausch;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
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
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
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

    // Crate-Key beim Erzabbau
    private boolean keyEnabled;
    private String keyCrate;
    private double keyChance;
    private int keyAmount;
    private boolean warnedCrates = false;
    private boolean announceKey;
    private boolean announceLuck;

    // Slayer-Schwert und Meilensteine
    private int slayerTarget;
    private int premiumTarget;
    private boolean warnedQuestPass = false;
    private boolean slayerLightning;

    // Star Rod (wirft Schneebälle)
    private int rodTarget;
    private int rodCooldown;
    private double rodDamage;
    private NamespacedKey rodKey;
    private final Map<UUID, Long> rodLast = new HashMap<>();
    private NamespacedKey slayerKey;

    // Block-Filter (Blacklist für Drops)
    private int filterTarget;
    private NamespacedKey filterKey;
    private NamespacedKey blacklistKey;
    private static final String FILTER_TITLE = "§5§lBlock-Filter";
    private final TreeMap<Integer, Integer> milestones = new TreeMap<>();

    // Luck-Event
    private double luckMultiplier;
    private int luckDuration;
    private boolean autoHourly;
    private long luckUntil = 0;
    private BukkitTask luckEndTask;

    /** Gespeicherte Daten pro Spieler. */
    private static class PlayerData {
        String name = "?";
        int count = 0;
        boolean rewarded = false;
        boolean slayerRewarded = false;
        boolean premiumRewarded = false;
        boolean rodRewarded = false;
        boolean filterRewarded = false;
        int lastMilestone = 0;
    }

    /** Markiert das Filter-GUI. */
    private static class FilterHolder implements InventoryHolder {
        private Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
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
        bookChance = getConfig().getDouble("book-chance-percent", 2.4);

        keyEnabled = getConfig().getBoolean("crate-key.enabled", true);
        keyCrate = getConfig().getString("crate-key.crate", "starter");
        keyChance = getConfig().getDouble("crate-key.chance-percent", 1.5);
        keyAmount = Math.max(1, getConfig().getInt("crate-key.amount", 1));

        slayerKey = new NamespacedKey(this, "slayer_sword");
        slayerTarget = Math.max(1, getConfig().getInt("slayer.target", 50000));
        premiumTarget = Math.max(1, getConfig().getInt("battlepass-premium.target", 15000));
        slayerLightning = getConfig().getBoolean("slayer.lightning", true);

        filterKey = new NamespacedKey(this, "block_filter");
        blacklistKey = new NamespacedKey(this, "blacklist");
        filterTarget = Math.max(1, getConfig().getInt("filter.target", 100000));

        rodKey = new NamespacedKey(this, "star_rod");
        rodTarget = Math.max(1, getConfig().getInt("rod.target", 1000));
        rodCooldown = Math.max(1, getConfig().getInt("rod.cooldown-ticks", 5));
        rodDamage = Math.max(0.0, getConfig().getDouble("rod.snowball-damage", 0.0));

        milestones.clear();
        ConfigurationSection ms = getConfig().getConfigurationSection("milestones");
        if (ms != null) {
            for (String k : ms.getKeys(false)) {
                try {
                    milestones.put(Integer.parseInt(k), Math.max(0, ms.getInt(k)));
                } catch (NumberFormatException ignored) {
                    // ungültigen Eintrag überspringen
                }
            }
        } else {
            milestones.put(1000, 1);
            milestones.put(2500, 1);
            milestones.put(10000, 2);
            milestones.put(25000, 3);
            milestones.put(40000, 5);
        }

        announceKey = getConfig().getBoolean("announce.key", true);
        announceLuck = getConfig().getBoolean("announce.luck", true);

        luckMultiplier = Math.max(1.0, getConfig().getDouble("luck.multiplier", 2.0));
        luckDuration = Math.max(1, getConfig().getInt("luck.duration-minutes", 10));
        autoHourly = getConfig().getBoolean("luck.auto-hourly", true);

        dataFile = new File(getDataFolder(), "data.yml");
        loadData();

        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("goldrausch")).setExecutor(this);

        // Alle 2 Minuten automatisch speichern
        Bukkit.getScheduler().runTaskTimer(this, this::saveDataAsync, 20L * 120, 20L * 120);
        scheduleNextHour(false);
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
                d.slayerRewarded = sec.getBoolean(key + ".slayer", false);
                d.premiumRewarded = sec.getBoolean(key + ".premium", false);
                d.rodRewarded = sec.getBoolean(key + ".rod", false);
                d.filterRewarded = sec.getBoolean(key + ".filter", false);
                d.lastMilestone = sec.getInt(key + ".milestone", 0);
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
            yaml.set(path + ".slayer", e.getValue().slayerRewarded);
            yaml.set(path + ".premium", e.getValue().premiumRewarded);
            yaml.set(path + ".rod", e.getValue().rodRewarded);
            yaml.set(path + ".filter", e.getValue().filterRewarded);
            yaml.set(path + ".milestone", e.getValue().lastMilestone);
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
        checkOvertake(player, d);
        checkMilestones(player, d);
        if (d.count >= rodTarget && !d.rodRewarded) {
            giveRod(player, d);
        }

        if (d.count == target && !d.rewarded) {
            giveReward(player, d);
        }
        if (d.count >= premiumTarget && !d.premiumRewarded) {
            givePremium(player, d);
        }
        if (d.count >= slayerTarget && !d.slayerRewarded) {
            giveSlayer(player, d);
        }
        if (d.count >= filterTarget && !d.filterRewarded) {
            giveFilter(player, d);
        }
        maybeGiveKey(player);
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
        if (d.count >= slayerTarget && !d.slayerRewarded) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !d.slayerRewarded) giveSlayer(player, d);
            }, 60L);
        }
        if (d.count >= rodTarget && !d.rodRewarded) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !d.rodRewarded) giveRod(player, d);
            }, 50L);
        }
        if (d.count >= premiumTarget && !d.premiumRewarded) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !d.premiumRewarded) givePremium(player, d);
            }, 70L);
        }
        if (d.count >= filterTarget && !d.filterRewarded) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (player.isOnline() && !d.filterRewarded) giveFilter(player, d);
            }, 80L);
        }
    }

    // ------------------------------------------------------------------
    // Fortschrittsanzeige
    // ------------------------------------------------------------------

    private String fmt(int n) {
        return String.format(Locale.GERMANY, "%,d", n);
    }

    /** Das nächste Ziel: erst die Star Pickaxe, danach das Slayer-Schwert. */
    private int goalFor(int count) {
        int[] goals = {rodTarget, target, premiumTarget, slayerTarget, filterTarget};
        int best = Integer.MAX_VALUE;
        int max = 0;
        for (int g : goals) {
            max = Math.max(max, g);
            if (g > count && g < best) best = g;
        }
        return best == Integer.MAX_VALUE ? max : best;
    }

    private int lastGoal() {
        return Math.max(Math.max(Math.max(rodTarget, target), Math.max(premiumTarget, slayerTarget)), filterTarget);
    }

    private String bar(int count) {
        int size = 20;
        int filled = (int) Math.round(Math.min(1.0, (double) count / goalFor(count)) * size);
        StringBuilder sb = new StringBuilder("§a");
        for (int i = 0; i < size; i++) {
            if (i == filled) sb.append("§7");
            sb.append("█");
        }
        return sb.toString();
    }

    private void showProgress(Player player, PlayerData d) {
        String msg;
        if (d.count >= lastGoal()) {
            msg = "§6⛏ Goldrausch §8| §a✔ Alle Ziele erreicht §7(" + fmt(d.count) + " Erze)";
        } else {
            int goal = goalFor(d.count);
            String reward = goal == rodTarget ? "§b★" : goal == target ? "§6★" : goal == premiumTarget ? "§e✦" : "§4☠";
            msg = "§6⛏ Goldrausch §8| " + bar(d.count) + " §e" + fmt(d.count) + "§7/§e" + fmt(goal) + " " + reward;
        }
        if (luckActive()) msg += " §8| §d⚡ " + multiplierText() + " Luck";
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

    // ------------------------------------------------------------------
    // Slayer-Schwert
    // ------------------------------------------------------------------

    private ItemStack createSlayer() {
        ItemStack item = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§4§l☠ Slayer-Schwert");
        meta.setLore(List.of(
                "§7Eine Klinge für echte Jäger.",
                " ",
                "§c▸ §fTötet jedes Mob mit einem Schlag",
                "§c▸ §fBlitze bei jedem Kill",
                "§c▸ §fGegen Spieler ganz normaler Schaden",
                "§c▸ §fUnzerstörbar",
                " ",
                "§8Freigeschaltet bei " + fmt(slayerTarget) + " Erzen"));
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        Enchantment sharp = Enchantment.getByKey(NamespacedKey.minecraft("sharpness"));
        if (sharp != null) meta.addEnchant(sharp, 5, true);
        meta.getPersistentDataContainer().set(slayerKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isSlayer(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(slayerKey, PersistentDataType.BYTE);
    }

    /** Schaltet den Battle Pass Premium über den Befehl des QuestPass-Plugins frei. */
    private boolean givePremium(Player player, PlayerData d) {
        Plugin questPass = Bukkit.getPluginManager().getPlugin("QuestPass");
        if (questPass == null || !questPass.isEnabled()) {
            if (!warnedQuestPass) {
                warnedQuestPass = true;
                getLogger().warning("Das Plugin QuestPass fehlt - Battle Pass Premium kann nicht vergeben werden.");
            }
            return false;
        }

        boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                "battlepass premium give " + player.getName());
        if (!ok) {
            getLogger().warning("Befehl /battlepass premium give ist fehlgeschlagen. Ist QuestPass aktuell?");
            return false;
        }

        d.premiumRewarded = true;
        Bukkit.broadcastMessage("§e§l✦ §f" + player.getName() + " §ehat §6" + fmt(premiumTarget)
                + " Erze §eabgebaut und den §6★ Battle Pass Premium §efreigeschaltet!");
        player.sendTitle("§6§l★ PREMIUM ★", "§7Battle Pass Premium freigeschaltet!", 10, 70, 20);
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        return true;
    }

    private void giveSlayer(Player player, PlayerData d) {
        d.slayerRewarded = true;
        Map<Integer, ItemStack> left = player.getInventory().addItem(createSlayer());
        left.values().forEach(i -> player.getWorld().dropItemNaturally(player.getLocation(), i));

        Bukkit.broadcastMessage("§4§l☠ §f" + player.getName() + " §ehat §6" + fmt(slayerTarget)
                + " Erze §eabgebaut und das §4☠ Slayer-Schwert §efreigeschaltet!");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendTitle("§4§l☠ SLAYER ☠", "§f" + player.getName() + " §7hat das Slayer-Schwert freigeschaltet!",
                    10, 70, 20);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1f);
        }
        player.getWorld().strikeLightningEffect(player.getLocation());
    }

    /** Das Slayer-Schwert tötet Mobs mit einem Schlag. Spieler bekommen normalen Schaden. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSlayerHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;
        if (!isSlayer(player.getInventory().getItemInMainHand())) return;

        Entity hit = event.getEntity();
        if (hit instanceof ComplexEntityPart part) hit = part.getParent(); // z. B. Enderdrache

        if (!(hit instanceof LivingEntity)) return;
        if (hit instanceof Player || hit instanceof ArmorStand) return;
        if (hit instanceof Tameable pet && pet.isTamed()) return; // gezähmte Haustiere schonen

        event.setDamage(1_000_000.0);
    }

    /** Blitz-Effekt (ohne Schaden und Feuer) bei jedem Kill mit dem Slayer-Schwert. */
    @EventHandler
    public void onSlayerKill(EntityDeathEvent event) {
        if (!slayerLightning) return;
        Player killer = event.getEntity().getKiller();
        if (killer == null || !isSlayer(killer.getInventory().getItemInMainHand())) return;

        Location loc = event.getEntity().getLocation();
        loc.getWorld().strikeLightningEffect(loc);
    }

    // ------------------------------------------------------------------
    // Motivation: Meilensteine und Überhol-Meldungen
    // ------------------------------------------------------------------

    private void checkMilestones(Player player, PlayerData d) {
        for (Map.Entry<Integer, Integer> m : milestones.entrySet()) {
            int at = m.getKey();
            if (d.count < at || at <= d.lastMilestone) continue;
            d.lastMilestone = at;

            int keysReward = m.getValue();
            String text = "§e" + fmt(at) + " Erze";
            if (keysReward > 0 && giveCrateKeys(player, keysReward)) {
                text += " §7- Belohnung: §d" + keysReward + " Crate-Key(s)";
            }
            player.sendMessage("§6§l⛏ Meilenstein! " + text);
            player.sendTitle("§6§l" + fmt(at) + " Erze!", "§7Weiter so, " + player.getName() + "!", 5, 40, 10);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            if (at >= 10000) {
                Bukkit.broadcastMessage("§6§l⛏ §f" + player.getName() + " §ehat §6" + fmt(at) + " Erze §eabgebaut!");
            }
        }
    }

    /** Meldet, wenn ein Spieler jemand anderen in der Rangliste überholt. */
    private void checkOvertake(Player player, PlayerData d) {
        if (d.count < 50) return;
        for (Map.Entry<UUID, PlayerData> e : data.entrySet()) {
            if (e.getKey().equals(player.getUniqueId())) continue;
            if (e.getValue().count != d.count - 1) continue; // war gleichauf, jetzt davor

            Player other = Bukkit.getPlayer(e.getKey());
            if (other != null) {
                other.sendMessage("§c⚠ §f" + player.getName() + " §7hat dich in der Goldrausch-Rangliste überholt! §8(/goldrausch)");
                other.playSound(other.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
            }
        }
    }

    // ------------------------------------------------------------------
    // Star Rod (wirft Schneebälle)
    // ------------------------------------------------------------------

    private ItemStack createRod() {
        ItemStack item = new ItemStack(Material.FISHING_ROD);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§b§l★ Star Rod");
        meta.setLore(List.of(
                "§7Eine Angel aus Eis und Sternenstaub.",
                " ",
                "§b▸ §fRechtsklick: wirft Schneebälle",
                "§b▸ §fUnzerstörbar",
                " ",
                "§8Freigeschaltet bei " + fmt(rodTarget) + " Erzen"));
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        Enchantment lure = Enchantment.getByKey(NamespacedKey.minecraft("lure"));
        if (lure != null) meta.addEnchant(lure, 3, true);
        meta.getPersistentDataContainer().set(rodKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isRod(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(rodKey, PersistentDataType.BYTE);
    }

    private void giveRod(Player player, PlayerData d) {
        d.rodRewarded = true;
        Map<Integer, ItemStack> left = player.getInventory().addItem(createRod());
        left.values().forEach(i -> player.getWorld().dropItemNaturally(player.getLocation(), i));

        Bukkit.broadcastMessage("§b§l★ §f" + player.getName() + " §ehat §6" + fmt(rodTarget)
                + " Erze §eabgebaut und die §b★ Star Rod §efreigeschaltet!");
        player.sendTitle("§b§l★ STAR ROD ★", "§7Rechtsklick wirft Schneebälle!", 10, 60, 20);
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
    }

    /** Rechtsklick mit der Star Rod wirft einen Schneeball statt die Angel auszuwerfen. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRodUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (!isRod(event.getItem())) return;

        Player player = event.getPlayer();
        // Kisten, Türen usw. bleiben benutzbar (außer beim Sneaken)
        if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
                && event.getClickedBlock().getType().isInteractable() && !player.isSneaking()) {
            return;
        }
        event.setCancelled(true);

        long now = System.currentTimeMillis();
        Long last = rodLast.get(player.getUniqueId());
        if (last != null && now - last < rodCooldown * 50L) return;
        rodLast.put(player.getUniqueId(), now);

        Vector velocity = player.getEyeLocation().getDirection().multiply(1.6);
        Snowball ball = player.launchProjectile(Snowball.class, velocity);
        if (rodDamage > 0) ball.getPersistentDataContainer().set(rodKey, PersistentDataType.BYTE, (byte) 1);
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.6f, 1.1f);
    }

    /** Die Star Rod wirft keinen Angelhaken aus. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRodFish(PlayerFishEvent event) {
        Player p = event.getPlayer();
        if (isRod(p.getInventory().getItemInMainHand()) || isRod(p.getInventory().getItemInOffHand())) {
            event.setCancelled(true);
        }
    }

    /** Optionaler Schaden der Schneebälle (Standard: 0, nur Rückstoß). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSnowballHit(EntityDamageByEntityEvent event) {
        if (rodDamage <= 0) return;
        if (!(event.getDamager() instanceof Snowball ball)) return;
        if (!ball.getPersistentDataContainer().has(rodKey, PersistentDataType.BYTE)) return;
        if (!(event.getEntity() instanceof LivingEntity)) return;
        event.setDamage(rodDamage);
    }

    private boolean giveCrateKeys(Player player, int amount) {
        if (keyCrate == null || keyCrate.isEmpty()) return false;
        Plugin crates = Bukkit.getPluginManager().getPlugin("Crates");
        if (crates == null || !crates.isEnabled()) return false;
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "crate givekey " + player.getName() + " " + keyCrate + " " + amount);
        return true;
    }

    /** Sehr kleine Chance auf ein verzaubertes Buch. */
    private void maybeDropBook(Block block, Player player) {
        if (bookChance <= 0) return;
        if (random.nextDouble() * 100.0 >= bookChance * luckFactor()) return;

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
        if (d.premiumRewarded) lore.add("§6★ Battle Pass Premium freigeschaltet");
        if (d.slayerRewarded) lore.add("§4☠ Slayer-Schwert freigeschaltet");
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
        lore.add("§7Erze: §e" + fmt(count) + "§7/§e" + fmt(goalFor(count)));
        lore.add(bar(count));
        if (own != null && own.rodRewarded) {
            lore.add("§b✔ Star Rod freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, rodTarget - count)) + " §7bis zur §b★ Star Rod");
        }
        if (rewarded) {
            lore.add("§a✔ Star Pickaxe freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, target - count)) + " §7bis zur §6★ Star Pickaxe");
        }
        if (own != null && own.premiumRewarded) {
            lore.add("§6✔ Battle Pass Premium freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, premiumTarget - count)) + " §7bis zum §6★ Battle Pass Premium");
        }
        if (own != null && own.slayerRewarded) {
            lore.add("§4☠ Slayer-Schwert freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, slayerTarget - count)) + " §7bis zum §4☠ Slayer-Schwert");
        }
        if (own != null && own.filterRewarded) {
            lore.add("§5✔ Block-Filter freigeschaltet");
        } else {
            lore.add("§7Noch §e" + fmt(Math.max(0, filterTarget - count)) + " §7bis zum §5Block-Filter");
        }
        Integer nextMs = milestones.higherKey(Math.max(count, own == null ? 0 : own.lastMilestone));
        if (nextMs != null) lore.add("§7Nächster Meilenstein: §e" + fmt(nextMs) + " Erze");
        sm.setLore(lore);
        head.setItemMeta(sm);
        inv.setItem(40, head);

        inv.setItem(38, named(Material.NETHERITE_PICKAXE, "§6§lBelohnungen",
                "§e" + fmt(rodTarget) + " Erze: §b★ Star Rod §7(wirft Schneebälle)",
                "§e" + fmt(target) + " Erze: §6★ Star Pickaxe §7(3x3 abbauen)",
                "§e" + fmt(premiumTarget) + " Erze: §6★ Battle Pass Premium",
                "§e" + fmt(slayerTarget) + " Erze: §4☠ Slayer-Schwert",
                "§7  (tötet jedes Mob mit 1 Schlag, Blitze)",
                "§e" + fmt(filterTarget) + " Erze: §5Block-Filter",
                "§7  (Rechtsklick: Blöcke auswählen, die nicht",
                "§7  aufgesammelt werden)",
                " ",
                "§7Unterwegs: Meilenstein-Keys, Crate-Keys",
                "§7und seltene §dverzauberte Bücher§7."));

        inv.setItem(42, named(Material.CLOCK, "§eAktualisieren", "§7Klicke, um die Rangliste neu zu laden."));

        viewer.openInventory(inv);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof FilterHolder) {
            handleFilterClick(event);
            return;
        }
        if (!(event.getInventory().getHolder() instanceof GuiHolder)) return;
        event.setCancelled(true);
        if (event.getRawSlot() == 42 && event.getWhoClicked() instanceof Player clicker) {
            openGui(clicker);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof GuiHolder
                || event.getInventory().getHolder() instanceof FilterHolder) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------
    // Befehl: /goldrausch   und   /goldrausch set <Spieler> <Anzahl>
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("luck")) {
            if (!sender.hasPermission("goldrausch.admin")) {
                sender.sendMessage("§cDazu hast du keine Berechtigung.");
                return true;
            }
            handleLuck(sender, args);
            return true;
        }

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
            if (amount < slayerTarget) d.slayerRewarded = false;
            if (amount < rodTarget) d.rodRewarded = false;
            if (amount < premiumTarget) d.premiumRewarded = false;
            if (amount < filterTarget) d.filterRewarded = false;
            int ms = 0;
            for (int k : milestones.keySet()) if (k <= amount) ms = k;
            d.lastMilestone = ms; // gesetzte Werte lösen keine Meilenstein-Belohnung aus
            sender.sendMessage("§a" + target0.getName() + " hat jetzt " + fmt(amount) + " Erze.");
            if (d.count >= target && !d.rewarded) giveReward(target0, d);
            if (d.count >= rodTarget && !d.rodRewarded) giveRod(target0, d);
            if (d.count >= premiumTarget && !d.premiumRewarded) givePremium(target0, d);
            if (d.count >= slayerTarget && !d.slayerRewarded) giveSlayer(target0, d);
            if (d.count >= filterTarget && !d.filterRewarded) giveFilter(target0, d);
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("rod")) {
            if (!sender.hasPermission("goldrausch.admin")) {
                sender.sendMessage("§cDazu hast du keine Berechtigung.");
                return true;
            }
            Player t = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player sp ? sp : null);
            if (t == null) {
                sender.sendMessage("§cBenutzung: /goldrausch rod <Spieler>");
                return true;
            }
            Map<Integer, ItemStack> left = t.getInventory().addItem(createRod());
            left.values().forEach(i -> t.getWorld().dropItemNaturally(t.getLocation(), i));
            sender.sendMessage("§aStar Rod an " + t.getName() + " gegeben.");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("filter")) {
            if (!sender.hasPermission("goldrausch.admin")) {
                sender.sendMessage("§cDazu hast du keine Berechtigung.");
                return true;
            }
            Player t = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player sp ? sp : null);
            if (t == null) {
                sender.sendMessage("§cBenutzung: /goldrausch filter <Spieler>");
                return true;
            }
            Map<Integer, ItemStack> left = t.getInventory().addItem(createFilter());
            left.values().forEach(i -> t.getWorld().dropItemNaturally(t.getLocation(), i));
            sender.sendMessage("§aBlock-Filter an " + t.getName() + " gegeben.");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("slayer")) {
            if (!sender.hasPermission("goldrausch.admin")) {
                sender.sendMessage("§cDazu hast du keine Berechtigung.");
                return true;
            }
            Player t = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player sp ? sp : null);
            if (t == null) {
                sender.sendMessage("§cBenutzung: /goldrausch slayer <Spieler>");
                return true;
            }
            Map<Integer, ItemStack> left = t.getInventory().addItem(createSlayer());
            left.values().forEach(i -> t.getWorld().dropItemNaturally(t.getLocation(), i));
            sender.sendMessage("§aSlayer-Schwert an " + t.getName() + " gegeben.");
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

    // ------------------------------------------------------------------
    // Block-Filter: Items, die nicht aufgesammelt werden sollen
    // ------------------------------------------------------------------

    private ItemStack createFilter() {
        ItemStack item = new ItemStack(Material.HOPPER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§5§lBlock-Filter");
        meta.setLore(List.of(
                "§7Bestimme, welche Items du nicht",
                "§7aufsammeln willst.",
                " ",
                "§5▸ §fRechtsklick: Filter öffnen",
                "§5▸ §fGilt beim Abbauen und mit Telekinese",
                " ",
                "§8Freigeschaltet bei " + fmt(filterTarget) + " Erzen"));
        Enchantment unb = Enchantment.getByKey(NamespacedKey.minecraft("unbreaking"));
        if (unb != null) meta.addEnchant(unb, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(filterKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isFilter(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(filterKey, PersistentDataType.BYTE);
    }

    private void giveFilter(Player player, PlayerData d) {
        d.filterRewarded = true;
        Map<Integer, ItemStack> left = player.getInventory().addItem(createFilter());
        left.values().forEach(i -> player.getWorld().dropItemNaturally(player.getLocation(), i));

        Bukkit.broadcastMessage("§5§l✦ §f" + player.getName() + " §ehat §6" + fmt(filterTarget)
                + " Erze §eabgebaut und den §5Block-Filter §efreigeschaltet!");
        player.sendTitle("§5§l✦ BLOCK-FILTER ✦", "§7Rechtsklick: Blöcke auswählen", 10, 70, 20);
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
    }

    /** Liest die Blacklist aus dem Spieler. StarTools liest denselben Schlüssel (goldrausch:blacklist). */
    private List<Material> getBlacklist(Player p) {
        List<Material> out = new ArrayList<>();
        String s = p.getPersistentDataContainer().get(blacklistKey, PersistentDataType.STRING);
        if (s == null || s.isEmpty()) return out;
        for (String part : s.split(",")) {
            Material m = Material.getMaterial(part);
            if (m != null && !out.contains(m)) out.add(m);
        }
        return out;
    }

    private void setBlacklist(Player p, List<Material> list) {
        if (list.isEmpty()) {
            p.getPersistentDataContainer().remove(blacklistKey);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Material m : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(m.name());
        }
        p.getPersistentDataContainer().set(blacklistKey, PersistentDataType.STRING, sb.toString());
    }

    private String niceName(Material m) {
        String n = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFilterUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (!isFilter(event.getItem())) return;
        event.setCancelled(true); // der Trichter soll nicht platziert werden
        openFilter(event.getPlayer());
    }

    private void openFilter(Player player) {
        FilterHolder holder = new FilterHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, FILTER_TITLE);
        holder.inv = inv;
        renderFilter(player, inv);
        player.openInventory(inv);
    }

    private void renderFilter(Player player, Inventory inv) {
        inv.clear();
        List<Material> list = getBlacklist(player);
        for (int i = 0; i < list.size() && i < 45; i++) {
            inv.setItem(i, named(list.get(i), "§c✖ §f" + niceName(list.get(i)), "§7Klicke zum Entfernen"));
        }
        ItemStack pane = named(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 45; i < 54; i++) inv.setItem(i, pane);
        inv.setItem(49, named(Material.BOOK, "§5§lSo geht's",
                "§7Klicke ein Item in §eDEINEM Inventar§7,",
                "§7um es auf die Liste zu setzen.",
                "§7Nochmal klicken oder oben klicken",
                "§7entfernt es wieder.",
                " ",
                "§7Gefilterte Items werden nicht",
                "§7aufgesammelt (sie verschwinden).",
                " ",
                "§7Auf der Liste: §e" + list.size() + "§7/§e45"));
        inv.setItem(53, named(Material.BARRIER, "§cAlles löschen", "§7Leert die ganze Liste."));
    }

    private void handleFilterClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        List<Material> list = getBlacklist(player);
        int raw = event.getRawSlot();
        if (raw < 0) return;

        if (raw < 54) {
            if (raw == 53) {
                list.clear();
            } else if (raw < 45 && raw < list.size()) {
                list.remove(raw);
            } else {
                return;
            }
        } else {
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || clicked.getType().isAir() || isFilter(clicked)) return;
            Material m = clicked.getType();
            if (!list.remove(m)) {
                if (list.size() >= 45) {
                    player.sendMessage("§cDie Liste ist voll (maximal 45).");
                    return;
                }
                list.add(m);
            }
        }
        setBlacklist(player, list);
        renderFilter(player, event.getInventory());
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    /** Ohne Telekinese: gefilterte Items verschwinden beim normalen Abbauen. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDrops(BlockDropItemEvent event) {
        List<Material> blacklist = getBlacklist(event.getPlayer());
        if (blacklist.isEmpty()) return;
        event.getItems().removeIf(i -> blacklist.contains(i.getItemStack().getType()));
    }

    // ------------------------------------------------------------------
    // Crate-Key beim Erzabbau
    // ------------------------------------------------------------------

    private void maybeGiveKey(Player player) {
        if (!keyEnabled || keyChance <= 0 || keyCrate == null || keyCrate.isEmpty()) return;
        if (random.nextDouble() * 100.0 >= keyChance * luckFactor()) return;

        Plugin crates = Bukkit.getPluginManager().getPlugin("Crates");
        if (crates == null || !crates.isEnabled()) {
            if (!warnedCrates) {
                warnedCrates = true;
                getLogger().warning("Das Plugin Crates fehlt - Crate-Keys koennen nicht vergeben werden.");
            }
            return;
        }

        Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                "crate givekey " + player.getName() + " " + keyCrate + " " + keyAmount);

        if (announceKey) announceKeyFound(player);
    }

    /** Meldung im Chat und als Titel auf dem Bildschirm für alle Spieler. */
    private void announceKeyFound(Player finder) {
        Bukkit.broadcastMessage("§d§l✦ §f" + finder.getName() + " §7hat beim Erzabbau einen §dCrate-Key §7("
                + "§e" + keyCrate + "§7) gefunden!");

        for (Player p : Bukkit.getOnlinePlayers()) {
            String subtitle = p.equals(finder)
                    ? "§fDu hast einen Key für §e" + keyCrate + " §fgefunden!"
                    : "§f" + finder.getName() + " §7hat einen Key für §e" + keyCrate + " §7gefunden!";
            p.sendTitle("§d§l✦ CRATE-KEY ✦", subtitle, 10, 60, 20);
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
        }
    }

    // ------------------------------------------------------------------
    // Luck-Event (erhöht Key- und Buch-Chance)
    // ------------------------------------------------------------------

    private boolean luckActive() {
        return System.currentTimeMillis() < luckUntil;
    }

    private double luckFactor() {
        return luckActive() ? luckMultiplier : 1.0;
    }

    private String multiplierText() {
        if (luckMultiplier == Math.floor(luckMultiplier)) return (int) luckMultiplier + "x";
        return String.format(Locale.GERMANY, "%.1fx", luckMultiplier);
    }

    private void startLuck(int minutes) {
        luckUntil = System.currentTimeMillis() + minutes * 60_000L;
        if (luckEndTask != null) luckEndTask.cancel();
        luckEndTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            luckUntil = 0;
            luckEndTask = null;
            Bukkit.broadcastMessage("§6§l⚡ " + multiplierText() + " Luck §eist vorbei. §7Bis zum nächsten Mal!");
        }, minutes * 60L * 20L);

        Bukkit.broadcastMessage("§6§l⚡ " + multiplierText() + " LUCK §eist aktiv für §6" + minutes
                + " Minute(n)§e! §7Erhöhte Chance auf Crate-Keys und verzauberte Bücher beim Erzabbau.");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            if (announceLuck) {
                p.sendTitle("§6§l⚡ " + multiplierText() + " LUCK ⚡",
                        "§eAktiv für §6" + minutes + " Minute(n)§e!", 10, 70, 20);
            }
        }
    }

    private void stopLuck() {
        luckUntil = 0;
        if (luckEndTask != null) {
            luckEndTask.cancel();
            luckEndTask = null;
        }
        Bukkit.broadcastMessage("§6§l⚡ " + multiplierText() + " Luck §ewurde beendet.");
    }

    /** Plant den Start des Luck-Events zur nächsten vollen Stunde (Serverzeit). */
    private void scheduleNextHour(boolean afterFire) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime base = afterFire ? now.plusMinutes(1) : now;
        LocalDateTime next = base.truncatedTo(ChronoUnit.HOURS).plusHours(1);
        long ticks = Math.max(20L, Duration.between(now, next).toMillis() / 50L);

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (autoHourly) startLuck(luckDuration);
            scheduleNextHour(true);
        }, ticks);
    }

    private void handleLuck(CommandSender sender, String[] args) {
        String action = args.length >= 2 ? args[1].toLowerCase() : "status";

        if (action.equals("start")) {
            int minutes = luckDuration;
            if (args.length >= 3) {
                try {
                    minutes = Integer.parseInt(args[2]);
                } catch (NumberFormatException ex) {
                    sender.sendMessage("§cBitte eine Zahl (Minuten) angeben.");
                    return;
                }
                if (minutes < 1 || minutes > 1440) {
                    sender.sendMessage("§cDie Dauer muss zwischen 1 und 1440 Minuten liegen.");
                    return;
                }
            }
            startLuck(minutes);
            sender.sendMessage("§a" + multiplierText() + " Luck gestartet für " + minutes + " Minute(n).");

        } else if (action.equals("stop")) {
            if (!luckActive()) {
                sender.sendMessage("§cLuck ist gerade nicht aktiv.");
                return;
            }
            stopLuck();

        } else if (action.equals("auto")) {
            if (args.length < 3 || !(args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("off"))) {
                sender.sendMessage("§cBenutzung: /goldrausch luck auto <on|off>");
                return;
            }
            autoHourly = args[2].equalsIgnoreCase("on");
            getConfig().set("luck.auto-hourly", autoHourly);
            saveConfig();
            sender.sendMessage("§aAutomatisches Luck zur vollen Stunde: " + (autoHourly ? "§2an" : "§caus"));

        } else {
            String state;
            if (luckActive()) {
                long secs = (luckUntil - System.currentTimeMillis()) / 1000;
                state = "§aAKTIV §7(noch " + (secs / 60) + " Min " + (secs % 60) + " Sek)";
            } else {
                state = "§cAus";
            }
            sender.sendMessage("§6Luck-Status: " + state);
            sender.sendMessage("§7Automatisch zur vollen Stunde: " + (autoHourly ? "§aan" : "§caus")
                    + " §7(" + luckDuration + " Min.)");
            sender.sendMessage("§7Aktuelle Chancen: Crate-Key §e"
                    + String.format(Locale.GERMANY, "%.2f", keyChance * luckFactor()) + " %§7, Buch §e"
                    + String.format(Locale.GERMANY, "%.2f", bookChance * luckFactor()) + " %");
            sender.sendMessage("§8/goldrausch luck <start [Minuten]|stop|auto on/off|status>");
        }
    }

    private List<String> filter(List<String> options, String start) {
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase().startsWith(start.toLowerCase())) out.add(o);
        }
        return out;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("goldrausch.admin")) return Collections.emptyList();
        String first = args.length > 0 ? args[0].toLowerCase() : "";

        if (args.length == 1) {
            return filter(List.of("set", "luck", "slayer", "rod", "filter"), args[0]);
        }
        if (first.equals("luck")) {
            if (args.length == 2) return filter(List.of("start", "stop", "auto", "status"), args[1]);
            if (args.length == 3 && args[1].equalsIgnoreCase("auto")) return filter(List.of("on", "off"), args[2]);
            if (args.length == 3 && args[1].equalsIgnoreCase("start")) {
                return filter(List.of("5", "10", "30", "60"), args[2]);
            }
            return Collections.emptyList();
        }
        if (first.equals("set") || first.equals("slayer") || first.equals("rod") || first.equals("filter")) {
            if (args.length == 2) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
                return filter(names, args[1]);
            }
            if (args.length == 3 && first.equals("set")) {
                return List.of(String.valueOf(target - 1), String.valueOf(premiumTarget - 1), String.valueOf(slayerTarget - 1));
            }
        }
        return Collections.emptyList();
    }
}
