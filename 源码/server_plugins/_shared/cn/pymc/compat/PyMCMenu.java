package cn.pymc.compat;

import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 菜单兼容层：Paper / Spigot 直接通过 InventoryHolder 识别自定义菜单；
 * Cardboard 等混合核心在点击事件里会丢失 InventoryHolder（返回 null），
 * 这里在打开菜单时按玩家记录对应的 Holder，点击 / 关闭事件时还原。
 */
public final class PyMCMenu {
    private static final Map<UUID, InventoryHolder> OPEN = new ConcurrentHashMap<UUID, InventoryHolder>();

    private PyMCMenu() {
    }

    public static void register(Plugin plugin) {
        if (plugin == null) {
            return;
        }
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onClose(InventoryCloseEvent e) {
                try {
                    HumanEntity who = e.getPlayer();
                    if (who != null) {
                        OPEN.remove(who.getUniqueId());
                    }
                } catch (Throwable ignored) {
                }
            }
        }, plugin);
    }

    public static void open(Player p, Inventory inv) {
        if (p == null || inv == null) {
            return;
        }
        InventoryHolder holder = inv.getHolder();
        if (holder == null) {
            holder = rawHolder(inv);
        }
        if (holder != null) {
            OPEN.put(p.getUniqueId(), holder);
        } else {
            OPEN.remove(p.getUniqueId());
        }
        p.openInventory(inv);
        // Cardboard 切换菜单时会在 openInventory 内部先触发旧界面的 InventoryCloseEvent，
        // 因此打开完成后再写入一次，确保新菜单的 Holder 不会刚写入就被清掉。
        if (holder != null) {
            OPEN.put(p.getUniqueId(), holder);
        }
    }

    public static InventoryHolder get(InventoryEvent e) {
        if (e == null) {
            return null;
        }
        try {
            HumanEntity who = e.getView() == null ? null : e.getView().getPlayer();
            if (who instanceof Player) {
                InventoryHolder h = OPEN.get(who.getUniqueId());
                if (h != null) {
                    return h;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return e.getView() == null || e.getView().getTopInventory() == null ? null : e.getView().getTopInventory().getHolder();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static InventoryHolder get(Player p) {
        if (p == null) {
            return null;
        }
        InventoryHolder h = OPEN.get(p.getUniqueId());
        if (h != null) {
            return h;
        }
        try {
            return p.getOpenInventory() == null || p.getOpenInventory().getTopInventory() == null ? null : p.getOpenInventory().getTopInventory().getHolder();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static InventoryHolder get(HumanEntity who) {
        if (who instanceof Player) {
            return get((Player) who);
        }
        return null;
    }

    public static <T extends InventoryHolder> T holder(InventoryEvent e, Class<T> cls) {
        InventoryHolder h = get(e);
        return cls != null && cls.isInstance(h) ? cls.cast(h) : null;
    }

    public static boolean is(InventoryEvent e, Class<?> cls) {
        return cls != null && cls.isInstance(get(e));
    }

    /** 某些核心的 createInventory 会丢掉 Holder，兜底读取底层 NMS 容器里的 owner。 */
    private static InventoryHolder rawHolder(Inventory inv) {
        try {
            Method m = inv.getClass().getMethod("getInventory");
            Object nms = m.invoke(inv);
            if (nms == null) {
                return null;
            }
            Method g = nms.getClass().getMethod("getOwner");
            Object owner = g.invoke(nms);
            return owner instanceof InventoryHolder ? (InventoryHolder) owner : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
