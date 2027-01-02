package cn.pymc.guns;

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
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

public class PythonMCGuns extends JavaPlugin implements CommandExecutor, Listener {
    private static final String PREFIX = ChatColor.GOLD + "[军火库] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.GOLD + "\u2726 " + ChatColor.YELLOW + "" + ChatColor.BOLD + "PythonMC \u519b\u706b\u5e93" + ChatColor.GOLD + " \u2726";
    private final Map<UUID, Long> lastShot = new HashMap<UUID, Long>();
    private final Map<String, Gun> guns = new HashMap<String, Gun>();
    private org.bukkit.NamespacedKey gunKey;

    private static class Gun {
        String id;
        String name;
        Material material;
        Material icon;
        double damage;
        long cooldown;
        double range;
        int pellets;
        double spread;
        boolean explosive;
        float recoil;
        Sound sound;
        Particle trail;
        String desc;
        Gun(String id, String name, Material material, Material icon, double damage, long cooldown, double range,
                int pellets, double spread, boolean explosive, float recoil, Sound sound, Particle trail, String desc) {
            this.id = id;
            this.name = name;
            this.material = material;
            this.icon = icon;
            this.damage = damage;
            this.cooldown = cooldown;
            this.range = range;
            this.pellets = pellets;
            this.spread = spread;
            this.explosive = explosive;
            this.recoil = recoil;
            this.sound = sound;
            this.trail = trail;
            this.desc = desc;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        gunKey = new org.bukkit.NamespacedKey(this, "gun_id");
        registerGuns();
        if (getCommand("guns") != null) {
            getCommand("guns").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("\u519b\u706b\u5e93\u5df2\u52a0\u8f7d\uff1a/guns");
    }

    private static Particle particle(String... names) {
        for (String n : names) {
            try {
                return Particle.valueOf(n);
            } catch (Throwable ignored) {
            }
        }
        return Particle.FLAME;
    }

    private void registerGuns() {
        guns.put("pistol", new Gun("pistol", "\u624b\u67aa \u00b7 \u6c99\u6f20\u4e4b\u9e70", Material.CROSSBOW, Material.CROSSBOW,
                7.0D, 280L, 40.0D, 1, 0.015D, false, 0.04F, Sound.ENTITY_ARROW_SHOOT, Particle.CRIT,
                "\u7cbe\u51c6\u5355\u53d1\uff0c\u540e\u5750\u529b\u5c0f\uff0c\u9002\u5408\u8fd1\u4e2d\u8ddd\u70b9\u5c04"));
        guns.put("rifle", new Gun("rifle", "\u6b65\u67aa \u00b7 AK-47", Material.CROSSBOW, Material.TRIDENT,
                5.5D, 130L, 55.0D, 1, 0.035D, false, 0.05F, Sound.ENTITY_FIREWORK_ROCKET_BLAST, particle("SMOKE", "SMOKE_NORMAL"),
                "\u5168\u81ea\u52a8\u9023\u5c04\uff0c\u5c04\u901f\u5feb\uff0c\u4e2d\u8ddd\u79bb\u538b\u5236\u529b\u5f3a"));
        guns.put("sniper", new Gun("sniper", "\u72d9\u51fb\u67aa \u00b7 AWM", Material.SPYGLASS, Material.SPYGLASS,
                18.0D, 1400L, 110.0D, 1, 0.0D, false, 0.18F, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, Particle.END_ROD,
                "\u8d85\u8fdc\u7a0b\u4e00\u53d1\u81f4\u547d\uff0c\u7a33\u5b9a\u65e0\u6563\u5c04\uff0c\u51b7\u5374\u8f83\u957f"));
        guns.put("shotgun", new Gun("shotgun", "\u9730\u5f39\u67aa \u00b7 SPAS-12", Material.CROSSBOW, Material.FIREWORK_ROCKET,
                4.2D, 750L, 20.0D, 7, 0.12D, false, 0.12F, Sound.BLOCK_ANVIL_LAND, Particle.CRIT,
                "\u8fd1\u8ddd\u79bb\u4e00\u6b21\u55b7\u5c04 7 \u53d1\u9730\u5f39\uff0c\u5a01\u529b\u60ca\u4eba"));
        guns.put("rocket", new Gun("rocket", "\u706b\u7bad\u7b52 \u00b7 RPG-7", Material.BLAZE_ROD, Material.BLAZE_ROD,
                10.0D, 2200L, 80.0D, 1, 0.0D, true, 0.15F, Sound.ENTITY_GENERIC_EXPLODE, Particle.FLAME,
                "\u53d1\u5c04\u7206\u70b8\u706b\u7bad\uff0c\u5927\u8303\u56f4\u4f24\u5bb3\uff0c\u6ce8\u610f\u8d70\u4f4d"));
    }

    private ItemStack buildGunItem(String id) {
        Gun g = guns.get(id);
        if (g == null) {
            return null;
        }
        ItemStack item = new ItemStack(g.material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + g.name);
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + g.desc);
            lore.add(ChatColor.YELLOW + "\u4f24\u5bb3\uff1a" + g.damage + "  \u5c04\u7a0b\uff1a" + (int) g.range);
            lore.add(ChatColor.YELLOW + "\u51b7\u5374\uff1a" + String.format(java.util.Locale.US, "%.2f", g.cooldown / 1000.0D) + " \u79d2");
            lore.add(ChatColor.AQUA + "\u53f3\u952e\u5f00\u706b\u00b7\u65e0\u9650\u5b50\u5f39");
            lore.add(ChatColor.DARK_GRAY + "PythonMC Guns \u00b7 " + id);
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(gunKey, PersistentDataType.STRING, id);
            item.setItemMeta(meta);
        }
        return item;
    }

    private String gunIdOf(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        try {
            String id = meta.getPersistentDataContainer().get(gunKey, PersistentDataType.STRING);
            return id != null && guns.containsKey(id) ? id : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static class GunsHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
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

    private void openGui(Player p) {
        Inventory inv = Bukkit.createInventory(new GunsHolder(), 54, TITLE);
        Material[] border = new Material[] {Material.ORANGE_STAINED_GLASS_PANE, Material.BLACK_STAINED_GLASS_PANE, Material.YELLOW_STAINED_GLASS_PANE};
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            if (edge) {
                inv.setItem(i, named(new ItemStack(border[i % border.length]), " ", null));
            }
        }
        inv.setItem(4, named(new ItemStack(Material.CROSSBOW), ChatColor.GOLD + "" + ChatColor.BOLD + "\u2726 PythonMC \u519b\u706b\u5e93 \u2726",
                Arrays.asList(ChatColor.GRAY + "\u70b9\u51fb\u9886\u53d6\u5404\u7c7b\u67aa\u68b0\uff0c\u53f3\u952e\u5f00\u706b",
                        ChatColor.GRAY + "\u6240\u6709\u67aa\u68b0\u65e0\u9650\u5b50\u5f39\uff0c\u5177\u6709\u72ec\u7acb\u51b7\u5374\u4e0e\u7279\u6548",
                        ChatColor.YELLOW + "\u5f00\u706b\u65f6\u8bf7\u6ce8\u610f\u573a\u5730\u548c\u5468\u56f4\u73a9\u5bb6")));
        int[] slots = new int[] {20, 21, 22, 23, 24};
        String[] ids = new String[] {"pistol", "rifle", "sniper", "shotgun", "rocket"};
        for (int i = 0; i < ids.length; i++) {
            Gun g = guns.get(ids[i]);
            inv.setItem(slots[i], named(new ItemStack(g.icon), ChatColor.GOLD + "" + ChatColor.BOLD + g.name,
                    Arrays.asList(ChatColor.GRAY + g.desc,
                            ChatColor.YELLOW + "\u4f24\u5bb3\uff1a" + g.damage + "  \u5c04\u7a0b\uff1a" + (int) g.range,
                            ChatColor.YELLOW + "\u51b7\u5374\uff1a" + String.format(java.util.Locale.US, "%.2f", g.cooldown / 1000.0D) + " \u79d2",
                            ChatColor.GREEN + "\u70b9\u51fb\u9886\u53d6")));
        }
        inv.setItem(30, named(new ItemStack(Material.CHEST), ChatColor.GREEN + "" + ChatColor.BOLD + "\u9886\u53d6\u5168\u5957\u67aa\u68b0",
                Arrays.asList(ChatColor.GRAY + "\u4e00\u6b21\u83b7\u5f97\u4e94\u628a\u67aa\u68b0")));
        inv.setItem(32, named(new ItemStack(Material.COMPASS), ChatColor.AQUA + "" + ChatColor.BOLD + "\u524d\u5f80 PVP \u7ade\u6280\u573a",
                Arrays.asList(ChatColor.GRAY + "\u4f20\u9001\u5230\u57ce\u9547\u697c\u68af\u9876\u7aef\u7684\u5f00\u9614\u573a\u5730")));
        inv.setItem(49, named(new ItemStack(Material.BARRIER), ChatColor.RED + "\u5173\u95ed", null));
        PyMCMenu.open(p, inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof GunsHolder)) {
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
        int[] slots = new int[] {20, 21, 22, 23, 24};
        String[] ids = new String[] {"pistol", "rifle", "sniper", "shotgun", "rocket"};
        for (int i = 0; i < slots.length; i++) {
            if (slot == slots[i]) {
                giveGun(p, ids[i]);
                return;
            }
        }
        if (slot == 30) {
            for (String id : ids) {
                giveGun(p, id);
            }
            p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u9886\u53d6\u5168\u5957\u67aa\u68b0\uff01");
        } else if (slot == 32) {
            p.closeInventory();
            teleportArena(p);
        } else if (slot == 49) {
            p.closeInventory();
        }
    }

    private void giveGun(Player p, String id) {
        ItemStack item = buildGunItem(id);
        if (item == null) {
            return;
        }
        if (p.getInventory().firstEmpty() == -1) {
            p.sendMessage(PREFIX + ChatColor.RED + "\u80cc\u5305\u5df2\u6ee1\uff0c\u65e0\u6cd5\u9886\u53d6\u3002");
            return;
        }
        p.getInventory().addItem(item);
        Gun g = guns.get(id);
        p.sendMessage(PREFIX + ChatColor.GREEN + "\u5df2\u9886\u53d6 " + ChatColor.GOLD + g.name + ChatColor.GREEN + "\uff0c\u53f3\u952e\u5f00\u706b\uff01");
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.6F, 1.4F);
    }

    private void teleportArena(Player p) {
        try {
            org.bukkit.plugin.Plugin town = Bukkit.getPluginManager().getPlugin("PythonMCTown");
            if (town == null) {
                p.sendMessage(PREFIX + ChatColor.RED + "\u57ce\u9547\u63d2\u4ef6\u672a\u5b89\u88c5\uff0c\u65e0\u6cd5\u4f20\u9001\u3002");
                return;
            }
            File f = new File(town.getDataFolder(), "town.yml");
            if (!f.isFile()) {
                p.sendMessage(PREFIX + ChatColor.RED + "\u57ce\u9547\u5730\u56fe\u5c1a\u672a\u751f\u6210\u3002");
                return;
            }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            World w = Bukkit.getWorld(y.getString("world-name", "world"));
            if (w == null || !y.getBoolean("built", false)) {
                p.sendMessage(PREFIX + ChatColor.RED + "\u57ce\u9547\u5730\u56fe\u5c1a\u672a\u5c31\u7eea\u3002");
                return;
            }
            p.teleport(new Location(w, y.getInt("arena.x") + 0.5D, y.getInt("arena.walk-y"), y.getInt("arena.z") + 0.5D));
            p.sendMessage(PREFIX + ChatColor.AQUA + "\u5df2\u4f20\u9001\u5230 PVP \u7ade\u6280\u573a\uff0c\u53ef\u4ee5\u5f00\u59cb\u5c04\u51fb\u8bad\u7ec3\u4e86\u3002");
        } catch (Throwable t) {
            p.sendMessage(PREFIX + ChatColor.RED + "\u4f20\u9001\u5931\u8d25\uff1a" + t.getMessage());
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player p = e.getPlayer();
        ItemStack item = e.getItem();
        String id = gunIdOf(item);
        if (id == null) {
            return;
        }
        e.setCancelled(true);
        shoot(p, guns.get(id));
    }

    private void shoot(Player p, Gun g) {
        if (g == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastShot.get(p.getUniqueId());
        if (last != null && now - last.longValue() < g.cooldown) {
            return;
        }
        lastShot.put(p.getUniqueId(), Long.valueOf(now));
        Location eye = p.getEyeLocation();
        Vector baseDir = eye.getDirection().normalize();
        if (g.recoil > 0.0F) {
            try {
                p.setVelocity(p.getVelocity().add(baseDir.clone().multiply(-g.recoil)));
            } catch (Throwable ignored) {
            }
        }
        boolean hitAnyone = false;
        for (int pellet = 0; pellet < g.pellets; pellet++) {
            Vector dir = baseDir.clone();
            if (g.spread > 0.0D) {
                dir.add(new Vector((Math.random() - 0.5D) * 2.0D * g.spread,
                        (Math.random() - 0.5D) * 2.0D * g.spread,
                        (Math.random() - 0.5D) * 2.0D * g.spread));
                if (dir.lengthSquared() < 0.0001D) {
                    dir = baseDir.clone();
                }
                dir.normalize();
            }
            World world = p.getWorld();
            double maxDist = g.range;
            RayTraceResult blockHit = null;
            try {
                blockHit = world.rayTraceBlocks(eye, dir, g.range);
            } catch (Throwable ignored) {
            }
            Location impact = null;
            if (blockHit != null && blockHit.getHitPosition() != null) {
                maxDist = eye.toVector().distance(blockHit.getHitPosition());
                impact = blockHit.getHitPosition().toLocation(world);
            }
            LivingEntity target = findTarget(p, world, eye, dir, maxDist);
            if (target != null) {
                hitAnyone = true;
                Location hitLoc = target.getLocation().clone().add(0, target.getHeight() * 0.55D, 0);
                impact = hitLoc;
                if (g.explosive) {
                    explodeArea(world, hitLoc, p, g.damage * 1.6D, 4.8D);
                } else {
                    applyHit(p, target, g.damage, hitLoc, world);
                }
            } else if (g.explosive) {
                Location explodeLoc = impact != null ? impact : eye.clone().add(dir.clone().multiply(maxDist));
                explodeArea(world, explodeLoc, p, g.damage, 4.5D);
                impact = explodeLoc;
            } else if (impact == null) {
                impact = eye.clone().add(dir.clone().multiply(maxDist));
            }
            drawTrail(world, eye, impact, g);
        }
        try {
            p.getWorld().playSound(p.getLocation(), g.sound, 1.0F, 1.0F);
        } catch (Throwable ignored) {
        }
        if (!hitAnyone && g.id.equals("shotgun")) {
            p.playSound(p.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.4F, 1.6F);
        }
    }

    private LivingEntity findTarget(Player shooter, World world, Location eye, Vector dir, double maxDist) {
        Vector origin = eye.toVector();
        LivingEntity best = null;
        double bestDist = maxDist + 0.05D;
        for (Entity e : world.getEntities()) {
            if (!(e instanceof LivingEntity) || e.getUniqueId().equals(shooter.getUniqueId())) {
                continue;
            }
            LivingEntity le = (LivingEntity) e;
            if (le.isDead() || !le.isValid()) {
                continue;
            }
            if (le instanceof Player) {
                Player op = (Player) le;
                if (op.getGameMode() == org.bukkit.GameMode.SPECTATOR || op.getGameMode() == org.bukkit.GameMode.CREATIVE) {
                    continue;
                }
            }
            try {
                org.bukkit.util.BoundingBox box = le.getBoundingBox().clone().expand(0.18D);
                RayTraceResult rr = box.rayTrace(origin, dir, maxDist + 0.05D);
                if (rr != null && rr.getHitPosition() != null) {
                    double d = origin.distance(rr.getHitPosition());
                    if (d < bestDist) {
                        bestDist = d;
                        best = le;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    private void applyHit(Player shooter, LivingEntity target, double damage, Location hitLoc, World world) {
        try {
            target.setNoDamageTicks(0);
            target.damage(damage, shooter);
            world.spawnParticle(Particle.CRIT, hitLoc, 14, 0.25D, 0.25D, 0.25D, 0.12D);
            world.spawnParticle(Particle.DAMAGE_INDICATOR, hitLoc, 5, 0.2D, 0.2D, 0.2D, 0.05D);
            shooter.playSound(shooter.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1.0F, 1.2F);
            try {
                shooter.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(
                        ChatColor.RED + "\u547d\u4e2d " + ChatColor.YELLOW + target.getName() + ChatColor.RED + "  -" + trimDamage(damage)));
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private void explodeArea(World world, Location loc, Player shooter, double baseDamage, double radius) {
        try {
            world.playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1.6F, 1.0F);
            world.spawnParticle(Particle.FLAME, loc, 90, radius * 0.3D, radius * 0.25D, radius * 0.3D, 0.08D);
            world.spawnParticle(particle("LARGE_SMOKE", "SMOKE_LARGE"), loc, 50, radius * 0.3D, radius * 0.25D, radius * 0.3D, 0.05D);
            world.spawnParticle(Particle.CRIT, loc, 40, radius * 0.3D, radius * 0.25D, radius * 0.3D, 0.2D);
        } catch (Throwable ignored) {
        }
        for (Entity e : world.getEntities()) {
            if (!(e instanceof LivingEntity) || e.getUniqueId().equals(shooter.getUniqueId())) {
                continue;
            }
            LivingEntity le = (LivingEntity) e;
            if (le.isDead() || !le.isValid()) {
                continue;
            }
            if (le instanceof Player) {
                Player op = (Player) le;
                if (op.getGameMode() == org.bukkit.GameMode.SPECTATOR || op.getGameMode() == org.bukkit.GameMode.CREATIVE) {
                    continue;
                }
            }
            double d = le.getLocation().distance(loc);
            if (d > radius) {
                continue;
            }
            double factor = Math.max(0.35D, 1.0D - d / (radius + 0.5D));
            double dmg = baseDamage * factor;
            try {
                le.setNoDamageTicks(0);
                le.damage(dmg, shooter);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String trimDamage(double d) {
        if (Math.abs(d - Math.rint(d)) < 0.05D) {
            return String.valueOf((int) Math.rint(d));
        }
        return String.format(java.util.Locale.US, "%.1f", d);
    }

    private void drawTrail(World world, Location from, Location to, Gun g) {
        if (from == null || to == null) {
            return;
        }
        Vector a = from.toVector();
        Vector b = to.toVector();
        double dist = a.distance(b);
        if (dist < 0.1D) {
            return;
        }
        Vector step = b.clone().subtract(a).normalize().multiply(1.1D);
        Vector cur = a.clone();
        int max = (int) (dist / 1.1D) + 1;
        for (int i = 0; i < max && i < 120; i++) {
            try {
                world.spawnParticle(g.trail, cur.getX(), cur.getY(), cur.getZ(), 1, 0.0D, 0.0D, 0.0D, 0.0D);
            } catch (Throwable ignored) {
            }
            cur.add(step);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("PythonMC \u519b\u706b\u5e93\uff1a\u8bf7\u5728\u6e38\u620f\u5185\u4f7f\u7528 /guns\u3002");
            return true;
        }
        openGui((Player) sender);
        return true;
    }
}


