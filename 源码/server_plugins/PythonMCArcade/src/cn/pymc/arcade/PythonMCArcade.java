package cn.pymc.arcade;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Effect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Vindicator;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * PythonMC 小游戏大厅：17 种可点击游玩的小游戏、AI 机器人补位、奖励金币与战绩。
 */
public class PythonMCArcade extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private static Particle particle(String... names) {
        for (String n : names) {
            try {
                return Particle.valueOf(n);
            } catch (Throwable ignored) {
            }
        }
        return Particle.FLAME;
    }

    private static Enchantment ench(String key, String legacyName) {
        try {
            Enchantment e = Enchantment.getByKey(org.bukkit.NamespacedKey.minecraft(key));
            if (e != null) {
                return e;
            }
        } catch (Throwable ignored) {
        }
        try {
            return Enchantment.getByName(legacyName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final String PREFIX = ChatColor.GOLD + "[小游戏] " + ChatColor.RESET;
    private static final Material[] PARTY_COLORS = new Material[] {
            Material.RED_CONCRETE, Material.BLUE_CONCRETE, Material.GREEN_CONCRETE,
            Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE, Material.PURPLE_CONCRETE,
            Material.CYAN_CONCRETE, Material.PINK_CONCRETE, Material.LIME_CONCRETE};
    private static final String[] PARTY_NAMES = new String[] {
            "红色", "蓝色", "绿色", "黄色", "橙色", "紫色", "青色", "粉色", "黄绿色"};
    private static final Material[] STATION_BLOCKS = new Material[] {
            Material.WHITE_WOOL, Material.SNOW_BLOCK, Material.SEA_LANTERN, Material.HAY_BLOCK};
    private static final Material[] INGREDIENTS = new Material[] {
            Material.MILK_BUCKET, Material.SUGAR, Material.EGG, Material.WHEAT};
    private static final String[] INGREDIENT_NAMES = new String[] {"牛奶", "糖", "鸡蛋", "小麦"};

    private static final String[] Q_QUESTIONS = new String[] {
            "脑筋急转弯：什么东西越洗越脏？（1 个字）",
            "Minecraft 里钻石镐的耐久度是多少？（数字）",
            "中国的首都是哪座城市？（2 个字）",
            "1 只鸡 2 条腿，5 只鸡一共多少条腿？（数字）",
            "Minecraft 里苦力怕靠近玩家会做什么？（2 个字）",
            "一年有多少个月？（数字）",
            "水的化学式是什么？（字母和数字）",
            "Minecraft 中最基础的镐子是用什么做的？（2 个字）",
            "12 × 12 等于多少？（数字）",
            "下界传送门框里点燃后会出现什么？（2 个字）"
    };
    private static final String[] Q_ANSWERS = new String[] {
            "水", "1561", "北京", "10", "爆炸", "12", "h2o", "木头", "144", "火焰"
    };

    private static final Map<Integer, ArcadeType> HUB_SLOTS = new LinkedHashMap<Integer, ArcadeType>();

    static {
        HUB_SLOTS.put(10, ArcadeType.TNT_RUN);
        HUB_SLOTS.put(11, ArcadeType.TNT_TAG);
        HUB_SLOTS.put(12, ArcadeType.SPLEEF);
        HUB_SLOTS.put(13, ArcadeType.SPLEGG);
        HUB_SLOTS.put(14, ArcadeType.SUMO);
        HUB_SLOTS.put(15, ArcadeType.OITC);
        HUB_SLOTS.put(16, ArcadeType.SNOWBALL);
        HUB_SLOTS.put(19, ArcadeType.PARKOUR);
        HUB_SLOTS.put(20, ArcadeType.PROP_HUNT);
        HUB_SLOTS.put(21, ArcadeType.WALLS);
        HUB_SLOTS.put(22, ArcadeType.BLOCK_PARTY);
        HUB_SLOTS.put(23, ArcadeType.BED_WARS);
        HUB_SLOTS.put(24, ArcadeType.BAKE_CAKE);
        HUB_SLOTS.put(25, ArcadeType.CHAT_GAMES);
        HUB_SLOTS.put(28, ArcadeType.POCKET_2048);
        HUB_SLOTS.put(29, ArcadeType.POCKET_FLAPPY);
        HUB_SLOTS.put(30, ArcadeType.POCKET_SIMON);
    }

    public static class ArcadeHolder implements InventoryHolder {
        private Inventory inv;
        public void setInventory(Inventory inv) { this.inv = inv; }
        @Override
        public Inventory getInventory() { return inv; }
    }

    private static class Stats {
        String name = "玩家";
        int wins = 0;
        int played = 0;
    }

    private static class Snapshot {
        Location loc;
        GameMode mode;
        ItemStack[] contents;
        ItemStack[] armor;
        double health;
        int food;
        float exp;
        int level;
    }

    private class Game {
        int id;
        ArcadeType type;
        World world;
        int cx, ay, cz;
        Location spawnA;
        Location spawnB;
        int parkourX1, parkourX2, parkourY, parkourZ1, parkourZ2;
        List<UUID> players = new ArrayList<UUID>();
        Map<UUID, Integer> team = new HashMap<UUID, Integer>();
        Map<UUID, Snapshot> snaps = new HashMap<UUID, Snapshot>();
        Map<UUID, Integer> lives = new HashMap<UUID, Integer>();
        Map<UUID, Integer> scores = new HashMap<UUID, Integer>();
        List<UUID> bots = new ArrayList<UUID>();
        Map<UUID, String> botNames = new HashMap<UUID, String>();
        Set<UUID> eliminated = new HashSet<UUID>();
        Set<UUID> finished = new HashSet<UUID>();
        Set<UUID> answeredThisQ = new HashSet<UUID>();
        Set<UUID> respawning = new HashSet<UUID>();
        boolean ended = false;
        boolean prepDone = false;
        BukkitTask task;
        int ticks = 0;
        int stage = 0;
        // 追猎 / 颜色派对
        UUID tagHolder;
        int tagEndTick = 0;
        int round = 0;
        int nextRound = 0;
        Material calledColor = null;
        // 起床战争 / 城墙 / 做蛋糕
        boolean redBedAlive = true;
        boolean blueBedAlive = true;
        Map<Integer, String> bakeTables = new HashMap<Integer, String>();
        Map<Integer, Boolean> bakeDone = new HashMap<Integer, Boolean>();
        // 聊天抢答
        int questionIndex = 0;
        String answer = null;
        int nextQuestionTick = 0;
        int chatDeadline = 0;
    }

    private final Map<UUID, Game> playerGame = new HashMap<UUID, Game>();
    private final Map<UUID, Game> botGame = new HashMap<UUID, Game>();
    private final Map<UUID, Integer> botTeam = new HashMap<UUID, Integer>();
    private final Map<ArcadeType, LinkedHashSet<UUID>> queues = new LinkedHashMap<ArcadeType, LinkedHashSet<UUID>>();
    private final Map<ArcadeType, BukkitTask> queueTasks = new HashMap<ArcadeType, BukkitTask>();
    private final Map<Integer, Game> games = new HashMap<Integer, Game>();
    private final Map<UUID, Stats> stats = new HashMap<UUID, Stats>();
    private final Map<String, Integer> stationIngredient = new HashMap<String, Integer>();
    private final Map<UUID, Long> eggCooldown = new HashMap<UUID, Long>();
    private File statsFile;
    private BukkitTask saveTask;
    private PocketGames pocketGames;
    private int nextGameId = 1;
    private String arenaWorldName = "world";
    private int baseX, baseY, baseZ;
    private final Random random = new Random();

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        statsFile = new File(getDataFolder(), "stats.yml");
        pocketGames = new PocketGames(this);
        loadBase();
        loadStats();
        for (ArcadeType t : ArcadeType.values()) {
            queues.put(t, new LinkedHashSet<UUID>());
        }
        if (getCommand("arcade") != null) {
            getCommand("arcade").setExecutor(this);
            getCommand("arcade").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        saveTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() { saveStats(); }
        }, 6000L, 6000L);
        getLogger().info("小游戏大厅已加载：/arcade（17 种玩法）");
    }

    @Override
    public void onDisable() {
        if (saveTask != null) {
            saveTask.cancel();
        }
        for (BukkitTask t : queueTasks.values()) {
            if (t != null) t.cancel();
        }
        queueTasks.clear();
        for (Game g : new ArrayList<Game>(games.values())) {
            finishWinners(g, new ArrayList<UUID>(), "服务器关闭，小游戏结束", false, null);
        }
        try {
            for (Player p : Bukkit.getOnlinePlayers()) {
                pocketGames.cleanup(p.getUniqueId());
            }
        } catch (Throwable ignored) {
        }
        saveStats();
    }

    private boolean safeChunk(World w, int x, int z) {
        try {
            w.getChunkAt(x >> 4, z >> 4).load(true);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void loadBase() {
        World w = null;
        int x = 0, y = 70, z = 0;
        try {
            Plugin town = Bukkit.getPluginManager().getPlugin("PythonMCTown");
            if (town != null) {
                File f = new File(town.getDataFolder(), "town.yml");
                if (f.isFile()) {
                    YamlConfiguration yml = YamlConfiguration.loadConfiguration(f);
                    if (yml.getBoolean("built", false)) {
                        World tw = Bukkit.getWorld(yml.getString("world-name", "world"));
                        if (tw != null) {
                            w = tw;
                            x = yml.getInt("center.x");
                            y = yml.getInt("center.y", tw.getSpawnLocation().getBlockY());
                            z = yml.getInt("center.z");
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (w == null) {
            w = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            if (w == null) {
                w = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            }
            if (w != null) {
                Location sp = w.getSpawnLocation();
                x = sp.getBlockX();
                y = sp.getBlockY();
                z = sp.getBlockZ();
            }
        }
        if (w != null) {
            arenaWorldName = w.getName();
            baseX = x;
            baseY = y;
            baseZ = z;
        }
    }

    private int[] arenaCenter(ArcadeType type) {
        int idx = type.ordinal();
        int col = idx % 5;
        int row = idx / 5;
        return new int[] {baseX - 160 + col * 48, baseY + 80, baseZ - 70 + row * 48};
    }

    // ------------------------------------------------------------ 消息 / 经济 / 战绩
    public void msg(Player p, String s) {
        if (p != null && p.isOnline()) {
            p.sendMessage(PREFIX + s);
        }
    }

    public void title(Player p, String top, String sub) {
        if (p == null || !p.isOnline()) {
            return;
        }
        try {
            p.sendTitle(top, sub, 5, 35, 10);
        } catch (Throwable ignored) {
        }
    }

    private void broadcast(Game g, String s) {
        for (UUID id : g.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.sendMessage(PREFIX + s);
            }
        }
    }

    private boolean awardCoins(UUID id, double amount) {
        try {
            Plugin eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) {
                return false;
            }
            Method m = eco.getClass().getMethod("apiDeposit", UUID.class, double.class);
            Object r = m.invoke(eco, id, Double.valueOf(amount));
            return !(r instanceof Boolean) || ((Boolean) r).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void rewardPlayer(Player p, double amount, String reason) {
        if (p == null) {
            return;
        }
        Stats s = getStats(p.getUniqueId(), p.getName());
        s.played++;
        s.wins++;
        boolean ok = awardCoins(p.getUniqueId(), amount);
        saveStats();
        msg(p, ChatColor.GREEN + "小游戏获胜（" + reason + "）！" + (ok ? "奖励 " + (int) amount + " 金币" : ""));
        title(p, ChatColor.GOLD + "" + ChatColor.BOLD + "小游戏胜利！", ChatColor.GRAY + reason + (ok ? ChatColor.GREEN + " · +" + (int) amount + " 金币" : ""));
    }

    private Stats getStats(UUID id, String name) {
        Stats s = stats.get(id);
        if (s == null) {
            s = new Stats();
            s.name = name == null ? "玩家" : name;
            stats.put(id, s);
        } else if (name != null && name.length() > 0) {
            s.name = name;
        }
        return s;
    }

    private void loadStats() {
        stats.clear();
        if (statsFile == null || !statsFile.isFile()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(statsFile);
        ConfigurationSection sec = y.getConfigurationSection("players");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                try {
                    Stats s = new Stats();
                    s.name = sec.getString(k + ".name", "玩家");
                    s.wins = sec.getInt(k + ".wins", 0);
                    s.played = sec.getInt(k + ".played", 0);
                    stats.put(UUID.fromString(k), s);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void saveStats() {
        if (statsFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration y = new YamlConfiguration();
            for (Map.Entry<UUID, Stats> e : stats.entrySet()) {
                String b = "players." + e.getKey().toString() + ".";
                y.set(b + "name", e.getValue().name);
                y.set(b + "wins", e.getValue().wins);
                y.set(b + "played", e.getValue().played);
            }
            y.save(statsFile);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 大厅 GUI
    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && lore.length > 0) {
                meta.setLore(Arrays.asList(lore));
            }
            it.setItemMeta(meta);
        }
        return it;
    }

    private ItemStack pane(Material m) {
        return item(m, " ");
    }

    private void openHub(Player p) {
        ArcadeHolder h = new ArcadeHolder();
        Inventory inv = Bukkit.createInventory(h, 54, ChatColor.DARK_AQUA + "✦ PythonMC 小游戏大厅 ✦");
        h.setInventory(inv);
        Material[] edge = new Material[] {Material.CYAN_STAINED_GLASS_PANE, Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                Material.BLUE_STAINED_GLASS_PANE, Material.PURPLE_STAINED_GLASS_PANE, Material.MAGENTA_STAINED_GLASS_PANE,
                Material.PURPLE_STAINED_GLASS_PANE, Material.BLUE_STAINED_GLASS_PANE, Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                Material.CYAN_STAINED_GLASS_PANE};
        for (int i = 0; i < 54; i++) {
            boolean border = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            inv.setItem(i, border ? pane(edge[i % edge.length]) : pane(Material.GRAY_STAINED_GLASS_PANE));
        }
        Stats st = getStats(p.getUniqueId(), p.getName());
        inv.setItem(4, item(Material.NETHER_STAR, ChatColor.GOLD + "" + ChatColor.BOLD + "✦ 小游戏大厅 ✦",
                ChatColor.GRAY + "欢迎，" + ChatColor.AQUA + p.getName(),
                ChatColor.GREEN + "点击任意游戏图标直接加入排队（3 秒后开始）",
                ChatColor.GREEN + "单人也能玩：对抗类自动加入 AI 机器人陪练",
                ChatColor.YELLOW + "已玩 " + st.played + " 局 · 获胜 " + st.wins + " 局"));
        for (Map.Entry<Integer, ArcadeType> e : HUB_SLOTS.entrySet()) {
            ArcadeType t = e.getValue();
            inv.setItem(e.getKey(), item(t.icon,
                    ChatColor.AQUA + "" + ChatColor.BOLD + t.title,
                    ChatColor.GRAY + t.desc,
                    ChatColor.YELLOW + (t.isPocket() ? "点击直接打开小游戏" : "点击开始 / 加入排队"),
                    ChatColor.DARK_GRAY + "id: " + t.id));
        }
        inv.setItem(32, item(Material.PAPER, ChatColor.GOLD + "我的小游戏战绩",
                ChatColor.GRAY + "已玩 " + st.played + " 局 · 获胜 " + st.wins + " 局",
                ChatColor.GRAY + "小游戏会奖励金币，可在交易系统使用"));
        inv.setItem(34, item(Material.BARRIER, ChatColor.RED + "离开当前小游戏",
                ChatColor.GRAY + "中途退出会恢复原来的位置和背包"));
        inv.setItem(40, item(Material.BOOK, ChatColor.AQUA + "玩法提示",
                ChatColor.GRAY + "带 AI 机器人的对战：单人时自动补 1 个机器人",
                ChatColor.GRAY + "起床战争 / 城墙 / 做蛋糕为红蓝两队",
                ChatColor.GRAY + "2048 / 像素小鸟 / 记忆节奏为纯点击 GUI 小游戏",
                ChatColor.GRAY + "所有游戏结束后自动传回原位并恢复背包"));
        inv.setItem(49, item(Material.BARRIER, ChatColor.DARK_GRAY + "关闭菜单"));
        PyMCMenu.open(p, inv);
    }

    private void showStats(Player p) {
        Stats s = getStats(p.getUniqueId(), p.getName());
        msg(p, ChatColor.YELLOW + "小游戏战绩：" + ChatColor.WHITE + "已玩 " + s.played + " 局，获胜 " + s.wins + " 局");
    }

    private void toggleQueue(Player p, ArcadeType type) {
        UUID id = p.getUniqueId();
        if (playerGame.containsKey(id)) {
            msg(p, ChatColor.RED + "你正在小游戏中，请先点「离开当前小游戏」或完成本局。");
            return;
        }
        LinkedHashSet<UUID> q = queues.get(type);
        if (q == null) {
            q = new LinkedHashSet<UUID>();
            queues.put(type, q);
        }
        if (q.contains(id)) {
            q.remove(id);
            msg(p, ChatColor.YELLOW + "已取消排队：" + type.title);
            return;
        }
        for (LinkedHashSet<UUID> other : queues.values()) {
            other.remove(id);
        }
        q.add(id);
        msg(p, ChatColor.GREEN + "已加入「" + type.title + "」！3 秒后自动开始，期间其他人也能看到并加入。");
        title(p, ChatColor.GOLD + type.title, ChatColor.GRAY + "3 秒后开始 · 可再点一次取消");
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.5f);
        if (!queueTasks.containsKey(type)) {
            final ArcadeType ft = type;
            queueTasks.put(type, getServer().getScheduler().runTaskLater(this, new Runnable() {
                @Override
                public void run() {
                    startFromQueue(ft);
                }
            }, 60L));
        }
    }

    private void startFromQueue(ArcadeType type) {
        queueTasks.remove(type);
        LinkedHashSet<UUID> q = queues.get(type);
        if (q == null) {
            return;
        }
        List<Player> ps = new ArrayList<Player>();
        for (UUID id : new ArrayList<UUID>(q)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !playerGame.containsKey(id)) {
                ps.add(p);
            }
        }
        q.clear();
        if (ps.isEmpty()) {
            return;
        }
        if (type == ArcadeType.CHAT_GAMES) {
            startChatGame(ps);
        } else {
            startGame(type, ps);
        }
    }

    private void removeFromQueues(UUID id) {
        for (LinkedHashSet<UUID> q : queues.values()) {
            q.remove(id);
        }
    }

    // ------------------------------------------------------------ 开始游戏 / 场地生成
    private String locationKey(Location l) {
        return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }

    private void fill(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        for (int x = ax; x <= bx; x++) {
            for (int z = az; z <= bz; z++) {
                for (int y = ay; y <= by; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() != m) {
                        b.setType(m, false);
                    }
                }
            }
        }
    }

    private void setBlock(World w, int x, int y, int z, Material m) {
        Block b = w.getBlockAt(x, y, z);
        if (b.getType() != m) {
            b.setType(m, false);
        }
    }

    private void placeBed(World w, int x, int y, int z, Material mat, BlockFace facing) {
        try {
            Bed foot = (Bed) mat.createBlockData();
            foot.setFacing(facing);
            foot.setPart(Bed.Part.FOOT);
            w.getBlockAt(x, y, z).setBlockData(foot, false);
            Bed head = (Bed) mat.createBlockData();
            head.setFacing(facing);
            head.setPart(Bed.Part.HEAD);
            int hx = x + (facing == BlockFace.EAST ? 1 : (facing == BlockFace.WEST ? -1 : 0));
            int hz = z + (facing == BlockFace.SOUTH ? 1 : (facing == BlockFace.NORTH ? -1 : 0));
            w.getBlockAt(hx, y, hz).setBlockData(head, false);
        } catch (Throwable t) {
            w.getBlockAt(x, y, z).setType(mat, false);
        }
    }

    private Location loc(int x, int y, int z) {
        return new Location(Bukkit.getWorld(arenaWorldName), x + 0.5, y, z + 0.5);
    }

    private void buildArena(Game g) {
        World w = g.world;
        int x = g.cx, y = g.ay, z = g.cz;
        for (int dx = -24; dx <= 24; dx += 16) {
            for (int dz = -24; dz <= 24; dz += 16) {
                safeChunk(w, x + dx, z + dz);
            }
        }
        switch (g.type) {
            case TNT_RUN:
                fill(w, x - 10, y, z - 10, x + 10, y + 5, z + 10, Material.AIR);
                fill(w, x - 8, y - 1, z - 8, x + 8, y - 1, z + 8, Material.SANDSTONE);
                g.spawnA = loc(x - 3, y, z);
                g.spawnB = loc(x + 3, y, z);
                break;
            case TNT_TAG:
                fill(w, x - 12, y, z - 12, x + 12, y + 5, z + 12, Material.AIR);
                fill(w, x - 10, y - 1, z - 10, x + 10, y - 1, z + 10, Material.STONE_BRICKS);
                g.spawnA = loc(x - 4, y, z);
                g.spawnB = loc(x + 4, y, z);
                break;
            case SPLEEF:
                fill(w, x - 9, y, z - 9, x + 9, y + 4, z + 9, Material.AIR);
                fill(w, x - 7, y - 1, z - 7, x + 7, y - 1, z + 7, Material.SNOW_BLOCK);
                g.spawnA = loc(x - 3, y, z);
                g.spawnB = loc(x + 3, y, z);
                break;
            case SPLEGG:
                fill(w, x - 9, y, z - 9, x + 9, y + 5, z + 9, Material.AIR);
                fill(w, x - 7, y - 1, z - 7, x + 7, y - 1, z + 7, Material.SNOW_BLOCK);
                g.spawnA = loc(x - 5, y, z);
                g.spawnB = loc(x + 5, y, z);
                break;
            case SUMO:
                fill(w, x - 10, y, z - 10, x + 10, y + 4, z + 10, Material.AIR);
                for (int dx = -8; dx <= 8; dx++) {
                    for (int dz = -8; dz <= 8; dz++) {
                        if (dx * dx + dz * dz <= 64) {
                            setBlock(w, x + dx, y - 1, z + dz, Material.STONE);
                        }
                    }
                }
                g.spawnA = loc(x - 3, y, z);
                g.spawnB = loc(x + 3, y, z);
                break;
            case OITC:
                fill(w, x - 12, y, z - 12, x + 12, y + 5, z + 12, Material.AIR);
                fill(w, x - 10, y - 1, z - 10, x + 10, y - 1, z + 10, Material.STONE);
                for (int dx = -10; dx <= 10; dx++) {
                    for (int h = 0; h <= 2; h++) {
                        setBlock(w, x + dx, y + h, z - 10, Material.STONE_BRICKS);
                        setBlock(w, x + dx, y + h, z + 10, Material.STONE_BRICKS);
                    }
                }
                for (int dz = -10; dz <= 10; dz++) {
                    for (int h = 0; h <= 2; h++) {
                        setBlock(w, x - 10, y + h, z + dz, Material.STONE_BRICKS);
                        setBlock(w, x + 10, y + h, z + dz, Material.STONE_BRICKS);
                    }
                }
                g.spawnA = loc(x - 6, y, z);
                g.spawnB = loc(x + 6, y, z);
                break;
            case SNOWBALL:
                fill(w, x - 12, y, z - 12, x + 12, y + 5, z + 12, Material.AIR);
                fill(w, x - 10, y - 1, z - 10, x + 10, y - 1, z + 10, Material.SNOW_BLOCK);
                for (int dx = -10; dx <= 10; dx++) {
                    for (int h = 0; h <= 2; h++) {
                        setBlock(w, x + dx, y + h, z - 10, Material.PACKED_ICE);
                        setBlock(w, x + dx, y + h, z + 10, Material.PACKED_ICE);
                    }
                }
                for (int dz = -10; dz <= 10; dz++) {
                    for (int h = 0; h <= 2; h++) {
                        setBlock(w, x - 10, y + h, z + dz, Material.PACKED_ICE);
                        setBlock(w, x + 10, y + h, z + dz, Material.PACKED_ICE);
                    }
                }
                g.spawnA = loc(x - 6, y, z);
                g.spawnB = loc(x + 6, y, z);
                break;
            case PARKOUR:
                fill(w, x - 13, y - 1, z - 2, x - 10, y + 1, z + 2, Material.QUARTZ_BLOCK);
                fill(w, x - 13, y + 2, z - 2, x + 28, y + 8, z + 2, Material.AIR);
                for (int i = 1; i <= 16; i++) {
                    int px = x - 10 + i * 2;
                    int pz = z + ((i % 3) - 1);
                    int py = y - 1 + (i / 4);
                    setBlock(w, px, py, pz, Material.QUARTZ_BLOCK);
                    fill(w, px, py + 1, pz, px, py + 4, pz, Material.AIR);
                }
                int fy = y + 3;
                fill(w, x + 24, fy, z - 1, x + 26, fy, z + 1, Material.GOLD_BLOCK);
                fill(w, x + 24, fy + 1, z - 1, x + 26, fy + 5, z + 1, Material.AIR);
                g.parkourX1 = x + 24;
                g.parkourX2 = x + 26;
                g.parkourY = fy;
                g.parkourZ1 = z - 1;
                g.parkourZ2 = z + 1;
                g.spawnA = loc(x - 11, y, z);
                g.spawnB = loc(x - 11, y, z);
                break;
            case PROP_HUNT:
                fill(w, x - 12, y, z - 12, x + 12, y + 5, z + 12, Material.AIR);
                fill(w, x - 10, y - 1, z - 10, x + 10, y - 1, z + 10, Material.GRASS_BLOCK);
                Material[] props = new Material[] {Material.HAY_BLOCK, Material.OAK_LEAVES, Material.OAK_PLANKS,
                        Material.MOSS_BLOCK, Material.OAK_LOG};
                int pi = 0;
                for (int px = -8; px <= 8; px += 4) {
                    for (int pz = -8; pz <= 8; pz += 4) {
                        if (Math.abs(px) <= 2 && Math.abs(pz) <= 2) {
                            continue;
                        }
                        Material pm = props[pi % props.length];
                        setBlock(w, x + px, y, z + pz, pm);
                        if (pi % 3 == 0) {
                            setBlock(w, x + px, y + 1, z + pz, pm);
                        }
                        pi++;
                    }
                }
                g.spawnA = loc(x, y, z);
                g.spawnB = loc(x, y, z + 3);
                break;
            case WALLS:
                fill(w, x - 14, y, z - 10, x + 14, y + 5, z + 10, Material.AIR);
                fill(w, x - 12, y - 1, z - 8, x + 12, y - 1, z + 8, Material.GRASS_BLOCK);
                for (int wz = -8; wz <= 8; wz++) {
                    for (int h = 0; h <= 4; h++) {
                        setBlock(w, x, y + h, z + wz, Material.STONE_BRICKS);
                    }
                }
                for (int wx = -12; wx <= 12; wx++) {
                    for (int h = 0; h <= 3; h++) {
                        setBlock(w, x + wx, y + h, z - 8, Material.STONE_BRICKS);
                        setBlock(w, x + wx, y + h, z + 8, Material.STONE_BRICKS);
                    }
                }
                for (int wz = -8; wz <= 8; wz++) {
                    for (int h = 0; h <= 3; h++) {
                        setBlock(w, x - 12, y + h, z + wz, Material.STONE_BRICKS);
                        setBlock(w, x + 12, y + h, z + wz, Material.STONE_BRICKS);
                    }
                }
                g.spawnA = loc(x - 9, y, z);
                g.spawnB = loc(x + 9, y, z);
                break;
            case BLOCK_PARTY:
                fill(w, x - 8, y, z - 8, x + 8, y + 5, z + 8, Material.AIR);
                int ox = x - 3, oz = z - 3;
                for (int row = 0; row < 3; row++) {
                    for (int col = 0; col < 3; col++) {
                        Material cm = PARTY_COLORS[row * 3 + col];
                        fill(w, ox + col * 2, y - 1, oz + row * 2, ox + col * 2 + 1, y - 1, oz + row * 2 + 1, cm);
                    }
                }
                g.spawnA = loc(x, y, z);
                g.spawnB = loc(x, y, z);
                break;
            case BED_WARS:
                fill(w, x - 19, y, z - 8, x + 19, y + 6, z + 8, Material.AIR);
                fill(w, x - 16, y - 1, z - 4, x - 8, y - 1, z + 4, Material.STONE);
                fill(w, x + 8, y - 1, z - 4, x + 16, y - 1, z + 4, Material.STONE);
                fill(w, x - 8, y - 1, z - 1, x + 8, y - 1, z + 1, Material.STONE);
                placeBed(w, x - 12, y, z, Material.RED_BED, BlockFace.EAST);
                placeBed(w, x + 12, y, z, Material.BLUE_BED, BlockFace.WEST);
                g.spawnA = loc(x - 12, y, z + 3);
                g.spawnB = loc(x + 12, y, z + 3);
                break;
            case BAKE_CAKE:
                fill(w, x - 15, y, z - 11, x + 15, y + 5, z + 11, Material.AIR);
                fill(w, x - 13, y - 1, z - 9, x + 13, y - 1, z + 9, Material.GRASS_BLOCK);
                setBlock(w, x - 8, y, z, Material.CRAFTING_TABLE);
                setBlock(w, x + 8, y, z, Material.CRAFTING_TABLE);
                int[][] spos = new int[][] {{-2, -4}, {2, -4}, {-2, 4}, {2, 4}};
                for (int i = 0; i < 4; i++) {
                    int sx = x + spos[i][0], sz = z + spos[i][1];
                    setBlock(w, sx, y, sz, STATION_BLOCKS[i]);
                    stationIngredient.put(locationKey(new Location(w, sx, y, sz)), Integer.valueOf(i));
                }
                g.bakeTables.put(Integer.valueOf(0), locationKey(new Location(w, x - 8, y, z)));
                g.bakeTables.put(Integer.valueOf(1), locationKey(new Location(w, x + 8, y, z)));
                g.bakeDone.put(Integer.valueOf(0), Boolean.FALSE);
                g.bakeDone.put(Integer.valueOf(1), Boolean.FALSE);
                g.spawnA = loc(x - 8, y, z + 3);
                g.spawnB = loc(x + 8, y, z + 3);
                break;
            default:
                g.spawnA = loc(x, y, z);
                g.spawnB = loc(x, y, z);
                break;
        }
    }

    private void setArchBase(Game g) {
        World w = g.world;
        int x = g.cx, y = g.ay, z = g.cz;
        for (int dx = -24; dx <= 24; dx += 16) {
            for (int dz = -24; dz <= 24; dz += 16) {
                safeChunk(w, x + dx, z + dz);
            }
        }
    }

    private void startGame(final ArcadeType type, List<Player> input) {
        World w = Bukkit.getWorld(arenaWorldName);
        if (w == null) {
            w = Bukkit.getWorlds().get(0);
        }
        if (w == null) {
            for (Player p : input) {
                msg(p, ChatColor.RED + "没有可用世界，无法开始小游戏。");
            }
            return;
        }
        final Game g = new Game();
        g.id = nextGameId++;
        g.type = type;
        g.world = w;
        int[] c = arenaCenter(type);
        g.cx = c[0];
        g.ay = c[1];
        g.cz = c[2];
        if (type == ArcadeType.CHAT_GAMES) {
            g.spawnA = loc(g.cx, g.ay, g.cz);
            g.spawnB = g.spawnA;
        } else {
            buildArena(g);
        }

        int idx = 0;
        for (Player p : input) {
            if (p == null || !p.isOnline() || playerGame.containsKey(p.getUniqueId())) {
                continue;
            }
            UUID id = p.getUniqueId();
            if (type == ArcadeType.CHAT_GAMES) {
                g.players.add(id);
                g.team.put(id, Integer.valueOf(0));
                g.lives.put(id, Integer.valueOf(3));
                g.scores.put(id, Integer.valueOf(0));
                continue;
            }
            g.snaps.put(id, snapshot(p));
            g.players.add(id);
            int team = idx % 2;
            g.team.put(id, Integer.valueOf(team));
            g.lives.put(id, Integer.valueOf(3));
            g.scores.put(id, Integer.valueOf(0));
            Location sp = team == 0 ? g.spawnA.clone() : g.spawnB.clone();
            sp = sp.add((idx / 2) * 1.5, 0, 0);
            preparePlayer(p, sp);
            idx++;
        }
        if (g.players.isEmpty()) {
            return;
        }
        games.put(g.id, g);
        for (UUID id : g.players) {
            playerGame.put(id, g);
        }
        // 对战类单人或人数不足时补机器人
        boolean needBot = (type == ArcadeType.TNT_RUN || type == ArcadeType.TNT_TAG || type == ArcadeType.SPLEEF
                || type == ArcadeType.SPLEGG || type == ArcadeType.SUMO || type == ArcadeType.OITC
                || type == ArcadeType.SNOWBALL || type == ArcadeType.BED_WARS || type == ArcadeType.WALLS)
                && g.players.size() == 1;
        if (needBot) {
            String botName = type == ArcadeType.BED_WARS ? "蓝队机器人" : "机器人";
            double hp = type == ArcadeType.BED_WARS ? 14.0 : (type == ArcadeType.WALLS ? 16.0 : 20.0);
            double spd = type == ArcadeType.WALLS ? 0.24 : (type == ArcadeType.BED_WARS ? 0.22 : 0.24);
            double atk = type == ArcadeType.BED_WARS ? 2.0 : (type == ArcadeType.WALLS ? 4.0 : 1.0);
            Location bsp = g.spawnB.clone().add(0.5, 0, 0.5);
            UUID botId = spawnBot(g, bsp, botName, 1, hp, spd, atk);
            g.team.put(botId, Integer.valueOf(1));
        }
        // 聊天抢答不传送到场地
        if (type == ArcadeType.CHAT_GAMES) {
            startChatGame(g);
            return;
        }
        // 场景初始化与装备
        initGame(g);
        g.task = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickGame(g);
            }
        }, 2L, 2L);
    }

    private Snapshot snapshot(Player p) {
        Snapshot s = new Snapshot();
        s.loc = p.getLocation().clone();
        s.mode = p.getGameMode();
        s.contents = p.getInventory().getContents().clone();
        s.armor = p.getInventory().getArmorContents().clone();
        s.health = p.getHealth();
        s.food = p.getFoodLevel();
        s.exp = p.getExp();
        s.level = p.getLevel();
        return s;
    }

    private void preparePlayer(Player p, Location sp) {
        p.closeInventory();
        for (PotionEffect ef : new ArrayList<PotionEffect>(p.getActivePotionEffects())) {
            p.removePotionEffect(ef.getType());
        }
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(maxHealth(p));
        p.setFoodLevel(20);
        p.setExp(0);
        p.setLevel(0);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.teleport(sp);
    }

    private double maxHealth(LivingEntity e) {
        try {
            AttributeInstance ai = e.getAttribute(Attribute.GENERIC_MAX_HEALTH);
            if (ai != null) {
                return ai.getValue();
            }
        } catch (Throwable ignored) {
        }
        return 20.0;
    }

    private void restorePlayer(Player p, Snapshot s) {
        if (p == null || s == null) {
            return;
        }
        try {
            if (p.isDead()) {
                p.spigot().respawn();
            }
            p.closeInventory();
            for (PotionEffect ef : new ArrayList<PotionEffect>(p.getActivePotionEffects())) {
                p.removePotionEffect(ef.getType());
            }
            p.getInventory().clear();
            p.getInventory().setContents(s.contents);
            p.getInventory().setArmorContents(s.armor);
            p.setGameMode(s.mode);
            p.teleport(s.loc);
            double mh = maxHealth(p);
            p.setHealth(Math.min(mh, Math.max(1.0, s.health)));
            p.setFoodLevel(s.food);
            p.setExp(s.exp);
            p.setLevel(s.level);
            p.setFireTicks(0);
            p.setFallDistance(0);
        } catch (Throwable ignored) {
        }
    }

    private UUID spawnBot(Game g, Location loc, String name, int team, double health, double speed, double attack) {
        Vindicator v = g.world.spawn(loc, Vindicator.class);
        v.setCustomName(ChatColor.BLUE + name);
        v.setCustomNameVisible(true);
        v.setPersistent(false);
        try {
            v.setRemoveWhenFarAway(false);
        } catch (Throwable ignored) {
        }
        AttributeInstance mh = v.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        if (mh != null) {
            mh.setBaseValue(health);
        }
        v.setHealth(health);
        AttributeInstance ms = v.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (ms != null) {
            ms.setBaseValue(speed);
        }
        AttributeInstance ma = v.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE);
        if (ma != null) {
            ma.setBaseValue(attack);
        }
        if (v.getEquipment() != null) {
            v.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
            v.getEquipment().setItemInMainHandDropChance(0f);
            v.getEquipment().setHelmetDropChance(0f);
            v.getEquipment().setChestplateDropChance(0f);
            v.getEquipment().setLeggingsDropChance(0f);
            v.getEquipment().setBootsDropChance(0f);
        }
        UUID id = v.getUniqueId();
        g.bots.add(id);
        g.team.put(id, Integer.valueOf(team));
        g.botNames.put(id, name);
        g.lives.put(id, Integer.valueOf(3));
        botGame.put(id, g);
        botTeam.put(id, Integer.valueOf(team));
        return id;
    }

    private void giveKit(Game g, Player p) {
        Material[] armor = new Material[4];
        switch (g.type) {
            case SPLEEF: {
                ItemStack sh = new ItemStack(Material.DIAMOND_SHOVEL);
                org.bukkit.enchantments.Enchantment eff = ench("efficiency", "DIG_SPEED");
                org.bukkit.enchantments.Enchantment unb = ench("unbreaking", "DURABILITY");
                if (eff != null) sh.addUnsafeEnchantment(eff, 3);
                if (unb != null) sh.addUnsafeEnchantment(unb, 2);
                p.getInventory().addItem(sh);
                break;
            }
            case SUMO: {
                ItemStack st = new ItemStack(Material.STICK);
                st.addUnsafeEnchantment(Enchantment.KNOCKBACK, 2);
                p.getInventory().addItem(st);
                break;
            }
            case OITC: {
                p.getInventory().addItem(new ItemStack(Material.BOW));
                p.getInventory().addItem(new ItemStack(Material.ARROW, 1));
                break;
            }
            case SNOWBALL: {
                p.getInventory().addItem(new ItemStack(Material.SNOWBALL, 64));
                break;
            }
            case SPLEGG: {
                p.getInventory().addItem(new ItemStack(Material.EGG, 1));
                break;
            }
            case WALLS: {
                p.getInventory().addItem(new ItemStack(Material.IRON_SWORD));
                p.getInventory().addItem(new ItemStack(Material.BOW));
                p.getInventory().addItem(new ItemStack(Material.ARROW, 16));
                armor[3] = Material.IRON_HELMET;
                armor[2] = Material.IRON_CHESTPLATE;
                armor[1] = Material.IRON_LEGGINGS;
                armor[0] = Material.IRON_BOOTS;
                break;
            }
            case BED_WARS: {
                giveBedKit(g, p);
                break;
            }
            default:
                break;
        }
        if (armor[0] != null) {
            p.getInventory().setBoots(new ItemStack(armor[0]));
            p.getInventory().setLeggings(new ItemStack(armor[1]));
            p.getInventory().setChestplate(new ItemStack(armor[2]));
            p.getInventory().setHelmet(new ItemStack(armor[3]));
        }
    }

    private void giveBedKit(Game g, Player p) {
        int team = g.team.get(p.getUniqueId()) == null ? 0 : g.team.get(p.getUniqueId()).intValue();
        ItemStack sword = new ItemStack(Material.STONE_SWORD);
        p.getInventory().addItem(sword);
        p.getInventory().addItem(new ItemStack(Material.LEATHER_CHESTPLATE));
        p.getInventory().addItem(new ItemStack(Material.LEATHER_LEGGINGS));
        p.getInventory().addItem(new ItemStack(Material.LEATHER_BOOTS));
        p.getInventory().addItem(new ItemStack(team == 0 ? Material.RED_WOOL : Material.BLUE_WOOL, 16));
    }

    private UUID entityUuidOf(String name, List<UUID> candidates) {
        for (UUID id : candidates) {
            Entity e = Bukkit.getEntity(id);
            if (e != null && name.equals(e.getCustomName())) {
                return id;
            }
        }
        return null;
    }

    private Entity entityOf(UUID id) {
        try {
            return Bukkit.getEntity(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String nameOf(Game g, UUID id) {
        if (id == null) {
            return "无人";
        }
        if (g != null && g.botNames.containsKey(id)) {
            return g.botNames.get(id);
        }
        Player p = Bukkit.getPlayer(id);
        return p != null ? p.getName() : "玩家";
    }

    private boolean entityAlive(UUID id) {
        Entity e = entityOf(id);
        if (e == null || e.isDead()) {
            return false;
        }
        if (e instanceof Player) {
            return ((Player) e).isOnline();
        }
        return e.isValid();
    }

    private boolean participantAlive(Game g, UUID id) {
        return !g.eliminated.contains(id) && entityAlive(id);
    }

    private List<UUID> allParticipants(Game g) {
        List<UUID> list = new ArrayList<UUID>(g.players);
        list.addAll(g.bots);
        return list;
    }

    private List<UUID> alivePlayers(Game g) {
        List<UUID> out = new ArrayList<UUID>();
        for (UUID id : g.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !p.isDead() && !g.eliminated.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private List<UUID> aliveBots(Game g) {
        List<UUID> out = new ArrayList<UUID>();
        for (UUID id : g.bots) {
            if (!g.eliminated.contains(id) && entityAlive(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private boolean teamHas(Game g, int team) {
        for (Map.Entry<UUID, Integer> e : new ArrayList<Map.Entry<UUID, Integer>>(g.team.entrySet())) {
            if (e.getValue().intValue() == team && !g.eliminated.contains(e.getKey())) {
                return true;
            }
        }
        return false;
    }

    private int colorIndex(Material m) {
        for (int i = 0; i < PARTY_COLORS.length; i++) {
            if (PARTY_COLORS[i] == m) {
                return i;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------ 游戏初始化
    private void initGame(Game g) {
        for (UUID id : g.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                giveKit(g, p);
            }
        }
        switch (g.type) {
            case TNT_TAG: {
                List<UUID> all = allParticipants(g);
                if (!all.isEmpty()) {
                    setTagHolder(g, all.get(random.nextInt(all.size())));
                }
                broadcast(g, ChatColor.YELLOW + "TNT 追猎开始！拿着 TNT 的人 30 秒内必须把炸弹碰到对手身上。");
                break;
            }
            case TNT_RUN:
                broadcast(g, ChatColor.YELLOW + "TNT 跑酷开始！每 0.5 秒脚下的砂岩就会消失，别停下来！");
                break;
            case SPLEEF:
                broadcast(g, ChatColor.YELLOW + "挖雪球开始！用钻石铲挖掉对手脚下的雪块，掉下去就淘汰。");
                break;
            case SPLEGG:
                broadcast(g, ChatColor.YELLOW + "雪球炮开始！右键无限发射鸡蛋，打掉对手脚下的雪块。");
                break;
            case SUMO:
                broadcast(g, ChatColor.YELLOW + "相扑开始！用击退棒把对手推下圆形擂台。");
                break;
            case OITC:
                broadcast(g, ChatColor.YELLOW + "一箭封喉开始！每人 3 条命，箭命中对手扣 1 条命。");
                break;
            case SNOWBALL:
                broadcast(g, ChatColor.YELLOW + "雪球混战开始！雪球命中对手扣 1 条命，每人 3 条命。");
                break;
            case PARKOUR:
                broadcast(g, ChatColor.YELLOW + "跑酷竞速开始！沿着石英方块一路跳到终点金块平台。");
                break;
            case PROP_HUNT: {
                for (UUID id : g.players) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 20 * 120, 1, true, false));
                    }
                }
                spawnBot(g, new Location(g.world, g.cx + 2.5, g.ay, g.cz + 2.5), "猎人", 2, 100.0, 0.18, 1.0);
                spawnBot(g, new Location(g.world, g.cx - 2.5, g.ay, g.cz - 2.5), "猎人", 2, 100.0, 0.18, 1.0);
                broadcast(g, ChatColor.YELLOW + "躲猫猫开始！你已隐身，利用方块堆躲避 2 名猎人，坚持 45 秒获胜。");
                break;
            }
            case WALLS:
                broadcast(g, ChatColor.YELLOW + "城墙战役开始！8 秒后中间城墙落下，击败蓝队！");
                break;
            case BLOCK_PARTY:
                g.round = 0;
                g.stage = 0;
                g.nextRound = g.ticks + 30;
                broadcast(g, ChatColor.YELLOW + "颜色派对开始！每轮会喊出一种颜色，4 秒内站到对应颜色方块上，共 6 轮。");
                break;
            case BED_WARS:
                broadcast(g, ChatColor.YELLOW + "起床战争开始！保护自己的床，用羊毛搭桥去拆对方的床并击败对手。");
                break;
            case BAKE_CAKE:
                broadcast(g, ChatColor.YELLOW + "做蛋糕开始！右键 4 个食材台收集 牛奶/糖/鸡蛋/小麦，再回自己颜色的工作台合成蛋糕。");
                break;
            default:
                break;
        }
    }

    private void setTagHolder(Game g, UUID newId) {
        if (g.tagHolder != null) {
            Entity old = entityOf(g.tagHolder);
            if (old instanceof Player) {
                ((Player) old).getInventory().setItemInMainHand(null);
            } else if (old instanceof LivingEntity && g.botNames.containsKey(g.tagHolder)) {
                ((LivingEntity) old).setCustomName(ChatColor.BLUE + g.botNames.get(g.tagHolder));
            }
        }
        g.tagHolder = newId;
        g.tagEndTick = g.ticks + 300;
        Entity ne = entityOf(newId);
        if (ne instanceof Player) {
            Player np = (Player) ne;
            np.getInventory().setItemInMainHand(new ItemStack(Material.TNT));
            np.playSound(np.getLocation(), Sound.ENTITY_TNT_PRIMED, 0.8f, 1.0f);
        } else if (ne instanceof LivingEntity && g.botNames.containsKey(newId)) {
            ((LivingEntity) ne).setCustomName(ChatColor.RED + g.botNames.get(newId) + " [TNT]");
        }
        broadcast(g, ChatColor.YELLOW + "TNT 传到了 " + ChatColor.RED + nameOf(g, newId) + ChatColor.YELLOW + " 手里！30 秒内传给对手！");
    }

    // ------------------------------------------------------------ 游戏主循环
    private void tickGame(Game g) {
        if (g.ended) {
            return;
        }
        g.ticks++;
        if (g.ticks > 2400 && g.type != ArcadeType.CHAT_GAMES) {
            finishWinners(g, new ArrayList<UUID>(), "时间到，本局结束", false, null);
            return;
        }
        switch (g.type) {
            case TNT_RUN: tickTntRun(g); break;
            case TNT_TAG: tickTntTag(g); break;
            case SPLEEF:
            case SPLEGG: tickSpleef(g); break;
            case SUMO: tickSumo(g); break;
            case OITC:
            case SNOWBALL: tickProjectileGame(g); break;
            case PARKOUR: tickParkour(g); break;
            case PROP_HUNT: tickPropHunt(g); break;
            case WALLS: tickWalls(g); break;
            case BLOCK_PARTY: tickBlockParty(g); break;
            case BED_WARS: tickBedWars(g); break;
            case BAKE_CAKE:
                if (g.ticks > 1800) {
                    finishWinners(g, new ArrayList<UUID>(), "做蛋糕超时，本局结束", false, null);
                }
                break;
            case CHAT_GAMES: tickChat(g); break;
            default: break;
        }
    }

    private void tickTntRun(Game g) {
        if (g.ticks % 5 != 0) {
            return;
        }
        for (UUID id : allParticipants(g)) {
            if (g.eliminated.contains(id)) {
                continue;
            }
            Entity e = entityOf(id);
            if (e == null || (e instanceof Player && ((Player) e).isDead())) {
                continue;
            }
            Location l = e.getLocation();
            if (l.getY() < g.ay - 5 || Math.abs(l.getBlockX() - g.cx) > 8 || Math.abs(l.getBlockZ() - g.cz) > 8) {
                eliminateAny(g, id, "掉下平台");
                if (g.ended) return;
                continue;
            }
            Block b = l.clone().subtract(0, 1, 0).getBlock();
            if (b.getType() == Material.SANDSTONE) {
                b.setType(Material.AIR, false);
                g.world.playSound(b.getLocation(), Sound.BLOCK_STONE_BREAK, 0.4f, 1.3f);
            }
        }
        checkEnd(g);
    }

    private void tickTntTag(Game g) {
        if (g.ticks % 5 == 0) {
            for (UUID id : allParticipants(g)) {
                if (g.eliminated.contains(id)) continue;
                Entity e = entityOf(id);
                if (e == null) continue;
                if (e.getLocation().getY() < g.ay - 5 || Math.abs(e.getLocation().getBlockX() - g.cx) > 10
                        || Math.abs(e.getLocation().getBlockZ() - g.cz) > 10) {
                    eliminateAny(g, id, "掉下平台");
                    if (g.ended) return;
                }
            }
        }
        if (g.tagHolder == null || g.eliminated.contains(g.tagHolder) || !entityAlive(g.tagHolder)) {
            List<UUID> cand = new ArrayList<UUID>();
            for (UUID id : allParticipants(g)) {
                if (participantAlive(g, id)) cand.add(id);
            }
            if (cand.isEmpty()) {
                checkEnd(g);
                return;
            }
            setTagHolder(g, cand.get(random.nextInt(cand.size())));
        }
        if (g.ticks % 2 == 0) {
            Entity holder = entityOf(g.tagHolder);
            if (holder != null) {
                Location hl = holder.getLocation();
                for (UUID other : allParticipants(g)) {
                    if (other.equals(g.tagHolder) || !participantAlive(g, other)) continue;
                    Entity oe = entityOf(other);
                    if (oe != null && oe.getWorld() == hl.getWorld() && oe.getLocation().distanceSquared(hl) <= 6.25) {
                        setTagHolder(g, other);
                        break;
                    }
                }
            }
        }
        if (g.ticks >= g.tagEndTick) {
            UUID boom = g.tagHolder;
            Entity holder = entityOf(boom);
            Location hl = holder != null ? holder.getLocation() : new Location(g.world, g.cx, g.ay, g.cz);
            g.world.spawnParticle(particle("EXPLOSION_EMITTER", "EXPLOSION_LARGE", "EXPLOSION_HUGE"), hl, 1);
            g.world.playSound(hl, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.0f);
            broadcast(g, ChatColor.RED + "炸弹爆炸！" + nameOf(g, boom) + " 被淘汰！");
            eliminateAny(g, boom, "被炸弹炸飞");
            if (!g.ended) {
                List<UUID> cand = new ArrayList<UUID>();
                for (UUID id : allParticipants(g)) {
                    if (participantAlive(g, id)) cand.add(id);
                }
                if (cand.isEmpty()) {
                    checkEnd(g);
                } else {
                    setTagHolder(g, cand.get(random.nextInt(cand.size())));
                }
            }
        }
        if (g.ticks % 20 == 0) {
            targetBotsOnNearestPlayer(g);
        }
    }

    private void tickSpleef(Game g) {
        if (g.ticks % 5 != 0) {
            return;
        }
        for (UUID id : allParticipants(g)) {
            if (g.eliminated.contains(id)) continue;
            Entity e = entityOf(id);
            if (e == null) continue;
            Location l = e.getLocation();
            if (l.getY() < g.ay - 5 || Math.abs(l.getBlockX() - g.cx) > 7 || Math.abs(l.getBlockZ() - g.cz) > 7) {
                eliminateAny(g, id, "掉下雪地");
                if (g.ended) return;
            }
        }
        if (g.ticks % 20 == 0) {
            targetBotsOnNearestPlayer(g);
        }
        checkEnd(g);
    }

    private void tickSumo(Game g) {
        if (g.ticks % 5 != 0) {
            return;
        }
        for (UUID id : allParticipants(g)) {
            if (g.eliminated.contains(id)) continue;
            Entity e = entityOf(id);
            if (e == null) continue;
            Location l = e.getLocation();
            double dist = Math.sqrt((l.getX() - (g.cx + 0.5)) * (l.getX() - (g.cx + 0.5))
                    + (l.getZ() - (g.cz + 0.5)) * (l.getZ() - (g.cz + 0.5)));
            if (l.getY() < g.ay - 4 || dist > 9.5) {
                eliminateAny(g, id, "被推下擂台");
                if (g.ended) return;
            }
        }
        if (g.ticks % 20 == 0) {
            targetBotsOnNearestPlayer(g);
        }
        checkEnd(g);
    }

    private void tickProjectileGame(Game g) {
        if (g.ticks % 10 != 0) {
            return;
        }
        for (UUID id : alivePlayers(g)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (g.type == ArcadeType.OITC) {
                if (!p.getInventory().contains(Material.BOW)) {
                    p.getInventory().addItem(new ItemStack(Material.BOW));
                }
                if (!p.getInventory().contains(Material.ARROW)) {
                    p.getInventory().addItem(new ItemStack(Material.ARROW, 1));
                }
            } else if (g.type == ArcadeType.SNOWBALL) {
                int count = 0;
                for (ItemStack it : p.getInventory().getContents()) {
                    if (it != null && it.getType() == Material.SNOWBALL) {
                        count += it.getAmount();
                    }
                }
                if (count < 8) {
                    p.getInventory().addItem(new ItemStack(Material.SNOWBALL, 16));
                }
            }
            if (p.getLocation().getY() < g.ay - 4) {
                p.setHealth(0.0);
            }
        }
        for (UUID botId : aliveBots(g)) {
            Entity e = entityOf(botId);
            if (e != null && e.getLocation().getY() < g.ay - 4) {
                eliminateBot(g, botId, "掉下场地");
                if (g.ended) return;
            }
        }
        targetBotsOnNearestPlayer(g);
        checkEnd(g);
    }

    private void targetBotsOnNearestPlayer(Game g) {
        List<UUID> players = alivePlayers(g);
        for (UUID botId : aliveBots(g)) {
            Entity e = entityOf(botId);
            if (!(e instanceof LivingEntity)) continue;
            Player nearest = null;
            double best = Double.MAX_VALUE;
            for (UUID pid : players) {
                Player p = Bukkit.getPlayer(pid);
                if (p == null || p.getWorld() != e.getWorld()) continue;
                if (g.type == ArcadeType.BED_WARS || g.type == ArcadeType.WALLS) {
                    Integer bt = g.team.get(botId), pt = g.team.get(pid);
                    if (bt != null && bt.equals(pt)) continue;
                }
                double d = p.getLocation().distanceSquared(e.getLocation());
                if (d < best) {
                    best = d;
                    nearest = p;
                }
            }
            try {
                ((Mob) e).setTarget(nearest);
            } catch (Throwable ignored) {
            }
        }
    }

    private void tickParkour(Game g) {
        if (g.ticks % 5 != 0) {
            return;
        }
        for (UUID id : g.players) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead() || g.eliminated.contains(id)) continue;
            Location l = p.getLocation();
            if (l.getY() < g.ay - 6) {
                p.teleport(g.spawnA);
                p.setFallDistance(0);
                msg(p, ChatColor.YELLOW + "掉下去了，已送回跑酷起点。");
                continue;
            }
            Block below = l.clone().subtract(0, 1, 0).getBlock();
            if (below.getType() == Material.GOLD_BLOCK && l.getBlockX() >= g.parkourX1 && l.getBlockX() <= g.parkourX2
                    && l.getBlockZ() >= g.parkourZ1 && l.getBlockZ() <= g.parkourZ2) {
                double sec = g.ticks / 10.0;
                List<UUID> winners = new ArrayList<UUID>();
                winners.add(id);
                finishWinners(g, winners, "跑酷第一名！用时 " + String.format(Locale.ROOT, "%.1f", sec) + " 秒", true, null);
                return;
            }
        }
    }

    private void tickPropHunt(Game g) {
        if (g.ticks % 10 != 0) {
            return;
        }
        List<UUID> hiders = alivePlayers(g);
        if (hiders.isEmpty()) {
            finishWinners(g, new ArrayList<UUID>(), "猎人抓住了所有玩家", false, "猎人");
            return;
        }
        if (g.ticks >= 450) {
            finishWinners(g, hiders, "成功躲过猎人 45 秒", true, null);
            return;
        }
        for (UUID id : hiders) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 20 * 120, 1, true, false));
            }
        }
        List<UUID> hunters = aliveBots(g);
        for (UUID bid : hunters) {
            Entity be = entityOf(bid);
            if (!(be instanceof Mob)) continue;
            Mob hunter = (Mob) be;
            Player nearest = null;
            double best = 36.0;
            for (UUID pid : hiders) {
                Player p = Bukkit.getPlayer(pid);
                if (p == null) continue;
                double d = p.getLocation().distanceSquared(hunter.getLocation());
                if (d < best) {
                    best = d;
                    nearest = p;
                }
            }
            try {
                hunter.setTarget(nearest);
            } catch (Throwable ignored) {
            }
        }
        for (UUID pid : new ArrayList<UUID>(hiders)) {
            Player p = Bukkit.getPlayer(pid);
            if (p == null) continue;
            for (UUID bid : hunters) {
                Entity be = entityOf(bid);
                if (be == null) continue;
                if (be.getLocation().distanceSquared(p.getLocation()) <= 5.29) {
                    eliminate(g, pid, "被猎人抓住了");
                    if (g.ended) return;
                    makeSpectator(g, p);
                    break;
                }
            }
        }
        if (g.ticks % 50 == 0) {
            broadcast(g, ChatColor.AQUA + "躲猫猫：" + ChatColor.YELLOW + "坚持住！剩余 " + Math.max(0, 45 - g.ticks / 10) + " 秒");
        }
    }

    private void tickWalls(Game g) {
        if (!g.prepDone) {
            if (g.ticks < 80) {
                if (g.ticks % 10 == 0) {
                    broadcast(g, ChatColor.YELLOW + "城墙将在 " + (8 - g.ticks / 10) + " 秒后落下……");
                }
                return;
            }
            g.prepDone = true;
            fill(g.world, g.cx, g.ay, g.cz - 8, g.cx, g.ay + 4, g.cz + 8, Material.AIR);
            broadcast(g, ChatColor.RED + "" + ChatColor.BOLD + "城墙落下！战斗开始！");
            g.world.playSound(new Location(g.world, g.cx + 0.5, g.ay + 1, g.cz + 0.5), Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.2f);
            for (UUID id : g.players) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) title(p, ChatColor.RED + "城墙落下！", ChatColor.YELLOW + "击败对方队伍");
            }
        }
        if (g.ticks % 10 == 0) {
            for (UUID id : new ArrayList<UUID>(g.players)) {
                if (g.eliminated.contains(id)) continue;
                Player p = Bukkit.getPlayer(id);
                if (p != null && !p.isDead() && p.getLocation().getY() < g.ay - 8) {
                    p.setHealth(0.0);
                }
            }
            for (UUID bid : new ArrayList<UUID>(g.bots)) {
                if (g.eliminated.contains(bid)) continue;
                Entity be = entityOf(bid);
                if (be != null && be.getLocation().getY() < g.ay - 8) {
                    eliminateBot(g, bid, "掉下城墙");
                    if (g.ended) return;
                }
            }
            targetBotsOnNearestPlayer(g);
            checkEnd(g);
        }
    }

    private void tickBlockParty(Game g) {
        if (g.ticks < g.nextRound) {
            return;
        }
        if (g.stage == 0) {
            int ci = random.nextInt(PARTY_COLORS.length);
            g.calledColor = PARTY_COLORS[ci];
            g.stage = 1;
            g.nextRound = g.ticks + 40;
            broadcast(g, ChatColor.YELLOW + "颜色派对：快站到 " + ChatColor.BOLD + PARTY_NAMES[ci] + ChatColor.YELLOW + " 方块上！");
            for (UUID id : alivePlayers(g)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    title(p, ChatColor.GOLD + "" + ChatColor.BOLD + PARTY_NAMES[ci], ChatColor.GRAY + "4 秒内站到对应颜色方块上！");
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.9f, 1.4f);
                }
            }
        } else {
            g.stage = 0;
            g.round++;
            Material called = g.calledColor;
            int ci = colorIndex(called);
            for (UUID id : new ArrayList<UUID>(alivePlayers(g))) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) continue;
                Block below = p.getLocation().subtract(0, 1, 0).getBlock();
                if (below.getType() != called) {
                    eliminate(g, id, "没站到" + PARTY_NAMES[ci] + "方块上");
                    if (g.ended) return;
                    makeSpectator(g, p);
                }
            }
            if (g.round >= 6) {
                List<UUID> survivors = alivePlayers(g);
                if (!survivors.isEmpty()) {
                    finishWinners(g, survivors, "完成 6 轮颜色派对", true, null);
                } else {
                    finishWinners(g, new ArrayList<UUID>(), "颜色派对结束", false, null);
                }
                return;
            }
            g.nextRound = g.ticks + 30;
            broadcast(g, ChatColor.AQUA + "第 " + g.round + " / 6 轮结束，存活 " + alivePlayers(g).size() + " 人，3 秒后下一轮。");
        }
    }

    private void tickBedWars(Game g) {
        if (!g.prepDone) {
            if (g.ticks < 30) {
                if (g.ticks % 10 == 0) {
                    broadcast(g, ChatColor.YELLOW + "起床战争准备中：" + (3 - g.ticks / 10) + " 秒后开战……");
                }
                return;
            }
            g.prepDone = true;
            broadcast(g, ChatColor.RED + "" + ChatColor.BOLD + "起床战争开始！保护自己的床，拆掉对方床并击败对手！");
            for (UUID id : g.players) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) title(p, ChatColor.GOLD + "起床战争开始", ChatColor.YELLOW + "保护床 · 拆对方床 · 击败对手");
            }
        }
        if (g.ticks % 10 != 0) {
            return;
        }
        for (UUID id : new ArrayList<UUID>(g.players)) {
            if (g.eliminated.contains(id)) continue;
            Player p = Bukkit.getPlayer(id);
            if (p != null && !p.isDead() && p.getLocation().getY() < g.ay - 8) {
                p.setHealth(0.0);
            }
        }
        for (UUID bid : new ArrayList<UUID>(g.bots)) {
            if (g.eliminated.contains(bid)) continue;
            Entity be = entityOf(bid);
            if (be != null && be.getLocation().getY() < g.ay - 8) {
                if (g.blueBedAlive) {
                    scheduleBedBotRespawn(g, bid);
                } else {
                    eliminateBot(g, bid, "掉进虚空");
                }
                if (g.ended) return;
            }
        }
        targetBotsOnNearestPlayer(g);
        checkEnd(g);
    }

    // ------------------------------------------------------------ 聊天抢答
    private void startChatGame(List<Player> ps) {
        Game g = new Game();
        g.id = nextGameId++;
        g.type = ArcadeType.CHAT_GAMES;
        g.world = Bukkit.getWorlds().get(0);
        g.cx = baseX; g.ay = baseY; g.cz = baseZ;
        for (Player p : ps) {
            if (p == null || !p.isOnline() || playerGame.containsKey(p.getUniqueId())) continue;
            g.players.add(p.getUniqueId());
            g.team.put(p.getUniqueId(), Integer.valueOf(0));
            g.scores.put(p.getUniqueId(), Integer.valueOf(0));
        }
        if (g.players.isEmpty()) return;
        games.put(g.id, g);
        for (UUID id : g.players) {
            playerGame.put(id, g);
        }
        startChatSession(g);
    }

    private void startChatGame(Game g) {
        startChatSession(g);
    }

    private void startChatSession(final Game g) {
        g.questionIndex = 0;
        g.answer = null;
        g.nextQuestionTick = g.ticks + 20;
        g.answeredThisQ.clear();
        broadcast(g, ChatColor.YELLOW + "聊天抢答开始！共 3 道题，在聊天栏输入答案，答得最快最准的人获胜。");
        g.task = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickGame(g);
            }
        }, 2L, 2L);
    }

    private void askChatQuestion(Game g) {
        int qi = g.questionIndex % Q_QUESTIONS.length;
        g.answer = Q_ANSWERS[qi];
        g.chatDeadline = g.ticks + 200;
        g.answeredThisQ.clear();
        broadcast(g, ChatColor.GOLD + "[第 " + (g.questionIndex + 1) + " 题] " + ChatColor.WHITE + Q_QUESTIONS[qi]);
        broadcast(g, ChatColor.GRAY + "在聊天栏直接输入答案，20 秒内答对得分，先答对的人拿走本题！");
        for (UUID id : g.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                title(p, ChatColor.GOLD + "第 " + (g.questionIndex + 1) + " 题", ChatColor.WHITE + Q_QUESTIONS[qi]);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.9f, 1.5f);
            }
        }
    }

    private void tickChat(Game g) {
        if (g.ticks % 10 != 0) {
            return;
        }
        if (g.answer == null) {
            if (g.questionIndex >= 3) {
                finishChat(g);
                return;
            }
            if (g.ticks >= g.nextQuestionTick) {
                askChatQuestion(g);
            }
        } else if (g.ticks >= g.chatDeadline) {
            broadcast(g, ChatColor.RED + "时间到！本题答案是：" + ChatColor.YELLOW + g.answer);
            g.answer = null;
            g.questionIndex++;
            g.answeredThisQ.clear();
            g.nextQuestionTick = g.ticks + 30;
            if (g.questionIndex >= 3) {
                finishChat(g);
            }
        }
    }

    private void handleChatCorrect(Game g, Player p) {
        if (g.ended || g.answer == null || g.type != ArcadeType.CHAT_GAMES) {
            return;
        }
        g.answer = null;
        Integer sc = g.scores.get(p.getUniqueId());
        int now = (sc == null ? 0 : sc.intValue()) + 1;
        g.scores.put(p.getUniqueId(), Integer.valueOf(now));
        boolean ok = awardCoins(p.getUniqueId(), 25.0);
        broadcast(g, ChatColor.GREEN + p.getName() + " 答对了！当前 " + now + " 分" + (ok ? "（+25 金币）" : ""));
        g.questionIndex++;
        g.answeredThisQ.clear();
        g.nextQuestionTick = g.ticks + 30;
        if (g.questionIndex >= 3) {
            finishChat(g);
        }
    }

    private void finishChat(Game g) {
        if (g.ended) return;
        int max = 0;
        for (UUID id : g.players) {
            Integer sc = g.scores.get(id);
            if (sc != null && sc.intValue() > max) max = sc.intValue();
        }
        if (max <= 0) {
            finishWinners(g, new ArrayList<UUID>(), "无人答对，抢答结束", false, null);
            return;
        }
        List<UUID> winners = new ArrayList<UUID>();
        for (UUID id : g.players) {
            Integer sc = g.scores.get(id);
            if (sc != null && sc.intValue() == max) winners.add(id);
        }
        finishWinners(g, winners, "聊天抢答结束", true, null);
    }

    // ------------------------------------------------------------ 结束 / 淘汰
    private void setSpectator(Game g, Player p) {
        final Game fg = g;
        final Player fp = p;
        getServer().getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                if (fp == null || !fp.isOnline()) return;
                if (fp.isDead()) {
                    try { fp.spigot().respawn(); } catch (Throwable ignored) {}
                }
                if (fg.ended) return;
                fp.setGameMode(GameMode.SPECTATOR);
                fp.teleport(new Location(fg.world, fg.cx + 0.5, fg.ay + 8, fg.cz + 0.5));
            }
        });
    }

    private void makeSpectator(Game g, Player p) {
        setSpectator(g, p);
    }

    private void eliminate(Game g, UUID id, String reason) {
        if (g.ended || g.eliminated.contains(id)) return;
        g.eliminated.add(id);
        String nm = nameOf(g, id);
        broadcast(g, ChatColor.RED + nm + " " + reason + "，被淘汰！");
        Entity e = entityOf(id);
        if (e instanceof Player) {
            title((Player) e, ChatColor.RED + "" + ChatColor.BOLD + "你被淘汰了", ChatColor.GRAY + reason);
        }
        checkEnd(g);
    }

    private void eliminateBot(Game g, UUID id, String reason) {
        if (g.ended || g.eliminated.contains(id)) return;
        g.eliminated.add(id);
        Entity e = entityOf(id);
        if (e != null) {
            e.remove();
        }
        broadcast(g, ChatColor.RED + nameOf(g, id) + " " + reason + "，被淘汰！");
        checkEnd(g);
    }

    private void eliminateAny(Game g, UUID id, String reason) {
        if (g.eliminated.contains(id)) return;
        if (g.bots.contains(id)) {
            eliminateBot(g, id, reason);
        } else {
            eliminate(g, id, reason);
            Player p = Bukkit.getPlayer(id);
            if (p != null && !g.ended) {
                makeSpectator(g, p);
            }
        }
    }

    private void checkEnd(Game g) {
        if (g.ended) return;
        if (g.type == ArcadeType.CHAT_GAMES || g.type == ArcadeType.PARKOUR || g.type == ArcadeType.BAKE_CAKE
                || g.type == ArcadeType.PROP_HUNT) {
            return;
        }
        if (g.type == ArcadeType.BED_WARS || g.type == ArcadeType.WALLS) {
            boolean a = teamHas(g, 0);
            boolean b = teamHas(g, 1);
            if (!a && !b) {
                finishWinners(g, new ArrayList<UUID>(), "双方同归于尽", false, null);
            } else if (!a) {
                finishTeam(g, 1, "对方队伍全灭");
            } else if (!b) {
                finishTeam(g, 0, "对方队伍全灭");
            }
            return;
        }
        List<UUID> ap = alivePlayers(g);
        List<UUID> ab = aliveBots(g);
        int total = ap.size() + ab.size();
        if (total <= 1) {
            if (total == 1) {
                UUID w = ap.isEmpty() ? ab.get(0) : ap.get(0);
                finishWinners(g, ap, "最后的生还者", true, ap.isEmpty() ? nameOf(g, w) : null);
            } else {
                finishWinners(g, new ArrayList<UUID>(), "无人存活", false, null);
            }
        }
    }

    private void finishTeam(Game g, int team, String reason) {
        List<UUID> winners = new ArrayList<UUID>();
        for (UUID id : g.players) {
            if (g.team.get(id) != null && g.team.get(id).intValue() == team) {
                winners.add(id);
            }
        }
        String botLabel = null;
        if (winners.isEmpty()) {
            for (Map.Entry<UUID, Integer> e : g.team.entrySet()) {
                if (e.getValue().intValue() == team && g.botNames.containsKey(e.getKey())) {
                    botLabel = g.botNames.get(e.getKey());
                    break;
                }
            }
            if (botLabel == null) botLabel = team == 0 ? "红队" : "蓝队";
        }
        finishWinners(g, winners, reason, true, botLabel);
    }

    private void finishWinners(Game g, List<UUID> winners, String reason, boolean reward, String botWinnerName) {
        if (g.ended) return;
        g.ended = true;
        if (g.task != null) {
            g.task.cancel();
            g.task = null;
        }
        StringBuilder label = new StringBuilder();
        for (UUID id : winners) {
            if (label.length() > 0) label.append("、");
            label.append(nameOf(g, id));
        }
        if (label.length() == 0 && botWinnerName != null) {
            label.append(botWinnerName);
        }
        broadcast(g, ChatColor.GOLD + "" + ChatColor.BOLD + "游戏结束！" + ChatColor.YELLOW + reason
                + (label.length() > 0 ? ChatColor.GRAY + " 获胜者：" + ChatColor.GREEN + label.toString() : ""));
        for (UUID id : new ArrayList<UUID>(g.players)) {
            Player p = Bukkit.getPlayer(id);
            Stats s = getStats(id, p != null ? p.getName() : null);
            s.played++;
            boolean win = winners.contains(id);
            if (win) s.wins++;
            if (p != null && p.isOnline()) {
                Snapshot sn = g.snaps.get(id);
                if (sn != null) {
                    restorePlayer(p, sn);
                }
                p.closeInventory();
                if (win) {
                    boolean ok = reward && awardCoins(id, 100.0);
                    msg(p, ChatColor.GREEN + "小游戏获胜（" + reason + "）！" + (ok ? "奖励 100 金币" : ""));
                    title(p, ChatColor.GOLD + "" + ChatColor.BOLD + "胜利！", ChatColor.GRAY + reason);
                } else {
                    msg(p, ChatColor.GRAY + "小游戏结束：" + reason);
                    title(p, ChatColor.RED + "" + ChatColor.BOLD + "游戏结束", ChatColor.GRAY + reason);
                }
            }
            playerGame.remove(id);
        }
        for (UUID bid : new ArrayList<UUID>(g.bots)) {
            Entity be = entityOf(bid);
            if (be != null) be.remove();
            botGame.remove(bid);
            botTeam.remove(bid);
        }
        for (UUID p : new ArrayList<UUID>(playerGame.keySet())) {
            if (playerGame.get(p) == g) playerGame.remove(p);
        }
        games.remove(g.id);
        saveStats();
    }

    private void leaveGame(Player p, boolean announce) {
        UUID id = p.getUniqueId();
        try {
            if (p.getOpenInventory() != null && p.getOpenInventory().getTopInventory() != null
                    && PyMCMenu.get(p) instanceof PocketGames.GuiHolder) {
                p.closeInventory();
            }
        } catch (Throwable ignored) {
        }
        pocketGames.cleanup(id);
        removeFromQueues(id);
        Game g = playerGame.get(id);
        if (g == null || g.ended) {
            msg(p, ChatColor.YELLOW + "你没有正在进行的小游戏，已取消排队。");
            return;
        }
        if (g.type == ArcadeType.CHAT_GAMES) {
            g.eliminated.add(id);
            g.players.remove(id);
            playerGame.remove(id);
            broadcast(g, ChatColor.YELLOW + nameOf(g, id) + " 离开了聊天抢答。");
            if (g.players.isEmpty()) {
                finishWinners(g, new ArrayList<UUID>(), "玩家离开，抢答结束", false, null);
            }
            msg(p, ChatColor.YELLOW + "已离开聊天抢答。");
            return;
        }
        g.eliminated.add(id);
        Snapshot sn = g.snaps.remove(id);
        playerGame.remove(id);
        if (sn != null) {
            restorePlayer(p, sn);
        }
        msg(p, ChatColor.YELLOW + "已离开「" + g.type.title + "」，位置和背包已恢复。");
        broadcast(g, ChatColor.YELLOW + nameOf(g, id) + " 离开了游戏。");
        checkEnd(g);
    }

    private boolean isGameParticipant(Game g, UUID id) {
        return id != null && !g.eliminated.contains(id) && (g.players.contains(id) || g.bots.contains(id));
    }

    // ------------------------------------------------------------ 起床战争复活
    private void handleBedPlayerDeath(final Game g, final Player p) {
        final UUID id = p.getUniqueId();
        int team = g.team.get(id) == null ? 0 : g.team.get(id).intValue();
        boolean bedAlive = team == 0 ? g.redBedAlive : g.blueBedAlive;
        if (!bedAlive) {
            eliminate(g, id, "无床可复活");
            if (!g.ended) makeSpectator(g, p);
            return;
        }
        msg(p, ChatColor.YELLOW + "你倒下了！床还在，2 秒后在己方基地复活。");
        final int fTeam = team;
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (g.ended || !p.isOnline() || playerGame.get(id) != g) return;
                boolean bed = fTeam == 0 ? g.redBedAlive : g.blueBedAlive;
                if (!bed) {
                    eliminate(g, id, "无床可复活");
                    if (!g.ended) makeSpectator(g, p);
                    return;
                }
                if (p.isDead()) {
                    try { p.spigot().respawn(); } catch (Throwable ignored) {}
                }
                p.setGameMode(GameMode.SURVIVAL);
                p.teleport(fTeam == 0 ? g.spawnA : g.spawnB);
                p.setHealth(maxHealth(p));
                p.setFoodLevel(20);
                p.setFireTicks(0);
                p.getInventory().clear();
                giveKit(g, p);
                title(p, ChatColor.YELLOW + "已复活", ChatColor.GRAY + "保护你的床！");
            }
        }, 40L);
    }

    private void scheduleBedBotRespawn(final Game g, final UUID oldId) {
        if (g.ended || !g.respawning.add(oldId)) {
            return;
        }
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (g.ended) return;
                if (!g.blueBedAlive) {
                    g.respawning.remove(oldId);
                    g.eliminated.add(oldId);
                    Entity old = entityOf(oldId);
                    if (old != null) old.remove();
                    broadcast(g, ChatColor.RED + "蓝队机器人无床可复活，被淘汰！");
                    checkEnd(g);
                    return;
                }
                Entity old = entityOf(oldId);
                if (old != null) old.remove();
                UUID newId = spawnBot(g, g.spawnB.clone().add(0.5, 0, 0.5), "蓝队机器人", 1, 14.0, 0.22, 2.0);
                g.team.put(newId, Integer.valueOf(1));
                g.bots.remove(oldId);
                g.team.remove(oldId);
                g.eliminated.remove(oldId);
                g.lives.remove(oldId);
                g.botNames.remove(oldId);
                g.respawning.remove(oldId);
                botGame.remove(oldId);
                botTeam.remove(oldId);
                broadcast(g, ChatColor.YELLOW + "蓝队机器人已复活！");
            }
        }, 40L);
    }

    // ------------------------------------------------------------ 事件监听
    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null) return;
        InventoryHolder holder = PyMCMenu.get(e);
        if (holder instanceof ArcadeHolder) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player)) return;
            int raw = e.getRawSlot();
            if (raw < 0 || raw >= top.getSize()) return;
            handleHubClick((Player) e.getWhoClicked(), raw);
        } else if (holder instanceof PocketGames.GuiHolder) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player)) return;
            pocketGames.handleClick((Player) e.getWhoClicked(), e, (PocketGames.GuiHolder) holder);
        }
    }

    private void handleHubClick(Player p, int slot) {
        if (slot == 49) {
            p.closeInventory();
            return;
        }
        if (slot == 32) {
            p.closeInventory();
            showStats(p);
            return;
        }
        if (slot == 34) {
            p.closeInventory();
            leaveGame(p, true);
            return;
        }
        if (slot == 40) {
            p.closeInventory();
            msg(p, ChatColor.YELLOW + "点击游戏图标排队，3 秒后开始；单人对抗会自动加机器人。点「离开当前小游戏」可随时退出并恢复背包。");
            return;
        }
        ArcadeType t = HUB_SLOTS.get(Integer.valueOf(slot));
        if (t == null) return;
        p.closeInventory();
        if (t.isPocket()) {
            if (playerGame.containsKey(p.getUniqueId())) {
                msg(p, ChatColor.RED + "你正在小游戏中，请先离开当前小游戏。");
                openHub(p);
                return;
            }
            pocketGames.open(p, t);
        } else {
            toggleQueue(p, t);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent e) {
        if (e.getInventory() != null && PyMCMenu.get(e) instanceof PocketGames.GuiHolder) {
            pocketGames.handleClose(e, (PocketGames.GuiHolder) PyMCMenu.get(e));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        pocketGames.cleanup(id);
        removeFromQueues(id);
        eggCooldown.remove(id);
        Game g = playerGame.get(id);
        if (g == null || g.ended) {
            playerGame.remove(id);
            return;
        }
        if (g.type == ArcadeType.CHAT_GAMES) {
            g.eliminated.add(id);
            g.players.remove(id);
            playerGame.remove(id);
            if (g.players.isEmpty()) {
                finishWinners(g, new ArrayList<UUID>(), "玩家离开，抢答结束", false, null);
            }
            return;
        }
        g.eliminated.add(id);
        g.snaps.remove(id);
        playerGame.remove(id);
        checkEnd(g);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent e) {
        final Player p = e.getEntity();
        final UUID id = p.getUniqueId();
        final Game g = playerGame.get(id);
        if (g == null || g.ended) {
            return;
        }
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setKeepLevel(true);
        e.setDeathMessage(null);
        getServer().getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                if (g.ended || !p.isOnline()) return;
                if (g.type == ArcadeType.BED_WARS) {
                    handleBedPlayerDeath(g, p);
                } else if (g.type == ArcadeType.CHAT_GAMES || g.type == ArcadeType.PARKOUR
                        || g.type == ArcadeType.PROP_HUNT || g.type == ArcadeType.BLOCK_PARTY
                        || g.type == ArcadeType.BAKE_CAKE) {
                    eliminate(g, id, "意外死亡");
                    if (!g.ended) makeSpectator(g, p);
                } else {
                    eliminate(g, id, "阵亡");
                    if (!g.ended) makeSpectator(g, p);
                }
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (le instanceof Player) {
            return;
        }
        UUID id = le.getUniqueId();
        final Game g = botGame.get(id);
        if (g == null) {
            return;
        }
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (g.ended) {
            return;
        }
        if (g.type == ArcadeType.BED_WARS) {
            Integer team = g.team.get(id);
            if (team != null && team.intValue() == 1 && g.blueBedAlive) {
                scheduleBedBotRespawn(g, id);
            } else {
                g.eliminated.add(id);
                broadcast(g, ChatColor.RED + nameOf(g, id) + " 被击败！");
                checkEnd(g);
            }
        } else if (g.type == ArcadeType.WALLS) {
            g.eliminated.add(id);
            broadcast(g, ChatColor.RED + nameOf(g, id) + " 阵亡！");
            checkEnd(g);
        } else {
            eliminateBot(g, id, "阵亡");
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Game g = playerGame.get(e.getPlayer().getUniqueId());
        if (g != null && !g.ended) {
            e.setRespawnLocation(new Location(g.world, g.cx + 0.5, g.ay + 8, g.cz + 0.5));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAnyDamage(EntityDamageEvent e) {
        Entity ent = e.getEntity();
        Game g = ent instanceof Player ? playerGame.get(ent.getUniqueId()) : botGame.get(ent.getUniqueId());
        if (g == null || g.ended) {
            return;
        }
        ArcadeType t = g.type;
        if (t == ArcadeType.BED_WARS || t == ArcadeType.WALLS) {
            EntityDamageEvent.DamageCause c = e.getCause();
            if (c == EntityDamageEvent.DamageCause.FALL || c == EntityDamageEvent.DamageCause.VOID
                    || c == EntityDamageEvent.DamageCause.DROWNING || c == EntityDamageEvent.DamageCause.SUFFOCATION
                    || c == EntityDamageEvent.DamageCause.STARVATION || c == EntityDamageEvent.DamageCause.FIRE
                    || c == EntityDamageEvent.DamageCause.FIRE_TICK || c == EntityDamageEvent.DamageCause.LAVA
                    || c == EntityDamageEvent.DamageCause.CONTACT || c == EntityDamageEvent.DamageCause.MAGIC
                    || c == EntityDamageEvent.DamageCause.POISON || c == EntityDamageEvent.DamageCause.WITHER) {
                e.setCancelled(true);
            }
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        Game g = victim instanceof Player ? playerGame.get(victim.getUniqueId()) : botGame.get(victim.getUniqueId());
        if (g == null || g.ended) {
            return;
        }
        ArcadeType t = g.type;
        if (t == ArcadeType.OITC || t == ArcadeType.SNOWBALL) {
            e.setCancelled(true);
            return;
        }
        if (t == ArcadeType.SUMO) {
            e.setCancelled(true);
            Entity attacker = e.getDamager();
            if (attacker instanceof LivingEntity && victim instanceof LivingEntity) {
                if (isGameParticipant(g, attacker.getUniqueId()) && isGameParticipant(g, victim.getUniqueId())) {
                    Vector dir = victim.getLocation().toVector().subtract(attacker.getLocation().toVector());
                    if (dir.lengthSquared() < 0.01) {
                        dir = new Vector(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5);
                    }
                    dir.setY(0);
                    if (dir.lengthSquared() < 0.01) dir = new Vector(1, 0, 0);
                    dir.normalize().multiply(1.35);
                    dir.setY(0.35);
                    victim.setVelocity(dir);
                    g.world.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.8f, 1.0f);
                }
            }
            return;
        }
        if (t == ArcadeType.BED_WARS || t == ArcadeType.WALLS) {
            if (!g.prepDone) {
                e.setCancelled(true);
                return;
            }
            Entity attacker = e.getDamager();
            if (attacker instanceof Projectile && ((Projectile) attacker).getShooter() instanceof Entity) {
                attacker = (Entity) ((Projectile) attacker).getShooter();
            }
            if (!isGameParticipant(g, attacker.getUniqueId())) {
                e.setCancelled(true);
                return;
            }
            Integer vt = g.team.get(victim.getUniqueId());
            Integer at = g.team.get(attacker.getUniqueId());
            if (vt != null && vt.equals(at)) {
                e.setCancelled(true);
            }
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onProjectileHit(ProjectileHitEvent e) {
        Projectile proj = e.getEntity();
        if (!(proj.getShooter() instanceof Player)) {
            return;
        }
        Player shooter = (Player) proj.getShooter();
        Game g = playerGame.get(shooter.getUniqueId());
        if (g == null || g.ended) {
            return;
        }
        if (g.type == ArcadeType.SPLEGG && proj instanceof Egg) {
            Block b = e.getHitBlock();
            if (b != null && b.getType() == Material.SNOW_BLOCK && b.getY() == g.ay - 1
                    && Math.abs(b.getX() - g.cx) <= 7 && Math.abs(b.getZ() - g.cz) <= 7) {
                b.setType(Material.AIR, false);
                g.world.playSound(b.getLocation(), Sound.BLOCK_SNOW_BREAK, 0.6f, 1.2f);
            }
            return;
        }
        Entity hit = e.getHitEntity();
        if (hit == null || hit.getUniqueId().equals(shooter.getUniqueId())) {
            return;
        }
        UUID hid = hit.getUniqueId();
        if (!isGameParticipant(g, hid)) {
            return;
        }
        if (g.type == ArcadeType.OITC && proj instanceof Arrow) {
            damageLives(g, hid, shooter);
        } else if (g.type == ArcadeType.SNOWBALL && proj instanceof Snowball) {
            damageLives(g, hid, shooter);
            try {
                shooter.getInventory().addItem(new ItemStack(Material.SNOWBALL, 1));
            } catch (Throwable ignored) {
            }
        }
    }

    private void damageLives(Game g, UUID victimId, Player shooter) {
        if (g.ended || g.eliminated.contains(victimId)) return;
        Integer cur = g.lives.get(victimId);
        int lv = (cur == null ? 3 : cur.intValue()) - 1;
        g.lives.put(victimId, Integer.valueOf(lv));
        String vn = nameOf(g, victimId);
        if (lv <= 0) {
            broadcast(g, ChatColor.RED + shooter.getName() + " 淘汰了 " + vn + "！");
            if (g.bots.contains(victimId)) {
                eliminateBot(g, victimId, "被 " + shooter.getName() + " 击败");
            } else {
                eliminate(g, victimId, "被 " + shooter.getName() + " 击败");
                Player vp = Bukkit.getPlayer(victimId);
                if (vp != null && !g.ended) makeSpectator(g, vp);
            }
            return;
        }
        broadcast(g, ChatColor.YELLOW + shooter.getName() + " 命中 " + vn + "，剩余 " + lv + " 条命");
        if (g.bots.contains(victimId)) {
            Entity be = entityOf(victimId);
            if (be instanceof LivingEntity) {
                ((LivingEntity) be).setHealth(maxHealth((LivingEntity) be));
            }
        } else {
            Player vp = Bukkit.getPlayer(victimId);
            if (vp != null && vp.isOnline() && !vp.isDead()) {
                Integer team = g.team.get(victimId);
                Location sp = team != null && team.intValue() == 1 ? g.spawnB : g.spawnA;
                vp.teleport(sp);
                vp.setHealth(maxHealth(vp));
                vp.setFoodLevel(20);
                vp.setFireTicks(0);
                if (g.type == ArcadeType.OITC) {
                    if (!vp.getInventory().contains(Material.BOW)) vp.getInventory().addItem(new ItemStack(Material.BOW));
                    if (!vp.getInventory().contains(Material.ARROW)) vp.getInventory().addItem(new ItemStack(Material.ARROW, 1));
                } else {
                    vp.getInventory().addItem(new ItemStack(Material.SNOWBALL, 16));
                }
            }
        }
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent e) {
        Game g = playerGame.get(e.getPlayer().getUniqueId());
        if (g == null || g.ended) return;
        Block b = e.getBlock();
        if (g.type == ArcadeType.SPLEEF || g.type == ArcadeType.SPLEGG) {
            e.setCancelled(true);
            if (b.getType() == Material.SNOW_BLOCK && b.getY() == g.ay - 1
                    && Math.abs(b.getX() - g.cx) <= 7 && Math.abs(b.getZ() - g.cz) <= 7) {
                b.setType(Material.AIR, false);
                g.world.playSound(b.getLocation(), Sound.BLOCK_SNOW_BREAK, 0.6f, 1.2f);
            }
            return;
        }
        if (g.type == ArcadeType.BED_WARS) {
            Material mt = b.getType();
            if (mt == Material.RED_BED || mt == Material.BLUE_BED) {
                e.setCancelled(true);
                if (!g.prepDone) return;
                int bedTeam = mt == Material.RED_BED ? 0 : 1;
                boolean alive = bedTeam == 0 ? g.redBedAlive : g.blueBedAlive;
                if (!alive) return;
                int bx = g.cx + (bedTeam == 0 ? -12 : 12);
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        for (int dy = 0; dy <= 1; dy++) {
                            Block bb = g.world.getBlockAt(bx + dx, g.ay + dy, g.cz + dz);
                            if (bb.getType() == Material.RED_BED || bb.getType() == Material.BLUE_BED) {
                                bb.setType(Material.AIR, false);
                            }
                        }
                    }
                }
                if (bedTeam == 0) g.redBedAlive = false; else g.blueBedAlive = false;
                broadcast(g, ChatColor.RED + "" + ChatColor.BOLD + e.getPlayer().getName() + " 拆掉了"
                        + (bedTeam == 0 ? "红队" : "蓝队") + "的床！");
                g.world.playSound(b.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.0f);
                checkEnd(g);
                return;
            }
            if (mt == Material.WHITE_WOOL || mt == Material.RED_WOOL || mt == Material.BLUE_WOOL) {
                return;
            }
            e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent e) {
        Game g = playerGame.get(e.getPlayer().getUniqueId());
        if (g == null || g.ended) return;
        if (g.type == ArcadeType.BED_WARS) {
            Material mt = e.getBlock().getType();
            Location l = e.getBlock().getLocation();
            if ((mt == Material.WHITE_WOOL || mt == Material.RED_WOOL || mt == Material.BLUE_WOOL)
                    && Math.abs(l.getBlockX() - g.cx) <= 17 && Math.abs(l.getBlockZ() - g.cz) <= 4
                    && l.getBlockY() >= g.ay && l.getBlockY() <= g.ay + 5) {
                return;
            }
        }
        e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player p = e.getPlayer();
        Game g = playerGame.get(p.getUniqueId());
        if (g == null || g.ended) return;
        if (g.type == ArcadeType.SPLEGG) {
            ItemStack it = e.getItem();
            if (it != null && it.getType() == Material.EGG) {
                e.setCancelled(true);
                long now = System.currentTimeMillis();
                Long cd = eggCooldown.get(p.getUniqueId());
                if (cd != null && now < cd.longValue()) return;
                eggCooldown.put(p.getUniqueId(), Long.valueOf(now + 280L));
                Location eye = p.getEyeLocation();
                Egg egg = g.world.spawn(eye, Egg.class);
                egg.setShooter(p);
                egg.setVelocity(eye.getDirection().multiply(1.5));
                g.world.playSound(eye, Sound.ENTITY_EGG_THROW, 0.7f, 1.0f);
            }
            return;
        }
        if (g.type == ArcadeType.BAKE_CAKE && e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
            Block b = e.getClickedBlock();
            String k = locationKey(b.getLocation());
            Integer ing = stationIngredient.get(k);
            if (ing != null) {
                e.setCancelled(true);
                handleBakeStation(g, p, ing.intValue());
                return;
            }
            for (Map.Entry<Integer, String> te : g.bakeTables.entrySet()) {
                if (te.getValue().equals(k)) {
                    e.setCancelled(true);
                    handleBakeTable(g, p, te.getKey().intValue());
                    return;
                }
            }
        }
    }

    private void handleBakeStation(Game g, Player p, int ing) {
        Material want = INGREDIENTS[ing];
        if (p.getInventory().contains(want)) {
            msg(p, ChatColor.YELLOW + "你已经拿过" + INGREDIENT_NAMES[ing] + "了，回自己工作台合成吧。");
            return;
        }
        p.getInventory().addItem(new ItemStack(want, 1));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.2f);
        msg(p, ChatColor.GREEN + "拿到了 " + INGREDIENT_NAMES[ing] + "，还差：" + missingIngredients(p));
    }

    private String missingIngredients(Player p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < INGREDIENTS.length; i++) {
            if (!p.getInventory().contains(INGREDIENTS[i])) {
                if (sb.length() > 0) sb.append("、");
                sb.append(INGREDIENT_NAMES[i]);
            }
        }
        return sb.length() == 0 ? "齐了，去工作台右键合成" : sb.toString();
    }

    private void handleBakeTable(Game g, Player p, int tableTeam) {
        Integer pt = g.team.get(p.getUniqueId());
        int team = pt == null ? 0 : pt.intValue();
        if (team != tableTeam) {
            msg(p, ChatColor.RED + "这是对方队伍的工作台，请回自己颜色的工作台！");
            return;
        }
        for (int i = 0; i < INGREDIENTS.length; i++) {
            if (!p.getInventory().contains(INGREDIENTS[i])) {
                msg(p, ChatColor.YELLOW + "材料不齐，还差：" + missingIngredients(p));
                return;
            }
        }
        for (int i = 0; i < INGREDIENTS.length; i++) {
            p.getInventory().removeItem(new ItemStack(INGREDIENTS[i], 1));
        }
        g.bakeDone.put(Integer.valueOf(tableTeam), Boolean.TRUE);
        finishTeam(g, team, p.getName() + " 率先做好了蛋糕！");
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        final Game g = playerGame.get(p.getUniqueId());
        if (g == null || g.ended || g.type != ArcadeType.CHAT_GAMES || g.answer == null) {
            return;
        }
        if (g.answeredThisQ.contains(p.getUniqueId())) {
            return;
        }
        String m = e.getMessage().trim().toLowerCase(Locale.ROOT).replace(" ", "");
        for (String strip : new String[] {"，", "。", "！", "？", "?", "!", ",", "."}) {
            m = m.replace(strip, "");
        }
        String a = g.answer.toLowerCase(Locale.ROOT).replace(" ", "");
        if (!m.equals(a)) {
            return;
        }
        e.setCancelled(true);
        getServer().getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                handleChatCorrect(g, p);
            }
        });
    }

    // ------------------------------------------------------------ 命令
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && (args[0].equalsIgnoreCase("list") || args[0].equalsIgnoreCase("games"))) {
            StringBuilder sb = new StringBuilder("小游戏列表：");
            for (ArcadeType t : ArcadeType.values()) {
                sb.append("\n - ").append(t.id).append("：").append(t.title).append("（").append(t.desc).append("）");
            }
            sender.sendMessage(sb.toString());
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("请由玩家在游戏内使用 /arcade 打开小游戏大厅。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length == 0 || args[0].equalsIgnoreCase("menu") || args[0].equalsIgnoreCase("open")) {
            openHub(p);
            return true;
        }
        if (args[0].equalsIgnoreCase("leave") || args[0].equalsIgnoreCase("quit")) {
            leaveGame(p, true);
            return true;
        }
        if (args[0].equalsIgnoreCase("stats")) {
            showStats(p);
            return true;
        }
        if (args[0].equalsIgnoreCase("join") || args[0].equalsIgnoreCase("play")) {
            if (args.length < 2) {
                msg(p, ChatColor.YELLOW + "用法：/arcade join <游戏 id>，例如 /arcade join tntrun");
                return true;
            }
            ArcadeType t = ArcadeType.byId(args[1]);
            if (t == null) {
                msg(p, ChatColor.RED + "没有这个游戏 id，输入 /arcade list 查看全部。");
                return true;
            }
            if (t.isPocket()) {
                if (playerGame.containsKey(p.getUniqueId())) {
                    msg(p, ChatColor.RED + "你正在小游戏中，请先离开当前小游戏。");
                } else {
                    pocketGames.open(p, t);
                }
            } else {
                toggleQueue(p, t);
            }
            return true;
        }
        openHub(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            for (String s : new String[] {"menu", "join", "leave", "stats", "list"}) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("join")) {
            for (ArcadeType t : ArcadeType.values()) {
                if (t.id.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(t.id);
            }
        }
        return out;
    }
}


