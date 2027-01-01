package cn.pymc.serverguard;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * PythonMC 服务器管家：维护模式、全服公告、自动提示、服务器状态、清理掉落物与保存世界。
 */
public class PythonMCServerGuard extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.DARK_AQUA + "[服务器管家] " + ChatColor.RESET;

    private final Map<String, Long> firstJoinHint = new HashMap<String, Long>();
    private final Random random = new Random();
    private boolean maintenance = false;
    private long startedAt = 0L;
    private BukkitTask broadcastTask;
    private File stateFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        stateFile = new File(getDataFolder(), "state.yml");
        loadState();
        startedAt = System.currentTimeMillis();
        if (getCommand("serverguard") != null) {
            getCommand("serverguard").setExecutor(this);
            getCommand("serverguard").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        startBroadcastTask();
        getLogger().info("服务器管家已加载：/sg");
    }

    @Override
    public void onDisable() {
        if (broadcastTask != null) {
            broadcastTask.cancel();
        }
        saveState();
    }

    private void loadState() {
        if (stateFile != null && stateFile.isFile()) {
            try {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(stateFile);
                maintenance = y.getBoolean("maintenance", false);
            } catch (Exception ignored) {
            }
        }
    }

    private void saveState() {
        if (stateFile == null) {
            return;
        }
        try {
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }
            YamlConfiguration y = new YamlConfiguration();
            y.set("maintenance", maintenance);
            y.save(stateFile);
        } catch (Exception ex) {
            getLogger().warning("保存维护状态失败：" + ex.getMessage());
        }
    }

    private void startBroadcastTask() {
        if (broadcastTask != null) {
            broadcastTask.cancel();
            broadcastTask = null;
        }
        if (!getConfig().getBoolean("auto-broadcast", true)) {
            return;
        }
        long seconds = getConfig().getLong("interval-seconds", 300L);
        if (seconds < 30L) {
            seconds = 30L;
        }
        final List<String> tips = getConfig().getStringList("tips");
        if (tips == null || tips.isEmpty()) {
            return;
        }
        broadcastTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                if (Bukkit.getOnlinePlayers().isEmpty()) {
                    return;
                }
                String tip = tips.get(random.nextInt(tips.size()));
                Bukkit.broadcastMessage(PREFIX + ChatColor.YELLOW + ChatColor.translateAlternateColorCodes('&', tip));
            }
        }, seconds * 20L, seconds * 20L);
    }

    private String maintenanceMessage() {
        return ChatColor.translateAlternateColorCodes('&', getConfig().getString("maintenance-message", "&c服务器正在维护中，请稍后再加入。"));
    }

    @EventHandler
    public void onLogin(PlayerLoginEvent e) {
        if (!maintenance) {
            return;
        }
        Player p = e.getPlayer();
        if (p.isOp() || p.hasPermission("pythonmc.serverguard.bypass")) {
            return;
        }
        e.setResult(PlayerLoginEvent.Result.KICK_OTHER);
        e.setKickMessage(maintenanceMessage());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!e.getPlayer().hasPlayedBefore()) {
            Bukkit.broadcastMessage(ChatColor.GREEN + "欢迎新玩家 " + ChatColor.GOLD + e.getPlayer().getName()
                    + ChatColor.GREEN + " 加入服务器！输入 " + ChatColor.YELLOW + "/fun" + ChatColor.GREEN + " 可以查看趣味玩法。");
        }
        if (maintenance && e.getPlayer().isOp()) {
            e.getPlayer().sendMessage(PREFIX + ChatColor.YELLOW + "当前服务器处于维护模式，普通玩家暂时无法加入。");
        }
    }

    private String uptimeText() {
        long sec = Math.max(0L, (System.currentTimeMillis() - startedAt) / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        return h + " 小时 " + m + " 分 " + s + " 秒";
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.serverguard")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用服务器管家。");
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("maintenance") || sub.equals("mtn")) {
            if (args.length < 2) {
                sender.sendMessage(PREFIX + ChatColor.YELLOW + "当前维护模式：" + (maintenance ? "开启" : "关闭") + "。用法：/sg maintenance on|off [原因]");
                return true;
            }
            String mode = args[1].toLowerCase(Locale.ENGLISH);
            if (mode.equals("on")) {
                maintenance = true;
                saveState();
                Bukkit.broadcastMessage(PREFIX + ChatColor.RED + "服务器维护模式已开启，普通玩家暂时无法加入。");
            } else if (mode.equals("off")) {
                maintenance = false;
                saveState();
                Bukkit.broadcastMessage(PREFIX + ChatColor.GREEN + "服务器维护模式已关闭，玩家可以正常加入了。");
            } else {
                sender.sendMessage(PREFIX + ChatColor.RED + "用法：/sg maintenance on|off");
                return true;
            }
            return true;
        }
        if (sub.equals("announce") || sub.equals("ann")) {
            if (args.length < 2) {
                sender.sendMessage(PREFIX + ChatColor.RED + "用法：/sg announce <公告内容>");
                return true;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) {
                    sb.append(' ');
                }
                sb.append(args[i]);
            }
            String msg = ChatColor.translateAlternateColorCodes('&', sb.toString());
            Bukkit.broadcastMessage(ChatColor.GOLD + "[公告] " + ChatColor.YELLOW + msg);
            return true;
        }
        if (sub.equals("info")) {
            Runtime rt = Runtime.getRuntime();
            long total = rt.totalMemory() / (1024L * 1024L);
            long free = rt.freeMemory() / (1024L * 1024L);
            sender.sendMessage(PREFIX + ChatColor.GOLD + "服务器状态：");
            sender.sendMessage(ChatColor.GRAY + "  在线玩家：" + ChatColor.WHITE + Bukkit.getOnlinePlayers().size() + "/" + Bukkit.getMaxPlayers());
            sender.sendMessage(ChatColor.GRAY + "  已加载世界：" + ChatColor.WHITE + Bukkit.getWorlds().size());
            sender.sendMessage(ChatColor.GRAY + "  内存占用：" + ChatColor.WHITE + (total - free) + " MB / " + total + " MB");
            sender.sendMessage(ChatColor.GRAY + "  本次运行：" + ChatColor.WHITE + uptimeText());
            sender.sendMessage(ChatColor.GRAY + "  维护模式：" + ChatColor.WHITE + (maintenance ? "开启" : "关闭"));
            return true;
        }
        if (sub.equals("clean") || sub.equals("clearlag")) {
            int removed = 0;
            for (World w : Bukkit.getWorlds()) {
                for (Entity entity : new ArrayList<Entity>(w.getEntities())) {
                    if (entity instanceof Item) {
                        entity.remove();
                        removed++;
                    }
                }
            }
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已清理 " + removed + " 个掉落的物品。");
            return true;
        }
        if (sub.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存全部世界。");
            return true;
        }
        if (sub.equals("reload")) {
            reloadConfig();
            startBroadcastTask();
            sender.sendMessage(PREFIX + ChatColor.GREEN + "服务器管家配置已重新加载。");
            return true;
        }
        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(PREFIX + ChatColor.GOLD + "服务器管家命令：");
        sender.sendMessage(ChatColor.GRAY + "/sg maintenance on|off" + ChatColor.DARK_GRAY + "  开启 / 关闭维护模式");
        sender.sendMessage(ChatColor.GRAY + "/sg announce <内容>" + ChatColor.DARK_GRAY + "  发送全服公告");
        sender.sendMessage(ChatColor.GRAY + "/sg info" + ChatColor.DARK_GRAY + "  查看服务器状态");
        sender.sendMessage(ChatColor.GRAY + "/sg clean" + ChatColor.DARK_GRAY + "  清理所有掉落的物品");
        sender.sendMessage(ChatColor.GRAY + "/sg save" + ChatColor.DARK_GRAY + "  保存全部世界");
        sender.sendMessage(ChatColor.GRAY + "/sg reload" + ChatColor.DARK_GRAY + "  重载插件配置");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"maintenance", "announce", "info", "clean", "save", "reload"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("maintenance")) {
            String pre = args[1].toLowerCase(Locale.ENGLISH);
            if ("on".startsWith(pre)) {
                out.add("on");
            }
            if ("off".startsWith(pre)) {
                out.add("off");
            }
        }
        return out;
    }
}
