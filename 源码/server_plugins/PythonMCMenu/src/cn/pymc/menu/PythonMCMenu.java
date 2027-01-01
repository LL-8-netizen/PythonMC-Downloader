package cn.pymc.menu;

import java.util.ArrayList;
import java.util.HashMap;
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
 * PythonMC 统一功能菜单：54 格大菜单，所有功能都从菜单点击进入。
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
        getLogger().info("统一功能菜单已加载：/b 或手持功能菜单物品打开");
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

    private ItemStack pane(String name) {
        return makeItem(mat("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), name);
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

    private void addButton(Inventory inv, int slot, String material, String fallback, String name, String... lore) {
        inv.setItem(slot, makeItem(mat(material, fallback), name, lore));
    }

    private Inventory createMainMenu(Player p) {
        MenuHolder holder = new MenuHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, MAIN_TITLE);
        holder.setInventory(inv);
        ItemStack pane = pane(" ");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }

        addButton(inv, 4, "BOOK", "PAPER", ChatColor.AQUA + "欢迎，" + p.getName(),
                ChatColor.GRAY + "这里是 PythonMC 统一功能菜单",
                ChatColor.GRAY + "交易、拍卖行、趣味玩法、管理员面板、服主面板",
                ChatColor.GRAY + "全部点击下方图标进入，无需输入任何命令");

        // 四大主入口
        addButton(inv, 19, "GOLD_INGOT", "EMERALD", ChatColor.GOLD + "" + ChatColor.BOLD + "交易系统",
                ChatColor.GRAY + "普通玩家可用",
                ChatColor.GREEN + "系统商店：56 种商品自由买卖",
                ChatColor.GREEN + "拍卖行：玩家寄售 + 系统珍品",
                ChatColor.GREEN + "附魔书 / 附魔物品 / 特殊道具",
                ChatColor.YELLOW + "点击进入交易中心");
        addButton(inv, 21, "FIREWORK_ROCKET", "SLIME_BALL", ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "有趣功能",
                ChatColor.GRAY + "普通玩家可用",
                ChatColor.GREEN + "16 种好玩功能：魔法雪球、幸运盲盒",
                ChatColor.GREEN + "超级英雄、音符盒、幽灵恶作剧、彩带派对",
                ChatColor.YELLOW + "点击进入有趣功能");
        addButton(inv, 23, "DIAMOND_CHESTPLATE", "IRON_CHESTPLATE", ChatColor.RED + "" + ChatColor.BOLD + "管理员面板",
                ChatColor.GRAY + "管理员可用（服主也能使用）",
                ChatColor.GREEN + "管理员神装一键领取",
                ChatColor.GREEN + "治疗、飞行、无敌、隐身、游戏模式",
                ChatColor.GREEN + "天气时间、保存世界、清理药水、回出生点",
                ChatColor.YELLOW + "点击打开管理员面板");
        addButton(inv, 25, "NETHER_STAR", "BEACON", ChatColor.GOLD + "" + ChatColor.BOLD + "服主面板",
                ChatColor.GRAY + "服主专用（开服务器的玩家）",
                ChatColor.GREEN + "管理员管理：添加 / 移除管理员",
                ChatColor.GREEN + "维护模式、公告中心、智能诊断",
                ChatColor.GREEN + "清理掉落物、保存世界、一键优化、自动开关",
                ChatColor.YELLOW + "点击直接打开服主面板");

        // 快捷入口
        addButton(inv, 29, "EMERALD", "DIAMOND", ChatColor.GREEN + "快捷：系统商店",
                ChatColor.GRAY + "直接进入 56 种商品的系统商店",
                ChatColor.YELLOW + "点击打开");
        addButton(inv, 30, "GOLDEN_APPLE", "BOOK", ChatColor.GOLD + "快捷：拍卖行",
                ChatColor.GRAY + "直接打开拍卖行全部商品",
                ChatColor.YELLOW + "点击打开");
        addButton(inv, 31, "CHEST", "BOOK", ChatColor.YELLOW + "快捷：我的上架",
                ChatColor.GRAY + "查看、下架并取回自己寄售的物品",
                ChatColor.YELLOW + "点击打开");
        addButton(inv, 32, "NETHERITE_CHESTPLATE", "DIAMOND_CHESTPLATE", ChatColor.RED + "快捷：管理员神装",
                ChatColor.GRAY + "管理员一键领取整套神装",
                ChatColor.YELLOW + "点击领取");
        addButton(inv, 33, "COMPASS", "CLOCK", ChatColor.AQUA + "快捷：智能诊断",
                ChatColor.GRAY + "服主查看 TPS、内存、实体、掉落物与建议",
                ChatColor.YELLOW + "点击打开诊断面板");

        addButton(inv, 49, "BARRIER", "LAVA_BUCKET", ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭功能菜单");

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
            HashMap<Integer, ItemStack> left = p.getInventory().addItem(createMenuItem());
            for (ItemStack it : left.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), it);
            }
        }
        p.sendMessage(PREFIX + ChatColor.YELLOW + "已将「功能菜单」放入背包，右键即可打开（按 Q 丢弃或 F 交换副手也可以）。");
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
        if (raw == 49) {
            p.closeInventory();
        } else if (raw == 19 || raw == 29) {
            p.closeInventory();
            runCommand(p, "shop", "交易系统");
        } else if (raw == 21) {
            p.closeInventory();
            runCommand(p, "fun", "有趣功能");
        } else if (raw == 23) {
            p.closeInventory();
            runCommand(p, "staff", "管理员面板");
        } else if (raw == 25) {
            p.closeInventory();
            runCommand(p, "sg menu", "服主面板");
        } else if (raw == 30) {
            p.closeInventory();
            runCommand(p, "ah", "拍卖行");
        } else if (raw == 31) {
            p.closeInventory();
            runCommand(p, "ah my", "我的上架");
        } else if (raw == 32) {
            p.closeInventory();
            runCommand(p, "staff kit", "管理员神装");
        } else if (raw == 33) {
            p.closeInventory();
            runCommand(p, "sg diag", "智能诊断");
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
