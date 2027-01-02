package cn.pymc.pets;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Method;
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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

public class PythonMCPets extends JavaPlugin implements CommandExecutor, Listener {

    private static final String PREFIX = ChatColor.GOLD + "[宠物] " + ChatColor.RESET;
    private static final String TITLE = ChatColor.DARK_AQUA + "✦ " + ChatColor.GOLD + "PythonMC 宠物伙伴" + ChatColor.DARK_AQUA + " ✦";
    private static final String META = "pymc_pet_owner";
    private static final int MAX_LEVEL = 30;
    private static final int[] PET_SLOTS = new int[] {10, 12, 14, 16, 20, 22};

    enum PetType {
        WOLF("小狗 · 旺财", "WOLF", "BONE", 800D, "SPEED", "速度提升", "陪伴主人奔跑，移动速度更快"),
        CAT("小猫 · 招财", "CAT", "COD", 1200D, "JUMP", "跳跃提升", "轻盈灵巧，跳得更高"),
        PARROT("鹦鹉 · 小彩", "PARROT", "FEATHER", 1500D, "SLOW_FALLING", "缓降", "空中滑翔更安全"),
        FOX("狐狸 · 灵灵", "FOX", "SWEET_BERRIES", 2000D, "NIGHT_VISION", "夜视", "黑暗中也能看得清楚"),
        PANDA("熊猫 · 团团", "PANDA", "BAMBOO", 2500D, "DAMAGE_RESISTANCE", "抗性提升", "减少受到的伤害"),
        BEE("蜜蜂 · 嗡嗡", "BEE", "HONEY_BOTTLE", 3000D, "FAST_DIGGING", "急迫", "挖掘方块速度更快");

        final String display;
        final String entity;
        final String icon;
        final double cost;
        final String effect;
        final String buffName;
        final String desc;
        PetType(String display, String entity, String icon, double cost, String effect, String buffName, String desc) {
            this.display = display;
            this.entity = entity;
            this.icon = icon;
            this.cost = cost;
            this.effect = effect;
            this.buffName = buffName;
            this.desc = desc;
        }
    }

    private final Map<UUID, UUID> petEntities = new HashMap<UUID, UUID>();
    private File dataFile;
    private YamlConfiguration data;

    private static class PetHolder implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (getCommand("pets") != null) getCommand("pets").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "pets.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        cleanupStrayPets();
        new BukkitRunnable() {
            int tick = 0;
            @Override
            public void run() {
                tick++;
                for (Player p : Bukkit.getOnlinePlayers()) {
                    PetType pt = activeType(p.getUniqueId());
                    if (pt == null) continue;
                    Entity pet = petEntities.containsKey(p.getUniqueId()) ? Bukkit.getEntity(petEntities.get(p.getUniqueId())) : null;
                    if (pet == null || !pet.isValid()) {
                        spawnPet(p, pt);
                        pet = petEntities.containsKey(p.getUniqueId()) ? Bukkit.getEntity(petEntities.get(p.getUniqueId())) : null;
                    }
                    if (pet != null && pet.isValid()) {
                        if (pet.getWorld() != p.getWorld() || pet.getLocation().distanceSquared(p.getLocation()) > 100D) {
                            if (pet.getWorld() != p.getWorld()) {
                                pet.remove();
                                spawnPet(p, pt);
                            } else {
                                Location l = p.getLocation().clone().add(p.getLocation().getDirection().clone().multiply(-1.5D));
                                l.setY(p.getLocation().getY());
                                pet.teleport(l);
                            }
                        }
                    }
                    if (tick % 2 == 0) applyBuff(p, pt);
                }
            }
        }.runTaskTimer(this, 40L, 20L);
        getLogger().info("宠物系统已加载：/pets（6 种宠物与跟随增益）");
    }

    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        for (Player p : Bukkit.getOnlinePlayers()) removePet(p.getUniqueId());
        cleanupStrayPets();
        save();
    }

    private void cleanupStrayPets() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : new ArrayList<Entity>(w.getEntities())) {
                if (e.hasMetadata(META)) e.remove();
            }
        }
        petEntities.clear();
    }

    private void save() {
        try {
            data.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("保存宠物数据失败: " + ex.getMessage());
        }
    }

    private Set<String> owned(UUID id) {
        return new HashSet<String>(data.getStringList("players." + id + ".owned"));
    }

    private void addOwned(UUID id, PetType t) {
        Set<String> set = owned(id);
        set.add(t.name());
        data.set("players." + id + ".owned", new ArrayList<String>(set));
        save();
    }

    private PetType activeType(UUID id) {
        String s = data.getString("players." + id + ".active", "");
        if (s.isEmpty()) return null;
        try {
            return PetType.valueOf(s);
        } catch (Throwable t) {
            return null;
        }
    }

    private int level(UUID id, PetType t) {
        return data.getInt("players." + id + ".levels." + t.name(), 1);
    }

    private int xp(UUID id, PetType t) {
        return data.getInt("players." + id + ".xp." + t.name(), 0);
    }

    private int need(UUID id, PetType t) {
        return 80 + level(id, t) * 30;
    }

    private double feedCost(UUID id, PetType t) {
        return 50D + level(id, t) * 10D;
    }

    private double wallet(UUID id) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return 0;
            Method m = eco.getClass().getMethod("apiGetBalance", UUID.class);
            return ((Number) m.invoke(eco, id)).doubleValue();
        } catch (Throwable t) {
            return 0;
        }
    }

    private boolean withdraw(UUID id, double amt) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiWithdraw", UUID.class, double.class);
            return Boolean.TRUE.equals(m.invoke(eco, id, amt));
        } catch (Throwable t) {
            return false;
        }
    }

    private PotionEffectType effectType(PetType t) {
        String[] names;
        if (t.effect.equals("JUMP")) names = new String[] {"JUMP", "JUMP_BOOST"};
        else if (t.effect.equals("DAMAGE_RESISTANCE")) names = new String[] {"DAMAGE_RESISTANCE", "RESISTANCE"};
        else if (t.effect.equals("FAST_DIGGING")) names = new String[] {"FAST_DIGGING", "HASTE"};
        else names = new String[] {t.effect};
        for (String n : names) {
            try {
                PotionEffectType pt = PotionEffectType.getByName(n);
                if (pt != null) return pt;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void applyBuff(Player p, PetType t) {
        PotionEffectType et = effectType(t);
        if (et == null) return;
        int amp = level(p.getUniqueId(), t) >= 15 ? 1 : 0;
        try {
            p.addPotionEffect(new PotionEffect(et, 100, amp, true, false));
        } catch (Throwable ignored) {
        }
    }

    private void removePet(UUID id) {
        UUID eid = petEntities.remove(id);
        if (eid != null) {
            Entity e = Bukkit.getEntity(eid);
            if (e != null) e.remove();
        }
    }

    @SuppressWarnings("deprecation")
    private void spawnPet(Player p, PetType t) {
        removePet(p.getUniqueId());
        try {
            Location loc = p.getLocation().clone().add(p.getLocation().getDirection().clone().multiply(1.8D));
            loc.setY(p.getLocation().getY());
            EntityType et = EntityType.valueOf(t.entity);
            Entity e = p.getWorld().spawnEntity(loc, et);
            e.setCustomName(ChatColor.AQUA + t.display);
            e.setCustomNameVisible(true);
            e.setInvulnerable(true);
            e.setPersistent(false);
            e.setSilent(true);
            e.setMetadata(META, new FixedMetadataValue(this, p.getUniqueId().toString()));
            if (e instanceof Tameable) {
                Tameable tm = (Tameable) e;
                tm.setTamed(true);
                tm.setOwner(p);
            }
            petEntities.put(p.getUniqueId(), e.getUniqueId());
        } catch (Throwable ex) {
            getLogger().warning("生成宠物失败: " + ex.getMessage());
        }
    }

    private void sound(Player p, String name, float vol, float pitch) {
        try {
            p.playSound(p.getLocation(), name, vol, pitch);
        } catch (Throwable ignored) {
        }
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

    private Material mat(String id, String fallback) {
        Material m = Material.matchMaterial(id);
        if (m == null) m = Material.matchMaterial(fallback);
        return m == null ? Material.PAPER : m;
    }

    private String bar(int cur, int max) {
        int len = 20;
        int filled = max <= 0 ? 0 : Math.min(len, (int) Math.round((double) cur / (double) max * len));
        StringBuilder sb = new StringBuilder();
        sb.append(ChatColor.GREEN);
        for (int i = 0; i < filled; i++) sb.append("■");
        sb.append(ChatColor.DARK_GRAY);
        for (int i = filled; i < len; i++) sb.append("■");
        return sb.toString();
    }

    private void open(Player p) {
        UUID id = p.getUniqueId();
        PetType active = activeType(id);
        Set<String> own = owned(id);
        Inventory inv = Bukkit.createInventory(new PetHolder(), 54, TITLE);
        ItemStack pane = item(mat("CYAN_STAINED_GLASS_PANE", "STAINED_GLASS_PANE"), " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, pane);
        List<String> info = new ArrayList<String>();
        info.add(ChatColor.GRAY + "已拥有宠物：" + ChatColor.AQUA + own.size() + " / " + PetType.values().length);
        info.add(active == null ? ChatColor.GRAY + "当前出战宠物：" + ChatColor.RED + "无" : ChatColor.GRAY + "当前出战宠物：" + ChatColor.AQUA + active.display + ChatColor.GRAY + "（Lv." + level(id, active) + "）");
        info.add(ChatColor.GRAY + "金币余额：" + ChatColor.YELLOW + String.format("%,.0f", wallet(id)) + " 金币");
        info.add(ChatColor.YELLOW + "点击宠物卡片购买或出战/收回宠物");
        inv.setItem(4, item(mat("BONE", "PAPER"), ChatColor.GOLD + "" + ChatColor.BOLD + "宠物伙伴", info.toArray(new String[0])));
        PetType[] types = PetType.values();
        for (int i = 0; i < types.length; i++) {
            PetType t = types[i];
            boolean has = own.contains(t.name());
            boolean isActive = t == active;
            int lv = level(id, t);
            int cx = xp(id, t);
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + t.desc);
            lore.add(ChatColor.GRAY + "出战增益：" + ChatColor.AQUA + t.buffName + (lv >= 15 ? " II" : " I"));
            lore.add(ChatColor.GRAY + "宠物等级：" + ChatColor.YELLOW + "Lv." + lv + " / " + MAX_LEVEL);
            if (has) {
                lore.add(ChatColor.YELLOW + "经验：" + bar(cx, need(id, t)) + ChatColor.GRAY + " " + cx + "/" + need(id, t));
                lore.add(isActive ? ChatColor.GREEN + "当前出战 · 点击收回宠物" : ChatColor.YELLOW + "已拥有 · 点击出战");
            } else {
                lore.add(ChatColor.GRAY + "购买价格：" + ChatColor.GOLD + String.format("%,.0f", t.cost) + " 金币");
                lore.add(ChatColor.YELLOW + "点击花费金币购买并出战");
            }
            inv.setItem(PET_SLOTS[i], item(mat(t.icon, "BONE"),
                    (isActive ? ChatColor.GREEN + "" + ChatColor.BOLD + "✔ " : ChatColor.GOLD + "") + t.display + (isActive ? ChatColor.GREEN + "（出战中）" : ""),
                    lore.toArray(new String[0])));
        }
        if (active == null) {
            inv.setItem(29, item(mat("APPLE", "BREAD"), ChatColor.YELLOW + "喂养当前宠物",
                    ChatColor.GRAY + "当前没有出战宠物",
                    ChatColor.GRAY + "先购买或选择一只宠物出战"));
        } else {
            inv.setItem(29, item(mat("APPLE", "BREAD"), ChatColor.GREEN + "喂养当前宠物 · " + active.display,
                    ChatColor.GRAY + "花费 " + ChatColor.GOLD + String.format("%,.0f", feedCost(id, active)) + " 金币" + ChatColor.GRAY + " 喂养一次",
                    ChatColor.GRAY + "获得 " + ChatColor.AQUA + "25 点经验" + ChatColor.GRAY + "，当前 Lv." + level(id, active) + "（" + xp(id, active) + "/" + need(id, active) + "）",
                    ChatColor.GRAY + "宠物每升一级，增益效果更强；15 级后增益提升至 II 级",
                    ChatColor.YELLOW + "点击喂养"));
        }
        inv.setItem(31, item(mat("BOOK", "PAPER"), ChatColor.AQUA + "宠物图鉴与说明",
                ChatColor.GRAY + "宠物会跟随在你身边，并持续给予你被动增益。",
                ChatColor.GRAY + "宠物不会受到伤害，下线或切换宠物时会自动收回。",
                ChatColor.GRAY + "使用金币喂养宠物升级，最高 Lv." + MAX_LEVEL + "。",
                ChatColor.GRAY + "15 级后宠物增益提升到 II 级。"));
        inv.setItem(33, item(mat("GOLD_INGOT", "EMERALD"), ChatColor.GOLD + "金币余额",
                ChatColor.GRAY + "当前钱包：" + ChatColor.YELLOW + String.format("%,.2f", wallet(id)) + " 金币",
                ChatColor.GRAY + "金币来自挖矿、交易、任务、职业等玩法"));
        inv.setItem(45, item(mat("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单", ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, item(mat("BARRIER", "LAVA_BUCKET"), ChatColor.DARK_GRAY + "关闭", ChatColor.GRAY + "关闭宠物菜单"));
        PyMCMenu.open(p, inv);
    }

    private void toggle(Player p, PetType t) {
        UUID id = p.getUniqueId();
        Set<String> own = owned(id);
        if (!own.contains(t.name())) {
            if (!withdraw(id, t.cost)) {
                p.sendMessage(PREFIX + ChatColor.RED + "金币不足，购买 " + t.display + " 需要 " + String.format("%,.0f", t.cost) + " 金币。");
                sound(p, "entity.villager.no", 0.8f, 1f);
                return;
            }
            addOwned(id, t);
            data.set("players." + id + ".active", t.name());
            data.set("players." + id + ".levels." + t.name(), 1);
            data.set("players." + id + ".xp." + t.name(), 0);
            save();
            spawnPet(p, t);
            applyBuff(p, t);
            p.sendMessage(PREFIX + ChatColor.GREEN + "成功购买宠物 " + ChatColor.AQUA + t.display + ChatColor.GREEN + "，已自动出战！");
            sound(p, "entity.player.levelup", 0.9f, 1.2f);
            open(p);
            return;
        }
        PetType current = activeType(id);
        if (current == t) {
            data.set("players." + id + ".active", "");
            save();
            removePet(id);
            p.sendMessage(PREFIX + ChatColor.YELLOW + "已收回宠物 " + t.display + "。");
            sound(p, "entity.villager.ambient", 0.7f, 1.2f);
        } else {
            data.set("players." + id + ".active", t.name());
            save();
            spawnPet(p, t);
            applyBuff(p, t);
            p.sendMessage(PREFIX + ChatColor.GREEN + "宠物 " + ChatColor.AQUA + t.display + ChatColor.GREEN + " 已出战！");
            sound(p, "entity.experience_orb.pickup", 0.8f, 1.3f);
        }
        open(p);
    }

    private void feed(Player p) {
        UUID id = p.getUniqueId();
        PetType t = activeType(id);
        if (t == null) {
            p.sendMessage(PREFIX + ChatColor.RED + "你当前没有出战宠物。");
            return;
        }
        int lv = level(id, t);
        if (lv >= MAX_LEVEL) {
            p.sendMessage(PREFIX + ChatColor.YELLOW + t.display + " 已经达到最高等级 Lv." + MAX_LEVEL + " 了。");
            return;
        }
        double cost = feedCost(id, t);
        if (!withdraw(id, cost)) {
            p.sendMessage(PREFIX + ChatColor.RED + "金币不足，喂养需要 " + String.format("%,.0f", cost) + " 金币。");
            sound(p, "entity.villager.no", 0.8f, 1f);
            return;
        }
        int curXp = xp(id, t) + 25;
        int need = need(id, t);
        boolean up = false;
        while (curXp >= need && lv < MAX_LEVEL) {
            curXp -= need;
            lv++;
            up = true;
            need = 80 + lv * 30;
        }
        if (lv >= MAX_LEVEL) curXp = 0;
        data.set("players." + id + ".levels." + t.name(), lv);
        data.set("players." + id + ".xp." + t.name(), curXp);
        save();
        if (up) {
            p.sendMessage(PREFIX + ChatColor.GREEN + "宠物 " + ChatColor.AQUA + t.display + ChatColor.GREEN + " 升到了 " + ChatColor.GOLD + "Lv." + lv + ChatColor.GREEN + "！"
                    + (lv == 15 ? " 增益效果提升为 II 级！" : ""));
            try {
                p.sendTitle(ChatColor.AQUA + t.display + " 升级！", ChatColor.YELLOW + "Lv." + lv, 10, 40, 10);
            } catch (Throwable ignored) {
            }
            sound(p, "entity.player.levelup", 1f, 1.1f);
            applyBuff(p, t);
        } else {
            p.sendMessage(PREFIX + ChatColor.GREEN + "喂养成功，获得 25 点经验（" + curXp + "/" + need + "）。");
            sound(p, "entity.generic.eat", 0.8f, 1.1f);
        }
        open(p);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(PyMCMenu.get(e) instanceof PetHolder)) return;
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
            feed(p);
            return;
        }
        PetType[] types = PetType.values();
        for (int i = 0; i < PET_SLOTS.length; i++) {
            if (slot == PET_SLOTS[i]) {
                sound(p, "ui.button.click", 0.8f, 1.2f);
                toggle(p, types[i]);
                return;
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (!p.isOnline()) return;
                PetType t = activeType(p.getUniqueId());
                if (t != null) {
                    spawnPet(p, t);
                    applyBuff(p, t);
                    p.sendMessage(PREFIX + ChatColor.GREEN + "你的宠物 " + ChatColor.AQUA + t.display + ChatColor.GREEN + " 已回到身边。");
                }
            }
        }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        removePet(e.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(PREFIX + "请由玩家在游戏内使用宠物系统。");
            return true;
        }
        open((Player) sender);
        return true;
    }
}
