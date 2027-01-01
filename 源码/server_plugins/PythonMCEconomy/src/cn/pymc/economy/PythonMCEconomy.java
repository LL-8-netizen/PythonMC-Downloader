package cn.pymc.economy;

import java.io.File;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * PythonMC 交易系统：金币余额、玩家转账、交易商店、出售物品。
 */
public class PythonMCEconomy extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[交易] " + ChatColor.RESET;

    private final Map<UUID, Double> balances = new HashMap<UUID, Double>();
    private final Map<Integer, ShopEntry> shopSlots = new LinkedHashMap<Integer, ShopEntry>();
    private final DecimalFormat fmt = new DecimalFormat("0.##");
    private File dataFile;

    private static class ShopEntry {
        final Material material;
        final double price;
        final String name;

        ShopEntry(Material material, double price, String name) {
            this.material = material;
            this.price = price;
            this.name = name;
        }
    }

    private static class ShopHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "balances.yml");
        loadBalances();
        buildShop();
        bind("money");
        bind("pay");
        bind("shop");
        bind("sell");
        bind("eco");
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("交易系统已加载：/money /pay /shop /sell /eco");
    }

    private void bind(String name) {
        if (getCommand(name) != null) {
            getCommand(name).setExecutor(this);
            getCommand(name).setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        saveBalances();
    }

    private double startBalance() {
        return getConfig().getDouble("start-balance", 500.0);
    }

    private String currency() {
        return getConfig().getString("currency", "金币");
    }

    private String money(double value) {
        return fmt.format(value) + " " + currency();
    }

    private void loadBalances() {
        balances.clear();
        if (dataFile == null || !dataFile.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = yaml.getConfigurationSection("balances");
        if (sec == null) {
            return;
        }
        for (String key : sec.getKeys(false)) {
            try {
                balances.put(UUID.fromString(key), sec.getDouble(key, startBalance()));
            } catch (Exception ignored) {
            }
        }
    }

    private void saveBalances() {
        if (dataFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<UUID, Double> e : balances.entrySet()) {
                yaml.set("balances." + e.getKey().toString(), e.getValue());
            }
            yaml.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存金币数据失败：" + ex.getMessage());
        }
    }

    private double getBalance(UUID id) {
        Double v = balances.get(id);
        if (v == null) {
            v = startBalance();
            balances.put(id, v);
        }
        return v;
    }

    private void setBalance(UUID id, double value) {
        balances.put(id, Math.max(0.0, value));
    }

    private void buildShop() {
        shopSlots.clear();
        String[] rows = new String[] {
                "WHEAT:8:小麦", "BREAD:16:面包", "APPLE:12:苹果", "COOKED_BEEF:20:牛排",
                "IRON_INGOT:35:铁锭", "GOLD_INGOT:45:金锭", "EMERALD:120:绿宝石",
                "DIAMOND:180:钻石", "GOLDEN_APPLE:150:金苹果", "ENDER_PEARL:80:末影珍珠"
        };
        int[] slots = new int[] {10, 11, 12, 13, 14, 15, 16, 21, 22, 23};
        for (int i = 0; i < rows.length && i < slots.length; i++) {
            String[] parts = rows[i].split(":");
            Material m = Material.matchMaterial(parts[0]);
            if (m == null) {
                continue;
            }
            double price;
            try {
                price = Double.parseDouble(parts[1]);
            } catch (Exception e) {
                continue;
            }
            shopSlots.put(slots[i], new ShopEntry(m, price, parts[2]));
        }
    }

    private ItemStack makeShopItem(ShopEntry entry) {
        ItemStack item = new ItemStack(entry.material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + entry.name);
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "价格：" + ChatColor.GOLD + money(entry.price));
            lore.add(ChatColor.GREEN + "左键购买 1 个（Shift 买 16 个）");
            lore.add(ChatColor.AQUA + "右键出售 1 个");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private Inventory createShop() {
        ShopHolder holder = new ShopHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, ChatColor.DARK_GREEN + "交易商店");
        holder.setInventory(inv);
        Material pane = Material.matchMaterial("GRAY_STAINED_GLASS_PANE");
        if (pane == null) {
            pane = Material.matchMaterial("STAINED_GLASS_PANE");
        }
        if (pane != null) {
            ItemStack filler = new ItemStack(pane, 1);
            ItemMeta fm = filler.getItemMeta();
            if (fm != null) {
                fm.setDisplayName(" ");
                filler.setItemMeta(fm);
            }
            for (int i = 0; i < inv.getSize(); i++) {
                inv.setItem(i, filler);
            }
        }
        for (Map.Entry<Integer, ShopEntry> e : shopSlots.entrySet()) {
            inv.setItem(e.getKey(), makeShopItem(e.getValue()));
        }
        return inv;
    }

    private int countMaterial(Player p, Material material) {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack it = p.getInventory().getItem(i);
            if (it != null && it.getType() == material) {
                count += it.getAmount();
            }
        }
        return count;
    }

    private void buy(Player p, ShopEntry entry, int qty) {
        double cost = entry.price * qty;
        double bal = getBalance(p.getUniqueId());
        if (bal + 0.0001 < cost) {
            p.sendMessage(PREFIX + ChatColor.RED + "余额不足，需要 " + money(cost) + "，当前 " + money(bal) + "。");
            return;
        }
        ItemStack give = new ItemStack(entry.material, qty);
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(give);
        if (!left.isEmpty()) {
            for (ItemStack it : left.values()) {
                p.getInventory().removeItem(it);
            }
            p.sendMessage(PREFIX + ChatColor.RED + "背包空间不足，无法购买。");
            return;
        }
        setBalance(p.getUniqueId(), bal - cost);
        p.sendMessage(PREFIX + ChatColor.GREEN + "购买 " + entry.name + " x" + qty + "，花费 " + money(cost) + "，余额 " + money(bal - cost) + "。");
    }

    private void sellFromInventory(Player p, ShopEntry entry, int qty) {
        int have = countMaterial(p, entry.material);
        int n = Math.min(qty, have);
        if (n <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "背包里没有 " + entry.name + "。");
            return;
        }
        p.getInventory().removeItem(new ItemStack(entry.material, n));
        double gain = entry.price * n;
        double bal = getBalance(p.getUniqueId()) + gain;
        setBalance(p.getUniqueId(), bal);
        p.sendMessage(PREFIX + ChatColor.GREEN + "出售 " + entry.name + " x" + n + "，获得 " + money(gain) + "，余额 " + money(bal) + "。");
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof ShopHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) {
            return;
        }
        ShopEntry entry = shopSlots.get(raw);
        if (entry == null) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (e.isRightClick()) {
            sellFromInventory(p, entry, 1);
        } else {
            buy(p, entry, e.isShiftClick() ? 16 : 1);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (!balances.containsKey(id)) {
            double start = startBalance();
            balances.put(id, start);
            saveBalances();
            e.getPlayer().sendMessage(PREFIX + ChatColor.GREEN + "欢迎！已发放初始资金 " + money(start) + "。");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase();
        if (name.equals("money")) {
            return cmdMoney(sender, args);
        }
        if (name.equals("pay")) {
            return cmdPay(sender, args);
        }
        if (name.equals("shop")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以打开交易商店。");
                return true;
            }
            ((Player) sender).openInventory(createShop());
            return true;
        }
        if (name.equals("sell")) {
            return cmdSell(sender, args);
        }
        if (name.equals("eco")) {
            return cmdEco(sender, args);
        }
        return false;
    }

    private boolean cmdMoney(CommandSender sender, String[] args) {
        if (args.length >= 1) {
            OfflineLookup lookup = findPlayer(args[0]);
            if (lookup == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "找不到玩家：" + args[0]);
                return true;
            }
            sender.sendMessage(PREFIX + ChatColor.YELLOW + lookup.name + " 的余额：" + money(getBalance(lookup.uuid)));
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "用法：/money <玩家>");
            return true;
        }
        Player p = (Player) sender;
        p.sendMessage(PREFIX + ChatColor.YELLOW + "你的余额：" + money(getBalance(p.getUniqueId())));
        return true;
    }

    private boolean cmdPay(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "只有玩家可以使用 /pay。");
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(PREFIX + "用法：/pay <玩家> <金额>");
            return true;
        }
        Player p = (Player) sender;
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "玩家 " + args[0] + " 不在线。");
            return true;
        }
        if (target.getUniqueId().equals(p.getUniqueId())) {
            p.sendMessage(PREFIX + ChatColor.RED + "不能给自己转账。");
            return true;
        }
        double amount = parseAmount(args[1]);
        if (amount <= 0) {
            p.sendMessage(PREFIX + ChatColor.RED + "金额必须是大于 0 的数字。");
            return true;
        }
        double bal = getBalance(p.getUniqueId());
        if (bal + 0.0001 < amount) {
            p.sendMessage(PREFIX + ChatColor.RED + "余额不足，当前 " + money(bal) + "。");
            return true;
        }
        setBalance(p.getUniqueId(), bal - amount);
        double tbal = getBalance(target.getUniqueId()) + amount;
        setBalance(target.getUniqueId(), tbal);
        p.sendMessage(PREFIX + ChatColor.GREEN + "已转账给 " + target.getName() + "：" + money(amount) + "，余额 " + money(bal - amount) + "。");
        target.sendMessage(PREFIX + ChatColor.GREEN + "收到来自 " + p.getName() + " 的转账：" + money(amount) + "，余额 " + money(tbal) + "。");
        return true;
    }

    private boolean cmdSell(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "只有玩家可以出售物品。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length == 0) {
            p.sendMessage(PREFIX + "用法：/sell hand [数量] 或 /sell all");
            return true;
        }
        if (args[0].equalsIgnoreCase("all")) {
            double total = 0.0;
            int sold = 0;
            for (int i = 0; i < 36; i++) {
                ItemStack it = p.getInventory().getItem(i);
                if (it == null) {
                    continue;
                }
                double price = priceOf(it.getType());
                if (price <= 0) {
                    continue;
                }
                total += price * it.getAmount();
                sold += it.getAmount();
                p.getInventory().setItem(i, null);
            }
            if (sold <= 0) {
                p.sendMessage(PREFIX + ChatColor.YELLOW + "背包里没有商店收购的物品。");
                return true;
            }
            double bal = getBalance(p.getUniqueId()) + total;
            setBalance(p.getUniqueId(), bal);
            p.sendMessage(PREFIX + ChatColor.GREEN + "已出售 " + sold + " 件物品，获得 " + money(total) + "，余额 " + money(bal) + "。");
            return true;
        }
        if (args[0].equalsIgnoreCase("hand")) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand == null || hand.getType() == Material.AIR) {
                p.sendMessage(PREFIX + ChatColor.RED + "你手里没有物品。");
                return true;
            }
            double price = priceOf(hand.getType());
            if (price <= 0) {
                p.sendMessage(PREFIX + ChatColor.RED + "商店不收购 " + hand.getType().name() + "。");
                return true;
            }
            int amount = hand.getAmount();
            if (args.length >= 2) {
                amount = parseInt(args[1], -1);
                if (amount <= 0) {
                    p.sendMessage(PREFIX + ChatColor.RED + "数量无效。");
                    return true;
                }
                amount = Math.min(amount, hand.getAmount());
            }
            double gain = price * amount;
            if (amount >= hand.getAmount()) {
                p.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(hand.getAmount() - amount);
                p.getInventory().setItemInMainHand(hand);
            }
            double bal = getBalance(p.getUniqueId()) + gain;
            setBalance(p.getUniqueId(), bal);
            p.sendMessage(PREFIX + ChatColor.GREEN + "出售 " + amount + " 个物品，获得 " + money(gain) + "，余额 " + money(bal) + "。");
            return true;
        }
        p.sendMessage(PREFIX + "用法：/sell hand [数量] 或 /sell all");
        return true;
    }

    private boolean cmdEco(CommandSender sender, String[] args) {
        if (!sender.hasPermission("pythonmc.economy.admin")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用该命令。");
            return true;
        }
        if (args.length < 3) {
            sender.sendMessage(PREFIX + "用法：/eco <give|take|set> <玩家> <金额>");
            return true;
        }
        String op = args[0].toLowerCase();
        if (!op.equals("give") && !op.equals("take") && !op.equals("set")) {
            sender.sendMessage(PREFIX + "用法：/eco <give|take|set> <玩家> <金额>");
            return true;
        }
        OfflineLookup target = findPlayer(args[1]);
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "找不到玩家：" + args[1]);
            return true;
        }
        double amount = parseAmount(args[2]);
        if (amount < 0) {
            sender.sendMessage(PREFIX + ChatColor.RED + "金额无效。");
            return true;
        }
        double current = getBalance(target.uuid);
        double next;
        if (op.equals("give")) {
            next = current + amount;
        } else if (op.equals("take")) {
            next = Math.max(0.0, current - amount);
        } else {
            next = amount;
        }
        setBalance(target.uuid, next);
        saveBalances();
        sender.sendMessage(PREFIX + ChatColor.GREEN + "已将 " + target.name + " 的余额设置为 " + money(next) + "。");
        Player online = Bukkit.getPlayer(target.uuid);
        if (online != null && !online.equals(sender)) {
            online.sendMessage(PREFIX + ChatColor.YELLOW + "管理员调整了你的余额，当前：" + money(next));
        }
        return true;
    }

    private double priceOf(Material material) {
        for (ShopEntry e : shopSlots.values()) {
            if (e.material == material) {
                return e.price;
            }
        }
        return 0.0;
    }

    private static double parseAmount(String raw) {
        try {
            double v = Double.parseDouble(raw);
            return v >= 0 ? v : -1.0;
        } catch (Exception e) {
            return -1.0;
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static class OfflineLookup {
        final UUID uuid;
        final String name;

        OfflineLookup(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }
    }

    private OfflineLookup findPlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return new OfflineLookup(online.getUniqueId(), online.getName());
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().equalsIgnoreCase(name)) {
                return new OfflineLookup(p.getUniqueId(), p.getName());
            }
        }
        org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayer(name);
        if (off == null || (off.getName() == null && !off.hasPlayedBefore())) {
            return null;
        }
        String n = off.getName() == null ? name : off.getName();
        return new OfflineLookup(off.getUniqueId(), n);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase();
        List<String> out = new ArrayList<String>();
        if (name.equals("pay") && args.length == 1) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[0].toLowerCase())) {
                    out.add(p.getName());
                }
            }
        } else if (name.equals("money") && args.length == 1) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[0].toLowerCase())) {
                    out.add(p.getName());
                }
            }
        } else if (name.equals("eco") && args.length == 1) {
            out.add("give");
            out.add("take");
            out.add("set");
        } else if (name.equals("eco") && args.length == 2) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                    out.add(p.getName());
                }
            }
        } else if (name.equals("sell") && args.length == 1) {
            out.add("hand");
            out.add("all");
        }
        Collections.sort(out);
        return out;
    }
}
