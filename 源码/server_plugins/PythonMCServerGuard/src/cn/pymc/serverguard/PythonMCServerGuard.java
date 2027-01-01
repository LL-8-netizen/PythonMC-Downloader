package cn.pymc.serverguard;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * PythonMC 服务器管家：维护模式、公告、清理、智能监控、服主面板与管理员管理。
 */
public class PythonMCServerGuard extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.DARK_AQUA + "[服务器管家] " + ChatColor.RESET;
    private static final String OWNER_TITLE = ChatColor.DARK_RED + "服主面板";
    private static final String ADMIN_TITLE = ChatColor.DARK_RED + "管理员管理";

    private final Map<String, Long> firstJoinHint = new HashMap<String, Long>();
    private final Random random = new Random();
    private boolean maintenance = false;
    private long startedAt = 0L;
    private BukkitTask broadcastTask;
    private BukkitTask smartTask;
    private File stateFile;

    private final Set<UUID> managedAdmins = new HashSet<UUID>();
    private final Map<UUID, String> managedNames = new LinkedHashMap<UUID, String>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<UUID, PermissionAttachment>();
    private final Map<Integer, String> ownerActions = new HashMap<Integer, String>();
    private long lastAutoClean = 0L;
    private long lastLowTpsWarn = 0L;
    private long lastAutoSave = 0L;
    private int lowTpsStreak = 0;
    private long opsCacheTime = 0L;
    private final Set<UUID> level4Ops = new HashSet<UUID>();

    private static class OwnerHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class AdminHolder implements InventoryHolder {
        private Inventory inventory;
        final Map<Integer, UUID> targets = new HashMap<Integer, UUID>();
        String mode = "online";
        int page = 0;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class DiagHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class AnnounceHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int[] ANNOUNCE_SLOTS = new int[] {10, 12, 14, 16, 19, 21, 23, 25};
    private static final String[][] ANNOUNCE_PRESETS = new String[][] {
            {"&a[服务器公告] &f欢迎来到本服务器，祝大家游戏愉快！", "SERVER", "欢迎公告"},
            {"&e[活动公告] &f今晚 20:00 开启集体冒险活动，欢迎参加！", "FIREWORK_STAR", "活动预告"},
            {"&6[活动公告] &f服务器即将举行建筑大赛，敬请期待！", "BRICKS", "建筑大赛"},
            {"&c[维护提醒] &f服务器稍后将进行短暂维护，请提前保存进度。", "REDSTONE_TORCH", "维护提醒"},
            {"&b[维护完成] &f服务器维护已完成，大家可以继续游玩啦！", "LIME_DYE", "维护完成"},
            {"&d[新人福利] &f新玩家可在功能菜单的交易中心领取礼包，祝你好运！", "CHEST", "新人福利"},
            {"&a[和平提醒] &f请文明游戏，禁止恶意刷屏和破坏他人建筑。", "BOOK", "文明游戏"},
            {"&e[感谢公告] &f感谢大家的支持，服主会继续优化服务器体验！", "GOLD_INGOT", "感谢支持"}
    };

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------
    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        stateFile = new File(getDataFolder(), "state.yml");
        loadState();
        buildOwnerActions();
        startedAt = System.currentTimeMillis();
        if (getCommand("serverguard") != null) {
            getCommand("serverguard").setExecutor(this);
            getCommand("serverguard").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        startBroadcastTask();
        startSmartTask();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (managedAdmins.contains(p.getUniqueId())) {
                applyManagedAttachment(p);
            }
        }
        getLogger().info("服务器管家已加载：/sg 命令、/sg menu 服主面板、智能监控已启动");
    }

    @Override
    public void onDisable() {
        if (broadcastTask != null) {
            broadcastTask.cancel();
        }
        if (smartTask != null) {
            smartTask.cancel();
        }
        for (UUID id : new ArrayList<UUID>(attachments.keySet())) {
            Player p = Bukkit.getPlayer(id);
            PermissionAttachment att = attachments.remove(id);
            if (p != null && att != null) {
                try {
                    p.removeAttachment(att);
                } catch (Throwable ignored) {
                }
            }
        }
        saveState();
    }

    // ------------------------------------------------------------------
    // 状态保存
    // ------------------------------------------------------------------
    private void loadState() {
        managedAdmins.clear();
        managedNames.clear();
        if (stateFile != null && stateFile.isFile()) {
            try {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
                maintenance = y.getBoolean("maintenance", false);
                List<String> ids = y.getStringList("managed-admins");
                if (ids != null) {
                    for (String s : ids) {
                        try {
                            managedAdmins.add(UUID.fromString(s));
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (y.isConfigurationSection("managed-admin-names")) {
                    for (String key : y.getConfigurationSection("managed-admin-names").getKeys(false)) {
                        try {
                            managedNames.put(UUID.fromString(key), y.getString("managed-admin-names." + key, ""));
                        } catch (Exception ignored) {
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void saveState() {
        if (stateFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration y = new YamlConfiguration();
            y.set("maintenance", maintenance);
            List<String> ids = new ArrayList<String>();
            for (UUID id : managedAdmins) {
                ids.add(id.toString());
            }
            y.set("managed-admins", ids);
            for (Map.Entry<UUID, String> e : managedNames.entrySet()) {
                y.set("managed-admin-names." + e.getKey().toString(), e.getValue());
            }
            y.save(stateFile);
        } catch (Exception ex) {
            getLogger().warning("保存管家状态失败：" + ex.getMessage());
        }
    }

    private void buildOwnerActions() {
        ownerActions.clear();
        ownerActions.put(10, "admins");
        ownerActions.put(12, "diag");
        ownerActions.put(14, "announce");
        ownerActions.put(16, "maintenance");
        ownerActions.put(19, "clean");
        ownerActions.put(21, "save");
        ownerActions.put(23, "optimize");
        ownerActions.put(25, "reload");
        ownerActions.put(28, "toggle-clean");
        ownerActions.put(30, "toggle-save");
        ownerActions.put(32, "toggle-smart");
        ownerActions.put(34, "refresh");
        ownerActions.put(45, "mainmenu");
        ownerActions.put(49, "close");
    }

    // ------------------------------------------------------------------
    // 身份与权限
    // ------------------------------------------------------------------
    private Set<UUID> readLevel4Ops() {
        long now = System.currentTimeMillis();
        if (now - opsCacheTime < 3000L) {
            return level4Ops;
        }
        opsCacheTime = now;
        level4Ops.clear();
        try {
            File root = getDataFolder().getParentFile() == null ? null : getDataFolder().getParentFile().getParentFile();
            if (root == null) {
                return level4Ops;
            }
            File ops = new File(root, "ops.json");
            if (!ops.isFile()) {
                return level4Ops;
            }
            String text = new String(Files.readAllBytes(ops.toPath()), StandardCharsets.UTF_8);
            Pattern pu = Pattern.compile("\"uuid\"\\s*:\\s*\"([^\"]+)\"");
            Pattern pl = Pattern.compile("\"level\"\\s*:\\s*(\\d+)");
            Pattern pb = Pattern.compile("\"bypassesPlayerLimit\"\\s*:\\s*true");
            String[] blocks = text.split("\\}");
            Set<UUID> allLevel4 = new HashSet<UUID>();
            Set<UUID> flagged = new HashSet<UUID>();
            for (int i = 0; i < blocks.length; i++) {
                Matcher mu = pu.matcher(blocks[i]);
                Matcher ml = pl.matcher(blocks[i]);
                if (mu.find() && ml.find()) {
                    try {
                        int level = Integer.parseInt(ml.group(1));
                        if (level >= 4) {
                            UUID id = UUID.fromString(mu.group(1));
                            allLevel4.add(id);
                            if (pb.matcher(blocks[i]).find()) {
                                flagged.add(id);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (!flagged.isEmpty()) {
                level4Ops.addAll(flagged);
            } else {
                level4Ops.addAll(allLevel4);
            }
        } catch (Throwable ignored) {
        }
        return level4Ops;
    }

    private boolean isOwner(Player p) {
        if (p == null) {
            return false;
        }
        UUID id = p.getUniqueId();
        Set<UUID> ops = readLevel4Ops();
        if (!ops.isEmpty() && ops.contains(id)) {
            return true;
        }
        if (ops.isEmpty() && p.isOp()) {
            return true;
        }
        List<String> extra = getConfig().getStringList("owners");
        if (extra != null) {
            for (String s : extra) {
                if (s != null && (s.equalsIgnoreCase(id.toString()) || s.equalsIgnoreCase(p.getName()))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isOwnerSender(CommandSender sender) {
        if (sender instanceof ConsoleCommandSender) {
            return true;
        }
        if (sender instanceof Player) {
            return isOwner((Player) sender);
        }
        return false;
    }

    private boolean isAdmin(Player p) {
        return p != null && (isOwner(p) || p.isOp() || p.hasPermission("pythonmc.admin")
                || managedAdmins.contains(p.getUniqueId()));
    }

    private void applyManagedAttachment(Player p) {
        UUID id = p.getUniqueId();
        PermissionAttachment old = attachments.remove(id);
        if (old != null) {
            try {
                p.removeAttachment(old);
            } catch (Throwable ignored) {
            }
        }
        try {
            PermissionAttachment att = p.addAttachment(this);
            att.setPermission("pythonmc.admin", true);
            att.setPermission("pythonmc.serverguard.bypass", true);
            attachments.put(id, att);
        } catch (Throwable ignored) {
        }
    }

    private void removeManagedAttachment(Player p) {
        PermissionAttachment old = attachments.remove(p.getUniqueId());
        if (old != null) {
            try {
                p.removeAttachment(old);
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean addManagedAdmin(Player target) {
        UUID id = target.getUniqueId();
        if (isOwner(target)) {
            return false;
        }
        managedAdmins.add(id);
        managedNames.put(id, target.getName());
        applyManagedAttachment(target);
        saveState();
        return true;
    }

    private boolean removeAdmin(Player target) {
        UUID id = target.getUniqueId();
        if (isOwner(target)) {
            return false;
        }
        boolean changed = managedAdmins.remove(id);
        managedNames.remove(id);
        removeManagedAttachment(target);
        if (target.isOp()) {
            target.setOp(false);
            opsCacheTime = 0L;
            changed = true;
        }
        if (changed) {
            saveState();
        }
        return changed;
    }

    // ------------------------------------------------------------------
    // 定时广播与智能管家
    // ------------------------------------------------------------------
    private void startBroadcastTask() {
        if (broadcastTask != null) {
            broadcastTask.cancel();
            broadcastTask = null;
        }
        if (!getConfig().getBoolean("auto-broadcast", true)) {
            return;
        }
        long seconds = getConfig().getLong("interval-seconds", 300L);
        if (seconds < 30L) {
            seconds = 30L;
        }
        final List<String> tips = getConfig().getStringList("tips");
        if (tips == null || tips.isEmpty()) {
            return;
        }
        broadcastTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                if (Bukkit.getOnlinePlayers().isEmpty()) {
                    return;
                }
                String tip = tips.get(random.nextInt(tips.size()));
                Bukkit.broadcastMessage(PREFIX + ChatColor.YELLOW + ChatColor.translateAlternateColorCodes('&', tip));
            }
        }, seconds * 20L, seconds * 20L);
    }

    private void startSmartTask() {
        if (smartTask != null) {
            smartTask.cancel();
        }
        smartTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                smartTick();
            }
        }, 200L, 200L);
    }

    private double currentTps() {
        try {
            Object server = Bukkit.getServer();
            Method m = server.getClass().getMethod("getTPS");
            Object r = m.invoke(server);
            if (r instanceof double[]) {
                double[] arr = (double[]) r;
                if (arr.length > 0) {
                    return arr[0];
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Method m = Bukkit.class.getMethod("getTPS");
            Object r = m.invoke(null);
            if (r instanceof double[]) {
                double[] arr = (double[]) r;
                if (arr.length > 0) {
                    return arr[0];
                }
            }
        } catch (Throwable ignored) {
        }
        return 20.0;
    }

    private boolean smartEnabled() {
        return getConfig().getBoolean("smart.enabled", true);
    }

    private int countDroppedItems() {
        int count = 0;
        for (World w : Bukkit.getWorlds()) {
            for (Item it : w.getEntitiesByClass(Item.class)) {
                count++;
            }
        }
        return count;
    }

    private int countAllEntities() {
        int count = 0;
        for (World w : Bukkit.getWorlds()) {
            count += w.getEntities().size();
        }
        return count;
    }

    private void smartTick() {
        if (!smartEnabled()) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            int online = Bukkit.getOnlinePlayers().size();

            // 1) 自动保存
            if (getConfig().getBoolean("smart.auto-save", true) && online > 0) {
                long interval = getConfig().getLong("smart.auto-save-seconds", 600L);
                if (interval < 60L) {
                    interval = 60L;
                }
                if (now - lastAutoSave >= interval * 1000L) {
                    lastAutoSave = now;
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
                    getLogger().info("智能管家：已自动保存世界");
                }
            }

            // 2) 掉落物智能清理
            if (getConfig().getBoolean("smart.auto-clean-drops", true) && online > 0) {
                int threshold = getConfig().getInt("smart.clear-drops-threshold", 150);
                long interval = getConfig().getLong("smart.clean-interval-seconds", 120L);
                if (interval < 30L) {
                    interval = 30L;
                }
                if (now - lastAutoClean >= interval * 1000L && countDroppedItems() >= threshold) {
                    int removed = cleanAllDrops();
                    lastAutoClean = now;
                    if (removed > 0) {
                        Bukkit.broadcastMessage(PREFIX + ChatColor.GREEN + "地面掉落物过多（" + threshold
                                + " 个以上），智能管家已自动清理 " + removed + " 个掉落物。");
                    }
                }
            }

            // 3) TPS 监控
            double tps = currentTps();
            double low = getConfig().getDouble("smart.low-tps-threshold", 14.0);
            if (tps < low) {
                lowTpsStreak++;
            } else {
                lowTpsStreak = 0;
            }
            if (lowTpsStreak >= 2 && now - lastLowTpsWarn >= 120000L && online > 0) {
                lastLowTpsWarn = now;
                lowTpsStreak = 0;
                int entities = countAllEntities();
                int drops = countDroppedItems();
                String warn = "检测到服务器 TPS 偏低（" + String.format(Locale.ENGLISH, "%.1f", tps)
                        + "），实体 " + entities + " 个，掉落物 " + drops
                        + " 个。请打开服主面板点击「智能诊断」查看原因与建议。";
                notifyAdmins(ChatColor.RED + warn);
                getLogger().warning("智能管家：" + warn);
            }
        } catch (Throwable t) {
            getLogger().warning("智能管家任务异常：" + t.getMessage());
        }
    }

    private void notifyAdmins(String message) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isAdmin(p)) {
                p.sendMessage(PREFIX + message);
            }
        }
    }

    private int cleanAllDrops() {
        int removed = 0;
        for (World w : Bukkit.getWorlds()) {
            for (Item it : new ArrayList<Item>(w.getEntitiesByClass(Item.class))) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    private String maintenanceMessage() {
        return ChatColor.translateAlternateColorCodes('&', getConfig().getString("maintenance-message", "&c服务器正在维护中，请稍后再加入。"));
    }

    @EventHandler
    public void onLogin(PlayerLoginEvent e) {
        if (!maintenance) {
            return;
        }
        Player p = e.getPlayer();
        if (p.isOp() || p.hasPermission("pythonmc.serverguard.bypass") || managedAdmins.contains(p.getUniqueId())) {
            return;
        }
        e.setResult(PlayerLoginEvent.Result.KICK_OTHER);
        e.setKickMessage(maintenanceMessage());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (managedAdmins.contains(p.getUniqueId())) {
            applyManagedAttachment(p);
            p.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，打开功能菜单（按 B 键）即可使用管理员面板。");
        }
        if (!p.hasPlayedBefore()) {
            Bukkit.broadcastMessage(ChatColor.GREEN + "欢迎新玩家 " + ChatColor.GOLD + p.getName()
                    + ChatColor.GREEN + " 加入服务器！打开背包里的「功能菜单」即可使用交易系统、有趣玩法、管理员面板和服主面板。");
            p.sendMessage(PREFIX + ChatColor.YELLOW + "已将「功能菜单」放进你的背包，右键即可打开全部功能，无需输入命令。");
        }
        if (maintenance && (isAdmin(p) || p.isOp())) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "当前服务器处于维护模式，普通玩家暂时无法加入。");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        attachments.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------
    // 面板 GUI
    // ------------------------------------------------------------------
    private static ItemStack icon(String fallbackId, String... ids) {
        Material m = null;
        for (String id : ids) {
            m = Material.matchMaterial(id);
            if (m != null) {
                break;
            }
        }
        if (m == null) {
            m = Material.matchMaterial(fallbackId);
        }
        if (m == null) {
            m = Material.PAPER;
        }
        return new ItemStack(m, 1);
    }

    private static ItemStack button(ItemStack item, String name, String... loreLines) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> lore = new ArrayList<String>();
            for (String line : loreLines) {
                lore.add(line);
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static ItemStack button(String fallbackId, String name, String... loreLines) {
        return button(icon(fallbackId, fallbackId), name, loreLines);
    }

    private void fillGlass(Inventory inv, String fallback) {
        Material glass = Material.matchMaterial("GRAY_STAINED_GLASS_PANE");
        if (glass == null) {
            glass = Material.matchMaterial("STAINED_GLASS_PANE");
        }
        if (glass == null) {
            return;
        }
        ItemStack pane = new ItemStack(glass, 1);
        ItemMeta pm = pane.getItemMeta();
        if (pm != null) {
            pm.setDisplayName(" ");
            pane.setItemMeta(pm);
        }
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
    }

    private static void addWrappedLore(List<String> lore, String text, int width) {
        String plain = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', text));
        if (plain == null) {
            plain = "";
        }
        if (plain.isEmpty()) {
            lore.add(ChatColor.GRAY + " ");
            return;
        }
        for (int i = 0; i < plain.length(); i += width) {
            lore.add(ChatColor.GRAY + plain.substring(i, Math.min(plain.length(), i + width)));
        }
    }

    private static ItemStack buttonList(ItemStack item, String name, List<String> lore) {
        return button(item, name, lore.toArray(new String[lore.size()]));
    }

    private Inventory createOwnerPanel(Player p) {
        OwnerHolder holder = new OwnerHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, OWNER_TITLE);
        holder.setInventory(inv);
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        double tps = currentTps();
        boolean smartOn = smartEnabled();
        boolean autoClean = getConfig().getBoolean("smart.auto-clean-drops", true);
        boolean autoSave = getConfig().getBoolean("smart.auto-save", true);
        List<String> status = new ArrayList<String>();
        status.add(ChatColor.GRAY + "TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", tps)
                + ChatColor.GRAY + "  在线：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size() + "/" + Bukkit.getMaxPlayers() + " 人");
        status.add(ChatColor.GRAY + "运行时间：" + ChatColor.WHITE + uptimeText());
        status.add(ChatColor.GRAY + "内存：" + ChatColor.WHITE + memoryText()
                + ChatColor.GRAY + "  实体：" + ChatColor.WHITE + countAllEntities());
        status.add(ChatColor.GRAY + "掉落物：" + ChatColor.WHITE + countDroppedItems()
                + ChatColor.GRAY + "  已加载区块：" + ChatColor.WHITE + loadedChunks());
        status.add(ChatColor.GRAY + "维护模式：" + (maintenance ? ChatColor.RED + "开启" : ChatColor.GREEN + "关闭")
                + ChatColor.GRAY + "  托管管理员：" + ChatColor.WHITE + managedAdmins.size() + " 人");
        status.add(ChatColor.GRAY + "智能监控：" + (smartOn ? ChatColor.GREEN + "已开启" : ChatColor.RED + "已关闭")
                + ChatColor.GRAY + "  自动清理：" + (autoClean ? ChatColor.GREEN + "开" : ChatColor.RED + "关")
                + ChatColor.GRAY + "  自动保存：" + (autoSave ? ChatColor.GREEN + "开" : ChatColor.RED + "关"));
        inv.setItem(4, buttonList(icon("BOOK", "BOOK"), ChatColor.GOLD + "" + ChatColor.BOLD + "服务器总览 · 服主：" + p.getName(), status));

        inv.setItem(10, button(icon("NETHER_STAR", "NETHER_STAR"), ChatColor.GOLD + "管理员管理",
                ChatColor.GRAY + "查看在线玩家和托管管理员名单",
                ChatColor.GRAY + "点击头像即可设为管理员或移除权限",
                ChatColor.GRAY + "离线托管管理员也能在这里移除",
                ChatColor.YELLOW + "点击打开管理员管理"));
        inv.setItem(12, button(icon("COMPASS", "COMPASS"), ChatColor.AQUA + "智能诊断",
                ChatColor.GRAY + "分析 TPS、内存、实体、掉落物和区块",
                ChatColor.GRAY + "自动给出原因与一键处理按钮",
                ChatColor.YELLOW + "点击打开诊断面板"));
        inv.setItem(14, button(icon("BELL", "BELL", "NOTE_BLOCK", "PAPER"), ChatColor.LIGHT_PURPLE + "全服公告",
                ChatColor.GRAY + "打开公告中心，里面有 8 条常用公告",
                ChatColor.GRAY + "点击任意一条即可立即全服广播",
                ChatColor.YELLOW + "点击打开公告中心"));
        inv.setItem(16, button(icon("REDSTONE_TORCH", "REDSTONE_TORCH", "REDSTONE"), ChatColor.GOLD + "切换维护模式",
                ChatColor.GRAY + "当前：" + (maintenance ? ChatColor.RED + "开启" : ChatColor.GREEN + "关闭"),
                ChatColor.GRAY + "开启后普通玩家暂时无法加入服务器",
                ChatColor.YELLOW + "点击切换"));
        inv.setItem(19, button(icon("LAVA_BUCKET", "LAVA_BUCKET", "BUCKET"), ChatColor.RED + "清理掉落物",
                ChatColor.GRAY + "清理全部世界地上的掉落物",
                ChatColor.GRAY + "当前掉落物：" + countDroppedItems() + " 个",
                ChatColor.YELLOW + "点击立即清理"));
        inv.setItem(21, button(icon("BOOK", "BOOK"), ChatColor.GREEN + "保存世界",
                ChatColor.GRAY + "执行 save-all 保存全部世界",
                ChatColor.YELLOW + "点击立即保存"));
        inv.setItem(23, button(icon("DIAMOND_PICKAXE", "DIAMOND_PICKAXE", "IRON_PICKAXE"), ChatColor.GOLD + "" + ChatColor.BOLD + "一键优化",
                ChatColor.GRAY + "同时清理掉落物并保存全部世界",
                ChatColor.GRAY + "结果会通知服主与所有管理员",
                ChatColor.YELLOW + "点击一键优化"));
        inv.setItem(25, button(icon("PAPER", "PAPER", "BOOK"), ChatColor.YELLOW + "重载配置",
                ChatColor.GRAY + "重新读取 config.yml 的提示与管家设置",
                ChatColor.YELLOW + "点击重载"));
        inv.setItem(28, button(icon("HOPPER", "HOPPER", "CHEST"), ChatColor.AQUA + "自动清理掉落物",
                ChatColor.GRAY + "当前：" + (autoClean ? ChatColor.GREEN + "已开启" : ChatColor.RED + "已关闭"),
                ChatColor.GRAY + "开启后地面掉落物达到阈值自动清理",
                ChatColor.YELLOW + "点击切换开关"));
        inv.setItem(30, button(icon("CLOCK", "CLOCK", "WATCH"), ChatColor.AQUA + "自动保存世界",
                ChatColor.GRAY + "当前：" + (autoSave ? ChatColor.GREEN + "已开启" : ChatColor.RED + "已关闭"),
                ChatColor.GRAY + "开启后管家会定时自动保存世界",
                ChatColor.YELLOW + "点击切换开关"));
        inv.setItem(32, button(icon("GLOWSTONE", "GLOWSTONE", "GLOWSTONE_DUST"), ChatColor.AQUA + "智能监控总开关",
                ChatColor.GRAY + "当前：" + (smartOn ? ChatColor.GREEN + "已开启" : ChatColor.RED + "已关闭"),
                ChatColor.GRAY + "关闭后自动清理、自动保存和 TPS 监控都会暂停",
                ChatColor.YELLOW + "点击切换开关"));
        inv.setItem(34, button(icon("SUNFLOWER", "SUNFLOWER", "YELLOW_FLOWER"), ChatColor.WHITE + "刷新面板",
                ChatColor.GRAY + "重新读取服务器最新状态",
                ChatColor.YELLOW + "点击刷新"));
        inv.setItem(45, button(icon("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭面板",
                ChatColor.GRAY + "关闭服主面板"));
        return inv;
    }

    private Inventory createDiagPanel(Player p) {
        DiagHolder holder = new DiagHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_AQUA + "智能诊断");
        holder.setInventory(inv);
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        double tps = currentTps();
        int entities = countAllEntities();
        int drops = countDroppedItems();
        int chunks = loadedChunks();
        double memRatio = memoryRatio();
        boolean healthy = tps >= 19.0 && drops < 100 && entities < 2000 && memRatio < 0.85;
        boolean warning = tps >= 14.0 && drops < 150 && entities < 3000 && memRatio < 0.9;
        ChatColor conclusionColor = healthy ? ChatColor.GREEN : (warning ? ChatColor.YELLOW : ChatColor.RED);
        String conclusion = healthy ? "服务器状态：非常健康" : (warning ? "服务器状态：良好，建议留意" : "服务器状态：需要优化");
        inv.setItem(4, button(icon("COMPASS", "COMPASS"), conclusionColor + "" + ChatColor.BOLD + conclusion,
                ChatColor.GRAY + "TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", tps)
                        + ChatColor.GRAY + "  在线：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size() + " 人",
                ChatColor.GRAY + "内存：" + ChatColor.WHITE + memoryText()
                        + ChatColor.GRAY + "  掉落物：" + ChatColor.WHITE + drops + " 个",
                ChatColor.GRAY + "下方是指标卡片与处理建议，所有按钮均可直接点击"));

        inv.setItem(9, button(icon("CLOCK", "CLOCK", "WATCH"), ChatColor.GOLD + "TPS 指标",
                ChatColor.GRAY + "当前 TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", tps) + " / 20.0",
                ChatColor.GRAY + "状态：" + (tps >= 19.0 ? ChatColor.GREEN + "流畅" : (tps >= 14.0 ? ChatColor.YELLOW + "略低" : ChatColor.RED + "过低"))));
        inv.setItem(11, button(icon("PAPER", "PAPER", "BOOK"), ChatColor.GOLD + "内存占用",
                ChatColor.GRAY + "已用内存：" + ChatColor.WHITE + memoryText(),
                ChatColor.GRAY + "占用比例：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.0f%%", memRatio * 100.0),
                ChatColor.GRAY + "状态：" + (memRatio >= 0.85 ? ChatColor.RED + "偏高" : ChatColor.GREEN + "正常")));
        inv.setItem(13, button(icon("BONE", "BONE", "STICK"), ChatColor.GOLD + "实体总数",
                ChatColor.GRAY + "全部世界实体：" + ChatColor.WHITE + entities + " 个",
                ChatColor.GRAY + "状态：" + (entities >= 2000 ? ChatColor.YELLOW + "偏高" : ChatColor.GREEN + "正常")));
        inv.setItem(15, button(icon("LAVA_BUCKET", "LAVA_BUCKET", "BUCKET"), ChatColor.GOLD + "地面掉落物",
                ChatColor.GRAY + "地上掉落物：" + ChatColor.WHITE + drops + " 个",
                ChatColor.GRAY + "状态：" + (drops >= 100 ? ChatColor.YELLOW + "较多" : ChatColor.GREEN + "正常")));
        inv.setItem(17, button(icon("MAP", "MAP", "PAPER"), ChatColor.GOLD + "已加载区块",
                ChatColor.GRAY + "当前已加载：" + ChatColor.WHITE + chunks + " 个区块",
                ChatColor.GRAY + "视距越大，加载区块越多"));

        List<String> advice = diagnoseAdvice();
        int[] adviceSlots = new int[] {20, 22, 24, 26};
        for (int i = 0; i < adviceSlots.length; i++) {
            if (i < advice.size()) {
                List<String> lore = new ArrayList<String>();
                addWrappedLore(lore, advice.get(i), 19);
                lore.add(ChatColor.YELLOW + "可按下方按钮快速处理");
                inv.setItem(adviceSlots[i], buttonList(icon("PAPER", "PAPER", "BOOK"),
                        ChatColor.GOLD + "处理建议 #" + (i + 1), lore));
            } else {
                inv.setItem(adviceSlots[i], button(icon("LIME_DYE", "LIME_DYE", "INK_SACK"),
                        ChatColor.GREEN + "无需处理",
                        ChatColor.GRAY + "这项状态正常，保持观察即可"));
            }
        }
        inv.setItem(29, button(icon("DIAMOND_PICKAXE", "DIAMOND_PICKAXE", "IRON_PICKAXE"), ChatColor.GOLD + "" + ChatColor.BOLD + "一键优化",
                ChatColor.GRAY + "清理全部掉落物并保存世界",
                ChatColor.YELLOW + "点击一键优化"));
        inv.setItem(31, button(icon("LAVA_BUCKET", "LAVA_BUCKET", "BUCKET"), ChatColor.RED + "清理掉落物",
                ChatColor.GRAY + "立即清理全部世界地上的掉落物",
                ChatColor.YELLOW + "点击清理"));
        inv.setItem(33, button(icon("BOOK", "BOOK"), ChatColor.GREEN + "保存世界",
                ChatColor.GRAY + "立即执行 save-all 保存世界",
                ChatColor.YELLOW + "点击保存"));
        inv.setItem(35, button(icon("COMPASS", "COMPASS"), ChatColor.AQUA + "刷新诊断",
                ChatColor.GRAY + "重新检测服务器各项指标",
                ChatColor.YELLOW + "点击刷新"));
        inv.setItem(45, button(icon("BOOK", "PAPER"), ChatColor.YELLOW + "返回服主面板",
                ChatColor.GRAY + "返回服主面板"));
        inv.setItem(49, button(icon("PAPER", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(53, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭",
                ChatColor.GRAY + "关闭智能诊断"));
        return inv;
    }

    private Inventory createAnnouncePanel() {
        AnnounceHolder holder = new AnnounceHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_PURPLE + "公告中心");
        holder.setInventory(inv);
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        inv.setItem(4, button(icon("BELL", "BELL", "NOTE_BLOCK", "PAPER"), ChatColor.GOLD + "" + ChatColor.BOLD + "全服公告中心",
                ChatColor.GRAY + "点击下面任意一条预设公告即可立即全服广播",
                ChatColor.GRAY + "共 8 条常用公告，全部点击即可发送",
                ChatColor.GRAY + "没有复杂的命令，服主快速发公告"));
        for (int i = 0; i < ANNOUNCE_SLOTS.length && i < ANNOUNCE_PRESETS.length; i++) {
            String[] preset = ANNOUNCE_PRESETS[i];
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "广播内容：");
            addWrappedLore(lore, preset[0], 19);
            lore.add(ChatColor.YELLOW + "点击立即全服广播");
            inv.setItem(ANNOUNCE_SLOTS[i], buttonList(icon("PAPER", preset[1], "PAPER"),
                    ChatColor.GOLD + "公告 #" + (i + 1) + " · " + preset[2], lore));
        }
        inv.setItem(45, button(icon("BOOK", "PAPER"), ChatColor.YELLOW + "返回服主面板",
                ChatColor.GRAY + "返回服主面板"));
        inv.setItem(49, button(icon("PAPER", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(53, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭",
                ChatColor.GRAY + "关闭公告中心"));
        return inv;
    }

    private Inventory createAdminPanel(Player viewer, String mode, int page) {
        if (!"managed".equals(mode)) {
            mode = "online";
        }
        AdminHolder holder = new AdminHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ADMIN_TITLE);
        holder.setInventory(inv);
        holder.mode = mode;
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        List<UUID> ids = new ArrayList<UUID>();
        if ("managed".equals(mode)) {
            for (UUID id : managedNames.keySet()) {
                if (managedAdmins.contains(id)) {
                    ids.add(id);
                }
            }
        } else {
            for (Player online : Bukkit.getOnlinePlayers()) {
                ids.add(online.getUniqueId());
            }
        }
        int pageSize = 36;
        int maxPage = Math.max(0, (ids.size() - 1) / pageSize);
        if (page < 0) {
            page = 0;
        }
        if (page > maxPage) {
            page = maxPage;
        }
        holder.page = page;
        inv.setItem(0, button(icon("PLAYER_HEAD", "PLAYER_HEAD", "SKULL_ITEM"),
                ("online".equals(mode) ? ChatColor.GREEN + "▶ 在线玩家" : ChatColor.GRAY + "在线玩家"),
                ChatColor.GRAY + "在线 " + Bukkit.getOnlinePlayers().size() + " 人",
                ChatColor.GRAY + "点击头像设为管理员 / 移除管理员",
                "online".equals(mode) ? ChatColor.GREEN + "当前正在查看" : ChatColor.YELLOW + "点击切换"));
        inv.setItem(1, button(icon("NAME_TAG", "NAME_TAG", "PAPER"),
                ("managed".equals(mode) ? ChatColor.GREEN + "▶ 托管管理员" : ChatColor.GRAY + "托管管理员"),
                ChatColor.GRAY + "共 " + managedAdmins.size() + " 人（含离线）",
                ChatColor.GRAY + "点击管理名单，离线也能移除",
                "managed".equals(mode) ? ChatColor.GREEN + "当前正在查看" : ChatColor.YELLOW + "点击切换"));
        inv.setItem(4, button(icon("NETHER_STAR", "NETHER_STAR", "PAPER"), ChatColor.GOLD + "" + ChatColor.BOLD + "管理员管理",
                ChatColor.GRAY + "在线玩家：" + Bukkit.getOnlinePlayers().size() + " 人",
                ChatColor.GRAY + "托管管理员：" + managedAdmins.size() + " 人",
                ChatColor.GRAY + "点击玩家头像即可设为管理员或移除管理员"));
        int start = page * pageSize;
        int shown = 0;
        for (int i = 0; i < pageSize; i++) {
            int idx = start + i;
            if (idx >= ids.size()) {
                break;
            }
            int slot = 9 + i;
            UUID id = ids.get(idx);
            Player target = Bukkit.getPlayer(id);
            boolean online = target != null && target.isOnline();
            String name = online ? target.getName() : managedNames.get(id);
            if (name == null || name.isEmpty()) {
                name = id.toString().substring(0, 8) + "…";
            }
            boolean owner = online && isOwner(target);
            boolean managed = managedAdmins.contains(id);
            boolean op = online && target.isOp();
            String status;
            String hint;
            ChatColor nameColor;
            if (owner) {
                status = ChatColor.GOLD + "服主（开服者）";
                hint = ChatColor.GRAY + "服主身份不能在这里修改";
                nameColor = ChatColor.GOLD;
            } else if (online) {
                if (managed) {
                    status = ChatColor.GREEN + "托管管理员（在线）";
                    hint = ChatColor.RED + "点击移除管理员权限";
                    nameColor = ChatColor.GREEN;
                } else if (op || target.hasPermission("pythonmc.admin")) {
                    status = ChatColor.YELLOW + "OP / 管理员";
                    hint = ChatColor.RED + "点击移除管理员权限";
                    nameColor = ChatColor.YELLOW;
                } else {
                    status = ChatColor.GRAY + "普通玩家";
                    hint = ChatColor.GREEN + "点击设为管理员";
                    nameColor = ChatColor.WHITE;
                }
            } else {
                if (managed) {
                    status = ChatColor.YELLOW + "托管管理员（离线）";
                    hint = ChatColor.RED + "点击从托管名单移除";
                    nameColor = ChatColor.YELLOW;
                } else {
                    status = ChatColor.GRAY + "离线玩家";
                    hint = ChatColor.GRAY + "点击刷新列表";
                    nameColor = ChatColor.GRAY;
                }
            }
            ItemStack head = new ItemStack(icon("PLAYER_HEAD", "PLAYER_HEAD", "SKULL_ITEM").getType(), 1);
            inv.setItem(slot, button(head, nameColor + name,
                    ChatColor.GRAY + "身份：" + status,
                    ChatColor.GRAY + "UUID：" + id.toString().substring(0, 8) + "…",
                    hint));
            holder.targets.put(Integer.valueOf(slot), id);
            shown++;
        }
        if (shown == 0) {
            inv.setItem(22, button("PAPER",
                    "managed".equals(mode) ? ChatColor.GREEN + "暂无托管管理员" : ChatColor.GREEN + "当前没有在线玩家",
                    ChatColor.GRAY + "切换上方标签可查看另一类名单"));
        }
        if (page > 0) {
            inv.setItem(45, button(icon("ARROW", "ARROW", "STICK"), ChatColor.YELLOW + "上一页",
                    ChatColor.GRAY + "前往第 " + page + " / " + (maxPage + 1) + " 页"));
        }
        inv.setItem(47, button(icon("PAPER", "PAPER", "BOOK"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, button(icon("PAPER", "PAPER"), ChatColor.WHITE + "第 " + (page + 1) + " / " + (maxPage + 1) + " 页",
                ChatColor.GRAY + "当前列表：" + ("managed".equals(mode) ? "托管管理员" : "在线玩家"),
                ChatColor.GRAY + "本页 " + shown + " 人，共 " + ids.size() + " 人"));
        inv.setItem(51, button(icon("BOOK", "BOOK"), ChatColor.YELLOW + "返回服主面板",
                ChatColor.GRAY + "返回服主面板"));
        if (page < maxPage) {
            inv.setItem(53, button(icon("ARROW", "ARROW", "STICK"), ChatColor.YELLOW + "下一页",
                    ChatColor.GRAY + "前往第 " + (page + 2) + " / " + (maxPage + 1) + " 页"));
        }
        return inv;
    }

    private void openOwnerPanel(Player p) {
        p.openInventory(createOwnerPanel(p));
    }

    private void openAdminPanel(Player p) {
        openAdminPanel(p, "online", 0);
    }

    private void openAdminPanel(Player p, String mode, int page) {
        p.openInventory(createAdminPanel(p, mode, page));
    }

    private void openDiagPanel(Player p) {
        p.openInventory(createDiagPanel(p));
    }

    private void openAnnouncePanel(Player p) {
        p.openInventory(createAnnouncePanel());
    }

    private void openMainMenu(Player p) {
        p.closeInventory();
        Bukkit.dispatchCommand(p, "b");
    }

    private int announceIndexAt(int raw) {
        for (int i = 0; i < ANNOUNCE_SLOTS.length; i++) {
            if (ANNOUNCE_SLOTS[i] == raw) {
                return i;
            }
        }
        return -1;
    }

    private void doOptimize(Player p) {
        int n = cleanAllDrops();
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
        p.sendMessage(PREFIX + ChatColor.GREEN + "一键优化完成：清理掉落物 " + n + " 个，并已保存全部世界。");
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other != p && isAdmin(other)) {
                other.sendMessage(PREFIX + ChatColor.AQUA + "服主执行了一键优化：清理掉落物 " + n + " 个并保存了世界。");
            }
        }
    }

    private void toggleSmartOption(Player p, String path, String label) {
        boolean next = !getConfig().getBoolean(path, true);
        getConfig().set(path, next);
        saveConfig();
        p.sendMessage(PREFIX + ChatColor.GREEN + label + " 已" + (next ? "开启" : "关闭") + "。");
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || top.getHolder() == null) {
            return;
        }
        Object holder = top.getHolder();
        if (!(holder instanceof OwnerHolder) && !(holder instanceof AdminHolder)
                && !(holder instanceof DiagHolder) && !(holder instanceof AnnounceHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (!isOwner(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "服主面板仅服主（开服务器的玩家）可用。");
            p.closeInventory();
            return;
        }
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) {
            return;
        }
        if (holder instanceof OwnerHolder) {
            String action = ownerActions.get(Integer.valueOf(raw));
            if (action == null) {
                return;
            }
            if (action.equals("close")) {
                p.closeInventory();
            } else if (action.equals("mainmenu")) {
                openMainMenu(p);
            } else if (action.equals("admins")) {
                openAdminPanel(p, "online", 0);
            } else if (action.equals("diag")) {
                openDiagPanel(p);
            } else if (action.equals("announce")) {
                openAnnouncePanel(p);
            } else if (action.equals("maintenance")) {
                setMaintenance(!maintenance);
                openOwnerPanel(p);
            } else if (action.equals("clean")) {
                int n = cleanAllDrops();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已清理 " + n + " 个掉落物。");
                openOwnerPanel(p);
            } else if (action.equals("save")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
                p.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
                openOwnerPanel(p);
            } else if (action.equals("optimize")) {
                doOptimize(p);
                openOwnerPanel(p);
            } else if (action.equals("reload")) {
                reloadConfig();
                buildOwnerActions();
                startBroadcastTask();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已重新加载服务器管家配置。");
                openOwnerPanel(p);
            } else if (action.equals("toggle-clean")) {
                toggleSmartOption(p, "smart.auto-clean-drops", "自动清理掉落物");
                openOwnerPanel(p);
            } else if (action.equals("toggle-save")) {
                toggleSmartOption(p, "smart.auto-save", "自动保存世界");
                openOwnerPanel(p);
            } else if (action.equals("toggle-smart")) {
                toggleSmartOption(p, "smart.enabled", "智能监控");
                openOwnerPanel(p);
            } else if (action.equals("refresh")) {
                openOwnerPanel(p);
            }
            return;
        }
        if (holder instanceof DiagHolder) {
            if (raw == 29) {
                doOptimize(p);
                openDiagPanel(p);
            } else if (raw == 31) {
                int n = cleanAllDrops();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已清理 " + n + " 个掉落物。");
                openDiagPanel(p);
            } else if (raw == 33) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
                p.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
                openDiagPanel(p);
            } else if (raw == 35) {
                openDiagPanel(p);
            } else if (raw == 45) {
                openOwnerPanel(p);
            } else if (raw == 49) {
                openMainMenu(p);
            } else if (raw == 53) {
                p.closeInventory();
            }
            return;
        }
        if (holder instanceof AnnounceHolder) {
            int idx = announceIndexAt(raw);
            if (idx >= 0 && idx < ANNOUNCE_PRESETS.length) {
                String text = ANNOUNCE_PRESETS[idx][0];
                Bukkit.broadcastMessage(PREFIX + ChatColor.GOLD + "[公告] " + ChatColor.WHITE
                        + ChatColor.translateAlternateColorCodes('&', text));
                p.sendMessage(PREFIX + ChatColor.GREEN + "已发送公告 #" + (idx + 1) + "：" + ANNOUNCE_PRESETS[idx][2]);
                openAnnouncePanel(p);
            } else if (raw == 45) {
                openOwnerPanel(p);
            } else if (raw == 49) {
                openMainMenu(p);
            } else if (raw == 53) {
                p.closeInventory();
            }
            return;
        }
        AdminHolder ah = (AdminHolder) holder;
        if (raw == 0) {
            openAdminPanel(p, "online", 0);
            return;
        }
        if (raw == 1) {
            openAdminPanel(p, "managed", 0);
            return;
        }
        if (raw == 45) {
            openAdminPanel(p, ah.mode, ah.page - 1);
            return;
        }
        if (raw == 53) {
            openAdminPanel(p, ah.mode, ah.page + 1);
            return;
        }
        if (raw == 47) {
            openMainMenu(p);
            return;
        }
        if (raw == 51) {
            openOwnerPanel(p);
            return;
        }
        UUID targetId = ah.targets.get(Integer.valueOf(raw));
        if (targetId == null) {
            return;
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline()) {
            if ("managed".equals(ah.mode) && managedAdmins.remove(targetId)) {
                managedNames.remove(targetId);
                saveState();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已从托管管理员名单移除离线玩家（"
                        + targetId.toString().substring(0, 8) + "…）。");
            } else {
                p.sendMessage(PREFIX + ChatColor.RED + "该玩家已离线，列表已刷新。");
            }
            openAdminPanel(p, ah.mode, ah.page);
            return;
        }
        if (isOwner(target)) {
            p.sendMessage(PREFIX + ChatColor.RED + "不能修改服主本人的身份。");
            openAdminPanel(p, ah.mode, ah.page);
            return;
        }
        boolean managed = managedAdmins.contains(target.getUniqueId());
        boolean op = target.isOp();
        if (managed || op || target.hasPermission("pythonmc.admin")) {
            boolean ok = removeAdmin(target);
            if (ok) {
                p.sendMessage(PREFIX + ChatColor.GREEN + "已移除 " + target.getName() + " 的管理员权限。");
                target.sendMessage(PREFIX + ChatColor.RED + "你的服务器管理员权限已被服主移除。");
            } else {
                p.sendMessage(PREFIX + ChatColor.YELLOW + target.getName() + " 没有可移除的管理员权限。");
            }
        } else {
            boolean ok = addManagedAdmin(target);
            if (ok) {
                p.sendMessage(PREFIX + ChatColor.GREEN + "已把 " + target.getName() + " 设为服务器管理员。");
                target.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，打开功能菜单（按 B 键）即可使用管理员面板。");
            } else {
                p.sendMessage(PREFIX + ChatColor.RED + "无法设置该玩家为管理员。");
            }
        }
        openAdminPanel(p, ah.mode, ah.page);
    }

    // ------------------------------------------------------------------
    // 状态与诊断    // ------------------------------------------------------------------
    // 状态与诊断
    // ------------------------------------------------------------------
    private void setMaintenance(boolean on) {
        maintenance = on;
        saveState();
        if (on) {
            Bukkit.broadcastMessage(PREFIX + ChatColor.RED + "服务器维护模式已开启，普通玩家暂时无法加入。");
        } else {
            Bukkit.broadcastMessage(PREFIX + ChatColor.GREEN + "服务器维护模式已关闭，玩家可以正常加入了。");
        }
    }

    private String uptimeText() {
        long sec = Math.max(0L, (System.currentTimeMillis() - startedAt) / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        return h + " 小时 " + m + " 分 " + s + " 秒";
    }

    private String memoryText() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory() / 1024L / 1024L;
        long used = (rt.totalMemory() - rt.freeMemory()) / 1024L / 1024L;
        return used + " MB / " + max + " MB";
    }

    private double memoryRatio() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        if (max <= 0) {
            return 0;
        }
        return (double) (rt.totalMemory() - rt.freeMemory()) / (double) max;
    }

    private int loadedChunks() {
        int n = 0;
        for (World w : Bukkit.getWorlds()) {
            n += w.getLoadedChunks().length;
        }
        return n;
    }

    private List<String> diagnoseAdvice() {
        List<String> advice = new ArrayList<String>();
        double tps = currentTps();
        int entities = countAllEntities();
        int drops = countDroppedItems();
        double memRatio = memoryRatio();
        if (tps >= 19.0) {
            advice.add(ChatColor.GREEN + "TPS 正常，服务器运行流畅，无需处理。");
        } else if (tps >= 14.0) {
            advice.add(ChatColor.YELLOW + "TPS 略低：可能有较多实体、掉落物或红石机器，建议点击「清理掉落物」，并把 server.properties 的 view-distance 和 simulation-distance 调低。");
        } else {
            advice.add(ChatColor.RED + "TPS 过低：点击「一键优化」清理掉落物并保存，检查刷怪塔、养殖场、矿车、盔甲架等大量实体，调低 view-distance 和 simulation-distance，必要时检查最近安装的插件或重启服务器。");
        }
        if (drops >= 100) {
            advice.add(ChatColor.YELLOW + "地上掉落物较多（当前 " + drops + " 个）：点击「清理掉落物」即可立刻清理。");
        }
        if (entities >= 2000) {
            advice.add(ChatColor.YELLOW + "实体总数较高（当前 " + entities + " 个）：检查刷怪塔、生物农场、物品展示框和盔甲架，清理不需要的实体。");
        }
        if (memRatio >= 0.85) {
            advice.add(ChatColor.RED + "内存占用较高（当前 " + memoryText() + "）：减少视距、清理实体，或重启服务器释放内存。");
        }
        if (advice.isEmpty()) {
            advice.add(ChatColor.GREEN + "各项指标正常，服务器管家会继续自动监控。");
        }
        return advice;
    }

    private List<String> diagnoseLines() {
        List<String> lines = new ArrayList<String>();
        double tps = currentTps();
        int entities = countAllEntities();
        int drops = countDroppedItems();
        int chunks = loadedChunks();
        lines.add(ChatColor.GRAY + "  TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", tps)
                + ChatColor.GRAY + "  在线：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size() + " 人"
                + ChatColor.GRAY + "  已加载区块：" + ChatColor.WHITE + chunks);
        lines.add(ChatColor.GRAY + "  实体总数：" + ChatColor.WHITE + entities
                + ChatColor.GRAY + "  掉落物：" + ChatColor.WHITE + drops
                + ChatColor.GRAY + "  内存：" + ChatColor.WHITE + memoryText());
        for (String line : diagnoseAdvice()) {
            lines.add(ChatColor.GRAY + "  " + line);
        }
        return lines;
    }

    private void sendInfo(CommandSender sender) {
        sender.sendMessage(PREFIX + ChatColor.GOLD + "服务器状态信息：");
        sender.sendMessage(ChatColor.GRAY + "  运行时间：" + ChatColor.WHITE + uptimeText());
        sender.sendMessage(ChatColor.GRAY + "  在线玩家：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size()
                + "/" + Bukkit.getMaxPlayers());
        sender.sendMessage(ChatColor.GRAY + "  TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", currentTps())
                + ChatColor.GRAY + "  实体：" + ChatColor.WHITE + countAllEntities()
                + ChatColor.GRAY + "  掉落物：" + ChatColor.WHITE + countDroppedItems());
        sender.sendMessage(ChatColor.GRAY + "  内存：" + ChatColor.WHITE + memoryText());
        sender.sendMessage(ChatColor.GRAY + "  维护模式：" + ChatColor.WHITE + (maintenance ? "开启" : "关闭")
                + ChatColor.GRAY + "  托管管理员：" + ChatColor.WHITE + managedAdmins.size() + " 人");
    }

    // ------------------------------------------------------------------
    // 命令
    // ------------------------------------------------------------------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.serverguard") && !isOwnerSender(sender)) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用服务器管家。");
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("menu") || sub.equals("panel") || sub.equals("owner")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + ChatColor.RED + "服主面板只能在游戏内打开。");
                return true;
            }
            Player p = (Player) sender;
            if (!isOwner(p)) {
                p.sendMessage(PREFIX + ChatColor.RED + "服主面板仅服主（开服务器并拥有 4 级 OP 的玩家）可用。");
                return true;
            }
            openOwnerPanel(p);
            return true;
        }
        if (sub.equals("admin") || sub.equals("admins")) {
            handleAdminCommand(sender, args);
            return true;
        }
        if (sub.equals("maintenance") || sub.equals("mtn")) {
            if (args.length < 2) {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + "当前维护模式：" + (maintenance ? "开启" : "关闭") + "。用法：/sg maintenance on|off");
                return true;
            }
            String mode = args[1].toLowerCase(Locale.ENGLISH);
            if (mode.equals("on")) {
                setMaintenance(true);
            } else if (mode.equals("off")) {
                setMaintenance(false);
            } else {
                sender.sendMessage(PREFIX + ChatColor.RED + "用法：/sg maintenance on|off");
            }
            return true;
        }
        if (sub.equals("announce") || sub.equals("ann")) {
            if (args.length < 2) {
                if (sender instanceof Player && isOwner((Player) sender)) {
                    openAnnouncePanel((Player) sender);
                } else {
                    sender.sendMessage(PREFIX + ChatColor.RED + "用法：/sg announce <公告内容>");
                }
                return true;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) {
                    sb.append(' ');
                }
                sb.append(args[i]);
            }
            Bukkit.broadcastMessage(PREFIX + ChatColor.GOLD + "[公告] " + ChatColor.WHITE
                    + ChatColor.translateAlternateColorCodes('&', sb.toString()));
            return true;
        }
        if (sub.equals("info") || sub.equals("status")) {
            sendInfo(sender);
            return true;
        }
        if (sub.equals("diag")) {
            if (sender instanceof Player && isOwner((Player) sender)) {
                openDiagPanel((Player) sender);
                return true;
            }
            sender.sendMessage(PREFIX + ChatColor.AQUA + "智能诊断报告：");
            for (String line : diagnoseLines()) {
                sender.sendMessage(line);
            }
            return true;
        }
        if (sub.equals("smart") || sub.equals("diagnose")) {
            sender.sendMessage(PREFIX + ChatColor.AQUA + "智能诊断报告：");
            for (String line : diagnoseLines()) {
                sender.sendMessage(line);
            }
            return true;
        }
        if (sub.equals("clean")) {
            int n = cleanAllDrops();
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已清理 " + n + " 个掉落物。");
            if (n > 0) {
                Bukkit.broadcastMessage(PREFIX + ChatColor.GREEN + "管理员清理了 " + n + " 个掉落物。");
            }
            return true;
        }
        if (sub.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
            return true;
        }
        if (sub.equals("reload")) {
            reloadConfig();
            buildOwnerActions();
            startBroadcastTask();
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已重新加载服务器管家配置。");
            return true;
        }
        sendHelp(sender);
        return true;
    }

    private void handleAdminCommand(CommandSender sender, String[] args) {
        if (!isOwnerSender(sender)) {
            sender.sendMessage(PREFIX + ChatColor.RED + "管理员管理仅服主可用。");
            return;
        }
        if (args.length == 1) {
            if (sender instanceof Player) {
                openAdminPanel((Player) sender);
            } else {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/sg admin add|remove <玩家> | /sg admin list");
            }
            return;
        }
        String action = args[1].toLowerCase(Locale.ENGLISH);
        if (action.equals("list")) {
            sender.sendMessage(PREFIX + ChatColor.GOLD + "托管管理员（" + managedAdmins.size() + " 人）：");
            if (managedAdmins.isEmpty()) {
                sender.sendMessage(ChatColor.GRAY + "  （暂无）");
            } else {
                for (UUID id : managedAdmins) {
                    String name = managedNames.get(id);
                    sender.sendMessage(ChatColor.GRAY + "  - " + (name == null ? id.toString() : name));
                }
            }
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/sg admin add|remove <玩家> | /sg admin list");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[2]);
        if (target == null) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.getName().equalsIgnoreCase(args[2])) {
                    target = o;
                    break;
                }
            }
        }
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "玩家不在线：" + args[2]);
            return;
        }
        if (isOwner(target)) {
            sender.sendMessage(PREFIX + ChatColor.RED + "不能修改服主本人的身份。");
            return;
        }
        if (action.equals("add")) {
            if (addManagedAdmin(target)) {
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已把 " + target.getName() + " 设为服务器管理员。");
                target.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，打开功能菜单即可使用管理员面板。");
            } else {
                sender.sendMessage(PREFIX + ChatColor.RED + "无法设置该玩家为管理员。");
            }
        } else if (action.equals("remove") || action.equals("del") || action.equals("rem")) {
            if (removeAdmin(target)) {
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已移除 " + target.getName() + " 的管理员权限。");
                target.sendMessage(PREFIX + ChatColor.RED + "你的服务器管理员权限已被服主移除。");
            } else {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + target.getName() + " 没有可移除的管理员权限。");
            }
        } else {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/sg admin add|remove <玩家> | /sg admin list");
        }
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(PREFIX + ChatColor.GOLD + "服务器管家命令：");
        sender.sendMessage(ChatColor.GRAY + "/sg" + ChatColor.DARK_GRAY + "  打开帮助");
        sender.sendMessage(ChatColor.GRAY + "/sg menu" + ChatColor.DARK_GRAY + "  打开服主面板（仅服主）");
        sender.sendMessage(ChatColor.GRAY + "/sg admin [add|remove <玩家>|list]" + ChatColor.DARK_GRAY + "  管理管理员（仅服主）");
        sender.sendMessage(ChatColor.GRAY + "/sg maintenance on|off" + ChatColor.DARK_GRAY + "  开启/关闭维护模式");
        sender.sendMessage(ChatColor.GRAY + "/sg announce <内容>" + ChatColor.DARK_GRAY + "  全服公告");
        sender.sendMessage(ChatColor.GRAY + "/sg info" + ChatColor.DARK_GRAY + "  查看服务器状态");
        sender.sendMessage(ChatColor.GRAY + "/sg smart" + ChatColor.DARK_GRAY + "  智能诊断（TPS、内存、实体、掉落物与建议）");
        sender.sendMessage(ChatColor.GRAY + "/sg clean|save|reload");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"menu", "admin", "maintenance", "announce", "info", "smart", "clean", "save", "reload", "help"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ENGLISH);
            String pre = args[1].toLowerCase(Locale.ENGLISH);
            if (sub.equals("admin") || sub.equals("admins")) {
                String[] acts = new String[] {"add", "remove", "list"};
                for (String s : acts) {
                    if (s.startsWith(pre)) {
                        out.add(s);
                    }
                }
            } else if (sub.equals("maintenance") || sub.equals("mtn")) {
                if ("on".startsWith(pre)) {
                    out.add("on");
                }
                if ("off".startsWith(pre)) {
                    out.add("off");
                }
            }
        } else if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ENGLISH);
            String action = args[1].toLowerCase(Locale.ENGLISH);
            if ((sub.equals("admin") || sub.equals("admins")) && (action.equals("add") || action.equals("remove"))) {
                String pre = args[2].toLowerCase(Locale.ENGLISH);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ENGLISH).startsWith(pre)) {
                        out.add(p.getName());
                    }
                }
            }
        }
        return out;
    }
}
