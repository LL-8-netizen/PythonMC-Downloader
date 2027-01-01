package cn.pymc.economy;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

/**
 * PythonMC 交易系统：金币、商店、玩家寄售拍卖行、系统珍品（附魔书 / 附魔物品 / 特殊道具）。
 */
public class PythonMCEconomy extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[交易] " + ChatColor.RESET;
    private static final String CURRENCY = "金币";
    private static final double SHOP_MULTIPLIER = 0.6;
    private static final int AUCTION_PAGE_SIZE = 36;
    private static final int SHOP_PAGE_SIZE = 36;
    private static final int MY_AUCTION_PAGE_SIZE = 45;

    private File dataFile;
    private File auctionFile;
    private final Map<UUID, Double> balances = new HashMap<UUID, Double>();
    private final List<ShopEntry> shopEntries = new ArrayList<ShopEntry>();
    private final List<AuctionListing> listings = new ArrayList<AuctionListing>();
    private final List<ServerOffer> serverOffers = new ArrayList<ServerOffer>();
    private final Map<UUID, PriceHolder> pricing = new HashMap<UUID, PriceHolder>();
    private final DecimalFormat fmt = new DecimalFormat("#,##0.##");
    private BukkitTask hudTask;
    private BukkitTask autoSaveTask;

    // ------------------------------------------------------------------
    // 数据结构
    // ------------------------------------------------------------------
    private static class ShopEntry {
        Material material;
        double price;
        String name;
        String category;
    }

    private static class ShopHolder implements InventoryHolder {
        private Inventory inventory;
        String category = "all";
        int page = 0;
        final Map<Integer, ShopEntry> slots = new HashMap<Integer, ShopEntry>();

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class HubHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class AuctionHolder implements InventoryHolder {
        private Inventory inventory;
        String category = "all";
        int page = 0;
        List<AuctionOffer> offers = new ArrayList<AuctionOffer>();

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class MyAuctionHolder implements InventoryHolder {
        private Inventory inventory;
        int page = 0;
        List<AuctionListing> items = new ArrayList<AuctionListing>();

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class PriceHolder implements InventoryHolder {
        private Inventory inventory;
        ItemStack item;
        double price = 500.0;
        boolean finished = false;
        UUID owner;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static class AuctionListing {
        String id;
        UUID seller;
        String sellerName;
        ItemStack item;
        double price;
    }

    private static class ServerOffer {
        String id;
        String category;
        ItemStack item;
        double price;
        String label;
    }

    private static class AuctionOffer {
        String id;
        boolean server;
        String sellerName;
        UUID seller;
        UUID listingSeller;
        ItemStack item;
        double price;
        String label;
        AuctionListing listing;
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------
    @Override
    public void onEnable() {
        dataFile = new File(getDataFolder(), "balances.yml");
        auctionFile = new File(getDataFolder(), "auctions.yml");
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        loadBalances();
        loadAuctions();
        setupShop();
        buildServerOffers();
        if (getCommand("shop") != null) {
            getCommand("shop").setExecutor(this);
        }
        if (getCommand("sell") != null) {
            getCommand("sell").setExecutor(this);
        }
        if (getCommand("money") != null) {
            getCommand("money").setExecutor(this);
        }
        if (getCommand("pay") != null) {
            getCommand("pay").setExecutor(this);
        }
        if (getCommand("eco") != null) {
            getCommand("eco").setExecutor(this);
        }
        if (getCommand("auction") != null) {
            getCommand("auction").setExecutor(this);
            getCommand("auction").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        startTasks();
        getLogger().info("交易系统已加载：/shop 交易中心，/ah 拍卖行（挖矿可得金币，金币显示在物品栏上方）");
    }

    @Override
    public void onDisable() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
        saveBalances();
        saveAuctions();
    }

    private void startTasks() {
        if (hudTask != null) {
            hudTask.cancel();
        }
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
        }
        hudTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    updateHud(online);
                }
            }
        }, 20L, 20L);
        autoSaveTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                saveBalances();
            }
        }, 1200L, 1200L);
    }

    private void updateHud(Player p) {
        if (p == null || !p.isOnline()) {
            return;
        }
        String text = ChatColor.GOLD + "金币 " + ChatColor.YELLOW + money(getBalance(p.getUniqueId()))
                + ChatColor.DARK_GRAY + "  |  " + ChatColor.GRAY + "挖矿可得金币";
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent e) {
        updateHud(e.getPlayer());
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent e) {
        if (e.isCancelled()) {
            return;
        }
        Player p = e.getPlayer();
        if (p == null || p.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        double reward = miningReward(e.getBlock().getType().name());
        if (reward <= 0) {
            return;
        }
        add(p.getUniqueId(), reward);
        String msg = ChatColor.GOLD + "挖矿 +" + ChatColor.YELLOW + fmt.format(reward) + " " + CURRENCY
                + ChatColor.DARK_GRAY + "  |  " + ChatColor.GOLD + "当前金币 " + ChatColor.YELLOW + money(getBalance(p.getUniqueId()));
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(msg));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.35f, 1.5f);
        } catch (Throwable ignored) {
        }
    }

    private double miningReward(String type) {
        if (type == null) {
            return 0;
        }
        if (type.contains("DIAMOND_ORE")) {
            return 80.0;
        }
        if (type.contains("EMERALD_ORE")) {
            return 100.0;
        }
        if (type.equals("ANCIENT_DEBRIS")) {
            return 60.0;
        }
        if (type.equals("NETHER_GOLD_ORE")) {
            return 20.0;
        }
        if (type.contains("GOLD_ORE")) {
            return 35.0;
        }
        if (type.contains("LAPIS_ORE")) {
            return 25.0;
        }
        if (type.contains("REDSTONE_ORE")) {
            return 20.0;
        }
        if (type.contains("IRON_ORE")) {
            return 18.0;
        }
        if (type.contains("COPPER_ORE")) {
            return 10.0;
        }
        if (type.contains("COAL_ORE")) {
            return 12.0;
        }
        if (type.equals("NETHER_QUARTZ_ORE")) {
            return 15.0;
        }
        if (type.contains("AMETHYST_CLUSTER")) {
            return 12.0;
        }
        if (type.equals("STONE") || type.equals("DEEPSLATE") || type.equals("COBBLESTONE")
                || type.equals("COBBLED_DEEPSLATE") || type.equals("NETHERRACK")
                || type.equals("ANDESITE") || type.equals("DIORITE") || type.equals("GRANITE")
                || type.equals("TUFF") || type.equals("CALCITE") || type.equals("BASALT")
                || type.equals("BLACKSTONE") || type.equals("END_STONE")) {
            return 1.0;
        }
        return 0;
    }

    // ------------------------------------------------------------------
    // 余额存储
    // ------------------------------------------------------------------
    private void loadBalances() {
        balances.clear();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = cfg.getConfigurationSection("balances");
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            try {
                balances.put(UUID.fromString(key), sec.getDouble(key));
            } catch (Exception ignored) {
            }
        }
    }

    private void saveBalances() {
        YamlConfiguration cfg = new YamlConfiguration();
        for (Map.Entry<UUID, Double> e : balances.entrySet()) {
            cfg.set("balances." + e.getKey().toString(), e.getValue());
        }
        try {
            cfg.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("保存 balances.yml 失败: " + ex.getMessage());
        }
    }

    private double getBalance(UUID id) {
        Double v = balances.get(id);
        return v == null ? 0.0 : v.doubleValue();
    }

    private void setBalance(UUID id, double value) {
        if (value < 0) {
            value = 0;
        }
        balances.put(id, value);
        Player online = Bukkit.getPlayer(id);
        if (online != null) {
            updateHud(online);
        }
    }

    private boolean take(UUID id, double amount) {
        double bal = getBalance(id);
        if (bal + 0.0001 < amount) {
            return false;
        }
        setBalance(id, bal - amount);
        return true;
    }

    private void add(UUID id, double amount) {
        if (amount <= 0) {
            return;
        }
        setBalance(id, getBalance(id) + amount);
    }

    public double apiGetBalance(UUID id) {
        return getBalance(id);
    }

    public boolean apiWithdraw(UUID id, double amount) {
        if (id == null || amount <= 0) {
            return false;
        }
        boolean ok = take(id, amount);
        if (ok) {
            saveBalances();
        }
        return ok;
    }

    public boolean apiDeposit(UUID id, double amount) {
        if (id == null || amount <= 0) {
            return false;
        }
        add(id, amount);
        saveBalances();
        return true;
    }

    private String money(double value) {
        return fmt.format(value) + " " + CURRENCY;
    }

    private double parseAmount(String raw) {
        try {
            return Double.parseDouble(raw.replace(",", "").trim());
        } catch (Exception ex) {
            return -1;
        }
    }

    // ------------------------------------------------------------------
    // 商店
    // ------------------------------------------------------------------
    private Material mat(String name, String fallback) {
        Material m = Material.matchMaterial(name);
        if (m == null) {
            m = Material.matchMaterial(fallback);
        }
        return m == null ? Material.PAPER : m;
    }

    private void setupShop() {
        shopEntries.clear();
        // 食物
        addShopEntries("food", new Object[][] {
            {"APPLE", 12.0, "苹果"}, {"BREAD", 16.0, "面包"}, {"COOKED_BEEF", 20.0, "牛排"},
            {"COOKED_PORKCHOP", 18.0, "熟猪排"}, {"COOKED_CHICKEN", 16.0, "熟鸡肉"},
            {"GOLDEN_APPLE", 150.0, "金苹果"}, {"CARROT", 6.0, "胡萝卜"}, {"POTATO", 6.0, "马铃薯"},
            {"BEETROOT", 6.0, "甜菜根"}, {"MELON_SLICE", 5.0, "西瓜片"}, {"SWEET_BERRIES", 5.0, "甜浆果"},
            {"CAKE", 60.0, "蛋糕"}, {"COOKIE", 8.0, "曲奇"}, {"PUMPKIN_PIE", 20.0, "南瓜派"},
        });
        // 矿物
        addShopEntries("ore", new Object[][] {
            {"COAL", 10.0, "煤炭"}, {"IRON_INGOT", 35.0, "铁锭"}, {"GOLD_INGOT", 45.0, "金锭"},
            {"COPPER_INGOT", 25.0, "铜锭"}, {"DIAMOND", 180.0, "钻石"}, {"EMERALD", 120.0, "绿宝石"},
            {"LAPIS_LAZULI", 20.0, "青金石"}, {"REDSTONE", 15.0, "红石粉"}, {"QUARTZ", 30.0, "下界石英"},
            {"AMETHYST_SHARD", 40.0, "紫水晶碎片"}, {"COAL_BLOCK", 90.0, "煤炭块"}, {"IRON_BLOCK", 315.0, "铁块"},
            {"GOLD_BLOCK", 405.0, "金块"}, {"DIAMOND_BLOCK", 1620.0, "钻石块"},
        });
        // 材料
        addShopEntries("material", new Object[][] {
            {"WHEAT", 8.0, "小麦"}, {"SUGAR_CANE", 10.0, "甘蔗"}, {"STRING", 12.0, "线"},
            {"LEATHER", 25.0, "皮革"}, {"BONE", 15.0, "骨头"}, {"GUNPOWDER", 30.0, "火药"},
            {"BLAZE_ROD", 60.0, "烈焰棒"}, {"SLIME_BALL", 20.0, "粘液球"}, {"ENDER_PEARL", 80.0, "末影珍珠"},
            {"EXPERIENCE_BOTTLE", 90.0, "附魔之瓶"}, {"HAY_BLOCK", 70.0, "干草块"}, {"CLAY_BALL", 8.0, "粘土球"},
            {"FLINT", 12.0, "燧石"}, {"FEATHER", 8.0, "羽毛"},
        });
        // 杂项
        addShopEntries("misc", new Object[][] {
            {"FIREWORK_ROCKET", 40.0, "烟花火箭"}, {"TORCH", 5.0, "火把"}, {"OAK_PLANKS", 6.0, "橡木木板"},
            {"GLASS", 8.0, "玻璃"}, {"OAK_LOG", 10.0, "橡木原木"}, {"STONE", 4.0, "石头"},
            {"BRICKS", 12.0, "红砖块"}, {"CHEST", 30.0, "箱子"}, {"HOPPER", 180.0, "漏斗"},
            {"OBSIDIAN", 120.0, "黑曜石"}, {"END_STONE", 20.0, "末地石"}, {"NETHER_BRICK", 15.0, "下界砖"},
            {"BOOK", 25.0, "书"}, {"NAME_TAG", 150.0, "命名牌"},
        });
    }

    private void addShopEntries(String category, Object[][] entries) {
        for (int i = 0; i < entries.length; i++) {
            Material material = Material.matchMaterial((String) entries[i][0]);
            if (material == null) {
                continue;
            }
            ShopEntry entry = new ShopEntry();
            entry.material = material;
            entry.price = ((Double) entries[i][1]).doubleValue();
            entry.name = (String) entries[i][2];
            entry.category = category;
            shopEntries.add(entry);
        }
    }

    private List<ShopEntry> shopEntriesFor(String category) {
        List<ShopEntry> out = new ArrayList<ShopEntry>();
        for (ShopEntry e : shopEntries) {
            if ("all".equals(category) || e.category.equals(category)) {
                out.add(e);
            }
        }
        return out;
    }

    private double priceOf(Material material) {
        for (ShopEntry e : shopEntries) {
            if (e.material == material) {
                return e.price;
            }
        }
        return -1;
    }

    private String shopNameOf(Material material) {
        for (ShopEntry e : shopEntries) {
            if (e.material == material) {
                return e.name;
            }
        }
        return material.name();
    }

    private ItemStack pane(Material material, String name) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack button(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material, 1);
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

    private List<String> lines(String... lines) {
        return new ArrayList<String>(Arrays.asList(lines));
    }

    private ItemStack buildShopDisplay(ShopEntry entry) {
        ItemStack item = new ItemStack(entry.material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + entry.name);
            meta.setLore(lines(
                    ChatColor.GRAY + "买入价：" + ChatColor.GREEN + money(entry.price) + ChatColor.GRAY + " / 个",
                    ChatColor.GRAY + "出售价：" + ChatColor.GOLD + money(entry.price * SHOP_MULTIPLIER) + ChatColor.GRAY + " / 个",
                    "",
                    ChatColor.GREEN + "左键 购买 1 个",
                    ChatColor.GREEN + "Shift + 左键 购买 16 个",
                    ChatColor.RED + "右键 出售 1 个",
                    ChatColor.RED + "Shift + 右键 出售 16 个"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private void openMainMenu(Player p) {
        if (!Bukkit.dispatchCommand(p, "b")) {
            p.closeInventory();
        }
    }

    private Inventory createHub(Player p) {
        HubHolder holder = new HubHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_GREEN + "交易中心");
        holder.setInventory(inv);
        Material glass = mat("BLACK_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane(glass, " "));
        }
        inv.setItem(4, button(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "我的余额：" + money(getBalance(p.getUniqueId())),
                lines(ChatColor.GRAY + "玩家 " + p.getName(),
                        ChatColor.GRAY + "系统商店、拍卖行、我的上架、快捷出售都在这里",
                        ChatColor.YELLOW + "点击下方图标即可进入")));
        inv.setItem(19, button(mat("EMERALD", "DIAMOND"), ChatColor.GREEN + "" + ChatColor.BOLD + "系统商店",
                lines(ChatColor.GRAY + "56 种商品，分 4 个分类",
                        ChatColor.GREEN + "左键购买，右键出售，Shift 批量 16 个",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(21, button(mat("GOLDEN_APPLE", "BOOK"), ChatColor.GOLD + "" + ChatColor.BOLD + "拍卖行",
                lines(ChatColor.GRAY + "玩家寄售 + 系统珍品",
                        ChatColor.LIGHT_PURPLE + "附魔书 / 附魔物品 / 特殊道具",
                        ChatColor.GREEN + "可上架自己的物品，也可购买他人寄售",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(23, button(mat("CHEST", "BOOK"), ChatColor.YELLOW + "" + ChatColor.BOLD + "我的上架",
                lines(ChatColor.GRAY + "查看自己寄售的全部物品",
                        ChatColor.GRAY + "点击物品即可下架并取回",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(25, button(mat("HOPPER", "CHEST"), ChatColor.AQUA + "" + ChatColor.BOLD + "快捷出售手持物品",
                lines(ChatColor.GRAY + "把主手的一整组普通物品",
                        ChatColor.GRAY + "按商店收购价直接出售",
                        ChatColor.YELLOW + "点击出售")));
        inv.setItem(29, button(mat("ENCHANTED_BOOK", "BOOK"), ChatColor.LIGHT_PURPLE + "附魔书专区",
                lines(ChatColor.GRAY + "直接查看拍卖行的附魔书分类",
                        ChatColor.GRAY + "锋利 V、经验修补、时运 III 等",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(31, button(mat("DIAMOND_SWORD", "IRON_SWORD"), ChatColor.AQUA + "附魔物品专区",
                lines(ChatColor.GRAY + "直接查看拍卖行的附魔物品分类",
                        ChatColor.GRAY + "附魔钻石剑、镐、胸甲、弓、斧、靴",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(33, button(mat("TOTEM_OF_UNDYING", "GOLDEN_APPLE"), ChatColor.YELLOW + "特殊道具专区",
                lines(ChatColor.GRAY + "直接查看拍卖行的特殊道具分类",
                        ChatColor.GRAY + "不死图腾、鞘翅、信标、下界之星等",
                        ChatColor.YELLOW + "点击打开")));
        inv.setItem(35, button(mat("EMERALD", "DIAMOND"), ChatColor.GREEN + "上架手持物品",
                lines(ChatColor.GRAY + "把主手的 1 个物品寄售到拍卖行",
                        ChatColor.GRAY + "点击后选择价格并确认上架",
                        ChatColor.YELLOW + "点击开始上架")));
        inv.setItem(45, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                lines(ChatColor.GRAY + "返回 PythonMC 功能菜单")));
        inv.setItem(49, button(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭交易中心",
                lines(ChatColor.GRAY + "关闭交易中心")));
        return inv;
    }

    private Inventory createShop(Player p, String category, int page) {
        List<ShopEntry> all = shopEntriesFor(category);
        int maxPage = maxPage(all.size(), SHOP_PAGE_SIZE);
        if (page < 0) {
            page = 0;
        }
        if (page > maxPage) {
            page = maxPage;
        }
        ShopHolder holder = new ShopHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_GREEN + "系统商店");
        holder.setInventory(inv);
        holder.category = category;
        holder.page = page;
        Material glass = mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane(glass, " "));
        }
        inv.setItem(0, categoryButton("all", category, mat("COMPASS", "BOOK"), ChatColor.GOLD + "全部商品"));
        inv.setItem(1, categoryButton("food", category, mat("APPLE", "BREAD"), ChatColor.GREEN + "食物"));
        inv.setItem(2, categoryButton("ore", category, mat("DIAMOND", "EMERALD"), ChatColor.AQUA + "矿物"));
        inv.setItem(3, categoryButton("material", category, mat("WHEAT", "IRON_INGOT"), ChatColor.YELLOW + "材料"));
        inv.setItem(4, categoryButton("misc", category, mat("CHEST", "BOOK"), ChatColor.LIGHT_PURPLE + "杂项"));
        inv.setItem(8, button(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "余额：" + money(getBalance(p.getUniqueId())),
                lines(ChatColor.GRAY + "左键购买 / 右键出售", ChatColor.GRAY + "按住 Shift 一次买卖 16 个")));
        int start = page * SHOP_PAGE_SIZE;
        for (int i = 0; i < SHOP_PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= all.size()) {
                break;
            }
            ShopEntry entry = all.get(idx);
            int slot = 9 + i;
            holder.slots.put(Integer.valueOf(slot), entry);
            inv.setItem(slot, buildShopDisplay(entry));
        }
        if (page > 0) {
            inv.setItem(45, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "上一页",
                    lines(ChatColor.GRAY + "第 " + page + " / " + (maxPage + 1) + " 页")));
        }
        inv.setItem(49, button(mat("PAPER", "BOOK"), ChatColor.WHITE + "第 " + (page + 1) + " / " + (maxPage + 1) + " 页",
                lines(ChatColor.GRAY + "本分类共 " + all.size() + " 种商品")));
        inv.setItem(51, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回交易中心",
                lines(ChatColor.GRAY + "返回交易中心")));
        if (page < maxPage) {
            inv.setItem(53, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "下一页",
                    lines(ChatColor.GRAY + "第 " + (page + 2) + " / " + (maxPage + 1) + " 页")));
        }
        return inv;
    }

    private void openHub(Player p) {
        p.openInventory(createHub(p));
    }

    private void openShop(Player p, String category, int page) {
        p.openInventory(createShop(p, category, page));
    }

    private void openShop(Player p) {
        openShop(p, "all", 0);
    }

    // ------------------------------------------------------------------
    // 系统珍品（拍卖行常驻商品）
    // ------------------------------------------------------------------
    private Enchantment enchant(String key) {
        try {
            Enchantment e = Enchantment.getByKey(NamespacedKey.minecraft(key));
            if (e != null) {
                return e;
            }
        } catch (Throwable ignored) {
        }
        try {
            String upper = key.toUpperCase().replace('-', '_');
            return Enchantment.getByName(upper);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private ItemStack buildServerItem(Material material, String displayName, String... keyLevels) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(displayName);
            if (keyLevels != null) {
                for (String pair : keyLevels) {
                    if (pair == null) {
                        continue;
                    }
                    String[] parts = pair.split(":");
                    if (parts.length != 2) {
                        continue;
                    }
                    Enchantment ench = enchant(parts[0]);
                    if (ench == null) {
                        continue;
                    }
                    int level = 1;
                    try {
                        level = Integer.parseInt(parts[1]);
                    } catch (Exception ignored) {
                    }
                    meta.addEnchant(ench, level, true);
                }
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void offerBook(String id, String displayName, double price, String... keyLevels) {
        ServerOffer o = new ServerOffer();
        o.id = id;
        o.category = "book";
        o.item = buildServerItem(mat("ENCHANTED_BOOK", "BOOK"), ChatColor.GOLD + displayName, keyLevels);
        o.price = price;
        o.label = displayName;
        serverOffers.add(o);
    }

    private void offerEnchanted(String id, String displayName, double price, String material, String... keyLevels) {
        ServerOffer o = new ServerOffer();
        o.id = id;
        o.category = "enchanted";
        o.item = buildServerItem(mat(material, "DIAMOND_SWORD"), ChatColor.AQUA + displayName, keyLevels);
        o.price = price;
        o.label = displayName;
        serverOffers.add(o);
    }

    private void offerSpecial(String id, String displayName, double price, String material, int amount) {
        Material m = mat(material, "NETHER_STAR");
        ItemStack item = buildServerItem(m, ChatColor.LIGHT_PURPLE + displayName);
        item.setAmount(Math.max(1, Math.min(amount, item.getMaxStackSize())));
        ServerOffer o = new ServerOffer();
        o.id = id;
        o.category = "special";
        o.item = item;
        o.price = price;
        o.label = displayName;
        serverOffers.add(o);
    }

    private void buildServerOffers() {
        serverOffers.clear();
        // 附魔书
        offerBook("book_sharpness", "附魔书·锋利 V", 800, "sharpness:5");
        offerBook("book_mending", "附魔书·经验修补", 1500, "mending:1");
        offerBook("book_unbreaking", "附魔书·耐久 III", 600, "unbreaking:3");
        offerBook("book_fortune", "附魔书·时运 III", 900, "fortune:3");
        offerBook("book_silk_touch", "附魔书·精准采集", 700, "silk_touch:1");
        offerBook("book_protection", "附魔书·保护 IV", 800, "protection:4");
        offerBook("book_power", "附魔书·力量 V", 850, "power:5");
        offerBook("book_infinity", "附魔书·无限", 1000, "infinity:1");
        offerBook("book_looting", "附魔书·抢夺 III", 950, "looting:3");
        offerBook("book_thorns", "附魔书·荆棘 III", 650, "thorns:3");
        offerBook("book_efficiency", "附魔书·效率 V", 950, "efficiency:5");
        offerBook("book_feather", "附魔书·摔落缓冲 IV", 600, "feather_falling:4");
        offerBook("book_fire_aspect", "附魔书·火焰附加 II", 800, "fire_aspect:2");
        offerBook("book_knockback", "附魔书·击退 II", 750, "knockback:2");
        offerBook("book_legend_repair", "神级附魔书·修补耐久", 2200, "mending:1", "unbreaking:3");
        offerBook("book_legend_warrior", "神级附魔书·战斗大师", 2600,
                "sharpness:5", "looting:3", "fire_aspect:2");
        // 附魔物品
        offerEnchanted("ench_sword", "附魔钻石剑·王者之刃", 3500, "DIAMOND_SWORD",
                "sharpness:5", "fire_aspect:2", "looting:3", "unbreaking:3", "mending:1");
        offerEnchanted("ench_pickaxe", "附魔钻石镐·财富之镐", 4200, "DIAMOND_PICKAXE",
                "efficiency:5", "fortune:3", "unbreaking:3", "mending:1");
        offerEnchanted("ench_chestplate", "附魔钻石胸甲·守护者", 3800, "DIAMOND_CHESTPLATE",
                "protection:4", "unbreaking:3", "thorns:3", "mending:1");
        offerEnchanted("ench_bow", "附魔弓·无限之弓", 3200, "BOW",
                "power:5", "infinity:1", "flame:1", "unbreaking:3");
        offerEnchanted("ench_axe", "附魔钻石斧·开山斧", 3600, "DIAMOND_AXE",
                "sharpness:5", "efficiency:5", "unbreaking:3");
        offerEnchanted("ench_boots", "附魔钻石靴·疾风之靴", 3400, "DIAMOND_BOOTS",
                "protection:4", "feather_falling:4", "depth_strider:3", "unbreaking:3");
        // 特殊道具
        offerSpecial("sp_totem", "不死图腾", 1200, "TOTEM_OF_UNDYING", 1);
        offerSpecial("sp_elytra", "鞘翅", 2500, "ELYTRA", 1);
        offerSpecial("sp_beacon", "信标", 5000, "BEACON", 1);
        offerSpecial("sp_gapple", "附魔金苹果", 1800, "ENCHANTED_GOLDEN_APPLE", 1);
        offerSpecial("sp_star", "下界之星", 3000, "NETHER_STAR", 1);
        offerSpecial("sp_egg", "龙蛋", 8000, "DRAGON_EGG", 1);
        offerSpecial("sp_bottle", "附魔之瓶 ×32", 1500, "EXPERIENCE_BOTTLE", 32);
        offerSpecial("sp_shulker", "潜影盒", 1000, "SHULKER_BOX", 1);
        offerSpecial("sp_pearl", "末影珍珠 ×16", 900, "ENDER_PEARL", 16);
        offerSpecial("sp_nametag", "命名牌", 300, "NAME_TAG", 1);
        offerSpecial("sp_saddle", "鞍", 500, "SADDLE", 1);
        offerSpecial("sp_firework", "烟花火箭 ×64", 600, "FIREWORK_ROCKET", 64);
        offerSpecial("sp_trident", "三叉戟", 3200, "TRIDENT", 1);
        offerSpecial("sp_heart", "海洋之心", 1600, "HEART_OF_THE_SEA", 1);
    }

    // ------------------------------------------------------------------
    // 拍卖行
    // ------------------------------------------------------------------
    private void loadAuctions() {
        listings.clear();
        if (!auctionFile.exists()) {
            return;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(auctionFile);
        List<?> raw = cfg.getList("listings");
        if (raw == null) {
            return;
        }
        for (Object obj : raw) {
            if (!(obj instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) obj;
            try {
                AuctionListing l = new AuctionListing();
                l.id = String.valueOf(m.get("id"));
                l.seller = UUID.fromString(String.valueOf(m.get("seller")));
                l.sellerName = String.valueOf(m.get("sellerName"));
                l.price = Double.parseDouble(String.valueOf(m.get("price")));
                Object itemObj = m.get("item");
                if (!(itemObj instanceof ItemStack)) {
                    continue;
                }
                l.item = (ItemStack) itemObj;
                l.item = l.item.clone();
                listings.add(l);
            } catch (Exception ignored) {
            }
        }
    }

    private void saveAuctions() {
        YamlConfiguration cfg = new YamlConfiguration();
        List<Map<String, Object>> raw = new ArrayList<Map<String, Object>>();
        for (AuctionListing l : listings) {
            Map<String, Object> m = new HashMap<String, Object>();
            m.put("id", l.id);
            m.put("seller", l.seller.toString());
            m.put("sellerName", l.sellerName);
            m.put("price", Double.valueOf(l.price));
            m.put("item", l.item.clone());
            raw.add(m);
        }
        cfg.set("listings", raw);
        try {
            cfg.save(auctionFile);
        } catch (IOException ex) {
            getLogger().warning("保存 auctions.yml 失败: " + ex.getMessage());
        }
    }

    private boolean isPlainItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return true;
        }
        return !meta.hasEnchants() && !meta.hasDisplayName() && !meta.hasLore();
    }

    private boolean isSpecialItem(ItemStack item) {
        if (item == null) {
            return false;
        }
        Material t = item.getType();
        if (t == Material.TOTEM_OF_UNDYING || t == Material.ELYTRA || t == Material.BEACON
                || t == Material.NETHER_STAR || t == Material.DRAGON_EGG
                || t == Material.ENCHANTED_GOLDEN_APPLE || t == Material.SHULKER_BOX
                || t == Material.EXPERIENCE_BOTTLE || t == Material.TRIDENT
                || t == Material.HEART_OF_THE_SEA || t == Material.SADDLE
                || t == Material.NAME_TAG) {
            return true;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String name = ChatColor.stripColor(meta.getDisplayName());
            if (name != null && (name.contains("特殊") || name.contains("珍品")
                    || name.contains("神秘") || name.contains("宝藏"))) {
                return true;
            }
        }
        return false;
    }

    private String listingCategory(ItemStack item) {
        if (item.getType() == Material.ENCHANTED_BOOK) {
            return "book";
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasEnchants()) {
            return "enchanted";
        }
        if (isSpecialItem(item)) {
            return "special";
        }
        return "special";
    }

    private boolean categoryMatches(AuctionListing l, String category) {
        return "all".equals(category) || listingCategory(l.item).equals(category);
    }

    private List<AuctionOffer> collectOffers(String category) {
        List<AuctionOffer> out = new ArrayList<AuctionOffer>();
        for (ServerOffer s : serverOffers) {
            if ("all".equals(category) || s.category.equals(category)) {
                AuctionOffer o = new AuctionOffer();
                o.id = s.id;
                o.server = true;
                o.sellerName = "系统珍品";
                o.label = s.label;
                o.item = s.item.clone();
                o.price = s.price;
                out.add(o);
            }
        }
        for (AuctionListing l : listings) {
            if (!categoryMatches(l, category)) {
                continue;
            }
            AuctionOffer o = new AuctionOffer();
            o.id = l.id;
            o.server = false;
            o.sellerName = l.sellerName;
            o.seller = l.seller;
            o.listingSeller = l.seller;
            o.label = l.sellerName;
            o.item = l.item.clone();
            o.price = l.price;
            o.listing = l;
            out.add(o);
        }
        return out;
    }

    private ItemStack renderOffer(AuctionOffer offer) {
        ItemStack display = offer.item.clone();
        ItemMeta meta = display.getItemMeta();
        List<String> lore = new ArrayList<String>();
        if (meta != null && meta.hasLore() && meta.getLore() != null) {
            lore.addAll(meta.getLore());
        }
        lore.add("");
        lore.add(ChatColor.GOLD + "售价：" + ChatColor.YELLOW + money(offer.price));
        if (offer.server) {
            lore.add(ChatColor.LIGHT_PURPLE + "卖家：系统珍品");
            lore.add(ChatColor.GREEN + "左键购买");
        } else {
            lore.add(ChatColor.GRAY + "卖家：" + ChatColor.WHITE + offer.sellerName);
            lore.add(ChatColor.GREEN + "左键购买");
        }
        if (meta != null) {
            meta.setLore(lore);
            display.setItemMeta(meta);
        }
        return display;
    }

    private int maxPage(int total, int size) {
        if (total <= 0) {
            return 0;
        }
        return (total - 1) / size;
    }

    private Inventory createAuction(String category, int page, Player p) {
        List<AuctionOffer> all = collectOffers(category);
        int maxPage = maxPage(all.size(), AUCTION_PAGE_SIZE);
        if (page < 0) {
            page = 0;
        }
        if (page > maxPage) {
            page = maxPage;
        }
        AuctionHolder holder = new AuctionHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_GREEN + "拍卖行");
        holder.setInventory(inv);
        holder.category = category;
        holder.page = page;
        Material glass = mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane(glass, " "));
        }
        inv.setItem(0, categoryButton("all", category, mat("NETHER_STAR", "COMPASS"), ChatColor.GOLD + "全部商品"));
        inv.setItem(1, categoryButton("book", category, mat("ENCHANTED_BOOK", "BOOK"), ChatColor.LIGHT_PURPLE + "附魔书"));
        inv.setItem(2, categoryButton("enchanted", category, mat("DIAMOND_SWORD", "IRON_SWORD"), ChatColor.AQUA + "附魔物品"));
        inv.setItem(3, categoryButton("special", category, mat("TOTEM_OF_UNDYING", "GOLDEN_APPLE"), ChatColor.YELLOW + "特殊道具"));
        inv.setItem(4, button(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "我的余额：" + money(getBalance(p.getUniqueId())),
                lines(ChatColor.GRAY + "购买会从余额中扣除" + CURRENCY,
                        ChatColor.GRAY + "卖家寄售的物品购买后金币自动入账")));
        inv.setItem(7, button(mat("HOPPER", "CHEST"), ChatColor.GREEN + "" + ChatColor.BOLD + "拖动上架",
                lines(ChatColor.GRAY + "把背包里的物品拖到这个格子",
                        ChatColor.GRAY + "松开后自动取 1 个进入定价界面",
                        ChatColor.YELLOW + "也可以点击这里上架主手物品")));
        inv.setItem(8, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                lines(ChatColor.GRAY + "返回 PythonMC 功能菜单")));
        int start = page * AUCTION_PAGE_SIZE;
        for (int i = 0; i < AUCTION_PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= all.size()) {
                break;
            }
            AuctionOffer offer = all.get(idx);
            holder.offers.add(offer);
            inv.setItem(9 + i, renderOffer(offer));
        }
        if (all.isEmpty()) {
            inv.setItem(22, button(mat("PAPER", "BOOK"), ChatColor.YELLOW + "这个分类暂时没有商品",
                    lines(ChatColor.GRAY + "可以点击下方「上架手持物品」寄售")));
        }
        if (page > 0) {
            inv.setItem(45, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "上一页",
                    lines(ChatColor.GRAY + "第 " + page + " / " + (maxPage + 1) + " 页")));
        }
        inv.setItem(46, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回交易中心",
                lines(ChatColor.GRAY + "返回交易中心")));
        inv.setItem(47, button(mat("CHEST", "BOOK"), ChatColor.GOLD + "我的上架",
                lines(ChatColor.GRAY + "查看已寄售的物品", ChatColor.GRAY + "可下架并取回", ChatColor.YELLOW + "点击打开")));
        inv.setItem(49, button(mat("PAPER", "BOOK"), ChatColor.WHITE + "第 " + (page + 1) + " / " + (maxPage + 1) + " 页",
                lines(ChatColor.GRAY + "本页 " + holder.offers.size() + " 件商品，共 " + all.size() + " 件")));
        inv.setItem(51, button(mat("EMERALD", "DIAMOND"), ChatColor.GREEN + "上架手持物品",
                lines(ChatColor.GRAY + "把手里的 1 个物品寄售到拍卖行",
                        ChatColor.GRAY + "也可以把背包物品拖到上方「拖动上架」或这里",
                        ChatColor.GRAY + "点击后选择价格并确认上架",
                        ChatColor.YELLOW + "点击定价上架")));
        if (page < maxPage) {
            inv.setItem(53, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "下一页",
                    lines(ChatColor.GRAY + "第 " + (page + 2) + " / " + (maxPage + 1) + " 页")));
        }
        return inv;
    }

    private ItemStack categoryButton(String id, String current, Material material, String name) {
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + "点击查看该分类商品");
        if (id.equals(current)) {
            lore.add(ChatColor.GREEN + "当前分类");
        }
        return button(material, name, lore);
    }

    private void openAuction(Player p, String category, int page) {
        p.openInventory(createAuction(category, page, p));
    }

    private Inventory createMyAuction(int page, Player p) {
        List<AuctionListing> mine = new ArrayList<AuctionListing>();
        for (AuctionListing l : listings) {
            if (l.seller.equals(p.getUniqueId())) {
                mine.add(l);
            }
        }
        int maxPage = maxPage(mine.size(), MY_AUCTION_PAGE_SIZE);
        if (page < 0) {
            page = 0;
        }
        if (page > maxPage) {
            page = maxPage;
        }
        MyAuctionHolder holder = new MyAuctionHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_GREEN + "我的拍卖行上架");
        holder.setInventory(inv);
        holder.page = page;
        Material glass = mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane(glass, " "));
        }
        int start = page * MY_AUCTION_PAGE_SIZE;
        for (int i = 0; i < MY_AUCTION_PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= mine.size()) {
                break;
            }
            AuctionListing l = mine.get(idx);
            holder.items.add(l);
            ItemStack display = l.item.clone();
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<String> lore = new ArrayList<String>();
                if (meta.hasLore() && meta.getLore() != null) {
                    lore.addAll(meta.getLore());
                }
                lore.add("");
                lore.add(ChatColor.GOLD + "售价：" + ChatColor.YELLOW + money(l.price));
                lore.add(ChatColor.GRAY + "编号：" + l.id);
                lore.add(ChatColor.RED + "左键下架并取回物品");
                meta.setLore(lore);
                display.setItemMeta(meta);
            }
            inv.setItem(i, display);
        }
        if (mine.isEmpty()) {
            inv.setItem(22, button(mat("PAPER", "BOOK"), ChatColor.YELLOW + "你还没有上架任何物品",
                    lines(ChatColor.GRAY + "前往拍卖行点击「上架手持物品」")));
        }
        if (page > 0) {
            inv.setItem(45, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "上一页",
                    lines(ChatColor.GRAY + "第 " + page + " / " + (maxPage + 1) + " 页")));
        }
        inv.setItem(46, button(mat("EMERALD", "DIAMOND"), ChatColor.YELLOW + "返回交易中心",
                lines(ChatColor.GRAY + "返回交易中心")));
        inv.setItem(49, button(mat("PAPER", "BOOK"), ChatColor.WHITE + "第 " + (page + 1) + " / " + (maxPage + 1) + " 页",
                lines(ChatColor.GRAY + "共上架 " + mine.size() + " 件物品")));
        inv.setItem(51, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回拍卖行",
                lines(ChatColor.GRAY + "返回拍卖行全部商品")));
        if (page < maxPage) {
            inv.setItem(53, button(mat("ARROW", "STICK"), ChatColor.YELLOW + "下一页",
                    lines(ChatColor.GRAY + "第 " + (page + 2) + " / " + (maxPage + 1) + " 页")));
        }
        return inv;
    }

    private void openMyAuction(Player p, int page) {
        p.openInventory(createMyAuction(page, p));
    }

    private void giveItem(Player p, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return;
        }
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(item.clone());
        for (ItemStack it : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), it);
        }
    }

    private void startSellGui(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            p.sendMessage(PREFIX + ChatColor.RED + "请先把要上架的物品拿在主手，或把背包物品拖到「拖动上架」格子。");
            return;
        }
        ItemStack toSell = hand.clone();
        toSell.setAmount(1);
        if (hand.getAmount() <= 1) {
            p.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(hand);
        }
        beginSellGui(p, toSell);
    }

    private void beginSellGui(Player p, ItemStack item) {
        if (p == null || item == null || item.getType() == Material.AIR) {
            return;
        }
        ItemStack toSell = item.clone();
        toSell.setAmount(1);
        PriceHolder holder = new PriceHolder();
        holder.item = toSell;
        holder.owner = p.getUniqueId();
        holder.price = 500.0;
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_GREEN + "拍卖行寄售定价");
        holder.setInventory(inv);
        pricing.put(p.getUniqueId(), holder);
        renderPriceGui(holder, inv);
        p.openInventory(inv);
    }

    private void renderPriceGui(PriceHolder holder, Inventory inv) {
        Material glass = mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane(glass, " "));
        }
        ItemStack preview = holder.item.clone();
        ItemMeta pm = preview.getItemMeta();
        if (pm != null) {
            List<String> lore = new ArrayList<String>();
            if (pm.hasLore() && pm.getLore() != null) {
                lore.addAll(pm.getLore());
            }
            lore.add("");
            lore.add(ChatColor.GRAY + "寄售数量：1 个");
            lore.add(ChatColor.GRAY + "当前定价：" + ChatColor.GOLD + money(holder.price));
            pm.setLore(lore);
            preview.setItemMeta(pm);
        }
        inv.setItem(4, preview);
        // 第一排：微调价格
        inv.setItem(9, button(mat("RED_STAINED_GLASS_PANE", "REDSTONE_BLOCK"), ChatColor.RED + "-1000", null));
        inv.setItem(10, button(mat("RED_STAINED_GLASS_PANE", "REDSTONE_BLOCK"), ChatColor.RED + "-100", null));
        inv.setItem(11, button(mat("RED_STAINED_GLASS_PANE", "REDSTONE_BLOCK"), ChatColor.RED + "-10", null));
        inv.setItem(12, button(mat("RED_STAINED_GLASS_PANE", "REDSTONE_BLOCK"), ChatColor.RED + "-1", null));
        inv.setItem(13, button(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "寄售价格：" + money(holder.price),
                lines(ChatColor.GRAY + "点击下方快捷定价或两侧按钮调价",
                        ChatColor.GRAY + "价格范围 1 ~ 1,000,000",
                        ChatColor.YELLOW + "确认后点击下方「确认上架」")));
        inv.setItem(14, button(mat("LIME_STAINED_GLASS_PANE", "EMERALD_BLOCK"), ChatColor.GREEN + "+1", null));
        inv.setItem(15, button(mat("LIME_STAINED_GLASS_PANE", "EMERALD_BLOCK"), ChatColor.GREEN + "+10", null));
        inv.setItem(16, button(mat("LIME_STAINED_GLASS_PANE", "EMERALD_BLOCK"), ChatColor.GREEN + "+100", null));
        inv.setItem(17, button(mat("LIME_STAINED_GLASS_PANE", "EMERALD_BLOCK"), ChatColor.GREEN + "+1000", null));
        // 第二排：快捷定价
        inv.setItem(18, pricePresetButton(100.0, holder.price));
        inv.setItem(19, pricePresetButton(500.0, holder.price));
        inv.setItem(20, pricePresetButton(1000.0, holder.price));
        inv.setItem(21, pricePresetButton(5000.0, holder.price));
        inv.setItem(22, pricePresetButton(10000.0, holder.price));
        inv.setItem(23, pricePresetButton(50000.0, holder.price));
        inv.setItem(24, pricePresetButton(100000.0, holder.price));
        inv.setItem(25, pricePresetButton(500000.0, holder.price));
        inv.setItem(26, pricePresetButton(1000000.0, holder.price));
        // 第三排：大额调整与其他操作
        inv.setItem(28, button(mat("RED_STAINED_GLASS_PANE", "REDSTONE_BLOCK"), ChatColor.RED + "-10000",
                lines(ChatColor.GRAY + "一次减少 10000")));
        inv.setItem(30, button(mat("PAPER", "BOOK"), ChatColor.YELLOW + "重置为 500",
                lines(ChatColor.GRAY + "把价格重置为默认 500")));
        inv.setItem(32, button(mat("LIME_STAINED_GLASS_PANE", "EMERALD_BLOCK"), ChatColor.GREEN + "+10000",
                lines(ChatColor.GRAY + "一次增加 10000")));
        inv.setItem(34, button(mat("CHEST", "BOOK"), ChatColor.YELLOW + "返回交易中心",
                lines(ChatColor.GRAY + "取消寄售并返回交易中心")));
        inv.setItem(38, button(mat("BARRIER", "LAVA_BUCKET"), ChatColor.RED + "取消寄售",
                lines(ChatColor.GRAY + "取消并把物品退回背包")));
        inv.setItem(42, button(mat("EMERALD_BLOCK", "EMERALD"), ChatColor.GREEN + "" + ChatColor.BOLD + "确认上架",
                lines(ChatColor.GOLD + "寄售价格：" + money(holder.price),
                        ChatColor.GRAY + "上架后其他玩家可在拍卖行购买")));
    }

    private ItemStack pricePresetButton(double preset, double current) {
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + "点击直接把价格设为该金额");
        if (Math.abs(preset - current) < 0.001) {
            lore.add(ChatColor.GREEN + "当前价格");
        }
        Material material = mat("GOLD_NUGGET", "GOLD_INGOT");
        if (preset >= 100000.0) {
            material = mat("DIAMOND", "EMERALD");
        } else if (preset >= 10000.0) {
            material = mat("EMERALD", "DIAMOND");
        } else if (preset >= 1000.0) {
            material = mat("GOLD_INGOT", "GOLD_NUGGET");
        }
        return button(material, ChatColor.YELLOW + "快捷定价：" + money(preset), lore);
    }

    private void adjustPrice(PriceHolder holder, double delta) {
        double next = holder.price + delta;
        if (next < 1) {
            next = 1;
        }
        if (next > 1000000) {
            next = 1000000;
        }
        holder.price = next;
        renderPriceGui(holder, holder.getInventory());
    }

    private void confirmListing(Player p, PriceHolder holder) {
        if (holder.finished) {
            return;
        }
        holder.finished = true;
        pricing.remove(p.getUniqueId());
        AuctionListing l = new AuctionListing();
        l.id = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        l.seller = p.getUniqueId();
        l.sellerName = p.getName();
        l.item = holder.item.clone();
        l.item.setAmount(1);
        l.price = holder.price;
        listings.add(l);
        saveAuctions();
        p.closeInventory();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已上架 " + ChatColor.YELLOW + itemName(l.item)
                + ChatColor.GREEN + "，寄售价格 " + ChatColor.GOLD + money(l.price) + ChatColor.GREEN + "。");
        openAuction(p, "all", 0);
    }

    private void cancelListingPrompt(Player p, PriceHolder holder) {
        if (holder.finished) {
            return;
        }
        holder.finished = true;
        pricing.remove(p.getUniqueId());
        giveItem(p, holder.item);
        p.closeInventory();
        p.sendMessage(PREFIX + ChatColor.YELLOW + "已取消寄售，物品已退回背包。");
    }

    private String itemName(ItemStack item) {
        if (item == null) {
            return "物品";
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return ChatColor.stripColor(meta.getDisplayName());
        }
        return item.getType().name();
    }

    private void buyOffer(Player p, AuctionOffer offer, String category, int page) {
        double price = offer.price;
        double bal = getBalance(p.getUniqueId());
        if (bal + 0.0001 < price) {
            p.sendMessage(PREFIX + ChatColor.RED + "余额不足！需要 " + money(price) + "，当前余额 " + money(bal) + "。");
            return;
        }
        if (offer.server) {
            if (!take(p.getUniqueId(), price)) {
                return;
            }
            saveBalances();
            giveItem(p, offer.item.clone());
            p.sendMessage(PREFIX + ChatColor.GREEN + "已购买 " + ChatColor.YELLOW + itemName(offer.item)
                    + ChatColor.GREEN + "，花费 " + ChatColor.GOLD + money(price) + ChatColor.GREEN + "。");
            p.playSound(p.getLocation(), "entity.player.levelup", 1.0f, 1.4f);
            p.closeInventory();
            openAuction(p, category, page);
            return;
        }
        AuctionListing l = offer.listing;
        if (l == null) {
            p.closeInventory();
            openAuction(p, category, page);
            return;
        }
        if (l.seller.equals(p.getUniqueId())) {
            p.sendMessage(PREFIX + ChatColor.RED + "不能购买自己寄售的物品，可在「我的上架」中下架取回。");
            return;
        }
        if (!listings.contains(l)) {
            p.sendMessage(PREFIX + ChatColor.RED + "该商品已被买走或下架。");
            p.closeInventory();
            openAuction(p, category, page);
            return;
        }
        listings.remove(l);
        take(p.getUniqueId(), price);
        add(l.seller, price);
        saveBalances();
        saveAuctions();
        giveItem(p, l.item.clone());
        p.sendMessage(PREFIX + ChatColor.GREEN + "已从 " + ChatColor.YELLOW + l.sellerName + ChatColor.GREEN
                + " 处购买 " + ChatColor.YELLOW + itemName(l.item) + ChatColor.GREEN + "，花费 "
                + ChatColor.GOLD + money(price) + ChatColor.GREEN + "。");
        p.playSound(p.getLocation(), "entity.player.levelup", 1.0f, 1.4f);
        Player seller = Bukkit.getPlayer(l.seller);
        if (seller != null && seller.isOnline()) {
            seller.sendMessage(PREFIX + ChatColor.GREEN + "你寄售的 " + ChatColor.YELLOW + itemName(l.item)
                    + ChatColor.GREEN + " 已被 " + p.getName() + " 买走，收入 " + ChatColor.GOLD + money(price) + ChatColor.GREEN + "。");
            seller.playSound(seller.getLocation(), "entity.experience_orb.pickup", 1.0f, 1.2f);
        }
        p.closeInventory();
        openAuction(p, category, page);
    }

    private void cancelMyListing(Player p, AuctionListing l) {
        if (!listings.remove(l)) {
            return;
        }
        saveAuctions();
        giveItem(p, l.item.clone());
        p.sendMessage(PREFIX + ChatColor.YELLOW + "已下架 " + ChatColor.YELLOW + itemName(l.item)
                + ChatColor.YELLOW + "，物品已退回背包。");
    }

    // ------------------------------------------------------------------
    // 出售
    // ------------------------------------------------------------------
    private int countPlainMaterial(Player p, Material material) {
        int count = 0;
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && it.getType() == material && isPlainItem(it)) {
                count += it.getAmount();
            }
        }
        return count;
    }

    private void sellHand(Player p, int requested) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            p.sendMessage(PREFIX + ChatColor.RED + "你手里没有物品。");
            return;
        }
        double price = priceOf(hand.getType());
        if (price <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "系统商店不收购 " + shopNameOf(hand.getType()) + "。");
            return;
        }
        if (!isPlainItem(hand)) {
            p.sendMessage(PREFIX + ChatColor.RED + "附魔、改名或带描述的物品不会低价卖给系统商店，请从功能菜单进入拍卖行上架。");
            return;
        }
        int amount = requested <= 0 ? hand.getAmount() : Math.min(requested, hand.getAmount());
        double total = price * SHOP_MULTIPLIER * amount;
        if (hand.getAmount() <= amount) {
            p.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - amount);
            p.getInventory().setItemInMainHand(hand);
        }
        add(p.getUniqueId(), total);
        saveBalances();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已出售 " + amount + " 个 " + shopNameOf(hand.getType())
                + "，获得 " + ChatColor.GOLD + money(total) + ChatColor.GREEN + "。");
    }

    private void sellAll(Player p) {
        int soldCount = 0;
        double total = 0;
        for (int i = 0; i < p.getInventory().getStorageContents().length; i++) {
            ItemStack it = p.getInventory().getStorageContents()[i];
            if (it == null || it.getType() == Material.AIR || !isPlainItem(it)) {
                continue;
            }
            double price = priceOf(it.getType());
            if (price <= 0) {
                continue;
            }
            int amount = it.getAmount();
            total += price * SHOP_MULTIPLIER * amount;
            soldCount += amount;
            p.getInventory().setItem(i, null);
        }
        if (soldCount <= 0) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "背包里没有系统商店收购的普通物品。");
            return;
        }
        add(p.getUniqueId(), total);
        saveBalances();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已出售 " + soldCount + " 件物品，获得 " + ChatColor.GOLD + money(total) + ChatColor.GREEN + "。");
    }

    private void quickSellHand(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            p.sendMessage(PREFIX + ChatColor.RED + "主手没有物品，请先把要出售的物品拿在主手。");
            return;
        }
        double price = priceOf(hand.getType());
        if (price <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "系统商店不收购 " + shopNameOf(hand.getType()) + "。");
            return;
        }
        if (!isPlainItem(hand)) {
            p.sendMessage(PREFIX + ChatColor.RED + "附魔、改名或带描述的物品不能快捷出售，请从功能菜单进入拍卖行上架。");
            return;
        }
        int amount = hand.getAmount();
        double total = price * SHOP_MULTIPLIER * amount;
        p.getInventory().setItemInMainHand(null);
        add(p.getUniqueId(), total);
        saveBalances();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已出售 " + amount + " 个 " + shopNameOf(hand.getType())
                + "，获得 " + ChatColor.GOLD + money(total) + ChatColor.GREEN + "。");
    }

    // ------------------------------------------------------------------
    // 命令
    // ------------------------------------------------------------------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase();
        if (cmd.equals("money")) {
            cmdMoney(sender, args);
            return true;
        }
        if (cmd.equals("pay")) {
            cmdPay(sender, args);
            return true;
        }
        if (cmd.equals("eco")) {
            cmdEco(sender, args);
            return true;
        }
        if (cmd.equals("sell")) {
            cmdSell(sender, args);
            return true;
        }
        if (cmd.equals("shop")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "该命令只能在游戏内使用。");
                return true;
            }
            openHub((Player) sender);
            return true;
        }
        if (cmd.equals("auction")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "该命令只能在游戏内使用。");
                return true;
            }
            Player p = (Player) sender;
            if (args.length >= 1 && args[0].equalsIgnoreCase("sell")) {
                startSellGui(p);
                return true;
            }
            if (args.length >= 1 && args[0].equalsIgnoreCase("my")) {
                openMyAuction(p, 0);
                return true;
            }
            openAuction(p, "all", 0);
            return true;
        }
        return false;
    }

    private void cmdMoney(CommandSender sender, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "控制台请使用 /money <玩家>。");
                return;
            }
            Player p = (Player) sender;
            sender.sendMessage(PREFIX + ChatColor.GREEN + "你的余额：" + ChatColor.GOLD + money(getBalance(p.getUniqueId())));
            return;
        }
        if (!sender.hasPermission("pythonmc.economy.admin") && !(sender instanceof org.bukkit.command.ConsoleCommandSender)) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限查看其他玩家的余额。");
            return;
        }
        UUID target = findPlayerId(args[0]);
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "找不到玩家：" + args[0]);
            return;
        }
        sender.sendMessage(PREFIX + ChatColor.GREEN + args[0] + " 的余额：" + ChatColor.GOLD + money(getBalance(target)));
    }

    private UUID findPlayerId(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        for (Map.Entry<UUID, Double> e : balances.entrySet()) {
            // 离线玩家余额表不保存名字，这里仅能查在线玩家
        }
        return null;
    }

    private void cmdPay(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "只有玩家可以转账。");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/pay <玩家> <金额>");
            return;
        }
        Player p = (Player) sender;
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "玩家不在线：" + args[0]);
            return;
        }
        if (target.getUniqueId().equals(p.getUniqueId())) {
            sender.sendMessage(PREFIX + ChatColor.RED + "不能给自己转账。");
            return;
        }
        double amount = parseAmount(args[1]);
        if (amount <= 0) {
            sender.sendMessage(PREFIX + ChatColor.RED + "金额必须是大于 0 的数字。");
            return;
        }
        if (!take(p.getUniqueId(), amount)) {
            sender.sendMessage(PREFIX + ChatColor.RED + "余额不足，当前余额 " + money(getBalance(p.getUniqueId())) + "。");
            return;
        }
        add(target.getUniqueId(), amount);
        saveBalances();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已转账给 " + target.getName() + " " + ChatColor.GOLD + money(amount) + ChatColor.GREEN + "。");
        target.sendMessage(PREFIX + ChatColor.GREEN + "收到 " + p.getName() + " 的转账 " + ChatColor.GOLD + money(amount) + ChatColor.GREEN + "。");
    }

    private void cmdEco(CommandSender sender, String[] args) {
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender) && !sender.hasPermission("pythonmc.economy.admin")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用该命令。");
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/eco <give|take|set> <玩家> <金额>");
            return;
        }
        String action = args[0].toLowerCase();
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "玩家不在线：" + args[1]);
            return;
        }
        double amount = parseAmount(args[2]);
        if (amount < 0) {
            sender.sendMessage(PREFIX + ChatColor.RED + "金额必须是不小于 0 的数字。");
            return;
        }
        if (action.equals("give")) {
            add(target.getUniqueId(), amount);
        } else if (action.equals("take")) {
            setBalance(target.getUniqueId(), Math.max(0, getBalance(target.getUniqueId()) - amount));
        } else if (action.equals("set")) {
            setBalance(target.getUniqueId(), amount);
        } else {
            sender.sendMessage(PREFIX + ChatColor.RED + "未知操作：" + action);
            return;
        }
        saveBalances();
        sender.sendMessage(PREFIX + ChatColor.GREEN + "已将 " + target.getName() + " 的余额调整为 " + money(getBalance(target.getUniqueId())) + "。");
        if (!(sender instanceof Player) || !((Player) sender).getUniqueId().equals(target.getUniqueId())) {
            target.sendMessage(PREFIX + ChatColor.GREEN + "管理员已将你的余额调整为 " + ChatColor.GOLD + money(getBalance(target.getUniqueId())) + ChatColor.GREEN + "。");
        }
    }

    private void cmdSell(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "该命令只能在游戏内使用。");
            return;
        }
        Player p = (Player) sender;
        if (args.length == 0) {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/sell hand [数量] | /sell all");
            return;
        }
        if (args[0].equalsIgnoreCase("hand")) {
            int amount = 0;
            if (args.length >= 2) {
                try {
                    amount = Integer.parseInt(args[1]);
                } catch (Exception ex) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "数量必须是数字。");
                    return;
                }
            }
            sellHand(p, amount);
            return;
        }
        if (args[0].equalsIgnoreCase("all")) {
            sellAll(p);
            return;
        }
        sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/sell hand [数量] | /sell all");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (command.getName().equalsIgnoreCase("auction")) {
            if (args.length == 1) {
                out.add("sell");
                out.add("my");
            }
        } else if (command.getName().equalsIgnoreCase("sell")) {
            if (args.length == 1) {
                out.add("hand");
                out.add("all");
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 界面事件
    // ------------------------------------------------------------------
    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || top.getHolder() == null) {
            return;
        }
        Object holder = top.getHolder();
        if (!(holder instanceof HubHolder) && !(holder instanceof ShopHolder)
                && !(holder instanceof AuctionHolder) && !(holder instanceof MyAuctionHolder)
                && !(holder instanceof PriceHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        boolean clickedTop = raw >= 0 && raw < top.getSize();
        boolean right = e.isRightClick();
        boolean shift = e.isShiftClick();
        if (holder instanceof HubHolder) {
            if (!clickedTop) {
                return;
            }
            if (raw == 19) {
                openShop(p, "all", 0);
            } else if (raw == 21) {
                openAuction(p, "all", 0);
            } else if (raw == 23) {
                openMyAuction(p, 0);
            } else if (raw == 25) {
                quickSellHand(p);
                openHub(p);
            } else if (raw == 29) {
                openAuction(p, "book", 0);
            } else if (raw == 31) {
                openAuction(p, "enchanted", 0);
            } else if (raw == 33) {
                openAuction(p, "special", 0);
            } else if (raw == 35) {
                startSellGui(p);
            } else if (raw == 45) {
                p.closeInventory();
                openMainMenu(p);
            } else if (raw == 49) {
                p.closeInventory();
            }
            return;
        }
        if (holder instanceof ShopHolder) {
            if (!clickedTop) {
                return;
            }
            ShopHolder h = (ShopHolder) holder;
            if (raw == 0) {
                openShop(p, "all", 0);
                return;
            } else if (raw == 1) {
                openShop(p, "food", 0);
                return;
            } else if (raw == 2) {
                openShop(p, "ore", 0);
                return;
            } else if (raw == 3) {
                openShop(p, "material", 0);
                return;
            } else if (raw == 4) {
                openShop(p, "misc", 0);
                return;
            } else if (raw == 51) {
                openHub(p);
                return;
            } else if (raw == 45) {
                openShop(p, h.category, h.page - 1);
                return;
            } else if (raw == 53) {
                openShop(p, h.category, h.page + 1);
                return;
            }
            ShopEntry entry = h.slots.get(Integer.valueOf(raw));
            if (entry == null) {
                return;
            }
            int amount = shift ? 16 : 1;
            if (right) {
                sellToShop(p, entry, amount);
            } else {
                buyFromShop(p, entry, amount);
            }
            openShop(p, h.category, h.page);
            return;
        }
        if (holder instanceof AuctionHolder) {
            if (!clickedTop) {
                return;
            }
            AuctionHolder h = (AuctionHolder) holder;
            if (raw == 0) {
                openAuction(p, "all", 0);
            } else if (raw == 1) {
                openAuction(p, "book", 0);
            } else if (raw == 2) {
                openAuction(p, "enchanted", 0);
            } else if (raw == 3) {
                openAuction(p, "special", 0);
            } else if (raw == 7) {
                startSellGui(p);
            } else if (raw == 8) {
                p.closeInventory();
                openMainMenu(p);
            } else if (raw == 45) {
                openAuction(p, h.category, h.page - 1);
            } else if (raw == 53) {
                openAuction(p, h.category, h.page + 1);
            } else if (raw == 46) {
                openHub(p);
            } else if (raw == 47) {
                openMyAuction(p, 0);
            } else if (raw == 51) {
                startSellGui(p);
            } else if (raw >= 9 && raw <= 44) {
                int idx = raw - 9;
                if (idx < h.offers.size()) {
                    buyOffer(p, h.offers.get(idx), h.category, h.page);
                }
            }
            return;
        }
        if (holder instanceof MyAuctionHolder) {
            if (!clickedTop) {
                return;
            }
            MyAuctionHolder h = (MyAuctionHolder) holder;
            if (raw == 45) {
                openMyAuction(p, h.page - 1);
            } else if (raw == 53) {
                openMyAuction(p, h.page + 1);
            } else if (raw == 46) {
                openHub(p);
            } else if (raw == 51) {
                openAuction(p, "all", 0);
            } else if (raw >= 0 && raw <= 44) {
                int idx = raw;
                if (idx < h.items.size()) {
                    cancelMyListing(p, h.items.get(idx));
                    openMyAuction(p, h.page);
                }
            }
            return;
        }
        if (holder instanceof PriceHolder) {
            PriceHolder h = (PriceHolder) holder;
            if (!clickedTop) {
                return;
            }
            if (raw == 9) {
                adjustPrice(h, -1000);
            } else if (raw == 10) {
                adjustPrice(h, -100);
            } else if (raw == 11) {
                adjustPrice(h, -10);
            } else if (raw == 12) {
                adjustPrice(h, -1);
            } else if (raw == 14) {
                adjustPrice(h, 1);
            } else if (raw == 15) {
                adjustPrice(h, 10);
            } else if (raw == 16) {
                adjustPrice(h, 100);
            } else if (raw == 17) {
                adjustPrice(h, 1000);
            } else if (raw >= 18 && raw <= 26) {
                double[] presets = new double[] {100.0, 500.0, 1000.0, 5000.0, 10000.0,
                        50000.0, 100000.0, 500000.0, 1000000.0};
                int idx = raw - 18;
                if (idx >= 0 && idx < presets.length) {
                    h.price = presets[idx];
                    renderPriceGui(h, h.getInventory());
                }
            } else if (raw == 28) {
                adjustPrice(h, -10000);
            } else if (raw == 30) {
                h.price = 500.0;
                renderPriceGui(h, h.getInventory());
            } else if (raw == 32) {
                adjustPrice(h, 10000);
            } else if (raw == 34) {
                cancelListingPrompt(p, h);
                openHub(p);
            } else if (raw == 38) {
                cancelListingPrompt(p, h);
            } else if (raw == 42) {
                confirmListing(p, h);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || top.getHolder() == null) {
            return;
        }
        Object holder = top.getHolder();
        if (!(holder instanceof HubHolder) && !(holder instanceof ShopHolder)
                && !(holder instanceof AuctionHolder) && !(holder instanceof MyAuctionHolder)
                && !(holder instanceof PriceHolder)) {
            return;
        }
        boolean touchesTop = false;
        for (Integer rawSlot : e.getRawSlots()) {
            if (rawSlot != null && rawSlot.intValue() >= 0 && rawSlot.intValue() < top.getSize()) {
                touchesTop = true;
                break;
            }
        }
        if (!touchesTop) {
            return;
        }
        e.setCancelled(true);
        if (!(holder instanceof AuctionHolder) || !(e.getWhoClicked() instanceof Player)) {
            return;
        }
        boolean dropSlot = e.getRawSlots().contains(Integer.valueOf(7)) || e.getRawSlots().contains(Integer.valueOf(51));
        if (!dropSlot) {
            return;
        }
        final Player p = (Player) e.getWhoClicked();
        ItemStack oldCursor = e.getOldCursor();
        ItemStack dragged = oldCursor;
        if (dragged == null || dragged.getType() == Material.AIR) {
            dragged = e.getCursor();
        }
        if (dragged == null || dragged.getType() == Material.AIR) {
            return;
        }
        final ItemStack one;
        final ItemStack remainder;
        if (oldCursor != null && oldCursor.getType() != Material.AIR) {
            one = oldCursor.clone();
            one.setAmount(1);
            if (oldCursor.getAmount() > 1) {
                remainder = oldCursor.clone();
                remainder.setAmount(oldCursor.getAmount() - 1);
            } else {
                remainder = null;
            }
        } else {
            one = takeOneFromInventory(p, dragged);
            remainder = null;
            if (one == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "背包里找不到要上架的物品。");
                return;
            }
        }
        Bukkit.getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                try {
                    p.setItemOnCursor(null);
                } catch (Throwable ignored) {
                }
                if (remainder != null) {
                    giveItem(p, remainder);
                }
                beginSellGui(p, one);
            }
        });
    }

    private ItemStack takeOneFromInventory(Player p, ItemStack template) {
        if (p == null || template == null || template.getType() == Material.AIR) {
            return null;
        }
        ItemStack proto = template.clone();
        proto.setAmount(1);
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() == Material.AIR) {
                continue;
            }
            if (!it.isSimilar(proto)) {
                continue;
            }
            ItemStack one = it.clone();
            one.setAmount(1);
            if (it.getAmount() <= 1) {
                inv.setItem(i, null);
            } else {
                it.setAmount(it.getAmount() - 1);
                inv.setItem(i, it);
            }
            return one;
        }
        return null;
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof PriceHolder)) {
            return;
        }
        PriceHolder h = (PriceHolder) e.getInventory().getHolder();
        if (h.finished) {
            return;
        }
        h.finished = true;
        if (h.owner != null) {
            pricing.remove(h.owner);
        }
        if (e.getPlayer() instanceof Player) {
            Player p = (Player) e.getPlayer();
            giveItem(p, h.item);
            p.sendMessage(PREFIX + ChatColor.YELLOW + "已关闭定价界面，物品已退回背包。");
        }
    }

    private void buyFromShop(Player p, ShopEntry entry, int amount) {
        double total = entry.price * amount;
        if (!take(p.getUniqueId(), total)) {
            p.sendMessage(PREFIX + ChatColor.RED + "余额不足！购买 " + amount + " 个 " + entry.name
                    + " 需要 " + money(total) + "。");
            return;
        }
        saveBalances();
        giveItem(p, new ItemStack(entry.material, amount));
        p.sendMessage(PREFIX + ChatColor.GREEN + "已购买 " + amount + " 个 " + entry.name + "，花费 "
                + ChatColor.GOLD + money(total) + ChatColor.GREEN + "。");
    }

    private void sellToShop(Player p, ShopEntry entry, int amount) {
        int have = countPlainMaterial(p, entry.material);
        if (have <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "背包里没有可出售的普通 " + entry.name + "。");
            return;
        }
        int sellCount = Math.min(have, amount);
        p.getInventory().removeItem(new ItemStack(entry.material, sellCount));
        double total = entry.price * SHOP_MULTIPLIER * sellCount;
        add(p.getUniqueId(), total);
        saveBalances();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已出售 " + sellCount + " 个 " + entry.name + "，获得 "
                + ChatColor.GOLD + money(total) + ChatColor.GREEN + "。");
    }
}
