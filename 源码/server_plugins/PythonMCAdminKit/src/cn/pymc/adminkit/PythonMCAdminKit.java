package cn.pymc.adminkit;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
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
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

/**
 * PythonMC 管理员工具箱：/staff 菜单与治疗、飞行、无敌、隐身、查询、查看背包、天气时间等快捷管理。
 */
public class PythonMCAdminKit extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.RED + "[管理员] " + ChatColor.RESET;
    private static final int ADMIN_ENCHANT_LEVEL = 255;
    private static NamespacedKey KIT_KEY;
    private static NamespacedKey TNT_KEY;
    private static NamespacedKey THROW_TNT_KEY;
    private final Set<UUID> vanished = new HashSet<UUID>();
    private final Map<Integer, String> guiActions = new HashMap<Integer, String>();
    private final Map<Integer, String> tntActions = new HashMap<Integer, String>();
    private final Map<Integer, String> chunkActions = new HashMap<Integer, String>();
    private final Map<Integer, String> confirmActions = new HashMap<Integer, String>();
    private final Map<UUID, World> pendingChunkInput = new HashMap<UUID, World>();
    private final Map<UUID, int[]> pendingChunkConfirm = new HashMap<UUID, int[]>();
    private final Set<String> chunkResetBusy = new HashSet<String>();
    private final Random random = new Random();

    private static class StaffHolder implements InventoryHolder {
        private final String menu;
        private Inventory inventory;

        StaffHolder(String menu) {
            this.menu = menu;
        }

        String getMenu() {
            return menu;
        }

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
        try {
            KIT_KEY = new NamespacedKey(this, "admin_kit");
        } catch (Throwable ignored) {
            KIT_KEY = null;
        }
        try {
            TNT_KEY = new NamespacedKey(this, "tnt_promax");
            THROW_TNT_KEY = new NamespacedKey(this, "tnt_throw");
        } catch (Throwable ignored) {
            TNT_KEY = null;
            THROW_TNT_KEY = null;
        }
        buildGuiActions();
        if (getCommand("staff") != null) {
            getCommand("staff").setExecutor(this);
            getCommand("staff").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("管理员工具箱已加载：/staff");
    }

    @Override
    public void onDisable() {
        for (UUID id : vanished) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                showToAll(p);
            }
        }
        vanished.clear();
    }

    private void showToAll(Player target) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(target.getUniqueId())) {
                other.showPlayer(this, target);
            }
        }
    }

    private void hideFromAll(Player target) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(target.getUniqueId())) {
                other.hidePlayer(this, target);
            }
        }
    }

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

    private void buildGuiActions() {
        guiActions.clear();
        guiActions.put(19, "kit");
        guiActions.put(21, "heal");
        guiActions.put(23, "fly");
        guiActions.put(25, "god");
        guiActions.put(28, "vanish");
        guiActions.put(30, "gamemode");
        guiActions.put(32, "clear");
        guiActions.put(34, "clearfx");
        guiActions.put(37, "time");
        guiActions.put(39, "weather");
        guiActions.put(41, "save");
        guiActions.put(43, "spawn");
        guiActions.put(45, "mainmenu");
        guiActions.put(47, "tnt_menu");
        guiActions.put(49, "close");
        guiActions.put(51, "chunk_menu");
        guiActions.put(53, "terrain_menu");
        tntActions.clear();
        tntActions.put(10, "give_tnt");
        tntActions.put(12, "give_throw");
        tntActions.put(16, "back_main");
        tntActions.put(22, "close");
        chunkActions.clear();
        chunkActions.put(11, "chunk_here");
        chunkActions.put(13, "chunk_input");
        chunkActions.put(15, "back_main");
        chunkActions.put(22, "close");
        confirmActions.clear();
        confirmActions.put(11, "confirm_yes");
        confirmActions.put(15, "cancel_confirm");
        confirmActions.put(22, "close");
    }

    private static void fillGlass(Inventory inv) {
        Material glass = Material.matchMaterial("GRAY_STAINED_GLASS_PANE");
        if (glass == null) {
            glass = Material.matchMaterial("STAINED_GLASS_PANE");
        }
        if (glass != null) {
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
    }

    private Inventory createGui(Player p) {
        StaffHolder holder = new StaffHolder("main");
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_RED + "管理员面板");
        holder.setInventory(inv);
        fillGlass(inv);
        boolean vanishedNow = vanished.contains(p.getUniqueId());
        inv.setItem(4, button(icon("PAPER", "BOOK"), ChatColor.GOLD + "" + ChatColor.BOLD + "管理员：" + p.getName(),
                ChatColor.GRAY + "生命：" + ChatColor.GREEN + String.format("%.0f", p.getHealth()) + "/" + String.format("%.0f", p.getMaxHealth()),
                ChatColor.GRAY + "饥饿：" + ChatColor.GREEN + p.getFoodLevel() + "/20",
                ChatColor.GRAY + "游戏模式：" + ChatColor.YELLOW + p.getGameMode().name(),
                ChatColor.GRAY + "飞行：" + (p.getAllowFlight() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")
                        + ChatColor.GRAY + "  无敌：" + (p.isInvulnerable() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")
                        + ChatColor.GRAY + "  隐身：" + (vanishedNow ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")));
        inv.setItem(19, button(icon("NETHERITE_CHESTPLATE", "NETHERITE_CHESTPLATE", "DIAMOND_CHESTPLATE"),
                ChatColor.RED + "" + ChatColor.BOLD + "管理员神装",
                ChatColor.GRAY + "一键领取整套管理员专属神装",
                ChatColor.GRAY + "神盔 / 神甲 / 神腿 / 神靴 · 全套下界合金工具",
                ChatColor.GRAY + "神剑 / 神镐 / 神斧 / 神铲 / 神锄 / 神弓 / 神弩",
                ChatColor.LIGHT_PURPLE + "只附魔对应可用附魔，等级 255（含经验修补）",
                ChatColor.LIGHT_PURPLE + "神剑不附魔击退",
                ChatColor.DARK_RED + "只有管理员可以使用",
                ChatColor.YELLOW + "点击领取"));
        inv.setItem(21, button(icon("GOLDEN_APPLE", "GOLDEN_APPLE"), ChatColor.GREEN + "治疗与饱食",
                ChatColor.GRAY + "回满生命值、饥饿值和饱和度", ChatColor.GRAY + "并清除身上的火焰", ChatColor.YELLOW + "点击治疗"));
        inv.setItem(23, button(icon("FEATHER", "FEATHER"), ChatColor.AQUA + "切换飞行",
                ChatColor.GRAY + "当前：" + (p.getAllowFlight() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "点击开启 / 关闭飞行模式"));
        inv.setItem(25, button(icon("DIAMOND_CHESTPLATE", "DIAMOND_CHESTPLATE", "IRON_CHESTPLATE"), ChatColor.GOLD + "切换无敌",
                ChatColor.GRAY + "当前：" + (p.isInvulnerable() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "点击开启 / 关闭无敌状态"));
        inv.setItem(28, button(icon("EYE_OF_ENDER", "EYE_OF_ENDER", "ENDER_EYE", "SLIME_BALL"), ChatColor.LIGHT_PURPLE + "切换隐身",
                ChatColor.GRAY + "当前：" + (vanishedNow ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "对其他玩家隐藏自己"));
        inv.setItem(30, button(icon("COMPASS", "COMPASS"), ChatColor.YELLOW + "切换游戏模式",
                ChatColor.GRAY + "当前：" + p.getGameMode().name(),
                ChatColor.GRAY + "生存 → 创造 → 冒险 → 旁观"));
        inv.setItem(32, button(icon("LAVA_BUCKET", "LAVA_BUCKET", "BUCKET"), ChatColor.RED + "清理背包",
                ChatColor.GRAY + "清空自己的整个背包", ChatColor.YELLOW + "点击清空"));
        inv.setItem(34, button(icon("MILK_BUCKET", "MILK_BUCKET", "BUCKET"), ChatColor.YELLOW + "清除药水效果",
                ChatColor.GRAY + "清除自己身上所有的状态效果", ChatColor.YELLOW + "点击清除"));
        inv.setItem(37, button(icon("CLOCK", "CLOCK", "WATCH"), ChatColor.GOLD + "切换白天 / 夜晚",
                ChatColor.GRAY + "快速调整世界时间", ChatColor.YELLOW + "点击切换"));
        inv.setItem(39, button(icon("WATER_BUCKET", "WATER_BUCKET", "BUCKET"), ChatColor.BLUE + "切换晴天 / 雨天",
                ChatColor.GRAY + "快速调整世界天气", ChatColor.YELLOW + "点击切换"));
        inv.setItem(41, button(icon("BOOK", "BOOK"), ChatColor.GREEN + "保存世界",
                ChatColor.GRAY + "执行 save-all 保存全部世界", ChatColor.YELLOW + "点击保存"));
        inv.setItem(43, button(icon("COMPASS", "MAP"), ChatColor.AQUA + "回到世界出生点",
                ChatColor.GRAY + "立刻传送到当前世界的出生点", ChatColor.YELLOW + "点击传送"));
        inv.setItem(45, button(icon("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(47, button(icon("TNT", "TNT"), ChatColor.RED + "" + ChatColor.BOLD + "管理员 TNT 工具",
                ChatColor.GRAY + "打型TNT · 可投掷TNT",
                ChatColor.GRAY + "放置打型TNT生成 10×10×10 TNT 阵列",
                ChatColor.DARK_RED + "仅管理员可用",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(49, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭管理员面板"));
        inv.setItem(51, button(icon("GRASS_BLOCK", "GRASS_BLOCK", "DIRT"), ChatColor.GREEN + "" + ChatColor.BOLD + "区块重置",
                ChatColor.GRAY + "重置脚下区块或任意坐标区块",
                ChatColor.GRAY + "清除区块方块和实体并重新生成地形",
                ChatColor.DARK_RED + "操作不可撤销，仅管理员可用",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(53, button(icon("BRICKS", "STONE_BRICKS", "COBBLESTONE"), ChatColor.AQUA + "" + ChatColor.BOLD + "快速地形",
                ChatColor.GRAY + "圆台 / 地板 / 立方体 / 城墙 / 石柱 / 球体 / 树",
                ChatColor.GRAY + "点击图标一键在你脚下生成地形",
                ChatColor.GREEN + "支持撤销，破坏性管理员工具",
                ChatColor.YELLOW + "点击打开快速地形菜单"));
        return inv;
    }

    private Inventory createTntGui(Player p) {
        StaffHolder holder = new StaffHolder("tnt");
        Inventory inv = Bukkit.createInventory(holder, 27, ChatColor.DARK_RED + "管理员 TNT 工具");
        holder.setInventory(inv);
        fillGlass(inv);
        inv.setItem(4, button(icon("TNT", "TNT"), ChatColor.RED + "" + ChatColor.BOLD + "管理员 TNT 工具",
                ChatColor.GRAY + "这里的所有 TNT 只有管理员可以领取和使用"));
        inv.setItem(10, button(icon("TNT", "TNT"), ChatColor.RED + "" + ChatColor.BOLD + "打型TNT",
                ChatColor.GRAY + "放置后向朝向前方生成 10×10×10 TNT 阵列",
                ChatColor.GRAY + "只填充空气方块，不会替换已有建筑",
                ChatColor.DARK_RED + "仅管理员可用",
                ChatColor.YELLOW + "点击领取一组"));
        inv.setItem(12, button(icon("GUNPOWDER", "GUNPOWDER", "FIRE_CHARGE"), ChatColor.GOLD + "" + ChatColor.BOLD + "可投掷TNT",
                ChatColor.GRAY + "拿在手里右键，朝视线方向连续投出 10 个点燃的 TNT",
                ChatColor.GRAY + "爆炸威力大并且会引燃周围",
                ChatColor.DARK_RED + "仅管理员可用",
                ChatColor.YELLOW + "点击领取一组"));
        inv.setItem(16, button(icon("BOOK", "BOOK"), ChatColor.YELLOW + "返回管理员面板",
                ChatColor.GRAY + "回到上一页"));
        inv.setItem(22, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭当前界面"));
        return inv;
    }

    private Inventory createChunkGui(Player p) {
        StaffHolder holder = new StaffHolder("chunk");
        Inventory inv = Bukkit.createInventory(holder, 27, ChatColor.DARK_RED + "区块重置");
        holder.setInventory(inv);
        fillGlass(inv);
        Location loc = p.getLocation();
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        inv.setItem(4, button(icon("GRASS_BLOCK", "GRASS_BLOCK", "DIRT"), ChatColor.GREEN + "" + ChatColor.BOLD + "区块重置",
                ChatColor.GRAY + "世界：" + ChatColor.WHITE + p.getWorld().getName(),
                ChatColor.GRAY + "当前所在区块：(" + cx + ", " + cz + ")",
                ChatColor.GRAY + "重置会清除该区块的方块、实体并重新生成地形",
                ChatColor.DARK_RED + "操作不可撤销"));
        inv.setItem(11, button(icon("GRASS_BLOCK", "GRASS_BLOCK", "STONE"), ChatColor.GREEN + "" + ChatColor.BOLD + "重置脚下区块",
                ChatColor.GRAY + "重置你当前站立的区块 (" + cx + ", " + cz + ")",
                ChatColor.GRAY + "点击后会先确认一次",
                ChatColor.DARK_RED + "仅管理员可用"));
        inv.setItem(13, button(icon("COMPASS", "COMPASS"), ChatColor.AQUA + "" + ChatColor.BOLD + "重置任意坐标区块",
                ChatColor.GRAY + "点击后在聊天栏输入要重置的区块坐标",
                ChatColor.GRAY + "支持输入：区块X 区块Z 或 方块X 方块Y 方块Z",
                ChatColor.DARK_RED + "仅管理员可用"));
        inv.setItem(15, button(icon("BOOK", "BOOK"), ChatColor.YELLOW + "返回管理员面板",
                ChatColor.GRAY + "回到上一页"));
        inv.setItem(22, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭当前界面"));
        return inv;
    }

    private Inventory createChunkConfirmGui(Player p, int cx, int cz) {
        StaffHolder holder = new StaffHolder("confirm");
        Inventory inv = Bukkit.createInventory(holder, 27, ChatColor.DARK_RED + "确认重置区块");
        holder.setInventory(inv);
        fillGlass(inv);
        inv.setItem(4, button(icon("PAPER", "PAPER", "MAP"), ChatColor.GOLD + "" + ChatColor.BOLD + "区块 (" + cx + ", " + cz + ")",
                ChatColor.GRAY + "世界：" + ChatColor.WHITE + p.getWorld().getName(),
                ChatColor.GRAY + "方块 X 范围：" + (cx * 16) + " ~ " + (cx * 16 + 15),
                ChatColor.GRAY + "方块 Z 范围：" + (cz * 16) + " ~ " + (cz * 16 + 15),
                ChatColor.GRAY + "区块内的方块、实体都会清除并重新生成",
                ChatColor.DARK_RED + "该操作不可撤销"));
        inv.setItem(11, button(icon("EMERALD_BLOCK", "EMERALD_BLOCK", "LIME_CONCRETE"), ChatColor.GREEN + "" + ChatColor.BOLD + "确认重置",
                ChatColor.GRAY + "再次点击确认重置这个区块",
                ChatColor.DARK_RED + "无法撤销"));
        inv.setItem(15, button(icon("BARRIER", "RED_CONCRETE", "BARRIER"), ChatColor.RED + "" + ChatColor.BOLD + "取消",
                ChatColor.GRAY + "返回区块重置菜单"));
        inv.setItem(22, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭当前界面"));
        return inv;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof StaffHolder)) {
            return;
        }
        StaffHolder holder = (StaffHolder) top.getHolder();
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (!isAdmin(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "管理员面板只有管理员可以使用。");
            p.closeInventory();
            return;
        }
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) {
            return;
        }
        String menu = holder.getMenu();
        if ("tnt".equals(menu)) {
            handleTntClick(p, tntActions.get(raw));
            return;
        }
        if ("chunk".equals(menu)) {
            handleChunkClick(p, chunkActions.get(raw));
            return;
        }
        if ("confirm".equals(menu)) {
            handleConfirmClick(p, confirmActions.get(raw));
            return;
        }
        String action = guiActions.get(raw);
        if (action == null) {
            return;
        }
        if (action.equals("close")) {
            p.closeInventory();
        } else if (action.equals("mainmenu")) {
            p.closeInventory();
            if (!Bukkit.dispatchCommand(p, "b")) {
                p.closeInventory();
            }
        } else if (action.equals("tnt_menu")) {
            p.openInventory(createTntGui(p));
        } else if (action.equals("chunk_menu")) {
            p.openInventory(createChunkGui(p));
        } else if (action.equals("terrain_menu")) {
            p.closeInventory();
            if (!Bukkit.dispatchCommand(p, "terrain")) {
                p.sendMessage(PREFIX + ChatColor.RED + "快速地形插件未启用。");
            }
        } else {
            runAction(p, action, p);
            p.openInventory(createGui(p));
        }
    }

    private void handleTntClick(Player p, String action) {
        if (action == null) {
            return;
        }
        if (action.equals("close")) {
            p.closeInventory();
        } else if (action.equals("back_main")) {
            p.openInventory(createGui(p));
        } else if (action.equals("give_tnt")) {
            giveKitItem(p, createPromaxTnt(64));
            p.sendMessage(PREFIX + ChatColor.GREEN + "已领取打型TNT：放到地上后会向朝向前方生成 10×10×10 TNT 阵列。");
        } else if (action.equals("give_throw")) {
            giveKitItem(p, createThrowTnt(64));
            p.sendMessage(PREFIX + ChatColor.GREEN + "已领取可投掷TNT：拿在手里右键即可投掷。");
        }
    }

    private void handleChunkClick(Player p, String action) {
        if (action == null) {
            return;
        }
        if (action.equals("close")) {
            p.closeInventory();
        } else if (action.equals("back_main")) {
            p.openInventory(createGui(p));
        } else if (action.equals("chunk_here")) {
            Location loc = p.getLocation();
            int cx = loc.getBlockX() >> 4;
            int cz = loc.getBlockZ() >> 4;
            pendingChunkConfirm.put(p.getUniqueId(), new int[] {cx, cz});
            p.openInventory(createChunkConfirmGui(p, cx, cz));
        } else if (action.equals("chunk_input")) {
            pendingChunkInput.put(p.getUniqueId(), p.getWorld());
            p.closeInventory();
            p.sendMessage(PREFIX + ChatColor.GOLD + "请在聊天栏输入要重置的区块坐标：");
            p.sendMessage(ChatColor.GRAY + "  · 区块坐标：x z（例如 100 100）");
            p.sendMessage(ChatColor.GRAY + "  · 方块坐标：x y z（例如 1600 64 1600）");
            p.sendMessage(ChatColor.GRAY + "  · 输入 cancel 取消");
        }
    }

    private void handleConfirmClick(Player p, String action) {
        if (action == null) {
            return;
        }
        if (action.equals("close")) {
            pendingChunkConfirm.remove(p.getUniqueId());
            p.closeInventory();
        } else if (action.equals("cancel_confirm")) {
            pendingChunkConfirm.remove(p.getUniqueId());
            p.openInventory(createChunkGui(p));
        } else if (action.equals("confirm_yes")) {
            int[] c = pendingChunkConfirm.remove(p.getUniqueId());
            if (c == null) {
                p.closeInventory();
                p.sendMessage(PREFIX + ChatColor.RED + "重置请求已过期，请重新打开区块重置菜单。");
                return;
            }
            p.closeInventory();
            startChunkReset(p, p.getWorld(), c[0], c[1]);
        }
    }

    private void runAction(Player actor, String action, Player target) {
        if (action.equals("heal")) {
            heal(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已治疗并喂饱 " + target.getName() + "。");
        } else if (action.equals("fly")) {
            boolean next = !target.getAllowFlight();
            target.setAllowFlight(next);
            if (next) {
                target.setFlying(true);
            } else {
                target.setFlying(false);
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的飞行：" + (next ? "开启" : "关闭"));
        } else if (action.equals("god")) {
            boolean next = !target.isInvulnerable();
            target.setInvulnerable(next);
            if (next) {
                target.setFireTicks(0);
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的无敌：" + (next ? "开启" : "关闭"));
        } else if (action.equals("gamemode")) {
            GameMode cur = target.getGameMode();
            GameMode next;
            if (cur == GameMode.SURVIVAL) {
                next = GameMode.CREATIVE;
            } else if (cur == GameMode.CREATIVE) {
                next = GameMode.ADVENTURE;
            } else if (cur == GameMode.ADVENTURE) {
                next = GameMode.SPECTATOR;
            } else {
                next = GameMode.SURVIVAL;
            }
            target.setGameMode(next);
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的游戏模式已切换为 " + next.name());
        } else if (action.equals("vanish")) {
            toggleVanish(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的隐身：" + (vanished.contains(target.getUniqueId()) ? "开启" : "关闭"));
        } else if (action.equals("clear")) {
            target.getInventory().clear();
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已清空 " + target.getName() + " 的背包。");
        } else if (action.equals("clearfx")) {
            for (org.bukkit.potion.PotionEffect eff : new ArrayList<org.bukkit.potion.PotionEffect>(target.getActivePotionEffects())) {
                target.removePotionEffect(eff.getType());
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已清除 " + target.getName() + " 身上的全部药水效果。");
        } else if (action.equals("time")) {
            World w = target.getWorld();
            long time = w.getTime() % 24000L;
            if (time >= 13000L && time <= 23000L) {
                w.setTime(1000L);
                actor.sendMessage(PREFIX + ChatColor.GREEN + "已切换为白天。");
            } else {
                w.setTime(13000L);
                actor.sendMessage(PREFIX + ChatColor.GREEN + "已切换为夜晚。");
            }
        } else if (action.equals("weather")) {
            World w = target.getWorld();
            boolean nowStorm = w.hasStorm();
            w.setStorm(!nowStorm);
            w.setThundering(false);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "天气已切换为：" + (!nowStorm ? "雨天" : "晴天"));
        } else if (action.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
        } else if (action.equals("spawn")) {
            Location loc = target.getWorld().getSpawnLocation();
            target.teleport(loc);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已回到世界出生点。");
        } else if (action.equals("kit")) {
            if (!isAdmin(actor) || !isAdmin(target)) {
                actor.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以领取和使用。");
                return;
            }
            giveAdminKit(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已发放管理员神装给 " + target.getName() + "。");
            target.sendMessage(PREFIX + ChatColor.GOLD + "管理员神装已发放到背包（装备 / 工具只附魔对应可用附魔，等级 255，仅管理员可用）。");
        }
    }

    private ItemStack createPromaxTnt(int amount) {
        ItemStack item = new ItemStack(Material.TNT, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.RED + "" + ChatColor.BOLD + "打型TNT");
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "放置后向朝向前方生成 10×10×10 TNT 阵列");
            lore.add(ChatColor.GRAY + "只填充空气方块，不会替换已有建筑");
            lore.add(ChatColor.DARK_RED + "[管理员专用] 只有管理员可以使用");
            meta.setLore(lore);
            try {
                if (TNT_KEY != null) {
                    meta.getPersistentDataContainer().set(TNT_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
                }
            } catch (Throwable ignored) {
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createThrowTnt(int amount) {
        ItemStack item = new ItemStack(Material.GUNPOWDER, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + "可投掷TNT");
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "拿在手里右键，朝视线方向连续投出 10 个点燃的 TNT");
            lore.add(ChatColor.GRAY + "爆炸威力大并且会引燃周围");
            lore.add(ChatColor.DARK_RED + "[管理员专用] 只有管理员可以使用");
            meta.setLore(lore);
            try {
                if (THROW_TNT_KEY != null) {
                    meta.getPersistentDataContainer().set(THROW_TNT_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
                }
            } catch (Throwable ignored) {
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private static boolean isPromaxTnt(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        try {
            if (TNT_KEY != null && meta.getPersistentDataContainer().has(TNT_KEY, PersistentDataType.BYTE)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (meta.hasDisplayName()) {
                String dn = ChatColor.stripColor(meta.getDisplayName());
                if (dn != null && dn.contains("打型TNT")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isThrowTnt(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        try {
            if (THROW_TNT_KEY != null && meta.getPersistentDataContainer().has(THROW_TNT_KEY, PersistentDataType.BYTE)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (meta.hasDisplayName()) {
                String dn = ChatColor.stripColor(meta.getDisplayName());
                if (dn != null && dn.contains("可投掷TNT")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @EventHandler(ignoreCancelled = false)
    public void onPromaxTntPlace(BlockPlaceEvent e) {
        ItemStack item = e.getItemInHand();
        if (!isPromaxTnt(item)) {
            return;
        }
        Player p = e.getPlayer();
        e.setCancelled(true);
        if (!isAdmin(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "打型TNT只有管理员可以使用。");
            stripAdminKit(p, true);
            return;
        }
        if (!e.canBuild()) {
            p.sendMessage(PREFIX + ChatColor.RED + "这里不能放置方块。");
            return;
        }
        spawnPromaxTnt(p, e.getBlockPlaced().getLocation());
    }

    private void spawnPromaxTnt(Player p, Location blockLoc) {
        World w = blockLoc.getWorld();
        if (w == null) {
            return;
        }
        Vector fwd = p.getEyeLocation().getDirection().clone();
        fwd.setY(0.0D);
        if (fwd.lengthSquared() < 1.0E-6D) {
            double yaw = Math.toRadians(p.getLocation().getYaw());
            fwd = new Vector(-Math.sin(yaw), 0.0D, Math.cos(yaw));
        }
        fwd.normalize();
        Vector right = fwd.clone().crossProduct(new Vector(0.0D, 1.0D, 0.0D));
        if (right.lengthSquared() < 1.0E-6D) {
            right = new Vector(1.0D, 0.0D, 0.0D);
        }
        right.normalize();
        int cx = blockLoc.getBlockX();
        int cy = blockLoc.getBlockY();
        int cz = blockLoc.getBlockZ();
        int placed = 0;
        int minY = 0;
        int maxY = 320;
        try {
            minY = w.getMinHeight();
            maxY = w.getMaxHeight();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < 10; i++) {
            for (int j = -4; j <= 5; j++) {
                for (int k = -4; k <= 5; k++) {
                    int x = cx + (int) Math.round(fwd.getX() * i + right.getX() * j);
                    int y = cy + k;
                    int z = cz + (int) Math.round(fwd.getZ() * i + right.getZ() * j);
                    if (y < minY || y >= maxY) {
                        continue;
                    }
                    Block b = w.getBlockAt(x, y, z);
                    Material type = b.getType();
                    if (type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR) {
                        b.setType(Material.TNT);
                        placed++;
                    }
                }
            }
        }
        p.sendMessage(PREFIX + ChatColor.GREEN + "打型TNT已生成：前方 10×10×10 TNT 阵列（填充 " + placed + " 个 TNT）。");
    }

    @EventHandler(ignoreCancelled = false)
    public void onThrowTntInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (!isThrowTnt(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();
        e.setCancelled(true);
        if (!isAdmin(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "可投掷TNT只有管理员可以使用。");
            stripAdminKit(p, true);
            return;
        }
        throwAdminTnt(p);
    }

    private void throwAdminTnt(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().clone();
        if (dir.lengthSquared() < 1.0E-6D) {
            return;
        }
        dir.normalize();
        World w = p.getWorld();
        for (int i = 0; i < 10; i++) {
            try {
                TNTPrimed tnt = w.spawn(eye.clone().add(dir.clone().multiply(0.6D)), TNTPrimed.class);
                Vector v = dir.clone().add(new Vector(
                        (random.nextDouble() - 0.5D) * 1.6D,
                        (random.nextDouble() - 0.5D) * 0.6D,
                        (random.nextDouble() - 0.5D) * 1.6D));
                if (v.lengthSquared() < 1.0E-4D) {
                    v = dir.clone();
                }
                tnt.setVelocity(v.normalize().multiply(1.5D));
                tnt.setFuseTicks(30);
                try {
                    tnt.setYield(4.0F);
                } catch (Throwable ignored) {
                }
                try {
                    tnt.setIsIncendiary(true);
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }
        p.sendMessage(PREFIX + ChatColor.GOLD + "已朝视线方向投出 10 个可投掷TNT。");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    @SuppressWarnings("deprecation")
    public void onChunkInputChat(AsyncPlayerChatEvent e) {
        final Player p = e.getPlayer();
        final World world = pendingChunkInput.remove(p.getUniqueId());
        if (world == null) {
            return;
        }
        e.setCancelled(true);
        final String raw = e.getMessage();
        Bukkit.getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                if (!p.isOnline()) {
                    return;
                }
                String msg = raw == null ? "" : raw.trim();
                if (msg.equalsIgnoreCase("cancel") || msg.equals("取消")) {
                    p.sendMessage(PREFIX + ChatColor.YELLOW + "已取消区块重置。");
                    return;
                }
                String cleaned = msg.replace(',', ' ').replace('，', ' ').replace('　', ' ').trim();
                String[] parts = cleaned.length() == 0 ? new String[0] : cleaned.split("\\s+");
                int cx;
                int cz;
                try {
                    if (parts.length == 2) {
                        cx = Integer.parseInt(parts[0]);
                        cz = Integer.parseInt(parts[1]);
                    } else if (parts.length == 3) {
                        int bx = Integer.parseInt(parts[0]);
                        Integer.parseInt(parts[1]);
                        int bz = Integer.parseInt(parts[2]);
                        cx = bx >> 4;
                        cz = bz >> 4;
                    } else {
                        throw new NumberFormatException("bad length");
                    }
                } catch (Throwable t) {
                    p.sendMessage(PREFIX + ChatColor.RED + "坐标格式错误：请输入 区块X 区块Z，或 方块X 方块Y 方块Z；取消请输入 cancel。");
                    return;
                }
                startChunkReset(p, world, cx, cz);
            }
        });
    }

    @EventHandler
    public void onChunkInputQuit(PlayerQuitEvent e) {
        pendingChunkInput.remove(e.getPlayer().getUniqueId());
        pendingChunkConfirm.remove(e.getPlayer().getUniqueId());
    }

    private void startChunkReset(Player admin, World world, int cx, int cz) {
        if (admin != null && !isAdmin(admin)) {
            admin.sendMessage(PREFIX + ChatColor.RED + "只有管理员可以重置区块。");
            return;
        }
        if (world == null) {
            return;
        }
        new ChunkResetJob(admin, world, cx, cz).start();
    }

    private void notifyAdmin(Player admin, String msg) {
        if (admin != null && admin.isOnline()) {
            admin.sendMessage(PREFIX + msg);
        } else {
            getLogger().info(ChatColor.stripColor(msg));
        }
    }

    private static Object invokeNoArg(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Method m = target.getClass().getMethod(name);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object getFieldUp(Object target, String name) {
        if (target == null) {
            return null;
        }
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static boolean clearRegionStorage(Object storage, Class<?> cpCls, Object cp) {
        if (storage == null) {
            return false;
        }
        try {
            Object regionFile = null;
            for (Method m : storage.getClass().getMethods()) {
                if (!m.getName().equals("getRegionFile")) {
                    continue;
                }
                Class<?>[] pts = m.getParameterTypes();
                if (pts.length < 1 || pts[0] != cpCls) {
                    continue;
                }
                m.setAccessible(true);
                if (pts.length == 1) {
                    regionFile = m.invoke(storage, cp);
                } else if (pts.length == 2) {
                    regionFile = m.invoke(storage, cp, Boolean.TRUE);
                } else {
                    regionFile = m.invoke(storage, cp, Boolean.TRUE, Boolean.TRUE);
                }
                break;
            }
            if (regionFile == null) {
                return false;
            }
            Method clear = regionFile.getClass().getMethod("clear", cpCls);
            clear.setAccessible(true);
            clear.invoke(regionFile, cp);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean clearControllerStorage(Object handle, String methodName, Class<?> cpCls, Object cp) {
        Object controller = invokeNoArg(handle, methodName);
        if (controller == null) {
            return false;
        }
        Object cache = invokeNoArg(controller, "getCache");
        return clearRegionStorage(cache, cpCls, cp);
    }

    private boolean clearChunkData(World world, int cx, int cz) {
        try {
            Object handle = world.getClass().getMethod("getHandle").invoke(world);
            Class<?> cpCls = Class.forName("net.minecraft.world.level.ChunkPos");
            Object cp = cpCls.getConstructor(int.class, int.class).newInstance(cx, cz);
            boolean modern = invokeNoArg(handle, "moonrise$getChunkDataController") != null;
            boolean chunkOk = false;
            boolean entityOk = false;
            boolean poiOk = false;
            if (modern) {
                chunkOk = clearControllerStorage(handle, "moonrise$getChunkDataController", cpCls, cp);
                entityOk = clearControllerStorage(handle, "moonrise$getEntityChunkDataController", cpCls, cp);
                poiOk = clearControllerStorage(handle, "moonrise$getPoiChunkDataController", cpCls, cp);
            } else {
                Object source = invokeNoArg(handle, "getChunkSource");
                Object chunkMap = getFieldUp(source, "chunkMap");
                chunkOk = clearRegionStorage(getFieldUp(chunkMap, "regionFileCache"), cpCls, cp);
                entityOk = clearRegionStorage(getFieldUp(handle, "entityStorage"), cpCls, cp);
                Object poiController = getFieldUp(handle, "poiDataControllerNew");
                poiOk = clearRegionStorage(invokeNoArg(poiController, "getCache"), cpCls, cp);
            }
            if (!entityOk) {
                entityOk = clearRegionStorage(getFieldUp(handle, "entityStorage"), cpCls, cp);
            }
            if (!poiOk) {
                Object poiController = getFieldUp(handle, "poiDataControllerNew");
                poiOk = clearRegionStorage(invokeNoArg(poiController, "getCache"), cpCls, cp);
            }
            getLogger().info("区块存储清理：区块=" + chunkOk + " 实体=" + entityOk + " POI=" + poiOk);
            return chunkOk;
        } catch (Throwable t) {
            getLogger().warning("清理区块存储失败：" + t);
            return false;
        }
    }

    private static Object getChunkHolderManager(World world) {
        try {
            Object handle = world.getClass().getMethod("getHandle").invoke(world);
            Object scheduler = invokeNoArg(handle, "moonrise$getChunkTaskScheduler");
            if (scheduler == null) {
                return null;
            }
            return getFieldUp(scheduler, "chunkHolderManager");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void drainUnload(World world, int cx, int cz) {
        try {
            Object manager = getChunkHolderManager(world);
            if (manager != null) {
                try {
                    manager.getClass().getMethod("processUnloads").invoke(manager);
                } catch (Throwable ignored) {
                }
            }
            Object handle = world.getClass().getMethod("getHandle").invoke(world);
            Object source = invokeNoArg(handle, "getChunkSource");
            if (source != null) {
                try {
                    source.getClass().getMethod("purgeUnload").invoke(source);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isChunkHolderGone(World world, int cx, int cz) {
        try {
            Object manager = getChunkHolderManager(world);
            if (manager != null) {
                Object holder = manager.getClass().getMethod("getChunkHolder", int.class, int.class)
                        .invoke(manager, Integer.valueOf(cx), Integer.valueOf(cz));
                if (holder != null) {
                    return false;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return !world.isChunkLoaded(cx, cz);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private boolean tryRegenerateChunk(World world, int cx, int cz) {
        try {
            Method m = world.getClass().getMethod("regenerateChunk", int.class, int.class);
            m.setAccessible(true);
            m.invoke(world, Integer.valueOf(cx), Integer.valueOf(cz));
            return true;
        } catch (Throwable t) {
            getLogger().warning("服务端 regenerateChunk 不可用：" + t);
            return false;
        }
    }

    private class ChunkResetJob {
        private final Player admin;
        private final World world;
        private final int cx;
        private final int cz;
        private final String busyKey;
        private final Map<UUID, Location> displaced = new HashMap<UUID, Location>();
        private boolean prevKeepSpawn = true;
        private boolean keepSpawnChanged = false;

        ChunkResetJob(Player admin, World world, int cx, int cz) {
            this.admin = admin;
            this.world = world;
            this.cx = cx;
            this.cz = cz;
            this.busyKey = world.getName() + ":" + cx + "," + cz;
        }

        void start() {
            if (!chunkResetBusy.add(busyKey)) {
                notifyAdmin(admin, ChatColor.RED + "这个区块正在重置中，请稍候。");
                return;
            }
            getLogger().info("区块重置开始：" + busyKey);
            prevKeepSpawn = world.getKeepSpawnInMemory();
            int radiusChunks = Bukkit.getViewDistance() + 3;
            boolean needMove = false;
            for (Player p : world.getPlayers()) {
                int pcx = p.getLocation().getBlockX() >> 4;
                int pcz = p.getLocation().getBlockZ() >> 4;
                if (Math.abs(pcx - cx) <= radiusChunks && Math.abs(pcz - cz) <= radiusChunks) {
                    needMove = true;
                    break;
                }
            }
            if (world.isChunkLoaded(cx, cz) || needMove) {
                if (prevKeepSpawn) {
                    try {
                        world.setKeepSpawnInMemory(false);
                        keepSpawnChanged = true;
                    } catch (Throwable ignored) {
                    }
                }
                if (needMove) {
                    Location temp = chooseTempLocation(world, cx, cz);
                    if (temp != null) {
                        for (Player p : world.getPlayers()) {
                            int pcx = p.getLocation().getBlockX() >> 4;
                            int pcz = p.getLocation().getBlockZ() >> 4;
                            if (Math.abs(pcx - cx) <= radiusChunks && Math.abs(pcz - cz) <= radiusChunks) {
                                displaced.put(p.getUniqueId(), p.getLocation().clone());
                                try {
                                    p.teleport(temp, PlayerTeleportEvent.TeleportCause.PLUGIN);
                                } catch (Throwable ignored) {
                                }
                                p.sendMessage(PREFIX + ChatColor.YELLOW + "管理员正在重置区块 (" + cx + ", " + cz + ")，已暂时将你传送到安全位置，完成后会自动返回。");
                            }
                        }
                    }
                }
            }
            waitForUnload();
        }

        private Location chooseTempLocation(World w, int cx, int cz) {
            int need = Bukkit.getViewDistance() + 3;
            try {
                for (Chunk ch : w.getLoadedChunks()) {
                    if (Math.abs(ch.getX() - cx) <= need && Math.abs(ch.getZ() - cz) <= need) {
                        continue;
                    }
                    int x = ch.getX() * 16 + 8;
                    int z = ch.getZ() * 16 + 8;
                    int y = w.getHighestBlockYAt(x, z) + 2;
                    Location out = new Location(w, x + 0.5D, y, z + 0.5D);
                    if (w.getWorldBorder().isInside(out)) {
                        return out;
                    }
                }
            } catch (Throwable ignored) {
            }
            Location spawn = w.getSpawnLocation();
            if (spawn != null) {
                int scx = spawn.getBlockX() >> 4;
                int scz = spawn.getBlockZ() >> 4;
                if (Math.abs(scx - cx) > need || Math.abs(scz - cz) > need) {
                    int y = w.getHighestBlockYAt(spawn.getBlockX(), spawn.getBlockZ()) + 2;
                    Location out = new Location(w, spawn.getBlockX() + 0.5D, y, spawn.getBlockZ() + 0.5D);
                    if (w.getWorldBorder().isInside(out)) {
                        return out;
                    }
                }
            }
            return null;
        }

        private void waitForUnload() {
            new BukkitRunnable() {
                private int ticks = 0;
                private int settleTicks = -1;

                @Override
                public void run() {
                    if (settleTicks < 0) {
                        if (ticks % 5 == 0) {
                            try {
                                world.unloadChunkRequest(cx, cz);
                            } catch (Throwable ignored) {
                            }
                            drainUnload(world, cx, cz);
                        }
                        if (isChunkHolderGone(world, cx, cz)) {
                            settleTicks = 0;
                            return;
                        }
                        ticks += 5;
                        if (ticks >= 300) {
                            cancel();
                            fail("区块仍被占用（可能有玩家或插件保持加载），已恢复玩家位置，请稍后重试。");
                        }
                    } else {
                        settleTicks += 5;
                        try {
                            drainUnload(world, cx, cz);
                        } catch (Throwable ignored) {
                        }
                        if (settleTicks >= 15) {
                            cancel();
                            finishReset();
                        }
                    }
                }
            }.runTaskTimer(PythonMCAdminKit.this, 1L, 5L);
        }

        private void finishReset() {
            boolean ok = clearChunkData(world, cx, cz);
            if (!ok) {
                getLogger().warning("区块存储清理失败，尝试使用服务端 regenerateChunk：" + busyKey);
                try {
                    world.loadChunk(cx, cz);
                } catch (Throwable ignored) {
                }
                ok = tryRegenerateChunk(world, cx, cz);
            }
            if (!ok) {
                fail("当前服务端不支持安全重置该区块，重置失败，已恢复玩家位置。");
                return;
            }
            try {
                world.loadChunk(cx, cz);
                world.getChunkAt(cx, cz);
            } catch (Throwable t) {
                getLogger().warning("区块重置后加载失败：" + t);
                fail("区块重新生成失败：" + t.getMessage());
                return;
            }
            new BukkitRunnable() {
                @Override
                public void run() {
                    restoreKeepSpawn();
                    restorePlayers(true);
                    getLogger().info("区块重置完成：" + busyKey);
                    notifyAdmin(admin, ChatColor.GREEN + "区块 (" + cx + ", " + cz + ") 已重置并重新生成。");
                    chunkResetBusy.remove(busyKey);
                }
            }.runTask(PythonMCAdminKit.this);
        }

        private void restoreKeepSpawn() {
            if (keepSpawnChanged) {
                keepSpawnChanged = false;
                try {
                    world.setKeepSpawnInMemory(prevKeepSpawn);
                } catch (Throwable ignored) {
                }
            }
        }

        private void fail(String msg) {
            restoreKeepSpawn();
            restorePlayers(false);
            getLogger().warning("区块重置失败：" + busyKey + " - " + ChatColor.stripColor(msg));
            notifyAdmin(admin, ChatColor.RED + msg);
            chunkResetBusy.remove(busyKey);
        }

        private void restorePlayers(boolean success) {
            for (Map.Entry<UUID, Location> en : displaced.entrySet()) {
                Player p = Bukkit.getPlayer(en.getKey());
                if (p == null || !p.isOnline()) {
                    continue;
                }
                Location orig = en.getValue();
                Location dest = orig.clone();
                if (success) {
                    try {
                        Block feet = dest.getBlock();
                        Block head = dest.clone().add(0.0D, 1.0D, 0.0D).getBlock();
                        if (!feet.isPassable() || !head.isPassable()) {
                            int top = world.getHighestBlockYAt(dest.getBlockX(), dest.getBlockZ()) + 1;
                            dest = new Location(world, dest.getBlockX() + 0.5D, top, dest.getBlockZ() + 0.5D, dest.getYaw(), dest.getPitch());
                        }
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    p.teleport(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
                } catch (Throwable ignored) {
                }
                if (success) {
                    p.sendMessage(PREFIX + ChatColor.GREEN + "区块重置完成，已恢复你的位置。");
                } else {
                    p.sendMessage(PREFIX + ChatColor.RED + "区块重置未完成，已恢复你的位置。");
                }
            }
            displaced.clear();
        }
    }

    private static boolean isAdmin(Player p) {
        if (p == null) {
            return false;
        }
        return p.isOp() || p.hasPermission("pythonmc.admin");
    }

    private static boolean isAdminKit(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        try {
            if (KIT_KEY != null) {
                PersistentDataContainer pdc = meta.getPersistentDataContainer();
                if (pdc.has(KIT_KEY, PersistentDataType.BYTE)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (meta.hasDisplayName()) {
                String dn = ChatColor.stripColor(meta.getDisplayName());
                if (dn != null && dn.contains("管理员神")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            List<String> lore = meta.getLore();
            if (lore != null) {
                for (String line : lore) {
                    if (line == null) {
                        continue;
                    }
                    String plain = ChatColor.stripColor(line);
                    if (plain != null && plain.contains("[管理员专用]")) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean canUseEnchant(ItemStack item, Enchantment ench) {
        if (item == null || ench == null) {
            return false;
        }
        try {
            if (item.getType().name().endsWith("_SWORD") && ench.equals(Enchantment.KNOCKBACK)) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (ench.canEnchantItem(item)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (ench.equals(Enchantment.MENDING) && item.getType().getMaxDurability() > 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void markAdminKit(ItemStack item, boolean applyEnchants) {
        if (item == null || item.getType() == Material.AIR) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            try {
                if (KIT_KEY != null) {
                    meta.getPersistentDataContainer().set(KIT_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
                }
            } catch (Throwable ignored) {
            }
            List<String> lore = new ArrayList<String>();
            try {
                if (meta.hasLore() && meta.getLore() != null) {
                    lore.addAll(meta.getLore());
                }
            } catch (Throwable ignored) {
            }
            lore.add(ChatColor.DARK_RED + "[管理员专用] 只有管理员可以使用");
            if (applyEnchants) {
                lore.add(ChatColor.LIGHT_PURPLE + "只附魔本装备可用附魔，等级：" + ADMIN_ENCHANT_LEVEL);
                try {
                    for (Enchantment e : Enchantment.values()) {
                        if (!canUseEnchant(item, e)) {
                            continue;
                        }
                        try {
                            meta.addEnchant(e, ADMIN_ENCHANT_LEVEL, true);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            try {
                meta.setLore(lore);
            } catch (Throwable ignored) {
            }
            item.setItemMeta(meta);
        }
        if (applyEnchants) {
            try {
                for (Enchantment e : Enchantment.values()) {
                    if (!canUseEnchant(item, e)) {
                        continue;
                    }
                    try {
                        if (!item.containsEnchantment(e) || item.getEnchantmentLevel(e) != ADMIN_ENCHANT_LEVEL) {
                            item.addUnsafeEnchantment(e, ADMIN_ENCHANT_LEVEL);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private ItemStack kitItem(String fallbackId, String name, boolean unbreakable) {
        ItemStack item = icon(fallbackId, fallbackId);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (unbreakable) {
                try {
                    meta.setUnbreakable(true);
                } catch (Throwable ignored) {
                }
            }
            item.setItemMeta(meta);
        }
        markAdminKit(item, true);
        return item;
    }

    private ItemStack kitSupply(ItemStack item) {
        if (item == null) {
            return null;
        }
        markAdminKit(item, false);
        return item;
    }

    private static void giveKitItem(Player p, ItemStack item) {
        if (p == null || item == null) {
            return;
        }
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(item);
        for (ItemStack it : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), it);
        }
    }

    private void giveAdminKit(Player p) {
        if (p == null) {
            return;
        }
        if (!isAdmin(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用。");
            return;
        }
        giveKitItem(p, kitItem("NETHERITE_HELMET", ChatColor.RED + "管理员神盔", true));
        giveKitItem(p, kitItem("NETHERITE_CHESTPLATE", ChatColor.RED + "管理员神甲", true));
        giveKitItem(p, kitItem("NETHERITE_LEGGINGS", ChatColor.RED + "管理员神腿", true));
        giveKitItem(p, kitItem("NETHERITE_BOOTS", ChatColor.RED + "管理员神靴", true));
        giveKitItem(p, kitItem("NETHERITE_SWORD", ChatColor.RED + "" + ChatColor.BOLD + "管理员神剑", true));
        giveKitItem(p, kitItem("NETHERITE_PICKAXE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神镐", true));
        giveKitItem(p, kitItem("NETHERITE_AXE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神斧", true));
        giveKitItem(p, kitItem("NETHERITE_SHOVEL", ChatColor.RED + "" + ChatColor.BOLD + "管理员神铲", true));
        giveKitItem(p, kitItem("NETHERITE_HOE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神锄", true));
        giveKitItem(p, kitItem("BOW", ChatColor.RED + "" + ChatColor.BOLD + "管理员神弓", true));
        giveKitItem(p, kitItem("CROSSBOW", ChatColor.RED + "" + ChatColor.BOLD + "管理员神弩", true));
        giveKitItem(p, kitSupply(new ItemStack(icon("GOLDEN_APPLE", "GOLDEN_APPLE").getType(), 16)));
        giveKitItem(p, kitSupply(new ItemStack(icon("ENDER_PEARL", "ENDER_PEARL").getType(), 16)));
        giveKitItem(p, kitSupply(new ItemStack(icon("TOTEM_OF_UNDYING", "TOTEM_OF_UNDYING", "GOLDEN_APPLE").getType(), 2)));
        giveKitItem(p, kitSupply(new ItemStack(icon("COOKED_BEEF", "COOKED_BEEF", "BREAD").getType(), 64)));
    }

    private static void stripAdminKit(Player p, boolean notify) {
        if (p == null || isAdmin(p)) {
            return;
        }
        boolean removed = false;
        try {
            PlayerInventory inv = p.getInventory();
            ItemStack[] contents = inv.getContents();
            for (int i = 0; i < contents.length; i++) {
                if (isAdminKit(contents[i])) {
                    inv.setItem(i, null);
                    removed = true;
                }
            }
            if (isAdminKit(p.getItemOnCursor())) {
                p.setItemOnCursor(null);
                removed = true;
            }
        } catch (Throwable ignored) {
        }
        if (removed && notify) {
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用，已自动收回。");
        }
    }

    private static boolean guardNonAdminKit(Player p) {
        if (p == null || isAdmin(p)) {
            return false;
        }
        boolean has = false;
        try {
            ItemStack[] contents = p.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                if (isAdminKit(contents[i])) {
                    has = true;
                    break;
                }
            }
            if (!has && isAdminKit(p.getItemOnCursor())) {
                has = true;
            }
        } catch (Throwable ignored) {
        }
        if (has) {
            stripAdminKit(p, true);
        }
        return has;
    }

    @EventHandler
    public void onKitJoin(PlayerJoinEvent e) {
        stripAdminKit(e.getPlayer(), false);
    }

    @EventHandler
    public void onKitPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem().getItemStack())) {
            e.setCancelled(true);
            e.getItem().remove();
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用，无法拾取。");
        }
    }

    @EventHandler
    public void onKitHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(p.getInventory().getItem(e.getNewSlot()))) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem()) || isAdminKit(p.getInventory().getItemInMainHand())
                || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitAttack(EntityDamageByEntityEvent e) {
        Player p = null;
        if (e.getDamager() instanceof Player) {
            p = (Player) e.getDamager();
        } else if (e.getDamager() instanceof Projectile) {
            Object shooter = ((Projectile) e.getDamager()).getShooter();
            if (shooter instanceof Player) {
                p = (Player) shooter;
            }
        }
        if (p == null || isAdmin(p)) {
            return;
        }
        if (isAdminKit(p.getInventory().getItemInMainHand()) || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getBow()) || isAdminKit(p.getInventory().getItemInMainHand())
                || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (isAdmin(p)) {
            return;
        }
        boolean bad = isAdminKit(e.getCurrentItem()) || isAdminKit(e.getCursor());
        if (!bad) {
            return;
        }
        e.setCancelled(true);
        try {
            if (isAdminKit(e.getCursor())) {
                e.setCursor(null);
            }
        } catch (Throwable ignored) {
        }
        stripAdminKit(p, true);
    }

    private void heal(Player p) {
        p.setHealth(p.getMaxHealth());
        p.setFoodLevel(20);
        p.setSaturation(20.0F);
        p.setFireTicks(0);
    }

    private void toggleVanish(Player p) {
        UUID id = p.getUniqueId();
        if (vanished.contains(id)) {
            vanished.remove(id);
            showToAll(p);
            p.setCollidable(true);
        } else {
            vanished.add(id);
            hideFromAll(p);
            p.setCollidable(false);
        }
    }

    private Player resolveTarget(CommandSender sender, String[] args, int index) {
        if (args.length > index) {
            Player t = Bukkit.getPlayerExact(args[index]);
            if (t == null) {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.getName().equalsIgnoreCase(args[index])) {
                        t = o;
                        break;
                    }
                }
            }
            if (t == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "找不到在线玩家：" + args[index]);
            }
            return t;
        }
        if (sender instanceof Player) {
            return (Player) sender;
        }
        sender.sendMessage(PREFIX + ChatColor.RED + "控制台使用时需要指定玩家名。");
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.admin")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用管理员工具箱。");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("menu") || args[0].equalsIgnoreCase("gui")) {
            if (!(sender instanceof Player)) {
                sendHelp(sender);
                return true;
            }
            ((Player) sender).openInventory(createGui((Player) sender));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("help")) {
            sendHelp(sender);
            return true;
        }
        if (sub.equals("heal")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                heal(t);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已治疗并喂饱 " + t.getName() + "。");
            }
            return true;
        }
        if (sub.equals("feed")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                t.setFoodLevel(20);
                t.setSaturation(20.0F);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已喂饱 " + t.getName() + "。");
            }
            return true;
        }
        if (sub.equals("fly")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                runAction(sender instanceof Player ? (Player) sender : t, "fly", t);
            }
            return true;
        }
        if (sub.equals("god")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                runAction(sender instanceof Player ? (Player) sender : t, "god", t);
            }
            return true;
        }
        if (sub.equals("vanish")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以使用隐身。");
                return true;
            }
            Player p = (Player) sender;
            toggleVanish(p);
            p.sendMessage(PREFIX + ChatColor.GREEN + "隐身已" + (vanished.contains(p.getUniqueId()) ? "开启" : "关闭") + "。");
            return true;
        }
        if (sub.equals("day") || sub.equals("night")) {
            World w = sender instanceof Player ? ((Player) sender).getWorld() : Bukkit.getWorlds().get(0);
            w.setTime(sub.equals("day") ? 1000L : 13000L);
            sender.sendMessage(PREFIX + ChatColor.GREEN + "时间已设置为：" + (sub.equals("day") ? "白天" : "夜晚"));
            return true;
        }
        if (sub.equals("sun") || sub.equals("rain") || sub.equals("thunder")) {
            World w = sender instanceof Player ? ((Player) sender).getWorld() : Bukkit.getWorlds().get(0);
            if (sub.equals("sun")) {
                w.setStorm(false);
                w.setThundering(false);
            } else if (sub.equals("rain")) {
                w.setStorm(true);
                w.setThundering(false);
            } else {
                w.setStorm(true);
                w.setThundering(true);
            }
            sender.sendMessage(PREFIX + ChatColor.GREEN + "天气已切换到：" + sub);
            return true;
        }
        if (sub.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
            return true;
        }
        if (sub.equals("kit")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                if (!isAdmin(t)) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "管理员神装只能发给管理员，普通玩家无法领取和使用。");
                    return true;
                }
                giveAdminKit(t);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已发放管理员神装给 " + t.getName() + "。");
                t.sendMessage(PREFIX + ChatColor.GOLD + "管理员神装已发放到背包（装备 / 工具只附魔对应可用附魔，等级 255，仅管理员可用）。");
            }
            return true;
        }
        if (sub.equals("tnt")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                if (!isAdmin(t)) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "打型TNT只有管理员可以领取和使用。");
                    return true;
                }
                giveKitItem(t, createPromaxTnt(64));
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已发放打型TNT给 " + t.getName() + "。");
                t.sendMessage(PREFIX + ChatColor.GOLD + "打型TNT已发放到背包：放到地上即可向前生成 10×10×10 TNT 阵列。");
            }
            return true;
        }
        if (sub.equals("throwtnt")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                if (!isAdmin(t)) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "可投掷TNT只有管理员可以领取和使用。");
                    return true;
                }
                giveKitItem(t, createThrowTnt(64));
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已发放可投掷TNT给 " + t.getName() + "。");
                t.sendMessage(PREFIX + ChatColor.GOLD + "可投掷TNT已发放到背包：拿在手里右键即可朝视线方向投掷。");
            }
            return true;
        }
        if (sub.equals("resetchunk")) {
            World w = sender instanceof Player ? ((Player) sender).getWorld() : Bukkit.getWorlds().get(0);
            int cx;
            int cz;
            if (args.length >= 3) {
                try {
                    cx = Integer.parseInt(args[1]);
                    cz = Integer.parseInt(args[2]);
                } catch (Throwable t) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "用法：/staff resetchunk <区块X> <区块Z>");
                    return true;
                }
            } else if (sender instanceof Player) {
                Location loc = ((Player) sender).getLocation();
                cx = loc.getBlockX() >> 4;
                cz = loc.getBlockZ() >> 4;
            } else {
                sender.sendMessage(PREFIX + ChatColor.RED + "用法：/staff resetchunk <区块X> <区块Z>");
                return true;
            }
            startChunkReset(sender instanceof Player ? (Player) sender : null, w, cx, cz);
            return true;
        }
        if (sub.equals("whois")) {
            Player t = resolveTarget(sender, args, 1);
            if (t == null) {
                return true;
            }
            Location loc = t.getLocation();
            sender.sendMessage(PREFIX + ChatColor.GOLD + "玩家信息：" + ChatColor.WHITE + t.getName());
            sender.sendMessage(ChatColor.GRAY + "  UUID：" + t.getUniqueId());
            sender.sendMessage(ChatColor.GRAY + "  游戏模式：" + t.getGameMode().name() + "   OP：" + (t.isOp() ? "是" : "否"));
            sender.sendMessage(ChatColor.GRAY + "  生命：" + String.format("%.1f", t.getHealth()) + "/" + String.format("%.1f", t.getMaxHealth())
                    + "  饥饿：" + t.getFoodLevel() + "  等级：" + t.getLevel());
            sender.sendMessage(ChatColor.GRAY + "  位置：" + loc.getWorld().getName() + " (" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")");
            sender.sendMessage(ChatColor.GRAY + "  延迟：" + t.getPing() + " ms");
            return true;
        }
        if (sub.equals("invsee")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以查看其他玩家的背包。");
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(PREFIX + "用法：/staff invsee <玩家>");
                return true;
            }
            Player t = Bukkit.getPlayerExact(args[1]);
            if (t == null) {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.getName().equalsIgnoreCase(args[1])) {
                        t = o;
                        break;
                    }
                }
            }
            if (t == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "找不到在线玩家：" + args[1]);
                return true;
            }
            ((Player) sender).openInventory(t.getInventory());
            sender.sendMessage(PREFIX + ChatColor.GREEN + "正在查看 " + t.getName() + " 的背包，可直接整理或转移物品。");
            return true;
        }
        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(PREFIX + ChatColor.GOLD + "管理员工具箱命令：");
        sender.sendMessage(ChatColor.GRAY + "/staff" + ChatColor.DARK_GRAY + "  打开管理员菜单");
        sender.sendMessage(ChatColor.GRAY + "/staff heal|feed|fly|god [玩家]");
        sender.sendMessage(ChatColor.GRAY + "/staff vanish" + ChatColor.DARK_GRAY + "  隐身开关");
        sender.sendMessage(ChatColor.GRAY + "/staff whois [玩家]" + ChatColor.DARK_GRAY + "  查看玩家信息");
        sender.sendMessage(ChatColor.GRAY + "/staff invsee <玩家>" + ChatColor.DARK_GRAY + "  查看并整理玩家背包");
        sender.sendMessage(ChatColor.GRAY + "/staff kit [玩家]" + ChatColor.DARK_GRAY + "  发放管理员神装");
        sender.sendMessage(ChatColor.GRAY + "/staff day|night|sun|rain|thunder|save");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"menu", "heal", "feed", "fly", "god", "vanish", "whois", "invsee", "day", "night", "sun", "rain", "thunder", "save", "kit", "tnt", "throwtnt", "resetchunk", "help"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ENGLISH);
            if (sub.equals("heal") || sub.equals("feed") || sub.equals("fly") || sub.equals("god")
                    || sub.equals("whois") || sub.equals("invsee") || sub.equals("kit")
                    || sub.equals("tnt") || sub.equals("throwtnt")) {
                String pre = args[1].toLowerCase(Locale.ENGLISH);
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
