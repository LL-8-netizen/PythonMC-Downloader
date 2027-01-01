package cn.pymc.town;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

public class PythonMCTown extends JavaPlugin implements Listener, CommandExecutor {
    private static final String TITLE_MAIN = ChatColor.DARK_AQUA + "\u2726 " + ChatColor.AQUA + "" + ChatColor.BOLD + "PythonMC \u57ce\u9547" + ChatColor.DARK_AQUA + " \u2726";
    private static final String TITLE_HOUSES = ChatColor.DARK_GREEN + "\u2726 " + ChatColor.GREEN + "" + ChatColor.BOLD + "\u623f\u5c4b\u5e02\u573a" + ChatColor.DARK_GREEN + " \u2726";
    private static final String TITLE_CONFIRM = ChatColor.GOLD + "\u2726 " + ChatColor.YELLOW + "" + ChatColor.BOLD + "\u786e\u8ba4\u8d2d\u4e70" + ChatColor.GOLD + " \u2726";
    private static final int[] HOUSE_SLOTS = new int[] {10, 11, 12, 13, 14, 15, 16, 19};
    private static final int[] HOUSE_DX = new int[] {-18, 0, 18, -18, 18, -18, 0, 18};
    private static final int[] HOUSE_DZ = new int[] {-18, -18, -18, 0, 0, 18, 18, 18};
    private static final int[] HOUSE_PRICES = new int[] {500, 600, 700, 650, 750, 800, 900, 1000};
    private static final String[] HOUSE_WOOD = new String[] {"OAK_PLANKS", "SPRUCE_PLANKS", "BIRCH_PLANKS", "JUNGLE_PLANKS", "ACACIA_PLANKS", "DARK_OAK_PLANKS", "CRIMSON_PLANKS", "WARPED_PLANKS"};
    private static final String[] HOUSE_NAMES = new String[] {"\u67ab\u53f6\u5c0f\u5c4b", "\u9633\u5149\u5c0f\u5c4b", "\u6a31\u82b1\u5c0f\u5c4b", "\u96ea\u539f\u5c0f\u5c4b", "\u6d77\u6ee8\u5c0f\u5c4b", "\u68ee\u6797\u5c0f\u5c4b", "\u4e0b\u754c\u5c0f\u5c4b", "\u672b\u5730\u5c0f\u5c4b"};

    private final Map<UUID, Long> denyCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Integer> pendingHouse = new HashMap<UUID, Integer>();

    private File dataFile;
    private YamlConfiguration data;
    private boolean built = false;
    private String worldName = "world";
    private int centerX, baseY, centerZ;
    private int arenaX, arenaZ, arenaRadius = 20;
    private int stairStartX, stairZ;

    @Override
    public void onEnable() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        dataFile = new File(getDataFolder(), "town.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("town") != null) {
            getCommand("town").setExecutor(this);
        }
        World world = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        if (world == null) {
            getLogger().warning("\u672a\u627e\u5230\u4e3b\u4e16\u754c\uff0c\u57ce\u9547\u6682\u65f6\u65e0\u6cd5\u521d\u59cb\u5316\u3002");
            return;
        }
        boolean needBuild = true;
        if (data.getBoolean("built", false) && world.getName().equals(data.getString("world-name", ""))) {
            String uid = data.getString("world-uid", "");
            if (uid == null || uid.isEmpty() || uid.equals(world.getUID().toString())) {
                needBuild = false;
            }
        }
        if (needBuild) {
            buildTown(world);
        } else {
            loadTown(world);
            applyWorldSpawn(world);
        }
        built = true;
        getLogger().info("\u57ce\u9547\u5df2\u5c31\u7eea\uff1a\u4e2d\u5fc3 " + centerX + "," + baseY + "," + centerZ + " | PVP\u573a\u5730 " + arenaX + "," + arenaZ);
    }

    private void applyWorldSpawn(World world) {
        try {
            world.setSpawnLocation(centerX, baseY, centerZ);
        } catch (Throwable ignored) {
        }
    }

    private void loadTown(World world) {
        worldName = world.getName();
        centerX = data.getInt("center.x");
        baseY = data.getInt("center.y");
        centerZ = data.getInt("center.z");
        arenaX = data.getInt("arena.x");
        arenaZ = data.getInt("arena.z");
        arenaRadius = data.getInt("arena.radius", 20);
        stairStartX = data.getInt("stair.x", centerX + 13);
        stairZ = data.getInt("stair.z", centerZ + 8);
        if (!data.isConfigurationSection("houses")) {
            data.set("world-name", worldName);
            data.set("world-uid", world.getUID().toString());
            for (int i = 0; i < HOUSE_DX.length; i++) {
                int hx = centerX + HOUSE_DX[i];
                int hz = centerZ + HOUSE_DZ[i];
                data.set("houses." + i + ".name", HOUSE_NAMES[i]);
                data.set("houses." + i + ".x1", hx - 4);
                data.set("houses." + i + ".x2", hx + 4);
                data.set("houses." + i + ".y1", baseY);
                data.set("houses." + i + ".y2", baseY + 7);
                data.set("houses." + i + ".z1", hz - 4);
                data.set("houses." + i + ".z2", hz + 4);
                data.set("houses." + i + ".cx", hx);
                data.set("houses." + i + ".cz", hz);
                data.set("houses." + i + ".price", HOUSE_PRICES[i]);
                data.set("houses." + i + ".owner", "");
                data.set("houses." + i + ".owner-name", "");
            }
            saveData();
        }
    }

    private void saveData() {
        try {
            data.save(dataFile);
        } catch (Throwable t) {
            getLogger().warning("\u4fdd\u5b58\u57ce\u9547\u6570\u636e\u5931\u8d25\uff1a" + t);
        }
    }

    private void buildTown(World world) {
        worldName = world.getName();
        centerX = world.getSpawnLocation().getBlockX();
        centerZ = world.getSpawnLocation().getBlockZ();
        int h = world.getHighestBlockYAt(centerX, centerZ);
        int maxAllowed = world.getMaxHeight() - 60;
        baseY = Math.max(64, Math.min(maxAllowed, h + 1));
        stairZ = centerZ + 8;
        stairStartX = centerX + 13;
        arenaX = centerX + 81;
        arenaZ = centerZ + 8;
        arenaRadius = 20;
        getLogger().info("\u6b63\u5728\u751f\u6210\u57ce\u9547\u4e0ePVP\u7ade\u6280\u573a...");
        int half = 26;
        for (int x = centerX - half; x <= centerX + half; x++) {
            for (int z = centerZ - half; z <= centerZ + half; z++) {
                for (int y = baseY; y <= baseY + 8; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.getType().isAir()) {
                        b.setType(Material.AIR, false);
                    }
                }
                Material floor = ((Math.abs(x - centerX) + Math.abs(z - centerZ)) % 7 == 0) ? Material.STONE_BRICKS : Material.GRASS_BLOCK;
                if (x == centerX || z == centerZ) {
                    floor = Material.SMOOTH_STONE;
                }
                world.getBlockAt(x, baseY - 1, z).setType(floor, false);
                world.getBlockAt(x, baseY - 2, z).setType(Material.STONE, false);
            }
        }
        for (int x = centerX - half; x <= centerX + half; x++) {
            world.getBlockAt(x, baseY, centerZ - half).setType(Material.STONE_BRICKS, false);
            world.getBlockAt(x, baseY + 1, centerZ - half).setType(Material.STONE_BRICK_SLAB, false);
            world.getBlockAt(x, baseY, centerZ + half).setType(Material.STONE_BRICKS, false);
            world.getBlockAt(x, baseY + 1, centerZ + half).setType(Material.STONE_BRICK_SLAB, false);
        }
        for (int z = centerZ - half; z <= centerZ + half; z++) {
            world.getBlockAt(centerX - half, baseY, z).setType(Material.STONE_BRICKS, false);
            world.getBlockAt(centerX - half, baseY + 1, z).setType(Material.STONE_BRICK_SLAB, false);
            world.getBlockAt(centerX + half, baseY, z).setType(Material.STONE_BRICKS, false);
            world.getBlockAt(centerX + half, baseY + 1, z).setType(Material.STONE_BRICK_SLAB, false);
        }
        for (int x = centerX - 16; x <= centerX + 14; x++) {
            if (Math.abs(x - centerX) <= 3) {
                continue;
            }
            for (int z = stairZ - 2; z <= stairZ + 2; z++) {
                world.getBlockAt(x, baseY - 1, z).setType(Material.SMOOTH_QUARTZ, false);
            }
        }
        for (int x = centerX - 4; x <= centerX + 4; x++) {
            for (int z = centerZ - 4; z <= centerZ + 4; z++) {
                if (x == centerX && z == centerZ) {
                    continue;
                }
                world.getBlockAt(x, baseY - 1, z).setType(Material.POLISHED_ANDESITE, false);
            }
        }
        for (int i = 0; i < HOUSE_DX.length; i++) {
            int hx = centerX + HOUSE_DX[i];
            int hz = centerZ + HOUSE_DZ[i];
            buildHouse(world, hx, hz, i);
        }
        buildStaircase(world);
        buildArena(world);
        for (int x = centerX - 2; x <= centerX + 2; x++) {
            for (int z = centerZ - 2; z <= centerZ + 2; z++) {
                world.getBlockAt(x, baseY, z).setType(Material.AIR, false);
                world.getBlockAt(x, baseY + 1, z).setType(Material.AIR, false);
                world.getBlockAt(x, baseY + 2, z).setType(Material.AIR, false);
            }
        }
        world.getBlockAt(centerX, baseY, centerZ).setType(Material.AIR, false);
        world.getBlockAt(centerX, baseY + 1, centerZ).setType(Material.AIR, false);
        data.set("built", true);
        data.set("world-name", worldName);
        data.set("world-uid", world.getUID().toString());
        data.set("center.x", centerX);
        data.set("center.y", baseY);
        data.set("center.z", centerZ);
        data.set("arena.x", arenaX);
        data.set("arena.z", arenaZ);
        data.set("arena.radius", arenaRadius);
        data.set("arena.floor-y", baseY + 47);
        data.set("arena.walk-y", baseY + 48);
        data.set("stair.x", stairStartX);
        data.set("stair.z", stairZ);
        data.set("red.x", arenaX - 12);
        data.set("red.y", baseY + 48);
        data.set("red.z", arenaZ);
        data.set("blue.x", arenaX + 12);
        data.set("blue.y", baseY + 48);
        data.set("blue.z", arenaZ);
        applyWorldSpawn(world);
        for (int i = 0; i < HOUSE_DX.length; i++) {
            int hx = centerX + HOUSE_DX[i];
            int hz = centerZ + HOUSE_DZ[i];
            data.set("houses." + i + ".name", HOUSE_NAMES[i]);
            data.set("houses." + i + ".x1", hx - 4);
            data.set("houses." + i + ".x2", hx + 4);
            data.set("houses." + i + ".y1", baseY);
            data.set("houses." + i + ".y2", baseY + 7);
            data.set("houses." + i + ".z1", hz - 4);
            data.set("houses." + i + ".z2", hz + 4);
            data.set("houses." + i + ".cx", hx);
            data.set("houses." + i + ".cz", hz);
            data.set("houses." + i + ".price", HOUSE_PRICES[i]);
            data.set("houses." + i + ".owner", "");
            data.set("houses." + i + ".owner-name", "");
        }
        saveData();
        getLogger().info("\u57ce\u9547\u751f\u6210\u5b8c\u6210\u3002");
    }

    private void buildHouse(World world, int hx, int hz, int idx) {
        Material planks = Material.matchMaterial(HOUSE_WOOD[idx % HOUSE_WOOD.length]);
        if (planks == null) {
            planks = Material.OAK_PLANKS;
        }
        Material roofMat = (idx % 2 == 0) ? Material.BRICKS : Material.DARK_OAK_PLANKS;
        for (int x = hx - 4; x <= hx + 4; x++) {
            for (int z = hz - 4; z <= hz + 4; z++) {
                world.getBlockAt(x, baseY - 1, z).setType(Material.STONE_BRICKS, false);
                world.getBlockAt(x, baseY, z).setType(Material.OAK_PLANKS, false);
                for (int y = baseY + 1; y <= baseY + 5; y++) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
                boolean edgeX = (x == hx - 4 || x == hx + 4);
                boolean edgeZ = (z == hz - 4 || z == hz + 4);
                if (edgeX || edgeZ) {
                    for (int y = baseY + 1; y <= baseY + 4; y++) {
                        Material wall = planks;
                        if (edgeX && edgeZ) {
                            wall = Material.OAK_LOG;
                        } else if (y == baseY + 2 && ((x + z) % 4 == 0) && !(edgeX && edgeZ)) {
                            wall = Material.GLASS;
                        }
                        world.getBlockAt(x, y, z).setType(wall, false);
                    }
                }
                world.getBlockAt(x, baseY + 5, z).setType(roofMat, false);
            }
        }
        for (int x = hx - 5; x <= hx + 5; x++) {
            world.getBlockAt(x, baseY + 5, hz - 5).setType(roofMat, false);
            world.getBlockAt(x, baseY + 5, hz + 5).setType(roofMat, false);
        }
        for (int z = hz - 5; z <= hz + 5; z++) {
            world.getBlockAt(hx - 5, baseY + 5, z).setType(roofMat, false);
            world.getBlockAt(hx + 5, baseY + 5, z).setType(roofMat, false);
        }
        int doorX = hx;
        int doorZ = hz;
        if (HOUSE_DX[idx] > 0) {
            doorX = hx - 4;
        } else if (HOUSE_DX[idx] < 0) {
            doorX = hx + 4;
        } else if (HOUSE_DZ[idx] > 0) {
            doorZ = hz - 4;
        } else {
            doorZ = hz + 4;
        }
        for (int y = baseY + 1; y <= baseY + 2; y++) {
            world.getBlockAt(doorX, y, doorZ).setType(Material.AIR, false);
        }
        world.getBlockAt(hx, baseY + 4, hz).setType(Material.SEA_LANTERN, false);
        world.getBlockAt(hx - 2, baseY, hz - 2).setType(Material.CHEST, false);
        world.getBlockAt(hx + 2, baseY + 1, hz + 2).setType(Material.CRAFTING_TABLE, false);
    }

    private void buildStaircase(World world) {
        BlockData stairData = Material.QUARTZ_STAIRS.createBlockData();
        if (stairData instanceof Stairs) {
            ((Stairs) stairData).setFacing(BlockFace.EAST);
        }
        for (int i = 0; i < 48; i++) {
            int x = stairStartX + i;
            int y = baseY + i;
            for (int z = stairZ - 2; z <= stairZ + 2; z++) {
                boolean rail = (z == stairZ - 2 || z == stairZ + 2);
                if (rail) {
                    world.getBlockAt(x, y, z).setType(Material.SMOOTH_QUARTZ, false);
                    world.getBlockAt(x, y + 1, z).setType(Material.QUARTZ_SLAB, false);
                    continue;
                }
                for (int fy = baseY - 1; fy < y; fy++) {
                    world.getBlockAt(x, fy, z).setType(Material.STONE_BRICKS, false);
                }
                Block step = world.getBlockAt(x, y, z);
                step.setBlockData(stairData, false);
                world.getBlockAt(x, y + 1, z).setType(Material.AIR, false);
                world.getBlockAt(x, y + 2, z).setType(Material.AIR, false);
            }
        }
        for (int z = stairZ - 2; z <= stairZ + 2; z++) {
            world.getBlockAt(stairStartX, baseY + 9, z).setType(Material.AIR, false);
        }
    }

    private void buildArena(World world) {
        int floorY = baseY + 47;
        for (int dx = -arenaRadius; dx <= arenaRadius; dx++) {
            for (int dz = -arenaRadius; dz <= arenaRadius; dz++) {
                int x = arenaX + dx;
                int z = arenaZ + dz;
                double dist = Math.sqrt((double) dx * dx + (double) dz * dz);
                if (dist > arenaRadius + 0.5) {
                    continue;
                }
                Material floor = Material.SMOOTH_QUARTZ;
                int band = ((Math.abs(dx) + Math.abs(dz)) % 8);
                if (band == 0) {
                    floor = Material.LIGHT_BLUE_CONCRETE;
                } else if (band == 2) {
                    floor = Material.CYAN_CONCRETE;
                } else if (band == 4) {
                    floor = Material.SEA_LANTERN;
                }
                if (dx <= -arenaRadius + 3) {
                    floor = Material.RED_CONCRETE;
                } else if (dx >= arenaRadius - 3) {
                    floor = Material.BLUE_CONCRETE;
                }
                world.getBlockAt(x, floorY, z).setType(floor, false);
                world.getBlockAt(x, floorY - 1, z).setType(Material.DARK_PRISMARINE, false);
                for (int y = floorY + 1; y <= floorY + 4; y++) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
                boolean edge = dist >= arenaRadius - 0.9 && dist <= arenaRadius + 0.5;
                boolean entry = (dx <= -arenaRadius + 1 && Math.abs(dz) <= 2);
                if (edge && !entry) {
                    Material wall = Material.CYAN_STAINED_GLASS_PANE;
                    if (dx < -arenaRadius / 2) {
                        wall = Material.RED_STAINED_GLASS_PANE;
                    } else if (dx > arenaRadius / 2) {
                        wall = Material.BLUE_STAINED_GLASS_PANE;
                    }
                    for (int y = floorY + 1; y <= floorY + 3; y++) {
                        world.getBlockAt(x, y, z).setType(wall, false);
                    }
                }
            }
        }
        for (int dx = -10; dx <= 10; dx += 20) {
            for (int dz = -10; dz <= 10; dz += 20) {
                for (int y = floorY + 1; y <= floorY + 3; y++) {
                    world.getBlockAt(arenaX + dx, y, arenaZ + dz).setType(Material.SMOOTH_QUARTZ, false);
                }
                world.getBlockAt(arenaX + dx, floorY + 4, arenaZ + dz).setType(Material.SEA_LANTERN, false);
            }
        }
        for (int dz = -2; dz <= 2; dz++) {
            world.getBlockAt(arenaX, floorY + 1, arenaZ + dz).setType(Material.AIR, false);
            world.getBlockAt(arenaX, floorY + 2, arenaZ + dz).setType(Material.AIR, false);
        }
        for (int gx = -16; gx <= -8; gx += 2) {
            for (int gz = -2; gz <= 2; gz += 2) {
                world.getBlockAt(arenaX + gx, floorY + 1, arenaZ + gz).setType(Material.AIR, false);
            }
        }
        for (int gx = 8; gx <= 16; gx += 2) {
            for (int gz = -2; gz <= 2; gz += 2) {
                world.getBlockAt(arenaX + gx, floorY + 1, arenaZ + gz).setType(Material.AIR, false);
            }
        }
        world.getBlockAt(stairStartX + 47, baseY + 47, stairZ).setBlockData(Material.QUARTZ_STAIRS.createBlockData(), false);
    }

    private boolean isInTown(int x, int z) {
        return Math.abs(x - centerX) <= 26 && Math.abs(z - centerZ) <= 26;
    }

    private boolean isInArena(int x, int z) {
        int dx = x - arenaX;
        int dz = z - arenaZ;
        return dx * dx + dz * dz <= (arenaRadius + 1) * (arenaRadius + 1);
    }

    private boolean isOnStair(int x, int z) {
        return x >= stairStartX - 1 && x <= arenaX - arenaRadius + 1 && Math.abs(z - stairZ) <= 3;
    }

    private boolean isProtected(int x, int z) {
        return isInTown(x, z) || isInArena(x, z) || isOnStair(x, z);
    }

    private Integer houseAt(int x, int z) {
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) {
            return null;
        }
        for (String key : sec.getKeys(false)) {
            int x1 = sec.getInt(key + ".x1");
            int x2 = sec.getInt(key + ".x2");
            int z1 = sec.getInt(key + ".z1");
            int z2 = sec.getInt(key + ".z2");
            if (x >= x1 && x <= x2 && z >= z1 && z <= z2) {
                try {
                    return Integer.valueOf(key);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private boolean isOwnerAt(Player p, int x, int z) {
        Integer idx = houseAt(x, z);
        if (idx == null) {
            return false;
        }
        String owner = data.getString("houses." + idx + ".owner", "");
        return owner != null && owner.equals(p.getUniqueId().toString());
    }

    private void deny(Player p, String msg) {
        long now = System.currentTimeMillis();
        Long last = denyCooldown.get(p.getUniqueId());
        if (last != null && now - last.longValue() < 2500L) {
            return;
        }
        denyCooldown.put(p.getUniqueId(), Long.valueOf(now));
        p.sendMessage(ChatColor.RED + "\u26a0 " + msg);
    }

    private boolean canEdit(Player p, Block block) {
        if (p == null || block == null) {
            return true;
        }
        if (!isProtected(block.getX(), block.getZ())) {
            return true;
        }
        if (isOwnerAt(p, block.getX(), block.getZ())) {
            return true;
        }
        deny(p, "\u57ce\u9547\u4fdd\u62a4\u533a\u5185\u53ea\u6709\u5728\u81ea\u5df1\u8d2d\u4e70\u7684\u623f\u5c4b\u91cc\u624d\u80fd\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757\u3002");
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!built) {
            return;
        }
        if (!canEdit(e.getPlayer(), e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!built) {
            return;
        }
        if (!canEdit(e.getPlayer(), e.getBlockPlaced())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (!built) {
            return;
        }
        if (!canEdit(e.getPlayer(), e.getBlockClicked())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (!built) {
            return;
        }
        if (!canEdit(e.getPlayer(), e.getBlockClicked())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (built && isProtected(e.getBlock().getX(), e.getBlock().getZ())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (!built) {
            return;
        }
        Location loc = e.getLocation();
        if (isProtected(loc.getBlockX(), loc.getBlockZ())) {
            e.setCancelled(true);
            return;
        }
        e.blockList().removeIf(b -> isProtected(b.getX(), b.getZ()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!built) {
            return;
        }
        if (isProtected(e.getBlock().getX(), e.getBlock().getZ())) {
            e.setCancelled(true);
            return;
        }
        for (Block b : e.getBlocks()) {
            if (isProtected(b.getX(), b.getZ()) || isProtected(b.getRelative(e.getDirection()).getX(), b.getRelative(e.getDirection()).getZ())) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!built) {
            return;
        }
        if (isProtected(e.getBlock().getX(), e.getBlock().getZ())) {
            e.setCancelled(true);
            return;
        }
        for (Block b : e.getBlocks()) {
            if (isProtected(b.getX(), b.getZ())) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (built && isProtected(e.getBlock().getX(), e.getBlock().getZ())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (!built || e.getClickedBlock() == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block b = e.getClickedBlock();
        if (b.getType() == Material.CHEST && isInTown(b.getX(), b.getZ()) && !isOwnerAt(e.getPlayer(), b.getX(), b.getZ())) {
            Integer idx = houseAt(b.getX(), b.getZ());
            if (idx != null) {
                String owner = data.getString("houses." + idx + ".owner", "");
                if (owner != null && !owner.isEmpty()) {
                    deny(e.getPlayer(), "\u8fd9\u662f\u522b\u4eba\u7684\u623f\u5c4b\u50a8\u7269\u7bb1\u3002");
                    e.setCancelled(true);
                }
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("PythonMC \u57ce\u9547\uff1a\u8bf7\u5728\u6e38\u620f\u5185\u4f7f\u7528 /town\u3002");
            return true;
        }
        if (!built) {
            sender.sendMessage(ChatColor.RED + "\u57ce\u9547\u5c1a\u672a\u5c31\u7eea\uff0c\u8bf7\u7a0d\u540e\u518d\u8bd5\u3002");
            return true;
        }
        Player p = (Player) sender;
        if (args.length > 0 && args[0].equalsIgnoreCase("spawn")) {
            teleportSpawn(p);
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("arena")) {
            teleportArena(p);
            return true;
        }
        openMain(p);
        return true;
    }

    private void teleportSpawn(Player p) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            p.sendMessage(ChatColor.RED + "\u4e16\u754c\u4e0d\u5728\u7ebf\u3002");
            return;
        }
        p.teleport(new Location(w, centerX + 0.5D, baseY, centerZ + 0.5D));
        p.sendMessage(ChatColor.GREEN + "\u5df2\u56de\u5230\u57ce\u9547\u4e2d\u5fc3\u3002");
    }

    private void teleportArena(Player p) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            p.sendMessage(ChatColor.RED + "\u4e16\u754c\u4e0d\u5728\u7ebf\u3002");
            return;
        }
        p.teleport(new Location(w, arenaX + 0.5D, baseY + 48, arenaZ + 0.5D));
        p.sendMessage(ChatColor.AQUA + "\u5df2\u4f20\u9001\u5230 PVP \u7ade\u6280\u573a\u3002");
    }

    private static void decorate(Inventory inv, Material border) {
        ItemStack pane = named(new ItemStack(border), " ", null);
        for (int i = 0; i < inv.getSize(); i++) {
            if (i < 9 || i >= inv.getSize() - 9 || i % 9 == 0 || i % 9 == 8) {
                inv.setItem(i, pane);
            }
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

    private static class TownHolder implements InventoryHolder {
        final String type;
        final int house;
        TownHolder(String type, int house) {
            this.type = type;
            this.house = house;
        }
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private void openMain(Player p) {
        Inventory inv = Bukkit.createInventory(new TownHolder("main", -1), 54, TITLE_MAIN);
        decorate(inv, Material.CYAN_STAINED_GLASS_PANE);
        int owned = countOwned(p);
        inv.setItem(4, named(new ItemStack(Material.GRASS_BLOCK), ChatColor.GREEN + "" + ChatColor.BOLD + "PythonMC \u57ce\u9547",
                java.util.Arrays.asList(ChatColor.GRAY + "\u51fa\u751f\u70b9\u5373\u57ce\u9547\u4e2d\u5fc3\uff0c\u5b89\u5168\u53c8\u70ed\u95f9\u3002",
                        ChatColor.GRAY + "\u623f\u5c4b\u5df2\u8d2d\u4e70\uff1a" + ChatColor.YELLOW + owned + " / " + HOUSE_DX.length,
                        ChatColor.GRAY + "\u57ce\u9547\u4e2d\u5fc3\uff1a" + ChatColor.AQUA + centerX + ", " + baseY + ", " + centerZ)));
        inv.setItem(20, named(new ItemStack(Material.BRICKS), ChatColor.GOLD + "" + ChatColor.BOLD + "\u623f\u5c4b\u5e02\u573a",
                java.util.Arrays.asList(ChatColor.GRAY + "\u70b9\u51fb\u67e5\u770b\u53ef\u8d2d\u4e70\u7684\u623f\u5c4b", ChatColor.GRAY + "\u4ef7\u683c 500 ~ 1000 \u91d1\u5e01")));
        inv.setItem(22, named(new ItemStack(Material.RED_BED), ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u6211\u7684\u623f\u5c4b",
                java.util.Arrays.asList(ChatColor.GRAY + "\u67e5\u770b\u5e76\u4f20\u9001\u5230\u81ea\u5df1\u7684\u5bb6")));
        inv.setItem(24, named(new ItemStack(Material.COMPASS), ChatColor.AQUA + "" + ChatColor.BOLD + "\u56de\u5230\u57ce\u9547\u4e2d\u5fc3",
                java.util.Arrays.asList(ChatColor.GRAY + "\u4f20\u9001\u5230\u51fa\u751f\u70b9")));
        inv.setItem(30, named(new ItemStack(Material.IRON_SWORD), ChatColor.RED + "" + ChatColor.BOLD + "\u524d\u5f80 PVP \u7ade\u6280\u573a",
                java.util.Arrays.asList(ChatColor.GRAY + "\u4f20\u9001\u5230\u57ce\u9547\u697c\u68af\u9876\u7aef\u7684 PVP \u573a\u5730")));
        inv.setItem(32, named(new ItemStack(Material.PAPER), ChatColor.YELLOW + "" + ChatColor.BOLD + "\u57ce\u9547\u89c4\u5219",
                java.util.Arrays.asList(ChatColor.GRAY + "\u2022 \u57ce\u9547\u4e2d\u9664\u81ea\u5df1\u8d2d\u4e70\u7684\u623f\u5c4b\u5916\uff0c\u7981\u6b62\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757",
                        ChatColor.GRAY + "\u2022 \u623f\u5c4b\u8d2d\u4e70\u540e\u6c38\u4e45\u5c5e\u4e8e\u4f60\uff0c\u53ef\u5728\u5185\u91cc\u9762\u81ea\u7531\u5efa\u9020",
                        ChatColor.GRAY + "\u2022 \u57ce\u9547\u4e0e\u7ade\u6280\u573a\u7981\u6b62\u7206\u70b8\u548c\u706b\u707e")));
        inv.setItem(49, named(new ItemStack(Material.BARRIER), ChatColor.RED + "\u5173\u95ed", null));
        p.openInventory(inv);
    }

    private int countOwned(Player p) {
        int c = 0;
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) {
            return 0;
        }
        for (String k : sec.getKeys(false)) {
            String o = sec.getString(k + ".owner", "");
            if (o != null && o.equals(p.getUniqueId().toString())) {
                c++;
            }
        }
        return c;
    }

    private Integer firstOwned(Player p) {
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) {
            return null;
        }
        for (String k : sec.getKeys(false)) {
            String o = sec.getString(k + ".owner", "");
            if (o != null && o.equals(p.getUniqueId().toString())) {
                try {
                    return Integer.valueOf(k);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private void openHouses(Player p) {
        Inventory inv = Bukkit.createInventory(new TownHolder("houses", -1), 54, TITLE_HOUSES);
        decorate(inv, Material.LIME_STAINED_GLASS_PANE);
        inv.setItem(4, named(new ItemStack(Material.EMERALD), ChatColor.GREEN + "" + ChatColor.BOLD + "\u623f\u5c4b\u5e02\u573a",
                java.util.Arrays.asList(ChatColor.GRAY + "\u9009\u62e9\u4e00\u5957\u5c5e\u4e8e\u81ea\u5df1\u7684\u623f\u5c4b", ChatColor.GRAY + "\u4f59\u989d\uff1a" + ChatColor.GOLD + formatMoney(balance(p)) + " \u91d1\u5e01")));
        for (int i = 0; i < HOUSE_DX.length; i++) {
            int price = data.getInt("houses." + i + ".price", HOUSE_PRICES[i]);
            String owner = data.getString("houses." + i + ".owner", "");
            String ownerName = data.getString("houses." + i + ".owner-name", "");
            boolean isOwn = owner != null && owner.equals(p.getUniqueId().toString());
            List<String> lore = new ArrayList<String>();
            lore.add(ChatColor.GRAY + "\u4ef7\u683c\uff1a" + ChatColor.GOLD + price + " \u91d1\u5e01");
            if (owner == null || owner.isEmpty()) {
                lore.add(ChatColor.GREEN + "\u72b6\u6001\uff1a\u672a\u552e\u51fa");
                lore.add(ChatColor.YELLOW + "\u70b9\u51fb\u8d2d\u4e70");
            } else if (isOwn) {
                lore.add(ChatColor.AQUA + "\u72b6\u6001\uff1a\u4f60\u7684\u623f\u5c4b");
                lore.add(ChatColor.YELLOW + "\u70b9\u51fb\u4f20\u9001\u56de\u5bb6");
            } else {
                lore.add(ChatColor.RED + "\u72b6\u6001\uff1a\u5df2\u88ab " + (ownerName == null || ownerName.isEmpty() ? "\u5176\u4ed6\u73a9\u5bb6" : ownerName) + " \u8d2d\u4e70");
            }
            lore.add(ChatColor.DARK_GRAY + "\u5750\u6807\uff1a" + data.getInt("houses." + i + ".cx") + ", " + data.getInt("houses." + i + ".cz"));
            ItemStack item = new ItemStack(isOwn ? Material.RED_BED : (owner != null && !owner.isEmpty() ? Material.GRAY_BED : Material.OAK_DOOR));
            inv.setItem(HOUSE_SLOTS[i], named(item, ((isOwn ? ChatColor.LIGHT_PURPLE : (owner != null && !owner.isEmpty() ? ChatColor.DARK_GRAY : ChatColor.GOLD)) + "" + ChatColor.BOLD) + data.getString("houses." + i + ".name", HOUSE_NAMES[i]), lore));
        }
        inv.setItem(49, named(new ItemStack(Material.ARROW), ChatColor.YELLOW + "\u8fd4\u56de", null));
        p.openInventory(inv);
    }

    private void openConfirm(Player p, int idx) {
        Inventory inv = Bukkit.createInventory(new TownHolder("confirm", idx), 54, TITLE_CONFIRM);
        decorate(inv, Material.YELLOW_STAINED_GLASS_PANE);
        int price = data.getInt("houses." + idx + ".price", 500);
        inv.setItem(4, named(new ItemStack(Material.GOLD_INGOT), ChatColor.GOLD + "" + ChatColor.BOLD + "\u786e\u8ba4\u8d2d\u4e70 " + data.getString("houses." + idx + ".name", HOUSE_NAMES[idx]),
                java.util.Arrays.asList(ChatColor.GRAY + "\u4ef7\u683c\uff1a" + ChatColor.GOLD + price + " \u91d1\u5e01",
                        ChatColor.GRAY + "\u4f59\u989d\uff1a" + ChatColor.GOLD + formatMoney(balance(p)) + " \u91d1\u5e01")));
        inv.setItem(21, named(new ItemStack(Material.LIME_WOOL), ChatColor.GREEN + "" + ChatColor.BOLD + "\u2714 \u786e\u8ba4\u8d2d\u4e70",
                java.util.Arrays.asList(ChatColor.GRAY + "\u6263\u9664 " + price + " \u91d1\u5e01\u5e76\u83b7\u5f97\u623f\u5c4b")));
        inv.setItem(23, named(new ItemStack(Material.RED_WOOL), ChatColor.RED + "" + ChatColor.BOLD + "\u2718 \u53d6\u6d88",
                java.util.Arrays.asList(ChatColor.GRAY + "\u8fd4\u56de\u623f\u5c4b\u5e02\u573a")));
        inv.setItem(49, named(new ItemStack(Material.ARROW), ChatColor.YELLOW + "\u8fd4\u56de\u623f\u5c4b\u5e02\u573a", null));
        p.openInventory(inv);
    }

    private void openHouseDetail(Player p, int idx) {
        Inventory inv = Bukkit.createInventory(new TownHolder("detail", idx), 27, ChatColor.DARK_PURPLE + "\u2726 " + ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u6211\u7684\u623f\u5c4b" + ChatColor.DARK_PURPLE + " \u2726");
        String owner = data.getString("houses." + idx + ".owner", "");
        String ownerName = data.getString("houses." + idx + ".owner-name", "");
        inv.setItem(4, named(new ItemStack(Material.RED_BED), ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + data.getString("houses." + idx + ".name", HOUSE_NAMES[idx]),
                java.util.Arrays.asList(ChatColor.GRAY + "\u623f\u4e3b\uff1a" + ChatColor.YELLOW + (ownerName == null ? "" : ownerName),
                        ChatColor.GRAY + "\u5750\u6807\uff1a" + data.getInt("houses." + idx + ".cx") + ", " + data.getInt("houses." + idx + ".cz"),
                        ChatColor.GREEN + "\u5728\u8fd9\u91cc\u53ef\u4ee5\u81ea\u7531\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757")));
        inv.setItem(11, named(new ItemStack(Material.ENDER_PEARL), ChatColor.AQUA + "" + ChatColor.BOLD + "\u4f20\u9001\u56de\u5bb6", java.util.Arrays.asList(ChatColor.GRAY + "\u7acb\u5373\u56de\u5230\u81ea\u5df1\u7684\u623f\u5c4b")));
        inv.setItem(15, named(new ItemStack(Material.ARROW), ChatColor.YELLOW + "\u8fd4\u56de", null));
        inv.setItem(13, named(new ItemStack(Material.PAPER), ChatColor.YELLOW + "\u72b6\u6001\uff1a" + (owner != null && owner.equals(p.getUniqueId().toString()) ? ChatColor.GREEN + "\u5df2\u62e5\u6709" : ChatColor.RED + "\u4e0d\u662f\u4f60\u7684\u623f\u5c4b"), null));
        p.openInventory(inv);
    }

    private double balance(Player p) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) {
                return 0.0D;
            }
            Method m = eco.getClass().getMethod("apiGetBalance", UUID.class);
            Object res = m.invoke(eco, p.getUniqueId());
            return res instanceof Number ? ((Number) res).doubleValue() : 0.0D;
        } catch (Throwable ignored) {
            return 0.0D;
        }
    }

    private boolean withdraw(Player p, double amount) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) {
                return false;
            }
            Method m = eco.getClass().getMethod("apiWithdraw", UUID.class, double.class);
            Object res = m.invoke(eco, p.getUniqueId(), Double.valueOf(amount));
            return res instanceof Boolean && ((Boolean) res).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String formatMoney(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.001D) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(java.util.Locale.US, "%.2f", v);
    }

    @EventHandler
    public void onClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof TownHolder)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getWhoClicked();
        TownHolder holder = (TownHolder) top.getHolder();
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        if (holder.type.equals("main")) {
            if (slot == 20) {
                openHouses(p);
            } else if (slot == 22) {
                Integer idx = firstOwned(p);
                if (idx == null) {
                    p.sendMessage(ChatColor.YELLOW + "\u4f60\u8fd8\u6ca1\u6709\u8d2d\u4e70\u623f\u5c4b\uff0c\u53bb\u623f\u5c4b\u5e02\u573a\u770b\u770b\u5427\u3002");
                    openHouses(p);
                } else {
                    openHouseDetail(p, idx.intValue());
                }
            } else if (slot == 24 || slot == 49) {
                if (slot == 24) {
                    teleportSpawn(p);
                }
                p.closeInventory();
            } else if (slot == 30) {
                teleportArena(p);
                p.closeInventory();
            }
        } else if (holder.type.equals("houses")) {
            if (slot == 49) {
                openMain(p);
                return;
            }
            for (int i = 0; i < HOUSE_SLOTS.length; i++) {
                if (slot == HOUSE_SLOTS[i]) {
                    String owner = data.getString("houses." + i + ".owner", "");
                    if (owner == null || owner.isEmpty()) {
                        pendingHouse.put(p.getUniqueId(), Integer.valueOf(i));
                        openConfirm(p, i);
                    } else if (owner.equals(p.getUniqueId().toString())) {
                        openHouseDetail(p, i);
                    } else {
                        p.sendMessage(ChatColor.RED + "\u8fd9\u5957\u623f\u5c4b\u5df2\u7ecf\u88ab\u5176\u4ed6\u73a9\u5bb6\u8d2d\u4e70\u4e86\u3002");
                    }
                    return;
                }
            }
        } else if (holder.type.equals("confirm")) {
            int idx = holder.house;
            if (slot == 49) {
                openHouses(p);
                return;
            }
            if (slot == 21) {
                String owner = data.getString("houses." + idx + ".owner", "");
                if (owner != null && !owner.isEmpty()) {
                    p.sendMessage(ChatColor.RED + "\u8fd9\u5957\u623f\u5c4b\u5df2\u7ecf\u88ab\u4eba\u4e70\u8d70\u4e86\u3002");
                    openHouses(p);
                    return;
                }
                int price = data.getInt("houses." + idx + ".price", 500);
                if (Bukkit.getPluginManager().getPlugin("PythonMCEconomy") == null) {
                    p.sendMessage(ChatColor.RED + "\u4ea4\u6613\u7cfb\u7edf\u63d2\u4ef6\u672a\u5b89\u88c5\uff0c\u65e0\u6cd5\u8d2d\u4e70\u623f\u5c4b\u3002");
                    openHouses(p);
                    return;
                }
                if (!withdraw(p, (double) price)) {
                    p.sendMessage(ChatColor.RED + "\u91d1\u5e01\u4e0d\u8db3\uff01\u8fd8\u9700\u8981 " + price + " \u91d1\u5e01\uff0c\u53bb\u6316\u77ff\u6323\u94b1\u5427\u3002");
                    openConfirm(p, idx);
                    return;
                }
                data.set("houses." + idx + ".owner", p.getUniqueId().toString());
                data.set("houses." + idx + ".owner-name", p.getName());
                saveData();
                p.sendMessage(ChatColor.GREEN + "\ud83c\udfe0 \u8d2d\u4e70\u6210\u529f\uff01\u4f60\u62e5\u6709\u4e86 " + data.getString("houses." + idx + ".name", HOUSE_NAMES[idx]) + "\uff0c\u5728\u91cc\u9762\u53ef\u4ee5\u81ea\u7531\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757\uff01");
                p.getWorld().strikeLightningEffect(new Location(p.getWorld(), data.getInt("houses." + idx + ".cx"), baseY + 1, data.getInt("houses." + idx + ".cz")));
                openHouseDetail(p, idx);
            } else if (slot == 23) {
                openHouses(p);
            }
        } else if (holder.type.equals("detail")) {
            int idx = holder.house;
            if (slot == 11) {
                World w = Bukkit.getWorld(worldName);
                if (w != null && data.getString("houses." + idx + ".owner", "").equals(p.getUniqueId().toString())) {
                    p.teleport(new Location(w, data.getInt("houses." + idx + ".cx") + 0.5D, baseY + 1, data.getInt("houses." + idx + ".cz") + 0.5D));
                    p.sendMessage(ChatColor.GREEN + "\u5df2\u4f20\u9001\u5230\u4f60\u7684\u623f\u5c4b\u3002");
                    p.closeInventory();
                }
            } else if (slot == 15 || slot == 4) {
                openMain(p);
            }
        }
    }
}


