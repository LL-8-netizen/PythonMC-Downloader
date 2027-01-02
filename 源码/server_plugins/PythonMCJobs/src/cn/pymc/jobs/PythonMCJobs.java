package cn.pymc.jobs;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerFishEvent;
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

public class PythonMCJobs extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[职业] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_GREEN + "✦ " + ChatColor.GOLD + "PythonMC 职业中心" + ChatColor.DARK_GREEN + " ✦";
    private static final int[] JOB_SLOTS = new int[] {10, 12, 14, 16, 20, 22};

    private static class JobDef {
        final String id;
        final String name;
        final String icon;
        final String fallback;
        final String desc;
        final String actionDesc;
        final double actionCoins;
        final int actionXp;
        JobDef(String id, String name, String icon, String fallback, String desc, String actionDesc, double actionCoins, int actionXp) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.fallback = fallback;
            this.desc = desc;
            this.actionDesc = actionDesc;
            this.actionCoins = actionCoins;
            this.actionXp = actionXp;
        }
    }

    private static final JobDef[] JOBS = new JobDef[] {
            new JobDef("miner", "矿工", "DIAMOND_PICKAXE", "IRON_PICKAXE",
                    "挖掘矿石与石头积累经验，越稀有的矿经验越高。", "挖掘矿石 / 石头", 1.0D, 8),
            new JobDef("farmer", "农夫", "WHEAT", "SEEDS",
                    "收获成熟的农作物和南瓜西瓜，勤劳致富。", "收获成熟农作物", 1.2D, 6),
            new JobDef("hunter", "猎人", "BOW", "ARROW",
                    "击杀僵尸、骷髅、苦力怕等怪物成为赏金猎人。", "击杀怪物", 1.8D, 10),
            new JobDef("fisher", "渔夫", "FISHING_ROD", "STRING",
                    "钓鱼获得经验和金币，每一次咬钩都有收获。", "成功钓鱼", 2.0D, 9),
            new JobDef("builder", "建筑师", "BRICKS", "COBBLESTONE",
                    "放置建筑方块赚取经验，适合喜欢建造的玩家。", "放置建筑方块", 0.6D, 4),
            new JobDef("explorer", "探险家", "COMPASS", "MAP",
                    "在世界上行走探索，每走 30 格获得经验和金币。", "行走探索 30 格", 1.5D, 9)
    };

    private final Map<UUID, Long> actionCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Double> walkAccum = new HashMap<UUID, Double>();
    private final Map<UUID, Long> moveMsgCooldown = new HashMap<UUID, Long>();
    private final Set<Material> ORES = new HashSet<Material>();
    private final Set<Material> CROPS = new HashSet<Material>();
    private final Set<Material> BUILDING_BLOCKS = new HashSet<Material>();
    private File dataFile;
    private YamlConfiguration data;
    private boolean dirty = false;

    private static class JobHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        for (Material m : Material.values()) {
            String n = m.name();
            if (n.endsWith("_ORE") || n.equals("ANCIENT_DEBRIS") || n.equals("STONE") || n.equals("DEEPSLATE")
                    || n.equals("COBBLESTONE") || n.equals("COAL_BLOCK") || n.equals("NETHER_QUARTZ_ORE")) {
                ORES.add(m);
            }
            if (n.equals("WHEAT") || n.equals("CARROTS") || n.equals("POTATOES") || n.equals("BEETROOTS")
                    || n.equals("NETHER_WART") || n.equals("PUMPKIN") || n.equals("MELON") || n.equals("COCOA")
                    || n.equals("SWEET_BERRY_BUSH")) {
                CROPS.add(m);
            }
            if (m.isBlock() && n.endsWith("_PLANKS") || m.isBlock() && (n.endsWith("_LOG") || n.endsWith("BRICKS")
                    || n.endsWith("STONE") || n.endsWith("CONCRETE") || n.endsWith("GLASS") || n.endsWith("WOOL")
                    || n.endsWith("TERRACOTTA") || n.equals("DIRT") || n.equals("GRASS_BLOCK") || n.equals("SAND"))) {
                BUILDING_BLOCKS.add(m);
            }
        }
        ORES.remove(Material.AIR);
        CROPS.remove(Material.AIR);
        if (getCommand("jobs") != null) {
            getCommand("jobs").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        loadData();
        new BukkitRunnable() {
            @Override
            public void run() {
                if (dirty) saveData();
            }
        }.runTaskTimer(this, 600L, 600L);
        getLogger().info("职业系统已加载：/jobs（6 种职业）");
    }

    @Override
    public void onDisable() {
        saveData();
        getServer().getScheduler().cancelTasks(this);
    }

    private void loadData() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "jobs.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
    }

    private void saveData() {
        try {
            data.save(dataFile);
            dirty = false;
        } catch (Exception ex) {
            getLogger().warning("保存职业数据失败: " + ex.getMessage());
        }
    }

    private JobDef job(String id) {
        if (id == null) return null;
        for (JobDef j : JOBS) if (j.id.equalsIgnoreCase(id)) return j;
        return null;
    }

    private String activeJob(UUID id) {
        return data.getString("players." + id + ".job", "");
    }

    private int level(UUID id, String jobId) {
        return data.getInt("stats." + id + "." + jobId + ".level", 0);
    }

    private int xp(UUID id, String jobId) {
        return data.getInt("stats." + id + "." + jobId + ".xp", 0);
    }

    private int totalLevel(UUID id) {
        int sum = 0;
        for (JobDef j : JOBS) sum += level(id, j.id);
        return sum;
    }

    private int need(int level) {
        return 100 + level * 45;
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

    private boolean withdraw(UUID id, double amt) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiWithdraw", UUID.class, double.class);
            return Boolean.TRUE.equals(m.invoke(eco, id, amt));
        } catch (Throwable t) {
            return false;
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

    private void actionBar(Player p, String text) {
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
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

    private void openJobs(Player p) {
        Inventory inv = Bukkit.createInventory(new JobHolder(), 54, TITLE);
        ItemStack pane = item(mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        String active = activeJob(p.getUniqueId());
        JobDef cur = job(active);
        inv.setItem(4, item(mat("GOLDEN_PICKAXE", "GOLD_PICKAXE"), ChatColor.GOLD + "" + ChatColor.BOLD + "职业中心",
                ChatColor.GRAY + "当前职业：" + (cur == null ? ChatColor.YELLOW + "未选择" : ChatColor.GREEN + cur.name),
                ChatColor.GRAY + "总职业等级：" + ChatColor.AQUA + totalLevel(p.getUniqueId()),
                ChatColor.GRAY + "金币余额：" + ChatColor.YELLOW + String.format("%.0f", balance(p.getUniqueId())),
                ChatColor.YELLOW + "点击下方职业卡片选择或切换职业"));
        for (int i = 0; i < JOBS.length; i++) {
            JobDef j = JOBS[i];
            int lv = level(p.getUniqueId(), j.id);
            int curXp = xp(p.getUniqueId(), j.id);
            int need = need(lv);
            boolean isCurrent = j.id.equals(active);
            double earned = data.getDouble("stats." + p.getUniqueId() + "." + j.id + ".earned", 0);
            int actions = data.getInt("stats." + p.getUniqueId() + "." + j.id + ".actions", 0);
            inv.setItem(JOB_SLOTS[i], item(mat(j.icon, j.fallback),
                    (isCurrent ? ChatColor.GREEN + "" + ChatColor.BOLD + "✔ " : ChatColor.GOLD + "") + j.name + (isCurrent ? ChatColor.GREEN + "（当前职业）" : ""),
                    ChatColor.GRAY + j.desc,
                    ChatColor.AQUA + "主要动作：" + ChatColor.WHITE + j.actionDesc,
                    ChatColor.GOLD + "每日动作奖励：" + ChatColor.YELLOW + String.format("%.1f", j.actionCoins) + " 金币 + " + j.actionXp + " 经验",
                    ChatColor.YELLOW + "等级：" + ChatColor.WHITE + "Lv." + lv + "  " + bar(curXp, need) + ChatColor.GRAY + " " + curXp + "/" + need,
                    ChatColor.GRAY + "累计动作 " + actions + " 次 · 累计赚取 " + String.format("%.0f", earned) + " 金币",
                    isCurrent ? ChatColor.GREEN + "你正在从事这个职业" : ChatColor.YELLOW + "点击" + (active.isEmpty() ? "选择" : "切换（200 金币）") + "此职业"));
        }
        inv.setItem(29, item(mat("BOOK", "PAPER"), ChatColor.AQUA + "职业说明",
                ChatColor.GRAY + "选择职业后完成对应动作即可获得职业经验与金币。",
                ChatColor.GRAY + "经验满后自动升级并发放升级金币奖励。",
                ChatColor.GRAY + "切换职业需要 200 金币，每个职业等级独立保存。"));
        inv.setItem(31, item(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "金币余额",
                ChatColor.GRAY + "当前钱包：" + ChatColor.YELLOW + String.format("%.0f", balance(p.getUniqueId())) + " 金币",
                ChatColor.GRAY + "金币由 PythonMC 交易系统提供"));
        inv.setItem(33, item(mat("NETHER_STAR", "BEACON"), ChatColor.LIGHT_PURPLE + "职业排行榜",
                ChatColor.GRAY + "查看全服职业等级总榜前十名",
                ChatColor.YELLOW + "点击查看"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭职业菜单"));
        PyMCMenu.open(p, inv);
    }

    private void openTop(Player p) {
        final List<Map.Entry<UUID, Integer>> list = new ArrayList<Map.Entry<UUID, Integer>>();
        ConfigurationSection sec = data.getConfigurationSection("stats");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    list.add(new java.util.AbstractMap.SimpleEntry<UUID, Integer>(id, totalLevel(id)));
                } catch (Throwable ignored) {
                }
            }
        }
        Collections.sort(list, new Comparator<Map.Entry<UUID, Integer>>() {
            @Override
            public int compare(Map.Entry<UUID, Integer> a, Map.Entry<UUID, Integer> b) {
                return b.getValue().compareTo(a.getValue());
            }
        });
        Inventory inv = Bukkit.createInventory(new JobHolder(), 54, ChatColor.DARK_GREEN + "职业排行榜 · 总等级前十");
        ItemStack pane = item(mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int[] slots = new int[] {10, 11, 12, 13, 14, 15, 16, 19, 20, 21};
        for (int i = 0; i < slots.length && i < list.size(); i++) {
            Map.Entry<UUID, Integer> e = list.get(i);
            String name = Bukkit.getOfflinePlayer(e.getKey()).getName();
            if (name == null) name = e.getKey().toString().substring(0, 8);
            String jobName = "无";
            JobDef jd = job(activeJob(e.getKey()));
            if (jd != null) jobName = jd.name;
            inv.setItem(slots[i], item(mat(i == 0 ? "GOLDEN_HELMET" : i == 1 ? "IRON_HELMET" : i == 2 ? "LEATHER_HELMET" : "PAPER", "PAPER"),
                    ChatColor.GOLD + "#" + (i + 1) + " " + ChatColor.YELLOW + name,
                    ChatColor.GRAY + "总职业等级：" + ChatColor.AQUA + e.getValue(),
                    ChatColor.GRAY + "当前职业：" + ChatColor.GREEN + jobName));
        }
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回职业中心", ChatColor.GRAY + "返回职业菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭排行榜"));
        PyMCMenu.open(p, inv);
    }

    private void join(Player p, JobDef target) {
        UUID id = p.getUniqueId();
        String active = activeJob(id);
        if (target.id.equals(active)) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "你已经是" + target.name + "了。");
            return;
        }
        if (!active.isEmpty()) {
            if (!withdraw(id, 200.0D)) {
                p.sendMessage(PREFIX + ChatColor.RED + "切换职业需要 200 金币，你的金币不足。");
                sound(p, "entity.villager.no", 1f, 0.9f);
                return;
            }
        }
        data.set("players." + id + ".job", target.id);
        dirty = true;
        p.sendMessage(PREFIX + ChatColor.GREEN + "你成为了" + ChatColor.GOLD + target.name + ChatColor.GREEN + "！完成「" + target.actionDesc + "」即可获得经验和金币。");
        sound(p, "entity.player.levelup", 0.8f, 1.2f);
        actionBar(p, ChatColor.GOLD + "职业：" + target.name + " · 开始工作吧！");
    }

    private void award(Player p, JobDef job, int xpGain, double coinGain, String what) {
        UUID id = p.getUniqueId();
        if (!job.id.equals(activeJob(id))) return;
        String base = "stats." + id + "." + job.id + ".";
        int lv = data.getInt(base + "level", 0);
        int curXp = data.getInt(base + "xp", 0) + xpGain;
        data.set(base + "actions", data.getInt(base + "actions", 0) + 1);
        data.set(base + "earned", data.getDouble(base + "earned", 0) + coinGain);
        boolean leveled = false;
        while (curXp >= need(lv)) {
            curXp -= need(lv);
            lv++;
            leveled = true;
            double bonus = lv * 50.0D;
            deposit(id, bonus);
            p.sendMessage(PREFIX + ChatColor.GREEN + "职业升级！" + job.name + " 达到 " + ChatColor.GOLD + "Lv." + lv
                    + ChatColor.GREEN + "，奖励 " + ChatColor.YELLOW + String.format("%.0f", bonus) + " 金币" + ChatColor.GREEN + "！");
            try {
                p.sendTitle(ChatColor.GOLD + "" + ChatColor.BOLD + job.name + " 升级！", ChatColor.YELLOW + "Lv." + lv + " · 奖励 " + String.format("%.0f", bonus) + " 金币", 10, 45, 10);
            } catch (Throwable ignored) {
            }
            sound(p, "entity.player.levelup", 1f, 1.1f);
        }
        data.set(base + "level", lv);
        data.set(base + "xp", curXp);
        deposit(id, coinGain);
        dirty = true;
        actionBar(p, ChatColor.GOLD + "[职业] " + ChatColor.WHITE + job.name + " " + ChatColor.AQUA + "+" + xpGain + " 经验 " + ChatColor.YELLOW + "+" + String.format("%.1f", coinGain) + " 金币" + ChatColor.GRAY + " · " + what);
        if (leveled) saveData();
    }

    private boolean cooldown(Player p, long ms) {
        long now = System.currentTimeMillis();
        Long last = actionCooldown.get(p.getUniqueId());
        if (last != null && now - last < ms) return true;
        actionCooldown.put(p.getUniqueId(), now);
        return false;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof JobHolder)) return;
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
        if (slot == 33) {
            sound(p, "ui.button.click", 0.8f, 1.2f);
            openTop(p);
            return;
        }
        for (int i = 0; i < JOB_SLOTS.length; i++) {
            if (slot == JOB_SLOTS[i]) {
                join(p, JOBS[i]);
                sound(p, "ui.button.click", 0.8f, 1.2f);
                openJobs(p);
                return;
            }
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (e.isCancelled() || e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        Player p = e.getPlayer();
        String active = activeJob(p.getUniqueId());
        if (active.isEmpty()) return;
        Block b = e.getBlock();
        Material m = b.getType();
        JobDef jd = job(active);
        if (jd == null) return;
        if (active.equals("miner") && ORES.contains(m)) {
            if (cooldown(p, 300)) return;
            int xp = 8;
            String n = m.name();
            if (n.contains("DIAMOND") || n.contains("EMERALD") || n.contains("ANCIENT")) xp = 30;
            else if (n.contains("GOLD") || n.contains("REDSTONE") || n.contains("LAPIS")) xp = 16;
            else if (n.contains("IRON") || n.contains("COPPER") || n.contains("QUARTZ")) xp = 12;
            else if (n.equals("STONE") || n.equals("DEEPSLATE") || n.equals("COBBLESTONE")) xp = 3;
            award(p, jd, xp, jd.actionCoins, "挖到 " + pretty(m));
        } else if (active.equals("farmer") && CROPS.contains(m)) {
            boolean mature = true;
            if (b.getBlockData() instanceof Ageable) {
                Ageable ag = (Ageable) b.getBlockData();
                mature = ag.getAge() >= ag.getMaximumAge();
            }
            if (!mature) return;
            if (cooldown(p, 250)) return;
            award(p, jd, jd.actionXp, jd.actionCoins, "收获 " + pretty(m));
        }
    }

    private String pretty(Material m) {
        String s = m.name().toLowerCase().replace('_', ' ');
        return s;
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (e.isCancelled()) return;
        Player p = e.getPlayer();
        if (!"builder".equals(activeJob(p.getUniqueId()))) return;
        if (!BUILDING_BLOCKS.contains(e.getBlock().getType())) return;
        if (cooldown(p, 350)) return;
        JobDef jd = job("builder");
        if (jd != null) award(p, jd, jd.actionXp, jd.actionCoins, "放置方块");
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null) return;
        if (!"hunter".equals(activeJob(p.getUniqueId()))) return;
        Entity dead = e.getEntity();
        if (!(dead instanceof Enemy) && !(dead instanceof Slime)) return;
        if (cooldown(p, 250)) return;
        JobDef jd = job("hunter");
        if (jd != null) award(p, jd, jd.actionXp, jd.actionCoins, "击杀 " + pretty(dead.getType().name().equals("ZOMBIE") ? Material.ROTTEN_FLESH : Material.BONE) + " 类怪物");
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = e.getPlayer();
        if (!"fisher".equals(activeJob(p.getUniqueId()))) return;
        JobDef jd = job("fisher");
        if (jd != null) award(p, jd, jd.actionXp, jd.actionCoins, "成功钓到一条鱼");
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getFrom().getWorld() == null || e.getTo() == null) return;
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        Player p = e.getPlayer();
        if (!"explorer".equals(activeJob(p.getUniqueId()))) return;
        double dx = e.getTo().getX() - e.getFrom().getX();
        double dz = e.getTo().getZ() - e.getFrom().getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist <= 0 || dist > 8) return;
        UUID id = p.getUniqueId();
        double acc = walkAccum.containsKey(id) ? walkAccum.get(id) : 0.0D;
        acc += dist;
        if (acc >= 30.0D) {
            acc -= 30.0D;
            JobDef jd = job("explorer");
            if (jd != null) award(p, jd, jd.actionXp, jd.actionCoins, "行走探索 30 格");
        }
        walkAccum.put(id, acc);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String active = activeJob(p.getUniqueId());
        if (!active.isEmpty()) {
            JobDef jd = job(active);
            if (jd != null) {
                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (p.isOnline()) actionBar(p, ChatColor.GOLD + "当前职业：" + jd.name + ChatColor.GRAY + " · 输入 /jobs 查看进度");
                    }
                }.runTaskLater(PythonMCJobs.this, 40L);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        actionCooldown.remove(e.getPlayer().getUniqueId());
        walkAccum.remove(e.getPlayer().getUniqueId());
        moveMsgCooldown.remove(e.getPlayer().getUniqueId());
        saveData();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用职业系统。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length >= 1 && args[0].equalsIgnoreCase("top")) {
            openTop(p);
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("join")) {
            JobDef jd = job(args[1]);
            if (jd == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "未知职业，可选：miner / farmer / hunter / fisher / builder / explorer");
                return true;
            }
            join(p, jd);
            openJobs(p);
            return true;
        }
        openJobs(p);
        return true;
    }
}
