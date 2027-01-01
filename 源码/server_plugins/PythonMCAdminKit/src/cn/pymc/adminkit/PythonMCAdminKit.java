package cn.pymc.adminkit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * PythonMC 管理员工具箱：/staff 菜单与治疗、飞行、无敌、隐身、查询、查看背包、天气时间等快捷管理。
 */
public class PythonMCAdminKit extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PREFIX = ChatColor.RED + "[管理员] " + ChatColor.RESET;
    private static final int ADMIN_ENCHANT_LEVEL = 255;
    private static NamespacedKey KIT_KEY;
    private final Set<UUID> vanished = new HashSet<UUID>();
    private final Map<Integer, String> guiActions = new HashMap<Integer, String>();

    private static class StaffHolder implements InventoryHolder {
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
        try {
            KIT_KEY = new NamespacedKey(this, "admin_kit");
        } catch (Throwable ignored) {
            KIT_KEY = null;
        }
        buildGuiActions();
        if (getCommand("staff") != null) {
            getCommand("staff").setExecutor(this);
            getCommand("staff").setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("管理员工具箱已加载：/staff");
    }

    @Override
    public void onDisable() {
        for (UUID id : vanished) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                showToAll(p);
            }
        }
        vanished.clear();
    }

    private void showToAll(Player target) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(target.getUniqueId())) {
                other.showPlayer(this, target);
            }
        }
    }

    private void hideFromAll(Player target) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(target.getUniqueId())) {
                other.hidePlayer(this, target);
            }
        }
    }

    private static ItemStack icon(String fallbackId, String... ids) {
        Material m = null;
        for (String id : ids) {
            m = Material.matchMaterial(id);
            if (m != null) {
                break;
            }
        }
        if (m == null) {
            m = Material.matchMaterial(fallbackId);
        }
        if (m == null) {
            m = Material.PAPER;
        }
        return new ItemStack(m, 1);
    }

    private static ItemStack button(ItemStack item, String name, String... loreLines) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> lore = new ArrayList<String>();
            for (String line : loreLines) {
                lore.add(line);
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void buildGuiActions() {
        guiActions.clear();
        guiActions.put(19, "kit");
        guiActions.put(21, "heal");
        guiActions.put(23, "fly");
        guiActions.put(25, "god");
        guiActions.put(28, "vanish");
        guiActions.put(30, "gamemode");
        guiActions.put(32, "clear");
        guiActions.put(34, "clearfx");
        guiActions.put(37, "time");
        guiActions.put(39, "weather");
        guiActions.put(41, "save");
        guiActions.put(43, "spawn");
        guiActions.put(45, "mainmenu");
        guiActions.put(49, "close");
    }

    private Inventory createGui(Player p) {
        StaffHolder holder = new StaffHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, ChatColor.DARK_RED + "管理员面板");
        holder.setInventory(inv);
        Material glass = Material.matchMaterial("GRAY_STAINED_GLASS_PANE");
        if (glass == null) {
            glass = Material.matchMaterial("STAINED_GLASS_PANE");
        }
        if (glass != null) {
            ItemStack pane = new ItemStack(glass, 1);
            ItemMeta pm = pane.getItemMeta();
            if (pm != null) {
                pm.setDisplayName(" ");
                pane.setItemMeta(pm);
            }
            for (int i = 0; i < inv.getSize(); i++) {
                inv.setItem(i, pane);
            }
        }
        boolean vanishedNow = vanished.contains(p.getUniqueId());
        inv.setItem(4, button(icon("PAPER", "BOOK"), ChatColor.GOLD + "" + ChatColor.BOLD + "管理员：" + p.getName(),
                ChatColor.GRAY + "生命：" + ChatColor.GREEN + String.format("%.0f", p.getHealth()) + "/" + String.format("%.0f", p.getMaxHealth()),
                ChatColor.GRAY + "饥饿：" + ChatColor.GREEN + p.getFoodLevel() + "/20",
                ChatColor.GRAY + "游戏模式：" + ChatColor.YELLOW + p.getGameMode().name(),
                ChatColor.GRAY + "飞行：" + (p.getAllowFlight() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")
                        + ChatColor.GRAY + "  无敌：" + (p.isInvulnerable() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")
                        + ChatColor.GRAY + "  隐身：" + (vanishedNow ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭")));
        inv.setItem(19, button(icon("NETHERITE_CHESTPLATE", "NETHERITE_CHESTPLATE", "DIAMOND_CHESTPLATE"),
                ChatColor.RED + "" + ChatColor.BOLD + "管理员神装",
                ChatColor.GRAY + "一键领取整套管理员专属神装",
                ChatColor.GRAY + "神盔 / 神甲 / 神腿 / 神靴 · 全套下界合金工具",
                ChatColor.GRAY + "神剑 / 神镐 / 神斧 / 神铲 / 神锄 / 神弓 / 神弩",
                ChatColor.LIGHT_PURPLE + "只附魔对应可用附魔，等级 255（含经验修补）",
                ChatColor.LIGHT_PURPLE + "神剑不附魔击退",
                ChatColor.DARK_RED + "只有管理员可以使用",
                ChatColor.YELLOW + "点击领取"));
        inv.setItem(21, button(icon("GOLDEN_APPLE", "GOLDEN_APPLE"), ChatColor.GREEN + "治疗与饱食",
                ChatColor.GRAY + "回满生命值、饥饿值和饱和度", ChatColor.GRAY + "并清除身上的火焰", ChatColor.YELLOW + "点击治疗"));
        inv.setItem(23, button(icon("FEATHER", "FEATHER"), ChatColor.AQUA + "切换飞行",
                ChatColor.GRAY + "当前：" + (p.getAllowFlight() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "点击开启 / 关闭飞行模式"));
        inv.setItem(25, button(icon("DIAMOND_CHESTPLATE", "DIAMOND_CHESTPLATE", "IRON_CHESTPLATE"), ChatColor.GOLD + "切换无敌",
                ChatColor.GRAY + "当前：" + (p.isInvulnerable() ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "点击开启 / 关闭无敌状态"));
        inv.setItem(28, button(icon("EYE_OF_ENDER", "EYE_OF_ENDER", "ENDER_EYE", "SLIME_BALL"), ChatColor.LIGHT_PURPLE + "切换隐身",
                ChatColor.GRAY + "当前：" + (vanishedNow ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"),
                ChatColor.GRAY + "对其他玩家隐藏自己"));
        inv.setItem(30, button(icon("COMPASS", "COMPASS"), ChatColor.YELLOW + "切换游戏模式",
                ChatColor.GRAY + "当前：" + p.getGameMode().name(),
                ChatColor.GRAY + "生存 → 创造 → 冒险 → 旁观"));
        inv.setItem(32, button(icon("LAVA_BUCKET", "LAVA_BUCKET", "BUCKET"), ChatColor.RED + "清理背包",
                ChatColor.GRAY + "清空自己的整个背包", ChatColor.YELLOW + "点击清空"));
        inv.setItem(34, button(icon("MILK_BUCKET", "MILK_BUCKET", "BUCKET"), ChatColor.YELLOW + "清除药水效果",
                ChatColor.GRAY + "清除自己身上所有的状态效果", ChatColor.YELLOW + "点击清除"));
        inv.setItem(37, button(icon("CLOCK", "CLOCK", "WATCH"), ChatColor.GOLD + "切换白天 / 夜晚",
                ChatColor.GRAY + "快速调整世界时间", ChatColor.YELLOW + "点击切换"));
        inv.setItem(39, button(icon("WATER_BUCKET", "WATER_BUCKET", "BUCKET"), ChatColor.BLUE + "切换晴天 / 雨天",
                ChatColor.GRAY + "快速调整世界天气", ChatColor.YELLOW + "点击切换"));
        inv.setItem(41, button(icon("BOOK", "BOOK"), ChatColor.GREEN + "保存世界",
                ChatColor.GRAY + "执行 save-all 保存全部世界", ChatColor.YELLOW + "点击保存"));
        inv.setItem(43, button(icon("COMPASS", "MAP"), ChatColor.AQUA + "回到世界出生点",
                ChatColor.GRAY + "立刻传送到当前世界的出生点", ChatColor.YELLOW + "点击传送"));
        inv.setItem(45, button(icon("BOOK", "PAPER"), ChatColor.YELLOW + "返回主菜单",
                ChatColor.GRAY + "返回 PythonMC 功能菜单"));
        inv.setItem(49, button(icon("BARRIER", "BARRIER"), ChatColor.DARK_GRAY + "关闭菜单",
                ChatColor.GRAY + "关闭管理员面板"));
        return inv;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof StaffHolder)) {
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
        } else if (action.equals("mainmenu")) {
            p.closeInventory();
            if (!Bukkit.dispatchCommand(p, "b")) {
                p.closeInventory();
            }
        } else {
            runAction(p, action, p);
            p.openInventory(createGui(p));
        }
    }

    private void runAction(Player actor, String action, Player target) {
        if (action.equals("heal")) {
            heal(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已治疗并喂饱 " + target.getName() + "。");
        } else if (action.equals("fly")) {
            boolean next = !target.getAllowFlight();
            target.setAllowFlight(next);
            if (next) {
                target.setFlying(true);
            } else {
                target.setFlying(false);
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的飞行：" + (next ? "开启" : "关闭"));
        } else if (action.equals("god")) {
            boolean next = !target.isInvulnerable();
            target.setInvulnerable(next);
            if (next) {
                target.setFireTicks(0);
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的无敌：" + (next ? "开启" : "关闭"));
        } else if (action.equals("gamemode")) {
            GameMode cur = target.getGameMode();
            GameMode next;
            if (cur == GameMode.SURVIVAL) {
                next = GameMode.CREATIVE;
            } else if (cur == GameMode.CREATIVE) {
                next = GameMode.ADVENTURE;
            } else if (cur == GameMode.ADVENTURE) {
                next = GameMode.SPECTATOR;
            } else {
                next = GameMode.SURVIVAL;
            }
            target.setGameMode(next);
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的游戏模式已切换为 " + next.name());
        } else if (action.equals("vanish")) {
            toggleVanish(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + target.getName() + " 的隐身：" + (vanished.contains(target.getUniqueId()) ? "开启" : "关闭"));
        } else if (action.equals("clear")) {
            target.getInventory().clear();
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已清空 " + target.getName() + " 的背包。");
        } else if (action.equals("clearfx")) {
            for (org.bukkit.potion.PotionEffect eff : new ArrayList<org.bukkit.potion.PotionEffect>(target.getActivePotionEffects())) {
                target.removePotionEffect(eff.getType());
            }
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已清除 " + target.getName() + " 身上的全部药水效果。");
        } else if (action.equals("time")) {
            World w = target.getWorld();
            long time = w.getTime() % 24000L;
            if (time >= 13000L && time <= 23000L) {
                w.setTime(1000L);
                actor.sendMessage(PREFIX + ChatColor.GREEN + "已切换为白天。");
            } else {
                w.setTime(13000L);
                actor.sendMessage(PREFIX + ChatColor.GREEN + "已切换为夜晚。");
            }
        } else if (action.equals("weather")) {
            World w = target.getWorld();
            boolean nowStorm = w.hasStorm();
            w.setStorm(!nowStorm);
            w.setThundering(false);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "天气已切换为：" + (!nowStorm ? "雨天" : "晴天"));
        } else if (action.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
        } else if (action.equals("spawn")) {
            Location loc = target.getWorld().getSpawnLocation();
            target.teleport(loc);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已回到世界出生点。");
        } else if (action.equals("kit")) {
            if (!isAdmin(actor) || !isAdmin(target)) {
                actor.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以领取和使用。");
                return;
            }
            giveAdminKit(target);
            actor.sendMessage(PREFIX + ChatColor.GREEN + "已发放管理员神装给 " + target.getName() + "。");
            target.sendMessage(PREFIX + ChatColor.GOLD + "管理员神装已发放到背包（装备 / 工具只附魔对应可用附魔，等级 255，仅管理员可用）。");
        }
    }

    private static boolean isAdmin(Player p) {
        if (p == null) {
            return false;
        }
        return p.isOp() || p.hasPermission("pythonmc.admin");
    }

    private static boolean isAdminKit(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        try {
            if (KIT_KEY != null) {
                PersistentDataContainer pdc = meta.getPersistentDataContainer();
                if (pdc.has(KIT_KEY, PersistentDataType.BYTE)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (meta.hasDisplayName()) {
                String dn = ChatColor.stripColor(meta.getDisplayName());
                if (dn != null && dn.contains("管理员神")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            List<String> lore = meta.getLore();
            if (lore != null) {
                for (String line : lore) {
                    if (line == null) {
                        continue;
                    }
                    String plain = ChatColor.stripColor(line);
                    if (plain != null && plain.contains("[管理员专用]")) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean canUseEnchant(ItemStack item, Enchantment ench) {
        if (item == null || ench == null) {
            return false;
        }
        try {
            if (item.getType().name().endsWith("_SWORD") && ench.equals(Enchantment.KNOCKBACK)) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (ench.canEnchantItem(item)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (ench.equals(Enchantment.MENDING) && item.getType().getMaxDurability() > 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void markAdminKit(ItemStack item, boolean applyEnchants) {
        if (item == null || item.getType() == Material.AIR) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            try {
                if (KIT_KEY != null) {
                    meta.getPersistentDataContainer().set(KIT_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
                }
            } catch (Throwable ignored) {
            }
            List<String> lore = new ArrayList<String>();
            try {
                if (meta.hasLore() && meta.getLore() != null) {
                    lore.addAll(meta.getLore());
                }
            } catch (Throwable ignored) {
            }
            lore.add(ChatColor.DARK_RED + "[管理员专用] 只有管理员可以使用");
            if (applyEnchants) {
                lore.add(ChatColor.LIGHT_PURPLE + "只附魔本装备可用附魔，等级：" + ADMIN_ENCHANT_LEVEL);
                try {
                    for (Enchantment e : Enchantment.values()) {
                        if (!canUseEnchant(item, e)) {
                            continue;
                        }
                        try {
                            meta.addEnchant(e, ADMIN_ENCHANT_LEVEL, true);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            try {
                meta.setLore(lore);
            } catch (Throwable ignored) {
            }
            item.setItemMeta(meta);
        }
        if (applyEnchants) {
            try {
                for (Enchantment e : Enchantment.values()) {
                    if (!canUseEnchant(item, e)) {
                        continue;
                    }
                    try {
                        if (!item.containsEnchantment(e) || item.getEnchantmentLevel(e) != ADMIN_ENCHANT_LEVEL) {
                            item.addUnsafeEnchantment(e, ADMIN_ENCHANT_LEVEL);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private ItemStack kitItem(String fallbackId, String name, boolean unbreakable) {
        ItemStack item = icon(fallbackId, fallbackId);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (unbreakable) {
                try {
                    meta.setUnbreakable(true);
                } catch (Throwable ignored) {
                }
            }
            item.setItemMeta(meta);
        }
        markAdminKit(item, true);
        return item;
    }

    private ItemStack kitSupply(ItemStack item) {
        if (item == null) {
            return null;
        }
        markAdminKit(item, false);
        return item;
    }

    private static void giveKitItem(Player p, ItemStack item) {
        if (p == null || item == null) {
            return;
        }
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(item);
        for (ItemStack it : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), it);
        }
    }

    private void giveAdminKit(Player p) {
        if (p == null) {
            return;
        }
        if (!isAdmin(p)) {
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用。");
            return;
        }
        giveKitItem(p, kitItem("NETHERITE_HELMET", ChatColor.RED + "管理员神盔", true));
        giveKitItem(p, kitItem("NETHERITE_CHESTPLATE", ChatColor.RED + "管理员神甲", true));
        giveKitItem(p, kitItem("NETHERITE_LEGGINGS", ChatColor.RED + "管理员神腿", true));
        giveKitItem(p, kitItem("NETHERITE_BOOTS", ChatColor.RED + "管理员神靴", true));
        giveKitItem(p, kitItem("NETHERITE_SWORD", ChatColor.RED + "" + ChatColor.BOLD + "管理员神剑", true));
        giveKitItem(p, kitItem("NETHERITE_PICKAXE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神镐", true));
        giveKitItem(p, kitItem("NETHERITE_AXE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神斧", true));
        giveKitItem(p, kitItem("NETHERITE_SHOVEL", ChatColor.RED + "" + ChatColor.BOLD + "管理员神铲", true));
        giveKitItem(p, kitItem("NETHERITE_HOE", ChatColor.RED + "" + ChatColor.BOLD + "管理员神锄", true));
        giveKitItem(p, kitItem("BOW", ChatColor.RED + "" + ChatColor.BOLD + "管理员神弓", true));
        giveKitItem(p, kitItem("CROSSBOW", ChatColor.RED + "" + ChatColor.BOLD + "管理员神弩", true));
        giveKitItem(p, kitSupply(new ItemStack(icon("GOLDEN_APPLE", "GOLDEN_APPLE").getType(), 16)));
        giveKitItem(p, kitSupply(new ItemStack(icon("ENDER_PEARL", "ENDER_PEARL").getType(), 16)));
        giveKitItem(p, kitSupply(new ItemStack(icon("TOTEM_OF_UNDYING", "TOTEM_OF_UNDYING", "GOLDEN_APPLE").getType(), 2)));
        giveKitItem(p, kitSupply(new ItemStack(icon("COOKED_BEEF", "COOKED_BEEF", "BREAD").getType(), 64)));
    }

    private static void stripAdminKit(Player p, boolean notify) {
        if (p == null || isAdmin(p)) {
            return;
        }
        boolean removed = false;
        try {
            PlayerInventory inv = p.getInventory();
            ItemStack[] contents = inv.getContents();
            for (int i = 0; i < contents.length; i++) {
                if (isAdminKit(contents[i])) {
                    inv.setItem(i, null);
                    removed = true;
                }
            }
            if (isAdminKit(p.getItemOnCursor())) {
                p.setItemOnCursor(null);
                removed = true;
            }
        } catch (Throwable ignored) {
        }
        if (removed && notify) {
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用，已自动收回。");
        }
    }

    private static boolean guardNonAdminKit(Player p) {
        if (p == null || isAdmin(p)) {
            return false;
        }
        boolean has = false;
        try {
            ItemStack[] contents = p.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                if (isAdminKit(contents[i])) {
                    has = true;
                    break;
                }
            }
            if (!has && isAdminKit(p.getItemOnCursor())) {
                has = true;
            }
        } catch (Throwable ignored) {
        }
        if (has) {
            stripAdminKit(p, true);
        }
        return has;
    }

    @EventHandler
    public void onKitJoin(PlayerJoinEvent e) {
        stripAdminKit(e.getPlayer(), false);
    }

    @EventHandler
    public void onKitPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem().getItemStack())) {
            e.setCancelled(true);
            e.getItem().remove();
            p.sendMessage(PREFIX + ChatColor.RED + "管理员神装只有管理员可以使用，无法拾取。");
        }
    }

    @EventHandler
    public void onKitHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(p.getInventory().getItem(e.getNewSlot()))) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem()) || isAdminKit(p.getInventory().getItemInMainHand())
                || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getItem())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitAttack(EntityDamageByEntityEvent e) {
        Player p = null;
        if (e.getDamager() instanceof Player) {
            p = (Player) e.getDamager();
        } else if (e.getDamager() instanceof Projectile) {
            Object shooter = ((Projectile) e.getDamager()).getShooter();
            if (shooter instanceof Player) {
                p = (Player) shooter;
            }
        }
        if (p == null || isAdmin(p)) {
            return;
        }
        if (isAdminKit(p.getInventory().getItemInMainHand()) || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        if (isAdmin(p)) {
            return;
        }
        if (isAdminKit(e.getBow()) || isAdminKit(p.getInventory().getItemInMainHand())
                || isAdminKit(p.getInventory().getItemInOffHand())) {
            e.setCancelled(true);
            stripAdminKit(p, true);
        }
    }

    @EventHandler
    public void onKitInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        if (isAdmin(p)) {
            return;
        }
        boolean bad = isAdminKit(e.getCurrentItem()) || isAdminKit(e.getCursor());
        if (!bad) {
            return;
        }
        e.setCancelled(true);
        try {
            if (isAdminKit(e.getCursor())) {
                e.setCursor(null);
            }
        } catch (Throwable ignored) {
        }
        stripAdminKit(p, true);
    }

    private void heal(Player p) {
        p.setHealth(p.getMaxHealth());
        p.setFoodLevel(20);
        p.setSaturation(20.0F);
        p.setFireTicks(0);
    }

    private void toggleVanish(Player p) {
        UUID id = p.getUniqueId();
        if (vanished.contains(id)) {
            vanished.remove(id);
            showToAll(p);
            p.setCollidable(true);
        } else {
            vanished.add(id);
            hideFromAll(p);
            p.setCollidable(false);
        }
    }

    private Player resolveTarget(CommandSender sender, String[] args, int index) {
        if (args.length > index) {
            Player t = Bukkit.getPlayerExact(args[index]);
            if (t == null) {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.getName().equalsIgnoreCase(args[index])) {
                        t = o;
                        break;
                    }
                }
            }
            if (t == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "找不到在线玩家：" + args[index]);
            }
            return t;
        }
        if (sender instanceof Player) {
            return (Player) sender;
        }
        sender.sendMessage(PREFIX + ChatColor.RED + "控制台使用时需要指定玩家名。");
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("pythonmc.admin")) {
            sender.sendMessage(PREFIX + ChatColor.RED + "你没有权限使用管理员工具箱。");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("menu") || args[0].equalsIgnoreCase("gui")) {
            if (!(sender instanceof Player)) {
                sendHelp(sender);
                return true;
            }
            ((Player) sender).openInventory(createGui((Player) sender));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ENGLISH);
        if (sub.equals("help")) {
            sendHelp(sender);
            return true;
        }
        if (sub.equals("heal")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                heal(t);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已治疗并喂饱 " + t.getName() + "。");
            }
            return true;
        }
        if (sub.equals("feed")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                t.setFoodLevel(20);
                t.setSaturation(20.0F);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已喂饱 " + t.getName() + "。");
            }
            return true;
        }
        if (sub.equals("fly")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                runAction(sender instanceof Player ? (Player) sender : t, "fly", t);
            }
            return true;
        }
        if (sub.equals("god")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                runAction(sender instanceof Player ? (Player) sender : t, "god", t);
            }
            return true;
        }
        if (sub.equals("vanish")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以使用隐身。");
                return true;
            }
            Player p = (Player) sender;
            toggleVanish(p);
            p.sendMessage(PREFIX + ChatColor.GREEN + "隐身已" + (vanished.contains(p.getUniqueId()) ? "开启" : "关闭") + "。");
            return true;
        }
        if (sub.equals("day") || sub.equals("night")) {
            World w = sender instanceof Player ? ((Player) sender).getWorld() : Bukkit.getWorlds().get(0);
            w.setTime(sub.equals("day") ? 1000L : 13000L);
            sender.sendMessage(PREFIX + ChatColor.GREEN + "时间已设置为：" + (sub.equals("day") ? "白天" : "夜晚"));
            return true;
        }
        if (sub.equals("sun") || sub.equals("rain") || sub.equals("thunder")) {
            World w = sender instanceof Player ? ((Player) sender).getWorld() : Bukkit.getWorlds().get(0);
            if (sub.equals("sun")) {
                w.setStorm(false);
                w.setThundering(false);
            } else if (sub.equals("rain")) {
                w.setStorm(true);
                w.setThundering(false);
            } else {
                w.setStorm(true);
                w.setThundering(true);
            }
            sender.sendMessage(PREFIX + ChatColor.GREEN + "天气已切换到：" + sub);
            return true;
        }
        if (sub.equals("save")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all");
            sender.sendMessage(PREFIX + ChatColor.GREEN + "已执行 save-all 保存世界。");
            return true;
        }
        if (sub.equals("kit")) {
            Player t = resolveTarget(sender, args, 1);
            if (t != null) {
                if (!isAdmin(t)) {
                    sender.sendMessage(PREFIX + ChatColor.RED + "管理员神装只能发给管理员，普通玩家无法领取和使用。");
                    return true;
                }
                giveAdminKit(t);
                sender.sendMessage(PREFIX + ChatColor.GREEN + "已发放管理员神装给 " + t.getName() + "。");
                t.sendMessage(PREFIX + ChatColor.GOLD + "管理员神装已发放到背包（装备 / 工具只附魔对应可用附魔，等级 255，仅管理员可用）。");
            }
            return true;
        }
        if (sub.equals("whois")) {
            Player t = resolveTarget(sender, args, 1);
            if (t == null) {
                return true;
            }
            Location loc = t.getLocation();
            sender.sendMessage(PREFIX + ChatColor.GOLD + "玩家信息：" + ChatColor.WHITE + t.getName());
            sender.sendMessage(ChatColor.GRAY + "  UUID：" + t.getUniqueId());
            sender.sendMessage(ChatColor.GRAY + "  游戏模式：" + t.getGameMode().name() + "   OP：" + (t.isOp() ? "是" : "否"));
            sender.sendMessage(ChatColor.GRAY + "  生命：" + String.format("%.1f", t.getHealth()) + "/" + String.format("%.1f", t.getMaxHealth())
                    + "  饥饿：" + t.getFoodLevel() + "  等级：" + t.getLevel());
            sender.sendMessage(ChatColor.GRAY + "  位置：" + loc.getWorld().getName() + " (" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ() + ")");
            sender.sendMessage(ChatColor.GRAY + "  延迟：" + t.getPing() + " ms");
            return true;
        }
        if (sub.equals("invsee")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage(PREFIX + "只有玩家可以查看其他玩家的背包。");
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(PREFIX + "用法：/staff invsee <玩家>");
                return true;
            }
            Player t = Bukkit.getPlayerExact(args[1]);
            if (t == null) {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o.getName().equalsIgnoreCase(args[1])) {
                        t = o;
                        break;
                    }
                }
            }
            if (t == null) {
                sender.sendMessage(PREFIX + ChatColor.RED + "找不到在线玩家：" + args[1]);
                return true;
            }
            ((Player) sender).openInventory(t.getInventory());
            sender.sendMessage(PREFIX + ChatColor.GREEN + "正在查看 " + t.getName() + " 的背包，可直接整理或转移物品。");
            return true;
        }
        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(PREFIX + ChatColor.GOLD + "管理员工具箱命令：");
        sender.sendMessage(ChatColor.GRAY + "/staff" + ChatColor.DARK_GRAY + "  打开管理员菜单");
        sender.sendMessage(ChatColor.GRAY + "/staff heal|feed|fly|god [玩家]");
        sender.sendMessage(ChatColor.GRAY + "/staff vanish" + ChatColor.DARK_GRAY + "  隐身开关");
        sender.sendMessage(ChatColor.GRAY + "/staff whois [玩家]" + ChatColor.DARK_GRAY + "  查看玩家信息");
        sender.sendMessage(ChatColor.GRAY + "/staff invsee <玩家>" + ChatColor.DARK_GRAY + "  查看并整理玩家背包");
        sender.sendMessage(ChatColor.GRAY + "/staff kit [玩家]" + ChatColor.DARK_GRAY + "  发放管理员神装");
        sender.sendMessage(ChatColor.GRAY + "/staff day|night|sun|rain|thunder|save");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<String>();
        if (args.length == 1) {
            String[] subs = new String[] {"menu", "heal", "feed", "fly", "god", "vanish", "whois", "invsee", "day", "night", "sun", "rain", "thunder", "save", "kit", "help"};
            String pre = args[0].toLowerCase(Locale.ENGLISH);
            for (String s : subs) {
                if (s.startsWith(pre)) {
                    out.add(s);
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ENGLISH);
            if (sub.equals("heal") || sub.equals("feed") || sub.equals("fly") || sub.equals("god")
                    || sub.equals("whois") || sub.equals("invsee") || sub.equals("kit")) {
                String pre = args[1].toLowerCase(Locale.ENGLISH);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ENGLISH).startsWith(pre)) {
                        out.add(p.getName());
                    }
                }
            }
        }
        return out;
    }
}
