package cn.pymc.funbox;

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
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * PythonMC 趣味玩法盒：随机传送、烟花秀、戴帽子、抛硬币、掷骰子、粒子拖尾、弹跳起飞与趣味菜单。
 */
public class PythonMCFunBox extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.LIGHT_PURPLE + "[趣味玩法] " + ChatColor.RESET;

    private final Random random = new Random();
    private final Map<Integer, String> guiActions = new HashMap<Integer, String>();
    private final Map<UUID, Long> rtpCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Long> jumpCooldown = new HashMap<UUID, Long>();
    private final Set<UUID> trails = new HashSet<UUID>();
    private Particle trailParticle;
    private BukkitTask trailTask;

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
        trailParticle = findParticle("CLOUD", "CRIT", "FIREWORKS_SPARK", "VILLAGER_HAPPY", "HEART");
        buildGuiActions();
        if (getCommand("fun") != null) {
            getCommand("fun").setExecutor(this);
            getCommand("fun").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        trailTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                if (trailParticle == null) {
                    return;
                }
                for (UUID id : new ArrayList<UUID>(trails)) {
                    Player p = Bukkit.getPlayer(id);
                    if (p == null || !p.isOnline()) {
                        trails.remove(id);
                        continue;
                    }
                    Location loc = p.getLocation().add(0.0, 1.0, 0.0);
                    p.getWorld().spawnParticle(trailParticle, loc, 3, 0.18, 0.25, 0.18, 0.01);
                }
            }
        }, 10L, 10L);
        getLogger().info("趣味玩法盒已加载：/fun");
    }

    @Override
    public void onDisable() {
        if (trailTask != null) {
            trailTask.cancel();
        }
        trails.clear();
    }

    private static Particle findParticle(String... names) {
        for (String name : names) {
            try {
                return Particle.valueOf(name);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static Material mat(String... ids) {
        for (String id : ids) {
            Material m = Material.matchMaterial(id);
            if (m != null) {
                return m;
            }
        }
        return Material.PAPER;
    }

    private void buildGuiActions() {
        guiActions.clear();
        guiActions.put(10, "rtp");
        guiActions.put(11, "firework");
        guiActions.put(12, "hat");
        guiActions.put(13, "coin");
        guiActions.put(14, "dice");
        guiActions.put(15, "trail");
        guiActions.put(16, "jump");
        guiActions.put(21, "close");
    }

    private ItemStack makeButton(Material m, String name, String... lore) {
        ItemStack item = new ItemStack(m, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> list = new ArrayList<String>();
            for (String line : lore) {
                list.add(line);
            }
            meta.setLore(list);
            item.setItemMeta(meta);
        }
        return item;
    }

    private Inventory createGui() {
        FunHolder holder = new FunHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, ChatColor.DARK_PURPLE + "趣味玩法菜单");
        holder.setInventory(inv);
        Material glass = mat("PURPLE_STAINED_GLASS_PANE", "STAINED_GLASS_PANE");
        ItemStack pane = makeButton(glass, " ");
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
        inv.setItem(10, makeButton(mat("ENDER_PEARL"), ChatColor.AQUA + "随机传送", ChatColor.GRAY + "传送到附近随机一个安全位置"));
        inv.setItem(11, makeButton(mat("FIREWORK_ROCKET", "FIREWORK"), ChatColor.YELLOW + "放烟花", ChatColor.GRAY + "在周围放 3 发随机烟花"));
        inv.setItem(12, makeButton(mat("LEATHER_HELMET", "GOLDEN_HELMET"), ChatColor.GOLD + "戴帽子", ChatColor.GRAY + "把手里的物品戴到头上"));
        inv.setItem(13, makeButton(mat("GOLD_INGOT", "GOLD_NUGGET"), ChatColor.GOLD + "抛硬币", ChatColor.GRAY + "随机正面或反面"));
        inv.setItem(14, makeButton(mat("SLIME_BALL", "REDSTONE"), ChatColor.GREEN + "掷骰子", ChatColor.GRAY + "掷一个六面骰子"));
        inv.setItem(15, makeButton(mat("BLAZE_POWDER", "SUGAR"), ChatColor.LIGHT_PURPLE + "粒子拖尾", ChatColor.GRAY + "开启 / 关闭身上的粒子拖尾"));
        inv.setItem(16, makeButton(mat("SLIME_BALL", "FEATHER"), ChatColor.AQUA + "弹跳起飞", ChatColor.GRAY + "向面朝方向弹跳起飞"));
        inv.setItem(21, makeButton(mat("BARRIER"), ChatColor.DARK_GRAY + "关闭菜单", ChatColor.GRAY + "关闭趣味玩法菜单"));
        return inv;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof FunHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) {
            return;
        }
        String action = guiActions.get(raw);
        if (action == null) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (action.equals("close")) {
            p.closeInventory();
        } else {
            runFun(p, action);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        trails.remove(id);
        rtpCooldown.remove(id);
        jumpCooldown.remove(id);
    }

    private void runFun(Player p, String action) {
        if (action.equals("rtp")) {
            doRtp(p, 200);
        } else if (action.equals("firework")) {
            doFirework(p, 3);
        } else if (action.equals("hat")) {
            doHat(p);
        } else if (action.equals("coin")) {
            doCoin(p);
        } else if (action.equals("dice")) {
            doDice(p, 6);
        } else if (action.equals("trail")) {
            doTrail(p);
        } else if (action.equals("jump")) {
            doJump(p);
        }
    }

    private boolean coolingDown(Map<UUID, Long> map, Player p, long millis) {
        long now = System.currentTimeMillis();
        Long last = map.get(p.getUniqueId());
        if (last != null && now - last < millis) {
            long sec = (millis - (now - last)) / 1000L + 1L;
            p.sendMessage(PREFIX + ChatColor.YELLOW + "冷却中，还需 " + sec + " 秒。");
            return true;
        }
        map.put(p.getUniqueId(), now);
        return false;
    }

    private void doRtp(Player p, int radius) {
        if (coolingDown(rtpCooldown, p, 30000L)) {
            return;
        }
        if (radius < 50) {
            radius = 50;
        }
        if (radius > 2000) {
            radius = 2000;
        }
        World world = p.getWorld();
        int baseX = p.getLocation().getBlockX();
        int baseZ = p.getLocation().getBlockZ();
        for (int attempt = 0; attempt < 30; attempt++) {
            int x = baseX + random.nextInt(radius * 2 + 1) - radius;
            int z = baseZ + random.nextInt(radius * 2 + 1) - radius;
            if (x < -29000000 || x > 29000000 || z < -29000000 || z > 29000000) {
                continue;
            }
            int y = world.getHighestBlockYAt(x, z);
            if (y < 2 || y > 300) {
                continue;
            }
            Material below = world.getBlockAt(x, y, z).getType();
            if (below == Material.WATER || below == Material.LAVA || below == Material.AIR || !below.isSolid()) {
                continue;
            }
            Location target = new Location(world, x + 0.5, y + 1.0, z + 0.5);
            p.teleport(target);
            p.setFallDistance(0.0F);
            p.sendMessage(PREFIX + ChatColor.GREEN + "已随机传送：X " + x + "  Z " + z);
            return;
        }
        p.sendMessage(PREFIX + ChatColor.YELLOW + "附近没有找到合适的落点，请再试一次。");
    }

    private void doFirework(Player p, int count) {
        if (count < 1) {
            count = 1;
        }
        if (count > 8) {
            count = 8;
        }
        World world = p.getWorld();
        for (int i = 0; i < count; i++) {
            Location loc = p.getLocation().clone().add((random.nextDouble() - 0.5) * 3.0,
                    0.2 + random.nextDouble() * 1.5, (random.nextDouble() - 0.5) * 3.0);
            Entity entity = world.spawnEntity(loc, EntityType.FIREWORK);
            if (!(entity instanceof Firework)) {
                continue;
            }
            Firework fw = (Firework) entity;
            FireworkMeta meta = fw.getFireworkMeta();
            Color c1 = Color.fromRGB(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            Color c2 = Color.fromRGB(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            FireworkEffect.Type type = random.nextBoolean() ? FireworkEffect.Type.BALL : FireworkEffect.Type.BALL_LARGE;
            if (random.nextInt(4) == 0) {
                type = FireworkEffect.Type.STAR;
            }
            meta.addEffect(FireworkEffect.builder().withColor(c1).withFade(c2).with(type)
                    .withFlicker().withTrail().build());
            meta.setPower(1 + random.nextInt(2));
            fw.setFireworkMeta(meta);
        }
        p.sendMessage(PREFIX + ChatColor.GREEN + "已点燃 " + count + " 发烟花！");
    }

    private void doHat(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            p.sendMessage(PREFIX + ChatColor.RED + "你手里没有物品，先把想戴的东西拿在主手。");
            return;
        }
        ItemStack helmet = p.getInventory().getHelmet();
        if (helmet != null && helmet.getType() != Material.AIR) {
            if (p.getInventory().firstEmpty() == -1) {
                p.getWorld().dropItemNaturally(p.getLocation(), helmet);
            } else {
                p.getInventory().addItem(helmet);
            }
        }
        ItemStack one = hand.clone();
        one.setAmount(1);
        if (hand.getAmount() <= 1) {
            p.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(hand);
        }
        p.getInventory().setHelmet(one);
        p.sendMessage(PREFIX + ChatColor.GREEN + "已把手里的物品戴到头上。");
    }

    private void doCoin(Player p) {
        boolean heads = random.nextBoolean();
        p.sendMessage(PREFIX + ChatColor.GOLD + "硬币抛出：" + ChatColor.YELLOW + (heads ? "正面！" : "反面！"));
    }

    private void doDice(Player p, int sides) {
        if (sides < 2) {
            sides = 2;
        }
        if (sides > 100) {
            sides = 100;
        }
        int result = random.nextInt(sides) + 1;
        p.sendMessage(PREFIX + ChatColor.GREEN + "掷出 " + sides + " 面骰子，结果是：" + ChatColor.GOLD + result);
    }

    private void doTrail(Player p) {
        if (trailParticle == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "当前服务端不支持粒子拖尾。");
            return;
        }
        UUID id = p.getUniqueId();
        if (trails.contains(id)) {
            trails.remove(id);
            p.sendMessage(PREFIX + ChatColor.YELLOW + "粒子拖尾已关闭。");
        } else {
            trails.add(id);
            p.sendMessage(PREFIX + ChatColor.GREEN + "粒子拖尾已开启，走动时会留下粒子。");
        }
    }

    private void doJump(Player p) {
        if (coolingDown(jumpCooldown, p, 15000L)) {
            return;
        }
        Vector v = p.getLocation().getDirection().normalize().multiply(0.9);
        v.setY(1.05);
        p.setVelocity(v);
        p.sendMessage(PREFIX + ChatColor.AQUA + "弹跳起飞！");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请在游戏内由玩家使用 /fun。");
            return true;
        }
        Player p = (Player) sender;
        if (args.length == 0 || args[0].equalsIgnoreCase("menu")) {
            p.openInventory(createGui());
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("rtp")) {
            int radius = 200;
            if (args.length >= 2) {
                try {
                    radius = Integer.parseInt(args[1]);
                } catch (Exception ignored) {
                }
            }
            doRtp(p, radius);
            return true;
        }
        if (sub.equals("firework")) {
            int count = 3;
            if (args.length >= 2) {
                try {
                    count = Integer.parseInt(args[1]);
                } catch (Exception ignored) {
                }
            }
            doFirework(p, count);
            return true;
        }
        if (sub.equals("hat")) {
            doHat(p);
            return true;
        }
        if (sub.equals("coin")) {
            doCoin(p);
            return true;
        }
        if (sub.equals("dice")) {
            int sides = 6;
            if (args.length >= 2) {
                try {
                    sides = Integer.parseInt(args[1]);
                } catch (Exception ignored) {
                }
            }
            doDice(p, sides);
            return true;
        }
        if (sub.equals("trail")) {
            doTrail(p);
            return true;
        }
        if (sub.equals("jump")) {
            doJump(p);
            return true;
        }
        p.sendMessage(PREFIX + ChatColor.GOLD + "趣味玩法命令：");
        p.sendMessage(ChatColor.GRAY + "/fun" + ChatColor.DARK_GRAY + "  打开趣味玩法菜单");
        p.sendMessage(ChatColor.GRAY + "/fun rtp [半径] | firework [次数] | hat | coin | dice [面数] | trail | jump");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"menu", "rtp", "firework", "hat", "coin", "dice", "trail", "jump"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
