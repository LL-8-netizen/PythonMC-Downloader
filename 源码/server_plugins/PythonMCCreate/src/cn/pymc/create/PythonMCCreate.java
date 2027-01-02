package cn.pymc.create;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

public class PythonMCCreate extends JavaPlugin implements Listener, CommandExecutor {

    private static final String TITLE_MAIN = "\u00a78\u2699 \u00a7b\u00a7lPythonMC \u673a\u68b0\u52a8\u529b";
    private static final String TITLE_RECIPES = "\u00a78\u2699 \u00a7e\u673a\u68b0\u52a0\u5de5\u914d\u65b9";
    private static final String PREFIX = "\u00a7b[\u673a\u68b0\u52a8\u529b] \u00a7r";
    private static final int[] RECIPE_SLOTS = new int[] {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    };

    private static class MachineType {
        final String id;
        final String name;
        final String category;
        final Material material;
        final int stress;
        final String desc;
        final String hint;
        final int slot;

        MachineType(String id, String name, String category, Material material, int stress, String desc, String hint, int slot) {
            this.id = id;
            this.name = name;
            this.category = category;
            this.material = material;
            this.stress = stress;
            this.desc = desc;
            this.hint = hint;
            this.slot = slot;
        }
    }

    private static class Machine {
        final String world;
        final int x;
        final int y;
        final int z;
        final String type;
        final String owner;
        final String key;

        Machine(String world, int x, int y, int z, String type, String owner) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type;
            this.owner = owner;
            this.key = keyOf(world, x, y, z);
        }

        static String keyOf(String world, int x, int y, int z) {
            return world + "|" + x + "|" + y + "|" + z;
        }
    }

    private static class Network {
        final int capacity;
        final int demand;
        final List<Machine> parts;
        final Map<String, Integer> generatorCounts;

        Network(int capacity, int demand, List<Machine> parts, Map<String, Integer> generatorCounts) {
            this.capacity = capacity;
            this.demand = demand;
            this.parts = parts;
            this.generatorCounts = generatorCounts;
        }
    }

    private static class Result {
        final Material out;
        final int amount;
        final Material bonus;
        final double chance;
        final int bonusAmount;

        Result(Material out, int amount) {
            this(out, amount, null, 0.0D, 0);
        }

        Result(Material out, int amount, Material bonus, double chance, int bonusAmount) {
            this.out = out;
            this.amount = amount;
            this.bonus = bonus;
            this.chance = chance;
            this.bonusAmount = bonusAmount;
        }
    }

    private static class RecipeEntry {
        final Material icon;
        final String machineId;
        final String line;

        RecipeEntry(Material icon, String machineId, String line) {
            this.icon = icon;
            this.machineId = machineId;
            this.line = line;
        }
    }

    private static class CreateHolder implements InventoryHolder {
        final String view;
        final int page;

        CreateHolder(String view, int page) {
            this.view = view;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final LinkedHashMap<String, MachineType> types = new LinkedHashMap<String, MachineType>();
    private final List<String> typeOrder = new ArrayList<String>();
    private final Map<String, Machine> machines = new HashMap<String, Machine>();
    private final Map<String, Long> crankUntil = new HashMap<String, Long>();
    private final Map<UUID, Long> clickCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Long> kitCooldown = new HashMap<UUID, Long>();
    private final EnumMap<Material, Result> pressRecipes = new EnumMap<Material, Result>(Material.class);
    private final EnumMap<Material, Result> mixerRecipes = new EnumMap<Material, Result>(Material.class);
    private final EnumMap<Material, Result> crusherRecipes = new EnumMap<Material, Result>(Material.class);
    private final List<RecipeEntry> recipeEntries = new ArrayList<RecipeEntry>();

    private NamespacedKey mechKey;
    private File dataFile;
    private YamlConfiguration data;

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        mechKey = new NamespacedKey(this, "mech_type");
        dataFile = new File(getDataFolder(), "machines.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        initTypes();
        initRecipes();
        buildRecipeEntries();
        loadMachines();
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("create") != null) {
            getCommand("create").setExecutor(this);
        }
        getLogger().info("PythonMC 机械动力已加载：10 种机械部件，右键机器查看应力网络。");
    }

    @Override
    public void onDisable() {
        saveData();
    }

    private void addType(String id, String name, String category, Material material, int stress, String desc, String hint, int slot) {
        types.put(id, new MachineType(id, name, category, material, stress, desc, hint, slot));
        typeOrder.add(id);
    }

    private void initTypes() {
        addType("water_wheel", "\u6c34\u8f66", "\u5e94\u529b\u53d1\u751f", Material.OAK_PLANKS, 24,
                "\u653e\u5728\u6c34\u8fb9\uff08\u5468\u56f4 5 \u683c\u5185\u6709\u6c34\uff09\u65f6\u8f93\u51fa 24 SU \u5e94\u529b",
                "\u6c34\u8f66\u9760\u8fd1\u6c34\u6e90\u5c31\u80fd\u8f6c\u52a8\uff0c\u53ef\u591a\u53f0\u53e0\u52a0\u5e94\u529b", 10);
        addType("windmill", "\u98ce\u8f66", "\u5e94\u529b\u53d1\u751f", Material.WHITE_WOOL, 32,
                "\u9732\u5929\uff08\u4e0a\u65b9 10 \u683c\u65e0\u906e\u6321\uff09\u8f93\u51fa 32 SU\uff0c\u5ba4\u5185\u4ec5 8 SU",
                "\u628a\u98ce\u8f66\u653e\u5728\u5c4b\u9876\u6216\u7a7a\u65f7\u9ad8\u5904\u53ef\u83b7\u5f97\u6ee1\u989d\u5e94\u529b", 12);
        addType("crank", "\u624b\u6447\u66f2\u67c4", "\u5e94\u529b\u53d1\u751f", Material.LEVER, 8,
                "\u53f3\u952e\u6447\u52a8\u540e\u4e3a\u7f51\u7edc\u63d0\u4f9b 8 SU\uff0c\u6301\u7eed 8 \u79d2",
                "\u4e00\u4e2a\u4eba\u4e5f\u80fd\u542f\u52a8\u673a\u5668\uff0c\u591a\u4e2a\u66f2\u67c4\u53ef\u53e0\u52a0", 14);
        addType("shaft", "\u4f20\u52a8\u6746", "\u4f20\u52a8\u90e8\u4ef6", Material.CHAIN, 0,
                "\u8fde\u63a5\u76f8\u90bb\u7684\u53d1\u7535\u673a\u3001\u9f7f\u8f6e\u4e0e\u52a0\u5de5\u673a\u5668",
                "\u6240\u6709\u673a\u68b0\u90e8\u4ef6\u76f8\u90bb\uff08\u5305\u62ec\u659c\u89d2\uff09\u5373\u53ef\u81ea\u52a8\u8fde\u7f51", 19);
        addType("gear", "\u9f7f\u8f6e", "\u4f20\u52a8\u90e8\u4ef6", Material.COBBLESTONE_WALL, 0,
                "\u4f20\u9012\u5e94\u529b\u5e76\u6539\u53d8\u8f6c\u901f\u65b9\u5411\uff0c\u540c\u6837\u53ef\u4e0e\u5468\u8fb9\u673a\u68b0\u8fde\u7f51",
                "\u9002\u5408\u62d0\u5f2f\u6216\u5206\u652f\u5e03\u7f6e\u5e94\u529b\u7ebf\u8def", 21);
        addType("casing", "\u673a\u58f3", "\u4f20\u52a8\u90e8\u4ef6", Material.POLISHED_ANDESITE, 0,
                "\u5b89\u5168\u4f20\u9012\u5e94\u529b\u7684\u4e2d\u7ee7\u65b9\u5757\uff0c\u4e5f\u53ef\u7528\u4f5c\u673a\u5668\u5916\u58f3",
                "\u6309\u7167\u5e94\u529b\u7ebf\u8def\u6446\u653e\u5373\u53ef\u4e0e\u673a\u5668\u8fde\u63a5", 23);
        addType("press", "\u673a\u68b0\u538b\u529b\u673a", "\u52a0\u5de5\u673a\u5668", Material.ANVIL, -8,
                "\u6d88\u8017 8 SU\uff1a\u628a\u5706\u77f3\u3001\u77f3\u82f1\u7c89\u3001\u7c98\u571f\u7b49\u538b\u5236\u6210\u66f4\u7cbe\u7ec6\u7684\u6750\u6599",
                "\u624b\u6301\u6750\u6599\u53f3\u952e\u673a\u5668\u5373\u53ef\u538b\u5236", 28);
        addType("mixer", "\u673a\u68b0\u6405\u62cc\u5668", "\u52a0\u5de5\u673a\u5668", Material.CAULDRON, -8,
                "\u6d88\u8017 8 SU\uff1a\u6405\u62cc\u519c\u4ea7\u54c1\u4e0e\u98df\u6750\uff0c\u5236\u4f5c\u7cd6\u3001\u9762\u5305\u3001\u66f2\u5947\u7b49",
                "\u624b\u6301\u539f\u6599\u6599\u53f3\u952e\u673a\u5668\u5373\u53ef\u6405\u62cc", 30);
        addType("saw", "\u673a\u68b0\u952f", "\u52a0\u5de5\u673a\u5668", Material.STONECUTTER, -8,
                "\u6d88\u8017 8 SU\uff1a\u628a\u4efb\u610f\u539f\u6728\u3001\u6728\u5934\u952f\u6210 6 \u4efd\u5bf9\u5e94\u6728\u677f\uff0c\u4e5f\u80fd\u628a\u6728\u677f\u952f\u6210\u6728\u68cd",
                "\u624b\u6301\u539f\u6728\u6216\u6728\u677f\u53f3\u952e\u673a\u5668", 32);
        addType("crusher", "\u7c89\u788e\u8f6e", "\u52a0\u5de5\u673a\u5668", Material.GRINDSTONE, -12,
                "\u6d88\u8017 12 SU\uff1a\u788e\u77f3\u3001\u4ea7\u7802\u3001\u500d\u589e\u77ff\u77f3\u4ea7\u91cf\uff0c\u8fd8\u6709\u6982\u7387\u6389\u843d\u989d\u5916\u4ea7\u7269",
                "\u624b\u6301\u77ff\u77f3\u3001\u5706\u77f3\u6216\u9aa8\u5934\u53f3\u952e\u673a\u5668", 34);
    }

    private void initRecipes() {
        pressRecipes.put(Material.COBBLESTONE, new Result(Material.STONE, 1));
        pressRecipes.put(Material.COBBLED_DEEPSLATE, new Result(Material.DEEPSLATE, 1));
        pressRecipes.put(Material.SAND, new Result(Material.SANDSTONE, 1));
        pressRecipes.put(Material.RED_SAND, new Result(Material.RED_SANDSTONE, 1));
        pressRecipes.put(Material.CLAY_BALL, new Result(Material.BRICK, 1));
        pressRecipes.put(Material.CLAY, new Result(Material.TERRACOTTA, 1));
        pressRecipes.put(Material.BONE, new Result(Material.BONE_MEAL, 3));
        pressRecipes.put(Material.BLAZE_ROD, new Result(Material.BLAZE_POWDER, 2));
        pressRecipes.put(Material.GRAVEL, new Result(Material.ANDESITE, 1));
        pressRecipes.put(Material.NETHERRACK, new Result(Material.NETHER_BRICK, 1));

        mixerRecipes.put(Material.SUGAR_CANE, new Result(Material.SUGAR, 3));
        mixerRecipes.put(Material.WHEAT, new Result(Material.BREAD, 1));
        mixerRecipes.put(Material.COCOA_BEANS, new Result(Material.COOKIE, 2));
        mixerRecipes.put(Material.POTATO, new Result(Material.BAKED_POTATO, 1));

        crusherRecipes.put(Material.COBBLESTONE, new Result(Material.GRAVEL, 1, Material.FLINT, 0.25D, 1));
        crusherRecipes.put(Material.STONE, new Result(Material.COBBLESTONE, 1));
        crusherRecipes.put(Material.GRAVEL, new Result(Material.SAND, 1, Material.GOLD_NUGGET, 0.10D, 1));
        crusherRecipes.put(Material.IRON_ORE, new Result(Material.RAW_IRON, 2, Material.RAW_IRON, 0.25D, 1));
        crusherRecipes.put(Material.DEEPSLATE_IRON_ORE, new Result(Material.RAW_IRON, 3, Material.RAW_IRON, 0.25D, 1));
        crusherRecipes.put(Material.GOLD_ORE, new Result(Material.RAW_GOLD, 2, Material.RAW_GOLD, 0.20D, 1));
        crusherRecipes.put(Material.DEEPSLATE_GOLD_ORE, new Result(Material.RAW_GOLD, 3, Material.RAW_GOLD, 0.20D, 1));
        crusherRecipes.put(Material.COPPER_ORE, new Result(Material.RAW_COPPER, 3, Material.RAW_COPPER, 0.30D, 2));
        crusherRecipes.put(Material.DEEPSLATE_COPPER_ORE, new Result(Material.RAW_COPPER, 4, Material.RAW_COPPER, 0.30D, 2));
        crusherRecipes.put(Material.COAL_ORE, new Result(Material.COAL, 2, Material.COAL, 0.25D, 1));
        crusherRecipes.put(Material.DEEPSLATE_COAL_ORE, new Result(Material.COAL, 3, Material.COAL, 0.25D, 1));
        crusherRecipes.put(Material.DIAMOND_ORE, new Result(Material.DIAMOND, 2, Material.DIAMOND, 0.15D, 1));
        crusherRecipes.put(Material.DEEPSLATE_DIAMOND_ORE, new Result(Material.DIAMOND, 2, Material.DIAMOND, 0.25D, 1));
        crusherRecipes.put(Material.REDSTONE_ORE, new Result(Material.REDSTONE, 6, Material.REDSTONE, 0.30D, 2));
        crusherRecipes.put(Material.DEEPSLATE_REDSTONE_ORE, new Result(Material.REDSTONE, 8, Material.REDSTONE, 0.30D, 2));
        crusherRecipes.put(Material.LAPIS_ORE, new Result(Material.LAPIS_LAZULI, 8, Material.LAPIS_LAZULI, 0.20D, 2));
        crusherRecipes.put(Material.DEEPSLATE_LAPIS_ORE, new Result(Material.LAPIS_LAZULI, 10, Material.LAPIS_LAZULI, 0.20D, 2));
        crusherRecipes.put(Material.EMERALD_ORE, new Result(Material.EMERALD, 2, Material.EMERALD, 0.15D, 1));
        crusherRecipes.put(Material.DEEPSLATE_EMERALD_ORE, new Result(Material.EMERALD, 3, Material.EMERALD, 0.15D, 1));
        crusherRecipes.put(Material.NETHER_GOLD_ORE, new Result(Material.GOLD_NUGGET, 5, Material.GOLD_NUGGET, 0.25D, 2));
        crusherRecipes.put(Material.NETHER_QUARTZ_ORE, new Result(Material.QUARTZ, 2, Material.QUARTZ, 0.20D, 1));
        crusherRecipes.put(Material.BLAZE_ROD, new Result(Material.BLAZE_POWDER, 3));
        crusherRecipes.put(Material.BONE, new Result(Material.BONE_MEAL, 5));
        crusherRecipes.put(Material.ANCIENT_DEBRIS, new Result(Material.NETHERITE_SCRAP, 1));
    }

    private void buildRecipeEntries() {
        recipeEntries.clear();
        for (Map.Entry<Material, Result> en : pressRecipes.entrySet()) {
            recipeEntries.add(entryFor("press", en.getKey(), en.getValue()));
        }
        for (Map.Entry<Material, Result> en : mixerRecipes.entrySet()) {
            recipeEntries.add(entryFor("mixer", en.getKey(), en.getValue()));
        }
        recipeEntries.add(new RecipeEntry(Material.OAK_LOG, "saw", "\u4efb\u610f\u539f\u6728 / \u6728\u5934 / \u83cc\u67c4 \u2192 \u5bf9\u5e94\u6728\u677f \u00d76"));
        recipeEntries.add(new RecipeEntry(Material.OAK_PLANKS, "saw", "\u4efb\u610f\u6728\u677f \u2192 \u6728\u68cd \u00d74"));
        recipeEntries.add(new RecipeEntry(Material.BONE, "saw", "\u9aa8\u5934 \u2192 \u9aa8\u7c89 \u00d74"));
        for (Map.Entry<Material, Result> en : crusherRecipes.entrySet()) {
            recipeEntries.add(entryFor("crusher", en.getKey(), en.getValue()));
        }
    }

    private RecipeEntry entryFor(String machineId, Material input, Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append(pretty(input)).append(" \u2192 ").append(pretty(r.out));
        if (r.amount > 1) sb.append(" \u00d7").append(r.amount);
        if (r.bonus != null) {
            sb.append("  (").append((int) Math.round(r.chance * 100.0D)).append("% \u989d\u5916 ").append(pretty(r.bonus));
            if (r.bonusAmount > 1) sb.append(" \u00d7").append(r.bonusAmount);
            sb.append(")");
        }
        return new RecipeEntry(r.out, machineId, sb.toString());
    }

    private static String pretty(Material m) {
        String n = m.name().toLowerCase();
        String[] parts = n.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (i > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.toString();
    }

    private void loadMachines() {
        machines.clear();
        List<String> list = data.getStringList("machines");
        boolean changed = false;
        for (String line : list) {
            String[] p = line.split("\\|", -1);
            if (p.length < 5) {
                changed = true;
                continue;
            }
            String world = p[0];
            int x;
            int y;
            int z;
            try {
                x = Integer.parseInt(p[1]);
                y = Integer.parseInt(p[2]);
                z = Integer.parseInt(p[3]);
            } catch (Throwable t) {
                changed = true;
                continue;
            }
            String type = p[4];
            String owner = p.length > 5 ? p[5] : "";
            MachineType mt = types.get(type);
            World w = Bukkit.getWorld(world);
            if (mt == null || w == null) {
                changed = true;
                continue;
            }
            if (w.isChunkLoaded(x >> 4, z >> 4)) {
                Material actual = w.getBlockAt(x, y, z).getType();
                if (actual != mt.material) {
                    changed = true;
                    continue;
                }
            }
            Machine m = new Machine(world, x, y, z, type, owner);
            machines.put(m.key, m);
        }
        if (changed) saveData();
    }

    private void saveData() {
        if (data == null || dataFile == null) return;
        List<String> list = new ArrayList<String>();
        for (Machine m : machines.values()) {
            list.add(m.world + "|" + m.x + "|" + m.y + "|" + m.z + "|" + m.type + "|" + (m.owner == null ? "" : m.owner));
        }
        data.set("machines", list);
        try {
            data.save(dataFile);
        } catch (Throwable t) {
            getLogger().warning("\u4fdd\u5b58\u673a\u68b0\u6570\u636e\u5931\u8d25\uff1a" + t);
        }
    }

    private boolean isMachineItem(ItemStack item) {
        return machineTypeOf(item) != null;
    }

    private String machineTypeOf(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        String id = meta.getPersistentDataContainer().get(mechKey, PersistentDataType.STRING);
        if (id == null || !types.containsKey(id)) return null;
        return id;
    }

    private ItemStack makeMachineItem(String id) {
        MachineType t = types.get(id);
        if (t == null) return null;
        ItemStack item = new ItemStack(t.material, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("\u00a7b\u00a7l\u2699 " + t.name);
            List<String> lore = new ArrayList<String>();
            lore.add("\u00a77\u7c7b\u578b\uff1a\u00a7f" + t.category);
            if (t.stress > 0) {
                lore.add("\u00a77\u5e94\u529b\uff1a\u00a7a+" + t.stress + " SU");
            } else if (t.stress < 0) {
                lore.add("\u00a77\u5e94\u529b\uff1a\u00a7c-" + (-t.stress) + " SU");
            } else {
                lore.add("\u00a77\u5e94\u529b\uff1a\u00a78\u4f20\u52a8\u90e8\u4ef6");
            }
            lore.add("\u00a77" + t.desc);
            lore.add("\u00a78" + t.hint);
            lore.add("\u00a7e\u653e\u7f6e\u540e\u53f3\u952e\u67e5\u770b\u5e94\u529b\u7f51\u7edc / \u4f7f\u7528");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(mechKey, PersistentDataType.STRING, id);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void giveOrDrop(Player p, ItemStack item) {
        if (item == null) return;
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(item);
        for (ItemStack rest : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
    }

    private ItemStack pane(Material m, String name) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            it.setItemMeta(meta);
        }
        return it;
    }

    private ItemStack makeInfo(Material m, String name, String... lines) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            List<String> lore = new ArrayList<String>();
            for (String s : lines) lore.add(s);
            meta.setLore(lore);
            it.setItemMeta(meta);
        }
        return it;
    }

    private void openMain(Player p) {
        Inventory inv = Bukkit.createInventory(new CreateHolder("main", 0), 54, TITLE_MAIN);
        Material paneMat = Material.CYAN_STAINED_GLASS_PANE;
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            inv.setItem(i, pane(edge ? Material.BLUE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        inv.setItem(4, makeInfo(Material.GOLDEN_PICKAXE, "\u00a7b\u00a7l\u2699 PythonMC \u673a\u68b0\u52a8\u529b",
                "\u00a77\u6536\u96c6\u6c34\u8f66\u3001\u98ce\u8f66\u4e0e\u624b\u6447\u66f2\u67c4\u63d0\u4f9b\u5e94\u529b\uff0c\u9a71\u52a8\u52a0\u5de5\u673a\u5668\u3002",
                "\u00a77\u6240\u6709\u673a\u68b0\u90e8\u4ef6\u76f8\u90bb\uff08\u542b\u659c\u89d2\uff09\u81ea\u52a8\u8fde\u6210\u5e94\u529b\u7f51\u7edc\u3002",
                "\u00a77\u53f3\u952e\u673a\u5668\u67e5\u770b\u5e94\u529b\u4f9b\u9700\uff0c\u5e94\u529b\u8db3\u591f\u65f6\u624b\u6301\u6750\u6599\u53f3\u952e\u52a0\u5de5\u3002",
                "\u00a7e\u4e0b\u65b9\u56fe\u6807\u70b9\u51fb\u5373\u53ef\u9886\u53d6\u5bf9\u5e94\u673a\u68b0\u90e8\u4ef6"));
        for (String id : typeOrder) {
            MachineType t = types.get(id);
            inv.setItem(t.slot, makeMachineItem(id));
        }
        inv.setItem(16, makeInfo(Material.CHEST, "\u00a7a\u00a7l\u9886\u53d6\u673a\u68b0\u52a8\u529b\u65b0\u624b\u5957\u88c5",
                "\u00a77\u4e00\u6b21\u9886\u53d6\u5168\u90e8 10 \u79cd\u673a\u68b0\u90e8\u4ef6\u5404 1 \u4e2a",
                "\u00a77\u6c34\u8f66\u3001\u98ce\u8f66\u3001\u624b\u6447\u66f2\u67c4\u3001\u4f20\u52a8\u6746\u3001\u9f7f\u8f6e\u3001\u673a\u58f3",
                "\u00a77\u538b\u529b\u673a\u3001\u6405\u62cc\u5668\u3001\u673a\u68b0\u952f\u3001\u7c89\u788e\u8f6e",
                "\u00a7e\u70b9\u51fb\u9886\u53d6"));
        inv.setItem(38, makeInfo(Material.BOOK, "\u00a7e\u00a7l\u5e94\u529b\u4e0e\u8fde\u7f51\u8bf4\u660e",
                "\u00a77\u6c34\u8f66\uff1a\u5468\u56f4 5 \u683c\u5185\u6709\u6c34 \u2192 +24 SU",
                "\u00a77\u98ce\u8f66\uff1a\u4e0a\u65b9\u9732\u5929 \u2192 +32 SU\uff0c\u5ba4\u5185 \u2192 +8 SU",
                "\u00a77\u624b\u6447\u66f2\u67c4\uff1a\u53f3\u952e\u6447\u52a8 \u2192 +8 SU \u6301\u7eed 8 \u79d2",
                "\u00a77\u52a0\u5de5\u673a\u5668\uff1a\u538b\u529b\u673a -8 / \u6405\u62cc\u5668 -8 / \u673a\u68b0\u952f -8 / \u7c89\u788e\u8f6e -12",
                "\u00a77\u4f20\u52a8\u6746\u3001\u9f7f\u8f6e\u3001\u673a\u58f3\u4e0d\u6d88\u8017\u5e94\u529b\uff0c\u7528\u6765\u8fde\u63a5\u5404\u90e8\u4ef6",
                "\u00a77\u603b\u5e94\u529b\u4e0d\u8db3\u65f6\uff0c\u540c\u7f51\u7edc\u7684\u673a\u5668\u5168\u90e8\u65e0\u6cd5\u52a0\u5de5"));
        inv.setItem(40, makeInfo(Material.PAPER, "\u00a7e\u00a7l\u673a\u68b0\u52a0\u5de5\u914d\u65b9\u4e00\u89c8",
                "\u00a77\u67e5\u770b\u538b\u529b\u673a\u3001\u6405\u62cc\u5668\u3001\u673a\u68b0\u952f\u3001\u7c89\u788e\u8f6e\u7684\u5168\u90e8\u914d\u65b9",
                "\u00a7e\u70b9\u51fb\u6253\u5f00\u914d\u65b9\u624b\u518c"));
        inv.setItem(42, makeInfo(Material.COMPASS, "\u00a7b\u00a7l\u9644\u8fd1\u7f51\u7edc\u8bca\u65ad",
                "\u00a77\u626b\u63cf\u5468\u56f4 16 \u683c\u5185\u6700\u8fd1\u7684\u673a\u68b0\u7f51\u7edc",
                "\u00a77\u663e\u793a\u5e94\u529b\u4f9b\u9700\u3001\u53d1\u7535\u673a\u4e0e\u673a\u5668\u6570\u91cf",
                "\u00a7e\u70b9\u51fb\u8bca\u65ad"));
        inv.setItem(49, makeInfo(Material.BARRIER, "\u00a7c\u5173\u95ed", "\u00a77\u5173\u95ed\u673a\u68b0\u52a8\u529b\u83dc\u5355"));
        PyMCMenu.open(p, inv);
    }

    private void openRecipes(Player p, int page) {
        int pages = Math.max(1, (recipeEntries.size() + RECIPE_SLOTS.length - 1) / RECIPE_SLOTS.length);
        if (page < 0) page = 0;
        if (page >= pages) page = pages - 1;
        Inventory inv = Bukkit.createInventory(new CreateHolder("recipes", page), 54, TITLE_RECIPES);
        for (int i = 0; i < 54; i++) {
            boolean edge = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
            inv.setItem(i, pane(edge ? Material.YELLOW_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        inv.setItem(4, makeInfo(Material.PAPER, "\u00a7e\u00a7l\u673a\u68b0\u52a0\u5de5\u914d\u65b9 \u00a77(" + (page + 1) + "/" + pages + ")",
                "\u00a77\u5171 " + recipeEntries.size() + " \u6761\u914d\u65b9\uff0c\u624b\u6301\u5bf9\u5e94\u6750\u6599\u53f3\u952e\u673a\u5668\u5373\u53ef\u52a0\u5de5"));
        int start = page * RECIPE_SLOTS.length;
        for (int i = 0; i < RECIPE_SLOTS.length && start + i < recipeEntries.size(); i++) {
            RecipeEntry re = recipeEntries.get(start + i);
            MachineType mt = types.get(re.machineId);
            String mname = mt == null ? re.machineId : mt.name;
            inv.setItem(RECIPE_SLOTS[i], makeInfo(re.icon, "\u00a7b" + re.line,
                    "\u00a77使用机器\uff1a\u00a7f" + mname,
                    "\u00a77\u624b\u6301\u5bf9\u5e94\u6750\u6599\u53f3\u952e\u673a\u5668\u5373\u53ef\u52a0\u5de5"));
        }
        if (pages > 1) {
            if (page > 0) inv.setItem(48, makeInfo(Material.ARROW, "\u00a7a\u4e0a\u4e00\u9875", "\u00a77\u7b2c " + page + " \u9875"));
            if (page < pages - 1) inv.setItem(50, makeInfo(Material.ARROW, "\u00a7a\u4e0b\u4e00\u9875", "\u00a77\u7b2c " + (page + 2) + " \u9875"));
        }
        inv.setItem(49, makeInfo(Material.BOOK, "\u00a7e\u8fd4\u56de\u673a\u68b0\u52a8\u529b", "\u00a77\u56de\u5230\u673a\u68b0\u52a8\u529b\u4e3b\u83dc\u5355"));
        PyMCMenu.open(p, inv);
    }

    private Machine machineAt(World w, int x, int y, int z) {
        return machines.get(Machine.keyOf(w.getName(), x, y, z));
    }

    private boolean hasWaterNear(Machine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) return false;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    if (w.getBlockAt(m.x + dx, m.y + dy, m.z + dz).getType() == Material.WATER) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean isOpenSky(Machine m) {
        World w = Bukkit.getWorld(m.world);
        if (w == null) return false;
        for (int y = m.y + 1; y <= m.y + 10; y++) {
            Material t = w.getBlockAt(m.x, y, m.z).getType();
            if (t.isAir()) continue;
            String n = t.name();
            if (n.contains("GLASS")) continue;
            return false;
        }
        return true;
    }

    private Network computeNetwork(Machine start) {
        List<Machine> parts = new ArrayList<Machine>();
        Set<String> visited = new HashSet<String>();
        Deque<Machine> queue = new ArrayDeque<Machine>();
        queue.add(start);
        visited.add(start.key);
        while (!queue.isEmpty()) {
            Machine cur = queue.poll();
            parts.add(cur);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        String nk = Machine.keyOf(cur.world, cur.x + dx, cur.y + dy, cur.z + dz);
                        if (visited.contains(nk)) continue;
                        Machine nb = machines.get(nk);
                        if (nb != null) {
                            visited.add(nk);
                            queue.add(nb);
                        }
                    }
                }
            }
        }
        int cap = 0;
        int dem = 0;
        long now = System.currentTimeMillis();
        Map<String, Integer> gens = new LinkedHashMap<String, Integer>();
        for (Machine m : parts) {
            MachineType t = types.get(m.type);
            if (t == null) continue;
            if (t.stress > 0) {
                int add = 0;
                if ("water_wheel".equals(m.type)) {
                    if (hasWaterNear(m)) add = t.stress;
                } else if ("windmill".equals(m.type)) {
                    add = isOpenSky(m) ? t.stress : 8;
                } else if ("crank".equals(m.type)) {
                    Long until = crankUntil.get(m.key);
                    if (until != null && until.longValue() > now) add = t.stress;
                } else {
                    add = t.stress;
                }
                cap += add;
                if (add > 0) {
                    Integer old = gens.get(t.name);
                    gens.put(t.name, Integer.valueOf(old == null ? 1 : old.intValue() + 1));
                }
            } else if (t.stress < 0) {
                dem += -t.stress;
            }
        }
        return new Network(cap, dem, parts, gens);
    }

    private void actionBar(Player p, String text) {
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    private void showNetwork(Player p, Machine m, boolean chat) {
        Network net = computeNetwork(m);
        boolean ok = net.capacity >= net.demand;
        String status = ok ? "\u00a7a\u8fd0\u884c\u6b63\u5e38" : "\u00a7c\u5e94\u529b\u4e0d\u8db3";
        if (chat) {
            p.sendMessage("\u00a78\u00a7m---------- \u00a7b\u2699 \u673a\u68b0\u52a8\u529b\u7f51\u7edc \u00a78\u00a7m----------");
            p.sendMessage("\u00a77\u5e94\u529b\u4f9b\u7ed9\uff1a\u00a7a" + net.capacity + " SU  \u00a78|\u00a77 \u9700\u6c42\uff1a\u00a7c" + net.demand + " SU  \u00a78| " + status);
            StringBuilder gen = new StringBuilder();
            for (Map.Entry<String, Integer> en : net.generatorCounts.entrySet()) {
                if (gen.length() > 0) gen.append("\u00a77, \u00a7f");
                gen.append(en.getKey()).append(" \u00d7").append(en.getValue());
            }
            if (gen.length() == 0) gen.append("\u00a78\u6682\u65e0\u53d1\u7535\u673a");
            p.sendMessage("\u00a77\u53d1\u7535\u673a\uff1a\u00a7f" + gen.toString() + "  \u00a78|\u00a77 \u8fde\u63a5\u90e8\u4ef6\uff1a\u00a7f" + net.parts.size() + " \u4e2a");
            if (!ok) {
                p.sendMessage("\u00a7c\u89e3\u51b3\u65b9\u6cd5\uff1a\u589e\u52a0\u6c34\u8f66/\u98ce\u8f66\uff0c\u6216\u53f3\u952e\u624b\u6447\u66f2\u67c4\u4e34\u65f6\u63d0\u4f9b 8 SU\u3002");
            }
        }
        actionBar(p, "\u00a7b\u2699 \u5e94\u529b " + net.capacity + "/" + net.demand + " SU " + status);
    }

    private void playSound(Player p, Location loc, String sound, float vol, float pitch) {
        try {
            p.playSound(loc, sound, vol, pitch);
        } catch (Throwable ignored) {
        }
    }

    private void particle(World w, String particleName, Location loc, int count) {
        try {
            org.bukkit.Particle pt = null;
            try {
                pt = org.bukkit.Particle.valueOf(particleName);
            } catch (Throwable ignored) {
            }
            if (pt == null) {
                String modern = particleName;
                if ("SMOKE_NORMAL".equals(particleName)) modern = "SMOKE";
                else if ("SMOKE_LARGE".equals(particleName)) modern = "LARGE_SMOKE";
                else if ("CRIT_MAGIC".equals(particleName)) modern = "ENCHANTED_HIT";
                else if ("EXPLOSION_LARGE".equals(particleName)) modern = "EXPLOSION_EMITTER";
                else if ("EXPLOSION_HUGE".equals(particleName)) modern = "EXPLOSION_EMITTER";
                else if ("EXPLOSION_NORMAL".equals(particleName)) modern = "POOF";
                pt = org.bukkit.Particle.valueOf(modern);
            }
            w.spawnParticle(pt, loc, count, 0.35D, 0.35D, 0.35D, 0.02D);
        } catch (Throwable ignored) {
        }
    }

    private Result recipeFor(String machineId, Material input) {
        if ("press".equals(machineId)) {
            return pressRecipes.get(input);
        }
        if ("mixer".equals(machineId)) {
            return mixerRecipes.get(input);
        }
        if ("crusher".equals(machineId)) {
            return crusherRecipes.get(input);
        }
        if ("saw".equals(machineId)) {
            String n = input.name();
            if (input == Material.BONE) {
                return new Result(Material.BONE_MEAL, 4);
            }
            if (n.endsWith("_PLANKS")) {
                return new Result(Material.STICK, 4);
            }
            if (n.endsWith("_LOG") || n.endsWith("_WOOD") || n.startsWith("STRIPPED_") || n.endsWith("_STEM") || n.endsWith("_HYPHAE") || n.equals("BAMBOO_BLOCK")) {
                String base = n;
                if (base.startsWith("STRIPPED_")) base = base.substring(9);
                if (base.endsWith("_LOG")) {
                    base = base.substring(0, base.length() - 4);
                } else if (base.endsWith("_WOOD")) {
                    base = base.substring(0, base.length() - 5);
                } else if (base.endsWith("_STEM")) {
                    base = base.substring(0, base.length() - 5);
                } else if (base.endsWith("_HYPHAE")) {
                    base = base.substring(0, base.length() - 7);
                } else if (base.equals("BAMBOO_BLOCK")) {
                    base = "BAMBOO";
                }
                Material planks = Material.matchMaterial(base + "_PLANKS");
                if (planks != null) {
                    return new Result(planks, 6);
                }
            }
        }
        return null;
    }

    private String recipeHint(String machineId) {
        if ("press".equals(machineId)) return "\u624b\u6301\u5706\u77f3\u3001\u6c99\u5b50\u3001\u7c98\u571f\u7403\u3001\u9aa8\u5934\u3001\u8367\u77f3\u7c89\u7b49\u6750\u6599\u53f3\u952e\u3002";
        if ("mixer".equals(machineId)) return "\u624b\u6301\u7518\u8517\u3001\u5c0f\u9ea6\u3001\u53ef\u53ef\u8c46\u6216\u9a6c\u94c3\u85af\u53f3\u952e\u3002";
        if ("saw".equals(machineId)) return "\u624b\u6301\u539f\u6728\u3001\u6728\u5934\u3001\u6728\u677f\u6216\u9aa8\u5934\u53f3\u952e\u3002";
        if ("crusher".equals(machineId)) return "\u624b\u6301\u77ff\u77f3\u3001\u5706\u77f3\u3001\u6c99\u783e\u6216\u8367\u77f3\u68d2\u53f3\u952e\u3002";
        return "";
    }

    private void handleInteract(Player p, Machine m, Block block) {
        MachineType t = types.get(m.type);
        if (t == null) return;
        long now = System.currentTimeMillis();
        Long last = clickCooldown.get(p.getUniqueId());
        if (last != null && now - last.longValue() < 180L) return;
        clickCooldown.put(p.getUniqueId(), Long.valueOf(now));
        if ("crank".equals(m.type)) {
            crankUntil.put(m.key, Long.valueOf(now + 8000L));
            playSound(p, block.getLocation(), "block.lever.click", 1.0F, 1.4F);
            particle(block.getWorld(), "CRIT", block.getLocation().add(0.5D, 0.8D, 0.5D), 10);
            actionBar(p, "\u00a7b\u624b\u6447\u66f2\u67c4\u8fd0\u8f6c\u4e2d \u00a7a+8 SU \u00a77(8 \u79d2)");
            showNetwork(p, m, false);
            return;
        }
        if (t.stress >= 0) {
            if ("water_wheel".equals(m.type) && !hasWaterNear(m)) {
                p.sendMessage(PREFIX + "\u00a7c\u6c34\u8f66\u65c1\u8fb9\u6ca1\u6709\u6c34\uff08\u9700\u8981\u5468\u56f4 5 \u683c\u5185\u6709\u6c34\uff09\uff0c\u5f53\u524d\u53d1\u7535 0 SU\u3002");
                showNetwork(p, m, true);
                return;
            }
            if ("windmill".equals(m.type) && !isOpenSky(m)) {
                p.sendMessage(PREFIX + "\u00a7e\u98ce\u8f66\u4e0a\u65b9\u6709\u906e\u6321\uff0c\u53ea\u80fd\u4ea7\u51fa 8 SU\uff1b\u653e\u5230\u9732\u5929\u9ad8\u5904\u53ef\u83b7 32 SU\u3002");
            }
            showNetwork(p, m, true);
            playSound(p, block.getLocation(), "block.iron_trapdoor.toggle", 0.6F, 1.6F);
            return;
        }
        Network net = computeNetwork(m);
        if (net.capacity < net.demand) {
            actionBar(p, "\u00a7c\u26a0 \u5e94\u529b\u4e0d\u8db3\uff01\u9700\u6c42 " + net.demand + " SU\uff0c\u5f53\u524d " + net.capacity + " SU");
            p.sendMessage(PREFIX + "\u00a7c\u5e94\u529b\u4e0d\u8db3\uff1a\u672c\u7f51\u7edc\u9700\u8981 " + net.demand + " SU\uff0c\u5f53\u524d\u53ea\u6709 " + net.capacity + " SU\u3002\u589e\u52a0\u6c34\u8f66 / \u98ce\u8f66\uff0c\u6216\u53f3\u952e\u624b\u6447\u66f2\u67c4\u3002");
            playSound(p, block.getLocation(), "block.anvil.land", 0.5F, 0.6F);
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            showNetwork(p, m, true);
            p.sendMessage(PREFIX + "\u00a7e\u7528\u6cd5\uff1a" + recipeHint(m.type));
            return;
        }
        if (isMachineItem(hand)) {
            p.sendMessage(PREFIX + "\u00a7c\u8fd9\u4e2a\u673a\u68b0\u90e8\u4ef6\u4e0d\u80fd\u653e\u8fdb\u52a0\u5de5\u673a\u5668\u3002");
            return;
        }
        Material input = hand.getType();
        Result r = recipeFor(m.type, input);
        if (r == null) {
            p.sendMessage(PREFIX + "\u00a7c" + t.name + " \u65e0\u6cd5\u52a0\u5de5 " + pretty(input) + "\u3002" + recipeHint(m.type));
            return;
        }
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            int left = hand.getAmount() - 1;
            if (left <= 0) {
                p.getInventory().setItemInMainHand(null);
            } else {
                hand.setAmount(left);
                p.getInventory().setItemInMainHand(hand);
            }
        }
        giveOrDrop(p, new ItemStack(r.out, r.amount));
        if (r.bonus != null && ThreadLocalRandom.current().nextDouble() < r.chance) {
            giveOrDrop(p, new ItemStack(r.bonus, r.bonusAmount));
        }
        String sound;
        String particleName;
        if ("press".equals(m.type)) {
            sound = "block.anvil.land";
            particleName = "CRIT";
        } else if ("mixer".equals(m.type)) {
            sound = "block.brewing_stand.brew";
            particleName = "SPELL_MOB";
        } else if ("saw".equals(m.type)) {
            sound = "block.stonecutter.use";
            particleName = "VILLAGER_HAPPY";
        } else {
            sound = "block.grindstone.use";
            particleName = "FLAME";
        }
        Location fx = block.getLocation().add(0.5D, 1.0D, 0.5D);
        playSound(p, fx, sound, 0.9F, 1.1F);
        particle(block.getWorld(), particleName, fx, 12);
        actionBar(p, "\u00a7a\u2714 " + t.name + "\u00a77\uff1a" + pretty(input) + " \u00a78\u2192 \u00a7a" + pretty(r.out) + (r.amount > 1 ? " \u00d7" + r.amount : ""));
    }

    private void scanNearest(Player p) {
        Location loc = p.getLocation();
        World w = p.getWorld();
        Machine best = null;
        double bestD = Double.MAX_VALUE;
        for (Machine m : machines.values()) {
            if (!m.world.equals(w.getName())) continue;
            double dx = m.x + 0.5D - loc.getX();
            double dy = m.y + 0.5D - loc.getY();
            double dz = m.z + 0.5D - loc.getZ();
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= 16.0D * 16.0D && d < bestD) {
                bestD = d;
                best = m;
            }
        }
        if (best == null) {
            p.sendMessage(PREFIX + "\u00a7e\u5468\u56f4 16 \u683c\u5185\u6ca1\u6709\u673a\u68b0\u90e8\u4ef6\u3002");
            return;
        }
        showNetwork(p, best, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        String type = machineTypeOf(e.getItemInHand());
        if (type == null) return;
        Block b = e.getBlockPlaced();
        World w = b.getWorld();
        String key = Machine.keyOf(w.getName(), b.getX(), b.getY(), b.getZ());
        Machine old = machines.remove(key);
        if (old != null) crankUntil.remove(key);
        Machine m = new Machine(w.getName(), b.getX(), b.getY(), b.getZ(), type, e.getPlayer().getUniqueId().toString());
        machines.put(key, m);
        saveData();
        MachineType mt = types.get(type);
        actionBar(e.getPlayer(), "\u00a7b\u2699 \u5df2\u653e\u7f6e " + mt.name + " \u00a77\uff08\u76f8\u90bb\u673a\u68b0\u81ea\u52a8\u8fde\u7f51\uff0c\u53f3\u952e\u67e5\u770b\uff09");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        String key = Machine.keyOf(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        Machine m = machines.get(key);
        if (m == null) return;
        machines.remove(key);
        crankUntil.remove(key);
        saveData();
        e.setDropItems(false);
        if (e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) {
            b.getWorld().dropItemNaturally(b.getLocation().add(0.5D, 0.3D, 0.5D), makeMachineItem(m.type));
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getHand() == EquipmentSlot.OFF_HAND) return;
        Block b = e.getClickedBlock();
        Machine m = machineAt(b.getWorld(), b.getX(), b.getY(), b.getZ());
        if (m == null) return;
        e.setCancelled(true);
        handleInteract(e.getPlayer(), m, b);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        clickCooldown.remove(id);
        kitCooldown.remove(id);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof CreateHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= top.getSize()) return;
        CreateHolder holder = (CreateHolder) PyMCMenu.get(e);
        if ("recipes".equals(holder.view)) {
            if (raw == 49) {
                openMain(p);
            } else if (raw == 48) {
                openRecipes(p, holder.page - 1);
            } else if (raw == 50) {
                openRecipes(p, holder.page + 1);
            }
            return;
        }
        if (raw == 49) {
            p.closeInventory();
            return;
        }
        if (raw == 40) {
            openRecipes(p, 0);
            playSound(p, p.getLocation(), "ui.button.click", 0.6F, 1.4F);
            return;
        }
        if (raw == 42) {
            scanNearest(p);
            playSound(p, p.getLocation(), "ui.button.click", 0.6F, 1.4F);
            return;
        }
        if (raw == 38) {
            p.closeInventory();
            p.performCommand("create help");
            return;
        }
        if (raw == 16) {
            long now = System.currentTimeMillis();
            Long last = kitCooldown.get(p.getUniqueId());
            if (last != null && now - last.longValue() < 3000L) {
                p.sendMessage(PREFIX + "\u00a7e\u7a0d\u7b49\u7247\u523b\u518d\u9886\u53d6\u65b0\u624b\u5957\u88c5\u3002");
                return;
            }
            kitCooldown.put(p.getUniqueId(), Long.valueOf(now));
            for (String id : typeOrder) {
                giveOrDrop(p, makeMachineItem(id));
            }
            p.sendMessage(PREFIX + "\u00a7a\u5df2\u9886\u53d6\u5168\u90e8 10 \u79cd\u673a\u68b0\u90e8\u4ef6\uff0c\u5feb\u53bb\u6c34\u8fb9\u5efa\u7acb\u4f60\u7684\u673a\u68b0\u8f66\u95f4\u5427\uff01");
            playSound(p, p.getLocation(), "entity.player.levelup", 0.7F, 1.4F);
            return;
        }
        ItemStack clicked = top.getItem(raw);
        String type = machineTypeOf(clicked);
        if (type != null) {
            giveOrDrop(p, makeMachineItem(type));
            playSound(p, p.getLocation(), "ui.button.click", 0.6F, 1.5F);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("PythonMC \u673a\u68b0\u52a8\u529b\uff1a\u8bf7\u5728\u6e38\u620f\u5185\u4f7f\u7528 /create\u3002");
            return true;
        }
        Player p = (Player) sender;
        if (args.length > 0) {
            String sub = args[0].toLowerCase();
            if (sub.equals("scan") || sub.equals("diag")) {
                scanNearest(p);
                return true;
            }
            if (sub.equals("help")) {
                p.sendMessage("\u00a78\u00a7m---------- \u00a7b\u2699 \u673a\u68b0\u52a8\u529b\u8bf4\u660e \u00a78\u00a7m----------");
                p.sendMessage("\u00a77\u6c34\u8f66\uff1a\u5468\u56f4 5 \u683c\u6709\u6c34 \u2192 \u00a7a+24 SU\u00a77\uff1b\u98ce\u8f66\uff1a\u9732\u5929 \u2192 \u00a7a+32 SU\u00a77\uff0c\u5ba4\u5185 \u2192 \u00a7a+8 SU");
                p.sendMessage("\u00a77\u624b\u6447\u66f2\u67c4\uff1a\u53f3\u952e\u6447\u52a8 \u2192 \u00a7a+8 SU\u00a77\uff08\u6301\u7eed 8 \u79d2\uff09");
                p.sendMessage("\u00a77\u538b\u529b\u673a -8 SU\uff5c\u6405\u62cc\u5668 -8 SU\uff5c\u673a\u68b0\u952f -8 SU\uff5c\u7c89\u788e\u8f6e -12 SU");
                p.sendMessage("\u00a77\u4f20\u52a8\u6746\u3001\u9f7f\u8f6e\u3001\u673a\u58f3\u7528\u6765\u8fde\u63a5\u7f51\u7edc\uff0c\u76f8\u90bb\u542b\u659c\u89d2\u5373\u53ef\u8fde\u901a\u3002");
                p.sendMessage("\u00a77\u53f3\u952e\u673a\u5668\u67e5\u770b\u5e94\u529b\uff1b\u5e94\u529b\u8db3\u591f\u65f6\u624b\u6301\u6750\u6599\u53f3\u952e\u5373\u53ef\u52a0\u5de5\u3002");
                return true;
            }
            if (sub.equals("kit")) {
                for (String id : typeOrder) giveOrDrop(p, makeMachineItem(id));
                p.sendMessage(PREFIX + "\u00a7a\u5df2\u9886\u53d6\u673a\u68b0\u52a8\u529b\u65b0\u624b\u5957\u88c5\u3002");
                return true;
            }
        }
        openMain(p);
        return true;
    }
}
