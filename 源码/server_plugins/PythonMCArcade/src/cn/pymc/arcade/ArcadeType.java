package cn.pymc.arcade;

import org.bukkit.Material;

/** 小游戏类型与展示信息。 */
public enum ArcadeType {
    TNT_RUN("tntrun", "TNT 跑酷", Material.TNT, "踩过的方块会消失，最后站在场上的人获胜"),
    TNT_TAG("tnttag", "TNT 追猎", Material.FIRE_CHARGE, "把炸弹传给对手，倒计时归零时炸弹持有者出局"),
    SPLEEF("spleef", "挖雪球大战", Material.IRON_SHOVEL, "铲掉对手脚下的雪块，让他掉下去"),
    SPLEGG("splegg", "雪球炮", Material.EGG, "无限发射鸡蛋打掉对手脚下的雪块"),
    SUMO("sumo", "相扑擂台", Material.STICK, "用击退棒把对手推下圆形擂台"),
    OITC("oitc", "一箭封喉", Material.BOW, "一箭一命，3 条命决胜负"),
    SNOWBALL("snowball", "雪球混战", Material.SNOWBALL, "雪球命中扣 1 条命，3 条命决胜负"),
    PARKOUR("parkour", "跑酷竞速", Material.DIAMOND_BOOTS, "跳过悬浮方块到终点金块平台，第一名获胜"),
    PROP_HUNT("prophunt", "躲猫猫", Material.OAK_LEAVES, "隐身躲在方块堆里，避开猎人坚持 45 秒"),
    WALLS("walls", "城墙战役", Material.STONE_BRICKS, "倒计时结束后城墙落下，团队决战"),
    BLOCK_PARTY("blockparty", "颜色派对", Material.LIME_WOOL, "听到颜色就站到对应颜色方块上，6 轮生存"),
    BED_WARS("bedwars", "起床战争", Material.RED_BED, "保护自己的床，拆掉对方床并击败对手"),
    BAKE_CAKE("bakecake", "做蛋糕", Material.CAKE, "收集牛奶、糖、鸡蛋、小麦，回自己工作台合成"),
    CHAT_GAMES("chatgames", "聊天抢答", Material.BOOK, "抢答 3 道题，答对越多奖励越高"),
    POCKET_2048("2048", "2048", Material.PAPER, "滑动合并数字，合成 2048 获胜"),
    POCKET_FLAPPY("flappy", "像素小鸟", Material.FEATHER, "点击扇翅膀穿过管道，得 6 分获胜"),
    POCKET_SIMON("simon", "记忆节奏", Material.NOTE_BLOCK, "记住颜色顺序并复现 5 轮");

    public final String id;
    public final String title;
    public final Material icon;
    public final String desc;

    ArcadeType(String id, String title, Material icon, String desc) {
        this.id = id;
        this.title = title;
        this.icon = icon;
        this.desc = desc;
    }

    public boolean isPocket() {
        return this == POCKET_2048 || this == POCKET_FLAPPY || this == POCKET_SIMON;
    }

    public static ArcadeType byId(String s) {
        if (s == null) {
            return null;
        }
        String k = s.trim().toLowerCase();
        for (ArcadeType t : values()) {
            if (t.id.equals(k) || t.name().equalsIgnoreCase(k)) {
                return t;
            }
        }
        return null;
    }
}
