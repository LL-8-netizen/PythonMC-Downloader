package cn.pymc.perf;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * PythonMC 性能优化插件：把常用性能优化 MOD 的功能以服务器插件形式内置，完全通过 /perf 菜单控制。
 */
public class PythonMCPerformance extends JavaPlugin implements CommandExecutor, Listener {
    private static final String PREFIX = ChatColor.GREEN + "[\u6027\u80fd\u4f18\u5316] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_GREEN + "\u2726 " + ChatColor.GREEN + "" + ChatColor.BOLD + "PythonMC \u6027\u80fd\u4f18\u5316" + ChatColor.DARK_GREEN + " \u2726";

    private FileConfiguration cfg;
    private final Map<String, Long> hopperLast = new HashMap<String, Long>();
    private final Map<String, long[]> redstoneCount = new HashMap<String, long[]>();
    private final Map<UUID, Integer> spawnCountCache = new HashMap<UUID, Integer>();
    private double cachedTps = 20.0D;
    private int cachedEntities = 0;
    private int cachedItems = 0;
    private int cachedChunks = 0;
    private long lastCleanup = 0L;
    private BukkitTask autoTask;

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        saveDefaultConfig();
        cfg = getConfig();
        if (getCommand("perf") != null) {
            getCommand("perf").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        autoTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickAutoTasks();
            }
        }, 100L, 100L);
        getLogger().info("\u6027\u80fd\u4f18\u5316\u63d2\u4ef6\u5df2\u52a0\u8f7d\uff1a/perf");
    }

    @Override
    public void onDisable() {
        if (autoTask != null) {
            autoTask.cancel();
        }
        saveConfig();
    }

    private boolean opt(String key, boolean def) {
        return cfg.getBoolean("options." + key, def);
    }

    private void setOpt(String key, boolean value) {
        cfg.set("options." + key, Boolean.valueOf(value));
        saveConfig();
    }

    private int num(String key, int def) {
        return cfg.getInt("limits." + key, def);
    }

    private void tickAutoTasks() {
        refreshMetrics();
        long now = System.currentTimeMillis();
        if (opt("auto-clear-items", true) && now - lastCleanup >= 300000L) {
            lastCleanup = now;
            int cleared = clearGroundItems();
            if (cleared > 0) {
                Bukkit.broadcastMessage(PREFIX + ChatColor.YELLOW + "\u81ea\u52a8\u6e05\u7406\u4e86 " + cleared + " \u4e2a\u5730\u9762\u6389\u843d\u7269\uff0c\u51cf\u8f7b\u670d\u52a1\u5668\u8d1f\u62c5\u3002");
            }
        }
        if (opt("merge-items", true)) {
            if ((now / 1000L) % 2L == 0L) {
                mergeGroundItems();
            }
        }
        if (hopperLast.size() > 5000) {
            hopperLast.clear();
        }
        if (redstoneCount.size() > 5000) {
            redstoneCount.clear();
        }
    }

    private void refreshMetrics() {
        try {
            Object server = Bukkit.getServer();
            java.lang.reflect.Method m = server.getClass().getMethod("getTPS");
            Object res = m.invoke(server);
            if (res instanceof double[]) {
                double[] tps = (double[]) res;
                if (tps.length > 0) {
                    cachedTps = Math.min(20.0D, tps[0]);
                }
            }
        } catch (Throwable ignored) {
        }
        int ent = 0;
        int items = 0;
        int chunks = 0;
        for (World w : Bukkit.getWorlds()) {
            ent += w.getEntities().size();
            for (Entity e : w.getEntities()) {
                if (e instanceof Item) {
                    items++;
                }
            }
            chunks += w.getLoadedChunks().length;
        }
        cachedEntities = ent;
        cachedItems = items;
        cachedChunks = chunks;
    }

    private int clearGroundItems() {
        int count = 0;
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : new ArrayList<Entity>(w.getEntities())) {
                if (e instanceof Item) {
                    e.remove();
                    count++;
                }
            }
            if (opt("cleanup-arrows", true)) {
                for (Entity e : new ArrayList<Entity>(w.getEntities())) {
                    String tn = e.getType().name();
                    if (tn.equals("ARROW") || tn.equals("SPECTRAL_ARROW") || tn.equals("TRIDENT")) {
                        e.remove();
                    }
                }
            }
        }
        return count;
    }

    private void mergeGroundItems() {
        for (World w : Bukkit.getWorlds()) {
            Map<String, List<Item>> groups = new HashMap<String, List<Item>>();
            for (Entity e : w.getEntities()) {
                if (!(e instanceof Item)) {
                    continue;
                }
                Item it = (Item) e;
                ItemStack st = it.getItemStack();
                if (st == null || st.getType() == Material.AIR || st.hasItemMeta() && st.getItemMeta().hasDisplayName()) {
                    continue;
                }
                String key = (it.getLocation().getBlockX() >> 4) + ":" + (it.getLocation().getBlockZ() >> 4) + ":" + st.getType().name();
                List<Item> list = groups.get(key);
                if (list == null) {
                    list = new ArrayList<Item>();
                    groups.put(key, list);
                }
                list.add(it);
            }
            for (List<Item> list : groups.values()) {
                if (list.size() < 2) {
                    continue;
                }
                int max = 1;
                try {
                    max = list.get(0).getItemStack().getType().getMaxStackSize();
                } catch (Throwable ignored) {
                }
                if (max <= 1) {
                    continue;
                }
                Item base = list.get(0);
                int total = 0;
                for (Item it : list) {
                    total += it.getItemStack().getAmount();
                }
                if (total > max) {
                    continue;
                }
                ItemStack stack = base.getItemStack().clone();
                stack.setAmount(total);
                base.setItemStack(stack);
                for (int i = 1; i < list.size(); i++) {
                    list.get(i).remove();
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!opt("entity-cap", true)) {
            return;
        }
        if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM || e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.DEFAULT) {
            return;
        }
        Location loc = e.getLocation();
        World w = loc.getWorld();
        if (w == null) {
            return;
        }
        try {
            int max = num("entities-per-chunk", 24);
            int count = 0;
            for (Entity en : w.getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).getEntities()) {
                if (en instanceof org.bukkit.entity.LivingEntity && !(en instanceof Player)) {
                    count++;
                }
            }
            if (count >= max) {
                e.setCancelled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent e) {
        if (e.getEntity() instanceof TNTPrimed) {
            if (opt("tnt-limit", true)) {
                int max = num("max-tnt", 30);
                int count = 0;
                for (Entity en : e.getEntity().getWorld().getEntities()) {
                    if (en instanceof TNTPrimed) {
                        count++;
                    }
                }
                if (count > max) {
                    e.setCancelled(true);
                }
            }
            if (opt("explosion-limit", true)) {
                int entMax = num("max-entities-after-explosion", 200);
                if (e.getEntity().getWorld().getEntities().size() > entMax + 300) {
                    e.getEntity().remove();
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (!opt("explosion-limit", true)) {
            return;
        }
        int limit = num("max-explosion-blocks", 48);
        while (e.blockList().size() > limit) {
            e.blockList().remove(e.blockList().size() - 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHopperMove(InventoryMoveItemEvent e) {
        if (!opt("hopper-limit", true)) {
            return;
        }
        try {
            Inventory src = e.getSource();
            if (src == null || src.getLocation() == null) {
                return;
            }
            if (!src.getType().name().equals("HOPPER")) {
                return;
            }
            Location l = src.getLocation();
            String key = (l.getWorld() == null ? "" : l.getWorld().getName()) + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
            long now = System.currentTimeMillis();
            Long last = hopperLast.get(key);
            long minGap = (long) num("hopper-min-gap-ms", 120);
            if (last != null && now - last.longValue() < minGap) {
                e.setCancelled(true);
                return;
            }
            hopperLast.put(key, Long.valueOf(now));
        } catch (Throwable ignored) {
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRedstone(BlockRedstoneEvent e) {
        if (!opt("redstone-limit", true)) {
            return;
        }
        try {
            Block b = e.getBlock();
            String key = (b.getWorld() == null ? "" : b.getWorld().getName()) + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
            long sec = System.currentTimeMillis() / 1000L;
            long[] rec = redstoneCount.get(key);
            if (rec == null || rec[0] != sec) {
                rec = new long[] {sec, 0L};
                redstoneCount.put(key, rec);
            }
            rec[1]++;
            int max = num("redstone-per-second", 12);
            if (rec[1] > max) {
                e.setNewCurrent(e.getOldCurrent());
            }
        } catch (Throwable ignored) {
        }
    }

    private static ItemStack named(ItemStack item, String name, List<String> lore) {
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

    private static class PerfHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private ItemStack toggleItem(String key, String name, String def, boolean defVal) {
        boolean on = opt(key, defVal);
        Material m = on ? Material.LIME_DYE : Material.GRAY_DYE;
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + def);
        lore.add(ChatColor.GRAY + "\u72b6\u6001\uff1a" + (on ? ChatColor.GREEN + "\u5df2\u5f00\u542f" : ChatColor.RED + "\u5df2\u5173\u95ed"));
        lore.add(ChatColor.YELLOW + "\u70b9\u51fb" + (on ? "\u5173\u95ed" : "\u5f00\u542f"));
        return named(new ItemStack(m), ((on ? ChatColor.GREEN : ChatColor.RED) + "" + ChatColor.BOLD) + name, lore);
    }

    private void openGui(Player p) {
        refreshMetrics();
        Inventory inv = Bukkit.createInventory(new PerfHolder(), 54, TITLE);
        Material[] border = new Material[] {Material.GREEN_STAINED_GLASS_PANE, Material.CYAN_STAINED_GLASS_PANE, Material.LIME_STAINED_GLASS_PANE};
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            if (edge) {
                inv.setItem(i, named(new ItemStack(border[i % border.length]), " ", null));
            }
        }
        String tpsColor = cachedTps >= 18.0D ? ChatColor.GREEN.toString() : (cachedTps >= 15.0D ? ChatColor.YELLOW.toString() : ChatColor.RED.toString());
        inv.setItem(4, named(new ItemStack(Material.CLOCK), ChatColor.GREEN + "" + ChatColor.BOLD + "\u2726 \u670d\u52a1\u5668\u6027\u80fd\u76d1\u63a7 \u2726",
                Arrays.asList(ChatColor.GRAY + "TPS\uff1a" + tpsColor + String.format(java.util.Locale.US, "%.2f", cachedTps),
                        ChatColor.GRAY + "\u5728\u7ebf\u73a9\u5bb6\uff1a" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size(),
                        ChatColor.GRAY + "\u5b9e\u4f53\u603b\u6570\uff1a" + ChatColor.WHITE + cachedEntities + ChatColor.GRAY + "  \u6389\u843d\u7269\uff1a" + ChatColor.WHITE + cachedItems,
                        ChatColor.GRAY + "\u5df2\u52a0\u8f7d\u533a\u5757\uff1a" + ChatColor.WHITE + cachedChunks,
                        ChatColor.DARK_GRAY + "\u83dc\u5355\u6bcf 5 \u79d2\u81ea\u52a8\u5237\u65b0")));
        inv.setItem(20, toggleItem("auto-clear-items", "\u81ea\u52a8\u6e05\u7406\u6389\u843d\u7269", "\u6bcf 5 \u5206\u949f\u6e05\u7406\u4e00\u6b21\u5730\u9762\u6389\u843d\u7269", true));
        inv.setItem(21, toggleItem("merge-items", "\u6389\u843d\u7269\u81ea\u52a8\u5408\u5e76", "\u540c\u533a\u5757\u540c\u7c7b\u578b\u6389\u843d\u7269\u81ea\u52a8\u5408\u5e76\u6210\u5806", true));
        inv.setItem(22, toggleItem("entity-cap", "\u5b9e\u4f53\u6570\u91cf\u9650\u5236", "\u6bcf\u533a\u5757\u751f\u7269\u8d85\u8fc7\u4e0a\u9650\u65f6\u81ea\u52a8\u963b\u6b62\u5237\u602a", true));
        inv.setItem(23, toggleItem("hopper-limit", "\u6f0f\u6597\u4f20\u8f93\u9650\u6d41", "\u9650\u5236\u6f0f\u6597\u9ad8\u9891\u4f20\u8f93\uff0c\u964d\u4f4e\u5361\u987f", true));
        inv.setItem(24, toggleItem("redstone-limit", "\u7ea2\u77f3\u9ad8\u9891\u9650\u5236", "\u9650\u5236\u9ad8\u9891\u7ea2\u77f3\u8109\u51b2\uff0c\u9632\u6b62\u7ea2\u77f3\u5d29\u670d", true));
        inv.setItem(25, toggleItem("tnt-limit", "TNT \u6570\u91cf\u9650\u5236", "\u9650\u5236\u540c\u65f6\u70b9\u71c3\u7684 TNT \u6570\u91cf", true));
        inv.setItem(30, toggleItem("explosion-limit", "\u7206\u70b8\u65b9\u5757\u9650\u5236", "\u9650\u5236\u5355\u6b21\u7206\u70b8\u7834\u574f\u7684\u65b9\u5757\u6570", true));
        inv.setItem(31, toggleItem("cleanup-arrows", "\u6e05\u7406\u6ede\u7559\u7bad\u77e2", "\u6e05\u7406\u6389\u5730\u4e0a\u6ede\u7559\u7684\u7bad\u77e2\u4e0e\u4e09\u53c9\u621f", true));
        inv.setItem(33, named(new ItemStack(Material.HOPPER), ChatColor.YELLOW + "" + ChatColor.BOLD + "\u7acb\u5373\u6e05\u7406\u6389\u843d\u7269",
                Arrays.asList(ChatColor.GRAY + "\u7acb\u5373\u6e05\u7406\u5168\u670d\u5730\u9762\u6389\u843d\u7269\u548c\u6ede\u7559\u7bad\u77e2",
                        ChatColor.GRAY + "\u9700\u8981\u7ba1\u7406\u5458\u6743\u9650")));
        inv.setItem(35, named(new ItemStack(Material.BOOK), ChatColor.AQUA + "" + ChatColor.BOLD + "\u67e5\u770b\u8be6\u7ec6\u6027\u80fd\u62a5\u544a",
                Arrays.asList(ChatColor.GRAY + "\u5728\u804a\u5929\u8f93\u51fa\u5f53\u524d TPS\u3001\u5b9e\u4f53\u3001\u533a\u5757\u4e0e\u5f00\u5173\u72b6\u6001")));
        inv.setItem(40, named(new ItemStack(Material.HEART_OF_THE_SEA), ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u5237\u65b0\u76d1\u63a7",
                Arrays.asList(ChatColor.GRAY + "\u7acb\u5373\u91cd\u65b0\u7edf\u8ba1\u5e76\u5237\u65b0\u83dc\u5355\u6570\u636e")));
        inv.setItem(49, named(new ItemStack(Material.BARRIER), ChatColor.RED + "\u5173\u95ed", null));
        PyMCMenu.open(p, inv);
    }

    @EventHandler
    public void onClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof PerfHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        String[] keys = new String[] {"auto-clear-items", "merge-items", "entity-cap", "hopper-limit", "redstone-limit", "tnt-limit", "explosion-limit", "cleanup-arrows"};
        int[] slots = new int[] {20, 21, 22, 23, 24, 25, 30, 31};
        boolean[] defs = new boolean[] {true, true, true, true, true, true, true, true};
        for (int i = 0; i < slots.length; i++) {
            if (slot == slots[i]) {
                if (!p.hasPermission("pythonmc.perf.admin") && !p.isOp()) {
                    p.sendMessage(PREFIX + ChatColor.RED + "\u4f60\u6ca1\u6709\u4fee\u6539\u6027\u80fd\u5f00\u5173\u7684\u6743\u9650\u3002");
                    return;
                }
                boolean now = !opt(keys[i], defs[i]);
                setOpt(keys[i], now);
                p.sendMessage(PREFIX + (now ? ChatColor.GREEN + "\u5df2\u5f00\u542f" : ChatColor.YELLOW + "\u5df2\u5173\u95ed") + ChatColor.WHITE + "\uff1a" + keys[i]);
                openGui(p);
                return;
            }
        }
        if (slot == 33) {
            if (!p.hasPermission("pythonmc.perf.admin") && !p.isOp()) {
                p.sendMessage(PREFIX + ChatColor.RED + "\u53ea\u6709\u7ba1\u7406\u5458\u53ef\u4ee5\u7acb\u5373\u6e05\u7406\u3002");
                return;
            }
            int n = clearGroundItems();
            p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u6e05\u7406 " + n + " \u4e2a\u5730\u9762\u6389\u843d\u7269\u3002");
            openGui(p);
        } else if (slot == 35) {
            sendReport(p);
        } else if (slot == 40) {
            openGui(p);
        } else if (slot == 49) {
            p.closeInventory();
        }
    }

    private void sendReport(Player p) {
        refreshMetrics();
        p.sendMessage(PREFIX + ChatColor.GOLD + "\u670d\u52a1\u5668\u6027\u80fd\u62a5\u544a\uff1a");
        p.sendMessage(ChatColor.GRAY + "  TPS\uff1a" + ChatColor.WHITE + String.format(java.util.Locale.US, "%.2f", cachedTps));
        p.sendMessage(ChatColor.GRAY + "  \u5728\u7ebf\u73a9\u5bb6\uff1a" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size()
                + ChatColor.GRAY + "  \u5b9e\u4f53\uff1a" + ChatColor.WHITE + cachedEntities
                + ChatColor.GRAY + "  \u6389\u843d\u7269\uff1a" + ChatColor.WHITE + cachedItems
                + ChatColor.GRAY + "  \u533a\u5757\uff1a" + ChatColor.WHITE + cachedChunks);
        p.sendMessage(ChatColor.GRAY + "  \u81ea\u52a8\u6e05\u7406\uff1a" + state("auto-clear-items", true)
                + ChatColor.GRAY + "  \u5408\u5e76\u6389\u843d\u7269\uff1a" + state("merge-items", true)
                + ChatColor.GRAY + "  \u5b9e\u4f53\u4e0a\u9650\uff1a" + state("entity-cap", true));
        p.sendMessage(ChatColor.GRAY + "  \u6f0f\u6597\u9650\u6d41\uff1a" + state("hopper-limit", true)
                + ChatColor.GRAY + "  \u7ea2\u77f3\u9650\u5236\uff1a" + state("redstone-limit", true)
                + ChatColor.GRAY + " \u7206\u70b8\u9650\u5236\uff1a" + state("explosion-limit", true));
    }

    private String state(String key, boolean def) {
        return opt(key, def) ? ChatColor.GREEN + "\u5f00" : ChatColor.RED + "\u5173";
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("PythonMC \u6027\u80fd\u4f18\u5316\uff1a\u8bf7\u5728\u6e38\u620f\u5185\u4f7f\u7528 /perf\u3002");
            return true;
        }
        openGui((Player) sender);
        return true;
    }
}

