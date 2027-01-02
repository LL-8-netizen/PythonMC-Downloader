package cn.pymc.quests;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

public class PythonMCQuests extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[每日任务] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_GREEN + "✦ " + ChatColor.GOLD + "每日任务与每周挑战" + ChatColor.DARK_GREEN + " ✦";

    enum QType { MINE_ORES, MINE_STONE, MINE_WOOD, KILL_HOSTILE, FISH, PLACE_BLOCK, CRAFT, WALK, ENCHANT, EAT }

    static class QuestDef {
        final String name;
        final String icon;
        final String fallback;
        final QType type;
        final int baseTarget;
        final double coins;
        final String rewardItem;
        final int rewardAmount;
        final String desc;
        QuestDef(String name, String icon, String fallback, QType type, int baseTarget, double coins, String rewardItem, int rewardAmount, String desc) {
            this.name = name;
            this.icon = icon;
            this.fallback = fallback;
            this.type = type;
            this.baseTarget = baseTarget;
            this.coins = coins;
            this.rewardItem = rewardItem;
            this.rewardAmount = rewardAmount;
            this.desc = desc;
        }
    }

    private static final QuestDef[] DAILY = new QuestDef[] {
            new QuestDef("矿石猎手", "DIAMOND_PICKAXE", "IRON_PICKAXE", QType.MINE_ORES, 20, 260, "DIAMOND", 1, "挖掘任意矿石"),
            new QuestDef("石材工人", "COBBLESTONE", "STONE", QType.MINE_STONE, 80, 180, "IRON_INGOT", 4, "挖掘石头 / 圆石 / 深板岩"),
            new QuestDef("伐木工", "OAK_LOG", "OAK_PLANKS", QType.MINE_WOOD, 60, 180, "OAK_LOG", 16, "砍伐任意原木"),
            new QuestDef("怪物克星", "IRON_SWORD", "WOODEN_SWORD", QType.KILL_HOSTILE, 15, 320, "GOLDEN_APPLE", 1, "击杀敌对怪物"),
            new QuestDef("钓鱼达人", "FISHING_ROD", "COD", QType.FISH, 12, 220, "COOKED_COD", 8, "成功钓到鱼"),
            new QuestDef("建筑师", "BRICKS", "STONE_BRICKS", QType.PLACE_BLOCK, 120, 200, "BRICKS", 16, "放置任意方块"),
            new QuestDef("合成大师", "CRAFTING_TABLE", "WORKBENCH", QType.CRAFT, 20, 200, "IRON_INGOT", 3, "合成任意物品"),
            new QuestDef("旅行家", "COMPASS", "MAP", QType.WALK, 800, 220, "BREAD", 16, "在世界上行走"),
            new QuestDef("附魔学徒", "ENCHANTED_BOOK", "BOOK", QType.ENCHANT, 3, 300, "EXPERIENCE_BOTTLE", 5, "在附魔台附魔物品"),
            new QuestDef("美食家", "GOLDEN_CARROT", "APPLE", QType.EAT, 15, 160, "COOKED_BEEF", 8, "吃下任意食物")
    };

    private static final QuestDef[] WEEKLY = new QuestDef[] {
            new QuestDef("每周矿王", "DIAMOND_BLOCK", "DIAMOND", QType.MINE_ORES, 250, 1500, "DIAMOND_BLOCK", 1, "一周内挖掘 250 个矿石"),
            new QuestDef("每周猎魔人", "NETHERITE_AXE", "IRON_AXE", QType.KILL_HOSTILE, 120, 1800, "IRON_BLOCK", 2, "一周内击杀 120 只敌对怪物"),
            new QuestDef("每周马拉松", "GOLDEN_BOOTS", "LEATHER_BOOTS", QType.WALK, 5000, 1200, "DIAMOND", 4, "一周内行走 5000 格")
    };

    static class SlotQuest {
        int defIndex;
        int target;
        int progress;
        boolean claimed;
        SlotQuest() {
        }
        SlotQuest(int defIndex, int target) {
            this.defIndex = defIndex;
            this.target = target;
        }
        String save() {
            return defIndex + ":" + target + ":" + progress + ":" + (claimed ? "1" : "0");
        }
        static SlotQuest parse(String s) {
            try {
                String[] a = s.split(":");
                SlotQuest q = new SlotQuest(Integer.parseInt(a[0]), Integer.parseInt(a[1]));
                q.progress = Math.min(q.target, Integer.parseInt(a[2]));
                q.claimed = "1".equals(a[3]);
                return q;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    static class PlayerData {
        String date;
        String week;
        List<SlotQuest> daily = new ArrayList<SlotQuest>();
        SlotQuest weekly;
        String lastCompleteDate = "";
        int streak = 0;
        int totalCompleted = 0;
        boolean dirty = false;
    }

    private final Map<UUID, PlayerData> cache = new HashMap<UUID, PlayerData>();
    private final Map<UUID, Double> walkAccum = new HashMap<UUID, Double>();
    private File dataFile;
    private YamlConfiguration data;

    private static class QuestHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("quests") != null) getCommand("quests").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "quests.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        new BukkitRunnable() {
            @Override
            public void run() {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    PlayerData pd = getData(p);
                    if (pd != null && (pd.dirty || !today().equals(pd.date))) savePlayer(p.getUniqueId(), pd);
                }
            }
        }.runTaskTimer(this, 600L, 600L);
        getLogger().info("每日任务系统已加载：/quests（3 每日任务 + 1 每周挑战）");
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<UUID>(cache.keySet())) {
            PlayerData pd = cache.get(id);
            if (pd != null && pd.dirty) savePlayer(id, pd);
        }
        getServer().getScheduler().cancelTasks(this);
    }

    private String today() {
        return LocalDate.now().toString();
    }

    private String weekKey() {
        LocalDate now = LocalDate.now();
        WeekFields wf = WeekFields.of(Locale.CHINA);
        return now.getYear() + "-W" + String.format("%02d", now.get(wf.weekOfWeekBasedYear())) + "-" + now.get(wf.weekBasedYear());
    }

    private String yesterday() {
        return LocalDate.now().minusDays(1).toString();
    }

    private String resetCountdown() {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        java.time.LocalDateTime next = now.toLocalDate().plusDays(1).atStartOfDay();
        long sec = java.time.Duration.between(now, next).getSeconds();
        return (sec / 3600) + " 小时 " + ((sec % 3600) / 60) + " 分钟";
    }

    private PlayerData getData(Player p) {
        UUID id = p.getUniqueId();
        PlayerData pd = cache.get(id);
        if (pd == null) {
            pd = loadPlayer(id);
            cache.put(id, pd);
        }
        boolean changed = false;
        String today = today();
        String week = weekKey();
        if (!today.equals(pd.date) || pd.daily.size() != 3) {
            pd.date = today;
            pd.daily = rollDaily(id, today);
            data.set("players." + id + ".daily", saveDaily(pd));
            changed = true;
            if (!today.equals(pd.lastCompleteDate) && !yesterday().equals(pd.lastCompleteDate)) {
                if (pd.streak != 0) {
                    pd.streak = 0;
                    data.set("players." + id + ".streak", 0);
                }
            }
        }
        if (!week.equals(pd.week) || pd.weekly == null) {
            pd.week = week;
            pd.weekly = rollWeekly(id, week);
            changed = true;
        }
        if (changed) {
            pd.dirty = true;
            savePlayer(id, pd);
        }
        return pd;
    }

    private PlayerData loadPlayer(UUID id) {
        PlayerData pd = new PlayerData();
        String base = "players." + id + ".";
        pd.date = data.getString(base + "date", "");
        pd.week = data.getString(base + "week", "");
        pd.lastCompleteDate = data.getString(base + "lastCompleteDate", "");
        pd.streak = data.getInt(base + "streak", 0);
        pd.totalCompleted = data.getInt(base + "totalCompleted", 0);
        for (String s : data.getStringList(base + "daily")) {
            SlotQuest q = SlotQuest.parse(s);
            if (q != null) pd.daily.add(q);
        }
        String ws = data.getString(base + "weekly", "");
        if (!ws.isEmpty()) pd.weekly = SlotQuest.parse(ws);
        return pd;
    }

    private void savePlayer(UUID id, PlayerData pd) {
        String base = "players." + id + ".";
        data.set(base + "date", pd.date);
        data.set(base + "week", pd.week);
        data.set(base + "daily", saveDaily(pd));
        data.set(base + "weekly", pd.weekly == null ? "" : pd.weekly.save());
        data.set(base + "lastCompleteDate", pd.lastCompleteDate);
        data.set(base + "streak", pd.streak);
        data.set(base + "totalCompleted", pd.totalCompleted);
        try {
            data.save(dataFile);
            pd.dirty = false;
        } catch (Exception ex) {
            getLogger().warning("保存任务数据失败: " + ex.getMessage());
        }
    }

    private List<String> saveDaily(PlayerData pd) {
        List<String> out = new ArrayList<String>();
        for (SlotQuest q : pd.daily) out.add(q.save());
        return out;
    }

    private List<SlotQuest> rollDaily(UUID id, String date) {
        Random r = new Random(date.hashCode() * 31L + id.hashCode());
        List<Integer> pool = new ArrayList<Integer>();
        for (int i = 0; i < DAILY.length; i++) pool.add(i);
        List<SlotQuest> out = new ArrayList<SlotQuest>();
        for (int n = 0; n < 3; n++) {
            int idx = pool.remove(r.nextInt(pool.size()));
            QuestDef d = DAILY[idx];
            int target = d.baseTarget + r.nextInt(Math.max(1, d.baseTarget / 2));
            out.add(new SlotQuest(idx, target));
        }
        return out;
    }

    private SlotQuest rollWeekly(UUID id, String week) {
        Random r = new Random(week.hashCode() * 17L + id.hashCode());
        int idx = r.nextInt(WEEKLY.length);
        return new SlotQuest(idx, WEEKLY[idx].baseTarget);
    }

    private void progress(Player p, QType type, int amount) {
        if (amount <= 0) return;
        PlayerData pd = getData(p);
        boolean changed = false;
        boolean completedNow = false;
        for (SlotQuest q : pd.daily) {
            QuestDef d = DAILY[q.defIndex];
            if (d.type == type && !q.claimed && q.progress < q.target) {
                q.progress = Math.min(q.target, q.progress + amount);
                changed = true;
                if (q.progress >= q.target) {
                    completedNow = true;
                    p.sendMessage(PREFIX + ChatColor.GREEN + "每日任务「" + ChatColor.GOLD + d.name + ChatColor.GREEN + "」已完成！点击领取奖励。");
                }
            }
        }
        if (pd.weekly != null) {
            QuestDef w = WEEKLY[pd.weekly.defIndex];
            if (w.type == type && !pd.weekly.claimed && pd.weekly.progress < pd.weekly.target) {
                pd.weekly.progress = Math.min(pd.weekly.target, pd.weekly.progress + amount);
                changed = true;
                if (pd.weekly.progress >= pd.weekly.target) {
                    completedNow = true;
                    p.sendMessage(PREFIX + ChatColor.LIGHT_PURPLE + "每周挑战「" + ChatColor.GOLD + w.name + ChatColor.LIGHT_PURPLE + "」已完成！点击领取奖励。");
                }
            }
        }
        if (changed) {
            pd.dirty = true;
            if (completedNow) {
                sound(p, "entity.experience_orb.pickup", 0.8f, 1.4f);
                actionBar(p, ChatColor.GOLD + "任务完成！输入 /quests 领取奖励");
            }
        }
    }

    private boolean deposit(UUID id, double amt) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiDeposit", UUID.class, double.class);
            return Boolean.TRUE.equals(m.invoke(eco, id, amt));
        } catch (Throwable t) {
            return false;
        }
    }

    private double balance(UUID id) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return 0;
            Method m = eco.getClass().getMethod("apiGetBalance", UUID.class);
            return ((Number) m.invoke(eco, id)).doubleValue();
        } catch (Throwable t) {
            return 0;
        }
    }

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
        } catch (Throwable ignored) {
        }
    }

    private void actionBar(Player p, String text) {
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    private Material mat(String id, String fallback) {
        Material m = Material.matchMaterial(id);
        if (m == null) m = Material.matchMaterial(fallback);
        return m == null ? Material.PAPER : m;
    }

    private ItemStack item(Material material, String name, String... lines) {
        ItemStack it = new ItemStack(material, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(new ArrayList<String>(Arrays.asList(lines)));
            it.setItemMeta(meta);
        }
        return it;
    }

    private String bar(int cur, int max) {
        int len = 20;
        int filled = max <= 0 ? 0 : Math.min(len, (int) Math.round((double) cur / (double) max * len));
        StringBuilder sb = new StringBuilder();
        sb.append(ChatColor.GREEN);
        for (int i = 0; i < filled; i++) sb.append("■");
        sb.append(ChatColor.DARK_GRAY);
        for (int i = filled; i < len; i++) sb.append("■");
        return sb.toString();
    }

    private void open(Player p) {
        PlayerData pd = getData(p);
        Inventory inv = Bukkit.createInventory(new QuestHolder(), 54, TITLE);
        ItemStack pane = item(mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int claimedCount = 0;
        for (SlotQuest q : pd.daily) if (q.claimed) claimedCount++;
        inv.setItem(4, item(mat("WRITABLE_BOOK", "BOOK"), ChatColor.GOLD + "" + ChatColor.BOLD + "每日任务 · " + pd.date,
                ChatColor.GRAY + "每天自动刷新 3 个每日任务和 1 个每周挑战",
                ChatColor.YELLOW + "距离每日刷新还有：" + ChatColor.WHITE + resetCountdown(),
                ChatColor.AQUA + "当前连续完成天数：" + ChatColor.GOLD + pd.streak + " 天",
                ChatColor.GRAY + "今日已领取：" + claimedCount + "/3 · 累计完成：" + pd.totalCompleted,
                ChatColor.YELLOW + "完成任务后点击对应的任务物品领取奖励"));
        int[] slots = new int[] {10, 12, 14};
        for (int i = 0; i < pd.daily.size() && i < slots.length; i++) {
            SlotQuest q = pd.daily.get(i);
            QuestDef d = DAILY[q.defIndex];
            boolean done = q.progress >= q.target;
            String status = q.claimed ? ChatColor.GRAY + "✔ 已领取" : done ? ChatColor.GREEN + "✔ 已完成 · 点击领取奖励" : ChatColor.YELLOW + "⏳ 进行中";
            inv.setItem(slots[i], item(mat(d.icon, d.fallback),
                    (q.claimed ? ChatColor.GRAY : ChatColor.GOLD) + "每日任务 · " + d.name,
                    ChatColor.GRAY + d.desc,
                    ChatColor.YELLOW + "进度：" + bar(q.progress, q.target) + ChatColor.WHITE + " " + q.progress + "/" + q.target,
                    ChatColor.GREEN + "奖励：" + ChatColor.GOLD + String.format("%.0f", d.coins) + " 金币" + ChatColor.GREEN + " + " + d.rewardAmount + " 个 " + pretty(d.rewardItem),
                    status));
        }
        if (pd.weekly != null) {
            SlotQuest w = pd.weekly;
            QuestDef d = WEEKLY[w.defIndex];
            boolean done = w.progress >= w.target;
            String status = w.claimed ? ChatColor.GRAY + "✔ 已领取" : done ? ChatColor.GREEN + "✔ 已完成 · 点击领取奖励" : ChatColor.YELLOW + "⏳ 进行中";
            inv.setItem(16, item(mat(d.icon, d.fallback),
                    (w.claimed ? ChatColor.GRAY : ChatColor.LIGHT_PURPLE) + "每周挑战 · " + d.name,
                    ChatColor.GRAY + d.desc,
                    ChatColor.YELLOW + "进度：" + bar(w.progress, w.target) + ChatColor.WHITE + " " + w.progress + "/" + w.target,
                    ChatColor.GREEN + "奖励：" + ChatColor.GOLD + String.format("%.0f", d.coins) + " 金币" + ChatColor.GREEN + " + " + d.rewardAmount + " 个 " + pretty(d.rewardItem),
                    ChatColor.GRAY + "每周一自动刷新",
                    status));
        }
        inv.setItem(29, item(mat("CLOCK", "WATCH"), ChatColor.GOLD + "连续完成天数",
                ChatColor.GRAY + "连续天数：" + ChatColor.YELLOW + pd.streak + " 天",
                ChatColor.GRAY + "当天领完全部 3 个每日任务可延续连续天数。"));
        inv.setItem(31, item(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "金币余额",
                ChatColor.GRAY + "当前钱包：" + ChatColor.YELLOW + String.format("%.0f", balance(p.getUniqueId())) + " 金币",
                ChatColor.GRAY + "任务奖励金币直接进入钱包"));
        inv.setItem(33, item(mat("BOOK", "PAPER"), ChatColor.AQUA + "任务小贴士",
                ChatColor.GRAY + "每日任务每天 0 点刷新，每周挑战每周一刷新。",
                ChatColor.GRAY + "进度会在完成任务的动作发生时自动累计。",
                ChatColor.GRAY + "左上角三个是每日任务，紫色的是每周挑战。"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭任务菜单"));
        PyMCMenu.open(p, inv);
    }

    private String pretty(String matName) {
        return matName.toLowerCase().replace('_', ' ');
    }

    private void giveItem(Player p, Material m, int amount) {
        if (m == null || m == Material.AIR) return;
        ItemStack it = new ItemStack(m, amount);
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        for (ItemStack extra : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), extra);
        }
    }

    private void claim(Player p, SlotQuest q, QuestDef d, boolean weekly) {
        if (q.claimed) {
            p.sendMessage(PREFIX + ChatColor.GRAY + "这个任务的奖励已经领取过了。");
            return;
        }
        if (q.progress < q.target) {
            p.sendMessage(PREFIX + ChatColor.RED + "任务尚未完成：还需 " + (q.target - q.progress) + " 进度。");
            sound(p, "entity.villager.no", 0.8f, 1f);
            return;
        }
        q.claimed = true;
        PlayerData pd = getData(p);
        pd.totalCompleted++;
        if (!weekly) {
            boolean all = true;
            for (SlotQuest x : pd.daily) if (!x.claimed) all = false;
            if (all) {
                if (yesterday().equals(pd.lastCompleteDate)) pd.streak++;
                else pd.streak = 1;
                pd.lastCompleteDate = today();
                double extra = 150.0D + pd.streak * 30.0D;
                deposit(p.getUniqueId(), extra);
                p.sendMessage(PREFIX + ChatColor.GREEN + "今日全部任务完成！连续 " + pd.streak + " 天，额外奖励 " + ChatColor.YELLOW + String.format("%.0f", extra) + " 金币" + ChatColor.GREEN + "！");
            }
        }
        deposit(p.getUniqueId(), d.coins);
        Material rm = mat(d.rewardItem, d.rewardItem);
        giveItem(p, rm, d.rewardAmount);
        pd.dirty = true;
        savePlayer(p.getUniqueId(), pd);
        p.sendMessage(PREFIX + ChatColor.GREEN + "领取任务「" + ChatColor.GOLD + d.name + ChatColor.GREEN + "」奖励：" + ChatColor.YELLOW
                + String.format("%.0f", d.coins) + " 金币" + ChatColor.GREEN + " + " + d.rewardAmount + " 个 " + pretty(d.rewardItem));
        sound(p, "entity.player.levelup", 0.9f, 1.2f);
        open(p);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof QuestHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot == 49) {
            p.closeInventory();
            return;
        }
        if (slot == 45) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "b");
            return;
        }
        PlayerData pd = getData(p);
        int[] slots = new int[] {10, 12, 14};
        for (int i = 0; i < slots.length && i < pd.daily.size(); i++) {
            if (slot == slots[i]) {
                SlotQuest q = pd.daily.get(i);
                claim(p, q, DAILY[q.defIndex], false);
                return;
            }
        }
        if (slot == 16 && pd.weekly != null) {
            claim(p, pd.weekly, WEEKLY[pd.weekly.defIndex], true);
        }
    }

    private boolean isOre(Material m) {
        String n = m.name();
        return n.endsWith("_ORE") || n.equals("ANCIENT_DEBRIS");
    }

    private boolean isStone(Material m) {
        String n = m.name();
        return n.equals("STONE") || n.equals("COBBLESTONE") || n.equals("DEEPSLATE") || n.equals("COBBLED_DEEPSLATE")
                || n.equals("NETHERRACK") || n.equals("ANDESITE") || n.equals("DIORITE") || n.equals("GRANITE")
                || n.equals("TUFF") || n.equals("BLACKSTONE") || n.equals("BASALT");
    }

    private boolean isLog(Material m) {
        String n = m.name();
        return n.endsWith("_LOG") || n.endsWith("_WOOD") || n.endsWith("_STEM") || n.endsWith("_HYPHAE");
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (e.isCancelled() || e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        Player p = e.getPlayer();
        Material m = e.getBlock().getType();
        if (isOre(m)) progress(p, QType.MINE_ORES, 1);
        if (isStone(m)) progress(p, QType.MINE_STONE, 1);
        if (isLog(m)) progress(p, QType.MINE_WOOD, 1);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (e.isCancelled()) return;
        progress(e.getPlayer(), QType.PLACE_BLOCK, 1);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null) return;
        if (e.getEntity() instanceof Enemy || e.getEntity() instanceof Slime) progress(p, QType.KILL_HOSTILE, 1);
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) progress(e.getPlayer(), QType.FISH, 1);
    }

    @EventHandler
    public void onCraft(CraftItemEvent e) {
        if (e.isCancelled() || !(e.getWhoClicked() instanceof Player)) return;
        int amt = 1;
        try {
            if (e.getRecipe() != null && e.getRecipe().getResult() != null) amt = Math.max(1, e.getRecipe().getResult().getAmount());
        } catch (Throwable ignored) {
        }
        progress((Player) e.getWhoClicked(), QType.CRAFT, amt);
    }

    @EventHandler
    public void onEnchant(EnchantItemEvent e) {
        if (!e.isCancelled()) progress(e.getEnchanter(), QType.ENCHANT, 1);
    }

    @EventHandler
    public void onEat(PlayerItemConsumeEvent e) {
        if (!e.isCancelled()) progress(e.getPlayer(), QType.EAT, 1);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo() == null) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        double dx = e.getTo().getX() - e.getFrom().getX();
        double dz = e.getTo().getZ() - e.getFrom().getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist <= 0 || dist > 8) return;
        double acc = walkAccum.containsKey(id) ? walkAccum.get(id) : 0.0D;
        acc += dist;
        if (acc >= 20.0D) {
            int steps = (int) (acc / 20.0D);
            acc -= steps * 20.0D;
            progress(p, QType.WALK, steps * 20);
        }
        walkAccum.put(id, acc);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerData pd = getData(p);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!p.isOnline()) return;
                int unclaimed = 0;
                for (SlotQuest q : pd.daily) if (q.progress >= q.target && !q.claimed) unclaimed++;
                if (pd.weekly != null && pd.weekly.progress >= pd.weekly.target && !pd.weekly.claimed) unclaimed++;
                if (unclaimed > 0) {
                    p.sendMessage(PREFIX + ChatColor.GREEN + "你有 " + ChatColor.GOLD + unclaimed + ChatColor.GREEN + " 个任务奖励可以领取，输入 " + ChatColor.YELLOW + "/quests" + ChatColor.GREEN + " 打开任务菜单。");
                }
            }
        }.runTaskLater(this, 50L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        walkAccum.remove(id);
        PlayerData pd = cache.remove(id);
        if (pd != null && pd.dirty) savePlayer(id, pd);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用任务系统。");
            return true;
        }
        open((Player) sender);
        return true;
    }
}
