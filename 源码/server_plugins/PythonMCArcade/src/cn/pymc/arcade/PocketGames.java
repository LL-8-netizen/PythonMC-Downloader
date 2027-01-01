package cn.pymc.arcade;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

/** 三个纯 GUI 小游戏：2048、像素小鸟、记忆节奏。 */
public class PocketGames {
    public static class GuiHolder implements InventoryHolder {
        public Inventory inv;
        public String kind;
        public UUID owner;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static class S2048 {
        int[][] a = new int[4][4];
        int score = 0;
    }

    private static class SFlappy {
        int birdRow = 1;
        int pipeCol = 8;
        int gapRow = 1;
        int score = 0;
        int tick = 0;
        GuiHolder holder;
        BukkitTask task;
    }

    private static class SSimon {
        List<Integer> seq = new ArrayList<Integer>();
        int level = 1;
        int input = 0;
        boolean showing = false;
        GuiHolder holder;
        BukkitTask task;
    }

    private final PythonMCArcade plugin;
    private final Random random = new Random();
    private final Map<UUID, S2048> games2048 = new HashMap<UUID, S2048>();
    private final Map<UUID, SFlappy> gamesFlappy = new HashMap<UUID, SFlappy>();
    private final Map<UUID, SSimon> gamesSimon = new HashMap<UUID, SSimon>();

    private static final int[] SIMON_SLOTS = new int[] {10, 12, 14, 16};
    private static final String[] SIMON_NAMES = new String[] {"红", "黄", "蓝", "绿"};
    private static final Material[] SIMON_MATS = new Material[] {
            Material.RED_WOOL, Material.YELLOW_WOOL, Material.LIGHT_BLUE_WOOL, Material.LIME_WOOL};
    private static final Material[] SIMON_GLASS = new Material[] {
            Material.RED_STAINED_GLASS_PANE, Material.YELLOW_STAINED_GLASS_PANE,
            Material.LIGHT_BLUE_STAINED_GLASS_PANE, Material.LIME_STAINED_GLASS_PANE};

    public PocketGames(PythonMCArcade plugin) {
        this.plugin = plugin;
    }

    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m, 1);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null && lore.length > 0) {
                meta.setLore(Arrays.asList(lore));
            }
            it.setItemMeta(meta);
        }
        return it;
    }

    private ItemStack pane(Material m) {
        return item(m, " ");
    }

    public void open(final Player p, ArcadeType type) {
        cleanup(p.getUniqueId());
        if (type == ArcadeType.POCKET_2048) {
            S2048 st = new S2048();
            addTile(st);
            addTile(st);
            games2048.put(p.getUniqueId(), st);
            GuiHolder h = new GuiHolder();
            h.kind = "2048";
            h.owner = p.getUniqueId();
            h.inv = Bukkit.createInventory(h, 54, ChatColor.DARK_AQUA + "小游戏 · 2048");
            render2048(h, st);
            p.openInventory(h.inv);
        } else if (type == ArcadeType.POCKET_FLAPPY) {
            final SFlappy st = new SFlappy();
            final UUID id = p.getUniqueId();
            GuiHolder h = new GuiHolder();
            h.kind = "flappy";
            h.owner = id;
            h.inv = Bukkit.createInventory(h, 27, ChatColor.DARK_AQUA + "小游戏 · 像素小鸟");
            st.holder = h;
            gamesFlappy.put(id, st);
            renderFlappy(st);
            p.openInventory(h.inv);
            st.task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
                @Override
                public void run() {
                    Player pl = Bukkit.getPlayer(id);
                    if (pl == null || st.holder.inv == null || !(pl.getOpenInventory().getTopInventory().getHolder() instanceof GuiHolder)
                            || pl.getOpenInventory().getTopInventory().getHolder() != st.holder) {
                        stopFlappy(id);
                        return;
                    }
                    tickFlappy(pl, st);
                }
            }, 3L, 3L);
        } else if (type == ArcadeType.POCKET_SIMON) {
            SSimon st = new SSimon();
            GuiHolder h = new GuiHolder();
            h.kind = "simon";
            h.owner = p.getUniqueId();
            h.inv = Bukkit.createInventory(h, 27, ChatColor.DARK_AQUA + "小游戏 · 记忆节奏");
            st.holder = h;
            gamesSimon.put(p.getUniqueId(), st);
            renderSimon(st);
            p.openInventory(h.inv);
            st.seq.add(random.nextInt(4));
            startSimonShow(p, st);
        }
    }

    public boolean handleClick(Player p, InventoryClickEvent e, GuiHolder h) {
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= h.inv.getSize()) {
            return true;
        }
        if ("2048".equals(h.kind)) {
            click2048(p, raw);
        } else if ("flappy".equals(h.kind)) {
            SFlappy st = gamesFlappy.get(p.getUniqueId());
            if (st == null) {
                p.closeInventory();
                return true;
            }
            if (raw == 26) {
                p.closeInventory();
            } else if (raw == 22) {
                st.birdRow = Math.max(0, st.birdRow - 1);
                p.playSound(p.getLocation(), Sound.ENTITY_BAT_TAKEOFF, 0.6f, 1.4f);
                renderFlappy(st);
            }
        } else if ("simon".equals(h.kind)) {
            SSimon st = gamesSimon.get(p.getUniqueId());
            if (st == null) {
                p.closeInventory();
                return true;
            }
            if (raw == 26) {
                p.closeInventory();
                return true;
            }
            if (st.showing) {
                return true;
            }
            int color = -1;
            for (int i = 0; i < SIMON_SLOTS.length; i++) {
                if (SIMON_SLOTS[i] == raw) {
                    color = i;
                    break;
                }
            }
            if (color < 0) {
                return true;
            }
            clickSimon(p, st, color);
        }
        return true;
    }

    public boolean handleClose(InventoryCloseEvent e, GuiHolder h) {
        UUID id = h.owner;
        if (id == null) {
            return true;
        }
        if ("flappy".equals(h.kind)) {
            stopFlappy(id);
        } else if ("simon".equals(h.kind)) {
            stopSimon(id);
        } else if ("2048".equals(h.kind)) {
            games2048.remove(id);
        }
        return true;
    }

    public void cleanup(UUID id) {
        stopFlappy(id);
        stopSimon(id);
        games2048.remove(id);
    }

    // ------------------------------------------------------------ 2048
    private void addTile(S2048 st) {
        List<int[]> empty = new ArrayList<int[]>();
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                if (st.a[r][c] == 0) {
                    empty.add(new int[] {r, c});
                }
            }
        }
        if (empty.isEmpty()) {
            return;
        }
        int[] pos = empty.get(random.nextInt(empty.size()));
        st.a[pos[0]][pos[1]] = random.nextInt(10) == 0 ? 4 : 2;
    }

    private int[] compressLine(int[] line) {
        int[] out = new int[4];
        int idx = 0;
        for (int v : line) {
            if (v != 0) {
                out[idx++] = v;
            }
        }
        return out;
    }

    private int[] mergeLine(int[] in) {
        int[] l = compressLine(in);
        int[] out = new int[4];
        int i = 0;
        int j = 0;
        while (i < 4) {
            if (i + 1 < 4 && l[i] != 0 && l[i] == l[i + 1]) {
                out[j++] = l[i] * 2;
                i += 2;
            } else {
                if (l[i] != 0) {
                    out[j++] = l[i];
                }
                i++;
            }
        }
        return out;
    }

    private boolean slide2048(S2048 st, int dir) {
        int[][] old = new int[4][4];
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                old[r][c] = st.a[r][c];
            }
        }
        if (dir == 0 || dir == 3) {
            for (int r = 0; r < 4; r++) {
                int[] line = new int[4];
                for (int c = 0; c < 4; c++) {
                    line[c] = st.a[r][dir == 0 ? c : 3 - c];
                }
                int[] merged = mergeLine(line);
                for (int c = 0; c < 4; c++) {
                    st.a[r][c] = merged[dir == 0 ? c : 3 - c];
                }
            }
        } else {
            for (int c = 0; c < 4; c++) {
                int[] line = new int[4];
                for (int r = 0; r < 4; r++) {
                    line[r] = st.a[dir == 2 ? r : 3 - r][c];
                }
                int[] merged = mergeLine(line);
                for (int r = 0; r < 4; r++) {
                    st.a[r][c] = merged[dir == 2 ? r : 3 - r];
                }
            }
        }
        boolean moved = false;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                if (st.a[r][c] != old[r][c]) {
                    moved = true;
                }
            }
        }
        return moved;
    }

    private boolean canMove2048(S2048 st) {
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                if (st.a[r][c] == 0) {
                    return true;
                }
                if (r + 1 < 4 && st.a[r][c] == st.a[r + 1][c]) {
                    return true;
                }
                if (c + 1 < 4 && st.a[r][c] == st.a[r][c + 1]) {
                    return true;
                }
            }
        }
        return false;
    }

    private Material tileMaterial(int v) {
        switch (v) {
            case 0: return Material.BLACK_STAINED_GLASS_PANE;
            case 2: return Material.WHITE_STAINED_GLASS_PANE;
            case 4: return Material.ORANGE_STAINED_GLASS_PANE;
            case 8: return Material.YELLOW_STAINED_GLASS_PANE;
            case 16: return Material.GOLD_BLOCK;
            case 32: return Material.ORANGE_CONCRETE;
            case 64: return Material.RED_CONCRETE;
            case 128: return Material.BLUE_CONCRETE;
            case 256: return Material.PURPLE_CONCRETE;
            case 512: return Material.MAGENTA_CONCRETE;
            case 1024: return Material.LIME_CONCRETE;
            default: return Material.EMERALD_BLOCK;
        }
    }

    private void render2048(GuiHolder h, S2048 st) {
        ItemStack bg = pane(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 54; i++) {
            h.inv.setItem(i, bg);
        }
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                int v = st.a[r][c];
                h.inv.setItem(10 + r * 9 + c, item(tileMaterial(v), (v == 0 ? ChatColor.DARK_GRAY + "·" : ChatColor.GOLD + "" + ChatColor.BOLD + v),
                        ChatColor.GRAY + "合并相同数字，目标 2048"));
            }
        }
        h.inv.setItem(45, item(Material.ARROW, ChatColor.YELLOW + "" + ChatColor.BOLD + "← 左移", ChatColor.GRAY + "点击滑动整个棋盘"));
        h.inv.setItem(47, item(Material.ARROW, ChatColor.YELLOW + "" + ChatColor.BOLD + "↑ 上移", ChatColor.GRAY + "点击滑动整个棋盘"));
        h.inv.setItem(49, item(Material.BARRIER, ChatColor.RED + "关闭游戏", ChatColor.GRAY + "当前得分会被放弃"));
        h.inv.setItem(51, item(Material.ARROW, ChatColor.YELLOW + "" + ChatColor.BOLD + "↓ 下移", ChatColor.GRAY + "点击滑动整个棋盘"));
        h.inv.setItem(53, item(Material.ARROW, ChatColor.YELLOW + "" + ChatColor.BOLD + "→ 右移", ChatColor.GRAY + "点击滑动整个棋盘"));
    }

    private void click2048(Player p, int raw) {
        S2048 st = games2048.get(p.getUniqueId());
        if (st == null) {
            p.closeInventory();
            return;
        }
        if (raw == 49) {
            p.closeInventory();
            return;
        }
        int dir = -1;
        if (raw == 45) dir = 0;
        else if (raw == 47) dir = 2;
        else if (raw == 51) dir = 3;
        else if (raw == 53) dir = 1;
        if (dir < 0) {
            return;
        }
        boolean moved = slide2048(st, dir);
        if (moved) {
            addTile(st);
            p.playSound(p.getLocation(), Sound.BLOCK_SLIME_BLOCK_PLACE, 0.6f, 1.2f);
            boolean win = false;
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 4; c++) {
                    if (st.a[r][c] >= 2048) {
                        win = true;
                    }
                }
            }
            if (win) {
                plugin.rewardPlayer(p, 80.0, "2048 合成 2048");
                p.closeInventory();
                return;
            }
            if (!canMove2048(st)) {
                plugin.msg(p, ChatColor.RED + "2048 无路可走，游戏结束！");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
                p.closeInventory();
                return;
            }
        }
        render2048((GuiHolder) p.getOpenInventory().getTopInventory().getHolder(), st);
    }

    // ------------------------------------------------------------ Flappy
    private void renderFlappy(SFlappy st) {
        Inventory inv = st.holder.inv;
        ItemStack bg = pane(Material.LIGHT_GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, bg);
        }
        for (int row = 0; row < 3; row++) {
            int slot = row * 9 + st.pipeCol;
            if (row == st.gapRow) {
                inv.setItem(slot, pane(Material.BLACK_STAINED_GLASS_PANE));
            } else {
                inv.setItem(slot, item(Material.GREEN_STAINED_GLASS_PANE, ChatColor.GREEN + "▌管道", ChatColor.GRAY + "别撞上"));
            }
        }
        inv.setItem(st.birdRow * 9 + 2, item(Material.FEATHER, ChatColor.YELLOW + "" + ChatColor.BOLD + "小鸟", ChatColor.GRAY + "这里就是你的小鸟"));
        inv.setItem(22, item(Material.FEATHER, ChatColor.YELLOW + "" + ChatColor.BOLD + "点击扇翅膀", ChatColor.GRAY + "让小鸟往上飞一格"));
        inv.setItem(26, item(Material.BARRIER, ChatColor.RED + "关闭游戏"));
        inv.setItem(4, item(Material.NAME_TAG, ChatColor.GOLD + "得分：" + st.score + " / 6", ChatColor.GRAY + "穿过 6 格管道获胜"));
    }

    private void tickFlappy(Player p, SFlappy st) {
        st.tick++;
        if (st.tick % 4 == 0) {
            if (st.birdRow < 2) {
                st.birdRow++;
            } else {
                failFlappy(p, "小鸟掉下去了！");
                return;
            }
        }
        if (st.tick % 2 == 0) {
            st.pipeCol--;
            if (st.pipeCol < 2) {
                st.score++;
                if (st.score >= 6) {
                    plugin.rewardPlayer(p, 60.0, "像素小鸟穿过 6 格管道");
                    p.closeInventory();
                    return;
                }
                st.pipeCol = 8;
                st.gapRow = random.nextInt(3);
            }
            if (st.pipeCol == 2 && st.gapRow != st.birdRow) {
                failFlappy(p, "撞到管道了！");
                return;
            }
        }
        renderFlappy(st);
    }

    private void failFlappy(Player p, String why) {
        plugin.msg(p, ChatColor.RED + "像素小鸟：" + why + "本局得分 " + (gamesFlappy.containsKey(p.getUniqueId()) ? gamesFlappy.get(p.getUniqueId()).score : 0));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
        p.closeInventory();
    }

    private void stopFlappy(UUID id) {
        SFlappy st = gamesFlappy.remove(id);
        if (st != null && st.task != null) {
            st.task.cancel();
        }
    }

    // ------------------------------------------------------------ Simon
    private void renderSimon(SSimon st) {
        Inventory inv = st.holder.inv;
        ItemStack bg = pane(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, bg);
        }
        for (int i = 0; i < 4; i++) {
            inv.setItem(SIMON_SLOTS[i], item(SIMON_MATS[i], ChatColor.BOLD + SIMON_NAMES[i], ChatColor.GRAY + "点击输入颜色顺序"));
        }
        inv.setItem(4, item(Material.NOTE_BLOCK, ChatColor.GOLD + "第 " + st.level + " / 5 关", ChatColor.GRAY + "记住闪烁顺序，然后按出来"));
        inv.setItem(22, item(Material.CLOCK, ChatColor.AQUA + "看提示顺序", ChatColor.GRAY + "闪烁结束后再点击"));
        inv.setItem(26, item(Material.BARRIER, ChatColor.RED + "关闭游戏"));
    }

    private void startSimonShow(final Player p, final SSimon st) {
        stopSimonTaskOnly(st);
        renderSimon(st);
        st.showing = true;
        st.input = 0;
        final int total = st.seq.size() * 2;
        st.task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            int step = 0;
            @Override
            public void run() {
                if (gamesSimon.get(p.getUniqueId()) != st || step >= total) {
                    if (gamesSimon.get(p.getUniqueId()) == st) {
                        for (int i = 0; i < 4; i++) {
                            st.holder.inv.setItem(SIMON_SLOTS[i], item(SIMON_MATS[i], ChatColor.BOLD + SIMON_NAMES[i], ChatColor.GRAY + "点击输入颜色顺序"));
                        }
                        st.showing = false;
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.5f);
                    }
                    stopSimonTaskOnly(st);
                    return;
                }
                int idx = step / 2;
                int color = st.seq.get(idx);
                if (step % 2 == 0) {
                    st.holder.inv.setItem(SIMON_SLOTS[color], item(Material.GLOWSTONE, ChatColor.YELLOW + "" + ChatColor.BOLD + "✦ " + SIMON_NAMES[color] + " ✦"));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f, 1.0f + color * 0.2f);
                } else {
                    st.holder.inv.setItem(SIMON_SLOTS[color], item(SIMON_MATS[color], ChatColor.BOLD + SIMON_NAMES[color], ChatColor.GRAY + "点击输入颜色顺序"));
                }
                step++;
            }
        }, 5L, 10L);
    }

    private void clickSimon(Player p, SSimon st, int color) {
        int expected = st.seq.get(st.input);
        if (color != expected) {
            plugin.msg(p, ChatColor.RED + "记忆节奏：顺序错了！本局到第 " + st.level + " 关。");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
            p.closeInventory();
            return;
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.0f + color * 0.2f);
        st.input++;
        if (st.input >= st.seq.size()) {
            st.level++;
            if (st.level > 5) {
                plugin.rewardPlayer(p, 80.0, "记忆节奏通过 5 关");
                p.closeInventory();
                return;
            }
            st.seq.add(random.nextInt(4));
            startSimonShow(p, st);
        }
    }

    private void stopSimonTaskOnly(SSimon st) {
        if (st.task != null) {
            st.task.cancel();
            st.task = null;
        }
    }

    private void stopSimon(UUID id) {
        SSimon st = gamesSimon.remove(id);
        if (st != null) {
            stopSimonTaskOnly(st);
        }
    }
}
