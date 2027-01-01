package cn.pymc.menu;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * PythonMC 统一功能菜单：/b（或 /menu）打开，包含交易系统、有趣功能、管理员面板、服主面板。
 */
public class PythonMCMenu extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.AQUA + "[功能菜单] " + ChatColor.RESET;
    private static final String MENU_ITEM_NAME = ChatColor.AQUA + "" + ChatColor.BOLD + "功能菜单";
    private static final String MAIN_TITLE = ChatColor.DARK_AQUA + "PythonMC 功能菜单";

    private Material menuMaterial() {
        Material m = Material.matchMaterial("NETHER_STAR");
        if (m == null) {
            m = Material.matchMaterial("COMPASS");
        }
        return m == null ? Material.PAPER : m;
    }

    private static class MenuHolder implements InventoryHolder {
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
        if (getCommand("b") != null) {
            getCommand("b").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("统一功能菜单已加载：/b 或手持功能菜单物品");
    }

    private ItemStack makeItem(Material material, String name, String... loreLines) {
        ItemStack item = new ItemStack(material, 1);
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

    private Material mat(String id, String fallback) {
        Material m = Material.matchMaterial(id);
        if (m == null) {
            m = Material.matchMaterial(fallback);
        }
        return m == null ? Material.PAPER : m;
    }

    private ItemStack createMenuItem() {
        return makeItem(menuMaterial(), MENU_ITEM_NAME,
                ChatColor.GRAY + "右键打开功能菜单",
                ChatColor.GRAY + "Q 键（丢弃）或 F 键（交换副手）也可以打开");
    }

    private boolean hasMenuItem(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() == Material.AIR) {
                continue;
            }
            ItemMeta meta = it.getItemMeta();
            if (meta != null && meta.hasDisplayName() && MENU_ITEM_NAME.equals(meta.getDisplayName())) {
                return true;
            }
        }
        return false;
    }

    private Inventory createMainMenu(Player p) {
        MenuHolder holder = new MenuHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, MAIN_TITLE);
        holder.setInventory(inv);
        Material glass = mat("CYAN_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        ItemStack pane = makeItem(glass, " ");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
        inv.setItem(10, makeItem(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "交易系统",
                ChatColor.GRAY + "普通玩家可用",
                ChatColor.GREEN + "系统商店买卖物品",
                ChatColor.GREEN + "拍卖行：附魔书 / 附魔物品 / 特殊道具",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(12, makeItem(mat("FIREWORK_ROCKET", "SLIME_BALL"), ChatColor.LIGHT_PURPLE + "有趣功能",
                ChatColor.GRAY + "普通玩家可用",
                ChatColor.GREEN + "随机传送、烟花、魔法雪球、幸运盲盒",
                ChatColor.GREEN + "粒子拖尾、音乐盒、更多好玩功能",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(14, makeItem(mat("DIAMOND_CHESTPLATE", "IRON_CHESTPLATE"), ChatColor.RED + "管理员面板",
                ChatColor.GRAY + "仅管理员可用（服主也能使用）",
                ChatColor.GREEN + "管理员神装、治疗、飞行、无敌",
                ChatColor.GREEN + "隐身、游戏模式、天气时间、保存世界",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(16, makeItem(mat("NETHER_STAR", "BEACON"), ChatColor.GOLD + "服主面板",
                ChatColor.GRAY + "仅服主可用（开服务器的人）",
                ChatColor.GREEN + "添加 / 移除管理员、维护模式",
                ChatColor.GREEN + "智能诊断、清理掉落物、保存世界",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(22, makeItem(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭功能菜单"));
        inv.setItem(4, makeItem(mat("BOOK", "PAPER"), ChatColor.AQUA + "欢迎，" + p.getName(),
                ChatColor.GRAY + "余额与玩法都可以在菜单里找到",
                ChatColor.GRAY + "再次按 /b 或右键菜单物品可重新打开"));
        return inv;
    }

    private void openMain(Player p) {
        p.openInventory(createMainMenu(p));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内打开功能菜单。");
            return true;
        }
        openMain((Player) sender);
        return true;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!hasMenuItem(p)) {
            java.util.HashMap<Integer, ItemStack> left = p.getInventory().addItem(createMenuItem());
            for (ItemStack it : left.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), it);
            }
        }
        p.sendMessage(PREFIX + ChatColor.YELLOW + "按 " + ChatColor.AQUA + "/b" + ChatColor.YELLOW
                + " 或右键背包里的「功能菜单」打开菜单。");
    }

    private boolean isMenuItem(ItemStack it) {
        if (it == null || it.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = it.getItemMeta();
        return meta != null && meta.hasDisplayName() && MENU_ITEM_NAME.equals(meta.getDisplayName());
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (isMenuItem(e.getItem())) {
            e.setCancelled(true);
            openMain(e.getPlayer());
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isMenuItem(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            openMain(e.getPlayer());
        }
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isMenuItem(e.getMainHandItem()) || isMenuItem(e.getOffHandItem())) {
            e.setCancelled(true);
            openMain(e.getPlayer());
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof MenuHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) {
            return;
        }
        if (raw == 22) {
            p.closeInventory();
            return;
        }
        if (raw == 10) {
            p.closeInventory();
            runCommand(p, "shop", "交易系统");
        } else if (raw == 12) {
            p.closeInventory();
            runCommand(p, "fun", "有趣功能");
        } else if (raw == 14) {
            if (!p.isOp() && !p.hasPermission("pythonmc.admin")) {
                p.sendMessage(PREFIX + ChatColor.RED + "管理员面板仅管理员可用（服主也能使用）。");
                return;
            }
            p.closeInventory();
            runCommand(p, "staff", "管理员面板");
        } else if (raw == 16) {
            p.closeInventory();
            runCommand(p, "sg menu", "服主面板");
        }
    }

    private void runCommand(Player p, String cmd, String label) {
        try {
            boolean ok = Bukkit.dispatchCommand(p, cmd);
            if (!ok) {
                p.sendMessage(PREFIX + ChatColor.RED + "无法打开" + label + "，对应插件可能未启用。");
            }
        } catch (Exception ex) {
            p.sendMessage(PREFIX + ChatColor.RED + "打开" + label + "失败：" + ex.getMessage());
        }
    }
}
