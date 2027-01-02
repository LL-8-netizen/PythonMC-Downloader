package cn.pymc.bank;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

public class PythonMCBank extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[银行] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_AQUA + "✦ " + ChatColor.GOLD + "PythonMC 银行" + ChatColor.DARK_AQUA + " ✦";
    private static final double[] RATES = new double[] {0.012D, 0.016D, 0.022D, 0.030D};
    private static final String[] TIER_NAMES = new String[] {"普通账户", "白银账户", "黄金账户", "钻石账户"};
    private static final double[] TIER_NEED = new double[] {0D, 10000D, 50000D, 200000D};
    private static final String[] TIER_ICONS = new String[] {"CHEST", "IRON_INGOT", "GOLD_INGOT", "DIAMOND"};

    private File dataFile;
    private YamlConfiguration data;

    private static class BankHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("bank") != null) getCommand("bank").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "bank.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        getLogger().info("银行系统已加载：/bank（存款、取款、每日利息、排行）");
    }

    @Override
    public void onDisable() {
        save();
        getServer().getScheduler().cancelTasks(this);
    }

    private void save() {
        try {
            data.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存银行数据失败: " + ex.getMessage());
        }
    }

    private double savings(UUID id) {
        return data.getDouble("bank." + id + ".savings", 0D);
    }

    private void setSavings(UUID id, double v) {
        data.set("bank." + id + ".savings", Math.max(0D, Math.round(v * 100D) / 100D));
        save();
    }

    private int tier(double savings) {
        int t = 0;
        for (int i = 0; i < TIER_NEED.length; i++) if (savings >= TIER_NEED[i]) t = i;
        return t;
    }

    private String money(double v) {
        return String.format("%,.2f", v);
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

    private double applyInterest(UUID id, boolean notify) {
        double sav = savings(id);
        String base = "bank." + id + ".";
        String last = data.getString(base + "lastInterest", "");
        String today = LocalDate.now().toString();
        if (last.isEmpty()) {
            data.set(base + "lastInterest", today);
            save();
            return 0D;
        }
        if (last.compareTo(today) >= 0) return 0D;
        if (sav < 100D) {
            data.set(base + "lastInterest", today);
            save();
            return 0D;
        }
        long days = 1;
        try {
            days = Math.max(1, ChronoUnit.DAYS.between(LocalDate.parse(last), LocalDate.parse(today)));
        } catch (Throwable ignored) {
        }
        if (days > 30) days = 30;
        double rate = RATES[tier(sav)];
        double interest = Math.round(sav * rate * days * 100D) / 100D;
        if (interest <= 0) {
            data.set(base + "lastInterest", today);
            save();
            return 0D;
        }
        setSavings(id, sav + interest);
        data.set(base + "lastInterest", today);
        data.set(base + "totalInterest", data.getDouble(base + "totalInterest", 0D) + interest);
        save();
        if (notify) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.sendMessage(PREFIX + ChatColor.GREEN + "你的银行存款产生了 " + ChatColor.GOLD + money(interest) + " 金币"
                        + ChatColor.GREEN + " 利息（" + days + " 天），已自动存入银行。");
                try {
                    p.playSound(p.getLocation(), "entity.experience_orb.pickup", 0.8f, 1.4f);
                } catch (Throwable ignored) {
                }
            }
        }
        return interest;
    }

    private Material mat(String id) {
        Material m = Material.matchMaterial(id);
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

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
        } catch (Throwable ignored) {
        }
    }

    private void open(Player p) {
        applyInterest(p.getUniqueId(), true);
        UUID id = p.getUniqueId();
        double sav = savings(id);
        double wal = wallet(id);
        int t = tier(sav);
        double nextNeed = t >= 3 ? -1D : TIER_NEED[t + 1];
        Inventory inv = Bukkit.createInventory(new BankHolder(), 54, TITLE);
        ItemStack pane = item(mat("CYAN_STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        List<String> info = new ArrayList<String>();
        info.add(ChatColor.GRAY + "银行账户：" + ChatColor.AQUA + TIER_NAMES[t] + ChatColor.GRAY + "（日利率 " + String.format("%.2f", RATES[t] * 100D) + "%）");
        info.add(ChatColor.GRAY + "银行存款：" + ChatColor.GOLD + money(sav) + " 金币");
        info.add(ChatColor.GRAY + "钱包余额：" + ChatColor.YELLOW + money(wal) + " 金币");
        info.add(ChatColor.GRAY + "累计利息：" + ChatColor.GREEN + money(data.getDouble("bank." + id + ".totalInterest", 0D)) + " 金币");
        info.add(nextNeed < 0 ? ChatColor.LIGHT_PURPLE + "已达到最高等级账户" : ChatColor.GRAY + "升级下一等级还需存款：" + ChatColor.YELLOW + money(Math.max(0D, nextNeed - sav)) + " 金币");
        info.add(ChatColor.GRAY + "每日首次上线或打开银行自动结算利息，存款满 100 金币起息。");
        inv.setItem(4, item(mat(TIER_ICONS[t]), ChatColor.GOLD + "" + ChatColor.BOLD + "PythonMC 银行 · " + TIER_NAMES[t], info.toArray(new String[0])));
        inv.setItem(19, item(mat("EMERALD"), ChatColor.GREEN + "存入 100 金币", ChatColor.GRAY + "把钱包里的 100 金币转入银行", ChatColor.YELLOW + "点击存入"));
        inv.setItem(20, item(mat("EMERALD_BLOCK"), ChatColor.GREEN + "存入 500 金币", ChatColor.GRAY + "把钱包里的 500 金币转入银行", ChatColor.YELLOW + "点击存入"));
        inv.setItem(21, item(mat("GOLD_BLOCK"), ChatColor.GREEN + "存入 1,000 金币", ChatColor.GRAY + "把钱包里的 1,000 金币转入银行", ChatColor.YELLOW + "点击存入"));
        inv.setItem(22, item(mat("NETHER_STAR"), ChatColor.LIGHT_PURPLE + "存入全部金币", ChatColor.GRAY + "把钱包里所有金币都存入银行", ChatColor.YELLOW + "点击存入"));
        inv.setItem(28, item(mat("IRON_INGOT"), ChatColor.YELLOW + "取出 100 金币", ChatColor.GRAY + "从银行取出 100 金币到钱包", ChatColor.YELLOW + "点击取出"));
        inv.setItem(29, item(mat("GOLD_INGOT"), ChatColor.YELLOW + "取出 500 金币", ChatColor.GRAY + "从银行取出 500 金币到钱包", ChatColor.YELLOW + "点击取出"));
        inv.setItem(30, item(mat("DIAMOND"), ChatColor.YELLOW + "取出 1,000 金币", ChatColor.GRAY + "从银行取出 1,000 金币到钱包", ChatColor.YELLOW + "点击取出"));
        inv.setItem(31, item(mat("CHEST"), ChatColor.YELLOW + "取出全部存款", ChatColor.GRAY + "把银行里的存款全部取回钱包", ChatColor.YELLOW + "点击取出"));
        inv.setItem(24, item(mat("GOLDEN_HELMET"), ChatColor.GOLD + "存款排行榜", ChatColor.GRAY + "查看全服银行存款前十名", ChatColor.YELLOW + "点击查看"));
        inv.setItem(33, item(mat("BOOK"), ChatColor.AQUA + "银行规则",
                ChatColor.GRAY + "普通账户日利率 1.20%，存款 1 万升级白银 1.60%，",
                ChatColor.GRAY + "存款 5 万升级黄金 2.20%，存款 20 万升级钻石 3.00%。",
                ChatColor.GRAY + "利息按天计算，离线也会累计（最多 30 天）。",
                ChatColor.GRAY + "账户等级越高，每日利息越多。"));
        inv.setItem(45, item(mat("BOOK"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭银行界面"));
        PyMCMenu.open(p, inv);
    }

    private void openTop(Player p) {
        List<Map.Entry<UUID, Double>> list = new ArrayList<Map.Entry<UUID, Double>>();
        if (data.isConfigurationSection("bank")) {
            for (String key : data.getConfigurationSection("bank").getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    list.add(new java.util.AbstractMap.SimpleEntry<UUID, Double>(id, data.getDouble("bank." + key + ".savings", 0D)));
                } catch (Throwable ignored) {
                }
            }
        }
        Collections.sort(list, new Comparator<Map.Entry<UUID, Double>>() {
            @Override
            public int compare(Map.Entry<UUID, Double> a, Map.Entry<UUID, Double> b) {
                return Double.compare(b.getValue(), a.getValue());
            }
        });
        Inventory inv = Bukkit.createInventory(new BankHolder(), 54, ChatColor.DARK_AQUA + "银行存款排行榜 · 前十");
        ItemStack pane = item(mat("CYAN_STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int[] slots = new int[] {10, 11, 12, 13, 14, 15, 16, 19, 20, 21};
        for (int i = 0; i < slots.length && i < list.size(); i++) {
            String name = Bukkit.getOfflinePlayer(list.get(i).getKey()).getName();
            if (name == null) name = list.get(i).getKey().toString().substring(0, 8);
            double sav = list.get(i).getValue();
            inv.setItem(slots[i], item(mat(i == 0 ? "GOLD_BLOCK" : i == 1 ? "IRON_BLOCK" : i == 2 ? "BRICK" : "PAPER"),
                    ChatColor.GOLD + "#" + (i + 1) + " " + ChatColor.YELLOW + name,
                    ChatColor.GRAY + "银行存款：" + ChatColor.GOLD + money(sav) + " 金币",
                    ChatColor.GRAY + "账户等级：" + ChatColor.AQUA + TIER_NAMES[tier(sav)]));
        }
        inv.setItem(45, item(mat("BOOK"), ChatColor.YELLOW + "返回银行", ChatColor.GRAY + "返回银行主界面"));
        inv.setItem(49, item(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭排行榜"));
        PyMCMenu.open(p, inv);
    }

    private void deposit(Player p, double amt) {
        if (amt <= 0) return;
        UUID id = p.getUniqueId();
        if (!walletWithdraw(id, amt)) {
            p.sendMessage(PREFIX + ChatColor.RED + "钱包金币不足，无法存入 " + money(amt) + " 金币。");
            sound(p, "entity.villager.no", 0.8f, 1f);
            return;
        }
        setSavings(id, savings(id) + amt);
        p.sendMessage(PREFIX + ChatColor.GREEN + "已存入 " + ChatColor.GOLD + money(amt) + " 金币" + ChatColor.GREEN + "，当前存款 " + ChatColor.GOLD + money(savings(id)) + " 金币。");
        sound(p, "block.note_block.pling", 0.8f, 1.3f);
        open(p);
    }

    private void withdraw(Player p, double amt) {
        if (amt <= 0) return;
        UUID id = p.getUniqueId();
        double sav = savings(id);
        if (sav + 0.0001 < amt) {
            p.sendMessage(PREFIX + ChatColor.RED + "银行存款不足，无法取出 " + money(amt) + " 金币。");
            sound(p, "entity.villager.no", 0.8f, 1f);
            return;
        }
        if (!walletDeposit(id, amt)) {
            p.sendMessage(PREFIX + ChatColor.RED + "交易系统暂时不可用，请确认 PythonMCEconomy 已启用。");
            return;
        }
        setSavings(id, sav - amt);
        p.sendMessage(PREFIX + ChatColor.GREEN + "已取出 " + ChatColor.GOLD + money(amt) + " 金币" + ChatColor.GREEN + "，剩余存款 " + ChatColor.GOLD + money(savings(id)) + " 金币。");
        sound(p, "entity.experience_orb.pickup", 0.8f, 1.2f);
        open(p);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof BankHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot == 49) {
            p.closeInventory();
        } else if (slot == 45) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "b");
        } else if (slot == 24) {
            sound(p, "ui.button.click", 0.8f, 1.2f);
            openTop(p);
        } else if (slot == 19) {
            deposit(p, 100D);
        } else if (slot == 20) {
            deposit(p, 500D);
        } else if (slot == 21) {
            deposit(p, 1000D);
        } else if (slot == 22) {
            double all = Math.floor(wallet(p.getUniqueId()) * 100D) / 100D;
            if (all <= 0) p.sendMessage(PREFIX + ChatColor.RED + "钱包里没有金币可以存入。");
            else deposit(p, all);
        } else if (slot == 28) {
            withdraw(p, 100D);
        } else if (slot == 29) {
            withdraw(p, 500D);
        } else if (slot == 30) {
            withdraw(p, 1000D);
        } else if (slot == 31) {
            double all = savings(p.getUniqueId());
            if (all <= 0) p.sendMessage(PREFIX + ChatColor.RED + "银行里没有存款可以取出。");
            else withdraw(p, all);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (p.isOnline()) applyInterest(p.getUniqueId(), true);
            }
        }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        save();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用银行系统。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length >= 2) {
            double amt;
            try {
                amt = Double.parseDouble(args[1]);
            } catch (Throwable t) {
                p.sendMessage(PREFIX + ChatColor.RED + "金额格式不正确，例如：/bank deposit 500");
                return true;
            }
            if (args[0].equalsIgnoreCase("deposit") || args[0].equalsIgnoreCase("give")) {
                deposit(p, amt);
                return true;
            }
            if (args[0].equalsIgnoreCase("withdraw") || args[0].equalsIgnoreCase("take")) {
                withdraw(p, amt);
                return true;
            }
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("top")) {
            openTop(p);
            return true;
        }
        open(p);
        return true;
    }
}
