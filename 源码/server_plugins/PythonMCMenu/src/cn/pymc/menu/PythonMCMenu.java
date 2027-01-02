package cn.pymc.menu;

import cn.pymc.compat.PyMCMenu;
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
        PyMCMenu.register(this);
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

        String[] edgeColors = new String[] {"CYAN_STAINED_GLASS_PANE", "LIGHT_BLUE_STAINED_GLASS_PANE", "BLUE_STAINED_GLASS_PANE",
                "PURPLE_STAINED_GLASS_PANE", "MAGENTA_STAINED_GLASS_PANE", "PURPLE_STAINED_GLASS_PANE", "BLUE_STAINED_GLASS_PANE",
                "LIGHT_BLUE_STAINED_GLASS_PANE", "CYAN_STAINED_GLASS_PANE"};
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            if (edge) {
                String color = edgeColors[i % edgeColors.length];
                inv.setItem(i, makeItem(mat(color, "STAINED_GLASS_PANE"), " "));
            } else {
                inv.setItem(i, pane(" "));
            }
        }
        inv.setItem(0, makeItem(mat("MAGENTA_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " "));
        inv.setItem(8, makeItem(mat("MAGENTA_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " "));
        inv.setItem(45, makeItem(mat("MAGENTA_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " "));
        inv.setItem(53, makeItem(mat("MAGENTA_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " "));

        addButton(inv, 4, "NETHER_STAR", "BOOK", ChatColor.GOLD + "" + ChatColor.BOLD + "\u2726 \u6b22\u8fce\uff0c" + ChatColor.AQUA + p.getName() + ChatColor.GOLD + " \u2726",
                ChatColor.GRAY + "\u8fd9\u91cc\u662f PythonMC \u7edf\u4e00\u529f\u80fd\u83dc\u5355",
                ChatColor.GRAY + "\u57ce\u9547\u3001PVP \u7ade\u6280\u3001\u67aa\u68b0\u3001\u6027\u80fd\u4f18\u5316\u3001\u4ea4\u6613\u3001\u5a31\u4e50\u3001\u7ba1\u7406\u5168\u90e8\u96c6\u4e2d\u5728\u8fd9\u91cc",
                ChatColor.GREEN + "内置 21 个服务器插件：机械动力、职业、任务、银行、领地、抽奖、宠物、地图画全部可点击进入",
                ChatColor.YELLOW + "\u5168\u90e8\u70b9\u51fb\u56fe\u6807\u8fdb\u5165\uff0c\u65e0\u9700\u8f93\u5165\u4efb\u4f55\u547d\u4ee4");

        addButton(inv, 10, "GRASS_BLOCK", "EMERALD", ChatColor.GREEN + "" + ChatColor.BOLD + "\u57ce\u9547\u7cfb\u7edf",
                ChatColor.GRAY + "\u5927\u57ce\u9547\uff1a121\u00d7121 \u683c\uff0c\u56db\u5ea7\u57ce\u95e8\u4e0e\u57ce\u5899",
                ChatColor.GREEN + "24 \u5957\u623f\u5c4b\u53ef\u8d2d\u4e70\uff0c\u57ce\u9547\u5185\u6709\u6751\u6c11\u4e0e\u5b88\u536b",
                ChatColor.GREEN + "200 \u683c\u4e91\u7aef\u591a\u64c2\u53f0\uff1a5 \u5ea7\u5927\u578b PVP \u64c2\u53f0",
                ChatColor.YELLOW + "\u70b9\u51fb\u8fdb\u5165\u57ce\u9547");
        addButton(inv, 12, "NETHERITE_SWORD", "IRON_SWORD", ChatColor.RED + "" + ChatColor.BOLD + "PVP \u7ade\u6280",
                ChatColor.GRAY + "1v1 / 3v3 / 5v5 / 10v10 \u72ec\u7acb\u591a\u64c2\u53f0\u5b9e\u65f6\u5339\u914d",
                ChatColor.GREEN + "\u4eba\u673a\u5bf9\u6218\uff1a\u6311\u6218 AI \u673a\u5668\u4eba",
                ChatColor.GREEN + "\u5760\u843d\u64c2\u53f0\u81ea\u52a8\u89c2\u6218\uff0c\u80dc\u5229\u5956\u52b1\u91d1\u5e01",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00 PVP \u7ade\u6280\u5385");
        addButton(inv, 14, "CROSSBOW", "BOW", ChatColor.GOLD + "" + ChatColor.BOLD + "\u519b\u706b\u5e93",
                ChatColor.GRAY + "\u624b\u67aa\u3001\u6b65\u67aa\u3001\u72d9\u51fb\u67aa\u3001\u9730\u5f39\u67aa\u3001\u706b\u7bad\u7b52",
                ChatColor.GREEN + "\u65e0\u9650\u5b50\u5f39\uff0c\u53f3\u952e\u5f00\u706b\uff0c\u547d\u4e2d\u663e\u793a\u4f24\u5bb3\u63d0\u793a",
                ChatColor.GREEN + "\u771f\u5b9e\u5c04\u7ebf\u5224\u5b9a\uff0c\u4f24\u5bb3\u7a33\u5b9a\u751f\u6548",
                ChatColor.YELLOW + "\u70b9\u51fb\u8fdb\u5165\u519b\u706b\u5e93");
        addButton(inv, 16, "CLOCK", "REDSTONE", ChatColor.AQUA + "" + ChatColor.BOLD + "\u6027\u80fd\u4f18\u5316",
                ChatColor.GRAY + "\u5185\u7f6e\u670d\u52a1\u7aef\u6027\u80fd\u4f18\u5316\u5957\u4ef6",
                ChatColor.GREEN + "\u81ea\u52a8\u6e05\u7406\u6389\u843d\u7269\u3001\u6389\u843d\u7269\u5408\u5e76",
                ChatColor.GREEN + "\u5b9e\u4f53\u4e0a\u9650\u3001\u6f0f\u6597\u9650\u6d41\u3001\u7ea2\u77f3\u4e0e\u7206\u70b8\u9650\u5236",
                ChatColor.YELLOW + "\u70b9\u51fb\u8fdb\u5165\u6027\u80fd\u4f18\u5316");

        addButton(inv, 19, "GOLD_INGOT", "EMERALD", ChatColor.GOLD + "" + ChatColor.BOLD + "\u4ea4\u6613\u7cfb\u7edf",
                ChatColor.GRAY + "\u666e\u901a\u73a9\u5bb6\u53ef\u7528",
                ChatColor.GREEN + "\u7cfb\u7edf\u5546\u5e97\uff1a56 \u79cd\u5546\u54c1\u81ea\u7531\u4e70\u5356",
                ChatColor.GREEN + "\u62cd\u5356\u884c\uff1a\u73a9\u5bb6\u5bc4\u552e + \u7cfb\u7edf\u73cd\u54c1",
                ChatColor.GREEN + "\u9644\u9b54\u4e66 / \u9644\u9b54\u7269\u54c1 / \u7279\u6b8a\u9053\u5177",
                ChatColor.YELLOW + "\u70b9\u51fb\u8fdb\u5165\u4ea4\u6613\u4e2d\u5fc3");
        addButton(inv, 20, "GOLDEN_PICKAXE", "REDSTONE", ChatColor.AQUA + "" + ChatColor.BOLD + "\u673a\u68b0\u52a8\u529b",
                ChatColor.GRAY + "\u6c34\u8f66\u3001\u98ce\u8f66\u3001\u624b\u6447\u66f2\u67c4\u63d0\u4f9b\u5e94\u529b\uff0c\u9f7f\u8f6e\u4e0e\u4f20\u52a8\u6746\u81ea\u52a8\u8fde\u7f51",
                ChatColor.GREEN + "\u538b\u529b\u673a\u3001\u6405\u62cc\u5668\u3001\u673a\u68b0\u952f\u3001\u7c89\u788e\u8f6e\u56db\u5927\u52a0\u5de5\u673a\u5668",
                ChatColor.GREEN + "\u65b0\u624b\u5957\u88c5\u4e00\u952e\u9886\u53d6\uff0c\u53f3\u952e\u673a\u5668\u67e5\u770b\u5e94\u529b\u4f9b\u9700",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00\u673a\u68b0\u52a8\u529b\u83dc\u5355");
        addButton(inv, 21, "FIREWORK_ROCKET", "SLIME_BALL", ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u6709\u8da3\u529f\u80fd",
                ChatColor.GRAY + "\u666e\u901a\u73a9\u5bb6\u53ef\u7528\uff0c\u4f4e\u7834\u574f\u73a9\u6cd5\u96c6\u4e2d\u5728\u8fd9\u91cc",
                ChatColor.GREEN + "20 \u79cd\u597d\u73a9\u529f\u80fd\uff1a\u5ba0\u7269\u4f19\u4f34\u3001\u5f69\u8679\u76d4\u7532\u3001\u9b54\u6cd5\u96ea\u7403\u3001\u798f\u5229\u76f2\u76d2",
                ChatColor.GREEN + "\u8d85\u7ea7\u82f1\u96c4\u3001\u97f3\u7b26\u76d2\u3001\u70df\u82b1\u79c0\u3001\u5f69\u5e26\u6d3e\u5bf9\u4e0e\u5c0f\u6e38\u620f\u5165\u53e3",
                ChatColor.YELLOW + "\u70b9\u51fb\u8fdb\u5165\u6709\u8da3\u529f\u80fd");
        addButton(inv, 23, "DIAMOND_CHESTPLATE", "IRON_CHESTPLATE", ChatColor.RED + "" + ChatColor.BOLD + "\u7ba1\u7406\u5458\u9762\u677f",
                ChatColor.GRAY + "\u7ba1\u7406\u5458\u53ef\u7528\uff08\u670d\u4e3b\u4e5f\u80fd\u4f7f\u7528\uff09\uff0c\u7834\u574f\u6027\u5de5\u5177\u96c6\u4e2d\u7ba1\u7406",
                ChatColor.GREEN + "\u7ba1\u7406\u5458\u795e\u88c5\u3001\u6253\u578bTNT\u3001\u53ef\u6295\u63b7TNT\u3001\u533a\u5757\u91cd\u7f6e\u3001\u5feb\u901f\u5730\u5f62",
                ChatColor.GREEN + "\u6cbb\u7597\u3001\u98de\u884c\u3001\u65e0\u654c\u3001\u9690\u8eab\u3001\u6e38\u620f\u6a21\u5f0f\u3001\u5929\u6c14\u65f6\u95f4\u3001\u4fdd\u5b58\u4e16\u754c",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00\u7ba1\u7406\u5458\u9762\u677f");
        addButton(inv, 25, "NETHER_STAR", "BEACON", ChatColor.GOLD + "" + ChatColor.BOLD + "\u670d\u4e3b\u9762\u677f",
                ChatColor.GRAY + "\u670d\u4e3b\u4e13\u7528\uff08\u5f00\u670d\u52a1\u5668\u7684\u73a9\u5bb6\uff09",
                ChatColor.GREEN + "\u7ba1\u7406\u5458\u7ba1\u7406\uff1a\u6dfb\u52a0 / \u79fb\u9664\u7ba1\u7406\u5458",
                ChatColor.GREEN + "\u7ef4\u62a4\u6a21\u5f0f\u3001\u516c\u544a\u4e2d\u5fc3\u3001\u667a\u80fd\u8bca\u65ad",
                ChatColor.GREEN + "\u6e05\u7406\u6389\u843d\u7269\u3001\u4fdd\u5b58\u4e16\u754c\u3001\u4e00\u952e\u4f18\u5316\u3001\u81ea\u52a8\u5f00\u5173",
                ChatColor.YELLOW + "\u70b9\u51fb\u76f4\u63a5\u6253\u5f00\u670d\u4e3b\u9762\u677f");

        addButton(inv, 29, "EMERALD", "DIAMOND", ChatColor.GREEN + "\u5feb\u6377\uff1a\u7cfb\u7edf\u5546\u5e97",
                ChatColor.GRAY + "\u76f4\u63a5\u8fdb\u5165 56 \u79cd\u5546\u54c1\u7684\u7cfb\u7edf\u5546\u5e97",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00");
        addButton(inv, 30, "GOLDEN_APPLE", "BOOK", ChatColor.GOLD + "\u5feb\u6377\uff1a\u62cd\u5356\u884c",
                ChatColor.GRAY + "\u76f4\u63a5\u6253\u5f00\u62cd\u5356\u884c\u5168\u90e8\u5546\u54c1",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00");
        addButton(inv, 31, "CHEST", "BOOK", ChatColor.YELLOW + "\u5feb\u6377\uff1a\u6211\u7684\u4e0a\u67b6",
                ChatColor.GRAY + "\u67e5\u770b\u3001\u4e0b\u67b6\u5e76\u53d6\u56de\u81ea\u5df1\u5bc4\u552e\u7684\u7269\u54c1",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00");
        addButton(inv, 32, "NETHERITE_CHESTPLATE", "DIAMOND_CHESTPLATE", ChatColor.RED + "\u5feb\u6377\uff1a\u7ba1\u7406\u5458\u795e\u88c5",
                ChatColor.GRAY + "\u7ba1\u7406\u5458\u4e00\u952e\u9886\u53d6\u6574\u5957\u795e\u88c5",
                ChatColor.YELLOW + "\u70b9\u51fb\u9886\u53d6");
        addButton(inv, 33, "COMPASS", "CLOCK", ChatColor.AQUA + "\u5feb\u6377\uff1a\u667a\u80fd\u8bca\u65ad",
                ChatColor.GRAY + "\u670d\u4e3b\u67e5\u770b TPS\u3001\u5185\u5b58\u3001\u5b9e\u4f53\u3001\u6389\u843d\u7269\u4e0e\u5efa\u8bae",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00\u8bca\u65ad\u9762\u677f");
        addButton(inv, 34, "FIREWORK_STAR", "NETHER_STAR", ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u5c0f\u6e38\u620f\u5927\u5385",
                ChatColor.GRAY + "17 \u79cd\u5c0f\u6e38\u620f\u4e00\u952e\u5f39\u7a97\u9009\u62e9",
                ChatColor.GREEN + "\u8dd1\u9177\u3001\u8d2d\u7269\u3001\u5e8a\u6218\u3001\u8e29\u96ea\u7403\u3001\u8ffd\u730e\u3001\u5c04\u7bad",
                ChatColor.GREEN + "2048 / \u50cf\u7d20\u5c0f\u9e1f / \u8bb0\u5fc6\u8282\u594f\u7b49\u624b\u673a\u5c0f\u6e38\u620f",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00\u5c0f\u6e38\u620f\u5927\u5385");
        addButton(inv, 35, "SNOWBALL", "TNT", ChatColor.AQUA + "" + ChatColor.BOLD + "\u66f4\u591a\u5c0f\u6e38\u620f",
                ChatColor.GRAY + "\u65b0\u589e 8 \u79cd\u70ed\u95e8\u73a9\u6cd5\uff0c\u5355\u4eba\u5373\u53ef\u5f00\u5c40",
                ChatColor.GREEN + "\u5f69\u5f39\u5927\u6218\u3001\u70b8\u5f39\u4eba\u3001\u7ea2\u7eff\u706f\u3001\u73bb\u7483\u6865",
                ChatColor.GREEN + "\u8ff7\u5bab\u7ade\u901f\u3001\u5929\u7a7a\u6218\u4e89\u3001\u901f\u5efa\u5927\u5e08\u3001\u50f5\u5c38\u56f4\u57ce",
                ChatColor.YELLOW + "\u70b9\u51fb\u6253\u5f00\u66f4\u591a\u5c0f\u6e38\u620f");

        addButton(inv, 37, "DIAMOND_PICKAXE", "IRON_PICKAXE", ChatColor.GOLD + "" + ChatColor.BOLD + "职业系统",
                ChatColor.GRAY + "矿工 / 农夫 / 猎人 / 渔夫 / 建筑师 / 探险家",
                ChatColor.GREEN + "完成职业动作获得经验与金币，升级领奖励",
                ChatColor.YELLOW + "点击进入职业中心");
        addButton(inv, 38, "WRITABLE_BOOK", "BOOK", ChatColor.GREEN + "" + ChatColor.BOLD + "每日任务",
                ChatColor.GRAY + "每天 3 个每日任务 + 1 个每周挑战",
                ChatColor.GREEN + "完成任务领取金币与物品，累计连续天数",
                ChatColor.YELLOW + "点击打开任务菜单");
        addButton(inv, 39, "GOLD_BLOCK", "GOLD_INGOT", ChatColor.YELLOW + "" + ChatColor.BOLD + "银行系统",
                ChatColor.GRAY + "金币存取款、每日利息、账户等级",
                ChatColor.GREEN + "存款越多利率越高，支持存款排行榜",
                ChatColor.YELLOW + "点击打开银行");
        addButton(inv, 40, "OAK_FENCE", "GRASS_BLOCK", ChatColor.AQUA + "" + ChatColor.BOLD + "领地系统",
                ChatColor.GRAY + "认领 16×16 区块领地，保护你的家园",
                ChatColor.GREEN + "信任好友、一键传送、防破坏防偷箱防 PvP",
                ChatColor.YELLOW + "点击打开领地菜单");
        addButton(inv, 41, "ENDER_CHEST", "CHEST", ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "抽奖宝箱",
                ChatColor.GRAY + "普通 / 高级 / 传说三档宝箱滚动抽奖",
                ChatColor.GREEN + "每日免费钥匙，金币购买钥匙，赢金币装备与稀有道具",
                ChatColor.YELLOW + "点击进入抽奖大厅");
        addButton(inv, 42, "BONE", "SADDLE", ChatColor.DARK_AQUA + "" + ChatColor.BOLD + "宠物伙伴",
                ChatColor.GRAY + "小狗、小猫、鹦鹉、狐狸、熊猫、蜜蜂",
                ChatColor.GREEN + "购买并喂养宠物，出战后提供被动增益",
                ChatColor.YELLOW + "点击打开宠物菜单");
        addButton(inv, 43, "PAINTING", "ITEM_FRAME", ChatColor.BLUE + "" + ChatColor.BOLD + "地图画艺术馆",
                ChatColor.GRAY + "内置 14 幅 128×128 像素画模板",
                ChatColor.GREEN + "点击领取已绘制完成的地图画，装饰家园",
                ChatColor.YELLOW + "点击进入地图画艺术馆");

        addButton(inv, 49, "BARRIER", "LAVA_BUCKET", ChatColor.DARK_GRAY + "\u5173\u95ed\u83dc\u5355",
                ChatColor.GRAY + "\u5173\u95ed\u529f\u80fd\u83dc\u5355");

        return inv;
    }

    private void openMain(Player p) {
        PyMCMenu.open(p, createMainMenu(p));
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
        if (top == null || !(PyMCMenu.get(e) instanceof MenuHolder)) {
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
        } else if (raw == 10) {
            p.closeInventory();
            runCommand(p, "town", "\u57ce\u9547\u7cfb\u7edf");
        } else if (raw == 12) {
            p.closeInventory();
            runCommand(p, "pvp", "PVP \u7ade\u6280\u5385");
        } else if (raw == 14) {
            p.closeInventory();
            runCommand(p, "guns", "\u519b\u706b\u5e93");
        } else if (raw == 16) {
            p.closeInventory();
            runCommand(p, "perf", "\u6027\u80fd\u4f18\u5316");
        } else if (raw == 19 || raw == 29) {
            p.closeInventory();
            runCommand(p, "shop", "交易系统");
        } else if (raw == 20) {
            p.closeInventory();
            runCommand(p, "create", "机械动力");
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
        } else if (raw == 34) {
            p.closeInventory();
            runCommand(p, "arcade", "小游戏大厅");
        } else if (raw == 35) {
            p.closeInventory();
            runCommand(p, "party", "更多小游戏");
        } else if (raw == 37) {
            p.closeInventory();
            runCommand(p, "jobs", "职业系统");
        } else if (raw == 38) {
            p.closeInventory();
            runCommand(p, "quests", "每日任务");
        } else if (raw == 39) {
            p.closeInventory();
            runCommand(p, "bank", "银行系统");
        } else if (raw == 40) {
            p.closeInventory();
            runCommand(p, "land", "领地系统");
        } else if (raw == 41) {
            p.closeInventory();
            runCommand(p, "crates", "抽奖宝箱");
        } else if (raw == 42) {
            p.closeInventory();
            runCommand(p, "pets", "宠物伙伴");
        } else if (raw == 43) {
            p.closeInventory();
            runCommand(p, "mapart", "地图画艺术馆");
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
