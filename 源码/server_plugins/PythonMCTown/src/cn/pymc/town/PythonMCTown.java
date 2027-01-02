package cn.pymc.town;

import cn.pymc.compat.PyMCMenu;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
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
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;

public class PythonMCTown extends JavaPlugin implements Listener, CommandExecutor {
    private static final String TITLE_MAIN = ChatColor.DARK_AQUA + "\u2726 " + ChatColor.AQUA + "" + ChatColor.BOLD + "PythonMC \u57ce\u9547" + ChatColor.DARK_AQUA + " \u2726";
    private static final String TITLE_HOUSES = ChatColor.DARK_GREEN + "\u2726 " + ChatColor.GREEN + "" + ChatColor.BOLD + "\u623f\u5c4b\u5e02\u573a" + ChatColor.DARK_GREEN + " \u2726";
    private static final String TITLE_CONFIRM = ChatColor.GOLD + "\u2726 " + ChatColor.YELLOW + "" + ChatColor.BOLD + "\u786e\u8ba4\u8d2d\u4e70" + ChatColor.GOLD + " \u2726";
    private static final int LAYOUT_VERSION = 4;
    private static final int TOWN_HALF = 60;
    private static final int ARENA_HEIGHT = 200;
    private static final int ARENA_TOTAL_RADIUS = 50;
    private static final String NPC_TAG = "pymc_town_npc";
    private static final int[] HOUSE_SLOTS = new int[] {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39
    };
    private static final int[][] HOUSE_OFFSETS = new int[][] {
            {18, 18}, {18, 36}, {36, 18}, {36, 36}, {18, 52}, {52, 18},
            {-18, 18}, {-18, 36}, {-36, 18}, {-36, 36}, {-18, 52}, {-52, 18},
            {18, -18}, {18, -36}, {36, -18}, {36, -36}, {18, -52}, {52, -18},
            {-18, -18}, {-18, -36}, {-36, -18}, {-36, -36}, {-18, -52}, {-52, -18}
    };
    private static final int[] HOUSE_PRICES = new int[24];
    static {
        for (int i = 0; i < HOUSE_PRICES.length; i++) {
            HOUSE_PRICES[i] = 500 + i * 40;
        }
    }
    private static final String[] HOUSE_WOOD = new String[] {"OAK_PLANKS", "SPRUCE_PLANKS", "BIRCH_PLANKS", "JUNGLE_PLANKS", "ACACIA_PLANKS", "DARK_OAK_PLANKS", "CRIMSON_PLANKS", "WARPED_PLANKS"};
    private static final String[] HOUSE_NAMES = new String[] {
            "\u67ab\u53f6\u5c0f\u5c4b", "\u9633\u5149\u5c0f\u5c4b", "\u6a31\u82b1\u5c0f\u5c4b", "\u96ea\u539f\u5c0f\u5c4b", "\u6d77\u6ee8\u5c0f\u5c4b", "\u68ee\u6797\u5c0f\u5c4b", "\u4e0b\u754c\u5c0f\u5c4b", "\u672b\u5730\u5c0f\u5c4b",
            "\u4e91\u6749\u6728\u5c4b", "\u767d\u6866\u6728\u5c4b", "\u4e1b\u6797\u6728\u5c4b", "\u91d1\u5408\u6b22\u5c4b", "\u6df1\u8272\u6728\u5c4b", "\u7eef\u7ea2\u6728\u5c4b", "\u8be1\u5f02\u6728\u5c4b", "\u6a61\u6728\u5e84\u56ed",
            "\u77f3\u7816\u5c0f\u5c4b", "\u82b1\u56ed\u522b\u5885", "\u6cb3\u7554\u5c0f\u5c4b", "\u949f\u697c\u5c0f\u5c4b", "\u5de5\u5320\u5c0f\u5c4b", "\u5192\u9669\u8005\u5c0f\u5c4b", "\u661f\u6708\u5c0f\u5c4b", "\u6668\u66e6\u5c0f\u5c4b"
    };
    private static final String[] MODE_KEYS = new String[] {"1v1", "3v3", "5v5", "10v10", "bot"};
    private static final int[] MODE_DX = new int[] {0, 0, 32, 0, -24};
    private static final int[] MODE_DZ = new int[] {-32, 32, 0, 0, -32};
    private static final int[] MODE_RADIUS = new int[] {11, 12, 13, 18, 10};

    private final Map<UUID, Long> denyCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Integer> pendingHouse = new HashMap<UUID, Integer>();
    private final Map<UUID, Long> elevatorCooldown = new HashMap<UUID, Long>();
    private final Map<UUID, Integer> elevatorStand = new HashMap<UUID, Integer>();
    private BukkitTask elevatorTask;

    private File dataFile;
    private YamlConfiguration data;
    private boolean built = false;
    private String worldName = "world";
    private int centerX, baseY, centerZ;
    private int townHalf = TOWN_HALF;
    private int arenaX, arenaZ, arenaRadius = ARENA_TOTAL_RADIUS, arenaFloorY, arenaWalkY;
    private int towerX, towerZ, towerRadius = 5;
    private int elevatorX, elevatorZ, elevatorBottomY, elevatorTopY;

    @Override
    public void onEnable() {
        PyMCMenu.register(this);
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
        boolean upgrade = false;
        boolean elevatorUpgrade = false;
        boolean townV4Upgrade = false;
        String[] oldOwners = new String[24];
        if (data.getBoolean("built", false) && world.getName().equals(data.getString("world-name", ""))) {
            String uid = data.getString("world-uid", "");
            if (uid == null || uid.isEmpty() || uid.equals(world.getUID().toString())) {
                int ver = data.getInt("layout-version", 1);
                if (ver >= LAYOUT_VERSION) {
                    needBuild = false;
                } else if (ver == 2) {
                    needBuild = false;
                    elevatorUpgrade = true;
                } else if (ver == 3) {
                    needBuild = false;
                    townV4Upgrade = true;
                } else {
                    upgrade = true;
                    ConfigurationSection hs = data.getConfigurationSection("houses");
                    if (hs != null) {
                        for (int i = 0; i < oldOwners.length; i++) {
                            oldOwners[i] = hs.getString(i + ".owner", "");
                            String oldName = hs.getString(i + ".owner-name", "");
                            if (oldOwners[i] == null) oldOwners[i] = "";
                            data.set("houses." + i + ".owner-name", oldName);
                        }
                        for (int i = 0; i < oldOwners.length; i++) {
                            String oldName = hs.getString(i + ".owner-name", "");
                            if (oldName == null) oldName = "";
                            oldOwners[i] = oldOwners[i] + "\n" + oldName;
                        }
                    }
                }
            }
        }
        if (needBuild) {
            if (upgrade) {
                clearOldLayout(world);
            }
            buildTown(world, upgrade ? oldOwners : null);
        } else {
            loadTown(world);
            if (elevatorUpgrade) {
                upgradeSkyTowerV3(world);
            }
            if (townV4Upgrade) {
                upgradeTownV4(world);
            }
            applyWorldSpawn(world);
        }
        built = true;
        startElevatorTask();
        startNpcTask();
        getLogger().info("\u57ce\u9547\u5df2\u5c31\u7eea\uff1a\u4e2d\u5fc3 " + centerX + "," + baseY + "," + centerZ
                + " | \u57ce\u9547\u534a\u5f84 " + townHalf + " | PVP\u4e91\u7aef\u7ade\u6280\u573a " + arenaX + "," + arenaFloorY + "," + arenaZ);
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
        townHalf = data.getInt("town.half", TOWN_HALF);
        arenaX = data.getInt("arena.x");
        arenaZ = data.getInt("arena.z");
        arenaRadius = data.getInt("arena.radius", ARENA_TOTAL_RADIUS);
        arenaFloorY = data.getInt("arena.floor-y", baseY + ARENA_HEIGHT);
        arenaWalkY = data.getInt("arena.walk-y", arenaFloorY + 1);
        towerX = data.getInt("tower.x", centerX + townHalf + 8);
        towerZ = data.getInt("tower.z", centerZ);
        elevatorX = data.getInt("elevator.x", towerX);
        elevatorZ = data.getInt("elevator.z", towerZ);
        elevatorBottomY = data.getInt("elevator.bottom-y", baseY);
        elevatorTopY = data.getInt("elevator.top-y", arenaWalkY);
        if (!data.isConfigurationSection("houses")) {
            writeHouseData(world, null);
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

    private void clearOldLayout(World world) {
        int ocx = data.getInt("center.x");
        int oby = data.getInt("center.y");
        int ocz = data.getInt("center.z");
        int oax = data.getInt("arena.x");
        int oaz = data.getInt("arena.z");
        int orad = data.getInt("arena.radius", 20);
        int ofloor = data.getInt("arena.floor-y", oby + 47);
        int osx = data.getInt("stair.x", ocx + 13);
        int osz = data.getInt("stair.z", ocz + 8);
        for (int x = ocx - 32; x <= ocx + 32; x++) {
            for (int z = ocz - 32; z <= ocz + 32; z++) {
                for (int y = oby; y <= oby + 10; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        for (int x = osx - 3; x <= oax + 3; x++) {
            for (int z = osz - 4; z <= osz + 4; z++) {
                for (int y = oby; y <= oby + 52; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        for (int dx = -orad - 3; dx <= orad + 3; dx++) {
            for (int dz = -orad - 3; dz <= orad + 3; dz++) {
                if (dx * dx + dz * dz > (orad + 3) * (orad + 3)) continue;
                for (int y = ofloor - 2; y <= ofloor + 9; y++) {
                    setAir(world, oax + dx, y, oaz + dz);
                }
            }
        }
        removeNpcs(world);
    }

    private void removeNpcs(World world) {
        try {
            for (Entity e : world.getEntities()) {
                if (e.getScoreboardTags().contains(NPC_TAG)) {
                    e.remove();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void setAir(World w, int x, int y, int z) {
        if (y < 0 || y >= w.getMaxHeight()) return;
        Block b = w.getBlockAt(x, y, z);
        if (!b.getType().isAir()) {
            b.setType(Material.AIR, false);
        }
    }

    private void setBlock(World w, int x, int y, int z, Material m) {
        if (y < 0 || y >= w.getMaxHeight()) return;
        w.getBlockAt(x, y, z).setType(m, false);
    }

    private void fill(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        int ax = Math.min(x1, x2), bx = Math.max(x1, x2);
        int ay = Math.min(y1, y2), by = Math.max(y1, y2);
        int az = Math.min(z1, z2), bz = Math.max(z1, z2);
        for (int x = ax; x <= bx; x++) {
            for (int y = ay; y <= by; y++) {
                for (int z = az; z <= bz; z++) {
                    setBlock(w, x, y, z, m);
                }
            }
        }
    }

    private void buildTown(World world, String[] oldOwners) {
        worldName = world.getName();
        centerX = world.getSpawnLocation().getBlockX();
        centerZ = world.getSpawnLocation().getBlockZ();
        int h = world.getHighestBlockYAt(centerX, centerZ);
        int maxAllowed = world.getMaxHeight() - 230;
        if (maxAllowed < 64) maxAllowed = Math.max(2, world.getMaxHeight() - 230);
        baseY = Math.max(2, Math.min(maxAllowed, h + 1));
        townHalf = TOWN_HALF;
        arenaX = centerX + townHalf + 55;
        arenaZ = centerZ;
        arenaRadius = ARENA_TOTAL_RADIUS;
        arenaFloorY = baseY + ARENA_HEIGHT;
        arenaWalkY = arenaFloorY + 1;
        towerX = centerX + townHalf + 8;
        towerZ = centerZ;
        elevatorX = towerX;
        elevatorZ = towerZ;
        elevatorBottomY = baseY;
        elevatorTopY = arenaWalkY;
        getLogger().info("\u6b63\u5728\u751f\u6210\u5168\u65b0\u5927\u57ce\u9547\u4e0e 200 \u683c\u4e91\u7aef\u591a\u64c2\u53f0...");
        removeNpcs(world);
        buildGround(world);
        buildWallsAndGates(world);
        for (int i = 0; i < HOUSE_OFFSETS.length; i++) {
            buildHouse(world, centerX + HOUSE_OFFSETS[i][0], centerZ + HOUSE_OFFSETS[i][1], i);
        }
        buildMarketAndDecor(world);
        buildSkyTower(world);
        buildArena(world);
        buildNpcs(world);
        data.set("built", true);
        data.set("layout-version", LAYOUT_VERSION);
        data.set("world-name", worldName);
        data.set("world-uid", world.getUID().toString());
        data.set("center.x", centerX);
        data.set("center.y", baseY);
        data.set("center.z", centerZ);
        data.set("town.half", townHalf);
        data.set("arena.x", arenaX);
        data.set("arena.z", arenaZ);
        data.set("arena.radius", arenaRadius);
        data.set("arena.height", ARENA_HEIGHT);
        data.set("arena.floor-y", arenaFloorY);
        data.set("arena.walk-y", arenaWalkY);
        data.set("tower.x", towerX);
        data.set("tower.z", towerZ);
        data.set("stair.x", towerX);
        data.set("stair.z", towerZ);
        data.set("elevator.x", elevatorX);
        data.set("elevator.z", elevatorZ);
        data.set("elevator.bottom-y", elevatorBottomY);
        data.set("elevator.top-y", elevatorTopY);
        writeArenaData();
        writeHouseData(world, oldOwners);
        applyWorldSpawn(world);
        saveData();
        getLogger().info("\u57ce\u9547\u751f\u6210\u5b8c\u6210\u3002");
    }

    private void buildGround(World world) {
        int half = townHalf;
        for (int x = centerX - half; x <= centerX + half; x++) {
            for (int z = centerZ - half; z <= centerZ + half; z++) {
                for (int y = baseY; y <= baseY + 10; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.getType().isAir()) {
                        b.setType(Material.AIR, false);
                    }
                }
                int dx = x - centerX;
                int dz = z - centerZ;
                int adx = Math.abs(dx), adz = Math.abs(dz);
                boolean plaza = dx * dx + dz * dz <= 20 * 20;
                boolean roadNS = adx <= 3 && !plaza;
                boolean roadEW = adz <= 3 && !plaza;
                boolean outerRing = (Math.abs(adx - (half - 9)) <= 1 && adz <= half - 9)
                        || (Math.abs(adz - (half - 9)) <= 1 && adx <= half - 9);
                Material floor = Material.GRASS_BLOCK;
                if (plaza) {
                    int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
                    if (dist <= 3) {
                        floor = ((adx + adz) % 2 == 0) ? Material.SMOOTH_QUARTZ : Material.POLISHED_ANDESITE;
                    } else if (dist <= 7) {
                        floor = (dist % 2 == 0) ? Material.SEA_LANTERN : Material.POLISHED_ANDESITE;
                    } else if (dist <= 13) {
                        floor = ((adx + adz) % 4 == 0) ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS;
                    } else {
                        floor = (dist % 4 == 0) ? Material.LIGHT_BLUE_CONCRETE : Material.STONE_BRICKS;
                    }
                } else if (roadNS || roadEW) {
                    boolean core = (roadNS && adx <= 1) || (roadEW && adz <= 1);
                    boolean lamp = ((roadNS && adx == 3 && Math.abs(dz) % 16 == 0) || (roadEW && adz == 3 && Math.abs(dx) % 16 == 0));
                    floor = core ? Material.SMOOTH_STONE : (lamp ? Material.SEA_LANTERN : Material.STONE_BRICKS);
                } else if (outerRing) {
                    floor = (adx + adz) % 5 == 0 ? Material.POLISHED_ANDESITE : Material.GRAVEL;
                } else if (adx == 13 || adz == 13) {
                    if (adx <= 56 && adz <= 56) {
                        floor = Material.DIRT_PATH;
                    }
                }
                world.getBlockAt(x, baseY - 1, z).setType(floor, false);
                world.getBlockAt(x, baseY - 2, z).setType(Material.STONE, false);
                if (floor == Material.GRASS_BLOCK && yHash(x, z) % 61 == 0 && adx > 14 && adz > 14) {
                    Material[] flowers = new Material[] {Material.POPPY, Material.DANDELION, Material.AZURE_BLUET, Material.CORNFLOWER};
                    world.getBlockAt(x, baseY, z).setType(flowers[yHash(x + 3, z + 7) % flowers.length], false);
                }
            }
        }
        for (int x = centerX - 2; x <= centerX + 2; x++) {
            for (int z = centerZ - 2; z <= centerZ + 2; z++) {
                setBlock(world, x, baseY, z, Material.AIR);
                setBlock(world, x, baseY + 1, z, Material.AIR);
                setBlock(world, x, baseY + 2, z, Material.AIR);
            }
        }
        for (int x = centerX - 34; x <= centerX - 24; x++) {
            for (int z = centerZ + 12; z <= centerZ + 18; z++) {
                setBlock(world, x, baseY - 1, z, Material.SMOOTH_STONE);
            }
        }
    }

    private static int yHash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >> 13)) * 1274126177;
        h = h ^ (h >> 16);
        return h & 0x7fffffff;
    }

    private void buildWallsAndGates(World world) {
        int half = townHalf;
        for (int x = centerX - half; x <= centerX + half; x++) {
            for (int y = baseY; y <= baseY + 6; y++) {
                Material m = (y == baseY + 6) ? (((x & 1) == 0) ? Material.STONE_BRICKS : Material.AIR) : wallMat(x, y);
                setBlock(world, x, y, centerZ - half, m);
                setBlock(world, x, y, centerZ + half, wallMat(x + 3, y));
            }
        }
        for (int z = centerZ - half; z <= centerZ + half; z++) {
            for (int y = baseY; y <= baseY + 6; y++) {
                Material m = (y == baseY + 6) ? (((z & 1) == 0) ? Material.STONE_BRICKS : Material.AIR) : wallMat(z, y);
                setBlock(world, centerX - half, y, z, m);
                setBlock(world, centerX + half, y, z, wallMat(z + 3, y));
            }
        }
        buildGate(world, centerX, centerZ - half, false);
        buildGate(world, centerX, centerZ + half, false);
        buildGate(world, centerX - half, centerZ, true);
        buildGate(world, centerX + half, centerZ, true);
        buildCornerTower(world, centerX - half + 4, centerZ - half + 4, 1, 1);
        buildCornerTower(world, centerX + half - 4, centerZ - half + 4, -1, 1);
        buildCornerTower(world, centerX - half + 4, centerZ + half - 4, 1, -1);
        buildCornerTower(world, centerX + half - 4, centerZ + half - 4, -1, -1);
    }

    private Material wallMat(int a, int y) {
        int v = Math.abs(a * 7 + y * 13) % 11;
        if (v == 0) return Material.MOSSY_STONE_BRICKS;
        if (v == 3) return Material.CRACKED_STONE_BRICKS;
        if (y == baseY) return Material.CHISELED_STONE_BRICKS;
        return Material.STONE_BRICKS;
    }

    private void buildCornerTower(World world, int tx, int tz, int dx, int dz) {
        for (int x = tx - 5; x <= tx + 5; x++) {
            for (int z = tz - 5; z <= tz + 5; z++) {
                for (int y = baseY; y <= baseY + 16; y++) {
                    boolean edge = Math.abs(x - tx) == 5 || Math.abs(z - tz) == 5;
                    if (y <= baseY + 13) {
                        Material m = (edge && ((x + z + y) % 9 == 0)) ? Material.CHISELED_STONE_BRICKS : Material.STONE_BRICKS;
                        if (edge && y >= baseY + 7 && y <= baseY + 9 && ((x + z) % 4 == 0)) m = Material.GLASS;
                        setBlock(world, x, y, z, edge ? m : Material.AIR);
                    } else if (y == baseY + 14) {
                        setBlock(world, x, y, z, Material.DARK_OAK_PLANKS);
                    } else if (y <= baseY + 16) {
                        int d = Math.max(Math.abs(x - tx), Math.abs(z - tz));
                        setBlock(world, x, y, z, d <= 3 - (y - baseY - 14) ? Material.DARK_OAK_PLANKS : Material.AIR);
                    }
                }
            }
        }
        setBlock(world, tx, baseY + 17, tz, Material.GOLD_BLOCK);
        setBlock(world, tx + dx, baseY + 1, tz, Material.AIR);
        setBlock(world, tx + dx, baseY + 2, tz, Material.AIR);
        setBlock(world, tx, baseY + 1, tz + dz, Material.AIR);
        setBlock(world, tx, baseY + 2, tz + dz, Material.AIR);
    }

    private void buildGate(World world, int gx, int gz, boolean eastWest) {
        if (!eastWest) {
            for (int x = gx - 3; x <= gx + 3; x++) {
                for (int z = gz - 3; z <= gz + 3; z++) {
                    for (int y = baseY; y <= baseY + 6; y++) {
                        setBlock(world, x, y, z, Material.AIR);
                    }
                }
            }
            for (int x = gx - 8; x <= gx + 8; x++) {
                for (int z = gz - 2; z <= gz + 2; z++) {
                    for (int y = baseY; y <= baseY + 8; y++) {
                        boolean opening = Math.abs(x - gx) <= 3 && y <= baseY + 6;
                        if (opening) continue;
                        boolean arch = Math.abs(x - gx) <= 4 && y == baseY + 6;
                        if (!arch && Math.abs(x - gx) <= 3) continue;
                        Material m = (y == baseY + 8) ? Material.CHISELED_STONE_BRICKS : wallMat(x + z, y);
                        setBlock(world, x, y, z, m);
                    }
                }
            }
            for (int side = -1; side <= 1; side += 2) {
                int tx = gx + side * 9;
                for (int x = tx - 3; x <= tx + 3; x++) {
                    for (int z = gz - 3; z <= gz + 3; z++) {
                        for (int y = baseY; y <= baseY + 13; y++) {
                            boolean edge = Math.abs(x - tx) == 3 || Math.abs(z - gz) == 3;
                            if (edge) {
                                setBlock(world, x, y, z, (y >= baseY + 8 && y <= baseY + 10 && (x + z) % 3 == 0) ? Material.GLASS : Material.STONE_BRICKS);
                            } else {
                                setBlock(world, x, y, z, y == baseY + 13 ? Material.DARK_OAK_PLANKS : Material.AIR);
                            }
                        }
                    }
                }
                setBlock(world, tx, baseY + 14, gz, Material.SEA_LANTERN);
                setBlock(world, tx, baseY + 15, gz, Material.DARK_OAK_PLANKS);
            }
            setBlock(world, gx, baseY + 7, gz, Material.CHISELED_STONE_BRICKS);
            setBlock(world, gx - 5, baseY + 6, gz, Material.LANTERN);
            setBlock(world, gx + 5, baseY + 6, gz, Material.LANTERN);
            setBlock(world, gx, baseY - 1, gz - 2, Material.SMOOTH_STONE);
            setBlock(world, gx, baseY - 1, gz + 2, Material.SMOOTH_STONE);
        } else {
            for (int z = gz - 3; z <= gz + 3; z++) {
                for (int x = gx - 3; x <= gx + 3; x++) {
                    for (int y = baseY; y <= baseY + 6; y++) {
                        setBlock(world, x, y, z, Material.AIR);
                    }
                }
            }
            for (int z = gz - 8; z <= gz + 8; z++) {
                for (int x = gx - 2; x <= gx + 2; x++) {
                    for (int y = baseY; y <= baseY + 8; y++) {
                        boolean opening = Math.abs(z - gz) <= 3 && y <= baseY + 6;
                        if (opening) continue;
                        boolean arch = Math.abs(z - gz) <= 4 && y == baseY + 6;
                        if (!arch && Math.abs(z - gz) <= 3) continue;
                        Material m = (y == baseY + 8) ? Material.CHISELED_STONE_BRICKS : wallMat(x + z, y);
                        setBlock(world, x, y, z, m);
                    }
                }
            }
            for (int side = -1; side <= 1; side += 2) {
                int tz = gz + side * 9;
                for (int z = tz - 3; z <= tz + 3; z++) {
                    for (int x = gx - 3; x <= gx + 3; x++) {
                        for (int y = baseY; y <= baseY + 13; y++) {
                            boolean edge = Math.abs(z - tz) == 3 || Math.abs(x - gx) == 3;
                            if (edge) {
                                setBlock(world, x, y, z, (y >= baseY + 8 && y <= baseY + 10 && (x + z) % 3 == 0) ? Material.GLASS : Material.STONE_BRICKS);
                            } else {
                                setBlock(world, x, y, z, y == baseY + 13 ? Material.DARK_OAK_PLANKS : Material.AIR);
                            }
                        }
                    }
                }
                setBlock(world, gx, baseY + 14, tz, Material.SEA_LANTERN);
                setBlock(world, gx, baseY + 15, tz, Material.DARK_OAK_PLANKS);
            }
            setBlock(world, gx, baseY + 7, gz, Material.CHISELED_STONE_BRICKS);
            setBlock(world, gx, baseY + 6, gz - 5, Material.LANTERN);
            setBlock(world, gx, baseY + 6, gz + 5, Material.LANTERN);
            setBlock(world, gx - 2, baseY - 1, gz, Material.SMOOTH_STONE);
            setBlock(world, gx + 2, baseY - 1, gz, Material.SMOOTH_STONE);
        }
    }

    private void buildHouse(World world, int hx, int hz, int idx) {
        Material planks = Material.matchMaterial(HOUSE_WOOD[idx % HOUSE_WOOD.length]);
        if (planks == null) planks = Material.OAK_PLANKS;
        Material roofMat = (idx % 3 == 0) ? Material.BRICKS : ((idx % 3 == 1) ? Material.DARK_OAK_PLANKS : Material.STONE_BRICKS);
        for (int x = hx - 5; x <= hx + 5; x++) {
            for (int z = hz - 5; z <= hz + 5; z++) {
                for (int y = baseY; y <= baseY + 10; y++) {
                    if (Math.abs(x - hx) <= 4 && Math.abs(z - hz) <= 4 && y <= baseY + 8) {
                        if (y == baseY) {
                            setBlock(world, x, y, z, Material.SPRUCE_PLANKS);
                        } else if (Math.abs(x - hx) == 4 || Math.abs(z - hz) == 4) {
                            boolean corner = Math.abs(x - hx) == 4 && Math.abs(z - hz) == 4;
                            Material wall = planks;
                            if (corner) wall = Material.OAK_LOG;
                            else if ((y == baseY + 2 || y == baseY + 4) && ((x + z) % 3 == 0)) wall = Material.GLASS;
                            setBlock(world, x, y, z, wall);
                        } else {
                            setBlock(world, x, y, z, Material.AIR);
                        }
                    } else {
                        setBlock(world, x, y, z, Material.AIR);
                    }
                }
                world.getBlockAt(x, baseY - 1, z).setType(Material.STONE_BRICKS, false);
            }
        }
        setBlock(world, hx - 5, baseY - 1, hz - 5, Material.GRASS_BLOCK);
        for (int y = baseY + 6; y <= baseY + 8; y++) {
            int ext = 5 - (y - baseY - 6);
            for (int x = hx - ext; x <= hx + ext; x++) {
                for (int z = hz - ext; z <= hz + ext; z++) {
                    setBlock(world, x, y, z, roofMat);
                }
            }
        }
        fill(world, hx + 2, baseY + 1, hz + 2, hx + 3, baseY + 8, hz + 3, Material.COBBLESTONE);
        setBlock(world, hx + 2, baseY + 9, hz + 2, Material.SEA_LANTERN);
        int dx = HOUSE_OFFSETS[idx][0];
        int dz = HOUSE_OFFSETS[idx][1];
        boolean doorOnX = Math.abs(dx) > Math.abs(dz) || (Math.abs(dx) == Math.abs(dz) && (idx % 2 == 0));
        int doorX = hx, doorZ = hz;
        if (doorOnX) {
            doorX = dx > 0 ? hx - 4 : hx + 4;
            doorZ = hz;
        } else {
            doorZ = dz > 0 ? hz - 4 : hz + 4;
            doorX = hx;
        }
        setBlock(world, doorX, baseY + 1, doorZ, Material.AIR);
        setBlock(world, doorX, baseY + 2, doorZ, Material.AIR);
        if (doorOnX) {
            setBlock(world, doorX + (dx > 0 ? -1 : 1), baseY, doorZ, Material.WHITE_CARPET);
        } else {
            setBlock(world, doorX, baseY, doorZ + (dz > 0 ? -1 : 1), Material.WHITE_CARPET);
        }
        setBlock(world, doorX, baseY + 3, doorZ, Material.LANTERN);
        setBlock(world, hx, baseY + 5, hz, Material.SEA_LANTERN);
        setBlock(world, hx - 2, baseY, hz - 2, Material.CHEST);
        setBlock(world, hx + 2, baseY, hz + 2, Material.CRAFTING_TABLE);
        setBlock(world, hx - 2, baseY + 1, hz + 2, Material.FLOWER_POT);
    }

    private void buildMarketAndDecor(World world) {
        int[][] stalls = new int[][] {{11, 11}, {-11, 11}, {11, -11}, {-11, -11}};
        Material[][] awnings = new Material[][] {
                {Material.RED_WOOL, Material.WHITE_WOOL},
                {Material.LIME_WOOL, Material.YELLOW_WOOL},
                {Material.LIGHT_BLUE_WOOL, Material.WHITE_WOOL},
                {Material.ORANGE_WOOL, Material.PURPLE_WOOL}
        };
        for (int i = 0; i < stalls.length; i++) {
            int sx = centerX + stalls[i][0], sz = centerZ + stalls[i][1];
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    boolean post = Math.abs(dx) == 2 && Math.abs(dz) == 1;
                    for (int y = baseY; y <= baseY + 4; y++) {
                        Material m = Material.AIR;
                        if (post && y <= baseY + 3) m = Material.OAK_FENCE;
                        if (y == baseY + 4) m = ((dx + dz) & 1) == 0 ? awnings[i][0] : awnings[i][1];
                        setBlock(world, sx + dx, y, sz + dz, m);
                    }
                }
            }
            setBlock(world, sx - 1, baseY, sz, Material.BARREL);
            setBlock(world, sx, baseY, sz, Material.CHEST);
            setBlock(world, sx + 1, baseY, sz, Material.HAY_BLOCK);
            setBlock(world, sx, baseY + 1, sz + 1, Material.CAKE);
        }
        for (int d = 16; d <= 48; d += 16) {
            int[] xs = new int[] {-d, d};
            for (int k = 0; k < xs.length; k++) {
                int p = xs[k];
                buildLamp(world, centerX + 5, centerZ + p);
                buildLamp(world, centerX - 5, centerZ + p);
                buildLamp(world, centerX + p, centerZ + 5);
                buildLamp(world, centerX + p, centerZ - 5);
            }
        }
        for (int i = 0; i < 12; i++) {
            int tx = centerX + ((i % 4) - 1) * 23 + (i % 2 == 0 ? 8 : -8);
            int tz = centerZ + ((i / 4) - 1) * 23 + (i % 3 == 0 ? -9 : 9);
            if (tx <= centerX - townHalf + 5 || tx >= centerX + townHalf - 5 || tz <= centerZ - townHalf + 5 || tz >= centerZ + townHalf - 5) continue;
            if (Math.abs(tx - centerX) <= 8 || Math.abs(tz - centerZ) <= 8) continue;
            if (nearHouse(tx, tz, 6)) continue;
            buildTree(world, tx, tz);
        }
    }

    private boolean nearHouse(int x, int z, int margin) {
        for (int i = 0; i < HOUSE_OFFSETS.length; i++) {
            int hx = centerX + HOUSE_OFFSETS[i][0];
            int hz = centerZ + HOUSE_OFFSETS[i][1];
            if (Math.abs(x - hx) <= 5 + margin && Math.abs(z - hz) <= 5 + margin) return true;
        }
        return false;
    }

    private void buildLamp(World world, int x, int z) {
        if (Math.abs(x - centerX) > townHalf - 2 || Math.abs(z - centerZ) > townHalf - 2) return;
        if (nearHouse(x, z, 1)) return;
        for (int y = baseY; y <= baseY + 3; y++) {
            setBlock(world, x, y, z, Material.STONE_BRICK_WALL);
        }
        setBlock(world, x, baseY + 4, z, Material.LANTERN);
    }

    private void buildTree(World world, int x, int z) {
        int h = 4 + (yHash(x, z) % 2);
        setBlock(world, x, baseY - 1, z, Material.DIRT);
        for (int y = baseY; y < baseY + h; y++) {
            setBlock(world, x, y, z, Material.OAK_LOG);
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2 && dy == 0) continue;
                    if (dx == 0 && dz == 0 && dy < 2) continue;
                    if (Math.abs(dx) + Math.abs(dz) + dy > 4) continue;
                    setBlock(world, x + dx, baseY + h - 1 + dy, z + dz, Material.OAK_LEAVES);
                }
            }
        }
        setBlock(world, x, baseY + h + 1, z, Material.OAK_LEAVES);
    }

    private void buildSkyTower(World world) {
        int tx = towerX, tz = towerZ;
        int radius = towerRadius;
        for (int dx = -radius - 1; dx <= radius + 1; dx++) {
            for (int dz = -radius - 1; dz <= radius + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d <= radius - 0.5D) {
                    for (int y = baseY; y <= arenaFloorY + 6; y++) {
                        setAir(world, tx + dx, y, tz + dz);
                    }
                } else if (d <= radius + 0.9D) {
                    for (int y = arenaFloorY - 1; y <= arenaFloorY + 6; y++) {
                        setAir(world, tx + dx, y, tz + dz);
                    }
                }
            }
        }
        int pathStartX = centerX + townHalf - 3;
        int pathEndX = tx - radius - 1;
        for (int x = pathStartX; x <= pathEndX; x++) {
            for (int z = tz - 2; z <= tz + 2; z++) {
                for (int y = baseY; y <= baseY + 2; y++) {
                    setAir(world, x, y, z);
                }
                setBlock(world, x, baseY - 1, z, Material.SMOOTH_STONE);
                setBlock(world, x, baseY - 2, z, Material.STONE_BRICKS);
                setBlock(world, x, baseY - 3, z, Material.STONE);
            }
        }
        for (int y = baseY; y <= arenaFloorY + 5; y++) {
            for (int dx = -radius - 1; dx <= radius + 1; dx++) {
                for (int dz = -radius - 1; dz <= radius + 1; dz++) {
                    double d = Math.sqrt(dx * dx + dz * dz);
                    boolean wall = d >= radius - 1.0D && d <= radius + 0.5D;
                    boolean inside = d < radius - 1.0D;
                    if (wall) {
                        Material m = Material.QUARTZ_BLOCK;
                        int rel = y - baseY;
                        if (rel > 0 && rel % 50 == 0) {
                            m = Material.GOLD_BLOCK;
                        } else {
                            if (rel % 16 >= 6 && rel % 16 <= 9) m = Material.LIGHT_BLUE_STAINED_GLASS;
                            if (rel % 20 == 0) m = Material.SEA_LANTERN;
                        }
                        setBlock(world, tx + dx, y, tz + dz, m);
                    } else if (inside) {
                        setBlock(world, tx + dx, y, tz + dz, Material.AIR);
                    }
                }
            }
        }
        int groundRadius = radius + 1;
        for (int dx = -groundRadius; dx <= groundRadius; dx++) {
            for (int dz = -groundRadius; dz <= groundRadius; dz++) {
                if (dx * dx + dz * dz > groundRadius * groundRadius) continue;
                Material floor = ((Math.abs(dx) + Math.abs(dz)) % 4 == 0) ? Material.SMOOTH_QUARTZ : Material.POLISHED_ANDESITE;
                setBlock(world, tx + dx, baseY - 1, tz + dz, floor);
                setBlock(world, tx + dx, baseY - 2, tz + dz, Material.STONE_BRICKS);
                setBlock(world, tx + dx, baseY - 3, tz + dz, Material.STONE);
                setBlock(world, tx + dx, baseY - 4, tz + dz, Material.STONE);
            }
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    setBlock(world, tx + dx, arenaFloorY, tz + dz, Material.SMOOTH_QUARTZ);
                    setBlock(world, tx + dx, arenaFloorY - 1, tz + dz, Material.QUARTZ_PILLAR);
                }
            }
        }
        for (int x = tx - radius; x <= tx - radius + 1; x++) {
            for (int z = tz - 1; z <= tz + 1; z++) {
                for (int y = baseY; y <= baseY + 3; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        for (int x = tx + radius - 1; x <= tx + radius; x++) {
            for (int z = tz - 1; z <= tz + 1; z++) {
                for (int y = arenaWalkY; y <= arenaWalkY + 2; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                if (dx == 0 && dz == 0) continue;
                for (int y = baseY; y <= arenaFloorY + 3; y++) {
                    if (!edge) {
                        if (y <= arenaFloorY - 1 || y >= arenaFloorY + 1) {
                            setAir(world, tx + dx, y, tz + dz);
                        }
                    } else {
                        Material m;
                        boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                        if (corner) {
                            m = Material.IRON_BLOCK;
                        } else if ((y - baseY) % 40 == 0) {
                            m = Material.GOLD_BLOCK;
                        } else {
                            m = Material.LIGHT_BLUE_STAINED_GLASS;
                        }
                        setBlock(world, tx + dx, y, tz + dz, m);
                    }
                }
            }
        }
        for (int y = baseY; y <= arenaFloorY - 1; y++) {
            setAir(world, tx, y, tz);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                boolean center = dx == 0 && dz == 0;
                setBlock(world, tx + dx, baseY - 1, tz + dz, center ? Material.GOLD_BLOCK : Material.POLISHED_ANDESITE);
                setBlock(world, tx + dx, arenaFloorY, tz + dz, center ? Material.GOLD_BLOCK : Material.SMOOTH_QUARTZ);
            }
        }
        for (int dz = -1; dz <= 1; dz++) {
            for (int y = baseY; y <= baseY + 2; y++) {
                setAir(world, tx - 2, y, tz + dz);
            }
            for (int y = arenaWalkY; y <= arenaWalkY + 2; y++) {
                setAir(world, tx + 2, y, tz + dz);
            }
        }
        for (int x = tx + radius - 1; x <= tx + radius + 1; x++) {
            for (int z = tz - 1; z <= tz + 1; z++) {
                setBlock(world, x, arenaFloorY, z, Material.SMOOTH_QUARTZ);
                setBlock(world, x, arenaFloorY - 1, z, Material.QUARTZ_PILLAR);
                for (int y = arenaWalkY; y <= arenaWalkY + 2; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        setBlock(world, tx - 3, baseY, tz - 2, Material.GOLD_BLOCK);
        setBlock(world, tx - 3, baseY + 1, tz - 2, Material.TARGET);
        setBlock(world, tx + 3, arenaFloorY, tz - 2, Material.GOLD_BLOCK);
        setBlock(world, tx + 3, arenaFloorY + 1, tz - 2, Material.TARGET);
        elevatorX = tx;
        elevatorZ = tz;
        elevatorBottomY = baseY;
        elevatorTopY = arenaWalkY;
        data.set("elevator.x", elevatorX);
        data.set("elevator.z", elevatorZ);
        data.set("elevator.bottom-y", elevatorBottomY);
        data.set("elevator.top-y", elevatorTopY);
        buildBridge(world, tx + radius + 1, tz, arenaX - MODE_RADIUS[3] - 1, arenaZ, arenaFloorY, Material.SMOOTH_QUARTZ, Material.LIGHT_BLUE_STAINED_GLASS);
    }

    private void upgradeSkyTowerV3(World world) {
        int tx = towerX, tz = towerZ;
        int radius = towerRadius;
        for (int dx = -radius - 1; dx <= radius + 1; dx++) {
            for (int dz = -radius - 1; dz <= radius + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius + 0.5D) continue;
                for (int y = baseY; y <= arenaFloorY + 6; y++) {
                    setAir(world, tx + dx, y, tz + dz);
                }
            }
        }
        int bx1 = tx + radius;
        int bx2 = arenaX - MODE_RADIUS[3] - 1;
        for (int x = bx1; x <= bx2; x++) {
            for (int z = tz - 3; z <= tz + 3; z++) {
                for (int y = arenaFloorY - 1; y <= arenaFloorY + 4; y++) {
                    setAir(world, x, y, z);
                }
            }
        }
        buildSkyTower(world);
        data.set("layout-version", LAYOUT_VERSION);
        data.set("elevator.x", elevatorX);
        data.set("elevator.z", elevatorZ);
        data.set("elevator.bottom-y", elevatorBottomY);
        data.set("elevator.top-y", elevatorTopY);
        saveData();
        getLogger().info("\u4e91\u7aef\u5854\u697c\u5df2\u5347\u7ea7\uff1a\u87ba\u65cb\u697c\u68af\u6539\u4e3a\u673a\u68b0\u52a8\u529b\u7535\u68af\u3002");
    }

    private void startElevatorTask() {
        if (elevatorTask != null) {
            elevatorTask.cancel();
            elevatorTask = null;
        }
        elevatorTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickElevator();
            }
        }, 20L, 10L);
    }

    @Override
    public void onDisable() {
        if (elevatorTask != null) {
            elevatorTask.cancel();
            elevatorTask = null;
        }
    }

    private void actionBar(Player p, String text) {
        try {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(text));
        } catch (Throwable ignored) {
        }
    }

    private void tickElevator() {
        if (!built) return;
        World w = Bukkit.getWorld(worldName);
        if (w == null) return;
        long now = System.currentTimeMillis();
        double cx = elevatorX + 0.5D;
        double cz = elevatorZ + 0.5D;
        for (Player p : w.getPlayers()) {
            UUID id = p.getUniqueId();
            Long cd = elevatorCooldown.get(id);
            if (cd != null && now - cd.longValue() < 3500L) {
                elevatorStand.remove(id);
                continue;
            }
            Location loc = p.getLocation();
            int by = loc.getBlockY();
            boolean atBottom = by == elevatorBottomY && Math.abs(loc.getX() - cx) <= 0.85D && Math.abs(loc.getZ() - cz) <= 0.85D;
            boolean atTop = by == elevatorTopY && Math.abs(loc.getX() - cx) <= 0.85D && Math.abs(loc.getZ() - cz) <= 0.85D;
            if (!atBottom && !atTop) {
                elevatorStand.remove(id);
                continue;
            }
            Integer t = elevatorStand.get(id);
            int nt = (t == null ? 0 : t.intValue()) + 10;
            if (nt >= 20) {
                elevatorStand.put(id, Integer.valueOf(0));
                useElevator(p, atBottom);
            } else {
                elevatorStand.put(id, Integer.valueOf(nt));
                actionBar(p, ChatColor.AQUA + "\u673a\u68b0\u7535\u68af\u542f\u52a8\u4e2d...");
            }
        }
    }

    private void useElevator(Player p) {
        if (p == null) return;
        boolean fromBottom = p.getLocation().getBlockY() <= elevatorBottomY + 5;
        useElevator(p, fromBottom);
    }

    private void useElevator(Player p, boolean fromBottom) {
        if (!built || p == null) return;
        long now = System.currentTimeMillis();
        Long last = elevatorCooldown.get(p.getUniqueId());
        if (last != null && now - last.longValue() < 3000L) return;
        World w = Bukkit.getWorld(worldName);
        if (w == null) return;
        Location dest;
        if (fromBottom) {
            dest = new Location(w, elevatorX + 3.5D, elevatorTopY, elevatorZ + 0.5D, p.getLocation().getYaw(), 0.0F);
        } else {
            dest = new Location(w, elevatorX - 3.5D, elevatorBottomY, elevatorZ + 0.5D, p.getLocation().getYaw(), 0.0F);
        }
        int bx = dest.getBlockX();
        int by = dest.getBlockY();
        int bz = dest.getBlockZ();
        if (!w.getBlockAt(bx, by - 1, bz).getType().isSolid()) {
            setBlock(w, bx, by - 1, bz, Material.SMOOTH_QUARTZ);
        }
        setAir(w, bx, by, bz);
        setAir(w, bx, by + 1, bz);
        setAir(w, bx, by + 2, bz);
        elevatorCooldown.put(p.getUniqueId(), Long.valueOf(now));
        elevatorStand.remove(p.getUniqueId());
        p.teleport(dest);
        try {
            p.playSound(dest, "block.beacon.activate", 1.0F, fromBottom ? 1.5F : 0.8F);
            p.playSound(dest, "block.piston.extend", 0.8F, 1.2F);
        } catch (Throwable ignored) {
        }
        p.sendTitle(fromBottom ? ChatColor.AQUA + "" + ChatColor.BOLD + "\u25b2 \u673a\u68b0\u7535\u68af \u00b7 \u4e0a\u5347" : ChatColor.AQUA + "" + ChatColor.BOLD + "\u25bc \u673a\u68b0\u7535\u68af \u00b7 \u4e0b\u964d",
                ChatColor.GRAY + "200 \u683c\u4e91\u7aef\u64c2\u53f0 \u00b7 \u9ad8\u901f\u5347\u964d\u5e73\u53f0", 5, 30, 8);
        actionBar(p, ChatColor.AQUA + "\u5df2\u62b5\u8fbe " + (fromBottom ? "\u4e91\u7aef PVP \u64c2\u53f0\u5c42" : "\u57ce\u9547\u5730\u9762\u5c42"));
        try {
            w.spawnParticle(Particle.END_ROD, dest.clone().add(0.0D, 1.0D, 0.0D), 24, 0.5D, 0.8D, 0.5D, 0.02D);
        } catch (Throwable ignored) {
        }
    }

    private void buildBridge(World world, int x1, int z1, int x2, int z2, int floorY, Material deck, Material rail) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(z2 - z1));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / (double) steps;
            int x = (int) Math.round(x1 + (x2 - x1) * t);
            int z = (int) Math.round(z1 + (z2 - z1) * t);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx != 0 && dz != 0) continue;
                    int bx = x + dx, bz = z + dz;
                    setBlock(world, bx, floorY, bz, deck);
                    setBlock(world, bx, floorY - 1, bz, Material.QUARTZ_PILLAR);
                    for (int y = floorY + 1; y <= floorY + 3; y++) {
                        setBlock(world, bx, y, bz, Material.AIR);
                    }
                }
            }
            setBlock(world, x, floorY + 3, z - 1, rail);
            setBlock(world, x, floorY + 3, z + 1, rail);
        }
    }

    private void buildArena(World world) {
        int floorY = arenaFloorY;
        int radius = MODE_RADIUS[3];
        Material[] floorMats = new Material[] {Material.SMOOTH_QUARTZ, Material.LIGHT_BLUE_CONCRETE, Material.CYAN_CONCRETE, Material.YELLOW_CONCRETE, Material.PURPLE_CONCRETE};
        Material[] ringMats = new Material[] {Material.RED_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.CYAN_CONCRETE, Material.ORANGE_CONCRETE, Material.MAGENTA_CONCRETE};
        buildRoundArena(world, arenaX, arenaZ, radius, floorY, floorMats[0], ringMats[0], Material.QUARTZ_PILLAR, Material.SEA_LANTERN);
        int style = 1;
        for (int m = 0; m < MODE_KEYS.length; m++) {
            if (m == 3) {
                continue;
            }
            int cx = arenaX + MODE_DX[m];
            int cz = arenaZ + MODE_DZ[m];
            buildRoundArena(world, cx, cz, MODE_RADIUS[m], floorY, floorMats[style], ringMats[style], Material.QUARTZ_PILLAR, Material.SEA_LANTERN);
            style++;
        }
        buildBridge(world, arenaX, arenaZ - radius + 1, arenaX, arenaZ + MODE_DZ[0] + MODE_RADIUS[0] - 1, floorY, Material.SMOOTH_QUARTZ, Material.RED_STAINED_GLASS);
        buildBridge(world, arenaX, arenaZ + radius - 1, arenaX, arenaZ + MODE_DZ[1] - MODE_RADIUS[1] + 1, floorY, Material.SMOOTH_QUARTZ, Material.CYAN_STAINED_GLASS);
        buildBridge(world, arenaX + radius - 1, arenaZ, arenaX + MODE_DX[2] - MODE_RADIUS[2] + 1, arenaZ, floorY, Material.SMOOTH_QUARTZ, Material.ORANGE_STAINED_GLASS);
        buildBridge(world, arenaX - radius + 1, arenaZ, arenaX + MODE_DX[4], arenaZ + MODE_DZ[4] + MODE_RADIUS[4] - 1, floorY, Material.SMOOTH_QUARTZ, Material.MAGENTA_STAINED_GLASS);
        buildBridge(world, arenaX, arenaZ - radius + 1, arenaX + MODE_DX[4], arenaZ + MODE_DZ[4] + MODE_RADIUS[4] - 1, floorY, Material.SMOOTH_QUARTZ, Material.MAGENTA_STAINED_GLASS);
    }

    private void buildRoundArena(World world, int cx, int cz, int radius, int floorY, Material base, Material accent, Material pillar, Material light) {
        for (int dx = -radius - 1; dx <= radius + 1; dx++) {
            for (int dz = -radius - 1; dz <= radius + 1; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > radius + 0.5D) continue;
                Material floor = base;
                if (d >= radius - 1.3D) {
                    floor = accent;
                } else if ((Math.abs(dx) == Math.abs(dz)) || (dx == 0 || dz == 0)) {
                    floor = Material.POLISHED_ANDESITE;
                } else if (((Math.abs(dx) + Math.abs(dz)) % 6) == 0) {
                    floor = accent;
                }
                int x = cx + dx, z = cz + dz;
                setBlock(world, x, floorY, z, floor);
                setBlock(world, x, floorY - 1, z, Material.DARK_PRISMARINE);
                setBlock(world, x, floorY - 2, z, Material.STONE);
                for (int y = floorY + 1; y <= floorY + 6; y++) {
                    setBlock(world, x, y, z, Material.AIR);
                }
                if (d >= radius - 0.8D) {
                    setBlock(world, x, floorY + 1, z, accent);
                }
            }
        }
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4.0D;
            int px = cx + (int) Math.round(Math.cos(ang) * (radius - 1));
            int pz = cz + (int) Math.round(Math.sin(ang) * (radius - 1));
            for (int y = floorY + 1; y <= floorY + 5; y++) {
                setBlock(world, px, y, pz, pillar);
            }
            setBlock(world, px, floorY + 6, pz, light);
            setBlock(world, px + 1, floorY + 5, pz, accent);
            setBlock(world, px - 1, floorY + 5, pz, accent);
            setBlock(world, px, floorY + 5, pz + 1, accent);
            setBlock(world, px, floorY + 5, pz - 1, accent);
        }
        for (int i = 0; i < 4; i++) {
            double ang = i * Math.PI / 2.0D;
            int lx = cx + (int) Math.round(Math.cos(ang) * (radius / 2));
            int lz = cz + (int) Math.round(Math.sin(ang) * (radius / 2));
            setBlock(world, lx, floorY, lz, light);
        }
    }

    private void writeArenaData() {
        data.set("arena.x", arenaX);
        data.set("arena.z", arenaZ);
        data.set("arena.floor-y", arenaFloorY);
        data.set("arena.walk-y", arenaWalkY);
        data.set("arena.radius", ARENA_TOTAL_RADIUS);
        int mainR = MODE_RADIUS[3];
        data.set("red.x", arenaX - (mainR - 3));
        data.set("red.y", arenaWalkY);
        data.set("red.z", arenaZ);
        data.set("blue.x", arenaX + (mainR - 3));
        data.set("blue.y", arenaWalkY);
        data.set("blue.z", arenaZ);
        for (int i = 0; i < MODE_KEYS.length; i++) {
            String p = "arena.mode." + MODE_KEYS[i] + ".";
            int cx = arenaX + MODE_DX[i];
            int cz = arenaZ + MODE_DZ[i];
            int r = MODE_RADIUS[i];
            data.set(p + "x", cx);
            data.set(p + "z", cz);
            data.set(p + "floor-y", arenaFloorY);
            data.set(p + "walk-y", arenaWalkY);
            data.set(p + "radius", r);
            data.set(p + "red.x", cx - (r - 3));
            data.set(p + "red.y", arenaWalkY);
            data.set(p + "red.z", cz);
            data.set(p + "blue.x", cx + (r - 3));
            data.set(p + "blue.y", arenaWalkY);
            data.set(p + "blue.z", cz);
        }
    }

    private void writeHouseData(World world, String[] oldOwners) {
        data.set("houses", null);
        for (int i = 0; i < HOUSE_OFFSETS.length; i++) {
            int hx = centerX + HOUSE_OFFSETS[i][0];
            int hz = centerZ + HOUSE_OFFSETS[i][1];
            String owner = "";
            String ownerName = "";
            if (oldOwners != null && i < oldOwners.length && oldOwners[i] != null && oldOwners[i].contains("\n")) {
                String[] parts = oldOwners[i].split("\n", 2);
                owner = parts[0];
                ownerName = parts.length > 1 ? parts[1] : "";
            }
            data.set("houses." + i + ".name", HOUSE_NAMES[i]);
            data.set("houses." + i + ".x1", hx - 4);
            data.set("houses." + i + ".x2", hx + 4);
            data.set("houses." + i + ".y1", baseY);
            data.set("houses." + i + ".y2", baseY + 8);
            data.set("houses." + i + ".z1", hz - 4);
            data.set("houses." + i + ".z2", hz + 4);
            data.set("houses." + i + ".cx", hx);
            data.set("houses." + i + ".cz", hz);
            data.set("houses." + i + ".price", HOUSE_PRICES[i]);
            data.set("houses." + i + ".owner", owner);
            data.set("houses." + i + ".owner-name", ownerName);
        }
    }

    private void upgradeTownV4(World world) {
        for (int i = 0; i < HOUSE_OFFSETS.length; i++) {
            int dx = HOUSE_OFFSETS[i][0];
            int dz = HOUSE_OFFSETS[i][1];
            int hx = centerX + dx;
            int hz = centerZ + dz;
            boolean doorOnX = Math.abs(dx) > Math.abs(dz) || (Math.abs(dx) == Math.abs(dz) && (i % 2 == 0));
            int doorX = hx, doorZ = hz;
            if (doorOnX) {
                doorX = dx > 0 ? hx - 4 : hx + 4;
                int innerX = doorX + (dx > 0 ? -1 : 1);
                if (world.getBlockAt(innerX, baseY + 1, doorZ).getType() == Material.LANTERN) {
                    setBlock(world, innerX, baseY + 1, doorZ, Material.AIR);
                }
            } else {
                doorZ = dz > 0 ? hz - 4 : hz + 4;
                int innerZ = doorZ + (dz > 0 ? -1 : 1);
                if (world.getBlockAt(doorX, baseY + 1, innerZ).getType() == Material.LANTERN) {
                    setBlock(world, doorX, baseY + 1, innerZ, Material.AIR);
                }
            }
            setBlock(world, doorX, baseY + 1, doorZ, Material.AIR);
            setBlock(world, doorX, baseY + 2, doorZ, Material.AIR);
            setBlock(world, doorX, baseY + 3, doorZ, Material.LANTERN);
        }
        for (org.bukkit.entity.Entity ent : world.getEntities()) {
            if (ent instanceof org.bukkit.entity.LivingEntity && ent.getScoreboardTags().contains(NPC_TAG)) {
                try {
                    ((org.bukkit.entity.LivingEntity) ent).setAI(true);
                } catch (Throwable ignored) {
                }
            }
        }
        data.set("layout-version", LAYOUT_VERSION);
        saveData();
    }

    private void startNpcTask() {
        Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    for (World w : Bukkit.getWorlds()) {
                        for (org.bukkit.entity.Entity ent : w.getEntities()) {
                            if (ent == null || !ent.getScoreboardTags().contains(NPC_TAG)) continue;
                            if (ent instanceof org.bukkit.entity.LivingEntity) {
                                try {
                                    if (!((org.bukkit.entity.LivingEntity) ent).hasAI()
                                            || (ent instanceof org.bukkit.entity.Mob && !((org.bukkit.entity.Mob) ent).isAware())) {
                                        ((org.bukkit.entity.LivingEntity) ent).setAI(true);
                                        if (ent instanceof org.bukkit.entity.Mob) ((org.bukkit.entity.Mob) ent).setAware(true);
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }, 40L, 60L);
    }

    private void buildNpcs(World world) {
        int[][] spots = new int[][] {
                {8, 8}, {-8, 8}, {8, -8}, {-8, -8}, {13, 0}, {-13, 0}, {0, 13}, {0, -13},
                {17, 0}, {-17, 0}, {0, 17}, {0, -17},
                {townHalf - 8, 3}, {-townHalf + 8, -3},
                {-3, -townHalf + 8}, {3, townHalf - 8}
        };
        String[] names = new String[] {
                "\u56fe\u4e66\u7ba1\u7406\u5458\u00b7\u827e\u7433", "\u5c60\u592b\u00b7\u5df4\u514b", "\u519c\u592b\u00b7\u6c49\u65af", "\u94c1\u5320\u00b7\u6258\u9a6c\u65af",
                "\u5236\u56fe\u5e08\u00b7\u8def\u6613", "\u7267\u5e08\u00b7\u7c73\u8389", "\u5e72\u6d3b\u4eba\u00b7\u5c0f\u6ee1", "\u7bad\u7bad\u624b\u00b7\u963f\u5c14\u6cd5",
                "\u6e14\u6c11\u00b7\u8001\u6d77", "\u77f3\u5320\u00b7\u5e03\u9c81", "\u76ae\u9769\u5de5\u00b7\u7f8e\u7433", "\u6751\u6c11\u00b7\u5927\u725b",
                "\u7ecf\u5546\u00b7\u963f\u798f", "\u673a\u5668\u5e08\u5b50\u00b7\u7ea2\u77f3", "\u82b1\u519c\u00b7\u82b3\u82b3", "\u7267\u6c11\u00b7\u767d\u4e91"
        };
        String[] profs = new String[] {
                "LIBRARIAN", "BUTCHER", "FARMER", "WEAPONSMITH", "CARTOGRAPHER", "SHEPHERD", "FARMER", "FLETCHER",
                "FISHERMAN", "MASON", "LEATHERWORKER", "NITWIT", "CLERIC", "TOOLSMITH", "FARMER", "SHEPHERD"
        };
        for (int i = 0; i < spots.length; i++) {
            int x = centerX + spots[i][0];
            int z = centerZ + spots[i][1];
            Location loc = new Location(world, x + 0.5D, baseY, z + 0.5D);
            if (!world.getBlockAt(x, baseY, z).getType().isAir()) {
                continue;
            }
            try {
                Villager v = (Villager) world.spawnEntity(loc, EntityType.VILLAGER);
                v.setCustomName(ChatColor.GREEN + names[i]);
                v.setCustomNameVisible(true);
                v.setAI(true);
                v.setInvulnerable(true);
                v.setPersistent(true);
                v.setCollidable(false);
                v.addScoreboardTag(NPC_TAG);
                applyProfession(v, profs[i]);
            } catch (Throwable ex) {
                getLogger().warning("\u6751\u6c11\u751f\u6210\u5931\u8d25 (" + x + "," + baseY + "," + z + "): " + ex);
            }
        }
        int[][] guards = new int[][] {{centerX + 4, centerZ + 4}, {centerX - 4, centerZ + 4}, {centerX + 4, centerZ - 4}, {centerX - 4, centerZ - 4}};
        for (int i = 0; i < guards.length; i++) {
            try {
                IronGolem g = (IronGolem) world.spawnEntity(new Location(world, guards[i][0] + 0.5D, baseY, guards[i][1] + 0.5D), EntityType.IRON_GOLEM);
                g.setCustomName(ChatColor.AQUA + "\u57ce\u9547\u5b88\u536b");
                g.setCustomNameVisible(true);
                g.setAI(true);
                g.setInvulnerable(true);
                g.setPersistent(true);
                g.setCollidable(false);
                g.addScoreboardTag(NPC_TAG);
            } catch (Throwable ex) {
                getLogger().warning("\u94c1\u5080\u5121\u751f\u6210\u5931\u8d25: " + ex);
            }
        }
    }

    private void applyProfession(Villager v, String name) {
        try {
            Class<?> pc = Class.forName("org.bukkit.entity.Villager$Profession");
            Object prof = null;
            if (pc.isEnum()) {
                for (Object o : pc.getEnumConstants()) {
                    if (((Enum<?>) o).name().equalsIgnoreCase(name)) {
                        prof = o;
                        break;
                    }
                }
            } else {
                try {
                    Field f = pc.getField(name);
                    prof = f.get(null);
                } catch (Throwable ignored) {
                }
            }
            if (prof != null) {
                Method m = v.getClass().getMethod("setProfession", pc);
                m.invoke(v, prof);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean isInTown(int x, int z) {
        return Math.abs(x - centerX) <= townHalf && Math.abs(z - centerZ) <= townHalf;
    }

    private boolean isInArena(int x, int z) {
        int dx = x - arenaX;
        int dz = z - arenaZ;
        return dx * dx + dz * dz <= (arenaRadius + 3) * (arenaRadius + 3);
    }

    private boolean isOnSkyTowerOrBridge(int x, int z) {
        int dx = x - towerX;
        int dz = z - towerZ;
        if (dx * dx + dz * dz <= 49) return true;
        return x >= towerX && x <= arenaX - 14 && Math.abs(z - centerZ) <= 4;
    }

    private boolean isProtected(int x, int z) {
        return isInTown(x, z) || isInArena(x, z) || isOnSkyTowerOrBridge(x, z);
    }

    private Integer houseAt(int x, int z) {
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) return null;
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
        if (idx == null) return false;
        String owner = data.getString("houses." + idx + ".owner", "");
        return owner != null && owner.equals(p.getUniqueId().toString());
    }

    private void deny(Player p, String msg) {
        long now = System.currentTimeMillis();
        Long last = denyCooldown.get(p.getUniqueId());
        if (last != null && now - last.longValue() < 2500L) return;
        denyCooldown.put(p.getUniqueId(), Long.valueOf(now));
        p.sendMessage(ChatColor.RED + "\u26a0 " + msg);
    }

    private boolean canEdit(Player p, Block block) {
        if (p == null || block == null) return true;
        if (!isProtected(block.getX(), block.getZ())) return true;
        if (isOwnerAt(p, block.getX(), block.getZ())) return true;
        deny(p, "\u57ce\u9547\u4fdd\u62a4\u533a\u5185\u53ea\u6709\u5728\u81ea\u5df1\u8d2d\u4e70\u7684\u623f\u5c4b\u91cc\u624d\u80fd\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757\u3002");
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!built) return;
        if (!canEdit(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!built) return;
        if (!canEdit(e.getPlayer(), e.getBlockPlaced())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (!built) return;
        if (!canEdit(e.getPlayer(), e.getBlockClicked())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (!built) return;
        if (!canEdit(e.getPlayer(), e.getBlockClicked())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (built && isProtected(e.getBlock().getX(), e.getBlock().getZ())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (!built) return;
        Location loc = e.getLocation();
        if (isProtected(loc.getBlockX(), loc.getBlockZ())) {
            e.blockList().clear();
            return;
        }
        e.blockList().removeIf(b -> isProtected(b.getX(), b.getZ()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!built) return;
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
        if (!built) return;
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
        if (built && isProtected(e.getBlock().getX(), e.getBlock().getZ())) e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (!built || e.getClickedBlock() == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b.getType() == Material.TARGET) {
            int dx = b.getX() - elevatorX;
            int dz = b.getZ() - elevatorZ;
            if (Math.abs(dx) <= towerRadius + 1 && Math.abs(dz) <= towerRadius + 1 && b.getY() >= baseY && b.getY() <= elevatorTopY + 2) {
                e.setCancelled(true);
                useElevator(e.getPlayer());
                return;
            }
        }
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

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        elevatorStand.remove(id);
        elevatorCooldown.remove(id);
        denyCooldown.remove(id);
        pendingHouse.remove(id);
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
        p.teleport(new Location(w, arenaX + 0.5D, arenaWalkY, arenaZ + 0.5D));
        p.sendMessage(ChatColor.AQUA + "\u5df2\u4f20\u9001\u5230 200 \u683c\u4e91\u7aef\u591a\u64c2\u53f0 PVP \u7ade\u6280\u573a\u3002");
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
            if (lore != null) meta.setLore(lore);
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
        inv.setItem(4, named(new ItemStack(Material.GRASS_BLOCK), ChatColor.GREEN + "" + ChatColor.BOLD + "PythonMC \u5927\u57ce\u9547",
                java.util.Arrays.asList(ChatColor.GRAY + "\u51fa\u751f\u70b9\u5373\u57ce\u9547\u4e2d\u5fc3\uff0c\u56db\u5ea7\u57ce\u95e8\u4e0e\u57ce\u5899\u73af\u7ed5\u3002",
                        ChatColor.GRAY + "\u57ce\u9547\u8303\u56f4\uff1a" + ChatColor.AQUA + (townHalf * 2 + 1) + " \u00d7 " + (townHalf * 2 + 1) + " \u683c",
                        ChatColor.GRAY + "\u623f\u5c4b\u5df2\u8d2d\u4e70\uff1a" + ChatColor.YELLOW + owned + " / " + HOUSE_OFFSETS.length,
                        ChatColor.GRAY + "\u57ce\u9547\u4e2d\u5fc3\uff1a" + ChatColor.AQUA + centerX + ", " + baseY + ", " + centerZ,
                        ChatColor.LIGHT_PURPLE + "200 \u683c\u4e91\u7aef PVP \u7ade\u6280\u573a\uff1a5 \u5ea7\u72ec\u7acb\u64c2\u53f0")));
        inv.setItem(20, named(new ItemStack(Material.BRICKS), ChatColor.GOLD + "" + ChatColor.BOLD + "\u623f\u5c4b\u5e02\u573a",
                java.util.Arrays.asList(ChatColor.GRAY + "\u70b9\u51fb\u67e5\u770b\u53ef\u8d2d\u4e70\u7684 " + HOUSE_OFFSETS.length + " \u5957\u623f\u5c4b", ChatColor.GRAY + "\u4ef7\u683c 500 ~ " + HOUSE_PRICES[HOUSE_PRICES.length - 1] + " \u91d1\u5e01")));
        inv.setItem(22, named(new ItemStack(Material.RED_BED), ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "\u6211\u7684\u623f\u5c4b",
                java.util.Arrays.asList(ChatColor.GRAY + "\u67e5\u770b\u5e76\u4f20\u9001\u5230\u81ea\u5df1\u7684\u5bb6")));
        inv.setItem(24, named(new ItemStack(Material.COMPASS), ChatColor.AQUA + "" + ChatColor.BOLD + "\u56de\u5230\u57ce\u9547\u4e2d\u5fc3",
                java.util.Arrays.asList(ChatColor.GRAY + "\u4f20\u9001\u5230\u51fa\u751f\u70b9")));
        inv.setItem(30, named(new ItemStack(Material.IRON_SWORD), ChatColor.RED + "" + ChatColor.BOLD + "\u524d\u5f80\u4e91\u7aef PVP \u7ade\u6280\u573a",
                java.util.Arrays.asList(ChatColor.GRAY + "\u4f20\u9001\u5230\u57ce\u9547\u4e1c\u95e8\u5916\u901a\u5929\u5854\u9876\u7aef\u7684 5 \u5ea7\u64c2\u53f0",
                        ChatColor.GRAY + "\u4e1c\u95e8\u5916\u673a\u68b0\u7535\u68af\u76f4\u8fbe 200 \u683c\u9876\u5c42\uff0c\u4e5f\u53ef\u5728\u7535\u68af\u5185\u7ad9 1 \u79d2\u81ea\u52a8\u5347\u964d",
                        ChatColor.GRAY + "\u4e3b\u64c2\u53f0\u30011v1\u30013v3\u30015v5\u3001\u4eba\u673a\u8bad\u7ec3\u573a")));
        inv.setItem(32, named(new ItemStack(Material.PAPER), ChatColor.YELLOW + "" + ChatColor.BOLD + "\u57ce\u9547\u89c4\u5219",
                java.util.Arrays.asList(ChatColor.GRAY + "\u2022 \u57ce\u9547\u4e2d\u9664\u81ea\u5df1\u8d2d\u4e70\u7684\u623f\u5c4b\u5916\uff0c\u7981\u6b62\u653e\u7f6e\u548c\u6316\u6398\u65b9\u5757",
                        ChatColor.GRAY + "\u2022 \u623f\u5c4b\u8d2d\u4e70\u540e\u6c38\u4e45\u5c5e\u4e8e\u4f60\uff0c\u53ef\u5728\u5185\u91cc\u9762\u81ea\u7531\u5efa\u9020",
                        ChatColor.GRAY + "\u2022 \u57ce\u9547\u4e0e\u4e91\u7aef\u7ade\u6280\u573a\u7981\u6b62\u7206\u70b8\u548c\u706b\u707e")));
        inv.setItem(49, named(new ItemStack(Material.BARRIER), ChatColor.RED + "\u5173\u95ed", null));
        PyMCMenu.open(p, inv);
    }

    private int countOwned(Player p) {
        int c = 0;
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) return 0;
        for (String k : sec.getKeys(false)) {
            String o = sec.getString(k + ".owner", "");
            if (o != null && o.equals(p.getUniqueId().toString())) c++;
        }
        return c;
    }

    private Integer firstOwned(Player p) {
        ConfigurationSection sec = data.getConfigurationSection("houses");
        if (sec == null) return null;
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
        for (int i = 0; i < HOUSE_OFFSETS.length; i++) {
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
        PyMCMenu.open(p, inv);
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
        PyMCMenu.open(p, inv);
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
        PyMCMenu.open(p, inv);
    }

    private double balance(Player p) {
        try {
            Object eco = Bukkit.getPluginManager().getPlugin("PythonMCEconomy");
            if (eco == null) return 0.0D;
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
            if (eco == null) return false;
            Method m = eco.getClass().getMethod("apiWithdraw", UUID.class, double.class);
            Object res = m.invoke(eco, p.getUniqueId(), Double.valueOf(amount));
            return res instanceof Boolean && ((Boolean) res).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String formatMoney(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.001D) return String.valueOf((long) Math.rint(v));
        return String.format(java.util.Locale.US, "%.2f", v);
    }

    @EventHandler
    public void onClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top == null || !(PyMCMenu.get(e) instanceof TownHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        TownHolder holder = (TownHolder) PyMCMenu.get(e);
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) return;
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
                if (slot == 24) teleportSpawn(p);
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
