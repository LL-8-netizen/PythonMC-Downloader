package cn.pymc.pvp;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * PythonMC PVP 系统：个人 PVP 开关、世界 PVP 开关、击杀统计、连杀播报与 PVP 套装。
 */
public class PythonMCPvP extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.RED + "[PVP] " + ChatColor.RESET;

    private final Map<UUID, PlayerStats> stats = new HashMap<UUID, PlayerStats>();
    private final Set<UUID> optOut = new HashSet<UUID>();
    private final Map<UUID, Long> kitCooldown = new HashMap<UUID, Long>();
    private File dataFile;
    private BukkitTask saveTask;

    private static class PlayerStats {
        String name = "玩家";
        int kills;
        int deaths;
        int streak;
        int best;
    }

    @Override
    public void onEnable() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "stats.yml");
        loadStats();
        if (getCommand("pvp") != null) {
            getCommand("pvp").setExecutor(this);
            getCommand("pvp").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        saveTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                saveStats();
            }
        }, 6000L, 6000L);
        getLogger().info("PVP 系统已加载：/pvp");
    }

    @Override
    public void onDisable() {
        if (saveTask != null) {
            saveTask.cancel();
        }
        saveStats();
    }

    private PlayerStats getStats(UUID id, String fallbackName) {
        PlayerStats s = stats.get(id);
        if (s == null) {
            s = new PlayerStats();
            s.name = fallbackName == null ? "玩家" : fallbackName;
            stats.put(id, s);
        } else if (fallbackName != null && fallbackName.length() > 0) {
            s.name = fallbackName;
        }
        return s;
    }

    private void loadStats() {
        stats.clear();
        optOut.clear();
        if (dataFile == null || !dataFile.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players != null) {
            for (String key : players.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    PlayerStats s = new PlayerStats();
                    s.name = players.getString(key + ".name", "玩家");
                    s.kills = players.getInt(key + ".kills", 0);
                    s.deaths = players.getInt(key + ".deaths", 0);
                    s.streak = players.getInt(key + ".streak", 0);
                    s.best = players.getInt(key + ".best", 0);
                    stats.put(id, s);
                } catch (Exception ignored) {
                }
            }
        }
        for (String key : yaml.getStringList("opt-out")) {
            try {
                optOut.add(UUID.fromString(key));
            } catch (Exception ignored) {
            }
        }
    }

    private void saveStats() {
        if (dataFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<UUID, PlayerStats> e : stats.entrySet()) {
                String base = "players." + e.getKey().toString() + ".";
                PlayerStats s = e.getValue();
                yaml.set(base + "name", s.name);
                yaml.set(base + "kills", s.kills);
                yaml.set(base + "deaths", s.deaths);
                yaml.set(base + "streak", s.streak);
                yaml.set(base + "best", s.best);
            }
            List<String> off = new ArrayList<String>();
            for (UUID id : optOut) {
                off.add(id.toString());
            }
            yaml.set("opt-out", off);
            yaml.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存 PVP 数据失败：" + ex.getMessage());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerStats s = stats.get(p.getUniqueId());
        if (s != null) {
            s.name = p.getName();
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        PlayerStats ks = getStats(killer.getUniqueId(), killer.getName());
        PlayerStats vs = getStats(victim.getUniqueId(), victim.getName());
        ks.kills++;
        ks.streak++;
        if (ks.streak > ks.best) {
            ks.best = ks.streak;
        }
        vs.deaths++;
        vs.streak = 0;
        double heal = killer.getHealth() + 4.0;
        killer.setHealth(Math.min(killer.getMaxHealth(), heal));
        e.setDeathMessage(ChatColor.RED + victim.getName() + ChatColor.GRAY + " 被 " + ChatColor.GOLD
                + killer.getName() + ChatColor.GRAY + " 击败（连杀 " + ks.streak + "）");
        killer.sendMessage(PREFIX + ChatColor.GREEN + "击败 " + victim.getName() + "，当前连杀 " + ks.streak + "。");
        if (ks.streak >= 3 && ks.streak % 3 == 0) {
            Bukkit.broadcastMessage(PREFIX + ChatColor.GOLD + killer.getName() + " 已经连杀 " + ks.streak + " 名玩家！");
        }
        if (ks.streak > 0 && ks.streak % 5 == 0) {
            Material apple = Material.matchMaterial("GOLDEN_APPLE");
            if (apple != null) {
                killer.getInventory().addItem(new ItemStack(apple, 1));
                killer.sendMessage(PREFIX + ChatColor.GOLD + "连杀奖励：获得 1 个金苹果。");
            }
        }
        saveStats();
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player attacker = null;
        if (e.getDamager() instanceof Player) {
            attacker = (Player) e.getDamager();
        } else if (e.getDamager() instanceof Projectile) {
            Object shooter = ((Projectile) e.getDamager()).getShooter();
            if (shooter instanceof Player) {
                attacker = (Player) shooter;
            }
        }
        if (attacker == null) {
            return;
        }
        Player victim = (Player) e.getEntity();
        if (attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        if (!victim.getWorld().getPVP()) {
            e.setCancelled(true);
            attacker.sendMessage(PREFIX + ChatColor.RED + "当前世界没有开启 PVP。");
            return;
        }
        if (optOut.contains(attacker.getUniqueId()) || optOut.contains(victim.getUniqueId())) {
            e.setCancelled(true);
            attacker.sendMessage(PREFIX + ChatColor.RED + "无法攻击：你或对方关闭了个人 PVP。");
        }
    }

    private void giveKit(Player p) {
        String[] ids = new String[] {"STONE_SWORD", "BOW", "ARROW", "GOLDEN_APPLE", "LEATHER_CHESTPLATE"};
        int[] amounts = new int[] {1, 1, 16, 2, 1};
        for (int i = 0; i < ids.length; i++) {
            Material m = Material.matchMaterial(ids[i]);
            if (m != null) {
                p.getInventory().addItem(new ItemStack(m, amounts[i]));
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "用法：/pvp <on|off|stats|top|kit>");
                return true;
            }
            Player p = (Player) sender;
            UUID id = p.getUniqueId();
            if (optOut.contains(id)) {
                optOut.remove(id);
                p.sendMessage(PREFIX + ChatColor.GREEN + "个人 PVP 已开启，你可以和其他玩家战斗了。");
            } else {
                optOut.add(id);
                p.sendMessage(PREFIX + ChatColor.YELLOW + "个人 PVP 已关闭，其他玩家无法攻击你，你也无法攻击玩家。");
            }
            saveStats();
            return true;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("on") || sub.equals("off")) {
            if (!sender.hasPermission("pythonmc.pvp.admin")) {
                sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限切换世界 PVP。");
                return true;
            }
            boolean flag = sub.equals("on");
            if (sender instanceof Player) {
                ((Player) sender).getWorld().setPVP(flag);
            } else {
                for (World w : Bukkit.getWorlds()) {
                    w.setPVP(flag);
                }
            }
            Bukkit.broadcastMessage(PREFIX + (flag ? ChatColor.GREEN + "服务器 PVP 已开启！" : ChatColor.YELLOW + "服务器 PVP 已关闭。"));
            return true;
        }
        if (sub.equals("stats")) {
            UUID id;
            String name;
            if (args.length >= 2) {
                Player target = findOnline(args[1]);
                if (target != null) {
                    id = target.getUniqueId();
                    name = target.getName();
                } else {
                    org.bukkit.OfflinePlayer off = Bukkit.getOfflinePlayer(args[1]);
                    if (off == null || (off.getName() == null && !stats.containsKey(off.getUniqueId()))) {
                        sender.sendMessage(PREFIX + ChatColor.RED + "找不到玩家：" + args[1]);
                        return true;
                    }
                    id = off.getUniqueId();
                    name = off.getName() == null ? args[1] : off.getName();
                }
            } else if (sender instanceof Player) {
                Player p = (Player) sender;
                id = p.getUniqueId();
                name = p.getName();
            } else {
                sender.sendMessage(PREFIX + "用法：/pvp stats <玩家>");
                return true;
            }
            PlayerStats s = stats.get(id);
            if (s == null) {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + name + " 还没有 PVP 记录。");
                return true;
            }
            double kd = s.deaths == 0 ? (double) s.kills : (double) s.kills / (double) s.deaths;
            sender.sendMessage(PREFIX + ChatColor.GOLD + s.name + ChatColor.YELLOW + " 的 PVP 战绩：");
            sender.sendMessage(ChatColor.GRAY + "  击杀 " + ChatColor.WHITE + s.kills
                    + ChatColor.GRAY + "  死亡 " + ChatColor.WHITE + s.deaths
                    + ChatColor.GRAY + "  K/D " + ChatColor.WHITE + String.format("%.2f", kd));
            sender.sendMessage(ChatColor.GRAY + "  当前连杀 " + ChatColor.WHITE + s.streak
                    + ChatColor.GRAY + "  最高连杀 " + ChatColor.WHITE + s.best);
            return true;
        }
        if (sub.equals("top")) {
            List<Map.Entry<UUID, PlayerStats>> list = new ArrayList<Map.Entry<UUID, PlayerStats>>(stats.entrySet());
            Collections.sort(list, new Comparator<Map.Entry<UUID, PlayerStats>>() {
                @Override
                public int compare(Map.Entry<UUID, PlayerStats> a, Map.Entry<UUID, PlayerStats> b) {
                    return Integer.compare(b.getValue().kills, a.getValue().kills);
                }
            });
            sender.sendMessage(PREFIX + ChatColor.GOLD + "PVP 击杀排行榜：");
            int n = Math.min(10, list.size());
            if (n == 0) {
                sender.sendMessage(ChatColor.GRAY + "  暂无记录。");
                return true;
            }
            for (int i = 0; i < n; i++) {
                PlayerStats s = list.get(i).getValue();
                sender.sendMessage(ChatColor.GRAY + "  " + (i + 1) + ". " + ChatColor.WHITE + s.name
                        + ChatColor.GRAY + "  击杀 " + s.kills + "  死亡 " + s.deaths);
            }
            return true;
        }
        if (sub.equals("kit")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以领取 PVP 套装。");
                return true;
            }
            Player p = (Player) sender;
            long now = System.currentTimeMillis();
            Long last = kitCooldown.get(p.getUniqueId());
            if (last != null && now - last < 60000L) {
                long sec = (60000L - (now - last)) / 1000L + 1;
                p.sendMessage(PREFIX + ChatColor.YELLOW + "套装冷却中，还需 " + sec + " 秒。");
                return true;
            }
            kitCooldown.put(p.getUniqueId(), now);
            giveKit(p);
            p.sendMessage(PREFIX + ChatColor.GREEN + "已领取 PVP 套装：石剑、弓、箭、金苹果和皮甲。");
            return true;
        }
        sender.sendMessage(PREFIX + "用法：/pvp [on|off|stats [玩家]|top|kit]");
        return true;
    }

    private Player findOnline(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) {
            return p;
        }
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.getName().equalsIgnoreCase(name)) {
                return o;
            }
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"on", "off", "stats", "top", "kit"};
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase())) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("stats")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(args[1].toLowerCase())) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}
