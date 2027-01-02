package cn.pymc.pvp;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Vindicator;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * PythonMC PVP 系统：PVP 菜单、匹配对战（1v1 / 3v3 / 5v5 / 10v10 / 人机）、个人 PVP 开关、统计与套装。
 */
public class PythonMCPvP extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {
    private static final String PREFIX = ChatColor.RED + "[PVP] " + ChatColor.RESET;
    private static final String TITLE_MAIN = ChatColor.DARK_RED + "\u2726 " + ChatColor.RED + "" + ChatColor.BOLD + "PythonMC PVP \u7ADE\u6280\u5385" + ChatColor.DARK_RED + " \u2726";

    private final Map<UUID, PlayerStats> stats = new HashMap<UUID, PlayerStats>();
    private final Set<UUID> optOut = new HashSet<UUID>();
    private final Map<UUID, Long> kitCooldown = new HashMap<UUID, Long>();
    private final Map<Mode, LinkedHashSet<UUID>> queues = new LinkedHashMap<Mode, LinkedHashSet<UUID>>();
    private final Map<UUID, Match> playerMatch = new HashMap<UUID, Match>();
    private final Map<UUID, Match> botEntities = new HashMap<UUID, Match>();
    private final Map<Integer, Match> matches = new HashMap<Integer, Match>();
    private File dataFile;
    private BukkitTask saveTask;
    private int nextMatchId = 1;

    private boolean arenaReady = false;
    private String arenaWorld = "world";
    private int arenaX, arenaY, arenaZ, arenaRadius = 50;
    private int arenaFloorY;
    private int redX, redY, redZ, blueX, blueY, blueZ;
    private int stairX, stairZ;
    private final Map<Mode, ArenaSpec> modeArenas = new LinkedHashMap<Mode, ArenaSpec>();

    private static class ArenaSpec {
        Mode mode;
        int x, z;
        int floorY, walkY, radius;
        int redX, redY, redZ, blueX, blueY, blueZ;
    }

    private enum Mode {
        DUEL_1V1(1, "DUEL_1V1", "1v1", Material.IRON_SWORD, "\u5355\u6311\u5bf9\u51b3"),
        TEAM_3V3(3, "TEAM_3V3", "3v3", Material.DIAMOND_SWORD, "\u4e09\u4eba\u5c0f\u961f"),
        TEAM_5V5(5, "TEAM_5V5", "5v5", Material.GOLDEN_SWORD, "\u4e94\u4eba\u56e2\u6218"),
        TEAM_10V10(10, "TEAM_10V10", "10v10", Material.NETHERITE_SWORD, "\u5341\u4eba\u5927\u6218"),
        BOT(1, "BOT", "\u4eba\u673a\u5bf9\u6218", Material.ZOMBIE_HEAD, "\u6311\u6218 AI \u673a\u5668\u4eba");
        final int teamSize;
        final String key;
        final String label;
        final Material icon;
        final String desc;
        Mode(int teamSize, String key, String label, Material icon, String desc) {
            this.teamSize = teamSize;
            this.key = key;
            this.label = label;
            this.icon = icon;
            this.desc = desc;
        }
    }

    private static class PlayerStats {
        String name = "\u73a9\u5bb6";
        int kills;
        int deaths;
        int streak;
        int best;
        int wins;
        int losses;
    }

    private static class Snapshot {
        Location loc;
        GameMode mode;
        ItemStack[] contents;
        double health;
        int food;
        float exp;
        int level;
    }

    private class Match {
        int id;
        Mode mode;
        ArenaSpec arena;
        List<UUID> red = new ArrayList<UUID>();
        List<UUID> blue = new ArrayList<UUID>();
        Set<UUID> alive = new HashSet<UUID>();
        Map<UUID, Snapshot> snapshots = new HashMap<UUID, Snapshot>();
        Map<UUID, Integer> team = new HashMap<UUID, Integer>();
        List<UUID> bots = new ArrayList<UUID>();
        boolean botMatch;
        boolean ended;
        long startedAt;
        BukkitTask task;
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "stats.yml");
        for (Mode m : Mode.values()) {
            queues.put(m, new LinkedHashSet<UUID>());
        }
        loadStats();
        loadArena();
        if (getCommand("pvp") != null) {
            getCommand("pvp").setExecutor(this);
            getCommand("pvp").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        saveTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                saveStats();
            }
        }, 6000L, 6000L);
        getLogger().info("PVP \u7ade\u6280\u7cfb\u7edf\u5df2\u52a0\u8f7d\uff1a/pvp");
    }

    @Override
    public void onDisable() {
        if (saveTask != null) {
            saveTask.cancel();
        }
        for (Match m : new ArrayList<Match>(matches.values())) {
            endMatch(m, 0, "\u670d\u52a1\u5668\u5173\u95ed\uff0c\u5bf9\u6218\u7ed3\u675f", false);
        }
        saveStats();
    }

    private void loadArena() {
        arenaReady = false;
        modeArenas.clear();
        try {
            if (Bukkit.getPluginManager().getPlugin("PythonMCTown") == null) {
                return;
            }
            File f = new File(Bukkit.getPluginManager().getPlugin("PythonMCTown").getDataFolder(), "town.yml");
            if (!f.isFile()) {
                return;
            }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            if (!y.getBoolean("built", false)) {
                return;
            }
            arenaWorld = y.getString("world-name", "world");
            World w = Bukkit.getWorld(arenaWorld);
            if (w == null) {
                return;
            }
            arenaX = y.getInt("arena.x");
            arenaZ = y.getInt("arena.z");
            arenaRadius = y.getInt("arena.radius", 50);
            arenaY = y.getInt("arena.walk-y", y.getInt("arena.floor-y", 0) + 1);
            arenaFloorY = y.getInt("arena.floor-y", arenaY - 1);
            redX = y.getInt("red.x");
            redY = y.getInt("red.y", arenaY);
            redZ = y.getInt("red.z");
            blueX = y.getInt("blue.x");
            blueY = y.getInt("blue.y", arenaY);
            blueZ = y.getInt("blue.z");
            stairX = y.getInt("stair.x");
            stairZ = y.getInt("stair.z");
            for (Mode mode : Mode.values()) {
                ArenaSpec spec = new ArenaSpec();
                spec.mode = mode;
                String p = "arena.mode." + mode.key + ".";
                if (y.isConfigurationSection("arena.mode") && y.contains(p + "x")) {
                    spec.x = y.getInt(p + "x");
                    spec.z = y.getInt(p + "z");
                    spec.floorY = y.getInt(p + "floor-y", arenaFloorY);
                    spec.walkY = y.getInt(p + "walk-y", spec.floorY + 1);
                    spec.radius = y.getInt(p + "radius", arenaRadius);
                    spec.redX = y.getInt(p + "red.x");
                    spec.redY = y.getInt(p + "red.y", spec.walkY);
                    spec.redZ = y.getInt(p + "red.z", spec.z);
                    spec.blueX = y.getInt(p + "blue.x");
                    spec.blueY = y.getInt(p + "blue.y", spec.walkY);
                    spec.blueZ = y.getInt(p + "blue.z", spec.z);
                } else {
                    spec.x = arenaX;
                    spec.z = arenaZ;
                    spec.floorY = arenaFloorY;
                    spec.walkY = arenaY;
                    spec.radius = arenaRadius;
                    spec.redX = redX;
                    spec.redY = redY;
                    spec.redZ = redZ;
                    spec.blueX = blueX;
                    spec.blueY = blueY;
                    spec.blueZ = blueZ;
                }
                modeArenas.put(mode, spec);
            }
            arenaReady = true;
        } catch (Throwable ignored) {
            arenaReady = false;
        }
    }

    private ArenaSpec arenaFor(Mode mode) {
        ArenaSpec spec = modeArenas.get(mode);
        if (spec != null) {
            return spec;
        }
        ArenaSpec fallback = new ArenaSpec();
        fallback.mode = mode;
        fallback.x = arenaX;
        fallback.z = arenaZ;
        fallback.floorY = arenaFloorY;
        fallback.walkY = arenaY;
        fallback.radius = arenaRadius;
        fallback.redX = redX;
        fallback.redY = redY;
        fallback.redZ = redZ;
        fallback.blueX = blueX;
        fallback.blueY = blueY;
        fallback.blueZ = blueZ;
        return fallback;
    }

    private PlayerStats getStats(UUID id, String fallbackName) {
        PlayerStats s = stats.get(id);
        if (s == null) {
            s = new PlayerStats();
            s.name = fallbackName == null ? "\u73a9\u5bb6" : fallbackName;
            stats.put(id, s);
        } else if (fallbackName != null && fallbackName.length() > 0) {
            s.name = fallbackName;
        }
        return s;
    }

    private void loadStats() {
        stats.clear();
        optOut.clear();
        if (dataFile == null || !dataFile.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players != null) {
            for (String key : players.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    PlayerStats s = new PlayerStats();
                    s.name = players.getString(key + ".name", "\u73a9\u5bb6");
                    s.kills = players.getInt(key + ".kills", 0);
                    s.deaths = players.getInt(key + ".deaths", 0);
                    s.streak = players.getInt(key + ".streak", 0);
                    s.best = players.getInt(key + ".best", 0);
                    s.wins = players.getInt(key + ".wins", 0);
                    s.losses = players.getInt(key + ".losses", 0);
                    stats.put(id, s);
                } catch (Exception ignored) {
                }
            }
        }
        for (String key : yaml.getStringList("opt-out")) {
            try {
                optOut.add(UUID.fromString(key));
            } catch (Exception ignored) {
            }
        }
    }

    private void saveStats() {
        if (dataFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<UUID, PlayerStats> e : stats.entrySet()) {
                String base = "players." + e.getKey().toString() + ".";
                PlayerStats s = e.getValue();
                yaml.set(base + "name", s.name);
                yaml.set(base + "kills", s.kills);
                yaml.set(base + "deaths", s.deaths);
                yaml.set(base + "streak", s.streak);
                yaml.set(base + "best", s.best);
                yaml.set(base + "wins", s.wins);
                yaml.set(base + "losses", s.losses);
            }
            List<String> off = new ArrayList<String>();
            for (UUID id : optOut) {
                off.add(id.toString());
            }
            yaml.set("opt-out", off);
            yaml.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("\u4fdd\u5b58 PVP \u6570\u636e\u5931\u8d25\uff1a" + ex.getMessage());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerStats s = stats.get(p.getUniqueId());
        if (s != null) {
            s.name = p.getName();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        for (Mode m : queues.keySet()) {
            queues.get(m).remove(id);
        }
        Match match = playerMatch.remove(id);
        if (match != null && !match.ended) {
            match.alive.remove(id);
            Snapshot snap = match.snapshots.remove(id);
            if (snap != null) {
                restoreSnapshot(p, snap);
            }
            if (match.botMatch) {
                endMatch(match, 2, "\u73a9\u5bb6\u79bb\u7ebf\uff0cAI \u83b7\u80dc", true);
            } else {
                int redAlive = countAlive(match, 0);
                int blueAlive = countAlive(match, 1);
                if (redAlive == 0 || blueAlive == 0) {
                    int winner = redAlive > 0 ? 0 : (blueAlive > 0 ? 1 : 2);
                    endMatch(match, winner, "\u5bf9\u624b\u79bb\u7ebf", true);
                }
            }
        }
    }

    private int countAlive(Match m, int team) {
        int c = 0;
        for (UUID id : m.alive) {
            Integer t = m.team.get(id);
            if (t != null && t.intValue() == team) {
                c++;
            }
        }
        return c;
    }

    private boolean isOpponent(Match m, UUID a, UUID b) {
        Integer ta = m.team.get(a);
        Integer tb = m.team.get(b);
        return ta != null && tb != null && !ta.equals(tb);
    }

    private void saveSnapshot(Player p, Match m) {
        if (m.snapshots.containsKey(p.getUniqueId())) {
            return;
        }
        Snapshot s = new Snapshot();
        s.loc = p.getLocation().clone();
        s.mode = p.getGameMode();
        s.contents = p.getInventory().getContents().clone();
        s.health = p.getHealth();
        s.food = p.getFoodLevel();
        s.exp = p.getExp();
        s.level = p.getLevel();
        m.snapshots.put(p.getUniqueId(), s);
    }

    private void restoreSnapshot(Player p, Snapshot s) {
        if (p == null || s == null) {
            return;
        }
        try {
            p.setFireTicks(0);
            p.setFallDistance(0);
            for (org.bukkit.potion.PotionEffect pe : new ArrayList<org.bukkit.potion.PotionEffect>(p.getActivePotionEffects())) {
                p.removePotionEffect(pe.getType());
            }
            p.getInventory().setContents(s.contents);
            p.setGameMode(s.mode);
            if (s.loc != null) {
                p.teleport(s.loc);
            }
            p.setFoodLevel(s.food);
            p.setExp(s.exp);
            p.setLevel(s.level);
            try {
                p.setHealth(Math.max(1.0D, Math.min(p.getMaxHealth(), s.health)));
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private void loadKit(Player p, Mode mode) {
        p.getInventory().clear();
        p.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
        p.getInventory().setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
        p.getInventory().setLeggings(new ItemStack(Material.IRON_LEGGINGS));
        p.getInventory().setBoots(new ItemStack(Material.IRON_BOOTS));
        Material sword = mode == Mode.TEAM_10V10 ? Material.STONE_SWORD : Material.IRON_SWORD;
        p.getInventory().setItem(0, new ItemStack(sword));
        p.getInventory().setItem(1, new ItemStack(Material.BOW));
        p.getInventory().setItem(8, new ItemStack(Material.ARROW, 16));
        p.getInventory().setItem(2, new ItemStack(Material.GOLDEN_APPLE, 2));
        p.setGameMode(GameMode.SURVIVAL);
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        try {
            p.setHealth(p.getMaxHealth());
        } catch (Throwable ignored) {
        }
    }

    private Location teamSpawn(Match match, boolean red, int index, int teamSize) {
        World w = Bukkit.getWorld(arenaWorld);
        if (w == null) {
            return null;
        }
        ArenaSpec a = match != null && match.arena != null ? match.arena : arenaFor(match == null ? Mode.DUEL_1V1 : match.mode);
        int cols = Math.min(5, Math.max(1, teamSize));
        int col = index % cols;
        int row = index / cols;
        double dx = (col - (cols - 1) / 2.0D) * 1.8D;
        double dz;
        if (teamSize <= 5) {
            dz = 0.0D;
        } else {
            dz = row == 0 ? -2.0D : 2.0D;
        }
        double bx = red ? a.redX : a.blueX;
        double by = red ? a.redY : a.blueY;
        double bz = red ? a.redZ : a.blueZ;
        Location loc = new Location(w, bx + dx + 0.5D, by, bz + dz + 0.5D, red ? -90.0F : 90.0F, 0.0F);
        return loc;
    }

    private String modeNeeded(Mode m) {
        if (m == Mode.BOT) {
            return "1";
        }
        return String.valueOf(m.teamSize * 2);
    }

    private void startQueuedMatch(Mode mode, List<UUID> players) {
        if (players.size() < mode.teamSize * 2) {
            return;
        }
        startMatch(mode, players, false);
    }

    private void startBotMatch(Player p) {
        if (playerMatch.containsKey(p.getUniqueId())) {
            p.sendMessage(PREFIX + ChatColor.RED + "\u4f60\u5df2\u7ecf\u5728\u5bf9\u6218\u4e2d\u4e86\u3002");
            return;
        }
        loadArena();
        if (!arenaReady) {
            p.sendMessage(PREFIX + ChatColor.RED + "PVP \u573a\u5730\u5c1a\u672a\u5c31\u7eea\uff0c\u8bf7\u786e\u8ba4 PythonMCTown \u57ce\u9547\u63d2\u4ef6\u5df2\u751f\u6210\u3002");
            return;
        }
        List<UUID> list = new ArrayList<UUID>();
        list.add(p.getUniqueId());
        startMatch(Mode.BOT, list, true);
    }

    private void startMatch(Mode mode, List<UUID> players, boolean botMatch) {
        loadArena();
        if (!arenaReady) {
            for (UUID id : players) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.sendMessage(PREFIX + ChatColor.RED + "PVP \u573a\u5730\u5c1a\u672a\u5c31\u7eea\uff0c\u65e0\u6cd5\u5f00\u59cb\u5bf9\u6218\uff0c\u8bf7\u786e\u8ba4\u57ce\u9547\u63d2\u4ef6\u5df2\u751f\u6210\u3002");
                }
            }
            return;
        }
        Match m = new Match();
        m.id = nextMatchId++;
        m.mode = mode;
        m.arena = arenaFor(mode);
        m.botMatch = botMatch;
        m.startedAt = System.currentTimeMillis();
        World w = Bukkit.getWorld(arenaWorld);
        if (w == null) {
            return;
        }
        if (botMatch) {
            Player p = Bukkit.getPlayer(players.get(0));
            if (p == null) {
                return;
            }
            m.red.add(p.getUniqueId());
            m.team.put(p.getUniqueId(), Integer.valueOf(0));
            m.alive.add(p.getUniqueId());
            saveSnapshot(p, m);
            playerMatch.put(p.getUniqueId(), m);
            matches.put(Integer.valueOf(m.id), m);
            loadKit(p, mode);
            Location sp = teamSpawn(m, true, 0, 1);
            if (sp != null) {
                p.teleport(sp);
            }
            spawnBot(m, p);
            p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "\u4eba\u673a\u5bf9\u6218", ChatColor.YELLOW + "\u51fb\u8d25 AI \u673a\u5668\u4eba\u5373\u53ef\u83b7\u80dc\uff01", 10, 60, 10);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0F, 1.2F);
            startMatchTask(m);
            return;
        }
        int n = mode.teamSize;
        if (players.size() < n * 2) {
            return;
        }
        for (int i = 0; i < n * 2; i++) {
            UUID id = players.get(i);
            Match existing = playerMatch.get(id);
            if (existing != null) {
                continue;
            }
            boolean red = i < n;
            int idx = red ? i : i - n;
            m.red.add(id);
            if (!red) {
                m.blue.add(id);
            }
            m.team.put(id, Integer.valueOf(red ? 0 : 1));
            m.alive.add(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            saveSnapshot(p, m);
            playerMatch.put(id, m);
            loadKit(p, mode);
            Location sp = teamSpawn(m, red, idx, n);
            if (sp != null) {
                p.teleport(sp);
            }
            p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + mode.label + " \u5bf9\u51b3", (red ? ChatColor.RED + "\u7ea2\u961f" : ChatColor.BLUE + "\u84dd\u961f") + ChatColor.GRAY + " \u2014 \u51fb\u8d25\u5bf9\u624b\uff01", 10, 60, 10);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8F, 1.2F);
        }
        if (m.alive.isEmpty()) {
            return;
        }
        matches.put(Integer.valueOf(m.id), m);
        startMatchTask(m);
    }

    private void spawnBot(Match m, Player target) {
        World w = Bukkit.getWorld(arenaWorld);
        Location loc = teamSpawn(m, false, 0, 1);
        if (w == null || loc == null) {
            return;
        }
        Vindicator bot = w.spawn(loc, Vindicator.class);
        bot.setCustomName(ChatColor.RED + "" + ChatColor.BOLD + "AI \u673a\u5668\u4eba");
        bot.setCustomNameVisible(true);
        bot.setRemoveWhenFarAway(false);
        bot.setPersistent(true);
        try {
            if (bot.getAttribute(Attribute.GENERIC_MAX_HEALTH) != null) {
                bot.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(40.0D);
            }
            if (bot.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED) != null) {
                bot.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED).setBaseValue(0.30D);
            }
            if (bot.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE) != null) {
                bot.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE).setBaseValue(5.0D);
            }
        } catch (Throwable ignored) {
        }
        bot.setHealth(40.0D);
        if (bot.getEquipment() != null) {
            bot.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
            bot.getEquipment().setHelmet(new ItemStack(Material.IRON_HELMET));
            bot.getEquipment().setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
            bot.getEquipment().setLeggings(new ItemStack(Material.IRON_LEGGINGS));
            bot.getEquipment().setBoots(new ItemStack(Material.IRON_BOOTS));
            bot.getEquipment().setItemInMainHandDropChance(0.0F);
            bot.getEquipment().setHelmetDropChance(0.0F);
            bot.getEquipment().setChestplateDropChance(0.0F);
            bot.getEquipment().setLeggingsDropChance(0.0F);
            bot.getEquipment().setBootsDropChance(0.0F);
        }
        bot.setTarget(target);
        m.bots.add(bot.getUniqueId());
        botEntities.put(bot.getUniqueId(), m);
    }

    private void startMatchTask(final Match m) {
        m.task = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                if (m.ended) {
                    return;
                }
                long elapsed = System.currentTimeMillis() - m.startedAt;
                if (elapsed >= 300000L) {
                    if (m.botMatch) {
                        endMatch(m, 2, "\u65f6\u95f4\u5230\uff0c\u672a\u80fd\u51fb\u8d25 AI", true);
                    } else {
                        int r = countAlive(m, 0);
                        int b = countAlive(m, 1);
                        int winner = r > b ? 0 : (b > r ? 1 : 2);
                        endMatch(m, winner, "\u65f6\u95f4\u5230\uff0c\u5bf9\u6218\u7ed3\u675f", true);
                    }
                    return;
                }
                for (UUID botId : new ArrayList<UUID>(m.bots)) {
                    Entity e = Bukkit.getEntity(botId);
                    if (e instanceof Vindicator) {
                        Vindicator bot = (Vindicator) e;
                        if (bot.isDead() || !bot.isValid()) {
                            continue;
                        }
                        Player target = null;
                        for (UUID pid : m.alive) {
                            Player p = Bukkit.getPlayer(pid);
                            if (p != null && p.isOnline() && p.getWorld().equals(bot.getWorld())) {
                                target = p;
                                break;
                            }
                        }
                        if (target != null && (bot.getTarget() == null || !bot.getTarget().isValid())) {
                            bot.setTarget(target);
                        }
                    }
                }
                for (UUID pid : new ArrayList<UUID>(m.alive)) {
                    Player p = Bukkit.getPlayer(pid);
                    if (p == null || !p.isOnline()) {
                        m.alive.remove(pid);
                    } else if (p.getGameMode() == GameMode.SPECTATOR) {
                        continue;
                    } else if (m.arena != null && p.getWorld().getName().equals(arenaWorld)) {
                        double dx = p.getLocation().getX() - (m.arena.x + 0.5D);
                        double dz = p.getLocation().getZ() - (m.arena.z + 0.5D);
                        boolean out = dx * dx + dz * dz > (m.arena.radius + 10) * (m.arena.radius + 10);
                        boolean below = p.getLocation().getY() < m.arena.floorY - 4;
                        if (out || below) {
                            m.alive.remove(pid);
                            p.setFallDistance(0);
                            p.setGameMode(GameMode.SPECTATOR);
                            p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "\u5760\u843d\u51fa\u573a", ChatColor.GRAY + "\u4f60\u6389\u51fa\u4e86\u64c2\u53f0\uff0c\u8fdb\u5165\u89c2\u6218", 5, 40, 10);
                            p.sendMessage(PREFIX + ChatColor.YELLOW + "\u4f60\u5760\u843d\u51fa\u64c2\u53f0\uff0c\u5df2\u8fdb\u5165\u89c2\u6218\uff0c\u5bf9\u6218\u7ed3\u675f\u540e\u81ea\u52a8\u6062\u590d\u3002");
                        }
                    }
                }
                if (m.botMatch && countAlive(m, 0) == 0) {
                    endMatch(m, 2, "AI \u673a\u5668\u4eba\u83b7\u80dc", true);
                } else if (!m.botMatch) {
                    if (countAlive(m, 0) == 0 && countAlive(m, 1) == 0) {
                        endMatch(m, 2, "\u53cc\u65b9\u5168\u5458\u9635\u4ea1", true);
                    } else if (countAlive(m, 0) == 0) {
                        endMatch(m, 1, "\u84dd\u961f\u83b7\u80dc", true);
                    } else if (countAlive(m, 1) == 0) {
                        endMatch(m, 0, "\u7ea2\u961f\u83b7\u80dc", true);
                    }
                }
            }
        }, 20L, 20L);
    }

    private void endMatch(Match m, int winnerTeam, String reason, boolean announce) {
        if (m == null || m.ended) {
            return;
        }
        m.ended = true;
        if (m.task != null) {
            try {
                m.task.cancel();
            } catch (Throwable ignored) {
            }
        }
        matches.remove(Integer.valueOf(m.id));
        for (UUID botId : m.bots) {
            Entity e = Bukkit.getEntity(botId);
            if (e != null) {
                e.remove();
            }
            botEntities.remove(botId);
        }
        for (UUID id : new ArrayList<UUID>(m.team.keySet())) {
            boolean isRed = m.team.get(id) != null && m.team.get(id).intValue() == 0;
            boolean won = (winnerTeam == 0 && isRed) || (winnerTeam == 1 && !isRed);
            boolean draw = winnerTeam == 2;
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                playerMatch.remove(id);
                PlayerStats st = getStats(id, p.getName());
                if (won) {
                    st.wins++;
                    rewardCoins(id, m.botMatch ? 150.0D : 100.0D);
                } else if (!draw) {
                    st.losses++;
                }
                final Player fp = p;
                final Snapshot snap = m.snapshots.get(id);
                final boolean fwon = won;
                final boolean fdraw = draw;
                getServer().getScheduler().runTaskLater(PythonMCPvP.this, new Runnable() {
                    @Override
                    public void run() {
                        if (fp.isDead()) {
                            try {
                                fp.spigot().respawn();
                            } catch (Throwable ignored) {
                            }
                        }
                        restoreSnapshot(fp, snap);
                        if (fp.isOnline()) {
                            if (fdraw) {
                                fp.sendTitle(ChatColor.GRAY + "" + ChatColor.BOLD + "\u5e73\u5c40", ChatColor.YELLOW + reason, 10, 50, 10);
                                fp.playSound(fp.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
                            } else if (fwon) {
                                fp.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + "\u2605 \u80dc\u5229 \u2605", ChatColor.GREEN + reason + ChatColor.GRAY + " \u5956\u52b1 " + (m.botMatch ? "150" : "100") + " \u91d1\u5e01", 10, 60, 10);
                                fp.playSound(fp.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0F, 1.0F);
                                fp.getWorld().spawnParticle(Particle.FLAME, fp.getLocation().add(0, 1, 0), 40, 0.8D, 0.8D, 0.8D, 0.02D);
                            } else {
                                fp.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "\u6218\u8d25", ChatColor.GRAY + reason, 10, 60, 10);
                                fp.playSound(fp.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 0.8F);
                            }
                            fp.sendMessage(PREFIX + ChatColor.GOLD + "\u5bf9\u6218\u7ed3\u675f\uff1a" + reason);
                        }
                    }
                }, 2L);
            }
        }
        m.snapshots.clear();
        m.alive.clear();
        saveStats();
    }

    private void rewardCoins(UUID id, double amount) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) {
                return;
            }
            Method m = eco.getClass().getMethod("apiDeposit", UUID.class, double.class);
            m.invoke(eco, id, Double.valueOf(amount));
        } catch (Throwable ignored) {
        }
    }

    private void joinQueue(Player p, Mode mode) {
        if (mode == Mode.BOT) {
            startBotMatch(p);
            return;
        }
        if (playerMatch.containsKey(p.getUniqueId())) {
            p.sendMessage(PREFIX + ChatColor.RED + "\u4f60\u5df2\u7ecf\u5728\u5bf9\u6218\u4e2d\u4e86\uff0c\u4e0d\u80fd\u518d\u6392\u961f\u3002");
            return;
        }
        loadArena();
        if (!arenaReady) {
            p.sendMessage(PREFIX + ChatColor.RED + "PVP \u573a\u5730\u5c1a\u672a\u5c31\u7eea\uff0c\u8bf7\u786e\u8ba4\u57ce\u9547\u63d2\u4ef6\u5df2\u751f\u6210\u3002");
            return;
        }
        LinkedHashSet<UUID> q = queues.get(mode);
        if (q.contains(p.getUniqueId())) {
            q.remove(p.getUniqueId());
            p.sendMessage(PREFIX + ChatColor.YELLOW + "\u5df2\u9000\u51fa " + mode.label + " \u5339\u914d\u961f\u5217\u3002");
            return;
        }
        for (Mode other : queues.keySet()) {
            if (other != mode) {
                queues.get(other).remove(p.getUniqueId());
            }
        }
        q.add(p.getUniqueId());
        p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u52a0\u5165 " + ChatColor.GOLD + mode.label + ChatColor.GREEN + " \u5339\u914d\u961f\u5217\uff08" + q.size() + "/" + modeNeeded(mode) + "\uff09\u3002");
        for (UUID id : q) {
            Player o = Bukkit.getPlayer(id);
            if (o != null && !o.getUniqueId().equals(p.getUniqueId())) {
                o.sendMessage(PREFIX + ChatColor.AQUA + p.getName() + ChatColor.YELLOW + " \u52a0\u5165\u4e86 " + mode.label + " \u5339\u914d\uff08" + q.size() + "/" + modeNeeded(mode) + "\uff09\u3002");
            }
        }
        int need = mode.teamSize * 2;
        if (q.size() >= need) {
            List<UUID> selected = new ArrayList<UUID>();
            for (UUID id : new ArrayList<UUID>(q)) {
                Player o = Bukkit.getPlayer(id);
                if (o != null && o.isOnline() && !playerMatch.containsKey(id)) {
                    selected.add(id);
                } else {
                    q.remove(id);
                }
                if (selected.size() >= need) {
                    break;
                }
            }
            if (selected.size() >= need) {
                for (UUID id : selected) {
                    q.remove(id);
                }
                startQueuedMatch(mode, selected);
            }
        }
    }

    private void leaveCurrent(Player p) {
        UUID id = p.getUniqueId();
        Match m = playerMatch.get(id);
        if (m != null && !m.ended) {
            if (m.botMatch) {
                endMatch(m, 2, "\u4f60\u5df2\u8ba4\u8f93\u9000\u51fa\u5bf9\u6218", true);
            } else {
                int red = countAlive(m, 0);
                int blue = countAlive(m, 1);
                int winner = red >= blue ? 0 : 1;
                if (red == blue) {
                    winner = 2;
                }
                endMatch(m, winner, p.getName() + " \u9000\u51fa\u4e86\u5bf9\u6218", true);
            }
            return;
        }
        boolean removed = false;
        for (Mode mode : queues.keySet()) {
            if (queues.get(mode).remove(id)) {
                removed = true;
                p.sendMessage(PREFIX + ChatColor.YELLOW + "\u5df2\u9000\u51fa " + mode.label + " \u5339\u914d\u961f\u5217\u3002");
            }
        }
        if (!removed) {
            p.sendMessage(PREFIX + ChatColor.GRAY + "\u4f60\u5f53\u524d\u4e0d\u5728\u5339\u914d\u961f\u5217\u6216\u5bf9\u6218\u4e2d\u3002");
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        Match m = playerMatch.get(victim.getUniqueId());
        if (m != null && !m.ended) {
            e.getDrops().clear();
            e.setDroppedExp(0);
            e.setDeathMessage(null);
            m.alive.remove(victim.getUniqueId());
            if (m.botMatch) {
                endMatch(m, 2, "AI \u673a\u5668\u4eba\u83b7\u80dc", true);
                return;
            }
            int red = countAlive(m, 0);
            int blue = countAlive(m, 1);
            if (red == 0 || blue == 0) {
                int winner = red > 0 ? 0 : (blue > 0 ? 1 : 2);
                endMatch(m, winner, winner == 0 ? "\u7ea2\u961f\u83b7\u80dc" : (winner == 1 ? "\u84dd\u961f\u83b7\u80dc" : "\u5168\u5458\u9635\u4ea1"), true);
                return;
            }
            final Player fv = victim;
            getServer().getScheduler().runTaskLater(this, new Runnable() {
                @Override
                public void run() {
                    if (fv.isOnline() && fv.isDead()) {
                        try {
                            fv.spigot().respawn();
                        } catch (Throwable ignored) {
                        }
                    }
                    if (fv.isOnline()) {
                        fv.setGameMode(GameMode.SPECTATOR);
                        fv.sendMessage(PREFIX + ChatColor.YELLOW + "\u4f60\u5df2\u9635\u4ea1\uff0c\u6b63\u5728\u89c2\u6218\u4e2d\uff0c\u5bf9\u6218\u7ed3\u675f\u540e\u4f1a\u81ea\u52a8\u56de\u5230\u539f\u5904\u3002");
                    }
                }
            }, 1L);
            return;
        }
        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        PlayerStats ks = getStats(killer.getUniqueId(), killer.getName());
        PlayerStats vs = getStats(victim.getUniqueId(), victim.getName());
        ks.kills++;
        ks.streak++;
        if (ks.streak > ks.best) {
            ks.best = ks.streak;
        }
        vs.deaths++;
        vs.streak = 0;
        double heal = killer.getHealth() + 4.0;
        killer.setHealth(Math.min(killer.getMaxHealth(), heal));
        e.setDeathMessage(ChatColor.RED + victim.getName() + ChatColor.GRAY + " \u88ab " + ChatColor.GOLD
                + killer.getName() + ChatColor.GRAY + " \u51fb\u8d25\uff08\u8fde\u6740 " + ks.streak + "\uff09");
        killer.sendMessage(PREFIX + ChatColor.GREEN + "\u51fb\u8d25 " + victim.getName() + "\uff0c\u5f53\u524d\u8fde\u6740 " + ks.streak + "\u3002");
        if (ks.streak >= 3 && ks.streak % 3 == 0) {
            Bukkit.broadcastMessage(PREFIX + ChatColor.GOLD + killer.getName() + " \u5df2\u7ecf\u8fde\u6740 " + ks.streak + " \u540d\u73a9\u5bb6\uff01");
        }
        if (ks.streak > 0 && ks.streak % 5 == 0) {
            killer.getInventory().addItem(new ItemStack(Material.GOLDEN_APPLE, 1));
            killer.sendMessage(PREFIX + ChatColor.GOLD + "\u8fde\u6740\u5956\u52b1\uff1a\u83b7\u5f97 1 \u4e2a\u91d1\u82f9\u679c\u3002");
        }
        saveStats();
    }

    @EventHandler
    public void onBotDeath(EntityDeathEvent e) {
        Entity ent = e.getEntity();
        Match m = botEntities.get(ent.getUniqueId());
        if (m == null || m.ended) {
            return;
        }
        e.getDrops().clear();
        e.setDroppedExp(0);
        botEntities.remove(ent.getUniqueId());
        endMatch(m, 0, "\u4f60\u51fb\u8d25\u4e86 AI \u673a\u5668\u4eba", true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageByEntityEvent e) {
        Entity victimEnt = e.getEntity();
        Entity damager = e.getDamager();
        Player attacker = null;
        if (damager instanceof Player) {
            attacker = (Player) damager;
        } else if (damager instanceof Projectile) {
            Object shooter = ((Projectile) damager).getShooter();
            if (shooter instanceof Player) {
                attacker = (Player) shooter;
            }
        }
        Match botVictimMatch = botEntities.get(victimEnt.getUniqueId());
        if (botVictimMatch != null) {
            if (attacker == null || playerMatch.get(attacker.getUniqueId()) != botVictimMatch) {
                e.setCancelled(true);
            }
            return;
        }
        if (!(victimEnt instanceof Player)) {
            return;
        }
        Player victim = (Player) victimEnt;
        Match vm = playerMatch.get(victim.getUniqueId());
        Match am = attacker == null ? null : playerMatch.get(attacker.getUniqueId());
        Match damagerBotMatch = botEntities.get(damager.getUniqueId());
        if (vm != null) {
            if (damagerBotMatch == vm) {
                return;
            }
            if (attacker == null || am != vm || attacker.getUniqueId().equals(victim.getUniqueId())) {
                e.setCancelled(true);
                return;
            }
            if (!isOpponent(vm, attacker.getUniqueId(), victim.getUniqueId())) {
                e.setCancelled(true);
                if (attacker != null && !attacker.getUniqueId().equals(victim.getUniqueId())) {
                    attacker.sendMessage(PREFIX + ChatColor.RED + "\u4e0d\u80fd\u653b\u51fb\u540c\u961f\u961f\u53cb\u3002");
                }
                return;
            }
            return;
        }
        if (am != null) {
            e.setCancelled(true);
            if (attacker != null) {
                attacker.sendMessage(PREFIX + ChatColor.RED + "\u5bf9\u6218\u4e2d\u4e0d\u80fd\u653b\u51fb\u573a\u5916\u73a9\u5bb6\u3002");
            }
            return;
        }
        if (attacker == null) {
            return;
        }
        if (attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        if (!victim.getWorld().getPVP()) {
            e.setCancelled(true);
            attacker.sendMessage(PREFIX + ChatColor.RED + "\u5f53\u524d\u4e16\u754c\u6ca1\u6709\u5f00\u542f PVP\u3002");
            return;
        }
        if (optOut.contains(attacker.getUniqueId()) || optOut.contains(victim.getUniqueId())) {
            e.setCancelled(true);
            attacker.sendMessage(PREFIX + ChatColor.RED + "\u65e0\u6cd5\u653b\u51fb\uff1a\u4f60\u6216\u5bf9\u65b9\u5173\u95ed\u4e86\u4e2a\u4eba PVP\u3002");
        }
    }

    private void giveKit(Player p) {
        Material[] ms = new Material[] {Material.STONE_SWORD, Material.BOW, Material.ARROW, Material.GOLDEN_APPLE, Material.LEATHER_CHESTPLATE};
        int[] amounts = new int[] {1, 1, 16, 2, 1};
        for (int i = 0; i < ms.length; i++) {
            p.getInventory().addItem(new ItemStack(ms[i], amounts[i]));
        }
    }

    private static class PvpHolder implements InventoryHolder {
        final String type;
        PvpHolder(String type) {
            this.type = type;
        }
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static ItemStack named(ItemStack item, String name, List<String> lore) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null) {
                meta.setLore(lore);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void openMenu(Player p) {
        Inventory inv = Bukkit.createInventory(new PvpHolder("main"), 54, TITLE_MAIN);
        Material[] border = new Material[] {Material.RED_STAINED_GLASS_PANE, Material.BLUE_STAINED_GLASS_PANE, Material.PURPLE_STAINED_GLASS_PANE, Material.BLACK_STAINED_GLASS_PANE};
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            if (edge) {
                inv.setItem(i, named(new ItemStack(border[i % border.length]), " ", null));
            }
        }
        PlayerStats st = getStats(p.getUniqueId(), p.getName());
        Match cur = playerMatch.get(p.getUniqueId());
        String queueInfo = "\u5f53\u524d\u672a\u5728\u961f\u5217";
        for (Mode md : queues.keySet()) {
            if (queues.get(md).contains(p.getUniqueId())) {
                queueInfo = "\u5339\u914d\u4e2d\uff1a" + md.label + " (" + queues.get(md).size() + "/" + modeNeeded(md) + ")";
            }
        }
        if (cur != null) {
            queueInfo = "\u6b63\u5728\u5bf9\u6218\uff1a" + cur.mode.label;
        }
        inv.setItem(4, named(new ItemStack(Material.NETHER_STAR), ChatColor.GOLD + "" + ChatColor.BOLD + "\u2726 PythonMC PVP \u7ade\u6280\u5385 \u2726",
                Arrays.asList(ChatColor.GRAY + "\u73a9\u5bb6\uff1a" + ChatColor.YELLOW + p.getName(),
                        ChatColor.GRAY + "\u80dc\u573a " + ChatColor.GREEN + st.wins + ChatColor.GRAY + "  \u8d25\u573a " + ChatColor.RED + st.losses,
                        ChatColor.GRAY + "\u51fb\u6740 " + ChatColor.WHITE + st.kills + ChatColor.GRAY + "  \u6b7b\u4ea1 " + ChatColor.WHITE + st.deaths + ChatColor.GRAY + "  \u8fde\u6740 " + ChatColor.GOLD + st.streak,
                        ChatColor.AQUA + queueInfo)));
        inv.setItem(20, modeItem(Mode.DUEL_1V1, p));
        inv.setItem(21, modeItem(Mode.TEAM_3V3, p));
        inv.setItem(22, modeItem(Mode.TEAM_5V5, p));
        inv.setItem(23, modeItem(Mode.TEAM_10V10, p));
        inv.setItem(24, modeItem(Mode.BOT, p));
        boolean off = optOut.contains(p.getUniqueId());
        inv.setItem(29, named(new ItemStack(off ? Material.BARRIER : Material.DIAMOND_SWORD), ((off ? ChatColor.RED : ChatColor.GREEN) + "" + ChatColor.BOLD) + "\u4e2a\u4eba PVP \u5f00\u5173",
                Arrays.asList(ChatColor.GRAY + "\u5f53\u524d\u72b6\u6001\uff1a" + (off ? ChatColor.RED + "\u5df2\u5173\u95ed" : ChatColor.GREEN + "\u5df2\u5f00\u542f"),
                        ChatColor.GRAY + "\u70b9\u51fb\u5207\u6362\u4e2a\u4eba PVP \u5f00\u5173")));
        inv.setItem(31, named(new ItemStack(Material.CHEST), ChatColor.AQUA + "" + ChatColor.BOLD + "\u9886\u53d6 PVP \u5957\u88c5",
                Arrays.asList(ChatColor.GRAY + "\u83b7\u5f97\u77f3\u5251\u3001\u5f13\u3001\u7bad\u3001\u91d1\u82f9\u679c\u548c\u76ae\u7532", ChatColor.GRAY + "\u51b7\u5374\u65f6\u95f4 60 \u79d2")));
        inv.setItem(33, named(new ItemStack(Material.BOOK), ChatColor.YELLOW + "" + ChatColor.BOLD + "\u6211\u7684\u6218\u7ee9",
                Arrays.asList(ChatColor.GRAY + "\u80dc\u573a\uff1a" + st.wins + "  \u8d25\u573a\uff1a" + st.losses,
                        ChatColor.GRAY + "\u51fb\u6740\uff1a" + st.kills + "  \u6b7b\u4ea1\uff1a" + st.deaths,
                        ChatColor.GRAY + "\u6700\u9ad8\u8fde\u6740\uff1a" + st.best,
                        ChatColor.YELLOW + "\u70b9\u51fb\u5728\u804a\u5929\u67e5\u770b\u8be6\u60c5")));
        inv.setItem(40, named(new ItemStack(Material.LEVER), ChatColor.RED + "" + ChatColor.BOLD + "\u79bb\u5f00\u961f\u5217 / \u8ba4\u8f93\u9000\u51fa",
                Arrays.asList(ChatColor.GRAY + "\u9000\u51fa\u5f53\u524d\u5339\u914d\u961f\u5217", ChatColor.GRAY + "\u6216\u8005\u4e2d\u65ad\u5f53\u524d\u5bf9\u6218")));
        inv.setItem(45, named(new ItemStack(Material.ARROW), ChatColor.YELLOW + "\u8fd4\u56de\u529f\u80fd\u83dc\u5355", null));
        inv.setItem(49, named(new ItemStack(Material.BARRIER), ChatColor.RED + "\u5173\u95ed", null));
        PyMCMenu.open(p, inv);
    }

    private ItemStack modeItem(Mode mode, Player p) {
        LinkedHashSet<UUID> q = queues.get(mode);
        boolean inQ = q != null && q.contains(p.getUniqueId());
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + mode.desc);
        ArenaSpec a = modeArenas.get(mode);
        if (a != null) {
            lore.add(ChatColor.DARK_GRAY + "\u64c2\u53f0\u4f4d\u7f6e\uff1a\u4e91\u7aef " + a.floorY + " \u683c\u9ad8\u7a7a \u00b7 \u534a\u5f84 " + a.radius + " \u683c");
        }
        if (mode == Mode.BOT) {
            lore.add(ChatColor.LIGHT_PURPLE + "1 \u540d\u73a9\u5bb6 vs 1 \u540d AI \u673a\u5668\u4eba");
            lore.add(ChatColor.GREEN + "\u80dc\u5229\u5956\u52b1\uff1a150 \u91d1\u5e01");
            lore.add(ChatColor.YELLOW + "\u70b9\u51fb\u7acb\u5373\u5f00\u59cb\u4eba\u673a\u5bf9\u6218");
        } else {
            lore.add(ChatColor.GRAY + "\u961f\u4f0d\u89c4\u6a21\uff1a" + mode.teamSize + " vs " + mode.teamSize);
            lore.add(ChatColor.GRAY + "\u5f53\u524d\u6392\u961f\uff1a" + ChatColor.AQUA + (q == null ? 0 : q.size()) + "/" + modeNeeded(mode));
            lore.add(ChatColor.GREEN + "\u80dc\u5229\u5956\u52b1\uff1a100 \u91d1\u5e01");
            lore.add(inQ ? ChatColor.RED + "\u70b9\u51fb\u9000\u51fa\u6392\u961f" : ChatColor.YELLOW + "\u70b9\u51fb\u52a0\u5165\u6392\u961f");
        }
        return named(new ItemStack(mode.icon), ((inQ ? ChatColor.GREEN : ChatColor.GOLD) + "" + ChatColor.BOLD) + mode.label + ChatColor.GRAY + " \u00b7 " + mode.desc, lore);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof PvpHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        if (slot == 20) {
            joinQueue(p, Mode.DUEL_1V1);
            openMenu(p);
        } else if (slot == 21) {
            joinQueue(p, Mode.TEAM_3V3);
            openMenu(p);
        } else if (slot == 22) {
            joinQueue(p, Mode.TEAM_5V5);
            openMenu(p);
        } else if (slot == 23) {
            joinQueue(p, Mode.TEAM_10V10);
            openMenu(p);
        } else if (slot == 24) {
            p.closeInventory();
            joinQueue(p, Mode.BOT);
        } else if (slot == 29) {
            UUID id = p.getUniqueId();
            if (playerMatch.containsKey(id)) {
                p.sendMessage(PREFIX + ChatColor.RED + "\u5bf9\u6218\u4e2d\u4e0d\u80fd\u5207\u6362\u4e2a\u4eba PVP \u5f00\u5173\u3002");
            } else if (optOut.contains(id)) {
                optOut.remove(id);
                p.sendMessage(PREFIX + ChatColor.GREEN + "\u4e2a\u4eba PVP \u5df2\u5f00\u542f\u3002");
            } else {
                optOut.add(id);
                p.sendMessage(PREFIX + ChatColor.YELLOW + "\u4e2a\u4eba PVP \u5df2\u5173\u95ed\u3002");
            }
            saveStats();
            openMenu(p);
        } else if (slot == 31) {
            long now = System.currentTimeMillis();
            Long last = kitCooldown.get(p.getUniqueId());
            if (last != null && now - last.longValue() < 60000L) {
                long sec = (60000L - (now - last.longValue())) / 1000L + 1L;
                p.sendMessage(PREFIX + ChatColor.YELLOW + "\u5957\u88c5\u51b7\u5374\u4e2d\uff0c\u8fd8\u9700 " + sec + " \u79d2\u3002");
            } else {
                kitCooldown.put(p.getUniqueId(), Long.valueOf(now));
                giveKit(p);
                p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u9886\u53d6 PVP \u5957\u88c5\uff1a\u77f3\u5251\u3001\u5f13\u3001\u7bad\u3001\u91d1\u82f9\u679c\u548c\u76ae\u7532\u3002");
            }
        } else if (slot == 33) {
            PlayerStats st = getStats(p.getUniqueId(), p.getName());
            double kd = st.deaths == 0 ? (double) st.kills : (double) st.kills / (double) st.deaths;
            p.sendMessage(PREFIX + ChatColor.GOLD + st.name + ChatColor.YELLOW + " \u7684 PVP \u6218\u7ee9\uff1a");
            p.sendMessage(ChatColor.GRAY + "  \u80dc\u573a " + ChatColor.GREEN + st.wins + ChatColor.GRAY + "  \u8d25\u573a " + ChatColor.RED + st.losses
                    + ChatColor.GRAY + "  \u51fb\u6740 " + ChatColor.WHITE + st.kills + ChatColor.GRAY + "  \u6b7b\u4ea1 " + ChatColor.WHITE + st.deaths
                    + ChatColor.GRAY + "  K/D " + ChatColor.WHITE + String.format(Locale.US, "%.2f", kd));
        } else if (slot == 40) {
            p.closeInventory();
            leaveCurrent(p);
        } else if (slot == 45) {
            p.closeInventory();
            if (Bukkit.getPluginManager().getPlugin("PythonMCMenu") != null) {
                p.performCommand("b");
            }
        } else if (slot == 49) {
            p.closeInventory();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "\u7528\u6cd5\uff1a/pvp <menu|toggle|leave|on|off|stats|top|kit>");
                return true;
            }
            openMenu((Player) sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("menu")) {
            if (sender instanceof Player) {
                openMenu((Player) sender);
            } else {
                sender.sendMessage(PREFIX + "\u53ea\u6709\u73a9\u5bb6\u53ef\u4ee5\u6253\u5f00 PVP \u83dc\u5355\u3002");
            }
            return true;
        }
        if (sub.equals("toggle")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "\u53ea\u6709\u73a9\u5bb6\u53ef\u4ee5\u5207\u6362\u4e2a\u4eba PVP\u3002");
                return true;
            }
            Player p = (Player) sender;
            UUID id = p.getUniqueId();
            if (optOut.contains(id)) {
                optOut.remove(id);
                p.sendMessage(PREFIX + ChatColor.GREEN + "\u4e2a\u4eba PVP \u5df2\u5f00\u542f\uff0c\u4f60\u53ef\u4ee5\u548c\u5176\u4ed6\u73a9\u5bb6\u6218\u6597\u4e86\u3002");
            } else {
                optOut.add(id);
                p.sendMessage(PREFIX + ChatColor.YELLOW + "\u4e2a\u4eba PVP \u5df2\u5173\u95ed\uff0c\u5176\u4ed6\u73a9\u5bb6\u65e0\u6cd5\u653b\u51fb\u4f60\uff0c\u4f60\u4e5f\u65e0\u6cd5\u653b\u51fb\u73a9\u5bb6\u3002");
            }
            saveStats();
            return true;
        }
        if (sub.equals("leave")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "\u53ea\u6709\u73a9\u5bb6\u53ef\u4ee5\u9000\u51fa\u961f\u5217\u3002");
                return true;
            }
            leaveCurrent((Player) sender);
            return true;
        }
        if (sub.equals("bot")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "\u53ea\u6709\u73a9\u5bb6\u53ef\u4ee5\u5f00\u59cb\u4eba\u673a\u5bf9\u6218\u3002");
                return true;
            }
            startBotMatch((Player) sender);
            return true;
        }
        if (sub.equals("on") || sub.equals("off")) {
            if (!sender.hasPermission("pythonmc.pvp.admin")) {
                sender.sendMessage(PREFIX + ChatColor.RED + "\u4f60\u6ca1\u6709\u6743\u9650\u5207\u6362\u4e16\u754c PVP\u3002");
                return true;
            }
            boolean flag = sub.equals("on");
            if (sender instanceof Player) {
                ((Player) sender).getWorld().setPVP(flag);
            } else {
                for (World w : Bukkit.getWorlds()) {
                    w.setPVP(flag);
                }
            }
            Bukkit.broadcastMessage(PREFIX + (flag ? ChatColor.GREEN + "\u670d\u52a1\u5668 PVP \u5df2\u5f00\u542f\uff01" : ChatColor.YELLOW + "\u670d\u52a1\u5668 PVP \u5df2\u5173\u95ed\u3002"));
            return true;
        }
        if (sub.equals("stats")) {
            UUID id;
            String name;
            if (args.length >= 2) {
                Player target = findOnline(args[1]);
                if (target != null) {
                    id = target.getUniqueId();
                    name = target.getName();
                } else {
                    org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayer(args[1]);
                    if (off == null || (off.getName() == null && !stats.containsKey(off.getUniqueId()))) {
                        sender.sendMessage(PREFIX + ChatColor.RED + "\u627e\u4e0d\u5230\u73a9\u5bb6\uff1a" + args[1]);
                        return true;
                    }
                    id = off.getUniqueId();
                    name = off.getName() == null ? args[1] : off.getName();
                }
            } else if (sender instanceof Player) {
                Player p = (Player) sender;
                id = p.getUniqueId();
                name = p.getName();
            } else {
                sender.sendMessage(PREFIX + "\u7528\u6cd5\uff1a/pvp stats <\u73a9\u5bb6>");
                return true;
            }
            PlayerStats s = stats.get(id);
            if (s == null) {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + name + " \u8fd8\u6ca1\u6709 PVP \u8bb0\u5f55\u3002");
                return true;
            }
            double kd = s.deaths == 0 ? (double) s.kills : (double) s.kills / (double) s.deaths;
            sender.sendMessage(PREFIX + ChatColor.GOLD + s.name + ChatColor.YELLOW + " \u7684 PVP \u6218\u7ee9\uff1a");
            sender.sendMessage(ChatColor.GRAY + "  \u80dc\u573a " + ChatColor.GREEN + s.wins + ChatColor.GRAY + "  \u8d25\u573a " + ChatColor.RED + s.losses);
            sender.sendMessage(ChatColor.GRAY + "  \u51fb\u6740 " + ChatColor.WHITE + s.kills
                    + ChatColor.GRAY + "  \u6b7b\u4ea1 " + ChatColor.WHITE + s.deaths
                    + ChatColor.GRAY + "  K/D " + ChatColor.WHITE + String.format(Locale.US, "%.2f", kd));
            sender.sendMessage(ChatColor.GRAY + "  \u5f53\u524d\u8fde\u6740 " + ChatColor.WHITE + s.streak
                    + ChatColor.GRAY + "  \u6700\u9ad8\u8fde\u6740 " + ChatColor.WHITE + s.best);
            return true;
        }
        if (sub.equals("top")) {
            List<Map.Entry<UUID, PlayerStats>> list = new ArrayList<Map.Entry<UUID, PlayerStats>>(stats.entrySet());
            Collections.sort(list, new Comparator<Map.Entry<UUID, PlayerStats>>() {
                @Override
                public int compare(Map.Entry<UUID, PlayerStats> a, Map.Entry<UUID, PlayerStats> b) {
                    int c = Integer.compare(b.getValue().kills, a.getValue().kills);
                    return c != 0 ? c : Integer.compare(b.getValue().wins, a.getValue().wins);
                }
            });
            sender.sendMessage(PREFIX + ChatColor.GOLD + "PVP \u51fb\u6740\u6392\u884c\u699c\uff1a");
            int n = Math.min(10, list.size());
            if (n == 0) {
                sender.sendMessage(ChatColor.GRAY + "  \u6682\u65e0\u8bb0\u5f55\u3002");
                return true;
            }
            for (int i = 0; i < n; i++) {
                PlayerStats s = list.get(i).getValue();
                sender.sendMessage(ChatColor.GRAY + "  " + (i + 1) + ". " + ChatColor.WHITE + s.name
                        + ChatColor.GRAY + "  \u51fb\u6740 " + s.kills + "  \u80dc\u573a " + s.wins);
            }
            return true;
        }
        if (sub.equals("kit")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "\u53ea\u6709\u73a9\u5bb6\u53ef\u4ee5\u9886\u53d6 PVP \u5957\u88c5\u3002");
                return true;
            }
            Player p = (Player) sender;
            long now = System.currentTimeMillis();
            Long last = kitCooldown.get(p.getUniqueId());
            if (last != null && now - last.longValue() < 60000L) {
                long sec = (60000L - (now - last.longValue())) / 1000L + 1L;
                p.sendMessage(PREFIX + ChatColor.YELLOW + "\u5957\u88c5\u51b7\u5374\u4e2d\uff0c\u8fd8\u9700 " + sec + " \u79d2\u3002");
                return true;
            }
            kitCooldown.put(p.getUniqueId(), Long.valueOf(now));
            giveKit(p);
            p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u9886\u53d6 PVP \u5957\u88c5\uff1a\u77f3\u5251\u3001\u5f13\u3001\u7bad\u3001\u91d1\u82f9\u679c\u548c\u76ae\u7532\u3002");
            return true;
        }
        sender.sendMessage(PREFIX + "\u7528\u6cd5\uff1a/pvp [menu|toggle|leave|on|off|stats [\u73a9\u5bb6]|top|kit|bot]");
        return true;
    }

    private Player findOnline(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) {
            return p;
        }
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.getName().equalsIgnoreCase(name)) {
                return o;
            }
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"menu", "toggle", "leave", "on", "off", "stats", "top", "kit", "bot"};
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase())) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("stats")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}


