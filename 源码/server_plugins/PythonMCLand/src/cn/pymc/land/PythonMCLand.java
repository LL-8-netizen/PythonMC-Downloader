package cn.pymc.land;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

public class PythonMCLand extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[领地] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_GREEN + "✦ " + ChatColor.GOLD + "PythonMC 领地系统" + ChatColor.DARK_GREEN + " ✦";
    private static final int[] LIST_SLOTS = new int[] {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    static class Claim {
        String world;
        int x;
        int z;
        UUID owner;
        String ownerName;
        long created;
        Set<UUID> trusted = new HashSet<UUID>();

        String key() {
            return key(world, x, z);
        }

        static String key(String world, int x, int z) {
            return world.toLowerCase() + "|" + x + "|" + z;
        }
    }

    private static class LandHolder implements InventoryHolder {
        final String view;
        final int page;
        final String claimKey;
        LandHolder(String view, int page, String claimKey) {
            this.view = view;
            this.page = page;
            this.claimKey = claimKey;
        }
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final Map<String, Claim> claims = new LinkedHashMap<String, Claim>();
    private final Map<UUID, String> pendingTrust = new HashMap<UUID, String>();
    private final Map<UUID, Long> msgCooldown = new HashMap<UUID, Long>();
    private File dataFile;
    private YamlConfiguration data;

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("land") != null) getCommand("land").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "lands.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        load();
        getLogger().info("领地系统已加载：/land（区块认领、信任好友、传送与保护）");
    }

    @Override
    public void onDisable() {
        save();
        getServer().getScheduler().cancelTasks(this);
    }

    private void load() {
        claims.clear();
        ConfigurationSection sec = data.getConfigurationSection("claims");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            try {
                Claim c = new Claim();
                c.world = sec.getString(k + ".world");
                c.x = sec.getInt(k + ".x");
                c.z = sec.getInt(k + ".z");
                c.owner = UUID.fromString(sec.getString(k + ".owner"));
                c.ownerName = sec.getString(k + ".ownerName", "Unknown");
                c.created = sec.getLong(k + ".created", System.currentTimeMillis());
                for (String t : sec.getStringList(k + ".trusted")) {
                    try {
                        c.trusted.add(UUID.fromString(t));
                    } catch (Throwable ignored) {
                    }
                }
                if (c.world != null) claims.put(c.key(), c);
            } catch (Throwable ignored) {
            }
        }
    }

    private void save() {
        data.set("claims", null);
        int idx = 0;
        for (Claim c : claims.values()) {
            String base = "claims.c" + (idx++) + ".";
            data.set(base + "world", c.world);
            data.set(base + "x", c.x);
            data.set(base + "z", c.z);
            data.set(base + "owner", c.owner.toString());
            data.set(base + "ownerName", c.ownerName);
            data.set(base + "created", c.created);
            List<String> list = new ArrayList<String>();
            for (UUID t : c.trusted) list.add(t.toString());
            data.set(base + "trusted", list);
        }
        try {
            data.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存领地数据失败: " + ex.getMessage());
        }
    }

    private Claim claimAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        return claims.get(Claim.key(loc.getWorld().getName(), loc.getBlockX() >> 4, loc.getBlockZ() >> 4));
    }

    private boolean allowed(Player p, Claim c) {
        if (c == null) return true;
        if (p.hasPermission("pythonmc.land.admin") || p.isOp()) return true;
        return c.owner.equals(p.getUniqueId()) || c.trusted.contains(p.getUniqueId());
    }

    private int limit(Player p) {
        if (p.hasPermission("pythonmc.land.admin") || p.isOp()) return 9999;
        if (p.hasPermission("pythonmc.land.limit.16")) return 16;
        if (p.hasPermission("pythonmc.land.limit.8")) return 8;
        return 4;
    }

    private int ownedCount(UUID id) {
        int n = 0;
        for (Claim c : claims.values()) if (c.owner.equals(id)) n++;
        return n;
    }

    private void actionBar(Player p, String text) {
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    private void denyMsg(Player p, Claim c) {
        long now = System.currentTimeMillis();
        Long last = msgCooldown.get(p.getUniqueId());
        if (last != null && now - last < 1200L) return;
        msgCooldown.put(p.getUniqueId(), now);
        String owner = c == null ? "其他玩家" : c.ownerName;
        actionBar(p, ChatColor.RED + "这是 " + ChatColor.GOLD + owner + ChatColor.RED + " 的领地，你无权在这里操作方块");
    }

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
        } catch (Throwable ignored) {
        }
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

    private String coords(Claim c) {
        return c.world + " (" + (c.x * 16 + 8) + ", " + (c.z * 16 + 8) + ")";
    }

    private void openMain(Player p) {
        Claim cur = claimAt(p.getLocation());
        Inventory inv = Bukkit.createInventory(new LandHolder("main", 0, null), 54, TITLE);
        ItemStack pane = item(mat("GREEN_STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        List<String> info = new ArrayList<String>();
        info.add(ChatColor.GRAY + "所在世界：" + ChatColor.WHITE + p.getWorld().getName());
        info.add(ChatColor.GRAY + "区块坐标：X=" + (p.getLocation().getBlockX() >> 4) + " Z=" + (p.getLocation().getBlockZ() >> 4));
        if (cur == null) {
            info.add(ChatColor.GREEN + "当前区块：尚未被认领");
            info.add(ChatColor.YELLOW + "点击下方「认领当前区块」即可拥有这片领地");
        } else {
            boolean own = cur.owner.equals(p.getUniqueId());
            info.add(ChatColor.GREEN + "当前区块：已被认领");
            info.add(ChatColor.GRAY + "领地主人：" + (own ? ChatColor.GOLD + "你自己" : ChatColor.YELLOW + cur.ownerName));
            info.add(ChatColor.GRAY + "信任玩家：" + ChatColor.AQUA + cur.trusted.size() + " 人");
            info.add(own || allowed(p, cur) ? ChatColor.GREEN + "你可以在这里自由建造" : ChatColor.RED + "你没有在此操作的权限");
        }
        info.add(ChatColor.GRAY + "你的领地数量：" + ChatColor.AQUA + ownedCount(p.getUniqueId()) + " / " + limit(p));
        inv.setItem(4, item(mat("GRASS_BLOCK"), ChatColor.GOLD + "" + ChatColor.BOLD + "我的领地", info.toArray(new String[0])));
        inv.setItem(10, item(mat("EMERALD_BLOCK"), ChatColor.GREEN + "认领当前区块",
                ChatColor.GRAY + "把脚下所在的 16×16 区块认领为你的领地",
                ChatColor.GRAY + "认领后只有你、信任玩家和管理员可以破坏和建造",
                ChatColor.GRAY + "每个区块可保护箱子、门、方块与 PvP",
                ChatColor.YELLOW + "点击认领"));
        inv.setItem(12, item(mat("BARRIER"), ChatColor.RED + "取消当前区块",
                ChatColor.GRAY + "取消认领脚下所在的区块",
                ChatColor.GRAY + "只有领地主人或管理员可以取消",
                ChatColor.YELLOW + "点击取消"));
        inv.setItem(14, item(mat("MAP"), ChatColor.AQUA + "我的领地列表",
                ChatColor.GRAY + "查看你拥有的全部领地",
                ChatColor.GRAY + "点击传送，Shift+右键快速取消认领",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(16, item(mat("PLAYER_HEAD"), ChatColor.YELLOW + "信任玩家管理",
                ChatColor.GRAY + "管理当前区块的信任好友",
                ChatColor.GRAY + "被信任的玩家可以在你的领地里建造和开箱子",
                ChatColor.YELLOW + "站在自己的领地内点击打开"));
        inv.setItem(29, item(mat("BOOK"), ChatColor.AQUA + "领地规则",
                ChatColor.GRAY + "1. 默认每人最多认领 4 个区块领地。",
                ChatColor.GRAY + "2. 每个领地为 16×16 的完整区块。",
                ChatColor.GRAY + "3. 主人和信任玩家可以破坏、放置方块、打开容器。",
                ChatColor.GRAY + "4. 非领地成员无法在领地里伤害玩家、使用桶、引爆炸药。",
                ChatColor.GRAY + "5. 管理员可在任意领地操作。"));
        inv.setItem(31, item(mat("CHEST"), ChatColor.GOLD + "领地权益",
                ChatColor.GRAY + "拥有领地后可防止熊孩子破坏和偷箱子。",
                ChatColor.GRAY + "可在列表里一键传送回自己的家。",
                ChatColor.GRAY + "当前可拥有：" + ChatColor.AQUA + limit(p) + " 个领地"));
        inv.setItem(45, item(mat("BOOK"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭领地菜单"));
        PyMCMenu.open(p, inv);
    }

    private void openList(Player p, int page) {
        List<Claim> mine = new ArrayList<Claim>();
        for (Claim c : claims.values()) if (c.owner.equals(p.getUniqueId())) mine.add(c);
        Collections.sort(mine, new Comparator<Claim>() {
            @Override
            public int compare(Claim a, Claim b) {
                return Long.compare(b.created, a.created);
            }
        });
        int pages = Math.max(1, (mine.size() + LIST_SLOTS.length - 1) / LIST_SLOTS.length);
        if (page < 0) page = 0;
        if (page >= pages) page = pages - 1;
        Inventory inv = Bukkit.createInventory(new LandHolder("list", page, null), 54, ChatColor.DARK_GREEN + "我的领地 (" + (page + 1) + "/" + pages + ")");
        ItemStack pane = item(mat("GREEN_STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int start = page * LIST_SLOTS.length;
        for (int i = 0; i < LIST_SLOTS.length && start + i < mine.size(); i++) {
            Claim c = mine.get(start + i);
            inv.setItem(LIST_SLOTS[i], item(mat("GRASS_BLOCK"), ChatColor.GREEN + "领地 #" + (start + i + 1),
                    ChatColor.GRAY + "位置：" + ChatColor.WHITE + coords(c),
                    ChatColor.GRAY + "创建时间：" + ChatColor.WHITE + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(c.created)),
                    ChatColor.GRAY + "信任玩家：" + ChatColor.AQUA + c.trusted.size() + " 人",
                    ChatColor.YELLOW + "左键点击传送到领地",
                    ChatColor.RED + "Shift+右键取消认领此领地"));
        }
        if (page > 0) inv.setItem(48, item(mat("ARROW"), ChatColor.YELLOW + "上一页", ChatColor.GRAY + "点击查看上一页"));
        if (page + 1 < pages) inv.setItem(50, item(mat("ARROW"), ChatColor.YELLOW + "下一页", ChatColor.GRAY + "点击查看下一页"));
        inv.setItem(45, item(mat("BOOK"), ChatColor.YELLOW + "返回领地菜单", ChatColor.GRAY + "返回领地主界面"));
        inv.setItem(49, item(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭列表"));
        PyMCMenu.open(p, inv);
    }

    private void openTrust(Player p, Claim c) {
        Inventory inv = Bukkit.createInventory(new LandHolder("trust", 0, c.key()), 54, ChatColor.YELLOW + "信任玩家管理 · " + coords(c));
        ItemStack pane = item(mat("GREEN_STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        int i = 0;
        for (UUID t : c.trusted) {
            if (i >= LIST_SLOTS.length) break;
            String name = Bukkit.getOfflinePlayer(t).getName();
            if (name == null) name = t.toString().substring(0, 8);
            inv.setItem(LIST_SLOTS[i++], item(mat("PAPER"), ChatColor.AQUA + name,
                    ChatColor.GRAY + "已信任的玩家",
                    ChatColor.RED + "点击取消对此玩家的信任"));
        }
        inv.setItem(4, item(mat("PLAYER_HEAD"), ChatColor.GOLD + "" + ChatColor.BOLD + "信任玩家管理",
                ChatColor.GRAY + "领地：" + ChatColor.WHITE + coords(c),
                ChatColor.GRAY + "已信任玩家：" + ChatColor.AQUA + c.trusted.size() + " 人",
                ChatColor.YELLOW + "点击已有玩家可取消信任"));
        inv.setItem(48, item(mat("WRITABLE_BOOK"), ChatColor.GREEN + "添加信任玩家",
                ChatColor.GRAY + "点击后在聊天栏输入玩家名字",
                ChatColor.GRAY + "被信任的玩家可以在领地自由活动",
                ChatColor.YELLOW + "点击输入玩家名字"));
        inv.setItem(50, item(mat("BOOK"), ChatColor.AQUA + "信任说明",
                ChatColor.GRAY + "信任玩家可以破坏、放置方块和打开容器。",
                ChatColor.GRAY + "取消信任会立即失去操作权限。"));
        inv.setItem(45, item(mat("BOOK"), ChatColor.YELLOW + "返回领地菜单", ChatColor.GRAY + "返回领地主界面"));
        inv.setItem(49, item(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭信任管理"));
        PyMCMenu.open(p, inv);
    }

    private void claimCurrent(Player p) {
        Claim exists = claimAt(p.getLocation());
        if (exists != null) {
            p.sendMessage(PREFIX + ChatColor.RED + "当前区块已被 " + exists.ownerName + " 认领了。");
            return;
        }
        if (ownedCount(p.getUniqueId()) >= limit(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "你的领地数量已达上限（" + limit(p) + " 个）。");
            return;
        }
        Claim c = new Claim();
        c.world = p.getWorld().getName();
        c.x = p.getLocation().getBlockX() >> 4;
        c.z = p.getLocation().getBlockZ() >> 4;
        c.owner = p.getUniqueId();
        c.ownerName = p.getName();
        c.created = System.currentTimeMillis();
        claims.put(c.key(), c);
        save();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已认领区块领地：" + ChatColor.AQUA + coords(c) + ChatColor.GREEN + "。");
        sound(p, "block.note_block.pling", 0.9f, 1.2f);
        openMain(p);
    }

    private void unclaim(Player p, Claim c) {
        if (c == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "当前区块不是任何人的领地。");
            return;
        }
        if (!c.owner.equals(p.getUniqueId()) && !p.hasPermission("pythonmc.land.admin") && !p.isOp()) {
            p.sendMessage(PREFIX + ChatColor.RED + "只有领地主人或管理员可以取消认领。");
            return;
        }
        claims.remove(c.key());
        save();
        p.sendMessage(PREFIX + ChatColor.GREEN + "已取消认领领地：" + ChatColor.AQUA + coords(c));
        sound(p, "block.note_block.bass", 0.8f, 0.8f);
        openMain(p);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof LandHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        LandHolder h = (LandHolder) PyMCMenu.get(e);
        int slot = e.getRawSlot();
        if (slot == 49) {
            p.closeInventory();
            return;
        }
        if (h.view.equals("main")) {
            if (slot == 45) {
                p.closeInventory();
                Bukkit.dispatchCommand(p, "b");
            } else if (slot == 10) {
                claimCurrent(p);
            } else if (slot == 12) {
                unclaim(p, claimAt(p.getLocation()));
            } else if (slot == 14) {
                sound(p, "ui.button.click", 0.8f, 1.2f);
                openList(p, 0);
            } else if (slot == 16) {
                Claim c = claimAt(p.getLocation());
                if (c == null) {
                    p.sendMessage(PREFIX + ChatColor.RED + "当前区块不是领地，请先站在自己的领地里打开。");
                    return;
                }
                if (!c.owner.equals(p.getUniqueId()) && !allowed(p, c)) {
                    p.sendMessage(PREFIX + ChatColor.RED + "你不是这个领地的主人，无法管理信任玩家。");
                    return;
                }
                sound(p, "ui.button.click", 0.8f, 1.2f);
                openTrust(p, c);
            }
        } else if (h.view.equals("list")) {
            if (slot == 45) {
                openMain(p);
            } else if (slot == 48) {
                openList(p, h.page - 1);
            } else if (slot == 50) {
                openList(p, h.page + 1);
            } else {
                for (int i = 0; i < LIST_SLOTS.length; i++) {
                    if (slot == LIST_SLOTS[i]) {
                        List<Claim> mine = new ArrayList<Claim>();
                        for (Claim c : claims.values()) if (c.owner.equals(p.getUniqueId())) mine.add(c);
                        Collections.sort(mine, new Comparator<Claim>() {
                            @Override
                            public int compare(Claim a, Claim b) {
                                return Long.compare(b.created, a.created);
                            }
                        });
                        int idx = h.page * LIST_SLOTS.length + i;
                        if (idx >= mine.size()) return;
                        Claim c = mine.get(idx);
                        if (e.isRightClick() && e.isShiftClick()) {
                            unclaim(p, c);
                        } else {
                            World w = Bukkit.getWorld(c.world);
                            if (w == null) {
                                p.sendMessage(PREFIX + ChatColor.RED + "领地所在的世界不存在或未加载。");
                                return;
                            }
                            Location loc = new Location(w, c.x * 16 + 8.5, w.getHighestBlockYAt(c.x * 16 + 8, c.z * 16 + 8) + 1.2, c.z * 16 + 8.5);
                            p.closeInventory();
                            p.teleport(loc);
                            p.sendMessage(PREFIX + ChatColor.GREEN + "已传送到你的领地。");
                            sound(p, "entity.enderman.teleport", 0.9f, 1f);
                        }
                        return;
                    }
                }
            }
        } else if (h.view.equals("trust")) {
            Claim c = claims.get(h.claimKey);
            if (c == null) {
                openMain(p);
                return;
            }
            if (!c.owner.equals(p.getUniqueId()) && !allowed(p, c)) {
                p.sendMessage(PREFIX + ChatColor.RED + "无权管理这个领地的信任玩家。");
                return;
            }
            if (slot == 45) {
                openMain(p);
            } else if (slot == 48) {
                pendingTrust.put(p.getUniqueId(), c.key());
                p.closeInventory();
                p.sendMessage(PREFIX + ChatColor.YELLOW + "请在聊天栏输入要信任的玩家名字（输入「取消」退出）。");
            } else if (slot >= 0 && slot < 54) {
                int i = 0;
                for (UUID t : new ArrayList<UUID>(c.trusted)) {
                    if (i >= LIST_SLOTS.length) break;
                    if (slot == LIST_SLOTS[i]) {
                        c.trusted.remove(t);
                        save();
                        String name = Bukkit.getOfflinePlayer(t).getName();
                        p.sendMessage(PREFIX + ChatColor.GREEN + "已取消对 " + (name == null ? t.toString() : name) + " 的信任。");
                        openTrust(p, c);
                        return;
                    }
                    i++;
                }
            }
        }
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        String ck = pendingTrust.get(p.getUniqueId());
        if (ck == null) return;
        e.setCancelled(true);
        final String msg = e.getMessage().trim();
        getServer().getScheduler().runTask(this, new Runnable() {
            @Override
            public void run() {
                pendingTrust.remove(p.getUniqueId());
                Claim c = claims.get(ck);
                if (c == null) {
                    p.sendMessage(PREFIX + ChatColor.RED + "领地已不存在。");
                    return;
                }
                if (msg.equalsIgnoreCase("取消") || msg.equalsIgnoreCase("cancel") || msg.equalsIgnoreCase("exit")) {
                    p.sendMessage(PREFIX + ChatColor.GRAY + "已取消添加信任玩家。");
                    openTrust(p, c);
                    return;
                }
                if (msg.length() > 16) {
                    p.sendMessage(PREFIX + ChatColor.RED + "玩家名字太长。");
                    return;
                }
                OfflinePlayer target = Bukkit.getOfflinePlayer(msg);
                if (!target.hasPlayedBefore() && !target.isOnline()) {
                    p.sendMessage(PREFIX + ChatColor.RED + "找不到名为 " + msg + " 的玩家（需要玩家至少进入过一次服务器）。");
                    openTrust(p, c);
                    return;
                }
                if (target.getUniqueId().equals(c.owner)) {
                    p.sendMessage(PREFIX + ChatColor.YELLOW + "你已经是领地主人，无需信任自己。");
                    openTrust(p, c);
                    return;
                }
                c.trusted.add(target.getUniqueId());
                save();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已信任玩家 " + ChatColor.GOLD + target.getName() + ChatColor.GREEN + "，他可以在你的领地自由活动。");
                sound(p, "entity.experience_orb.pickup", 0.8f, 1.3f);
                openTrust(p, c);
            }
        });
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (e.isCancelled()) return;
        Claim c = claimAt(e.getBlock().getLocation());
        if (c != null && !allowed(e.getPlayer(), c)) {
            e.setCancelled(true);
            denyMsg(e.getPlayer(), c);
        }
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (e.isCancelled()) return;
        Claim c = claimAt(e.getBlock().getLocation());
        if (c != null && !allowed(e.getPlayer(), c)) {
            e.setCancelled(true);
            denyMsg(e.getPlayer(), c);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.isCancelled()) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.PHYSICAL) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        Claim c = claimAt(b.getLocation());
        if (c != null && !allowed(e.getPlayer(), c)) {
            if (e.getAction() == Action.PHYSICAL && b.getType() == Material.FARMLAND) return;
            e.setCancelled(true);
            denyMsg(e.getPlayer(), c);
        }
    }

    @EventHandler
    public void onBucket(PlayerBucketEmptyEvent e) {
        Claim c = claimAt(e.getBlockClicked().getLocation());
        if (c != null && !allowed(e.getPlayer(), c)) {
            e.setCancelled(true);
            denyMsg(e.getPlayer(), c);
        }
    }

    @EventHandler
    public void onBucketFill(PlayerBucketFillEvent e) {
        Claim c = claimAt(e.getBlockClicked().getLocation());
        if (c != null && !allowed(e.getPlayer(), c)) {
            e.setCancelled(true);
            denyMsg(e.getPlayer(), c);
        }
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player victim = (Player) e.getEntity();
        Claim c = claimAt(victim.getLocation());
        if (c == null) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player) attacker = (Player) e.getDamager();
        else if (e.getDamager() instanceof Projectile && ((Projectile) e.getDamager()).getShooter() instanceof Player) {
            attacker = (Player) ((Projectile) e.getDamager()).getShooter();
        }
        if (attacker == null) return;
        if (!allowed(attacker, c)) {
            e.setCancelled(true);
            actionBar(attacker, ChatColor.RED + "这是 " + c.ownerName + " 的领地，不能在这里攻击玩家");
        }
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        if (e.blockList().isEmpty()) return;
        List<Block> keep = new ArrayList<Block>();
        for (Block b : e.blockList()) {
            Claim c = claimAt(b.getLocation());
            if (c != null) keep.add(b);
        }
        if (!keep.isEmpty()) e.blockList().removeAll(keep);
    }

    @EventHandler
    public void onChange(EntityChangeBlockEvent e) {
        Claim c = claimAt(e.getBlock().getLocation());
        if (c != null) e.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (e.getPlayer().hasPermission("pythonmc.land.admin")) return;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pendingTrust.remove(e.getPlayer().getUniqueId());
        msgCooldown.remove(e.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用领地系统。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length == 0) {
            openMain(p);
            return true;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("claim")) {
            claimCurrent(p);
        } else if (sub.equals("unclaim")) {
            unclaim(p, claimAt(p.getLocation()));
        } else if (sub.equals("list")) {
            openList(p, 0);
        } else if (sub.equals("trust")) {
            Claim c = claimAt(p.getLocation());
            if (c == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "请站在自己的领地内再设置信任玩家。");
                return true;
            }
            if (!c.owner.equals(p.getUniqueId()) && !allowed(p, c)) {
                p.sendMessage(PREFIX + ChatColor.RED + "你不是这个领地的主人。");
                return true;
            }
            if (args.length >= 2) {
                OfflinePlayer t = Bukkit.getOfflinePlayer(args[1]);
                if (!t.hasPlayedBefore() && !t.isOnline()) {
                    p.sendMessage(PREFIX + ChatColor.RED + "找不到这个玩家。");
                    return true;
                }
                c.trusted.add(t.getUniqueId());
                save();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已信任玩家 " + t.getName() + "。");
            } else {
                pendingTrust.put(p.getUniqueId(), c.key());
                p.sendMessage(PREFIX + ChatColor.YELLOW + "请在聊天栏输入要信任的玩家名字（输入「取消」退出）。");
            }
        } else if (sub.equals("untrust")) {
            Claim c = claimAt(p.getLocation());
            if (c == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "请站在自己的领地内。");
                return true;
            }
            if (args.length >= 2) {
                OfflinePlayer t = Bukkit.getOfflinePlayer(args[1]);
                c.trusted.remove(t.getUniqueId());
                save();
                p.sendMessage(PREFIX + ChatColor.GREEN + "已取消对 " + t.getName() + " 的信任。");
            }
        } else {
            openMain(p);
        }
        return true;
    }
}
