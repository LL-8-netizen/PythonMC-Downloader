package cn.pymc.party;

import org.bukkit.Material;

/** 第二期热门小游戏合集。 */
public enum PartyMode {
    PAINTBALL("paintball", "彩弹大战", Material.SNOWBALL, "用彩弹枪击中对手，消灭 3 个 AI 彩弹手", 10),
    BOMB_ARENA("bombarena", "炸弹人", Material.TNT, "放下定时炸弹炸飞追来的 AI，别炸到自己", 12),
    RED_LIGHT("redlight", "红绿灯", Material.GREEN_CONCRETE, "绿灯前进，红灯必须立刻停下，冲过终点线获胜", 14),
    GLASS_BRIDGE("glassbridge", "玻璃桥", Material.GLASS, "观察末影粒子提示，猜中安全玻璃走到对岸", 16),
    MAZE_RACE("mazerace", "迷宫竞速", Material.MOSSY_STONE_BRICKS, "在随机迷宫里抢先找到金色终点，和 AI 赛跑", 20),
    SKY_WARS("skywars", "天空战争", Material.GRASS_BLOCK, "用羊毛搭桥攻上三座浮空岛，击败所有 AI", 22),
    SPEED_BUILDERS("builders", "速建大师", Material.BRICKS, "记住 3×3 图案并在限时内复刻，3 轮总分决胜负", 24),
    ZOMBIE_SIEGE("zombiesiege", "僵尸围城", Material.IRON_SWORD, "挥剑射箭守住竞技场，撑过 60 秒僵尸潮", 30);

    public final String id;
    public final String title;
    public final Material icon;
    public final String desc;
    public final int slot;

    PartyMode(String id, String title, Material icon, String desc, int slot) {
        this.id = id;
        this.title = title;
        this.icon = icon;
        this.desc = desc;
        this.slot = slot;
    }

    public static PartyMode bySlot(int slot) {
        for (PartyMode m : values()) {
            if (m.slot == slot) return m;
        }
        return null;
    }

    public static PartyMode byId(String id) {
        if (id == null) return null;
        for (PartyMode m : values()) {
            if (m.id.equalsIgnoreCase(id) || m.name().equalsIgnoreCase(id)) return m;
        }
        return null;
    }
}
