package cn.pymc.luckyblock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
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
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * PythonMC 幸运方块：管理员发放幸运方块，玩家挖开后触发随机奖励、烟花、弹飞或怪物惊喜。
 */
public class PythonMCLuckyBlock extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[幸运方块] " + ChatColor.RESET;
    private final Random random = new Random();
    private Material luckyMaterial;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        luckyMaterial = Material.matchMaterial(getConfig().getString("lucky-block", "SPONGE"));
        if (luckyMaterial == null) {
            luckyMaterial = Material.matchMaterial("SPONGE");
        }
        if (luckyMaterial == null) {
            luckyMaterial = Material.matchMaterial("SLIME_BLOCK");
        }
        if (getCommand("luckyblock") != null) {
            getCommand("luckyblock").setExecutor(this);
            getCommand("luckyblock").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("幸运方块已加载：/luckyblock");
    }

    private ItemStack createLuckyBlock(int amount) {
        ItemStack item = new ItemStack(luckyMaterial, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "" + ChatColor.BOLD + "幸运方块");
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "放置后用任意工具挖开");
            lore.add(ChatColor.GRAY + "会触发随机奖励或惊喜！");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (e.getBlock().getType() != luckyMaterial) {
            return;
        }
        e.setCancelled(true);
        final Player p = e.getPlayer();
        final Location loc = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
        e.getBlock().setType(Material.AIR, false);
        try {
            p.playSound(loc, "entity.experience_orb.pickup", 1.0F, 1.0F);
        } catch (Exception ignored) {
        }
        trigger(p, loc);
    }

    private void trigger(Player p, Location loc) {
        int roll = random.nextInt(100);
        if (roll < 20) {
            drop(loc, "DIAMOND", 1 + random.nextInt(3));
            p.sendMessage(PREFIX + ChatColor.AQUA + "幸运！掉落了钻石。");
        } else if (roll < 40) {
            drop(loc, "EMERALD", 2 + random.nextInt(4));
            p.sendMessage(PREFIX + ChatColor.GREEN + "不错！掉落了绿宝石。");
        } else if (roll < 55) {
            drop(loc, "GOLDEN_APPLE", 1 + random.nextInt(2));
            p.sendMessage(PREFIX + ChatColor.GOLD + "香喷喷的金苹果！");
        } else if (roll < 68) {
            firework(loc);
            p.sendMessage(PREFIX + ChatColor.LIGHT_PURPLE + "幸运方块放出了漂亮烟花！");
        } else if (roll < 78) {
            p.setVelocity(p.getVelocity().setY(1.05));
            p.sendMessage(PREFIX + ChatColor.RED + "哇！你被幸运方块弹飞了！");
        } else if (roll < 86) {
            loc.getWorld().strikeLightningEffect(loc);
            p.sendMessage(PREFIX + ChatColor.YELLOW + "一道闪电落在你旁边（只是特效，不会造成伤害）。");
        } else if (roll < 93) {
            EntityType type = random.nextBoolean() ? EntityType.ZOMBIE : EntityType.SKELETON;
            try {
                loc.getWorld().spawnEntity(loc, type);
                p.sendMessage(PREFIX + ChatColor.RED + "怪物惊喜！幸运方块召唤了一只怪物。");
            } catch (Exception ex) {
                p.sendMessage(PREFIX + ChatColor.YELLOW + "幸运方块闪了一下……什么也没发生。");
            }
        } else if (roll < 98) {
            try {
                loc.getWorld().spawnEntity(loc, EntityType.SLIME);
                loc.getWorld().spawnEntity(loc, EntityType.SLIME);
                p.sendMessage(PREFIX + ChatColor.GREEN + "史莱姆派对！两只史莱姆跳了出来。");
            } catch (Exception ex) {
                p.sendMessage(PREFIX + ChatColor.YELLOW + "幸运方块闪了一下……什么也没发生。");
            }
        } else {
            drop(loc, "DIAMOND_BLOCK", 1);
            p.sendMessage(PREFIX + ChatColor.GOLD + "" + ChatColor.BOLD + "大奖！幸运方块掉落了钻石块！");
        }
    }

    private void drop(Location loc, String materialId, int amount) {
        Material m = Material.matchMaterial(materialId);
        if (m == null) {
            return;
        }
        loc.getWorld().dropItemNaturally(loc, new ItemStack(m, amount));
    }

    private void firework(Location loc) {
        for (int i = 0; i < 2; i++) {
            Entity entity = loc.getWorld().spawnEntity(loc, EntityType.FIREWORK);
            if (!(entity instanceof Firework)) {
                continue;
            }
            Firework fw = (Firework) entity;
            FireworkMeta meta = fw.getFireworkMeta();
            Color c1 = Color.fromRGB(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            Color c2 = Color.fromRGB(random.nextInt(256), random.nextInt(256), random.nextInt(256));
            meta.addEffect(FireworkEffect.builder().withColor(c1).withFade(c2)
                    .with(FireworkEffect.Type.BALL_LARGE).withFlicker().withTrail().build());
            meta.setPower(1);
            fw.setFireworkMeta(meta);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.luckyblock")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用幸运方块指令。");
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("give")) {
            sender.sendMessage(PREFIX + ChatColor.YELLOW + "用法：/luckyblock give [玩家] [数量]");
            return true;
        }
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.getName().equalsIgnoreCase(args[1])) {
                        target = o;
                        break;
                    }
                }
            }
        } else if (sender instanceof Player) {
            target = (Player) sender;
        } else {
            sender.sendMessage(PREFIX + ChatColor.RED + "控制台需要指定玩家名。");
            return true;
        }
        if (target == null) {
            sender.sendMessage(PREFIX + ChatColor.RED + "找不到在线玩家。");
            return true;
        }
        int amount = 1;
        if (args.length >= 3) {
            try {
                amount = Math.max(1, Math.min(64, Integer.parseInt(args[2])));
            } catch (Exception ignored) {
            }
        }
        target.getInventory().addItem(createLuckyBlock(amount));
        target.sendMessage(PREFIX + ChatColor.GREEN + "获得了 " + amount + " 个幸运方块！放置后挖开试试手气。");
        sender.sendMessage(PREFIX + ChatColor.GREEN + "已发放 " + amount + " 个幸运方块给 " + target.getName() + "。");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            if ("give".startsWith(args[0].toLowerCase(Locale.ENGLISH))) {
                out.add("give");
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ENGLISH).startsWith(args[1].toLowerCase(Locale.ENGLISH))) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }
}
