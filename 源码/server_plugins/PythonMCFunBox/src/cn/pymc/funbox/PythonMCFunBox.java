package cn.pymc.funbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * PythonMC 趣味玩法盒：16 种普通玩家可用的好玩功能。
 */
public class PythonMCFunBox extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.LIGHT_PURPLE + "[趣味玩法] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_PURPLE + "有趣功能";
    private static final String MAGIC_META = "pymc_magic_snowball";

    private final Set<UUID> trailPlayers = new HashSet<UUID>();
    private final Set<UUID> armedMagicSnowball = new HashSet<UUID>();
    private final Map<UUID, Long> cooldowns = new HashMap<UUID, Long>();
    private final Map<String, Long> actionCooldowns = new HashMap<String, Long>();
    private BukkitTask trailTask;
    private int trailTick = 0;

    private static class FunHolder implements InventoryHolder {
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
        if (getCommand("fun") != null) {
            getCommand("fun").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        trailTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickTrail();
            }
        }, 5L, 5L);
        getLogger().info("趣味玩法盒已加载：/fun 打开 20 项玩法并附带小游戏入口");
    }

    @Override
    public void onDisable() {
        if (trailTask != null) {
            trailTask.cancel();
            trailTask = null;
        }
    }

    // ------------------------------------------------------------------
    // 工具方法
    // ------------------------------------------------------------------
    private Material mat(String name, String fallback) {
        Material m = Material.matchMaterial(name);
        if (m == null) {
            m = Material.matchMaterial(fallback);
        }
        return m == null ? Material.PAPER : m;
    }

    private ItemStack button(Material material, String name, String... loreLines) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> lore = new ArrayList<String>();
            for (String s : loreLines) {
                lore.add(s);
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack glass(String name) {
        Material m = mat("BLACK_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        return button(m, name);
    }

    private static String modernParticleName(String n) {
        if ("SMOKE_NORMAL".equals(n)) return "SMOKE";
        if ("SMOKE_LARGE".equals(n)) return "LARGE_SMOKE";
        if ("CRIT_MAGIC".equals(n)) return "ENCHANTED_HIT";
        if ("EXPLOSION_LARGE".equals(n)) return "EXPLOSION_EMITTER";
        if ("EXPLOSION_HUGE".equals(n)) return "EXPLOSION_EMITTER";
        if ("EXPLOSION_NORMAL".equals(n)) return "POOF";
        return null;
    }

    private Particle findParticle(String... names) {
        for (String n : names) {
            try {
                return Particle.valueOf(n);
            } catch (Throwable ignored) {
            }
            String modern = modernParticleName(n);
            if (modern != null) {
                try {
                    return Particle.valueOf(modern);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private void particles(Location loc, int count, double spread, String... names) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Particle p = findParticle(names);
        if (p == null) {
            return;
        }
        try {
            loc.getWorld().spawnParticle(p, loc, count, spread, spread, spread, 0.02);
        } catch (Throwable ignored) {
        }
    }

    private void particles(Location loc, int count, double spreadX, double spreadY, double spreadZ, double speed, String... names) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Particle p = findParticle(names);
        if (p == null) {
            return;
        }
        try {
            loc.getWorld().spawnParticle(p, loc, count, spreadX, spreadY, spreadZ, speed);
        } catch (Throwable ignored) {
        }
    }

    private PotionEffectType potion(String key, String... names) {
        try {
            PotionEffectType t = PotionEffectType.getByKey(NamespacedKey.minecraft(key));
            if (t != null) {
                return t;
            }
        } catch (Throwable ignored) {
        }
        for (String n : names) {
            try {
                PotionEffectType t = PotionEffectType.getByName(n);
                if (t != null) {
                    return t;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void effect(Player p, String key, int seconds, int amplifier, String... fallbackNames) {
        PotionEffectType type = potion(key, fallbackNames);
        if (type == null) {
            return;
        }
        try {
            p.addPotionEffect(new PotionEffect(type, seconds * 20, amplifier, true, true));
        } catch (Throwable ignored) {
        }
    }

    private void sound(Player p, String soundName, float volume, float pitch) {
        try {
            p.playSound(p.getLocation(), soundName, volume, pitch);
        } catch (Throwable ignored) {
        }
    }

    private void msg(Player p, String text) {
        p.sendMessage(PREFIX + text);
    }

    private boolean actionCooling(Player p, String key, int seconds) {
        String k = p.getUniqueId().toString() + ":" + key;
        long now = System.currentTimeMillis();
        Long until = actionCooldowns.get(k);
        if (until != null && until.longValue() > now) {
            long left = (until.longValue() - now) / 1000L + 1L;
            msg(p, ChatColor.YELLOW + "这个功能冷却中，还需 " + left + " 秒。");
            return true;
        }
        actionCooldowns.put(k, Long.valueOf(now + seconds * 1000L));
        return false;
    }

    private Firework spawnRandomFirework(Location loc) {
        try {
            Entity entity = loc.getWorld().spawnEntity(loc, EntityType.FIREWORK);
            if (!(entity instanceof Firework)) {
                if (entity != null) {
                    entity.remove();
                }
                return null;
            }
            Firework fw = (Firework) entity;
            FireworkMeta meta = fw.getFireworkMeta();
            meta.setPower(1);
            Color c1 = Color.fromRGB((int) (Math.random() * 256), (int) (Math.random() * 256), (int) (Math.random() * 256));
            Color c2 = Color.fromRGB((int) (Math.random() * 256), (int) (Math.random() * 256), (int) (Math.random() * 256));
            FireworkEffect.Type[] types = FireworkEffect.Type.values();
            FireworkEffect.Type type = types[(int) (Math.random() * types.length)];
            FireworkEffect effect = FireworkEffect.builder()
                    .with(type)
                    .withColor(c1, c2)
                    .withFade(Color.WHITE)
                    .withFlicker()
                    .withTrail()
                    .build();
            meta.addEffect(effect);
            fw.setFireworkMeta(meta);
            return fw;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 菜单
    // ------------------------------------------------------------------
    private Inventory createMenu(Player p) {
        FunHolder holder = new FunHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, TITLE);
        holder.setInventory(inv);
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, glass(" "));
        }
        inv.setItem(4, button(mat("NETHER_STAR", "COMPASS"), ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "趣味玩法盒 · " + p.getName(),
                ChatColor.GRAY + "普通玩家可自由使用，低破坏玩法集中在这里",
                ChatColor.GRAY + "共 20 种玩法 + 幸运方块与小游戏入口，无需输入命令",
                ChatColor.GRAY + "粒子拖尾：" + (trailPlayers.contains(p.getUniqueId()) ? ChatColor.GREEN + "已开启" : ChatColor.RED + "未开启")));
        // 第一排
        inv.setItem(10, button(mat("ENDER_PEARL", "COMPASS"), ChatColor.AQUA + "随机传送",
                ChatColor.GRAY + "传送到附近一个安全的随机位置",
                ChatColor.YELLOW + "点击立刻传送"));
        inv.setItem(12, button(mat("FIREWORK_ROCKET", "FIREWORK_CHARGE"), ChatColor.RED + "烟花秀",
                ChatColor.GRAY + "在头顶放 3 发绚丽的烟花",
                ChatColor.YELLOW + "点击燃放"));
        inv.setItem(14, button(mat("LEATHER_HELMET", "IRON_HELMET"), ChatColor.YELLOW + "戴帽子",
                ChatColor.GRAY + "把主手物品戴到头上",
                ChatColor.YELLOW + "点击佩戴"));
        inv.setItem(16, button(mat("GOLD_NUGGET", "GOLD_INGOT"), ChatColor.GOLD + "抛硬币",
                ChatColor.GRAY + "随机抛出正面或反面",
                ChatColor.YELLOW + "点击抛硬币"));
        // 第二排
        inv.setItem(19, button(mat("BONE", "QUARTZ"), ChatColor.WHITE + "掷骰子",
                ChatColor.GRAY + "掷出 1 ~ 6 的随机点数",
                ChatColor.YELLOW + "点击掷骰子"));
        inv.setItem(21, button(mat("BLAZE_POWDER", "GLOWSTONE_DUST"),
                trailPlayers.contains(p.getUniqueId()) ? ChatColor.GREEN + "粒子拖尾（已开启）" : ChatColor.AQUA + "粒子拖尾",
                ChatColor.GRAY + "开关身周的粒子拖尾特效",
                ChatColor.YELLOW + "点击切换"));
        inv.setItem(23, button(mat("SLIME_BALL", "SLIME_BLOCK"), ChatColor.GREEN + "弹跳起飞",
                ChatColor.GRAY + "高高弹起，感受弹簧床的快乐",
                ChatColor.YELLOW + "点击起飞"));
        inv.setItem(25, button(mat("SNOWBALL", "PAPER"), ChatColor.AQUA + "魔法雪球",
                ChatColor.GRAY + "获得 8 个魔法雪球，砸中会绽放烟花",
                ChatColor.YELLOW + "点击领取"));
        // 第三排
        inv.setItem(28, button(mat("CHEST", "BOOK"), ChatColor.GOLD + "幸运盲盒",
                ChatColor.GRAY + "免费开盲盒，随机获得奖励",
                ChatColor.GRAY + "冷却 60 秒",
                ChatColor.YELLOW + "点击开盲盒"));
        inv.setItem(30, button(mat("GOLDEN_APPLE", "APPLE"), ChatColor.GOLD + "超级英雄",
                ChatColor.GRAY + "获得 30 秒英雄增益：速度、跳跃、再生、抗性",
                ChatColor.YELLOW + "点击变身"));
        inv.setItem(32, button(mat("FEATHER", "SUGAR"), ChatColor.AQUA + "缓降跳跳乐",
                ChatColor.GRAY + "缓降 + 跳跃提升，弹到空中慢慢飘落",
                ChatColor.YELLOW + "点击开始"));
        inv.setItem(34, button(mat("NOTE_BLOCK", "JUKEBOX"), ChatColor.YELLOW + "音符盒旋律",
                ChatColor.GRAY + "播放一段欢快的音符盒旋律",
                ChatColor.YELLOW + "点击播放"));
        // 第四排
        inv.setItem(37, button(mat("FIREWORK_STAR", "FIREWORK_CHARGE"), ChatColor.LIGHT_PURPLE + "彩虹烟花",
                ChatColor.GRAY + "一口气放出 5 发彩虹烟花",
                ChatColor.YELLOW + "点击燃放"));
        inv.setItem(39, button(mat("CARVED_PUMPKIN", "PUMPKIN"), ChatColor.DARK_GRAY + "幽灵恶作剧",
                ChatColor.GRAY + "吓一吓附近 8 格内的玩家（无害）",
                ChatColor.YELLOW + "点击恶作剧"));
        inv.setItem(41, button(mat("LIGHTNING_ROD", "FLINT"), ChatColor.YELLOW + "无害雷电",
                ChatColor.GRAY + "在面前 6 格放出只带闪光和音效的雷电",
                ChatColor.YELLOW + "点击释放"));
        inv.setItem(43, button(mat("CAKE", "CLOCK"), ChatColor.LIGHT_PURPLE + "彩带派对",
                ChatColor.GRAY + "给附近的玩家来一场彩带派对",
                ChatColor.YELLOW + "点击开派对"));
        // 底部
        inv.setItem(45, button(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(46, button(mat("BONE", "WOLF_SPAWN_EGG"), ChatColor.GOLD + "宠物伙伴",
                ChatColor.GRAY + "召唤一只永不受伤的专属小狗跟着你",
                ChatColor.YELLOW + "点击召唤 / 更换"));
        inv.setItem(47, button(mat("LEATHER_CHESTPLATE", "IRON_CHESTPLATE"), ChatColor.LIGHT_PURPLE + "彩虹盔甲",
                ChatColor.GRAY + "免费获得并穿上一套随机配色的皮革盔甲",
                ChatColor.YELLOW + "点击换装"));
        inv.setItem(48, button(mat("SPONGE", "CHEST"), ChatColor.YELLOW + "幸运方块",
                ChatColor.GRAY + "领取 1 个幸运方块，挖开有惊喜也有恶作剧",
                ChatColor.GRAY + "冷却 12 秒",
                ChatColor.YELLOW + "点击领取"));
        inv.setItem(49, button(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭",
                ChatColor.GRAY + "关闭趣味玩法菜单"));
        inv.setItem(50, button(mat("ENDER_CHEST", "CHEST"), ChatColor.DARK_AQUA + "随身末影箱",
                ChatColor.GRAY + "随时打开你的末影箱存取物品",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(51, button(mat("FIREWORK_STAR", "NETHER_STAR"), ChatColor.LIGHT_PURPLE + "小游戏大厅",
                ChatColor.GRAY + "打开 17 种小游戏的集合大厅",
                ChatColor.YELLOW + "点击打开"));
        inv.setItem(52, button(mat("SNOWBALL", "TNT"), ChatColor.AQUA + "更多小游戏",
                ChatColor.GRAY + "彩弹大战、炸弹人、玻璃桥等 8 种新玩法",
                ChatColor.YELLOW + "点击打开"));
        return inv;
    }

    private void openMenu(Player p) {
        p.openInventory(createMenu(p));
    }

    private void openMainMenu(Player p) {
        if (!Bukkit.dispatchCommand(p, "b")) {
            p.closeInventory();
        }
    }


    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "该命令只能在游戏内使用。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length >= 1 && args[0].equalsIgnoreCase("trail")) {
            toggleTrail(p);
            return true;
        }
        openMenu(p);
        return true;
    }

    // ------------------------------------------------------------------
    // 原有 7 项玩法
    // ------------------------------------------------------------------
    private void randomTeleport(Player p) {
        if (actionCooling(p, "rtp", 5)) {
            return;
        }
        Location origin = p.getLocation();
        Location best = null;
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = Math.random() * Math.PI * 2.0;
            double dist = 20.0 + Math.random() * 80.0;
            int x = origin.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            int z = origin.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
            if (origin.getWorld() == null) {
                return;
            }
            Location candidate = origin.getWorld().getHighestBlockAt(x, z).getLocation().add(0.5, 1.0, 0.5);
            if (!origin.getWorld().getWorldBorder().isInside(candidate)) {
                continue;
            }
            Material below = candidate.clone().subtract(0, 1, 0).getBlock().getType();
            if (below == Material.AIR || below == Material.LAVA || below == Material.WATER) {
                continue;
            }
            best = candidate;
            break;
        }
        if (best == null) {
            msg(p, ChatColor.RED + "附近没有找到安全的传送点，请换个地方再试。");
            return;
        }
        particles(origin.clone().add(0, 1, 0), 30, 0.6, "PORTAL", "REVERSE_PORTAL", "END_ROD");
        p.teleport(best);
        particles(best.clone().add(0, 1, 0), 30, 0.6, "PORTAL", "REVERSE_PORTAL", "END_ROD");
        sound(p, "entity.enderman.teleport", 1.0f, 1.1f);
        msg(p, ChatColor.GREEN + "随机传送到 (" + best.getBlockX() + ", " + best.getBlockY() + ", " + best.getBlockZ() + ")！");
    }

    private void fireworkShow(Player p) {
        if (actionCooling(p, "fw", 3)) {
            return;
        }
        Location loc = p.getLocation().add(0, 1, 0);
        for (int i = 0; i < 3; i++) {
            spawnRandomFirework(loc);
        }
        sound(p, "entity.firework_rocket.launch", 1.0f, 1.0f);
        msg(p, ChatColor.RED + "烟花秀开始！");
    }

    private void hat(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            msg(p, ChatColor.YELLOW + "主手没有物品，先把想戴的东西拿在手里。");
            return;
        }
        ItemStack hat = hand.clone();
        hat.setAmount(1);
        ItemStack old = p.getInventory().getHelmet();
        if (hand.getAmount() <= 1) {
            p.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(hand);
        }
        if (old != null && old.getType() != Material.AIR) {
            HashMap<Integer, ItemStack> left = p.getInventory().addItem(old);
            for (ItemStack it : left.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), it);
            }
        }
        p.getInventory().setHelmet(hat);
        sound(p, "item.armor.equip_leather", 1.0f, 1.2f);
        msg(p, ChatColor.GREEN + "帽子已戴好！");
    }

    private void coinFlip(Player p) {
        boolean heads = Math.random() < 0.5;
        sound(p, "entity.experience_orb.pickup", 1.0f, heads ? 1.4f : 0.8f);
        p.sendTitle(heads ? ChatColor.GOLD + "正面！" : ChatColor.GRAY + "反面！", ChatColor.YELLOW + "硬币抛出了" + (heads ? "正面" : "反面"), 5, 25, 10);
        particles(p.getLocation().add(0, 1.5, 0), 12, 0.3, "CRIT", "END_ROD", "CLOUD");
        msg(p, ChatColor.YELLOW + "硬币结果：" + (heads ? ChatColor.GOLD + "正面" : ChatColor.WHITE + "反面"));
    }

    private void diceRoll(Player p) {
        int n = (int) (Math.random() * 6) + 1;
        sound(p, "entity.arrow.hit_player", 1.0f, 0.8f + n * 0.1f);
        p.sendTitle(ChatColor.AQUA + "骰子：" + n, ChatColor.YELLOW + "你掷出了 " + n + " 点", 5, 25, 10);
        particles(p.getLocation().add(0, 1.5, 0), 15, 0.3, "CRIT", "END_ROD", "CLOUD");
        msg(p, ChatColor.AQUA + "骰子点数：" + ChatColor.GOLD + n);
    }

    private void toggleTrail(Player p) {
        UUID id = p.getUniqueId();
        if (trailPlayers.contains(id)) {
            trailPlayers.remove(id);
            msg(p, ChatColor.YELLOW + "粒子拖尾已关闭。");
        } else {
            trailPlayers.add(id);
            msg(p, ChatColor.GREEN + "粒子拖尾已开启！");
        }
    }

    private void tickTrail() {
        trailTick++;
        if (trailPlayers.isEmpty()) {
            return;
        }
        String[][] palettes = new String[][] {
            {"END_ROD", "CRIT", "CLOUD"}, {"HEART", "VILLAGER_HAPPY", "HAPPY_VILLAGER"},
            {"FLAME", "SMOKE_NORMAL", "SMOKE"}, {"DRAGON_BREATH", "SPELL_MOB", "ENCHANTMENT_TABLE"}
        };
        String[] palette = palettes[trailTick % palettes.length];
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (trailPlayers.contains(p.getUniqueId())) {
                particles(p.getLocation().add(0, 0.2, 0), 3, 0.25, palette);
            }
        }
    }

    private void bounce(Player p) {
        if (actionCooling(p, "bounce", 3)) {
            return;
        }
        Vector v = p.getVelocity();
        v.setY(Math.max(0.8, v.getY() + 1.2));
        p.setVelocity(v);
        particles(p.getLocation(), 20, 0.5, "SLIME", "ITEM_SLIME", "CLOUD");
        sound(p, "entity.slime.jump", 1.0f, 1.2f);
        msg(p, ChatColor.GREEN + "弹跳起飞！");
    }

    // ------------------------------------------------------------------
    // 新增 9 项玩法
    // ------------------------------------------------------------------
    private void magicSnowball(Player p) {
        if (actionCooling(p, "snow", 3)) {
            return;
        }
        armedMagicSnowball.add(p.getUniqueId());
        ItemStack snow = new ItemStack(mat("SNOWBALL", "PAPER"), 8);
        ItemMeta meta = snow.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "魔法雪球");
            meta.setLore(Arrays.asList(ChatColor.GRAY + "砸中后会绽放烟花"));
            snow.setItemMeta(meta);
        }
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(snow);
        for (ItemStack it : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), it);
        }
        msg(p, ChatColor.AQUA + "获得 8 个魔法雪球，扔出去试试吧！");
        sound(p, "entity.snowball.throw", 1.0f, 1.3f);
    }

    private void luckyBox(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        Long until = cooldowns.get(id);
        if (until != null && until.longValue() > now) {
            long left = (until.longValue() - now) / 1000L + 1L;
            msg(p, ChatColor.YELLOW + "幸运盲盒冷却中，还需 " + left + " 秒。");
            return;
        }
        cooldowns.put(id, Long.valueOf(now + 60000L));
        int roll = (int) (Math.random() * 8);
        if (roll == 0) {
            p.getInventory().addItem(new ItemStack(mat("DIAMOND", "EMERALD"), 3));
            msg(p, ChatColor.GREEN + "盲盒开出：钻石 ×3！");
        } else if (roll == 1) {
            p.getInventory().addItem(new ItemStack(mat("EMERALD", "DIAMOND"), 8));
            msg(p, ChatColor.GREEN + "盲盒开出：绿宝石 ×8！");
        } else if (roll == 2) {
            p.getInventory().addItem(new ItemStack(mat("GOLDEN_APPLE", "APPLE"), 2));
            msg(p, ChatColor.GREEN + "盲盒开出：金苹果 ×2！");
        } else if (roll == 3) {
            p.getInventory().addItem(new ItemStack(mat("EXPERIENCE_BOTTLE", "POTION"), 8));
            msg(p, ChatColor.GREEN + "盲盒开出：附魔之瓶 ×8！");
        } else if (roll == 4) {
            p.getInventory().addItem(new ItemStack(mat("IRON_INGOT", "IRON_BLOCK"), 16));
            msg(p, ChatColor.GREEN + "盲盒开出：铁锭 ×16！");
        } else if (roll == 5) {
            effect(p, "speed", 30, 1, "SPEED");
            effect(p, "jump_boost", 30, 1, "JUMP");
            msg(p, ChatColor.LIGHT_PURPLE + "盲盒开出：30 秒速度与跳跃提升！");
        } else if (roll == 6) {
            for (int i = 0; i < 2; i++) {
                spawnRandomFirework(p.getLocation().add(0, 1, 0));
            }
            msg(p, ChatColor.LIGHT_PURPLE + "盲盒开出：烟花庆祝！");
        } else {
            msg(p, ChatColor.GRAY + "盲盒是空的……什么都没有，再试一次吧！");
        }
        sound(p, "entity.experience_orb.pickup", 1.0f, 1.1f);
        particles(p.getLocation().add(0, 1, 0), 20, 0.4, "FIREWORKS_SPARK", "FIREWORK", "CRIT");
    }

    private void superHero(Player p) {
        if (actionCooling(p, "hero", 10)) {
            return;
        }
        effect(p, "speed", 30, 1, "SPEED");
        effect(p, "jump_boost", 30, 2, "JUMP");
        effect(p, "regeneration", 30, 1, "REGENERATION");
        effect(p, "resistance", 30, 1, "DAMAGE_RESISTANCE");
        sound(p, "entity.player.levelup", 1.0f, 1.2f);
        particles(p.getLocation().add(0, 1, 0), 30, 0.5, "TOTEM", "VILLAGER_HAPPY", "HAPPY_VILLAGER");
        msg(p, ChatColor.GOLD + "超级英雄增益已激活 30 秒！");
    }

    private void slowFallBounce(Player p) {
        if (actionCooling(p, "jumpfun", 5)) {
            return;
        }
        effect(p, "slow_falling", 20, 1, "SLOW_FALLING");
        effect(p, "jump_boost", 20, 3, "JUMP");
        Vector v = p.getVelocity();
        v.setY(0.9);
        p.setVelocity(v);
        particles(p.getLocation(), 18, 0.4, "CLOUD", "SNOWFLAKE", "ITEM_SNOWBALL");
        sound(p, "entity.rabbit.jump", 1.0f, 1.4f);
        msg(p, ChatColor.AQUA + "缓降跳跳乐开始，尽情往上跳吧！");
    }

    private void noteMelody(final Player p) {
        if (actionCooling(p, "note", 4)) {
            return;
        }
        final float[] notes = new float[] {0.6f, 0.7f, 0.8f, 1.0f, 1.2f, 1.0f, 0.8f, 0.7f,
                0.6f, 0.8f, 1.0f, 1.2f, 1.4f, 1.2f, 1.0f, 0.8f};
        msg(p, ChatColor.YELLOW + "音符盒开始演奏啦！");
        new BukkitRunnable() {
            int index = 0;
            boolean first = true;

            @Override
            public void run() {
                if (first) {
                    first = false;
                    try {
                        p.playSound(p.getLocation(), "block.note_block.harp", 1.0f, notes[0]);
                    } catch (Throwable ignored) {
                    }
                    particles(p.getLocation().add(0, 2.0, 0), 4, 0.3, "NOTE", "VILLAGER_HAPPY", "HAPPY_VILLAGER");
                    index = 1;
                    return;
                }
                if (index >= notes.length) {
                    cancel();
                    return;
                }
                try {
                    p.playSound(p.getLocation(), "block.note_block.harp", 1.0f, notes[index]);
                } catch (Throwable ignored) {
                }
                particles(p.getLocation().add(0, 2.0, 0), 4, 0.3, "NOTE", "VILLAGER_HAPPY", "HAPPY_VILLAGER");
                index++;
            }
        }.runTaskTimer(this, 0L, 4L);
    }

    private void rainbowFireworks(Player p) {
        if (actionCooling(p, "rainbow", 4)) {
            return;
        }
        Location loc = p.getLocation().add(0, 1, 0);
        for (int i = 0; i < 5; i++) {
            spawnRandomFirework(loc);
        }
        sound(p, "entity.firework_rocket.launch", 1.0f, 1.3f);
        msg(p, ChatColor.LIGHT_PURPLE + "五发彩虹烟花升空！");
    }

    private void ghostPrank(Player p) {
        if (actionCooling(p, "ghost", 8)) {
            return;
        }
        int count = 0;
        for (Player target : p.getWorld().getPlayers()) {
            if (target.getUniqueId().equals(p.getUniqueId())) {
                continue;
            }
            if (target.getLocation().distanceSquared(p.getLocation()) <= 64.0) {
                effect(target, "blindness", 4, 0, "BLINDNESS");
                sound(target, "entity.enderman.stare", 0.8f, 0.7f);
                particles(target.getLocation().add(0, 1, 0), 25, 0.5, "SMOKE_LARGE", "LARGE_SMOKE", "SMOKE_NORMAL", "SMOKE");
                target.sendMessage(PREFIX + ChatColor.DARK_GRAY + "一阵阴风吹过，好像有幽灵在附近……");
                count++;
            }
        }
        if (count == 0) {
            msg(p, ChatColor.YELLOW + "附近没有可以恶作剧的玩家。");
        } else {
            msg(p, ChatColor.DARK_GRAY + "幽灵恶作剧成功，吓到了 " + count + " 位玩家！");
        }
        sound(p, "entity.enderman.teleport", 0.7f, 0.6f);
    }

    private void harmlessLightning(Player p) {
        if (actionCooling(p, "lightning", 5)) {
            return;
        }
        Vector dir = p.getLocation().getDirection().clone();
        dir.setY(0);
        if (dir.lengthSquared() < 0.0001) {
            dir = new Vector(1, 0, 0);
        }
        dir.normalize().multiply(6);
        Location target = p.getLocation().clone().add(dir);
        if (target.getWorld() == null) {
            return;
        }
        int y = target.getWorld().getHighestBlockYAt(target.getBlockX(), target.getBlockZ());
        target.setY(Math.max(y, target.getBlockY()));
        target.getWorld().strikeLightningEffect(target);
        sound(p, "entity.lightning_bolt.thunder", 1.0f, 1.2f);
        msg(p, ChatColor.YELLOW + "无害雷电已落下，只有闪光和声音，不会造成伤害。");
    }

    private void confettiParty(Player p) {
        if (actionCooling(p, "party", 5)) {
            return;
        }
        int count = 0;
        for (Player target : p.getWorld().getPlayers()) {
            if (target.getLocation().distanceSquared(p.getLocation()) <= 100.0) {
                particles(target.getLocation().add(0, 1.5, 0), 40, 0.8, "VILLAGER_HAPPY", "HAPPY_VILLAGER", "TOTEM", "HEART");
                sound(target, "entity.player.levelup", 0.8f, 1.6f);
                effect(target, "speed", 10, 0, "SPEED");
                target.sendMessage(PREFIX + ChatColor.LIGHT_PURPLE + "彩带派对开始啦！");
                spawnRandomFirework(target.getLocation().add(0, 1, 0));
                count++;
            }
        }
        msg(p, ChatColor.LIGHT_PURPLE + "彩带派对邀请了 " + count + " 位玩家一起狂欢！");
    }

    // ------------------------------------------------------------------
    // 事件
    // ------------------------------------------------------------------
    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof FunHolder)) {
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
        if (raw == 10) {
            randomTeleport(p);
        } else if (raw == 12) {
            fireworkShow(p);
        } else if (raw == 14) {
            hat(p);
        } else if (raw == 16) {
            coinFlip(p);
        } else if (raw == 19) {
            diceRoll(p);
        } else if (raw == 21) {
            toggleTrail(p);
            openMenu(p);
        } else if (raw == 23) {
            bounce(p);
        } else if (raw == 25) {
            magicSnowball(p);
            openMenu(p);
        } else if (raw == 28) {
            luckyBox(p);
        } else if (raw == 30) {
            superHero(p);
        } else if (raw == 32) {
            slowFallBounce(p);
        } else if (raw == 34) {
            noteMelody(p);
        } else if (raw == 37) {
            rainbowFireworks(p);
        } else if (raw == 39) {
            ghostPrank(p);
        } else if (raw == 41) {
            harmlessLightning(p);
        } else if (raw == 43) {
            confettiParty(p);
        } else if (raw == 45) {
            p.closeInventory();
            openMainMenu(p);
        } else if (raw == 46) {
            petCompanion(p);
        } else if (raw == 47) {
            rainbowArmor(p);
        } else if (raw == 48) {
            giveLuckyBlock(p);
        } else if (raw == 49) {
            p.closeInventory();
        } else if (raw == 50) {
            p.closeInventory();
            p.openInventory(p.getEnderChest());
        } else if (raw == 51) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "arcade");
        } else if (raw == 52) {
            p.closeInventory();
            Bukkit.dispatchCommand(p, "party");
        }
    }


    private static final String PET_META = "pymc_fun_pet_owner";

    private void petCompanion(Player p) {
        if (actionCooling(p, "pet", 8)) {
            return;
        }
        for (Entity e : p.getWorld().getEntities()) {
            if (e.hasMetadata(PET_META)) {
                try {
                    String owner = e.getMetadata(PET_META).get(0).asString();
                    if (owner != null && owner.equals(p.getUniqueId().toString())) {
                        e.remove();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            Wolf wolf = p.getWorld().spawn(p.getLocation().add(1.0, 0, 0), Wolf.class);
            wolf.setBaby();
            wolf.setTamed(true);
            wolf.setOwner(p);
            wolf.setCustomName(ChatColor.GOLD + p.getName() + " 的小狗");
            wolf.setCustomNameVisible(true);
            wolf.setInvulnerable(true);
            wolf.setPersistent(true);
            wolf.setRemoveWhenFarAway(false);
            wolf.setMetadata(PET_META, new FixedMetadataValue(this, p.getUniqueId().toString()));
            particles(wolf.getLocation().add(0, 0.6, 0), 22, 0.5, "HEART", "VILLAGER_HAPPY", "HAPPY_VILLAGER");
            sound(p, "entity.wolf.ambient", 1.0f, 1.3f);
            msg(p, ChatColor.GOLD + "宠物伙伴已召唤！它会一直跟着你，而且不会受伤。");
        } catch (Throwable t) {
            msg(p, ChatColor.RED + "召唤宠物失败，请换个空旷的位置再试。");
        }
    }

    private void rainbowArmor(Player p) {
        if (actionCooling(p, "rainbowarmor", 5)) {
            return;
        }
        Material[] mats = new Material[] {mat("LEATHER_HELMET", "IRON_HELMET"), mat("LEATHER_CHESTPLATE", "IRON_CHESTPLATE"),
                mat("LEATHER_LEGGINGS", "IRON_LEGGINGS"), mat("LEATHER_BOOTS", "IRON_BOOTS")};
        ItemStack[] armor = new ItemStack[4];
        for (int i = 0; i < mats.length; i++) {
            ItemStack item = new ItemStack(mats[i]);
            if (item.getItemMeta() instanceof LeatherArmorMeta) {
                LeatherArmorMeta meta = (LeatherArmorMeta) item.getItemMeta();
                meta.setColor(Color.fromRGB(80 + (int) (Math.random() * 176), 80 + (int) (Math.random() * 176), 80 + (int) (Math.random() * 176)));
                meta.setDisplayName(ChatColor.LIGHT_PURPLE + "彩虹盔甲");
                item.setItemMeta(meta);
            }
            armor[i] = item;
        }
        p.getInventory().setHelmet(armor[0]);
        p.getInventory().setChestplate(armor[1]);
        p.getInventory().setLeggings(armor[2]);
        p.getInventory().setBoots(armor[3]);
        sound(p, "item.armor.equip_leather", 1.0f, 1.2f);
        particles(p.getLocation().add(0, 1.0, 0), 30, 0.6, "VILLAGER_HAPPY", "HAPPY_VILLAGER", "CRIT");
        msg(p, ChatColor.LIGHT_PURPLE + "你换上了一套随机配色的彩虹皮革盔甲！");
    }

    private void giveLuckyBlock(Player p) {
        if (actionCooling(p, "luckygrant", 12)) {
            return;
        }
        boolean ok = false;
        try {
            ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "luckyblock give " + p.getName() + " 1");
        } catch (Throwable ignored) {
        }
        if (ok) {
            sound(p, "entity.experience_orb.pickup", 1.0f, 1.2f);
            msg(p, ChatColor.YELLOW + "已领取 1 个幸运方块，放到地上挖开试试手气！");
        } else {
            msg(p, ChatColor.RED + "幸运方块插件当前不可用。");
        }
    }

    @EventHandler
    public void onProjectileLaunch(ProjectileLaunchEvent e) {
        Projectile proj = e.getEntity();
        if (!(proj.getShooter() instanceof Player)) {
            return;
        }
        Player p = (Player) proj.getShooter();
        if (!(proj instanceof org.bukkit.entity.Snowball)) {
            return;
        }
        if (armedMagicSnowball.remove(p.getUniqueId())) {
            try {
                proj.setMetadata(MAGIC_META, new FixedMetadataValue(this, Boolean.TRUE));
            } catch (Throwable ignored) {
            }
        }
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent e) {
        Projectile proj = e.getEntity();
        if (!proj.hasMetadata(MAGIC_META)) {
            return;
        }
        Location loc = proj.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        for (int i = 0; i < 2; i++) {
            spawnRandomFirework(loc);
        }
        particles(loc, 40, 0.8, "FIREWORKS_SPARK", "FIREWORK", "SNOWFLAKE", "CRIT");
        worldPlaySound(loc, "entity.firework_rocket.blast", 1.0f, 1.2f);
        Entity hit = e.getHitEntity();
        if (hit instanceof LivingEntity && !(hit instanceof Player)) {
            LivingEntity le = (LivingEntity) hit;
            le.setVelocity(le.getVelocity().setY(0.5));
        }
    }

    private void worldPlaySound(Location loc, String soundName, float volume, float pitch) {
        try {
            loc.getWorld().playSound(loc, soundName, volume, pitch);
        } catch (Throwable ignored) {
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = e.getItem();
        if (item == null || item.getItemMeta() == null || !item.getItemMeta().hasDisplayName()) {
            return;
        }
        String name = ChatColor.stripColor(item.getItemMeta().getDisplayName());
        if (name != null && name.equals("魔法雪球")) {
            armedMagicSnowball.add(e.getPlayer().getUniqueId());
        }
    }
}
