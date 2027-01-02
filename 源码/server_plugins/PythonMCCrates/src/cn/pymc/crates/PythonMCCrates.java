package cn.pymc.crates;

import java.io.File;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

public class PythonMCCrates extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[抽奖宝箱] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_PURPLE + "✦ " + ChatColor.GOLD + "PythonMC 抽奖宝箱大厅" + ChatColor.DARK_PURPLE + " ✦";

    enum CrateType {
        COMMON("普通宝箱", "CHEST", 600D, ChatColor.WHITE, "最常见的基础奖励宝箱"),
        RARE("高级宝箱", "TRAPPED_CHEST", 1500D, ChatColor.AQUA, "包含钻石与高级物品的宝箱"),
        LEGEND("传说宝箱", "ENDER_CHEST", 4000D, ChatColor.GOLD, "有机会抽到下界合金、鞘翅等传说奖励");

        final String display;
        final String icon;
        final double keyCost;
        final ChatColor color;
        final String desc;
        CrateType(String display, String icon, double keyCost, ChatColor color, String desc) {
            this.display = display;
            this.icon = icon;
            this.keyCost = keyCost;
            this.color = color;
            this.desc = desc;
        }
    }

    static class Reward {
        final String label;
        final Material material;
        final int amount;
        final double coins;
        final int weight;
        final boolean announce;
        Reward(double coins, int weight) {
            this.label = String.format("%,.0f 金币", coins);
            this.material = Material.GOLD_INGOT;
            this.amount = 1;
            this.coins = coins;
            this.weight = weight;
            this.announce = coins >= 8000D;
        }
        Reward(String label, Material material, int amount, int weight, boolean announce) {
            this.label = label;
            this.material = material;
            this.amount = amount;
            this.coins = 0D;
            this.weight = weight;
            this.announce = announce;
        }
    }

    private final Map<CrateType, List<Reward>> rewards = new HashMap<CrateType, List<Reward>>();
    private final Map<UUID, BukkitTask> spinTasks = new HashMap<UUID, BukkitTask>();
    private File dataFile;
    private YamlConfiguration data;
    private final Random random = new Random();

    private static class CrateHolder implements InventoryHolder {
        final String view;
        final CrateType type;
        final int page;
        volatile boolean finished = false;
        CrateHolder(String view, CrateType type, int page) {
            this.view = view;
            this.type = type;
            this.page = page;
        }
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        setupRewards();
        if (getCommand("crates") != null) getCommand("crates").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "crates.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        getLogger().info("抽奖宝箱系统已加载：/crates（普通 / 高级 / 传说三档宝箱）");
    }

    @Override
    public void onDisable() {
        for (BukkitTask t : spinTasks.values()) {
            try {
                t.cancel();
            } catch (Throwable ignored) {
            }
        }
        spinTasks.clear();
        save();
        getServer().getScheduler().cancelTasks(this);
    }

    private void setupRewards() {
        rewards.put(CrateType.COMMON, Arrays.asList(
                new Reward(100D, 25), new Reward(200D, 20), new Reward(300D, 15), new Reward(500D, 8),
                new Reward("面包 x16", Material.BREAD, 16, 14, false),
                new Reward("铁锭 x8", Material.IRON_INGOT, 8, 10, false),
                new Reward("金苹果 x1", Material.GOLDEN_APPLE, 1, 5, false),
                new Reward("附魔之瓶 x8", Material.EXPERIENCE_BOTTLE, 8, 5, false)
        ));
        rewards.put(CrateType.RARE, Arrays.asList(
                new Reward(600D, 18), new Reward(1000D, 14), new Reward(1500D, 8),
                new Reward("钻石 x3", Material.DIAMOND, 3, 16, false),
                new Reward("钻石 x5", Material.DIAMOND, 5, 7, false),
                new Reward("金苹果 x3", Material.GOLDEN_APPLE, 3, 10, false),
                new Reward("绿宝石 x8", Material.EMERALD, 8, 10, false),
                new Reward("钻石剑 x1", Material.DIAMOND_SWORD, 1, 6, false),
                new Reward("钻石镐 x1", Material.DIAMOND_PICKAXE, 1, 5, false),
                new Reward("命名牌 x1", Material.NAME_TAG, 1, 4, false),
                new Reward("附魔之瓶 x16", Material.EXPERIENCE_BOTTLE, 16, 4, false)
        ));
        rewards.put(CrateType.LEGEND, Arrays.asList(
                new Reward(3000D, 18), new Reward(5000D, 12), new Reward(8000D, 5),
                new Reward("钻石块 x2", Material.DIAMOND_BLOCK, 2, 14, false),
                new Reward("下界合金锭 x1", Material.NETHERITE_INGOT, 1, 8, true),
                new Reward("鞘翅 x1", Material.ELYTRA, 1, 5, true),
                new Reward("附魔金苹果 x3", Material.ENCHANTED_GOLDEN_APPLE, 3, 8, false),
                new Reward("信标 x1", Material.BEACON, 1, 3, true),
                new Reward("不死图腾 x1", Material.TOTEM_OF_UNDYING, 1, 4, true),
                new Reward("下界合金剑 x1", Material.NETHERITE_SWORD, 1, 3, true),
                new Reward("下界合金镐 x1", Material.NETHERITE_PICKAXE, 1, 3, true),
                new Reward("附魔之瓶 x32", Material.EXPERIENCE_BOTTLE, 32, 5, false)
        ));
    }

    private void save() {
        try {
            data.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存抽奖数据失败: " + ex.getMessage());
        }
    }

    private int keys(UUID id, CrateType type) {
        return data.getInt("players." + id + "." + type.name().toLowerCase(), 0);
    }

    private void setKeys(UUID id, CrateType type, int v) {
        data.set("players." + id + "." + type.name().toLowerCase(), Math.max(0, v));
        save();
    }

    private double wallet(UUID id) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return 0;
            Method m = eco.getClass().getMethod("apiGetBalance", UUID.class);
            return ((Number) m.invoke(eco, id)).doubleValue();
        } catch (Throwable t) {
            return 0;
        }
    }

    private boolean walletWithdraw(UUID id, double amt) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiWithdraw", UUID.class, double.class);
            return Boolean.TRUE.equals(m.invoke(eco, id, amt));
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean walletDeposit(UUID id, double amt) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiDeposit", UUID.class, double.class);
            return Boolean.TRUE.equals(m.invoke(eco, id, amt));
        } catch (Throwable t) {
            return false;
        }
    }

    private Material mat(String id, String fallback) {
        Material m = Material.matchMaterial(id);
        if (m == null) m = Material.matchMaterial(fallback);
        return m == null ? Material.PAPER : m;
    }

    private ItemStack item(Material material, String name, String... lines) {
        ItemStack it = new ItemStack(material, Math.max(1, Math.min(64, 1)));
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(new ArrayList<String>(Arrays.asList(lines)));
            it.setItemMeta(meta);
        }
        return it;
    }

    private ItemStack amountItem(Material material, int amount, String name, String... lines) {
        ItemStack it = new ItemStack(material, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(new ArrayList<String>(Arrays.asList(lines)));
            it.setItemMeta(meta);
        }
        return it;
    }

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
        } catch (Throwable ignored) {
        }
    }

    private String keyLine(UUID id) {
        return ChatColor.GRAY + "你的钥匙：" + ChatColor.WHITE + "普通 " + ChatColor.YELLOW + keys(id, CrateType.COMMON)
                + ChatColor.GRAY + " / " + ChatColor.AQUA + "高级 " + keys(id, CrateType.RARE)
                + ChatColor.GRAY + " / " + ChatColor.GOLD + "传说 " + keys(id, CrateType.LEGEND);
    }

    private void openMain(Player p) {
        UUID id = p.getUniqueId();
        Inventory inv = Bukkit.createInventory(new CrateHolder("main", null, 0), 54, TITLE);
        ItemStack pane = item(mat("PURPLE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        List<String> info = new ArrayList<String>();
        info.add(ChatColor.GRAY + "打开宝箱可以获得金币、装备和稀有道具。");
        info.add(keyLine(id));
        info.add(ChatColor.GRAY + "累计抽奖次数：" + ChatColor.AQUA + data.getInt("players." + id + ".spins", 0) + " 次");
        info.add(ChatColor.YELLOW + "点击下方宝箱即可开启抽奖");
        inv.setItem(4, item(mat("ENDER_CHEST", "CHEST"), ChatColor.GOLD + "" + ChatColor.BOLD + "抽奖宝箱大厅", info.toArray(new String[0])));
        int[] slots = new int[] {20, 22, 24};
        CrateType[] types = CrateType.values();
        for (int i = 0; i < types.length; i++) {
            CrateType t = types[i];
            List<Reward> rs = rewards.get(t);
            List<String> lore = new ArrayList<String>();
            lore.add(t.color + t.desc);
            lore.add(ChatColor.GRAY + "钥匙数量：" + ChatColor.YELLOW + keys(id, t) + " 把");
            lore.add(ChatColor.GRAY + "购买钥匙价格：" + ChatColor.GOLD + String.format("%,.0f", t.keyCost) + " 金币");
            lore.add(ChatColor.GRAY + "可能获得：");
            for (int k = 0; k < Math.min(5, rs.size()); k++) {
                lore.add(ChatColor.DARK_GRAY + " · " + ChatColor.WHITE + rs.get(k).label);
            }
            if (rs.size() > 5) lore.add(ChatColor.DARK_GRAY + " · ...共 " + rs.size() + " 种奖励");
            lore.add("");
            lore.add(keys(id, t) > 0 ? ChatColor.GREEN + "点击开启宝箱！" : ChatColor.YELLOW + "点击用金币购买钥匙并开启");
            inv.setItem(slots[i], item(mat(t.icon, "CHEST"), t.color + "" + ChatColor.BOLD + t.display, lore.toArray(new String[0])));
        }
        boolean freeReady = !LocalDate.now().toString().equals(data.getString("players." + id + ".lastFree", ""));
        inv.setItem(29, item(mat("TRIPWIRE_HOOK", "PAPER"), ChatColor.GREEN + "每日免费钥匙",
                ChatColor.GRAY + "每天可以免费领取 1 把普通宝箱钥匙",
                freeReady ? ChatColor.YELLOW + "今天还没有领取 · 点击领取" : ChatColor.GRAY + "今天已领取，明天再来",
                ChatColor.GRAY + "每日 0 点刷新领取资格"));
        inv.setItem(31, item(mat("BOOK", "PAPER"), ChatColor.AQUA + "我的抽奖记录",
                ChatColor.GRAY + "查看最近 15 次抽奖获得的奖励",
                ChatColor.GRAY + "累计抽奖：" + data.getInt("players." + id + ".spins", 0) + " 次",
                ChatColor.YELLOW + "点击查看记录"));
        inv.setItem(33, item(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "金币余额",
                ChatColor.GRAY + "当前钱包：" + ChatColor.YELLOW + String.format("%,.2f", wallet(id)) + " 金币",
                ChatColor.GRAY + "金币可以通过挖矿、交易、任务、职业获得"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭抽奖大厅"));
        p.openInventory(inv);
    }

    private void openBuy(Player p, CrateType t) {
        Inventory inv = Bukkit.createInventory(new CrateHolder("buy", t, 0), 27, ChatColor.DARK_PURPLE + "购买钥匙 · " + t.display);
        ItemStack pane = item(mat("PURPLE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        inv.setItem(11, item(mat(t.icon, "CHEST"), t.color + t.display + " 钥匙",
                ChatColor.GRAY + "价格：" + ChatColor.GOLD + String.format("%,.0f", t.keyCost) + " 金币 / 把",
                ChatColor.GRAY + "当前钱包：" + ChatColor.YELLOW + String.format("%,.2f", wallet(p.getUniqueId())),
                ChatColor.GRAY + "当前钥匙：" + ChatColor.YELLOW + keys(p.getUniqueId(), t) + " 把"));
        inv.setItem(13, item(mat("EMERALD", "GOLD_INGOT"), ChatColor.GREEN + "购买 1 把钥匙并立即开启",
                ChatColor.GRAY + "花费 " + String.format("%,.0f", t.keyCost) + " 金币",
                ChatColor.YELLOW + "点击购买并开启宝箱"));
        inv.setItem(15, item(mat("RED_STAINED_GLASS_PANE", "BARRIER"), ChatColor.RED + "返回宝箱大厅",
                ChatColor.GRAY + "返回抽奖宝箱大厅"));
        p.openInventory(inv);
    }

    private void openHistory(Player p, int page) {
        UUID id = p.getUniqueId();
        List<String> hist = data.getStringList("players." + id + ".history");
        List<String> rev = new ArrayList<String>();
        for (int i = hist.size() - 1; i >= 0; i--) rev.add(hist.get(i));
        int perPage = 28;
        int pages = Math.max(1, (rev.size() + perPage - 1) / perPage);
        if (page < 0) page = 0;
        if (page >= pages) page = pages - 1;
        Inventory inv = Bukkit.createInventory(new CrateHolder("history", null, page), 54, ChatColor.DARK_AQUA + "抽奖记录 (" + (page + 1) + "/" + pages + ")");
        ItemStack pane = item(mat("PURPLE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int[] slots = new int[] {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };
        int start = page * perPage;
        for (int i = 0; i < perPage && start + i < rev.size(); i++) {
            String[] parts = rev.get(start + i).split("\\|", 3);
            inv.setItem(slots[i], item(mat("PAPER", "MAP"), ChatColor.AQUA + "抽奖记录",
                    ChatColor.GRAY + "时间：" + ChatColor.WHITE + (parts.length > 0 ? parts[0] : "?"),
                    ChatColor.GRAY + "宝箱：" + ChatColor.WHITE + (parts.length > 1 ? parts[1] : "?"),
                    ChatColor.GRAY + "奖励：" + ChatColor.GOLD + (parts.length > 2 ? parts[2] : "?")));
        }
        if (page > 0) inv.setItem(48, item(mat("ARROW", "PAPER"), ChatColor.YELLOW + "上一页", ChatColor.GRAY + "查看更近的记录"));
        if (page + 1 < pages) inv.setItem(50, item(mat("ARROW", "PAPER"), ChatColor.YELLOW + "下一页", ChatColor.GRAY + "查看更早的记录"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回宝箱大厅", ChatColor.GRAY + "返回抽奖宝箱大厅"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭抽奖记录"));
        p.openInventory(inv);
    }

    private Reward roll(CrateType t) {
        List<Reward> list = rewards.get(t);
        int total = 0;
        for (Reward r : list) total += r.weight;
        int pick = random.nextInt(Math.max(1, total));
        for (Reward r : list) {
            pick -= r.weight;
            if (pick < 0) return r;
        }
        return list.get(0);
    }

    private ItemStack rewardIcon(Reward r) {
        if (r.coins > 0) return amountItem(Material.GOLD_INGOT, 1, ChatColor.GOLD + r.label, ChatColor.GRAY + "金币奖励");
        return amountItem(r.material, r.amount, ChatColor.AQUA + r.label, ChatColor.GRAY + "抽奖奖励");
    }

    private void deliver(Player p, Reward r) {
        if (r.coins > 0) {
            walletDeposit(p.getUniqueId(), r.coins);
        } else {
            ItemStack it = new ItemStack(r.material, r.amount);
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            for (ItemStack extra : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), extra);
        }
    }

    private void startOpen(Player p, CrateType t) {
        UUID id = p.getUniqueId();
        int k = keys(id, t);
        if (k <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "你没有 " + t.display + " 的钥匙。");
            return;
        }
        setKeys(id, t, k - 1);
        Reward reward = roll(t);
        deliver(p, reward);
        data.set("players." + id + ".spins", data.getInt("players." + id + ".spins", 0) + 1);
        List<String> hist = data.getStringList("players." + id + ".history");
        hist.add(new java.text.SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date()) + "|" + t.display + "|" + reward.label);
        while (hist.size() > 30) hist.remove(0);
        data.set("players." + id + ".history", hist);
        save();
        if (reward.announce && t == CrateType.LEGEND) {
            Bukkit.broadcastMessage(ChatColor.GOLD + "[抽奖宝箱] " + ChatColor.YELLOW + p.getName() + ChatColor.GREEN + " 在" + t.color + t.display + ChatColor.GREEN + "中抽中了 " + ChatColor.GOLD + reward.label + ChatColor.GREEN + "！");
        }
        if (t == CrateType.LEGEND) sound(p, "entity.ender_dragon.growl", 0.6f, 1.5f);
        final CrateHolder holder = new CrateHolder("spin", t, 0);
        Inventory inv = Bukkit.createInventory(holder, 27, t.color + "✦ " + t.display + " 抽奖中...");
        ItemStack pane = item(mat("PURPLE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        inv.setItem(13, rewardIcon(rewards.get(t).get(0)));
        inv.setItem(4, item(mat(t.icon, "CHEST"), t.color + t.display,
                ChatColor.GRAY + "抽奖进行中，请稍候...",
                ChatColor.GRAY + "本次奖励：" + ChatColor.GOLD + reward.label));
        p.openInventory(inv);
        final List<Reward> pool = rewards.get(t);
        BukkitTask old = spinTasks.remove(id);
        if (old != null) {
            try {
                old.cancel();
            } catch (Throwable ignored) {
            }
        }
        final Reward finalReward = reward;
        BukkitTask task = new BukkitRunnable() {
            int tick = 0;
            @Override
            public void run() {
                if (tick >= 28) {
                    inv.setItem(13, rewardIcon(finalReward));
                    inv.setItem(22, item(mat("EMERALD", "GOLD_INGOT"), ChatColor.GREEN + "抽奖完成！获得 " + ChatColor.GOLD + finalReward.label,
                            ChatColor.GRAY + "奖励已发放到你的背包或钱包中"));
                    holder.finished = true;
                    if (p.isOnline()) {
                        p.sendMessage(PREFIX + t.color + t.display + ChatColor.GREEN + " 抽奖结果：" + ChatColor.GOLD + finalReward.label);
                        sound(p, "entity.player.levelup", 1f, 1.2f);
                    }
                    spinTasks.remove(id);
                    cancel();
                    return;
                }
                if (p.isOnline() && p.getOpenInventory() != null && p.getOpenInventory().getTopInventory().getHolder() instanceof CrateHolder) {
                    CrateHolder h = (CrateHolder) p.getOpenInventory().getTopInventory().getHolder();
                    if ("spin".equals(h.view)) {
                        inv.setItem(13, rewardIcon(pool.get((tick / 2) % pool.size())));
                        if (tick % 4 == 0) sound(p, "block.note_block.hat", 0.7f, 1.0f + tick * 0.01f);
                    }
                }
                tick++;
            }
        }.runTaskTimer(this, 1L, 2L);
        spinTasks.put(id, task);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof CrateHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        CrateHolder h = (CrateHolder) e.getView().getTopInventory().getHolder();
        int slot = e.getRawSlot();
        if (slot >= e.getView().getTopInventory().getSize()) return;
        if (h.view.equals("main")) {
            if (slot == 49) {
                p.closeInventory();
                return;
            }
            if (slot == 45) {
                p.closeInventory();
                Bukkit.dispatchCommand(p, "b");
                return;
            }
            if (slot == 29) {
                String today = LocalDate.now().toString();
                if (today.equals(data.getString("players." + p.getUniqueId() + ".lastFree", ""))) {
                    p.sendMessage(PREFIX + ChatColor.YELLOW + "今天已经领取过免费钥匙了，明天 0 点再来。");
                    return;
                }
                data.set("players." + p.getUniqueId() + ".lastFree", today);
                setKeys(p.getUniqueId(), CrateType.COMMON, keys(p.getUniqueId(), CrateType.COMMON) + 1);
                p.sendMessage(PREFIX + ChatColor.GREEN + "已领取今日免费钥匙：" + ChatColor.YELLOW + "普通宝箱钥匙 x1");
                sound(p, "entity.experience_orb.pickup", 0.8f, 1.3f);
                openMain(p);
                return;
            }
            if (slot == 31) {
                openHistory(p, 0);
                return;
            }
            CrateType[] types = CrateType.values();
            int[] crateSlots = new int[] {20, 22, 24};
            for (int i = 0; i < crateSlots.length; i++) {
                if (slot == crateSlots[i]) {
                    CrateType t = types[i];
                    if (keys(p.getUniqueId(), t) > 0) {
                        startOpen(p, t);
                    } else {
                        sound(p, "ui.button.click", 0.8f, 1f);
                        openBuy(p, t);
                    }
                    return;
                }
            }
        } else if (h.view.equals("buy")) {
            if (slot == 15) {
                openMain(p);
            } else if (slot == 13) {
                CrateType t = h.type;
                if (walletWithdraw(p.getUniqueId(), t.keyCost)) {
                    setKeys(p.getUniqueId(), t, keys(p.getUniqueId(), t) + 1);
                    p.sendMessage(PREFIX + ChatColor.GREEN + "花费 " + ChatColor.GOLD + String.format("%,.0f", t.keyCost) + " 金币" + ChatColor.GREEN + " 购买了 1 把" + t.display + "钥匙。");
                    startOpen(p, t);
                } else {
                    p.sendMessage(PREFIX + ChatColor.RED + "金币不足，需要 " + String.format("%,.0f", t.keyCost) + " 金币。");
                    sound(p, "entity.villager.no", 0.8f, 1f);
                }
            }
        } else if (h.view.equals("history")) {
            if (slot == 49) p.closeInventory();
            else if (slot == 45) openMain(p);
            else if (slot == 48) openHistory(p, h.page - 1);
            else if (slot == 50) openHistory(p, h.page + 1);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player)) return;
        Player p = (Player) e.getPlayer();
        if (!(e.getInventory().getHolder() instanceof CrateHolder)) return;
        CrateHolder h = (CrateHolder) e.getInventory().getHolder();
        if ("spin".equals(h.view) && !h.finished) {
            if (p.isOnline()) {
                new BukkitRunnable() {
                    @Override
                    public void run() {
                        if (p.isOnline() && !(p.getOpenInventory().getTopInventory().getHolder() instanceof CrateHolder)) {
                            openMain(p);
                        }
                    }
                }.runTaskLater(this, 35L);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        BukkitTask t = spinTasks.get(e.getPlayer().getUniqueId());
        if (t != null) {
            try {
                t.cancel();
            } catch (Throwable ignored) {
            }
            spinTasks.remove(e.getPlayer().getUniqueId());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 3 && args[0].equalsIgnoreCase("give") && sender.hasPermission("pythonmc.crates.admin")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "玩家不在线。");
                return true;
            }
            CrateType t = null;
            try {
                t = CrateType.valueOf(args[2].toUpperCase());
            } catch (Throwable ignored) {
            }
            if (t == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "宝箱类型：common / rare / legend");
                return true;
            }
            setKeys(target.getUniqueId(), t, keys(target.getUniqueId(), t) + 1);
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已给予 " + target.getName() + " 1 把 " + t.display + " 钥匙。");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用抽奖宝箱。");
            return true;
        }
        openMain((Player) sender);
        return true;
    }
}
