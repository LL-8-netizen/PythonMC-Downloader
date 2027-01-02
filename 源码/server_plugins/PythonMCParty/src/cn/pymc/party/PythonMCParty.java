package cn.pymc.party;

import cn.pymc.compat.PyMCMenu;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Vindicator;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

/**
 * PythonMC 更多小游戏：8 个可在服务器内直接点击开始的小游戏。
 */
public class PythonMCParty extends JavaPlugin implements Listener, CommandExecutor {
    private static org.bukkit.Particle particle(String... names) {
        for (String n : names) {
            try {
                return org.bukkit.Particle.valueOf(n);
            } catch (Throwable ignored) {
            }
        }
        return org.bukkit.Particle.FLAME;
    }

    private static final String PREFIX = ChatColor.AQUA + "[更多小游戏] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_AQUA + "✦ " + ChatColor.AQUA + "" + ChatColor.BOLD + "PythonMC 更多小游戏" + ChatColor.DARK_AQUA + " ✦";
    private static final String META_SID = "pymc_party_sid";
    private static final String META_BOT = "pymc_party_bot";

    private final Map<PartyMode, Session> sessions = new EnumMap<PartyMode, Session>(PartyMode.class);
    private final Map<UUID, Session> playerSessions = new HashMap<UUID, Session>();
    private final Map<UUID, Long> shotCooldown = new HashMap<UUID, Long>();
    private final Set<PartyMode> builtArenas = EnumSet.noneOf(PartyMode.class);
    private final Random random = new Random();
    private final Map<Long, Long> bombCooldown = new HashMap<Long, Long>();

    private String worldName = "world";
    private int townX, townY, townZ;
    private int arenaY;

    private static class Snapshot {
        Location loc;
        GameMode mode;
        ItemStack[] contents;
        double health;
        int food;
        float exp;
        int level;
        float expToLevel;
    }

    private static class Bomb {
        int x, y, z;
        int fuse;
    }

    private class Session {
        int sid;
        PartyMode mode;
        UUID player;
        World world;
        int ax, az;
        int floorY;
        int tick;
        int state;
        int stateTimer;
        int round;
        int score;
        int score2;
        int kills;
        List<UUID> bots = new ArrayList<UUID>();
        Set<UUID> entities = new HashSet<UUID>();
        List<Bomb> bombs = new ArrayList<Bomb>();
        Material[][] pattern = new Material[3][3];
        int[] safeCols = new int[12];
        boolean[] botAlive = new boolean[4];
        int[] botRow = new int[4];
        int[] botNext = new int[4];
        double[] botProgress = new double[4];
        double[] botSpeed = new double[4];
        int[] botFinishTick = new int[4];
        int[] botRoundScore = new int[4];
        int[] botTotals = new int[4];
        double lastX, lastZ;
        int maxRow;
        boolean lightGreen;
        boolean preview;
        Snapshot snap;
        BukkitTask task;
        boolean ended;
        int spawnedZombies;
        int bombCount;
    }

    private static class PartyHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        loadTown();
        if (getCommand("party") != null) {
            getCommand("party").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        if (!Bukkit.getWorlds().isEmpty()) {
            worldName = Bukkit.getWorlds().get(0).getName();
        }
        getLogger().info("更多小游戏已加载：/party（8 种玩法）");
    }

    private void loadTown() {
        World w = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (w == null) return;
        worldName = w.getName();
        townX = w.getSpawnLocation().getBlockX();
        townY = w.getSpawnLocation().getBlockY();
        townZ = w.getSpawnLocation().getBlockZ();
        try {
            if (Bukkit.getPluginManager().getPlugin("PythonMCTown") != null) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(new java.io.File(Bukkit.getPluginManager().getPlugin("PythonMCTown").getDataFolder(), "town.yml"));
                if (y.getBoolean("built", false)) {
                    worldName = y.getString("world-name", worldName);
                    townX = y.getInt("center.x", townX);
                    townY = y.getInt("center.y", townY);
                    townZ = y.getInt("center.z", townZ);
                }
            }
        } catch (Throwable ignored) {
        }
        int maxY = w.getMaxHeight() - 45;
        arenaY = Math.min(maxY, Math.max(townY + 96, 85));
    }

    private int arenaX(PartyMode m) {
        return townX - 260 - (m.ordinal() / 4) * 80;
    }

    private int arenaZ(PartyMode m) {
        return townZ - 120 + (m.ordinal() % 4) * 80;
    }

    private World world() {
        World w = Bukkit.getWorld(worldName);
        return w != null ? w : (Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0));
    }

    // ------------------------------------------------------------------
    // 菜单
    // ------------------------------------------------------------------
    private ItemStack named(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private List<String> lines(String... s) {
        List<String> l = new ArrayList<String>();
        for (String x : s) l.add(x);
        return l;
    }

    private void openMenu(Player p) {
        Inventory inv = Bukkit.createInventory(new PartyHolder(), 54, TITLE);
        ItemStack pane = named(Material.CYAN_STAINED_GLASS_PANE, " ", null);
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) inv.setItem(i, pane);
        }
        inv.setItem(4, named(Material.NETHER_STAR, ChatColor.GOLD + "" + ChatColor.BOLD + "PythonMC 更多小游戏",
                lines(ChatColor.GRAY + "新增 8 种热门玩法，点击图标立刻开局",
                        ChatColor.GRAY + "每个玩法都有独立场地、AI 对手或限时挑战",
                        ChatColor.GREEN + "单人即可开始，胜利奖励 80~160 金币")));
        for (PartyMode m : PartyMode.values()) {
            inv.setItem(m.slot, named(m.icon, ChatColor.AQUA + "" + ChatColor.BOLD + m.title,
                    lines(ChatColor.GRAY + m.desc,
                            ChatColor.YELLOW + "点击立刻开始")));
        }
        inv.setItem(40, named(Material.LEVER, ChatColor.RED + "" + ChatColor.BOLD + "退出当前小游戏",
                lines(ChatColor.GRAY + "离开正在进行的游戏并回到原处")));
        inv.setItem(45, named(Material.ARROW, ChatColor.YELLOW + "返回功能菜单", null));
        inv.setItem(49, named(Material.BARRIER, ChatColor.RED + "关闭", null));
        PyMCMenu.open(p, inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof PartyHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) return;
        if (slot == 49) {
            p.closeInventory();
        } else if (slot == 45) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "b");
        } else if (slot == 40) {
            p.closeInventory();
            leaveGame(p);
        } else {
            PartyMode mode = PartyMode.bySlot(slot);
            if (mode != null) {
                p.closeInventory();
                startGame(p, mode);
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("请在游戏内使用 /party。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length > 0 && args[0].equalsIgnoreCase("leave")) {
            leaveGame(p);
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("start")) {
            PartyMode m = args.length > 1 ? PartyMode.byId(args[1]) : null;
            if (m != null) startGame(p, m);
            return true;
        }
        openMenu(p);
        return true;
    }

    // ------------------------------------------------------------------
    // 初始化和结束
    // ------------------------------------------------------------------
    private Snapshot snapshot(Player p) {
        Snapshot s = new Snapshot();
        s.loc = p.getLocation().clone();
        s.mode = p.getGameMode();
        s.contents = p.getInventory().getContents();
        s.contents = cloneContents(s.contents);
        s.health = p.getHealth();
        s.food = p.getFoodLevel();
        s.exp = p.getExp();
        s.level = p.getLevel();
        s.expToLevel = p.getExpToLevel();
        return s;
    }

    private ItemStack[] cloneContents(ItemStack[] src) {
        if (src == null) return new ItemStack[0];
        ItemStack[] out = new ItemStack[src.length];
        for (int i = 0; i < src.length; i++) {
            out[i] = src[i] == null ? null : src[i].clone();
        }
        return out;
    }

    private void restore(Player p, Snapshot s) {
        if (s == null) return;
        try {
            p.setFireTicks(0);
            p.setFallDistance(0);
            for (PotionEffect pe : new ArrayList<PotionEffect>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
            p.getInventory().setContents(cloneContents(s.contents));
            p.setGameMode(s.mode);
            if (s.loc != null) p.teleport(s.loc);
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

    private void resetPlayer(Player p) {
        p.getInventory().clear();
        p.setGameMode(GameMode.SURVIVAL);
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        for (PotionEffect pe : new ArrayList<PotionEffect>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        try {
            p.setHealth(p.getMaxHealth());
        } catch (Throwable ignored) {
        }
    }

    private void startGame(Player p, PartyMode mode) {
        World w = world();
        if (w == null) return;
        if (playerSessions.containsKey(p.getUniqueId())) {
            p.sendMessage(PREFIX + ChatColor.RED + "你已经在进行一个小游戏了，先退出再用菜单重新开始。");
            return;
        }
        Session busy = sessions.get(mode);
        if (busy != null) {
            p.sendMessage(PREFIX + ChatColor.RED + mode.title + " 的场地正在被其他玩家使用，请稍后再试。");
            return;
        }
        Session s = new Session();
        s.sid = (int) (System.currentTimeMillis() % 1000000) + random.nextInt(900);
        if (s.sid <= 0) s.sid = 1;
        s.mode = mode;
        s.player = p.getUniqueId();
        s.world = w;
        s.ax = arenaX(mode);
        s.az = arenaZ(mode);
        s.floorY = arenaY;
        s.snap = snapshot(p);
        sessions.put(mode, s);
        playerSessions.put(p.getUniqueId(), s);
        resetPlayer(p);
        buildArena(s);
        p.setGameMode(GameMode.SURVIVAL);
        p.setFireTicks(0);
        p.setFallDistance(0);
        try {
            p.setHealth(p.getMaxHealth());
        } catch (Throwable ignored) {
        }
        switch (mode) {
            case PAINTBALL: setupPaintball(s, p); break;
            case BOMB_ARENA: setupBomb(s, p); break;
            case RED_LIGHT: setupRedLight(s, p); break;
            case GLASS_BRIDGE: setupGlassBridge(s, p); break;
            case MAZE_RACE: setupMaze(s, p); break;
            case SKY_WARS: setupSkyWars(s, p); break;
            case SPEED_BUILDERS: setupBuilders(s, p); break;
            case ZOMBIE_SIEGE: setupZombie(s, p); break;
            default: break;
        }
        startTask(s);
        p.sendMessage(PREFIX + ChatColor.GREEN + "已进入 " + ChatColor.GOLD + mode.title + ChatColor.GREEN + "！" + mode.desc);
    }

    private void startTask(final Session s) {
        s.task = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                if (s.ended) return;
                Player p = Bukkit.getPlayer(s.player);
                if (p == null || !p.isOnline()) {
                    endSession(s, false, "玩家已离线", false);
                    return;
                }
                s.tick++;
                switch (s.mode) {
                    case PAINTBALL: tickPaintball(s, p); break;
                    case BOMB_ARENA: tickBomb(s, p); break;
                    case RED_LIGHT: tickRedLight(s, p); break;
                    case GLASS_BRIDGE: tickGlassBridge(s, p); break;
                    case MAZE_RACE: tickMaze(s, p); break;
                    case SKY_WARS: tickSkyWars(s, p); break;
                    case SPEED_BUILDERS: tickBuilders(s, p); break;
                    case ZOMBIE_SIEGE: tickZombie(s, p); break;
                    default: break;
                }
            }
        }, 2L, 2L);
    }

    private void leaveGame(Player p) {
        Session s = playerSessions.get(p.getUniqueId());
        if (s == null) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "你当前没有进行中的小游戏。");
            return;
        }
        endSession(s, false, "你离开了小游戏", true);
    }

    private void endSession(Session s, boolean win, String reason, boolean restore) {
        if (s == null || s.ended) return;
        s.ended = true;
        if (s.task != null) {
            try { s.task.cancel(); } catch (Throwable ignored) {}
            s.task = null;
        }
        if (sessions.get(s.mode) == s) sessions.remove(s.mode);
        for (UUID id : new ArrayList<UUID>(s.entities)) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        s.entities.clear();
        s.bots.clear();
        for (Bomb b : s.bombs) {
            try {
                Block bl = s.world.getBlockAt(b.x, b.y, b.z);
                if (bl.getType() == Material.TNT) bl.setType(Material.AIR, false);
            } catch (Throwable ignored) {}
        }
        s.bombs.clear();
        playerSessions.remove(s.player);
        Player p = Bukkit.getPlayer(s.player);
        if (p != null && p.isOnline()) {
            if (win) {
                rewardCoins(s.player, s.mode == PartyMode.ZOMBIE_SIEGE ? 160.0D : 120.0D);
                p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + "★ 胜利 ★", ChatColor.GREEN + reason + ChatColor.GRAY + " 奖励 " + (s.mode == PartyMode.ZOMBIE_SIEGE ? "160" : "120") + " 金币", 10, 60, 10);
                p.playSound(p.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0F, 1.0F);
                p.sendMessage(PREFIX + ChatColor.GREEN + reason + ChatColor.GOLD + "（获得 " + (s.mode == PartyMode.ZOMBIE_SIEGE ? 160 : 120) + " 金币）");
            } else {
                p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "挑战结束", ChatColor.GRAY + reason, 10, 50, 10);
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0F, 0.9F);
                p.sendMessage(PREFIX + ChatColor.YELLOW + reason);
            }
        }
        if (restore && p != null && p.isOnline()) {
            final Player fp = p;
            final Snapshot snap = s.snap;
            Bukkit.getScheduler().runTaskLater(this, new Runnable() {
                @Override
                public void run() {
                    if (fp.isOnline() && fp.isDead()) {
                        try { fp.spigot().respawn(); } catch (Throwable ignored) {}
                    }
                    if (fp.isOnline()) restore(fp, snap);
                }
            }, 2L);
        }
    }

    private void rewardCoins(UUID id, double amount) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return;
            Method m = eco.getClass().getMethod("apiDeposit", UUID.class, double.class);
            m.invoke(eco, id, Double.valueOf(amount));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // 世界与场地基础操作
    // ------------------------------------------------------------------
    private void setBlock(World w, int x, int y, int z, Material m) {
        if (y < 0 || y >= w.getMaxHeight()) return;
        w.getBlockAt(x, y, z).setType(m, false);
    }

    private void fill(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        for (int x = ax; x <= bx; x++) {
            for (int y = ay; y <= by; y++) {
                for (int z = az; z <= bz; z++) setBlock(w, x, y, z, m);
            }
        }
    }

    private void clearBox(World w, int cx, int y1, int cz, int rx, int ry, int rz) {
        fill(w, cx - rx, y1, cz - rz, cx + rx, y1 + ry, cz + rz, Material.AIR);
    }

    private void buildArena(Session s) {
        World w = s.world;
        int ax = s.ax, az = s.az, fy = s.floorY;
        switch (s.mode) {
            case PAINTBALL: {
                clearBox(w, ax, fy - 1, az, 17, 10, 17);
                fill(w, ax - 14, fy - 1, az - 14, ax + 14, fy - 1, az + 14, Material.POLISHED_ANDESITE);
                for (int x = -14; x <= 14; x++) for (int z = -14; z <= 14; z++) {
                    if (((x + z) & 1) == 0) setBlock(w, ax + x, fy - 1, az + z, Material.SMOOTH_QUARTZ);
                }
                for (int y = 0; y <= 4; y++) {
                    for (int t = -15; t <= 15; t++) {
                        setBlock(w, ax + t, fy + y, az - 15, Material.LIGHT_BLUE_STAINED_GLASS);
                        setBlock(w, ax + t, fy + y, az + 15, Material.LIGHT_BLUE_STAINED_GLASS);
                        setBlock(w, ax - 15, fy + y, az + t, Material.LIGHT_BLUE_STAINED_GLASS);
                        setBlock(w, ax + 15, fy + y, az + t, Material.LIGHT_BLUE_STAINED_GLASS);
                    }
                }
                int[][] walls = new int[][] {{-6, -4}, {6, -4}, {-6, 4}, {6, 4}, {0, 0}};
                for (int[] p : walls) {
                    fill(w, ax + p[0] - 1, fy, az + p[1] - 1, ax + p[0] + 1, fy + 2, az + p[1] + 1, Material.QUARTZ_BLOCK);
                    setBlock(w, ax + p[0], fy + 3, az + p[1], Material.SEA_LANTERN);
                }
                break;
            }
            case BOMB_ARENA: {
                clearBox(w, ax, fy - 1, az, 13, 10, 13);
                fill(w, ax - 10, fy - 1, az - 10, ax + 10, fy - 1, az + 10, Material.STONE_BRICKS);
                for (int t = -10; t <= 10; t++) {
                    for (int y = 0; y <= 4; y++) {
                        Material m = ((t + y) % 5 == 0) ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS;
                        setBlock(w, ax + t, fy + y, az - 10, m);
                        setBlock(w, ax + t, fy + y, az + 10, m);
                        setBlock(w, ax - 10, fy + y, az + t, m);
                        setBlock(w, ax + 10, fy + y, az + t, m);
                    }
                }
                int[][] pillars = new int[][] {{-5, -5}, {5, -5}, {-5, 5}, {5, 5}};
                for (int[] p : pillars) {
                    fill(w, ax + p[0], fy, az + p[1], ax + p[0], fy + 2, az + p[1], Material.POLISHED_ANDESITE);
                }
                break;
            }
            case RED_LIGHT: {
                clearBox(w, ax, fy - 1, az - 10, 8, 9, 32);
                fill(w, ax - 2, fy - 1, az - 4, ax + 2, fy - 1, az + 44, Material.SMOOTH_STONE);
                for (int z = -4; z <= 44; z++) {
                    setBlock(w, ax - 2, fy - 1, az + z, Material.WHITE_CONCRETE);
                    setBlock(w, ax + 2, fy - 1, az + z, Material.WHITE_CONCRETE);
                    if (Math.abs(z) % 5 == 0) setBlock(w, ax, fy - 1, az + z, Material.YELLOW_CONCRETE);
                }
                fill(w, ax - 2, fy - 1, az + 44, ax + 2, fy - 1, az + 44, Material.GOLD_BLOCK);
                for (int z = -4; z <= 44; z++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(w, ax - 3, fy + y, az + z, Material.CYAN_STAINED_GLASS);
                        setBlock(w, ax + 3, fy + y, az + z, Material.CYAN_STAINED_GLASS);
                    }
                }
                for (int z = 0; z < 12; z++) {
                    setBlock(w, ax - 3, fy + 2, az + z, Material.CYAN_STAINED_GLASS);
                    setBlock(w, ax + 3, fy + 2, az + z, Material.CYAN_STAINED_GLASS);
                }
                fill(w, ax - 4, fy - 1, az - 8, ax + 4, fy - 1, az - 5, Material.POLISHED_ANDESITE);
                for (int x = -3; x <= 3; x++) {
                    setBlock(w, ax + x, fy + 4, az - 8, Material.LIME_CONCRETE);
                }
                break;
            }
            case GLASS_BRIDGE: {
                clearBox(w, ax, fy - 7, az - 6, 7, 12, 24);
                fill(w, ax - 3, fy - 1, az - 4, ax + 3, fy - 1, az - 1, Material.SMOOTH_QUARTZ);
                fill(w, ax - 1, fy - 1, az, ax + 1, fy - 1, az + 11, Material.GLASS);
                fill(w, ax - 3, fy - 1, az + 12, ax + 3, fy - 1, az + 16, Material.SMOOTH_QUARTZ);
                for (int z = 12; z <= 16; z++) {
                    setBlock(w, ax - 3, fy, az + z, Material.QUARTZ_BLOCK);
                    setBlock(w, ax + 3, fy, az + z, Material.QUARTZ_BLOCK);
                }
                break;
            }
            case MAZE_RACE: {
                clearBox(w, ax, fy - 1, az, 18, 10, 18);
                fill(w, ax - 14, fy - 1, az - 14, ax + 14, fy - 1, az + 14, Material.STONE);
                boolean[][] wall = new boolean[29][29];
                for (int i = 0; i < 29; i++) for (int j = 0; j < 29; j++) wall[i][j] = true;
                boolean[][] visited = new boolean[15][15];
                int[] stackX = new int[225];
                int[] stackZ = new int[225];
                int top = 0;
                stackX[0] = 0; stackZ[0] = 0; top = 1;
                visited[0][0] = true;
                wall[0][0] = false;
                int[] dxs = new int[] {1, -1, 0, 0};
                int[] dzs = new int[] {0, 0, 1, -1};
                while (top > 0) {
                    int cx = stackX[top - 1], cz = stackZ[top - 1];
                    int[] order = new int[] {0, 1, 2, 3};
                    for (int i = 3; i > 0; i--) {
                        int j = random.nextInt(i + 1);
                        int t = order[i]; order[i] = order[j]; order[j] = t;
                    }
                    boolean moved = false;
                    for (int d : order) {
                        int nx = cx + dxs[d], nz = cz + dzs[d];
                        if (nx < 0 || nx >= 15 || nz < 0 || nz >= 15 || visited[nx][nz]) continue;
                        int gx = cx * 2, gz = cz * 2;
                        int gx2 = nx * 2, gz2 = nz * 2;
                        wall[gx2][gz2] = false;
                        wall[(gx + gx2) / 2][(gz + gz2) / 2] = false;
                        visited[nx][nz] = true;
                        stackX[top] = nx; stackZ[top] = nz; top++;
                        moved = true;
                        break;
                    }
                    if (!moved) top--;
                }
                for (int gx = 0; gx < 29; gx++) {
                    for (int gz = 0; gz < 29; gz++) {
                        if (wall[gx][gz]) {
                            fill(w, ax - 14 + gx, fy, az - 14 + gz, ax - 14 + gx, fy + 4, az - 14 + gz, Material.STONE_BRICKS);
                        }
                    }
                }
                setBlock(w, ax + 14, fy - 1, az + 14, Material.GOLD_BLOCK);
                setBlock(w, ax + 14, fy, az + 14, Material.AIR);
                setBlock(w, ax - 14, fy - 1, az - 14, Material.EMERALD_BLOCK);
                break;
            }
            case SKY_WARS: {
                clearBox(w, ax, fy - 7, az, 27, 12, 23);
                int[][] isles = new int[][] {{0, 16}, {0, -16}, {-16, 0}, {16, 0}};
                for (int[] il : isles) {
                    buildIsland(w, ax + il[0], fy, az + il[1], 4);
                }
                setBlock(w, ax, fy, az + 13, Material.GOLD_BLOCK);
                break;
            }
            case SPEED_BUILDERS: {
                clearBox(w, ax, fy - 1, az, 10, 12, 12);
                fill(w, ax - 4, fy - 1, az - 4, ax + 4, fy - 1, az + 5, Material.SMOOTH_QUARTZ);
                for (int x = -4; x <= 4; x++) {
                    setBlock(w, ax + x, fy - 1, az - 4, Material.QUARTZ_PILLAR);
                }
                for (int x = -2; x <= 2; x++) {
                    setBlock(w, ax + x, fy - 2, az + 5, Material.SEA_LANTERN);
                }
                break;
            }
            case ZOMBIE_SIEGE: {
                clearBox(w, ax, fy - 1, az, 16, 10, 16);
                for (int x = -12; x <= 12; x++) {
                    for (int z = -12; z <= 12; z++) {
                        Material m = ((x + z) & 1) == 0 ? Material.POLISHED_ANDESITE : Material.STONE_BRICKS;
                        setBlock(w, ax + x, fy - 1, az + z, m);
                    }
                }
                for (int t = -12; t <= 12; t++) {
                    for (int y = 0; y <= 4; y++) {
                        Material m = (y == 4) ? Material.DARK_OAK_PLANKS : Material.STONE_BRICKS;
                        setBlock(w, ax + t, fy + y, az - 12, m);
                        setBlock(w, ax + t, fy + y, az + 12, m);
                        setBlock(w, ax - 12, fy + y, az + t, m);
                        setBlock(w, ax + 12, fy + y, az + t, m);
                    }
                }
                for (int[] corner : new int[][] {{-12, -12}, {12, -12}, {-12, 12}, {12, 12}}) {
                    for (int y = 0; y <= 5; y++) setBlock(w, ax + corner[0], fy + y, az + corner[1], Material.OBSIDIAN);
                }
                // 封闭屋顶，避免僵尸在白天被阳光点燃
                for (int x = -12; x <= 12; x++) {
                    for (int z = -12; z <= 12; z++) {
                        boolean light = (Math.abs(x) % 6 == 0 && Math.abs(z) % 6 == 0);
                        Material roof = light ? Material.SEA_LANTERN : (((x + z) & 1) == 0 ? Material.DARK_OAK_PLANKS : Material.STONE_BRICKS);
                        setBlock(w, ax + x, fy + 5, az + z, roof);
                    }
                }
                break;
            }
            default: break;
        }
        builtArenas.add(s.mode);
    }

    private void buildIsland(World w, int cx, int y, int cz, int r) {
        int rr = r * r;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > rr) continue;
                setBlock(w, cx + dx, y, cz + dz, Material.GRASS_BLOCK);
                for (int dy = 1; dy <= 3; dy++) setBlock(w, cx + dx, y - dy, cz + dz, dy == 1 ? Material.DIRT : Material.STONE);
                for (int dy = 1; dy <= 5; dy++) setBlock(w, cx + dx, y + dy, cz + dz, Material.AIR);
            }
        }
    }

    // ------------------------------------------------------------------
    // 小游戏 1：彩弹大战
    // ------------------------------------------------------------------
    private void setupPaintball(Session s, Player p) {
        World w = s.world;
        p.teleport(new Location(w, s.ax + 0.5, s.floorY, s.az + 11.5, 180.0F, 0.0F));
        p.getInventory().setItem(0, named(Material.SNOWBALL, ChatColor.AQUA + "" + ChatColor.BOLD + "彩弹枪", lines(ChatColor.GRAY + "右键连续发射彩弹", ChatColor.GRAY + "击中 AI 彩弹手造成 5 点伤害")));
        p.getInventory().setItem(8, new ItemStack(Material.GOLDEN_APPLE, 3));
        int[][] pos = new int[][] {{-8, -10}, {8, -10}, {0, -6}};
        for (int i = 0; i < pos.length; i++) {
            spawnBot(s, w, s.ax + pos[i][0], s.floorY, s.az + pos[i][1], ChatColor.RED + "AI 彩弹手·" + (i + 1), 10.0D, false);
        }
        p.sendTitle(ChatColor.AQUA + "" + ChatColor.BOLD + "彩弹大战", ChatColor.YELLOW + "消灭 3 个 AI 彩弹手！", 10, 50, 10);
        s.stateTimer = 0;
    }

    private Vindicator spawnBot(Session s, World w, int x, int y, int z, String name, double health, boolean hostile) {
        Location loc = new Location(w, x + 0.5, y, z + 0.5);
        Vindicator v = w.spawn(loc, Vindicator.class);
        v.setCustomName(name);
        v.setCustomNameVisible(true);
        v.setPersistent(false);
        v.setRemoveWhenFarAway(false);
        v.setAI(hostile);
        v.setCollidable(true);
        try {
            if (!hostile) v.setInvulnerable(false);
        } catch (Throwable ignored) {}
        try {
            v.setHealth(Math.min(v.getMaxHealth(), health));
        } catch (Throwable ignored) {}
        if (v.getEquipment() != null) {
            v.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
            v.getEquipment().setItemInMainHandDropChance(0.0F);
        }
        if (hostile) {
            Player p = Bukkit.getPlayer(s.player);
            if (p != null) v.setTarget(p);
        }
        s.bots.add(v.getUniqueId());
        s.entities.add(v.getUniqueId());
        return v;
    }

    private void tickPaintball(Session s, Player p) {
        if (s.tick % 20 == 0) {
            if (s.bots.isEmpty()) {
                endSession(s, true, "你击退了所有 AI 彩弹手！", true);
                return;
            }
            Player owner = p;
            List<UUID> alive = new ArrayList<UUID>(s.bots);
            UUID bid = alive.get(random.nextInt(alive.size()));
            Entity be = Bukkit.getEntity(bid);
            if (be instanceof LivingEntity) {
                LivingEntity bot = (LivingEntity) be;
                Vector to = owner.getEyeLocation().toVector().subtract(bot.getEyeLocation().toVector());
                if (to.lengthSquared() > 0.01) {
                    double len = to.length();
                    Vector vel = to.clone().normalize().multiply(1.15);
                    for (int i = 0; i < 3; i++) vel.add(new Vector((random.nextDouble() - 0.5) * 0.12, (random.nextDouble() - 0.5) * 0.08, (random.nextDouble() - 0.5) * 0.12));
                    Snowball sb = s.world.spawn(bot.getEyeLocation(), Snowball.class);
                    sb.setVelocity(vel);
                    sb.setMetadata(META_SID, new FixedMetadataValue(this, Integer.valueOf(s.sid)));
                    sb.setMetadata(META_BOT, new FixedMetadataValue(this, Boolean.TRUE));
                    bot.getWorld().playSound(bot.getLocation(), org.bukkit.Sound.ENTITY_SNOWBALL_THROW, 0.8F, 1.3F);
                }
            }
        }
        if (s.tick >= 1200) endSession(s, false, "时间到，AI 彩弹手还在场上", true);
        if (p.getLocation().getY() < s.floorY - 3) endSession(s, false, "你掉出了彩弹场地", true);
    }

    // ------------------------------------------------------------------
    // 小游戏 2：炸弹人
    // ------------------------------------------------------------------
    private void setupBomb(Session s, Player p) {
        World w = s.world;
        p.teleport(new Location(w, s.ax + 0.5, s.floorY, s.az + 3.5));
        p.getInventory().setItem(0, named(Material.BLAZE_POWDER, ChatColor.RED + "" + ChatColor.BOLD + "定时炸弹", lines(ChatColor.GRAY + "右键在面前放下炸弹", ChatColor.GRAY + "2.5 秒后爆炸：炸 AI 8 点伤害，小心炸到自己")));
        int[][] pos = new int[][] {{-5, -5}, {5, -5}, {0, -8}};
        for (int i = 0; i < pos.length; i++) {
            Vindicator v = spawnBot(s, w, s.ax + pos[i][0], s.floorY, s.az + pos[i][1], ChatColor.RED + "追猎 AI·" + (i + 1), 12.0D, true);
            try {
                if (v.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MOVEMENT_SPEED) != null) {
                    v.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MOVEMENT_SPEED).setBaseValue(0.22D);
                }
            } catch (Throwable ignored) {}
        }
        p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "炸弹人", ChatColor.YELLOW + "用定时炸弹消灭追来的 AI！", 10, 50, 10);
        s.bombCount = 0;
    }

    private void tickBomb(Session s, Player p) {
        if (s.bots.isEmpty()) {
            endSession(s, true, "所有追猎 AI 都被炸飞了！", true);
            return;
        }
        for (UUID bid : new ArrayList<UUID>(s.bots)) {
            Entity e = Bukkit.getEntity(bid);
            if (e instanceof Vindicator && ((org.bukkit.entity.Mob) e).getTarget() == null) {
                ((Vindicator) e).setTarget(p);
            }
        }
        for (int i = s.bombs.size() - 1; i >= 0; i--) {
            Bomb b = s.bombs.get(i);
            b.fuse--;
            if (b.fuse <= 0) {
                s.bombs.remove(i);
                explodeBomb(s, p, b);
            }
        }
        if (s.tick >= 900) endSession(s, false, "时间到，还有 AI 在追你", true);
        if (p.getLocation().getY() < s.floorY - 3) endSession(s, false, "你掉出了炸弹场地", true);
    }

    private void placeBomb(Session s, Player p) {
        Long last = bombCooldown.get(Long.valueOf(p.getUniqueId().getMostSignificantBits() ^ p.getUniqueId().getLeastSignificantBits()));
        long now = System.currentTimeMillis();
        if (last != null && now - last.longValue() < 600L) return;
        bombCooldown.put(Long.valueOf(p.getUniqueId().getMostSignificantBits() ^ p.getUniqueId().getLeastSignificantBits()), Long.valueOf(now));
        Vector dir = p.getLocation().getDirection();
        dir.setY(0);
        if (dir.lengthSquared() < 0.001) dir = new Vector(0, 0, 1);
        dir.normalize();
        Location loc = p.getLocation().add(dir.multiply(2.2));
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        if (Math.abs(bx - s.ax) > 9 || Math.abs(bz - s.az) > 9) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "这里太靠近墙了，往场中间放。");
            return;
        }
        for (Bomb old : s.bombs) {
            if (old.x == bx && old.z == bz) return;
        }
        int by = s.floorY;
        setBlock(s.world, bx, by, bz, Material.TNT);
        Bomb b = new Bomb();
        b.x = bx; b.y = by; b.z = bz; b.fuse = 13;
        s.bombs.add(b);
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_TNT_PRIMED, 1.0F, 1.0F);
        p.getWorld().spawnParticle(particle("SMOKE", "SMOKE_NORMAL"), bx + 0.5, by + 1.2, bz + 0.5, 6, 0.2, 0.2, 0.2, 0.02);
        s.bombCount++;
    }

    private void explodeBomb(Session s, Player p, Bomb b) {
        World w = s.world;
        if (w.getBlockAt(b.x, b.y, b.z).getType() == Material.TNT) w.getBlockAt(b.x, b.y, b.z).setType(Material.AIR, false);
        Location c = new Location(w, b.x + 0.5, b.y + 1.0, b.z + 0.5);
        w.spawnParticle(org.bukkit.Particle.FLAME, c, 70, 1.4, 1.2, 1.4, 0.08);
        w.spawnParticle(particle("LARGE_SMOKE", "SMOKE_LARGE"), c, 40, 1.5, 1.2, 1.5, 0.05);
        w.playSound(c, org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, 1.5F, 1.0F);
        for (UUID id : new ArrayList<UUID>(s.bots)) {
            Entity e = Bukkit.getEntity(id);
            if (e instanceof LivingEntity && !e.isDead()) {
                LivingEntity le = (LivingEntity) e;
                if (le.getLocation().distanceSquared(c) <= 20.0) {
                    le.setNoDamageTicks(0);
                    try { le.damage(8.0D, p); } catch (Throwable ignored) {}
                }
            }
        }
        if (p.getLocation().distanceSquared(c) <= 16.0) {
            p.setNoDamageTicks(0);
            try { p.damage(4.0D); } catch (Throwable ignored) {}
        }
    }

    // ------------------------------------------------------------------
    // 小游戏 3：红绿灯
    // ------------------------------------------------------------------
    private void setupRedLight(Session s, Player p) {
        p.teleport(new Location(p.getWorld(), s.ax + 0.5, s.floorY, s.az - 2.5, 0.0F, 0.0F));
        s.lightGreen = true;
        s.lastX = p.getLocation().getX();
        s.lastZ = p.getLocation().getZ();
        s.botProgress[0] = 0; s.botProgress[1] = 0; s.botProgress[2] = 0;
        s.botSpeed[0] = 0.24; s.botSpeed[1] = 0.21; s.botSpeed[2] = 0.27;
        s.botAlive[0] = true; s.botAlive[1] = true; s.botAlive[2] = true;
        p.sendTitle(ChatColor.GREEN + "" + ChatColor.BOLD + "绿 灯 行 走", ChatColor.YELLOW + "绿灯前进，红灯必须立刻停下！", 5, 35, 7);
    }

    private void setRedLightLamp(Session s, boolean green) {
        Material m = green ? Material.LIME_CONCRETE : Material.RED_CONCRETE;
        for (int x = -3; x <= 3; x++) setBlock(s.world, s.ax + x, s.floorY + 4, s.az - 8, m);
    }

    private void tickRedLight(Session s, Player p) {
        int cycle = s.tick % 80;
        boolean green = cycle < 50;
        if (green != s.lightGreen) {
            s.lightGreen = green;
            setRedLightLamp(s, green);
            if (green) {
                p.sendTitle(ChatColor.GREEN + "" + ChatColor.BOLD + "绿 灯", ChatColor.YELLOW + "快跑！", 2, 20, 5);
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 1.0F, 1.6F);
            } else {
                p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "红 灯", ChatColor.RED + "立刻停下！动一步就后退！", 2, 25, 5);
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 1.0F, 0.6F);
            }
        }
        Location loc = p.getLocation();
        double dz = loc.getZ() - s.lastZ;
        double dx = loc.getX() - s.lastX;
        if (!green && (Math.abs(dz) > 0.09 || Math.abs(dx) > 0.09)) {
            s.score2++;
            double nz = Math.max(s.az - 2.5, loc.getZ() - 3.0);
            p.teleport(new Location(loc.getWorld(), s.ax + 0.5, s.floorY, nz, 0.0F, 0.0F));
            p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0F, 0.7F);
            p.sendMessage(PREFIX + ChatColor.RED + "红灯时移动了！后退 3 格（" + s.score2 + "/3）");
            if (s.score2 >= 3) {
                endSession(s, false, "红灯违规 3 次，被淘汰", true);
                return;
            }
            s.lastX = p.getLocation().getX();
            s.lastZ = p.getLocation().getZ();
        } else {
            s.lastX = loc.getX();
            s.lastZ = loc.getZ();
        }
        for (int i = 0; i < 3; i++) {
            if (!s.botAlive[i]) continue;
            if (green) {
                s.botProgress[i] += s.botSpeed[i];
                if (s.botProgress[i] >= 44.0) {
                    endSession(s, false, "AI 抢先冲过了终点线", true);
                    return;
                }
            } else if (random.nextDouble() < 0.015) {
                s.botProgress[i] = 0.0;
            }
        }
        double best = 0;
        for (int i = 0; i < 3; i++) if (s.botAlive[i] && s.botProgress[i] > best) best = s.botProgress[i];
        if (s.tick % 5 == 0) {
            int pz = (int) Math.max(0, Math.min(44, loc.getZ() - (s.az - 2)));
            String msg = (green ? ChatColor.GREEN + "绿灯" : ChatColor.RED + "红灯") + ChatColor.GRAY + " | 你 " + ChatColor.YELLOW + pz + "/46" + ChatColor.GRAY + " | AI 领先 " + ChatColor.RED + (int) best + "/46" + ChatColor.GRAY + " | 违规 " + s.score2 + "/3";
            try { p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(msg)); } catch (Throwable ignored) {}
        }
        if (loc.getZ() >= s.az + 43.0 && loc.getY() >= s.floorY - 1) {
            endSession(s, true, "你第一个冲过了终点线！", true);
            return;
        }
        if (loc.getY() < s.floorY - 3) endSession(s, false, "你掉出了赛道", true);
        if (s.tick >= 900) endSession(s, false, "时间到，没能冲过终点", true);
    }

    // ------------------------------------------------------------------
    // 小游戏 4：玻璃桥
    // ------------------------------------------------------------------
    private void setupGlassBridge(Session s, Player p) {
        p.teleport(new Location(p.getWorld(), s.ax + 0.5, s.floorY, s.az - 2.5, 0.0F, 0.0F));
        for (int i = 0; i < 12; i++) {
            s.safeCols[i] = random.nextInt(3);
        }
        s.maxRow = -1;
        for (int b = 0; b < 3; b++) {
            s.botAlive[b] = true;
            s.botRow[b] = -1;
            s.botNext[b] = 30 + random.nextInt(25);
        }
        p.sendTitle(ChatColor.AQUA + "" + ChatColor.BOLD + "玻璃桥", ChatColor.YELLOW + "看末影粒子提示，猜中安全玻璃走到对岸！", 10, 50, 10);
    }

    private void tickGlassBridge(Session s, Player p) {
        Location loc = p.getLocation();
        int row = (int) Math.floor(loc.getZ() - (s.az + 0.5));
        if (loc.getY() <= s.floorY + 4 && row >= 0 && row <= 11 && row > s.maxRow) {
            int col = (int) Math.round(loc.getX() - (s.ax + 0.5)) + 1;
            if (col < 0) col = 0;
            if (col > 2) col = 2;
            if (s.safeCols[row] != col) {
                setBlock(s.world, s.ax + col - 1, s.floorY - 1, s.az + row, Material.AIR);
                s.world.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_GLASS_BREAK, 1.2F, 0.8F);
                p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "假玻璃碎了！", ChatColor.GRAY + "掉下去了……", 3, 30, 10);
                endSession(s, false, "踩到了假玻璃", true);
                return;
            }
            s.maxRow = row;
            s.world.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_HAT, 1.0F, 1.6F);
        }
        for (int b = 0; b < 3; b++) {
            if (!s.botAlive[b]) continue;
            if (s.tick >= s.botNext[b]) {
                s.botNext[b] = s.tick + 30 + random.nextInt(25);
                if (random.nextDouble() < 0.5) {
                    s.botRow[b]++;
                    if (s.botRow[b] >= 12) {
                        endSession(s, false, "AI 抢先走过了玻璃桥", true);
                        return;
                    }
                } else {
                    s.botAlive[b] = false;
                }
            }
        }
        boolean anyBotAlive = false;
        for (int b = 0; b < 3; b++) if (s.botAlive[b]) anyBotAlive = true;
        if (!anyBotAlive && row < 12) {
        }
        if (row >= 12 && loc.getZ() >= s.az + 12.5) {
            endSession(s, true, "你率先安全走到了对岸！", true);
            return;
        }
        int hintRow = s.maxRow + 1;
        if (hintRow >= 0 && hintRow <= 11 && s.tick % 8 == 0) {
            int hx = s.ax + s.safeCols[hintRow] - 1;
            int hz = s.az + hintRow;
            s.world.spawnParticle(org.bukkit.Particle.END_ROD, hx + 0.5, s.floorY + 2.0, hz + 0.5, 2, 0.05, 0.15, 0.05, 0.0);
        }
        if (loc.getY() < s.floorY - 5) {
            endSession(s, false, "你从玻璃桥上掉了下去", true);
            return;
        }
        if (s.tick >= 1200) endSession(s, false, "时间到，没能到达对岸", true);
    }

    // ------------------------------------------------------------------
    // 小游戏 5：迷宫竞速
    // ------------------------------------------------------------------
    private void setupMaze(Session s, Player p) {
        p.teleport(new Location(p.getWorld(), s.ax - 13.5, s.floorY, s.az - 13.5, 135.0F, 0.0F));
        for (int i = 0; i < 3; i++) {
            s.botFinishTick[i] = 380 + random.nextInt(260);
            s.botAlive[i] = true;
        }
        p.sendTitle(ChatColor.GREEN + "" + ChatColor.BOLD + "迷宫竞速", ChatColor.YELLOW + "在 AI 找到宝藏前冲到东南角的金块终点！", 10, 50, 10);
    }

    private void tickMaze(Session s, Player p) {
        for (int i = 0; i < 3; i++) {
            if (s.botAlive[i] && s.tick >= s.botFinishTick[i]) {
                endSession(s, false, "AI 率先在迷宫里找到了宝藏", true);
                return;
            }
        }
        Location loc = p.getLocation();
        double gx = s.ax + 14.5;
        double gz = s.az + 14.5;
        double dx = loc.getX() - gx, dz = loc.getZ() - gz;
        if (dx * dx + dz * dz <= 1.8 && Math.abs(loc.getY() - s.floorY) <= 2.5) {
            endSession(s, true, "你在迷宫里抢先找到了宝藏！", true);
            return;
        }
        if (s.tick % 20 == 0) {
            int remain = 76 - s.tick / 10;
            try { p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(ChatColor.GOLD + "迷宫宝藏 · 剩余 " + remain + " 秒 · AI 也在找！")); } catch (Throwable ignored) {}
        }
        if (s.tick >= 750) endSession(s, false, "时间到，没能找到迷宫宝藏", true);
    }

    // ------------------------------------------------------------------
    // 小游戏 6：天空战争
    // ------------------------------------------------------------------
    private void setupSkyWars(Session s, Player p) {
        World w = s.world;
        p.teleport(new Location(w, s.ax + 0.5, s.floorY, s.az + 16.5));
        p.getInventory().setItem(0, new ItemStack(Material.IRON_SWORD));
        p.getInventory().setItem(1, new ItemStack(Material.BOW));
        p.getInventory().setItem(2, new ItemStack(Material.ARROW, 32));
        p.getInventory().setItem(3, new ItemStack(Material.WHITE_WOOL, 128));
        p.getInventory().setItem(8, new ItemStack(Material.COOKED_BEEF, 16));
        int[][] pos = new int[][] {{0, -16}, {-16, 0}, {16, 0}};
        for (int i = 0; i < pos.length; i++) {
            spawnBot(s, w, s.ax + pos[i][0], s.floorY, s.az + pos[i][1], ChatColor.RED + "天空岛守卫·" + (i + 1), 12.0D, false);
        }
        p.sendTitle(ChatColor.AQUA + "" + ChatColor.BOLD + "天空战争", ChatColor.YELLOW + "用羊毛搭桥，攻上三座浮空岛击败守卫！", 10, 50, 10);
    }

    private void tickSkyWars(Session s, Player p) {
        if (s.bots.isEmpty()) {
            endSession(s, true, "你攻下了所有浮空岛！", true);
            return;
        }
        if (s.tick % 25 == 0) {
            List<UUID> alive = new ArrayList<UUID>(s.bots);
            UUID bid = alive.get(random.nextInt(alive.size()));
            Entity e = Bukkit.getEntity(bid);
            if (e instanceof LivingEntity) {
                LivingEntity bot = (LivingEntity) e;
                double dist = bot.getLocation().distance(p.getLocation());
                if (dist <= 28.0) {
                    Vector to = p.getEyeLocation().toVector().subtract(bot.getEyeLocation().toVector());
                    if (to.lengthSquared() > 0.01) {
                        Vector vel = to.normalize().multiply(1.05);
                        vel.add(new Vector((random.nextDouble() - 0.5) * 0.14, (random.nextDouble() - 0.5) * 0.08, (random.nextDouble() - 0.5) * 0.14));
                        Snowball sb = s.world.spawn(bot.getEyeLocation(), Snowball.class);
                        sb.setVelocity(vel);
                        sb.setMetadata(META_SID, new FixedMetadataValue(this, Integer.valueOf(s.sid)));
                        sb.setMetadata(META_BOT, new FixedMetadataValue(this, Boolean.TRUE));
                        s.world.playSound(bot.getLocation(), org.bukkit.Sound.ENTITY_SNOWBALL_THROW, 0.8F, 1.2F);
                    }
                }
            }
        }
        if (p.getLocation().getY() < s.floorY - 5) {
            endSession(s, false, "你掉入了虚空", true);
            return;
        }
        if (s.tick >= 1500) endSession(s, false, "时间到，天空岛还没攻下来", true);
    }

    // ------------------------------------------------------------------
    // 小游戏 7：速建大师
    // ------------------------------------------------------------------
    private void setupBuilders(Session s, Player p) {
        p.teleport(new Location(p.getWorld(), s.ax + 0.5, s.floorY, s.az + 4.5, 180.0F, 0.0F));
        for (int i = 0; i < 4; i++) s.botTotals[i] = 0;
        s.round = 0;
        s.score = 0;
        for (int i = 0; i < 4; i++) s.botRoundScore[i] = 0;
        beginBuilderRound(s, p);
    }

    private final Material[] buildMats = new Material[] {Material.RED_CONCRETE, Material.LIME_CONCRETE, Material.BLUE_CONCRETE, Material.YELLOW_CONCRETE};

    private void beginBuilderRound(Session s, Player p) {
        s.round++;
        Material[] pick = new Material[3];
        for (int i = 0; i < 3; i++) {
            int idx;
            boolean dup;
            do {
                dup = false;
                idx = random.nextInt(buildMats.length);
                for (int j = 0; j < i; j++) if (pick[j] == buildMats[idx]) dup = true;
            } while (dup);
            pick[i] = buildMats[idx];
        }
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                s.pattern[x][z] = pick[random.nextInt(3)];
            }
        }
        // 展示台：x 轴 3 列，z 轴 3 行（上方为北侧 dz=-1，下方为南侧 dz=+1）
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                setBlock(s.world, s.ax + x - 1, s.floorY + 5 - z, s.az - 6, s.pattern[x][z]);
                setBlock(s.world, s.ax + x - 1, s.floorY + 1, s.az + z - 1, Material.AIR);
            }
        }
        p.getInventory().clear();
        for (int i = 0; i < 3; i++) {
            p.getInventory().setItem(i, new ItemStack(pick[i], 32));
        }
        p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + "第 " + s.round + " 轮 预览", ChatColor.YELLOW + "记住展示台的 3×3 图案！", 5, 45, 10);
        s.state = 0;
        s.stateTimer = 50;
    }

    private void tickBuilders(Session s, Player p) {
        if (s.state == 0) {
            s.stateTimer--;
            if (s.stateTimer <= 0) {
                for (int x = -1; x <= 1; x++) {
                    for (int y = 0; y < 3; y++) setBlock(s.world, s.ax + x, s.floorY + 3 + y, s.az - 6, Material.AIR);
                }
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) setBlock(s.world, s.ax + x, s.floorY, s.az + z, Material.AIR);
                s.state = 1;
                s.stateTimer = 250;
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 1.0F, 1.5F);
                p.sendTitle(ChatColor.GREEN + "" + ChatColor.BOLD + "开始搭建！", ChatColor.YELLOW + "25 秒内复刻刚才的图案", 5, 30, 5);
            }
        } else if (s.state == 1) {
            s.stateTimer--;
            if (s.tick % 20 == 0) {
                int sec = Math.max(0, s.stateTimer / 10);
                try { p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(ChatColor.GOLD + "速建大师 第 " + s.round + "/3 轮 · 剩余 " + sec + " 秒 · 总分 " + s.score)); } catch (Throwable ignored) {}
            }
            if (s.stateTimer <= 0) {
                int matches = 0;
                for (int x = 0; x < 3; x++) {
                    for (int z = 0; z < 3; z++) {
                        Block b = s.world.getBlockAt(s.ax + x - 1, s.floorY, s.az + z - 1);
                        if (b.getType() == s.pattern[x][z]) matches++;
                    }
                }
                s.score += matches;
                int botBest = 0;
                for (int i = 0; i < 4; i++) {
                    s.botRoundScore[i] = 2 + random.nextInt(8);
                    s.botTotals[i] += s.botRoundScore[i];
                    if (s.botRoundScore[i] > botBest) botBest = s.botRoundScore[i];
                }
                p.sendMessage(PREFIX + ChatColor.GREEN + "第 " + s.round + " 轮得分：" + ChatColor.GOLD + matches + "/9" + ChatColor.GRAY + "（AI 最高 " + botBest + " 分）");
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0F, 1.2F);
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) setBlock(s.world, s.ax + x, s.floorY, s.az + z, Material.AIR);
                if (s.round >= 3) {
                    int bestBot = 0;
                    for (int i = 0; i < 4; i++) if (s.botTotals[i] > bestBot) bestBot = s.botTotals[i];
                    if (s.score >= bestBot) endSession(s, true, "3 轮总分 " + s.score + " 分，战胜了 AI 的 " + bestBot + " 分！", true);
                    else endSession(s, false, "3 轮总分 " + s.score + " 分，不敌 AI 的 " + bestBot + " 分", true);
                } else {
                    s.state = 2;
                    s.stateTimer = 20;
                }
            }
        } else if (s.state == 2) {
            s.stateTimer--;
            if (s.stateTimer <= 0) beginBuilderRound(s, p);
        }
    }

    // ------------------------------------------------------------------
    // 小游戏 8：僵尸围城
    // ------------------------------------------------------------------
    private void setupZombie(Session s, Player p) {
        World w = s.world;
        p.teleport(new Location(w, s.ax + 0.5, s.floorY, s.az + 0.5));
        p.getInventory().setItem(0, new ItemStack(Material.IRON_SWORD));
        p.getInventory().setItem(1, new ItemStack(Material.BOW));
        p.getInventory().setItem(2, new ItemStack(Material.ARROW, 64));
        p.getInventory().setItem(3, new ItemStack(Material.GOLDEN_APPLE, 5));
        p.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
        p.getInventory().setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
        p.getInventory().setLeggings(new ItemStack(Material.IRON_LEGGINGS));
        p.getInventory().setBoots(new ItemStack(Material.IRON_BOOTS));
        s.spawnedZombies = 0;
        s.kills = 0;
        p.sendTitle(ChatColor.RED + "" + ChatColor.BOLD + "僵尸围城", ChatColor.YELLOW + "守住竞技场 60 秒，别被僵尸淹没！", 10, 50, 10);
    }

    private void tickZombie(Session s, Player p) {
        if (s.tick % 20 == 0 && s.tick <= 520 && s.spawnedZombies < 26) {
            int alive = 0;
            for (UUID id : s.entities) {
                Entity e = Bukkit.getEntity(id);
                if (e != null && !e.isDead()) alive++;
            }
            if (alive < 10) {
                int side = random.nextInt(4);
                int a = random.nextInt(21) - 10;
                int x = s.ax + (side == 0 ? -10 : (side == 1 ? 10 : a));
                int z = s.az + (side == 2 ? -10 : (side == 3 ? 10 : a));
                if (s.world.getBlockAt(x, s.floorY, z).getType().isAir()) {
                    Zombie z1 = s.world.spawn(new Location(s.world, x + 0.5, s.floorY, z + 0.5), Zombie.class);
                    z1.setCustomName(ChatColor.RED + "围城僵尸");
                    z1.setCustomNameVisible(false);
                    z1.setPersistent(false);
                    z1.setRemoveWhenFarAway(false);
                    try { z1.setTarget(p); } catch (Throwable ignored) {}
                    s.entities.add(z1.getUniqueId());
                    s.bots.add(z1.getUniqueId());
                    s.spawnedZombies++;
                    s.world.playSound(z1.getLocation(), org.bukkit.Sound.ENTITY_ZOMBIE_AMBIENT, 0.8F, 1.0F);
                }
            }
        }
        if (s.tick % 10 == 0) {
            int sec = Math.max(0, 60 - s.tick / 10);
            try { p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(ChatColor.RED + "僵尸围城 · 剩余 " + sec + " 秒 · 击杀 " + s.kills + " · 场上僵尸 " + s.bots.size())); } catch (Throwable ignored) {}
        }
        if (p.getLocation().getY() < s.floorY - 3) {
            endSession(s, false, "你掉出了竞技场", true);
            return;
        }
        if (s.tick >= 600) {
            endSession(s, true, "你撑过了 60 秒僵尸围城，击杀 " + s.kills + " 只僵尸！", true);
        }
    }

    // ------------------------------------------------------------------
    // 事件
    // ------------------------------------------------------------------
    private Session sessionByEntity(UUID id) {
        for (Session s : sessions.values()) {
            if (s.entities.contains(id)) return s;
        }
        return null;
    }

    private Session sessionAt(World w, int x, int z) {
        for (Session s : sessions.values()) {
            if (s.world != w) continue;
            int rx = Math.abs(x - s.ax);
            int rz = Math.abs(z - s.az);
            int lim = s.mode == PartyMode.RED_LIGHT ? 48 : 36;
            if (rx <= 18 && rz <= lim) return s;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        Session s = playerSessions.get(p.getUniqueId());
        if (s == null) return;
        ItemStack item = e.getItem();
        if (item == null || item.getItemMeta() == null || !item.getItemMeta().hasDisplayName()) return;
        String name = ChatColor.stripColor(item.getItemMeta().getDisplayName());
        if (s.mode == PartyMode.PAINTBALL && name != null && name.contains("彩弹枪")) {
            e.setCancelled(true);
            long now = System.currentTimeMillis();
            Long last = shotCooldown.get(p.getUniqueId());
            if (last != null && now - last.longValue() < 260L) return;
            shotCooldown.put(p.getUniqueId(), Long.valueOf(now));
            Vector dir = p.getEyeLocation().getDirection().normalize().multiply(1.9);
            Snowball sb = p.launchProjectile(Snowball.class, dir);
            sb.setMetadata(META_SID, new FixedMetadataValue(this, Integer.valueOf(s.sid)));
            p.getWorld().playSound(p.getLocation(), org.bukkit.Sound.ENTITY_SNOWBALL_THROW, 0.9F, 1.3F);
        } else if (s.mode == PartyMode.BOMB_ARENA && name != null && name.contains("定时炸弹")) {
            e.setCancelled(true);
            placeBomb(s, p);
        }
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent e) {
        Projectile proj = e.getEntity();
        if (!proj.hasMetadata(META_SID)) return;
        int sid = proj.getMetadata(META_SID).get(0).asInt();
        boolean fromBot = proj.hasMetadata(META_BOT);
        Session target = null;
        for (Session s : sessions.values()) {
            if (s.sid == sid) { target = s; break; }
        }
        if (target == null) return;
        Player p = Bukkit.getPlayer(target.player);
        if (p == null) return;
        Entity hit = e.getHitEntity();
        if (!fromBot) {
            if (hit instanceof LivingEntity && target.entities.contains(hit.getUniqueId())) {
                LivingEntity le = (LivingEntity) hit;
                le.setNoDamageTicks(0);
                try { le.damage(target.mode == PartyMode.PAINTBALL ? 5.0D : 6.0D, p); } catch (Throwable ignored) {}
                Location hl = le.getLocation().add(0, le.getHeight() * 0.6, 0);
                target.world.spawnParticle(particle("ENCHANTED_HIT", "CRIT_MAGIC"), hl, 18, 0.3, 0.3, 0.3, 0.15);
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_ARROW_HIT_PLAYER, 1.0F, 1.3F);
            }
        } else if (hit != null && hit.getUniqueId().equals(p.getUniqueId())) {
            p.setNoDamageTicks(0);
            try { p.damage(3.0D); } catch (Throwable ignored) {}
            p.sendMessage(PREFIX + ChatColor.RED + "被 AI 彩弹击中 -3 生命！");
            p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_HURT, 1.0F, 1.2F);
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent e) {
        Entity ent = e.getEntity();
        Session s = sessionByEntity(ent.getUniqueId());
        if (s == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        s.entities.remove(ent.getUniqueId());
        s.bots.remove(ent.getUniqueId());
        if (s.mode == PartyMode.ZOMBIE_SIEGE) {
            s.kills++;
            Player p = Bukkit.getPlayer(s.player);
            if (p != null) {
                s.world.spawnParticle(org.bukkit.Particle.HEART, ent.getLocation().add(0, 1, 0), 4, 0.3, 0.3, 0.3, 0.01);
                p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8F, 1.2F);
            }
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Session s = playerSessions.get(p.getUniqueId());
        if (s == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setDeathMessage(null);
        endSession(s, false, "你在小游戏中阵亡了", true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Session s = playerSessions.get(p.getUniqueId());
        if (s != null) {
            restore(p, s.snap);
            endSession(s, false, "玩家退出", false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        Session vs = sessionByEntity(victim.getUniqueId());
        if (vs == null) return;
        if (vs.mode == PartyMode.ZOMBIE_SIEGE) return;
        Entity damager = e.getDamager();
        Player owner = Bukkit.getPlayer(vs.player);
        boolean byOwner = false;
        if (damager instanceof Player && owner != null && damager.getUniqueId().equals(owner.getUniqueId())) byOwner = true;
        if (damager instanceof Projectile) {
            Projectile pr = (Projectile) damager;
            if (pr.hasMetadata(META_SID)) {
                int sid = pr.getMetadata(META_SID).get(0).asInt();
                if (sid == vs.sid && !pr.hasMetadata(META_BOT)) byOwner = true;
            } else if (pr.getShooter() instanceof Player && owner != null && ((Player) pr.getShooter()).getUniqueId().equals(owner.getUniqueId())) {
                byOwner = true;
            }
        }
        if (!byOwner) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Session s = playerSessions.get(p.getUniqueId());
        if (s != null) {
            if (s.mode == PartyMode.SPEED_BUILDERS && s.state == 1) {
                Block b = e.getBlock();
                if (b.getY() == s.floorY && Math.abs(b.getX() - s.ax) <= 1 && Math.abs(b.getZ() - s.az) <= 1) return;
            }
            e.setCancelled(true);
            return;
        }
        for (Session other : sessions.values()) {
            if (other.world == e.getBlock().getWorld() && Math.abs(e.getBlock().getX() - other.ax) <= 30 && Math.abs(e.getBlock().getZ() - other.az) <= 30) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        Session s = playerSessions.get(p.getUniqueId());
        if (s != null) {
            if (s.mode == PartyMode.SPEED_BUILDERS) {
                if (s.state != 1) {
                    e.setCancelled(true);
                    p.sendMessage(PREFIX + ChatColor.YELLOW + "现在还是预览时间，先记住图案！");
                    return;
                }
                if (b.getY() == s.floorY && Math.abs(b.getX() - s.ax) <= 1 && Math.abs(b.getZ() - s.az) <= 1) {
                    return;
                }
            } else if (s.mode == PartyMode.SKY_WARS) {
                if (b.getY() >= s.floorY && b.getY() <= s.floorY + 6 && Math.abs(b.getX() - s.ax) <= 26 && Math.abs(b.getZ() - s.az) <= 23) {
                    Material m = b.getType();
                    if (m == Material.WHITE_WOOL || m == Material.COBBLESTONE || m == Material.IRON_BLOCK) return;
                }
            }
            e.setCancelled(true);
            return;
        }
        for (Session other : sessions.values()) {
            if (other.world == b.getWorld() && Math.abs(b.getX() - other.ax) <= 30 && Math.abs(b.getZ() - other.az) <= 30) {
                e.setCancelled(true);
                return;
            }
        }
    }
}
