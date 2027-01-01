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

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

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
        ownerActions.put(11, "maintenance");
        ownerActions.put(12, "clean");
        ownerActions.put(13, "save");
        ownerActions.put(14, "smart");
        ownerActions.put(15, "reload");
        ownerActions.put(22, "close");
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
                        + " 个。已发送诊断报告，可使用 /sg smart 查看原因与建议。";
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
            p.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，可使用 /b 打开管理员面板，或输入 /staff。");
        }
        if (!p.hasPlayedBefore()) {
            Bukkit.broadcastMessage(ChatColor.GREEN + "欢迎新玩家 " + ChatColor.GOLD + p.getName()
                    + ChatColor.GREEN + " 加入服务器！按 " + ChatColor.AQUA + "/b" + ChatColor.GREEN + " 打开功能菜单：交易系统、有趣玩法、管理员面板、服主面板都在里面。");
            p.sendMessage(PREFIX + ChatColor.YELLOW + "输入 /b 打开功能菜单，/fun 玩趣味功能，/shop 打开交易中心，/ah 打开拍卖行。");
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

    private Inventory createOwnerPanel(Player p) {
        OwnerHolder holder = new OwnerHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, OWNER_TITLE);
        holder.setInventory(inv);
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        double tps = currentTps();
        inv.setItem(4, button("BOOK", ChatColor.GOLD + "服主面板 · " + p.getName(),
                ChatColor.GRAY + "服务器状态：TPS " + String.format(Locale.ENGLISH, "%.1f", tps)
                        + "，在线 " + Bukkit.getOnlinePlayers().size() + " 人",
                ChatColor.GRAY + "维护模式：" + (maintenance ? ChatColor.RED + "开启" : ChatColor.GREEN + "关闭"),
                ChatColor.GRAY + "托管管理员：" + managedAdmins.size() + " 人",
                ChatColor.GRAY + "开服时间：" + uptimeText()));
        inv.setItem(10, button("NETHER_STAR", ChatColor.RED + "管理员管理",
                ChatColor.GRAY + "查看在线玩家并添加 / 移除管理员",
                ChatColor.GREEN + "点击打开管理员管理面板"));
        inv.setItem(11, button("REDSTONE_TORCH", ChatColor.GOLD + "切换维护模式",
                ChatColor.GRAY + "当前：" + (maintenance ? ChatColor.RED + "开启" : ChatColor.GREEN + "关闭"),
                ChatColor.GRAY + "开启后普通玩家暂时无法加入服务器",
                ChatColor.YELLOW + "点击切换"));
        inv.setItem(12, button("LAVA_BUCKET", ChatColor.RED + "清理掉落物",
                ChatColor.GRAY + "清理全部世界地上的掉落物",
                ChatColor.YELLOW + "点击清理"));
        inv.setItem(13, button("BOOK", ChatColor.GREEN + "保存世界",
                ChatColor.GRAY + "执行 save-all 保存全部世界",
                ChatColor.YELLOW + "点击保存"));
        inv.setItem(14, button("COMPASS", ChatColor.AQUA + "智能诊断",
                ChatColor.GRAY + "服务器管家分析 TPS、内存、实体、掉落物",
                ChatColor.GRAY + "并给出具体的原因与处理建议",
                ChatColor.YELLOW + "点击诊断"));
        inv.setItem(15, button("PAPER", ChatColor.YELLOW + "重载配置",
                ChatColor.GRAY + "重新读取 config.yml 的提示与管家设置",
                ChatColor.YELLOW + "点击重载"));
        inv.setItem(16, button("BELL", ChatColor.LIGHT_PURPLE + "全服公告",
                ChatColor.GRAY + "在聊天栏输入命令发送公告：",
                ChatColor.YELLOW + "/sg announce <公告内容>"));
        inv.setItem(22, button("BARRIER", ChatColor.DARK_GRAY + "关闭面板",
                ChatColor.GRAY + "关闭服主面板"));
        return inv;
    }

    private Inventory createAdminPanel(Player viewer) {
        AdminHolder holder = new AdminHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ADMIN_TITLE);
        holder.setInventory(inv);
        fillGlass(inv, "GRAY_STAINED_GLASS_PANE");
        int slot = 0;
        for (Player target : Bukkit.getOnlinePlayers()) {
            if (slot >= 45) {
                break;
            }
            boolean owner = isOwner(target);
            boolean managed = managedAdmins.contains(target.getUniqueId());
            boolean op = target.isOp();
            String status;
            String hint;
            if (owner) {
                status = ChatColor.GOLD + "服主（开服者）";
                hint = ChatColor.GRAY + "服主身份不能在这里修改";
            } else if (managed) {
                status = ChatColor.GREEN + "托管管理员";
                hint = ChatColor.RED + "点击移除管理员权限";
            } else if (op || target.hasPermission("pythonmc.admin")) {
                status = ChatColor.YELLOW + "OP / 管理员";
                hint = ChatColor.RED + "点击移除管理员权限";
            } else {
                status = ChatColor.GRAY + "普通玩家";
                hint = ChatColor.GREEN + "点击设为管理员";
            }
            ItemStack head = new ItemStack(icon("PLAYER_HEAD", "PLAYER_HEAD", "SKULL_ITEM").getType(), 1);
            inv.setItem(slot, button(head, (owner ? ChatColor.GOLD : managed ? ChatColor.GREEN : ChatColor.WHITE) + target.getName(),
                    ChatColor.GRAY + "身份：" + status,
                    ChatColor.GRAY + "UUID：" + target.getUniqueId().toString().substring(0, 8) + "…",
                    hint));
            holder.targets.put(Integer.valueOf(slot), target.getUniqueId());
            slot++;
        }
        inv.setItem(45, button("BOOK", ChatColor.YELLOW + "返回服主面板",
                ChatColor.GRAY + "返回服主面板"));
        inv.setItem(49, button("PAPER", ChatColor.WHITE + "在线玩家 " + Bukkit.getOnlinePlayers().size() + " 人",
                ChatColor.GRAY + "托管管理员 " + managedAdmins.size() + " 人",
                ChatColor.GRAY + "点击玩家头像即可设为管理员或移除管理员"));
        inv.setItem(53, button("CLOCK", ChatColor.AQUA + "刷新列表",
                ChatColor.GRAY + "刷新在线玩家与身份状态",
                ChatColor.YELLOW + "点击刷新"));
        return inv;
    }

    private void openOwnerPanel(Player p) {
        p.openInventory(createOwnerPanel(p));
    }

    private void openAdminPanel(Player p) {
        p.openInventory(createAdminPanel(p));
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || top.getHolder() == null) {
            return;
        }
        Object holder = top.getHolder();
        if (!(holder instanceof OwnerHolder) && !(holder instanceof AdminHolder)) {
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
            } else if (action.equals("admins")) {
                openAdminPanel(p);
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
            } else if (action.equals("smart")) {
                p.sendMessage(PREFIX + ChatColor.AQUA + "智能诊断报告：");
                for (String line : diagnoseLines()) {
                    p.sendMessage(line);
                }
            } else if (action.equals("reload")) {
                reloadConfig();
                buildOwnerActions();
                startBroadcastTask();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已重新加载服务器管家配置。");
                openOwnerPanel(p);
            }
            return;
        }
        AdminHolder ah = (AdminHolder) holder;
        if (raw == 45) {
            openOwnerPanel(p);
            return;
        }
        if (raw == 53) {
            openAdminPanel(p);
            return;
        }
        UUID targetId = ah.targets.get(Integer.valueOf(raw));
        if (targetId == null) {
            return;
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline()) {
            p.sendMessage(PREFIX + ChatColor.RED + "该玩家已离线，刷新后再试。");
            openAdminPanel(p);
            return;
        }
        if (isOwner(target)) {
            p.sendMessage(PREFIX + ChatColor.RED + "不能修改服主本人的身份。");
            openAdminPanel(p);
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
                target.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，可使用 /b 打开管理员面板。");
            } else {
                p.sendMessage(PREFIX + ChatColor.RED + "无法设置该玩家为管理员。");
            }
        }
        openAdminPanel(p);
    }

    // ------------------------------------------------------------------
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

    private List<String> diagnoseLines() {
        List<String> lines = new ArrayList<String>();
        double tps = currentTps();
        int entities = countAllEntities();
        int drops = countDroppedItems();
        int chunks = loadedChunks();
        double memRatio = memoryRatio();
        lines.add(ChatColor.GRAY + "  TPS：" + ChatColor.WHITE + String.format(Locale.ENGLISH, "%.1f", tps)
                + ChatColor.GRAY + "  在线：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size() + " 人"
                + ChatColor.GRAY + "  已加载区块：" + ChatColor.WHITE + chunks);
        lines.add(ChatColor.GRAY + "  实体总数：" + ChatColor.WHITE + entities
                + ChatColor.GRAY + "  掉落物：" + ChatColor.WHITE + drops
                + ChatColor.GRAY + "  内存：" + ChatColor.WHITE + memoryText());
        List<String> advice = new ArrayList<String>();
        if (tps >= 19.0) {
            advice.add(ChatColor.GREEN + "  TPS 正常，服务器运行流畅，无需处理。");
        } else if (tps >= 14.0) {
            advice.add(ChatColor.YELLOW + "  TPS 略低：可能有较多实体、掉落物或红石机器。建议执行 /sg clean 清理掉落物，");
            advice.add(ChatColor.YELLOW + "  并在 server.properties 适当降低 view-distance 和 simulation-distance。");
        } else {
            advice.add(ChatColor.RED + "  TPS 过低：先执行 /sg clean 清理掉落物，再检查刷怪塔、养殖场、矿车、盔甲架等大量实体；");
            advice.add(ChatColor.RED + "  降低 view-distance / simulation-distance，必要时检查最近安装的插件或重启服务器。");
        }
        if (drops >= 100) {
            advice.add(ChatColor.YELLOW + "  地上掉落物较多（" + drops + " 个）：执行 /sg clean 或在服主面板点击「清理掉落物」。");
        }
        if (entities >= 2000) {
            advice.add(ChatColor.YELLOW + "  实体总数较高（" + entities + " 个）：检查刷怪塔、生物农场、物品展示框和盔甲架，清理不需要的实体。");
        }
        if (memRatio >= 0.85) {
            advice.add(ChatColor.RED + "  内存占用较高（" + memoryText() + "）：减少视距、清理实体，或重启服务器释放内存。");
        }
        if (advice.isEmpty()) {
            advice.add(ChatColor.GREEN + "  各项指标正常，服务器管家会继续自动监控。");
        }
        lines.addAll(advice);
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
                sender.sendMessage(PREFIX + ChatColor.RED + "用法：/sg announce <公告内容>");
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
        if (sub.equals("smart") || sub.equals("diagnose") || sub.equals("diag")) {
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
                target.sendMessage(PREFIX + ChatColor.GREEN + "你已被服主设为服务器管理员，可使用 /b 打开管理员面板。");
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
