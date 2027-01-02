package cn.pymc.mapart;

import cn.pymc.compat.PyMCMenu;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import javax.imageio.ImageIO;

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
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.plugin.java.JavaPlugin;

public class PythonMCMapArt extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[地图画] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_BLUE + "✦ " + ChatColor.GOLD + "PythonMC 地图画像素艺术馆" + ChatColor.DARK_BLUE + " ✦";
    private static final int[] ART_SLOTS = new int[] {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};

    static class ArtDef {
        final String file;
        final String name;
        final String icon;
        final String desc;
        ArtDef(String file, String name, String icon, String desc) {
            this.file = file;
            this.name = name;
            this.icon = icon;
            this.desc = desc;
        }
    }

    private static final ArtDef[] ARTS = new ArtDef[] {
            new ArtDef("creeper.png", "苦力怕脸", "CREEPER_HEAD", "经典的绿色苦力怕表情"),
            new ArtDef("diamond.png", "闪耀钻石", "DIAMOND", "闪闪发光的蓝色钻石"),
            new ArtDef("heart.png", "像素爱心", "RED_WOOL", "温暖的红粉像素爱心"),
            new ArtDef("sunset.png", "落日山峦", "ORANGE_TERRACOTTA", "夕阳与远山的剪影"),
            new ArtDef("starry.png", "梵高星夜", "BLACK_WOOL", "旋转的深蓝夜空与明月"),
            new ArtDef("ocean.png", "碧海浪花", "LIGHT_BLUE_WOOL", "层层叠叠的海浪"),
            new ArtDef("cat.png", "像素橘猫", "ORANGE_WOOL", "可爱的橘猫头像"),
            new ArtDef("sword.png", "钻石剑", "DIAMOND_SWORD", "斜放的像素钻石剑"),
            new ArtDef("pickaxe.png", "钻石镐", "DIAMOND_PICKAXE", "矿工最爱的像素钻石镐"),
            new ArtDef("mushroom.png", "红蘑菇", "RED_MUSHROOM", "森林里的红伞白点蘑菇"),
            new ArtDef("rainbow.png", "彩虹天空", "WHITE_WOOL", "横跨天空的七色彩虹"),
            new ArtDef("galaxy.png", "璀璨星河", "NETHER_STAR", "旋转的紫蓝色星系"),
            new ArtDef("emerald.png", "翠绿宝石", "EMERALD", "绿宝石切面特写"),
            new ArtDef("ender_eye.png", "末影之眼", "ENDER_EYE", "神秘的末影之眼")
    };

    static class ArtRenderer extends MapRenderer {
        private final Color[][] pixels;
        ArtRenderer(Color[][] pixels) {
            super(false);
            this.pixels = pixels;
        }
        @Override
        public void render(MapView view, MapCanvas canvas, Player player) {
            for (int x = 0; x < 128; x++) {
                for (int y = 0; y < 128; y++) {
                    canvas.setPixelColor(x, y, pixels[x][y]);
                }
            }
        }
    }

    private static class ArtHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final Map<String, Color[][]> cache = new HashMap<String, Color[][]>();
    private final Map<UUID, Long> cooldown = new HashMap<UUID, Long>();
    private final Random random = new Random();

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("mapart") != null) getCommand("mapart").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("地图画艺术馆已加载：/mapart（" + ARTS.length + " 幅像素画模板）");
    }

    private Color[][] loadArt(ArtDef def) {
        if (cache.containsKey(def.file)) return cache.get(def.file);
        Color[][] colors = new Color[128][128];
        try {
            InputStream in = getResource("templates/" + def.file);
            if (in != null) {
                BufferedImage img = ImageIO.read(in);
                in.close();
                if (img != null) {
                    for (int x = 0; x < 128; x++) {
                        for (int y = 0; y < 128; y++) {
                            int rgb = img.getRGB(Math.min(img.getWidth() - 1, x), Math.min(img.getHeight() - 1, y));
                            colors[x][y] = new Color((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
                        }
                    }
                }
            }
        } catch (Throwable ex) {
            getLogger().warning("读取地图画模板失败 " + def.file + ": " + ex.getMessage());
        }
        boolean empty = colors[0][0] == null;
        if (empty) {
            for (int x = 0; x < 128; x++) {
                for (int y = 0; y < 128; y++) {
                    colors[x][y] = new Color((x * 2) % 256, (y * 2) % 256, 180);
                }
            }
        }
        cache.put(def.file, colors);
        return colors;
    }

    private Material mat(String id, String fallback) {
        Material m = Material.matchMaterial(id);
        if (m == null) m = Material.matchMaterial(fallback);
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
        Inventory inv = Bukkit.createInventory(new ArtHolder(), 54, TITLE);
        ItemStack pane = item(mat("BLUE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        inv.setItem(4, item(mat("PAINTING", "ITEM_FRAME"), ChatColor.GOLD + "" + ChatColor.BOLD + "地图画像素艺术馆",
                ChatColor.GRAY + "这里收藏了 " + ARTS.length + " 幅 128×128 像素画模板",
                ChatColor.GRAY + "点击任意画作即可领取一张已经绘制完成的地图画",
                ChatColor.GRAY + "把地图画放进物品展示框即可作为装饰挂画",
                ChatColor.YELLOW + "每人每 3 秒可领取一幅地图画"));
        for (int i = 0; i < ARTS.length && i < ART_SLOTS.length; i++) {
            ArtDef a = ARTS[i];
            inv.setItem(ART_SLOTS[i], item(mat(a.icon, "PAINTING"),
                    ChatColor.AQUA + "" + ChatColor.BOLD + a.name,
                    ChatColor.GRAY + a.desc,
                    ChatColor.GRAY + "画幅：128 × 128 像素",
                    ChatColor.YELLOW + "点击领取这幅地图画"));
        }
        inv.setItem(29, item(mat("MAP", "FILLED_MAP"), ChatColor.GREEN + "随机领取一幅地图画",
                ChatColor.GRAY + "从 " + ARTS.length + " 幅画作中随机抽取一幅领取",
                ChatColor.YELLOW + "点击随机领取"));
        inv.setItem(31, item(mat("BOOK", "PAPER"), ChatColor.AQUA + "使用说明",
                ChatColor.GRAY + "1. 点击画作领取一张已绘制完成的地图画。",
                ChatColor.GRAY + "2. 地图画可以放进物品展示框挂在墙上。",
                ChatColor.GRAY + "3. 也可以拿在手里右键查看完整像素画。",
                ChatColor.GRAY + "4. 每幅地图画都是独立地图，可以重复领取。"));
        inv.setItem(33, item(mat("ITEM_FRAME", "PAINTING"), ChatColor.GOLD + "地图画小贴士",
                ChatColor.GRAY + "像素画由 16384 个像素点组成，",
                ChatColor.GRAY + "使用原版地图颜色渲染，多人可见。",
                ChatColor.GRAY + "适合装饰城镇、家园和服务器大厅。"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭地图画艺术馆"));
        PyMCMenu.open(p, inv);
    }

    private void giveArt(Player p, ArtDef def, int index) {
        long now = System.currentTimeMillis();
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < 3000L) {
            long wait = (3000L - (now - last) + 999L) / 1000L;
            p.sendMessage(PREFIX + ChatColor.YELLOW + "领取太快了，请 " + wait + " 秒后再领取下一幅地图画。");
            return;
        }
        cooldown.put(p.getUniqueId(), now);
        try {
            Color[][] colors = loadArt(def);
            MapView view = Bukkit.createMap(p.getWorld());
            for (MapRenderer r : new ArrayList<MapRenderer>(view.getRenderers())) {
                view.removeRenderer(r);
            }
            view.addRenderer(new ArtRenderer(colors));
            view.setLocked(true);
            ItemStack map = new ItemStack(Material.FILLED_MAP, 1);
            MapMeta meta = (MapMeta) map.getItemMeta();
            if (meta != null) {
                meta.setMapView(view);
                meta.setDisplayName(ChatColor.GOLD + "地图画 · " + def.name);
                meta.setLore(Arrays.asList(
                        ChatColor.GRAY + def.desc,
                        ChatColor.AQUA + "编号：#" + (index + 1) + " / " + ARTS.length,
                        ChatColor.YELLOW + "PythonMC 地图画像素艺术馆出品"));
                map.setItemMeta(meta);
            }
            Map<Integer, ItemStack> left = p.getInventory().addItem(map);
            for (ItemStack extra : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), extra);
            p.sendMessage(PREFIX + ChatColor.GREEN + "已领取地图画：" + ChatColor.GOLD + def.name + ChatColor.GREEN + "，快放进物品展示框吧！");
            sound(p, "entity.item.pickup", 0.8f, 1.2f);
        } catch (Throwable ex) {
            p.sendMessage(PREFIX + ChatColor.RED + "生成地图画失败：" + ex.getMessage());
        }
    }

    private int indexOf(String file) {
        for (int i = 0; i < ARTS.length; i++) if (ARTS[i].file.equals(file)) return i;
        return 0;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof ArtHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot == 49) {
            p.closeInventory();
            return;
        }
        if (slot == 45) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "b");
            return;
        }
        if (slot == 29) {
            int idx = random.nextInt(ARTS.length);
            giveArt(p, ARTS[idx], idx);
            return;
        }
        for (int i = 0; i < ART_SLOTS.length && i < ARTS.length; i++) {
            if (slot == ART_SLOTS[i]) {
                giveArt(p, ARTS[i], i);
                return;
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用地图画艺术馆。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length >= 1) {
            String q = args[0].toLowerCase();
            for (int i = 0; i < ARTS.length; i++) {
                if (ARTS[i].name.contains(q) || ARTS[i].file.startsWith(q)) {
                    giveArt(p, ARTS[i], i);
                    return true;
                }
            }
        }
        open(p);
        return true;
    }
}
