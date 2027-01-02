package cn.pymc.terrain;

import cn.pymc.compat.PyMCMenu;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

/**
 * PythonMC 快速地形：管理员用命令快速生成平台、墙、立方体、球体、柱子和树，并支持撤销。
 */
public class PythonMCTerrain extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.AQUA + "[快速地形] " + ChatColor.RESET;
    private static final int MAX_VOLUME = 20000;
    private static final int BLOCKS_PER_TICK = 700;

    private final Map<UUID, Deque<List<BlockState>>> undoStacks = new HashMap<UUID, Deque<List<BlockState>>>();

    private static class Pos {
        final int x;
        final int y;
        final int z;

        Pos(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public int hashCode() {
            int h = x;
            h = 31 * h + y;
            h = 31 * h + z;
            return h;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Pos)) {
                return false;
            }
            Pos p = (Pos) o;
            return p.x == x && p.y == y && p.z == z;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("terrain") != null) {
            getCommand("terrain").setExecutor(this);
            getCommand("terrain").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("快速地形已加载：/terrain");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.terrain")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用快速地形。");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请在游戏内由玩家使用 /terrain 命令。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length == 0) {
            openGui(p);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("help")) {
            showHelp(p);
            return true;
        }
        if (sub.equals("undo")) {
            undo(p);
            return true;
        }
        if (sub.equals("tree")) {
            int height = args.length >= 2 ? parseInt(args[1], 5) : 5;
            if (height < 3 || height > 16) {
                p.sendMessage(PREFIX + ChatColor.RED + "树的高度范围为 3 ~ 16。");
                return true;
            }
            buildTree(p, height);
            return true;
        }
        if (sub.equals("clear")) {
            int radius = args.length >= 2 ? parseInt(args[1], 3) : 3;
            int height = args.length >= 3 ? parseInt(args[2], 6) : 6;
            if (radius < 1 || radius > 32 || height < 1 || height > 64) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain clear <半径 1-32> [高度 1-64]");
                return true;
            }
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = p.getLocation().getBlockX();
            int by = p.getLocation().getBlockY();
            int bz = p.getLocation().getBlockZ();
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > radius * radius) {
                        continue;
                    }
                    for (int dy = -1; dy < height; dy++) {
                        changes.put(new Pos(bx + dx, by + dy, bz + dz), Material.AIR);
                    }
                }
            }
            startOperation(p, changes, "清理区域");
            return true;
        }
        if (sub.equals("platform") || sub.equals("floor")) {
            if (args.length < 3) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain " + sub + " <方块|hand> <半径>");
                return true;
            }
            Material mat = parseBlock(p, args[1]);
            if (mat == null) {
                return true;
            }
            int radius = parseInt(args[2], -1);
            if (radius < 1 || radius > 64) {
                p.sendMessage(PREFIX + ChatColor.RED + "半径范围为 1 ~ 64。");
                return true;
            }
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = p.getLocation().getBlockX();
            int by = p.getLocation().getBlockY() - 1;
            int bz = p.getLocation().getBlockZ();
            if (sub.equals("platform")) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (dx * dx + dz * dz <= radius * radius) {
                            changes.put(new Pos(bx + dx, by, bz + dz), mat);
                        }
                    }
                }
            } else {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        changes.put(new Pos(bx + dx, by, bz + dz), mat);
                    }
                }
            }
            startOperation(p, changes, sub.equals("platform") ? "圆形平台" : "方形地板");
            return true;
        }
        if (sub.equals("cube")) {
            if (args.length < 3) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain cube <方块|hand> <边长 1-40>");
                return true;
            }
            Material mat = parseBlock(p, args[1]);
            if (mat == null) {
                return true;
            }
            int side = parseInt(args[2], -1);
            if (side < 1 || side > 40) {
                p.sendMessage(PREFIX + ChatColor.RED + "边长范围为 1 ~ 40。");
                return true;
            }
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = p.getLocation().getBlockX() - side / 2;
            int by = p.getLocation().getBlockY();
            int bz = p.getLocation().getBlockZ() - side / 2;
            for (int dx = 0; dx < side; dx++) {
                for (int dy = 0; dy < side; dy++) {
                    for (int dz = 0; dz < side; dz++) {
                        changes.put(new Pos(bx + dx, by + dy, bz + dz), mat);
                    }
                }
            }
            startOperation(p, changes, "实心立方体");
            return true;
        }
        if (sub.equals("wall")) {
            if (args.length < 4) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain wall <方块|hand> <长度 1-128> <高度 1-64>");
                return true;
            }
            Material mat = parseBlock(p, args[1]);
            if (mat == null) {
                return true;
            }
            int length = parseInt(args[2], -1);
            int height = parseInt(args[3], -1);
            if (length < 1 || length > 128 || height < 1 || height > 64) {
                p.sendMessage(PREFIX + ChatColor.RED + "长度范围为 1 ~ 128，高度范围为 1 ~ 64。");
                return true;
            }
            Location loc = p.getLocation();
            Vector dir = loc.getDirection();
            double dx = dir.getX();
            double dz = dir.getZ();
            double norm = Math.sqrt(dx * dx + dz * dz);
            if (norm < 0.0001) {
                dx = 0;
                dz = 1;
                norm = 1;
            }
            double px = -dz / norm;
            double pz = dx / norm;
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            for (int i = 0; i < length; i++) {
                double off = i - (length - 1) / 2.0;
                int ox = (int) Math.round(px * off);
                int oz = (int) Math.round(pz * off);
                for (int h = 0; h < height; h++) {
                    changes.put(new Pos(bx + ox, by + h, bz + oz), mat);
                }
            }
            startOperation(p, changes, "墙体");
            return true;
        }
        if (sub.equals("pillar")) {
            if (args.length < 3) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain pillar <方块|hand> <高度 1-128>");
                return true;
            }
            Material mat = parseBlock(p, args[1]);
            if (mat == null) {
                return true;
            }
            int height = parseInt(args[2], -1);
            if (height < 1 || height > 128) {
                p.sendMessage(PREFIX + ChatColor.RED + "高度范围为 1 ~ 128。");
                return true;
            }
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = p.getLocation().getBlockX();
            int by = p.getLocation().getBlockY();
            int bz = p.getLocation().getBlockZ();
            for (int h = 0; h < height; h++) {
                changes.put(new Pos(bx, by + h, bz), mat);
            }
            startOperation(p, changes, "石柱");
            return true;
        }
        if (sub.equals("sphere")) {
            if (args.length < 3) {
                p.sendMessage(PREFIX + ChatColor.RED + "用法：/terrain sphere <方块|hand> <半径 1-30>");
                return true;
            }
            Material mat = parseBlock(p, args[1]);
            if (mat == null) {
                return true;
            }
            int radius = parseInt(args[2], -1);
            if (radius < 1 || radius > 30) {
                p.sendMessage(PREFIX + ChatColor.RED + "半径范围为 1 ~ 30。");
                return true;
            }
            Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
            int bx = p.getLocation().getBlockX();
            int by = p.getLocation().getBlockY() + 1;
            int bz = p.getLocation().getBlockZ();
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (dist <= radius + 0.35 && dist >= radius - 0.65) {
                            changes.put(new Pos(bx + dx, by + dy, bz + dz), mat);
                        }
                    }
                }
            }
            startOperation(p, changes, "空心球体");
            return true;
        }
        showHelp(p);
        return true;
    }

    private static class TerrainHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private ItemStack guiButton(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> list = new ArrayList<String>();
            for (String s : lore) list.add(s);
            meta.setLore(list);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void openGui(Player p) {
        Inventory inv = Bukkit.createInventory(new TerrainHolder(), 54, ChatColor.DARK_GREEN + "✦ 快速地形 · 管理员工具 ✦");
        ItemStack pane = guiButton(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        inv.setItem(4, guiButton(Material.GRASS_BLOCK, ChatColor.GREEN + "" + ChatColor.BOLD + "快速地形",
                ChatColor.GRAY + "点击图标在你脚下快速生成或清理地形",
                ChatColor.GRAY + "每次操作都可撤销，破坏性较大仅管理员可用",
                ChatColor.GRAY + "当前位置：" + p.getLocation().getBlockX() + ", " + p.getLocation().getBlockY() + ", " + p.getLocation().getBlockZ()));
        inv.setItem(10, guiButton(Material.STONE, ChatColor.YELLOW + "圆形平台 · 半径 8", ChatColor.GRAY + "在你脚下生成石头圆台", ChatColor.GREEN + "适合搭建擂台或建筑地基"));
        inv.setItem(12, guiButton(Material.COBBLESTONE, ChatColor.YELLOW + "方形地板 · 半径 8", ChatColor.GRAY + "生成 17×17 圆石地板", ChatColor.GREEN + "适合铺设广场或平台"));
        inv.setItem(14, guiButton(Material.BRICKS, ChatColor.YELLOW + "实心立方体 · 边长 20", ChatColor.GRAY + "生成 20×20×20 石头立方体", ChatColor.RED + "会覆盖已有方块"));
        inv.setItem(16, guiButton(Material.STONE_BRICKS, ChatColor.YELLOW + "城墙 · 长 20 高 8", ChatColor.GRAY + "沿你面朝的方向生成石砖墙", ChatColor.GREEN + "适合快速围出场地"));
        inv.setItem(20, guiButton(Material.QUARTZ_PILLAR, ChatColor.YELLOW + "石柱 · 高 20", ChatColor.GRAY + "在脚下生成 20 格高的石英柱", ChatColor.GREEN + "适合做地标或灯柱"));
        inv.setItem(22, guiButton(Material.GLASS, ChatColor.YELLOW + "玻璃球 · 半径 8", ChatColor.GRAY + "生成半径 8 的空心玻璃球", ChatColor.GREEN + "适合做穹顶或装饰建筑"));
        inv.setItem(24, guiButton(Material.OAK_SAPLING, ChatColor.YELLOW + "快速种树 · 高 6", ChatColor.GRAY + "在脚下种出一棵橡树", ChatColor.GREEN + "绿化城镇与场地"));
        inv.setItem(28, guiButton(Material.TNT, ChatColor.RED + "" + ChatColor.BOLD + "清理区域 · 半径 5 高 8", ChatColor.GRAY + "把你周围半径 5 内 8 格高变成空气", ChatColor.RED + "破坏性操作，可撤销"));
        inv.setItem(30, guiButton(Material.EMERALD, ChatColor.AQUA + "" + ChatColor.BOLD + "撤销上一步", ChatColor.GRAY + "恢复上一次快速地形操作", ChatColor.GREEN + "支持连续撤销最多 3 步"));
        inv.setItem(49, guiButton(Material.BARRIER, ChatColor.RED + "关闭", ChatColor.GRAY + "关闭快速地形菜单"));
        PyMCMenu.open(p, inv);
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof TerrainHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (!p.hasPermission("pythonmc.terrain")) {
            p.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用快速地形。");
            p.closeInventory();
            return;
        }
        int slot = e.getRawSlot();
        if (slot == 49) {
            p.closeInventory();
            return;
        }
        if (slot == 30) {
            undo(p);
            p.closeInventory();
            return;
        }
        int bx = p.getLocation().getBlockX();
        int by = p.getLocation().getBlockY();
        int bz = p.getLocation().getBlockZ();
        Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
        String label = null;
        if (slot == 10) {
            label = "圆形平台";
            for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) {
                if (dx * dx + dz * dz <= 64) changes.put(new Pos(bx + dx, by - 1, bz + dz), Material.STONE);
            }
        } else if (slot == 12) {
            label = "方形地板";
            for (int dx = -8; dx <= 8; dx++) for (int dz = -8; dz <= 8; dz++) changes.put(new Pos(bx + dx, by - 1, bz + dz), Material.COBBLESTONE);
        } else if (slot == 14) {
            label = "实心立方体";
            for (int dx = 0; dx < 20; dx++) for (int dy = 0; dy < 20; dy++) for (int dz = 0; dz < 20; dz++) {
                changes.put(new Pos(bx - 10 + dx, by + dy, bz - 10 + dz), Material.STONE);
            }
        } else if (slot == 16) {
            label = "城墙";
            Vector dir = p.getLocation().getDirection();
            double dx = dir.getX(), dz = dir.getZ();
            double norm = Math.sqrt(dx * dx + dz * dz);
            if (norm < 0.0001) { dx = 0; dz = 1; norm = 1; }
            double px = -dz / norm, pz = dx / norm;
            for (int i = 0; i < 20; i++) {
                double off = i - 9.5;
                int ox = (int) Math.round(px * off);
                int oz = (int) Math.round(pz * off);
                for (int h = 0; h < 8; h++) changes.put(new Pos(bx + ox, by + h, bz + oz), Material.STONE_BRICKS);
            }
        } else if (slot == 20) {
            label = "石柱";
            for (int h = 0; h < 20; h++) changes.put(new Pos(bx, by + h, bz), Material.QUARTZ_PILLAR);
        } else if (slot == 22) {
            label = "空心球体";
            int radius = 8;
            for (int x = -radius; x <= radius; x++) for (int y = -radius; y <= radius; y++) for (int z = -radius; z <= radius; z++) {
                double dist = Math.sqrt(x * x + y * y + z * z);
                if (dist <= radius + 0.35 && dist >= radius - 0.65) changes.put(new Pos(bx + x, by + 1 + y, bz + z), Material.GLASS);
            }
        } else if (slot == 24) {
            p.closeInventory();
            buildTree(p, 6);
            return;
        } else if (slot == 28) {
            label = "清理区域";
            int radius = 5, height = 8;
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) continue;
                for (int dy = -1; dy < height; dy++) changes.put(new Pos(bx + x, by + dy, bz + z), Material.AIR);
            }
        } else {
            return;
        }
        p.closeInventory();
        if (label != null) startOperation(p, changes, label);
    }

    private void showHelp(Player p) {
        p.sendMessage(PREFIX + ChatColor.GOLD + "快速地形命令：");
        p.sendMessage(ChatColor.GRAY + "/terrain platform <方块|hand> <半径>" + ChatColor.DARK_GRAY + "  圆形平台");
        p.sendMessage(ChatColor.GRAY + "/terrain floor <方块|hand> <半径>" + ChatColor.DARK_GRAY + "  方形地板");
        p.sendMessage(ChatColor.GRAY + "/terrain cube <方块|hand> <边长>" + ChatColor.DARK_GRAY + "  实心立方体");
        p.sendMessage(ChatColor.GRAY + "/terrain wall <方块|hand> <长度> <高度>" + ChatColor.DARK_GRAY + "  墙体");
        p.sendMessage(ChatColor.GRAY + "/terrain pillar <方块|hand> <高度>" + ChatColor.DARK_GRAY + "  柱子");
        p.sendMessage(ChatColor.GRAY + "/terrain sphere <方块|hand> <半径>" + ChatColor.DARK_GRAY + "  空心球体");
        p.sendMessage(ChatColor.GRAY + "/terrain tree <高度>" + ChatColor.DARK_GRAY + "  快速种树");
        p.sendMessage(ChatColor.GRAY + "/terrain clear <半径> [高度]" + ChatColor.DARK_GRAY + "  清理区域");
        p.sendMessage(ChatColor.GRAY + "/terrain undo" + ChatColor.DARK_GRAY + "  撤销上一次地形操作");
        p.sendMessage(ChatColor.GRAY + "方块可直接写英文 ID（如 stone、glass、oak_planks），也可以写 hand 使用手中方块。单次最多 " + MAX_VOLUME + " 个方块。");
    }

    private Material parseBlock(Player p, String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.equalsIgnoreCase("hand")) {
            Material m = p.getInventory().getItemInMainHand() == null ? null : p.getInventory().getItemInMainHand().getType();
            if (m == null || m == Material.AIR || !m.isBlock()) {
                p.sendMessage(PREFIX + ChatColor.RED + "你手里没有可以放置的方块。");
                return null;
            }
            return m;
        }
        Material m = Material.matchMaterial(raw.toUpperCase(Locale.ENGLISH));
        if (m == null || !m.isBlock() || m == Material.AIR) {
            p.sendMessage(PREFIX + ChatColor.RED + "无法识别方块：" + raw + "（例：stone、dirt、glass、oak_planks）");
            return null;
        }
        return m;
    }

    private void buildTree(Player p, int height) {
        Material log = Material.matchMaterial("OAK_LOG");
        if (log == null) {
            log = Material.matchMaterial("LOG");
        }
        Material leaves = Material.matchMaterial("OAK_LEAVES");
        if (leaves == null) {
            leaves = Material.matchMaterial("LEAVES");
        }
        if (log == null || leaves == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "当前服务端找不到原木或树叶方块。");
            return;
        }
        Map<Pos, Material> changes = new LinkedHashMap<Pos, Material>();
        int bx = p.getLocation().getBlockX();
        int by = p.getLocation().getBlockY();
        int bz = p.getLocation().getBlockZ();
        for (int h = 0; h < height; h++) {
            changes.put(new Pos(bx, by + h, bz), log);
        }
        for (int dy = height - 2; dy <= height + 1; dy++) {
            int radius = dy <= height - 1 ? 2 : 1;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dz == 0 && dy < height) {
                        continue;
                    }
                    if (Math.abs(dx) == radius && Math.abs(dz) == radius && radius > 1 && ((dx + dz + dy) % 2 == 0)) {
                        continue;
                    }
                    changes.put(new Pos(bx + dx, by + dy, bz + dz), leaves);
                }
            }
        }
        startOperation(p, changes, "树");
    }

    private void startOperation(final Player p, Map<Pos, Material> changes, final String label) {
        if (changes.isEmpty()) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "没有需要放置的方块。");
            return;
        }
        if (changes.size() > MAX_VOLUME) {
            p.sendMessage(PREFIX + ChatColor.RED + "本次需要放置 " + changes.size() + " 个方块，超过单次上限 " + MAX_VOLUME
                    + "，请缩小尺寸。");
            return;
        }
        final World world = p.getWorld();
        final List<BlockState> oldStates = new ArrayList<BlockState>(changes.size());
        final List<Material> materials = new ArrayList<Material>(changes.size());
        for (Map.Entry<Pos, Material> e : changes.entrySet()) {
            Pos pos = e.getKey();
            oldStates.add(world.getBlockAt(pos.x, pos.y, pos.z).getState());
            materials.add(e.getValue());
        }
        Deque<List<BlockState>> stack = undoStacks.get(p.getUniqueId());
        if (stack == null) {
            stack = new ArrayDeque<List<BlockState>>();
            undoStacks.put(p.getUniqueId(), stack);
        }
        stack.push(oldStates);
        while (stack.size() > 3) {
            stack.removeLast();
        }
        final List<Pos> posList = new ArrayList<Pos>(changes.keySet());
        final int total = posList.size();
        p.sendMessage(PREFIX + ChatColor.GREEN + "开始放置「" + label + "」：共 " + total + " 个方块，单次最多 " + MAX_VOLUME + " 个。");
        new BukkitRunnable() {
            int index = 0;

            @Override
            public void run() {
                int placed = 0;
                while (index < total && placed < BLOCKS_PER_TICK) {
                    Pos pos = posList.get(index);
                    world.getBlockAt(pos.x, pos.y, pos.z).setType(materials.get(index), false);
                    index++;
                    placed++;
                }
                if (index >= total) {
                    cancel();
                    if (p.isOnline()) {
                        p.sendMessage(PREFIX + ChatColor.GREEN + "「" + label + "」已完成（" + total + " 个方块）。可用 /terrain undo 撤销。");
                    }
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    private void undo(final Player p) {
        Deque<List<BlockState>> stack = undoStacks.get(p.getUniqueId());
        if (stack == null || stack.isEmpty()) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + "没有可以撤销的地形操作。");
            return;
        }
        final List<BlockState> states = stack.pop();
        final int total = states.size();
        p.sendMessage(PREFIX + ChatColor.GREEN + "开始撤销上一次操作：恢复 " + total + " 个方块…");
        new BukkitRunnable() {
            int index = 0;

            @Override
            public void run() {
                int done = 0;
                while (index < total && done < BLOCKS_PER_TICK) {
                    try {
                        BlockState st = states.get(index);
                        st.update(true, false);
                    } catch (Exception ignored) {
                    }
                    index++;
                    done++;
                }
                if (index >= total) {
                    cancel();
                    if (p.isOnline()) {
                        p.sendMessage(PREFIX + ChatColor.GREEN + "撤销完成。");
                    }
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return fallback;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"platform", "floor", "cube", "wall", "pillar", "sphere", "tree", "clear", "undo"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ENGLISH);
            if (!sub.equals("tree") && !sub.equals("clear") && !sub.equals("undo")) {
                String[] mats = new String[] {"hand", "stone", "dirt", "grass_block", "cobblestone", "oak_planks", "glass", "bricks", "sand", "oak_log"};
                String pre = args[1].toLowerCase(Locale.ENGLISH);
                for (String m : mats) {
                    if (m.startsWith(pre)) {
                        out.add(m);
                    }
                }
            }
        }
        return out;
    }
}
