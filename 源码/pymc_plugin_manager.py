# -*- coding: utf-8 -*-
"""PythonMC 全能下载器 v1.8.8.0 服务器插件与 MOD 管理。

功能：
  * 内置 21 个 PythonMC 服务器插件（交易、PVP、城镇、军火库、性能优化、快速地形、管理员工具箱、服务器管家、趣味玩法、幸运方块、功能菜单、机械动力等）
  * 管理服务端 plugins 目录：查看、启用、停用、删除、安装本地 JAR
  * 通过 Modrinth 搜索并在线下载 Paper / Spigot / Bukkit 插件
  * 管理混合服的 mods 目录：查看、启用、停用、删除、安装本地 MOD
  * 通过 Modrinth 搜索并在线下载 Forge / NeoForge / Fabric 服务端 MOD
  * 冲突检查、安装校验
  * 版本号进位规则：第 3 位大于 10 向第 2 位进 1，第 2 位大于 100 向第 1 位进 1
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

try:
    import requests  # type: ignore
except Exception:  # pragma: no cover
    requests = None  # type: ignore

APP_VERSION_PLUGIN = "1.8.8.0"
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) PythonMC-Downloader/1.8.8.0"
MODRINTH_API = "https://api.modrinth.com/v2"
GITHUB_REPO = "LL-8-netizen/PythonMC-Downloader"
GITHUB_BRANCH = "main"
GITHUB_REPO_URL = "https://github.com/%s" % GITHUB_REPO
GITHUB_PLUGINS_DIR_URL = "https://github.com/%s/tree/%s/assets/server_plugins" % (GITHUB_REPO, GITHUB_BRANCH)
GITHUB_RAW_PLUGINS_URL = "https://raw.githubusercontent.com/%s/%s/assets/server_plugins" % (GITHUB_REPO, GITHUB_BRANCH)
PLUGIN_LOADERS = ["paper", "spigot", "bukkit", "purpur", "folia"]
SERVER_MOD_LOADERS = ["forge", "neoforge", "fabric"]
DISABLED_SUFFIX = ".disabled"


class PluginError(Exception):
    """可直接展示给用户的插件错误。"""


# ---------------------------------------------------------------------------
# 版本号进位规则
# ---------------------------------------------------------------------------
def normalize_version(version: str) -> str:
    """归一化版本号：第 3 位 > 10 向第 2 位进 1，第 2 位 > 100 向第 1 位进 1，第四位归零。"""
    parts = [int(x) for x in re.findall(r"\d+", str(version or "0.0.0.0"))[:4]]
    while len(parts) < 4:
        parts.append(0)
    major, minor, patch = parts[0], parts[1], parts[2]
    while patch > 10:
        patch -= 10
        minor += 1
    while minor > 100:
        minor -= 100
        major += 1
    return "%d.%d.%d.0" % (major, minor, patch)


def bump_feature_version(version: str, feature_count: int = 1) -> str:
    """新增功能时使用：第 3 位增加 feature_count 个，并按规则向前进位。"""
    parts = [int(x) for x in re.findall(r"\d+", str(version or "0.0.0.0"))[:4]]
    while len(parts) < 4:
        parts.append(0)
    major, minor, patch = parts[0], parts[1], parts[2]
    patch += max(0, int(feature_count))
    while patch > 10:
        patch -= 10
        minor += 1
    while minor > 100:
        minor -= 100
        major += 1
    return "%d.%d.%d.0" % (major, minor, patch)


# ---------------------------------------------------------------------------
# 内置插件目录
# ---------------------------------------------------------------------------
BUILTIN_PLUGINS: List[Dict[str, Any]] = [
    {
        "id": "economy", "jar": "PythonMCEconomy.jar", "name": "PythonMC 交易系统", "category": "经济",
        "desc": "统一功能菜单内的交易中心（54 格）：分类系统商店 4 类 56 种商品、玩家寄售拍卖行、我的上架、快捷出售、附魔书 / 附魔物品 / 特殊道具专区，全部点击完成。",
        "commands": ["/money", "/pay", "/shop", "/sell", "/ah", "/eco"],
    },
    {
        "id": "pvp", "jar": "PythonMCPvP.jar", "name": "PythonMC PVP 竞技系统", "category": "对战",
        "desc": "PVP 竞技菜单：1v1 / 3v3 / 5v5 / 10v10 实时匹配、人机对战，每种模式拥有独立的 200 格高空大型擂台，坠落自动淘汰观战，带个人 PVP 开关、胜负战绩与金币奖励。",
        "commands": ["/pvp"],
    },
    {
        "id": "town", "jar": "PythonMCTown.jar", "name": "PythonMC 城镇系统", "category": "城镇",
        "desc": "出生点就是 121×121 大城镇：四座带塔楼的城门、城墙、中心广场、24 套可购买房屋、市场摊位、16 个职业村民与 4 个铁傀儡守卫；东门机械动力电梯直达 200 格云端 5 座大型 PVP 擂台，塔内站 1 秒或右键呼叫面板即可升降。",
        "commands": ["/town"],
    },
    {
        "id": "guns", "jar": "PythonMCGuns.jar", "name": "PythonMC 军火库", "category": "枪械",
        "desc": "军火库菜单领取沙漠之鹰、AK-47、AWM、SPAS-12、RPG-7，右键开火、无限子弹、独立冷却、精确包围盒命中判定、命中伤害反馈与火箭范围爆炸。",
        "commands": ["/guns"],
    },
    {
        "id": "perf", "jar": "PythonMCPerformance.jar", "name": "PythonMC 性能优化", "category": "性能",
        "desc": "把常用性能优化 MOD 功能内置为插件：自动清理掉落物、掉落物合并、实体上限、漏斗限流、红石高频限制、TNT 与爆炸限制、滞留箭矢清理，全部在 /perf 菜单开关并实时监控 TPS。",
        "commands": ["/perf"],
    },
    {
        "id": "terrain", "jar": "PythonMCTerrain.jar", "name": "PythonMC 快速地形", "category": "建筑",
        "desc": "管理员快速地形图形菜单：一键生成圆形平台、方形地板、立方体、城墙、石柱、玻璃球、树，支持清理区域与最多 3 步撤销。",
        "commands": ["/terrain", "/ft"],
    },
    {
        "id": "adminkit", "jar": "PythonMCAdminKit.jar", "name": "PythonMC 管理员工具箱", "category": "管理",
        "desc": "统一功能菜单内的管理员面板（54 格）：管理员神装一键领取、治疗饱食、飞行、无敌、隐身、游戏模式、清空背包、清除药水、昼夜天气、保存世界、回出生点，全部点击完成。",
        "commands": ["/staff", "/adminkit"],
    },
    {
        "id": "serverguard", "jar": "PythonMCServerGuard.jar", "name": "PythonMC 服务器管家", "category": "管理",
        "desc": "统一功能菜单内的服主面板（54 格）：管理员管理（在线/托管含离线分页）、智能诊断面板、公告中心 8 条预设一键广播、维护模式、清理、保存、一键优化、自动清理/自动保存/智能监控开关，全部点击完成。",
        "commands": ["/serverguard", "/sg"],
    },
    {
        "id": "funbox", "jar": "PythonMCFunBox.jar", "name": "PythonMC 趣味玩法盒", "category": "趣味",
        "desc": "统一功能菜单内的有趣功能（54 格）：20 种普通玩家低破坏玩法，并新增宠物伙伴、彩虹盔甲、幸运方块、随身末影箱，底部可直达小游戏大厅与更多小游戏。",
        "commands": ["/fun", "/funbox"],
    },
    {
        "id": "luckyblock", "jar": "PythonMCLuckyBlock.jar", "name": "PythonMC 幸运方块", "category": "趣味",
        "desc": "管理员发放幸运方块，玩家挖开后随机触发钻石、绿宝石、金苹果、烟花、弹飞、闪电或怪物惊喜。",
        "commands": ["/luckyblock", "/lucky"],
    },
    {
        "id": "menu", "jar": "PythonMCMenu.jar", "name": "PythonMC 功能菜单", "category": "菜单",
        "desc": "统一功能菜单（54 格）：加入服务器自动放入背包，右键、Q 丢弃或 F 交换副手即可打开；内含城镇、PVP 竞技、军火库、性能优化、交易系统、机械动力、有趣功能、管理员面板、服主面板、小游戏大厅、更多小游戏、职业、每日任务、银行、领地、抽奖宝箱、宠物伙伴与地图画艺术馆，21 个内置插件全部点击进入无需输入命令。",
        "commands": ["/b", "/menu", "/pymc"],
    },
    {
        "id": "arcade", "jar": "PythonMCArcade.jar", "name": "PythonMC 小游戏大厅", "category": "小游戏",
        "desc": "54 格小游戏大厅弹窗，17 种可点击玩法：TNT 跑酷、TNT 追逐、一招致命雪仗、掘一死战、丢蛋雪仗、相扑擂台、一箭一命、雪球大战、跑酷、躲猫猫、城墙之战、颜色派对、起床战争、做蛋糕、聊天抢答，以及 2048、像素小鸟、记忆节奏三款手机小游戏。单人自动补机器人，结束自动恢复位置背包并奖励金币。",
        "commands": ["/arcade", "/minigame", "/mg", "/arcadehall"],
    },
    {
        "id": "party", "jar": "PythonMCParty.jar", "name": "PythonMC 更多小游戏", "category": "小游戏",
        "desc": "54 格更多小游戏大厅，8 种新玩法：彩弹大战、炸弹人竞技场、红绿灯、玻璃桥、迷宫竞速、天空战争、速建大师、僵尸围城。每局独立高空场地、单人自动补 AI 对手、结束自动恢复状态并发放金币。",
        "commands": ["/party", "/moregames", "/play", "/minihub"],
    },
    {
        "id": "jobs", "jar": "PythonMCJobs.jar", "name": "PythonMC 职业系统", "category": "玩法",
        "desc": "六大职业：矿工、农夫、猎人、渔夫、建筑师、探险家。完成对应动作自动获得职业经验与金币，升级发放金币奖励，支持职业切换、独立等级、动作栏进度提示与总等级排行榜。",
        "commands": ["/jobs", "/job", "/career"],
    },
    {
        "id": "quests", "jar": "PythonMCQuests.jar", "name": "PythonMC 每日任务", "category": "玩法",
        "desc": "每天自动生成 3 个每日任务与 1 个每周挑战，覆盖挖矿、砍树、击杀、钓鱼、建造、合成、行走、附魔、吃东西等玩法，点击领取金币与物品，连续完成全部每日任务有额外奖励。",
        "commands": ["/quests", "/quest", "/daily"],
    },
    {
        "id": "bank", "jar": "PythonMCBank.jar", "name": "PythonMC 银行", "category": "经济",
        "desc": "54 格银行界面点击存取金币，每日自动结算利息，普通/白银/黄金/钻石四级账户，存款越高日利率越高，支持存款排行榜与离线利息累计。",
        "commands": ["/bank"],
    },
    {
        "id": "land", "jar": "PythonMCLand.jar", "name": "PythonMC 领地", "category": "保护",
        "desc": "区块领地系统：认领 16×16 区块、领地列表一键传送、聊天栏添加信任好友、取消信任；保护领地内的方块、容器、桶、PvP 和爆炸，管理员可绕过。",
        "commands": ["/land", "/claim"],
    },
    {
        "id": "crates", "jar": "PythonMCCrates.jar", "name": "PythonMC 抽奖宝箱", "category": "玩法",
        "desc": "普通、高级、传说三档抽奖宝箱，滚动物品动画抽奖；每天可领 1 把免费普通钥匙，金币可购买钥匙，奖励包含金币、钻石装备、下界合金锭、鞘翅、信标等，带抽奖记录与全服播报。",
        "commands": ["/crates", "/crate"],
    },
    {
        "id": "pets", "jar": "PythonMCPets.jar", "name": "PythonMC 宠物伙伴", "category": "玩法",
        "desc": "六种可购买和喂养的宠物：小狗、小猫、鹦鹉、狐狸、熊猫、蜜蜂。出战宠物会跟随主人并提供速度、跳跃、缓降、夜视、抗性、急迫等被动增益，金币喂养升级，15 级增益提升到 II 级。",
        "commands": ["/pets", "/pet"],
    },
    {
        "id": "mapart", "jar": "PythonMCMapArt.jar", "name": "PythonMC 地图画艺术馆", "category": "趣味",
        "desc": "内置 14 幅 128×128 像素画模板（苦力怕、钻石、爱心、落日、星夜、海浪、橘猫、钻石剑、钻石镐、蘑菇、彩虹、星河、绿宝石、末影之眼），点击即可领取已绘制完成的地图画，支持随机领取与重复领取。",
        "commands": ["/mapart", "/artmap"],
    },
    {
        "id": "create", "jar": "PythonMCCreate.jar", "name": "PythonMC 机械动力", "category": "玩法",
        "desc": "类 Create 应力机械玩法（54 格菜单，/create）：水车、风车、手摇曲柄提供应力，传动杆、齿轮、机壳自动连接应力网络；机械压力机、搅拌器、机械锯、粉碎轮可加工 40 余种配方（原木锯木板、圆石粉碎成砂砾、矿石翻倍等），右键机器查看应力供需，应力不足给出解决方法，带加工配方手册与网络诊断，机器放置数据自动保存。",
        "commands": ["/create", "/mech", "/jixie", "/machines"],
    },
]
BUILTIN_BY_ID: Dict[str, Dict[str, Any]] = {x["id"]: x for x in BUILTIN_PLUGINS}
BUILTIN_BY_JAR: Dict[str, Dict[str, Any]] = {x["jar"].lower(): x for x in BUILTIN_PLUGINS}


def _log_cb(cb: Optional[Callable[[str], Any]], msg: str) -> None:
    if cb is not None:
        try:
            cb(str(msg))
        except Exception:
            pass


def _progress_cb(cb: Optional[Callable[[float, str], Any]], pct: float, text: str) -> None:
    if cb is not None:
        try:
            cb(float(pct), str(text))
        except Exception:
            pass


def _fmt_size(n: Any) -> str:
    try:
        v = float(n or 0)
    except Exception:
        return "未知"
    if v < 1024:
        return "%d B" % int(v)
    if v < 1024 * 1024:
        return "%.1f KB" % (v / 1024.0)
    if v < 1024 ** 3:
        return "%.1f MB" % (v / 1024.0 / 1024.0)
    return "%.2f GB" % (v / 1024.0 / 1024.0 / 1024.0)


def fmt_downloads(n: Any) -> str:
    try:
        v = int(n or 0)
    except Exception:
        v = 0
    if v >= 1000000:
        return "%.1fM" % (v / 1000000.0)
    if v >= 1000:
        return "%.1fk" % (v / 1000.0)
    return str(v)


_fmt_downloads = fmt_downloads


# ---------------------------------------------------------------------------
# 资源定位
# ---------------------------------------------------------------------------
def _asset_roots(app_home: Any = None, script_dir: Any = None) -> List[Path]:
    roots: List[Path] = []
    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        roots.append(Path(str(meipass)))
    if app_home:
        roots.append(Path(str(app_home)))
    if script_dir:
        sd = Path(str(script_dir))
        roots.append(sd)
        roots.append(sd.parent)
    try:
        here = Path(__file__).resolve().parent
        roots.append(here)
        roots.append(here.parent)
    except Exception:
        pass
    try:
        roots.append(Path.cwd())
    except Exception:
        pass
    out: List[Path] = []
    seen = set()
    for r in roots:
        key = str(r).lower() if os.name == "nt" else str(r)
        if key in seen:
            continue
        seen.add(key)
        out.append(r)
    return out


def find_bundled_jar(filename: str, app_home: Any = None, script_dir: Any = None) -> Optional[Path]:
    fn = Path(str(filename)).name
    for root in _asset_roots(app_home, script_dir):
        for cand in (root / "assets" / "server_plugins" / fn, root / "server_plugins" / fn):
            try:
                if cand.is_file():
                    return cand
            except Exception:
                pass
    return None


def bundled_available(app_home: Any = None, script_dir: Any = None) -> List[Dict[str, Any]]:
    out = []
    for info in BUILTIN_PLUGINS:
        item = dict(info)
        p = find_bundled_jar(info["jar"], app_home, script_dir)
        item["available"] = bool(p)
        item["path"] = str(p) if p else ""
        item["size"] = p.stat().st_size if p else 0
        out.append(item)
    return out


# ---------------------------------------------------------------------------
# 插件目录与元数据
# ---------------------------------------------------------------------------
def plugins_dir(server_dir: Any, create: bool = True) -> Path:
    d = Path(str(server_dir)).expanduser() / "plugins"
    if create:
        d.mkdir(parents=True, exist_ok=True)
    return d


def _safe_filename(filename: str) -> str:
    fn = Path(str(filename)).name.strip()
    if not fn:
        raise PluginError("插件文件名不能为空。")
    low = fn.lower()
    if low.endswith(DISABLED_SUFFIX):
        fn = fn[:-len(DISABLED_SUFFIX)]
        low = fn.lower()
    if not low.endswith(".jar"):
        raise PluginError("插件文件必须是 .jar：%s" % filename)
    return fn


def _is_disabled_name(filename: str) -> bool:
    return str(filename).lower().endswith(".jar" + DISABLED_SUFFIX)


def _base_jar_name(filename: str) -> str:
    fn = str(filename)
    if _is_disabled_name(fn):
        fn = fn[:-len(DISABLED_SUFFIX)]
    return fn


def _find_plugin_file(server_dir: Any, filename: str) -> Optional[Path]:
    pdir = plugins_dir(server_dir, create=False)
    if not pdir.is_dir():
        return None
    base = _safe_filename(filename)
    wanted = [_base_jar_name(filename)]
    if not wanted[0].lower().endswith(".jar"):
        wanted[0] += ".jar"
    for cand in pdir.iterdir():
        if not cand.is_file():
            continue
        if cand.name.lower() in (wanted[0].lower(), (wanted[0] + DISABLED_SUFFIX).lower()):
            return cand
    return None


def _yaml_unquote(value: str) -> str:
    s = str(value or "").strip()
    if len(s) >= 2 and s[0] == s[-1] and s[0] in ("'", '"'):
        s = s[1:-1]
    # 去掉行尾注释（引号内的 # 保留简化处理）
    if " #" in s and not (s.startswith("'") or s.startswith('"')):
        s = s.split(" #", 1)[0].strip()
    return s


def _parse_plugin_yaml(text: str, fallback_name: str = "") -> Dict[str, Any]:
    meta: Dict[str, Any] = {"name": fallback_name, "version": "", "main": "", "description": "",
                            "author": "", "authors": [], "api_version": "", "website": "",
                            "depend": [], "softdepend": [], "commands": [], "permissions": []}
    section: Optional[str] = None
    section_indent = 0
    for raw in str(text or "").splitlines():
        if not raw.strip() or raw.lstrip().startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        line = raw.strip()
        if indent == 0:
            section = None
            if ":" not in line:
                continue
            key, val = line.split(":", 1)
            key = key.strip().lower()
            val = val.strip()
            if key in ("name", "version", "main", "description", "author", "api-version", "website"):
                if val not in ("|", ">", "|-", ">-"):
                    meta["api_version" if key == "api-version" else key] = _yaml_unquote(val)
            elif key in ("authors", "depend", "softdepend"):
                target = "authors" if key == "authors" else key
                if val:
                    v = val.strip()
                    if v.startswith("[") and v.endswith("]"):
                        meta[target] = [_yaml_unquote(x) for x in v[1:-1].split(",") if x.strip()]
                    else:
                        meta[target] = [_yaml_unquote(v)]
                else:
                    section = target
                    section_indent = 0
            elif key in ("commands", "permissions"):
                meta[key] = []
                section = key
                section_indent = 0
            continue
        if section:
            if section in ("authors", "depend", "softdepend") and line.startswith("- "):
                meta[section].append(_yaml_unquote(line[2:]))
            elif section in ("commands", "permissions") and line.endswith(":"):
                if section_indent == 0:
                    section_indent = indent
                if indent == section_indent:
                    name = line[:-1].strip().strip("'\"")
                    if name:
                        meta[section].append(name)
    if not meta.get("name"):
        meta["name"] = fallback_name
    if not meta.get("authors") and meta.get("author"):
        meta["authors"] = [x.strip() for x in str(meta["author"]).split(",") if x.strip()]
    return meta


def read_plugin_metadata(jar_path: Any) -> Dict[str, Any]:
    """读取 JAR 内 plugin.yml / paper-plugin.yml 的基本信息。"""
    p = Path(str(jar_path))
    fallback = _base_jar_name(p.name)
    if fallback.lower().endswith(".jar"):
        fallback = fallback[:-4]
    info: Dict[str, Any] = {"name": fallback, "version": "", "main": "", "description": "",
                            "author": "", "authors": [], "api_version": "", "website": "",
                            "depend": [], "softdepend": [], "commands": [], "permissions": [],
                            "valid": False, "error": "", "plugin_yml": ""}
    try:
        with zipfile.ZipFile(str(p), "r") as z:
            names = set(z.namelist())
            picked = None
            for cand in ("plugin.yml", "paper-plugin.yml"):
                if cand in names:
                    picked = cand
                    break
            if picked is None:
                info["error"] = "JAR 里没有 plugin.yml / paper-plugin.yml，不是有效的服务端插件"
                return info
            raw = z.read(picked)
            for enc in ("utf-8-sig", "utf-8", "gbk"):
                try:
                    text = raw.decode(enc)
                    break
                except Exception:
                    text = raw.decode("utf-8", errors="ignore")
            parsed = _parse_plugin_yaml(text, fallback)
            info.update(parsed)
            info["valid"] = bool(info.get("name") and info.get("main"))
            info["plugin_yml"] = picked
            if not info["valid"]:
                info["error"] = "%s 缺少 name 或 main 字段" % picked
    except Exception as e:
        info["error"] = "无法读取插件 JAR：%s" % e
    return info


def list_installed_plugins(server_dir: Any) -> List[Dict[str, Any]]:
    """列出 server_dir/plugins 下全部插件（含已停用的 .jar.disabled）。"""
    pdir = plugins_dir(server_dir, create=False)
    if not pdir.is_dir():
        return []
    out: List[Dict[str, Any]] = []
    for p in sorted(pdir.iterdir(), key=lambda x: x.name.lower()):
        if not p.is_file():
            continue
        low = p.name.lower()
        if not (low.endswith(".jar") or low.endswith(".jar" + DISABLED_SUFFIX)):
            continue
        meta = read_plugin_metadata(p)
        base = _base_jar_name(p.name)
        builtin = BUILTIN_BY_JAR.get(base.lower())
        row: Dict[str, Any] = {
            "filename": p.name,
            "base_name": base,
            "path": str(p),
            "enabled": not _is_disabled_name(p.name),
            "size": p.stat().st_size if p.is_file() else 0,
            "builtin": bool(builtin),
            "builtin_id": builtin["id"] if builtin else "",
            "category": builtin.get("category", "在线") if builtin else "在线",
            "meta": meta,
            "name": str(meta.get("name") or (builtin["name"] if builtin else base[:-4])),
            "version": str(meta.get("version") or ""),
            "description": str(meta.get("description") or (builtin.get("desc", "") if builtin else "")),
            "author": ", ".join(meta.get("authors") or []) or str(meta.get("author") or ""),
            "commands": list(builtin.get("commands", [])) if builtin else ["/" + str(x) for x in (meta.get("commands") or [])],
            "valid": bool(meta.get("valid")),
            "error": str(meta.get("error") or ""),
        }
        out.append(row)
    return out


def bundled_plugins_status(server_dir: Any, app_home: Any = None, script_dir: Any = None) -> List[Dict[str, Any]]:
    """内置插件目录及在服务器目录里的安装状态。"""
    installed = {row["base_name"].lower(): row for row in list_installed_plugins(server_dir)}
    out = []
    for info in BUILTIN_PLUGINS:
        item = dict(info)
        jar = find_bundled_jar(info["jar"], app_home, script_dir)
        item["available"] = bool(jar)
        item["path"] = str(jar) if jar else ""
        item["size"] = jar.stat().st_size if jar else 0
        row = installed.get(info["jar"].lower())
        item["installed"] = bool(row)
        item["enabled"] = bool(row and row.get("enabled"))
        item["filename"] = row.get("filename") if row else ""
        out.append(item)
    return out


def _rename_safe(src: Path, dst: Path) -> None:
    if dst.exists():
        try:
            dst.unlink()
        except Exception:
            pass
    os.replace(str(src), str(dst))


def enable_plugin(server_dir: Any, filename: str) -> str:
    p = _find_plugin_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到插件文件：%s" % filename)
    if not _is_disabled_name(p.name):
        return p.name
    dst = p.with_name(_base_jar_name(p.name))
    _rename_safe(p, dst)
    return dst.name


def disable_plugin(server_dir: Any, filename: str) -> str:
    p = _find_plugin_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到插件文件：%s" % filename)
    if _is_disabled_name(p.name):
        return p.name
    dst = p.with_name(p.name + DISABLED_SUFFIX)
    _rename_safe(p, dst)
    return dst.name


def delete_plugin(server_dir: Any, filename: str) -> str:
    p = _find_plugin_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到插件文件：%s" % filename)
    name = p.name
    p.unlink()
    # 清理同名的旧版本备份 / 临时文件（不碰其他插件）
    return name


def install_plugin_jar(server_dir: Any, src_jar: Any, overwrite: bool = True,
                       log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """校验并安装本地插件 JAR 到 server_dir/plugins；按插件名清理旧版本避免重复加载。"""
    src = Path(str(src_jar)).expanduser()
    if not src.is_file():
        raise PluginError("找不到插件文件：%s" % src)
    if not src.name.lower().endswith(".jar"):
        raise PluginError("插件文件必须是 .jar：%s" % src.name)
    meta = read_plugin_metadata(src)
    if not meta.get("valid"):
        raise PluginError("不是有效的服务端插件 JAR（%s）" % (meta.get("error") or "缺少 plugin.yml"))
    pdir = plugins_dir(server_dir, True)
    target = pdir / _safe_filename(src.name)
    if target.exists() and not overwrite:
        raise PluginError("插件已存在：%s" % target.name)
    # 检查并停用同名的其他版本文件
    new_name = str(meta.get("name") or "").strip().lower()
    replaced = []
    if new_name:
        for other in list(pdir.iterdir()):
            if not other.is_file() or other.name.lower() == target.name.lower():
                continue
            low = other.name.lower()
            if not (low.endswith(".jar") or low.endswith(".jar" + DISABLED_SUFFIX)):
                continue
            om = read_plugin_metadata(other)
            if str(om.get("name") or "").strip().lower() == new_name:
                old_name = other.name
                backup = pdir / (other.name + ".old")
                try:
                    _rename_safe(other, backup)
                    replaced.append(old_name)
                except Exception:
                    pass
    tmp = pdir / (".pymc_" + target.name + ".tmp")
    shutil.copyfile(str(src), str(tmp))
    os.replace(str(tmp), str(target))
    _log_cb(log_cb, "已安装插件：%s（%s）" % (meta.get("name"), target.name))
    out = {
        "installed": True,
        "filename": target.name,
        "path": str(target),
        "name": str(meta.get("name") or target.stem),
        "version": str(meta.get("version") or ""),
        "replaced": replaced,
    }
    return out


def install_bundled_plugin(server_dir: Any, plugin_key: str, overwrite: bool = False,
                           app_home: Any = None, script_dir: Any = None,
                           log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    key = str(plugin_key or "").strip()
    info = BUILTIN_BY_ID.get(key)
    if info is None:
        info = BUILTIN_BY_JAR.get(key.lower())
    if info is None:
        for x in BUILTIN_PLUGINS:
            if key == x["jar"][:-4] or key == x["name"]:
                info = x
                break
    if info is None:
        raise PluginError("未知的内置插件：%s" % plugin_key)
    src = find_bundled_jar(info["jar"], app_home, script_dir)
    if src is None:
        raise PluginError("内置插件文件缺失：assets/server_plugins/%s" % info["jar"])
    pdir = plugins_dir(server_dir, True)
    existing = None
    for fn in (info["jar"], info["jar"] + DISABLED_SUFFIX):
        cand = pdir / fn
        if cand.is_file():
            existing = cand
            break
    if existing is not None and not overwrite:
        return {"installed": False, "skipped": True, "filename": existing.name,
                "name": info["name"], "disabled": _is_disabled_name(existing.name)}
    # 覆盖安装时保留原启用状态：若原来停用则装完仍停用
    was_disabled = bool(existing is not None and _is_disabled_name(existing.name))
    res = install_plugin_jar(server_dir, src, overwrite=True, log_cb=log_cb)
    if was_disabled:
        res["filename"] = disable_plugin(server_dir, res["filename"])
    res["builtin_id"] = info["id"]
    return res


def install_bundled_plugins(server_dir: Any, overwrite: bool = False, app_home: Any = None,
                            script_dir: Any = None,
                            log_cb: Optional[Callable[[str], Any]] = None) -> List[str]:
    """把内置插件安装到服务端 plugins 目录；默认只补齐缺失的，返回本次新安装的插件显示名列表。"""
    done: List[str] = []
    for info in BUILTIN_PLUGINS:
        try:
            res = install_bundled_plugin(server_dir, info["id"], overwrite=overwrite,
                                         app_home=app_home, script_dir=script_dir, log_cb=log_cb)
            if res.get("installed"):
                done.append(str(res.get("name") or info["name"]))
        except Exception as e:
            _log_cb(log_cb, "内置插件 %s 安装失败：%s" % (info["name"], e))
    return done


def analyze_plugin_conflicts(server_dir: Any) -> List[str]:
    """检查已启用插件的明显冲突：损坏 JAR、重名插件、命令重复。"""
    warnings: List[str] = []
    rows = list_installed_plugins(server_dir)
    enabled = [r for r in rows if r.get("enabled")]
    by_name: Dict[str, List[Dict[str, Any]]] = {}
    cmd_map: Dict[str, List[str]] = {}
    for r in enabled:
        if not r.get("valid"):
            warnings.append("插件 %s 无法识别：%s" % (r["filename"], r.get("error") or "缺少 plugin.yml"))
            continue
        nm = str(r.get("name") or r["filename"]).strip().lower()
        by_name.setdefault(nm, []).append(r)
        for cmd in r.get("commands") or []:
            c = str(cmd).strip().lower().lstrip("/")
            if c:
                cmd_map.setdefault(c, []).append(str(r.get("name") or r["filename"]))
    for nm, items in by_name.items():
        if len(items) > 1:
            warnings.append("插件重名：%s 同时存在 %s，可能只加载其中一个，请删除旧版本。" %
                            (items[0].get("name"), "、".join(x["filename"] for x in items)))
    for cmd, owners in cmd_map.items():
        uniq = sorted(set(owners))
        if len(uniq) > 1:
            warnings.append("命令 /%s 被多个插件注册：%s，可能发生冲突。" % (cmd, "、".join(uniq)))
    return warnings


# ---------------------------------------------------------------------------
# 服务端 MOD 管理（混合服 Forge / NeoForge mods 目录）
# ---------------------------------------------------------------------------
def mods_dir(server_dir: Any, create: bool = True) -> Path:
    d = Path(str(server_dir)).expanduser() / "mods"
    if create:
        d.mkdir(parents=True, exist_ok=True)
    return d


def _find_mod_file(server_dir: Any, filename: str) -> Optional[Path]:
    mdir = mods_dir(server_dir, False)
    if not mdir.is_dir():
        return None
    want = str(filename or "").strip()
    if not want or "/" in want or "\\" in want or want in (".", ".."):
        return None
    for cand in (want, _base_jar_name(want), want + DISABLED_SUFFIX):
        p = mdir / cand
        if p.is_file():
            return p
    return None


def _toml_quoted_value(block: str, key: str) -> str:
    """从 TOML 片段里尽力读取一个字符串字段（支持三引号多行）。"""
    m = re.search(r"(?ms)^\s*" + re.escape(key) + r"\s*=\s*(?:'''|\"\"\")(.*?)(?:'''|\"\"\")", block)
    if m:
        return re.sub(r"\s+", " ", m.group(1)).strip()
    m = re.search(r"(?m)^\s*" + re.escape(key) + r"\s*=\s*(.+?)\s*$", block)
    if not m:
        return ""
    val = m.group(1).strip()
    if "#" in val and not (val.startswith('"') or val.startswith("'")):
        val = val.split("#", 1)[0].strip()
    if len(val) >= 2 and val[0] == val[-1] and val[0] in ("'", '"'):
        val = val[1:-1]
    try:
        val = val.encode("utf-8").decode("unicode_escape", errors="ignore")
    except Exception:
        pass
    return re.sub(r"\s+", " ", val).strip()


def _read_jar_manifest_version(zf: zipfile.ZipFile) -> str:
    try:
        raw = zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="ignore")
    except Exception:
        return ""
    for line in raw.splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            if k.strip().lower() in ("implementation-version", "specification-version", "bundle-version"):
                ver = v.strip()
                if ver:
                    return ver
    return ""


def read_mod_metadata(jar_path: Any, filename: str = "") -> Dict[str, Any]:
    """读取 Forge / NeoForge（以及 Fabric）MOD JAR 的基本信息。"""
    p = Path(str(jar_path))
    info: Dict[str, Any] = {
        "path": str(p), "filename": filename or p.name, "valid": False, "error": "",
        "name": "", "version": "", "author": "", "authors": [], "description": "",
        "loader": "", "mod_id": "", "dependencies": [],
    }
    if not p.is_file():
        info["error"] = "文件不存在"
        return info
    try:
        with zipfile.ZipFile(str(p)) as zf:
            names = set(zf.namelist())
            manifest_ver = _read_jar_manifest_version(zf)
            if "META-INF/neoforge.mods.toml" in names:
                info["loader"] = "NeoForge"
                toml_text = zf.read("META-INF/neoforge.mods.toml").decode("utf-8", errors="ignore")
            elif "META-INF/mods.toml" in names:
                info["loader"] = "Forge"
                toml_text = zf.read("META-INF/mods.toml").decode("utf-8", errors="ignore")
            elif "fabric.mod.json" in names:
                info["loader"] = "Fabric"
                data = json.loads(zf.read("fabric.mod.json").decode("utf-8", errors="ignore"))
                if isinstance(data, dict):
                    info["mod_id"] = str(data.get("id") or "")
                    info["name"] = str(data.get("name") or info["mod_id"])
                    info["version"] = str(data.get("version") or manifest_ver)
                    desc = data.get("description") or ""
                    if isinstance(desc, dict):
                        desc = desc.get("translate") or desc.get("text") or ""
                    info["description"] = str(desc)
                    authors = data.get("authors") or []
                    if isinstance(authors, list):
                        info["authors"] = [str(a.get("name") if isinstance(a, dict) else a) for a in authors]
                        info["author"] = ", ".join(info["authors"])
                    info["valid"] = bool(info["mod_id"] or info["name"])
                else:
                    info["error"] = "fabric.mod.json 格式不正确"
                return info
            else:
                info["error"] = "JAR 里没有 META-INF/mods.toml / META-INF/neoforge.mods.toml / fabric.mod.json"
                return info
            m = re.search(r"(?ms)\[\[mods\]\](.*?)(?=\n\s*\[\[|\Z)", toml_text)
            block = m.group(1) if m else toml_text
            info["mod_id"] = _toml_quoted_value(block, "modId")
            info["name"] = _toml_quoted_value(block, "displayName") or info["mod_id"]
            ver = _toml_quoted_value(block, "version")
            if not ver or "${file.jarVersion}" in ver:
                ver = manifest_ver or ("1.0" if info["mod_id"] else "")
            info["version"] = ver
            info["description"] = _toml_quoted_value(block, "description")
            authors_raw = _toml_quoted_value(block, "authors") or _toml_quoted_value(block, "author")
            info["authors"] = [x.strip() for x in re.split(r"[,，;；]", authors_raw) if x.strip()]
            info["author"] = ", ".join(info["authors"])
            deps: List[str] = []
            rest = toml_text[m.end():] if m else ""
            for dm in re.finditer(r"(?m)^\s*modId\s*=\s*[\"']([^\"']+)[\"']", rest):
                dep_id = dm.group(1).strip()
                if dep_id and dep_id not in deps:
                    deps.append(dep_id)
            info["dependencies"] = deps
            info["valid"] = bool(info["mod_id"] or info["name"])
            if not info["valid"]:
                info["error"] = "mods.toml 里没有找到 modId / displayName"
    except zipfile.BadZipFile:
        info["error"] = "不是有效的 ZIP/JAR 文件"
    except Exception as e:
        info["error"] = "无法读取 MOD JAR：%s" % e
    return info


def list_installed_mods(server_dir: Any) -> List[Dict[str, Any]]:
    """列出 server_dir/mods 下全部 MOD（含已停用的 .jar.disabled）。"""
    mdir = mods_dir(server_dir, create=False)
    if not mdir.is_dir():
        return []
    out: List[Dict[str, Any]] = []
    for p in sorted(mdir.iterdir(), key=lambda x: x.name.lower()):
        if not p.is_file():
            continue
        low = p.name.lower()
        if not (low.endswith(".jar") or low.endswith(".jar" + DISABLED_SUFFIX)):
            continue
        meta = read_mod_metadata(p)
        base = _base_jar_name(p.name)
        out.append({
            "filename": p.name,
            "base_name": base,
            "path": str(p),
            "enabled": not _is_disabled_name(p.name),
            "size": p.stat().st_size if p.is_file() else 0,
            "meta": meta,
            "name": str(meta.get("name") or base[:-4]),
            "version": str(meta.get("version") or ""),
            "description": str(meta.get("description") or ""),
            "author": ", ".join(meta.get("authors") or []) or str(meta.get("author") or ""),
            "loader": str(meta.get("loader") or ""),
            "mod_id": str(meta.get("mod_id") or ""),
            "dependencies": list(meta.get("dependencies") or []),
            "valid": bool(meta.get("valid")),
            "error": str(meta.get("error") or ""),
        })
    return out


def enable_mod(server_dir: Any, filename: str) -> str:
    p = _find_mod_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到 MOD 文件：%s" % filename)
    if not _is_disabled_name(p.name):
        return p.name
    dst = p.with_name(_base_jar_name(p.name))
    _rename_safe(p, dst)
    return dst.name


def disable_mod(server_dir: Any, filename: str) -> str:
    p = _find_mod_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到 MOD 文件：%s" % filename)
    if _is_disabled_name(p.name):
        return p.name
    dst = p.with_name(p.name + DISABLED_SUFFIX)
    _rename_safe(p, dst)
    return dst.name


def delete_mod(server_dir: Any, filename: str) -> str:
    p = _find_mod_file(server_dir, filename)
    if p is None:
        raise PluginError("找不到 MOD 文件：%s" % filename)
    name = p.name
    p.unlink()
    return name


def install_server_mod_jar(server_dir: Any, src_jar: Any, overwrite: bool = True,
                           log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """校验并安装本地 MOD JAR 到 server_dir/mods；按 modId 清理旧版本避免重复加载。"""
    src = Path(str(src_jar)).expanduser()
    if not src.is_file():
        raise PluginError("找不到 MOD 文件：%s" % src)
    if not src.name.lower().endswith(".jar"):
        raise PluginError("MOD 文件必须是 .jar：%s" % src.name)
    meta = read_mod_metadata(src)
    if not meta.get("valid"):
        raise PluginError("不是有效的 MOD JAR（%s）" % (meta.get("error") or "缺少 mods.toml"))
    mdir = mods_dir(server_dir, True)
    target = mdir / _safe_filename(src.name)
    if target.exists() and not overwrite:
        raise PluginError("MOD 已存在：%s" % target.name)
    new_id = str(meta.get("mod_id") or "").strip().lower()
    replaced: List[str] = []
    if new_id:
        for other in list(mdir.iterdir()):
            if not other.is_file() or other.name.lower() == target.name.lower():
                continue
            low = other.name.lower()
            if not (low.endswith(".jar") or low.endswith(".jar" + DISABLED_SUFFIX)):
                continue
            om = read_mod_metadata(other)
            if str(om.get("mod_id") or "").strip().lower() == new_id:
                old_name = other.name
                backup = mdir / (other.name + ".old")
                try:
                    _rename_safe(other, backup)
                    replaced.append(old_name)
                except Exception:
                    pass
    tmp = mdir / (".pymc_" + target.name + ".tmp")
    shutil.copyfile(str(src), str(tmp))
    os.replace(str(tmp), str(target))
    _log_cb(log_cb, "已安装 MOD：%s（%s）" % (meta.get("name"), target.name))
    return {
        "installed": True,
        "filename": target.name,
        "path": str(target),
        "name": str(meta.get("name") or target.stem),
        "version": str(meta.get("version") or ""),
        "loader": str(meta.get("loader") or ""),
        "mod_id": str(meta.get("mod_id") or ""),
        "replaced": replaced,
    }


def analyze_mod_conflicts(server_dir: Any) -> List[str]:
    """检查已启用 MOD 的明显问题：损坏 JAR、重复 modId、缺少前置。"""
    warnings: List[str] = []
    rows = list_installed_mods(server_dir)
    enabled = [r for r in rows if r.get("enabled")]
    by_id: Dict[str, List[Dict[str, Any]]] = {}
    for r in enabled:
        if not r.get("valid"):
            warnings.append("MOD %s 无法识别：%s" % (r["filename"], r.get("error") or "缺少 mods.toml"))
            continue
        mid = str(r.get("mod_id") or r.get("name") or r["filename"]).strip().lower()
        by_id.setdefault(mid, []).append(r)
    all_ids = {str(r.get("mod_id") or "").strip().lower() for r in rows if r.get("mod_id")}
    for mid, items in by_id.items():
        if len(items) > 1:
            warnings.append("MOD 重复：%s 同时存在 %s，可能只加载其中一个，请删除旧版本。" %
                            (items[0].get("name"), "、".join(x["filename"] for x in items)))
    common_platform = {"minecraft", "forge", "neoforge", "fabricloader", "java", "fabric", "fabric-api"}
    missing_map: Dict[str, List[str]] = {}
    for r in enabled:
        for dep in r.get("dependencies") or []:
            dl = str(dep).strip().lower()
            if not dl or dl in common_platform or dl in all_ids:
                continue
            missing_map.setdefault(dl, []).append(str(r.get("name") or r["filename"]))
    for dep, users in missing_map.items():
        warnings.append("MOD 缺少前置：%s（被 %s 需要），请搜索并安装对应前置 MOD。" %
                        (dep, "、".join(sorted(set(users))[:3])))
    return warnings


# ---------------------------------------------------------------------------
# Modrinth 插件搜索与在线下载
# ---------------------------------------------------------------------------
def _http_json(url: str, timeout: int = 25) -> Any:
    hdrs = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if requests is not None:
        try:
            r = requests.get(url, headers=hdrs, timeout=timeout)
            if r.status_code >= 400:
                raise PluginError("Modrinth 返回 HTTP %s" % r.status_code)
            return r.json()
        except PluginError:
            raise
        except Exception as e:
            raise PluginError("网络请求失败：%s" % e)
    req = urllib.request.Request(url, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8", errors="replace"))
    except Exception as e:
        raise PluginError("网络请求失败：%s" % e)


def search_plugins(query: str = "", mc_version: str = "", limit: int = 15,
                   index: str = "downloads") -> List[Dict[str, Any]]:
    """在 Modrinth 搜索 Paper / Spigot / Bukkit 插件。"""
    facets: List[List[str]] = [["project_type:plugin"]]
    if mc_version and mc_version != "全部":
        facets.append(["versions:%s" % mc_version])
    facets.append(["categories:%s" % x for x in PLUGIN_LOADERS])
    facets_txt = json.dumps(facets, separators=(",", ":"), ensure_ascii=False)
    params = {
        "query": str(query or "").strip(),
        "limit": str(max(1, min(30, int(limit or 15)))),
        "facets": facets_txt,
    }
    if index and index != "relevance":
        params["index"] = index
    url = MODRINTH_API + "/search?" + urllib.parse.urlencode(params)
    data = _http_json(url, timeout=25)
    hits = data.get("hits") if isinstance(data, dict) else []
    if not isinstance(hits, list):
        hits = []
    out: List[Dict[str, Any]] = []
    for h in hits:
        if not isinstance(h, dict):
            continue
        out.append({
            "project_id": str(h.get("project_id") or h.get("id") or ""),
            "slug": str(h.get("slug") or ""),
            "title": str(h.get("title") or ""),
            "description": str(h.get("description") or ""),
            "downloads": int(h.get("downloads") or 0),
            "author": str(h.get("author") or ""),
            "icon_url": str(h.get("icon_url") or ""),
            "categories": list(h.get("categories") or []),
            "versions": list(h.get("versions") or []),
            "project_type": str(h.get("project_type") or "mod"),
        })
    return out


def _modrinth_project_versions(project_id: str, mc_version: str,
                               loaders: List[str]) -> List[Dict[str, Any]]:
    """获取 Modrinth 项目版本，按加载器与指定 MC 版本过滤。"""
    pid = urllib.parse.quote(str(project_id or "").strip())
    if not pid:
        return []
    data = _http_json(MODRINTH_API + "/project/" + pid + "/version", timeout=25)
    if not isinstance(data, list):
        return []
    want_mc = str(mc_version or "").strip()
    allowed = [str(x).lower() for x in loaders]
    out: List[Dict[str, Any]] = []
    for v in data:
        if not isinstance(v, dict):
            continue
        v_loaders = [str(x).lower() for x in (v.get("loaders") or [])]
        if not any(x in v_loaders for x in allowed):
            continue
        gvs = list(v.get("game_versions") or [])
        if want_mc and want_mc != "全部" and want_mc not in gvs:
            continue
        files = []
        for f in (v.get("files") or []):
            if not isinstance(f, dict):
                continue
            fn = str(f.get("filename") or "")
            if not fn.lower().endswith(".jar"):
                continue
            hashes = f.get("hashes") if isinstance(f.get("hashes"), dict) else {}
            files.append({
                "url": str(f.get("url") or ""),
                "filename": fn,
                "primary": bool(f.get("primary")),
                "size": int(f.get("size") or 0),
                "sha512": str(hashes.get("sha512") or ""),
                "sha1": str(hashes.get("sha1") or ""),
            })
        if not files:
            continue
        out.append({
            "id": str(v.get("id") or ""),
            "name": str(v.get("name") or v.get("version_number") or ""),
            "version_number": str(v.get("version_number") or ""),
            "version_type": str(v.get("version_type") or ""),
            "game_versions": gvs,
            "loaders": v_loaders,
            "date_published": str(v.get("date_published") or ""),
            "downloads": int(v.get("downloads") or 0),
            "files": files,
        })
    out.sort(key=lambda x: x.get("date_published") or "", reverse=True)
    return out


def get_plugin_versions(project_id: str, mc_version: str = "") -> List[Dict[str, Any]]:
    """获取项目可用插件版本，过滤为 Paper/Spigot/Bukkit 加载器与指定 MC 版本。"""
    return _modrinth_project_versions(project_id, mc_version, PLUGIN_LOADERS)


def search_server_mods(query: str = "", mc_version: str = "", loader: str = "",
                       limit: int = 15, index: str = "downloads") -> List[Dict[str, Any]]:
    """在 Modrinth 搜索 Forge / NeoForge / Fabric 服务端 MOD。"""
    ld = str(loader or "").strip().lower()
    if ld in SERVER_MOD_LOADERS:
        mod_facet = ["categories:%s" % ld]
    else:
        mod_facet = ["categories:%s" % x for x in SERVER_MOD_LOADERS]
    facets: List[List[str]] = [["project_type:mod"], mod_facet]
    if mc_version and mc_version != "全部":
        facets.append(["versions:%s" % mc_version])
    params = {
        "query": str(query or "").strip(),
        "limit": str(max(1, min(30, int(limit or 15)))),
        "facets": json.dumps(facets, separators=(",", ":"), ensure_ascii=False),
    }
    if index and index != "relevance":
        params["index"] = index
    url = MODRINTH_API + "/search?" + urllib.parse.urlencode(params)
    data = _http_json(url, timeout=25)
    hits = data.get("hits") if isinstance(data, dict) else []
    if not isinstance(hits, list):
        hits = []
    out: List[Dict[str, Any]] = []
    for h in hits:
        if not isinstance(h, dict):
            continue
        out.append({
            "project_id": str(h.get("project_id") or h.get("id") or ""),
            "slug": str(h.get("slug") or ""),
            "title": str(h.get("title") or ""),
            "description": str(h.get("description") or ""),
            "downloads": int(h.get("downloads") or 0),
            "author": str(h.get("author") or ""),
            "icon_url": str(h.get("icon_url") or ""),
            "categories": list(h.get("categories") or []),
            "versions": list(h.get("versions") or []),
            "project_type": str(h.get("project_type") or "mod"),
        })
    return out


def get_server_mod_versions(project_id: str, mc_version: str = "", loader: str = "") -> List[Dict[str, Any]]:
    """获取项目可用服务端 MOD 版本，过滤为 Forge / NeoForge / Fabric 加载器与指定 MC 版本。"""
    ld = str(loader or "").strip().lower()
    loaders = [ld] if ld in SERVER_MOD_LOADERS else list(SERVER_MOD_LOADERS)
    return _modrinth_project_versions(project_id, mc_version, loaders)


def pick_server_mod_file(version: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """从 Modrinth 版本中选出主 MOD JAR（优先 primary，排除 sources/javadoc）。"""
    return pick_plugin_file(version)


def pick_plugin_file(version: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """从 Modrinth 版本中选出主插件 JAR（优先 primary，排除 sources/javadoc）。"""
    files = [f for f in (version.get("files") or []) if isinstance(f, dict) and f.get("url")]
    if not files:
        return None
    good = []
    for f in files:
        fn = str(f.get("filename") or "").lower()
        if any(x in fn for x in ("-sources.jar", "-javadoc.jar", "-dev.jar", "-shadow.jar")):
            continue
        good.append(f)
    pool = good or files
    for f in pool:
        if f.get("primary"):
            return f
    return pool[0]


def _download_file_stream(url: str, dest: Path, progress_cb: Optional[Callable[[float, str], Any]] = None,
                          filename: str = "", sha512: str = "", timeout: int = 120) -> None:
    hdrs = {"User-Agent": USER_AGENT}
    total = 0
    done = 0
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(dest.name + ".tmp")
    try:
        if requests is not None:
            r = requests.get(url, headers=hdrs, stream=True, timeout=timeout)
            if r.status_code >= 400:
                raise PluginError("下载失败：HTTP %s" % r.status_code)
            total = int(r.headers.get("Content-Length") or 0)
            with open(str(tmp), "wb") as fh:
                for chunk in r.iter_content(chunk_size=65536):
                    if not chunk:
                        continue
                    fh.write(chunk)
                    done += len(chunk)
                    pct = (done * 100.0 / total) if total else 0.0
                    _progress_cb(progress_cb, pct, "下载 %s %s / %s" % (filename, _fmt_size(done), _fmt_size(total) if total else "?"))
        else:
            req = urllib.request.Request(url, headers=hdrs)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                total = int(resp.headers.get("Content-Length") or 0)
                with open(str(tmp), "wb") as fh:
                    while True:
                        chunk = resp.read(65536)
                        if not chunk:
                            break
                        fh.write(chunk)
                        done += len(chunk)
                        pct = (done * 100.0 / total) if total else 0.0
                        _progress_cb(progress_cb, pct, "下载 %s %s / %s" % (filename, _fmt_size(done), _fmt_size(total) if total else "?"))
        if sha512:
            h = hashlib.sha512()
            with open(str(tmp), "rb") as fh:
                while True:
                    buf = fh.read(1024 * 1024)
                    if not buf:
                        break
                    h.update(buf)
            if h.hexdigest().lower() != str(sha512).lower():
                raise PluginError("插件文件 SHA-512 校验失败，可能下载不完整，请重试。")
        os.replace(str(tmp), str(dest))
        _progress_cb(progress_cb, 100.0, "下载完成：%s（%s）" % (filename, _fmt_size(done)))
    except Exception:
        try:
            if tmp.exists():
                tmp.unlink()
        except Exception:
            pass
        raise


def download_plugin(server_dir: Any, url: str, filename: str, sha512: str = "",
                    version_label: str = "",
                    progress_cb: Optional[Callable[[float, str], Any]] = None,
                    log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """在线下载并安装插件到 server_dir/plugins。"""
    fn = _safe_filename(filename)
    pdir = plugins_dir(server_dir, True)
    tmp_dl = pdir / (".pymc_dl_" + fn + ".tmp")
    _log_cb(log_cb, "开始下载插件：%s%s" % (fn, (" · " + version_label) if version_label else ""))
    _download_file_stream(url, tmp_dl, progress_cb=progress_cb, filename=fn, sha512=sha512)
    # tmp_dl 没有 .jar 后缀，先校验再复制成 .jar 安装
    check = read_plugin_metadata(tmp_dl)
    if not check.get("valid"):
        try:
            tmp_dl.unlink()
        except Exception:
            pass
        raise PluginError("下载的文件不是有效的服务端插件 JAR（%s）" % (check.get("error") or "缺少 plugin.yml"))
    final_src = pdir / fn
    os.replace(str(tmp_dl), str(final_src))
    res = install_plugin_jar(server_dir, final_src, overwrite=True, log_cb=log_cb)
    res["size"] = final_src.stat().st_size if final_src.is_file() else 0
    return res


def download_server_mod(server_dir: Any, url: str, filename: str, sha512: str = "",
                        version_label: str = "",
                        progress_cb: Optional[Callable[[float, str], Any]] = None,
                        log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """在线下载并安装服务端 MOD 到 server_dir/mods。"""
    fn = _safe_filename(filename)
    mdir = mods_dir(server_dir, True)
    tmp_dl = mdir / (".pymc_dl_" + fn + ".tmp")
    _log_cb(log_cb, "开始下载服务端 MOD：%s%s" % (fn, (" · " + version_label) if version_label else ""))
    _download_file_stream(url, tmp_dl, progress_cb=progress_cb, filename=fn, sha512=sha512, timeout=600)
    check = read_mod_metadata(tmp_dl, filename=fn)
    if not check.get("valid"):
        try:
            tmp_dl.unlink()
        except Exception:
            pass
        raise PluginError("下载的文件不是有效的 MOD JAR（%s）" % (check.get("error") or "缺少 mods.toml"))
    final_src = mdir / fn
    os.replace(str(tmp_dl), str(final_src))
    res = install_server_mod_jar(server_dir, final_src, overwrite=True, log_cb=log_cb)
    res["size"] = final_src.stat().st_size if final_src.is_file() else 0
    return res


def github_plugin_url(filename: str) -> str:
    """内置插件在 GitHub 仓库中的 raw 下载地址。"""
    return GITHUB_RAW_PLUGINS_URL + "/" + urllib.parse.quote(str(filename))


def _github_fetch_bytes(url: str, timeout: float = 10.0) -> bytes:
    """从 GitHub 下载小文件；旧版 Python / 旧证书环境会自动降级为免证书校验重试。"""
    hdrs = {"User-Agent": USER_AGENT, "Accept": "application/octet-stream, */*",
            "Cache-Control": "no-cache"}

    def check_status(code: int, content: bytes) -> bytes:
        if code == 404:
            raise PluginError("GitHub 上不存在该文件（HTTP 404）")
        if code >= 400:
            raise PluginError("GitHub 返回 HTTP %s" % code)
        return content

    if requests is not None:
        try:
            r = requests.get(url, headers=hdrs, timeout=timeout)
            return check_status(int(r.status_code), r.content)
        except PluginError:
            raise
        except Exception as e:
            err = str(e).lower()
            if ("certificate" in err) or ("ssl" in err) or ("cert" in err):
                try:
                    import urllib3  # type: ignore
                    urllib3.disable_warnings()
                except Exception:
                    pass
                try:
                    r = requests.get(url, headers=hdrs, timeout=timeout, verify=False)
                    return check_status(int(r.status_code), r.content)
                except PluginError:
                    raise
                except Exception as e2:
                    raise PluginError("连接 GitHub 失败：%s" % e2)
            raise PluginError("连接 GitHub 失败：%s" % e)
    req = urllib.request.Request(url, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.read()
    except urllib.error.HTTPError as e:
        if int(getattr(e, "code", 0) or 0) == 404:
            raise PluginError("GitHub 上不存在该文件（HTTP 404）")
        raise PluginError("GitHub 返回 HTTP %s" % getattr(e, "code", "?"))
    except Exception as e:
        err = str(e).lower()
        if ("certificate" in err) or ("ssl" in err) or ("cert" in err):
            try:
                import ssl
                ctx = ssl._create_unverified_context()
                with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
                    return resp.read()
            except urllib.error.HTTPError as e2:
                if int(getattr(e2, "code", 0) or 0) == 404:
                    raise PluginError("GitHub 上不存在该文件（HTTP 404）")
                raise PluginError("GitHub 返回 HTTP %s" % getattr(e2, "code", "?"))
            except Exception as e3:
                raise PluginError("连接 GitHub 失败：%s" % e3)
        raise PluginError("连接 GitHub 失败：%s" % e)


def _file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(str(path), "rb") as fh:
        while True:
            buf = fh.read(65536)
            if not buf:
                break
            h.update(buf)
    return h.hexdigest()


def update_builtin_plugins_from_github(server_dir: Any, install_missing: bool = True,
                                       timeout: float = 10.0, total_timeout: float = 30.0,
                                       log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """从 GitHub 仓库检查内置插件并更新已安装的插件。

    * 通过比较文件 SHA-256 判断是否有更新，不依赖版本号变化；
    * 更新时保留原来的启用 / 停用状态；
    * install_missing=True 时把缺失的内置插件也一并安装；
    * 任何网络错误只记录在 errors 中，不会删除或破坏本地插件。
    """
    pdir = plugins_dir(server_dir, True)
    out: Dict[str, Any] = {"updated": [], "installed": [], "unchanged": [], "skipped": [],
                           "errors": [], "checked": 0, "server_dir": str(server_dir)}
    deadline = time.time() + max(5.0, float(total_timeout or 30.0))
    any_fetch_ok = False
    for idx, info in enumerate(BUILTIN_PLUGINS):
        jar = str(info.get("jar") or "")
        name = str(info.get("name") or jar)
        if not jar:
            continue
        existing = _find_plugin_file(server_dir, jar)
        if existing is None and not install_missing:
            out["skipped"].append(name)
            continue
        remaining = deadline - time.time()
        if remaining <= 1.0:
            out["errors"].append("%s：连接 GitHub 超时，已停止检查剩余插件" % name)
            break
        req_timeout = max(2.0, min(float(timeout or 10.0), remaining))
        try:
            data = _github_fetch_bytes(github_plugin_url(jar), timeout=req_timeout)
        except PluginError as e:
            msg = str(e)
            out["errors"].append("%s：%s" % (name, msg))
            if msg.startswith("连接 GitHub 失败"):
                break
            continue
        if not data or len(data) < 100:
            out["errors"].append("%s：GitHub 返回的文件为空或过小" % name)
            continue
        any_fetch_ok = True
        out["checked"] = int(out["checked"]) + 1
        tmpdir = tempfile.mkdtemp(prefix="pymc_gh_")
        try:
            tmp_jar = Path(tmpdir) / jar
            tmp_jar.write_bytes(data)
            check = read_plugin_metadata(tmp_jar)
            if not check.get("valid"):
                out["errors"].append("%s：GitHub 上的文件不是有效的插件 JAR（%s）" % (
                    name, check.get("error") or "缺少 plugin.yml"))
                continue
            existing_now = _find_plugin_file(server_dir, jar)
            was_disabled = bool(existing_now is not None and _is_disabled_name(existing_now.name))
            if existing_now is not None:
                try:
                    if existing_now.stat().st_size == len(data) and _file_sha256(existing_now) == hashlib.sha256(data).hexdigest():
                        out["unchanged"].append(name)
                        continue
                except Exception:
                    pass
            try:
                res = install_plugin_jar(server_dir, tmp_jar, overwrite=True, log_cb=None)
                if was_disabled and res.get("filename") and not _is_disabled_name(res["filename"]):
                    res["filename"] = disable_plugin(server_dir, res["filename"])
            except Exception as e:
                out["errors"].append("%s：写入插件目录失败（服务端可能正在运行，请关闭服务端后重试）：%s" % (
                    name, e))
                continue
            if existing_now is not None:
                out["updated"].append(name)
                _log_cb(log_cb, "已从 GitHub 更新插件：%s（%s）" % (name, jar))
            else:
                out["installed"].append(name)
                _log_cb(log_cb, "已从 GitHub 安装插件：%s（%s）" % (name, jar))
        finally:
            shutil.rmtree(tmpdir, ignore_errors=True)
    if not any_fetch_ok and out["errors"] and not out["updated"] and not out["installed"] and not out["unchanged"]:
        out["offline"] = True
    return out


def auto_update_builtin_plugins_from_github(server_dir: Any, timeout: float = 5.0,
                                            total_timeout: float = 12.0,
                                            log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """服务端启动前自动调用：只更新服务端里已经安装的 PythonMC 内置插件，不新增插件。"""
    return update_builtin_plugins_from_github(server_dir, install_missing=False,
                                              timeout=timeout, total_timeout=total_timeout,
                                              log_cb=log_cb)


def selftest() -> List[Tuple[str, bool]]:
    """插件管理模块自检，不联网、只操作临时目录。"""
    import tempfile
    results: List[Tuple[str, bool]] = []
    results.append(("version_normalize", normalize_version("1.5.15.0") == "1.6.5.0"))
    results.append(("version_bump", bump_feature_version("1.6.5.0", 9) == "1.7.4.0"))
    results.append(("version_carry_minor", normalize_version("1.100.11.0") == "2.1.1.0"))
    with tempfile.TemporaryDirectory() as td:
        sd = Path(td) / "Server"
        done = install_bundled_plugins(sd, overwrite=False, script_dir=Path(__file__).resolve().parent)
        results.append(("bundled_count", len(done) == len(BUILTIN_PLUGINS)))
        rows = list_installed_plugins(sd)
        results.append(("installed_rows", len(rows) == len(BUILTIN_PLUGINS) and all(r["valid"] for r in rows)))
        rows2 = list_installed_plugins(sd)
        fn = "PythonMCEconomy.jar"
        disabled = disable_plugin(sd, fn)
        row_econ = [r for r in list_installed_plugins(sd) if r["base_name"].lower() == fn.lower()]
        results.append(("disable", disabled.endswith(".disabled") and bool(row_econ) and not row_econ[0]["enabled"]))
        enabled = enable_plugin(sd, disabled)
        results.append(("enable", enabled == fn))
        install_bundled_plugins(sd, overwrite=False, script_dir=Path(__file__).resolve().parent)
        results.append(("skip_existing", len(list_installed_plugins(sd)) == len(BUILTIN_PLUGINS)))
        delete_plugin(sd, enabled)
        results.append(("delete", len(list_installed_plugins(sd)) == len(BUILTIN_PLUGINS) - 1))
        st = bundled_plugins_status(sd, script_dir=Path(__file__).resolve().parent)
        results.append(("status", st[0]["installed"] is False and st[0]["enabled"] is False
                        and all(x["available"] for x in st)))
        # 服务端 MOD 管理自检：构造一个最小 Forge mods.toml 压缩包
        zpath = Path(td) / "demo-mod-1.0.jar"
        with zipfile.ZipFile(str(zpath), "w") as zf:
            zf.writestr("META-INF/mods.toml",
                        'modLoader="javafml"\n[[mods]]\nmodId="demomod"\nversion="1.0"\n'
                        'displayName="Demo Mod"\ndescription=\'\'\'示例 MOD\'\'\'\n')
        mres = install_server_mod_jar(sd, zpath, overwrite=True)
        results.append(("mod_install", mres.get("mod_id") == "demomod" and mres.get("loader") == "Forge"))
        mrows = list_installed_mods(sd)
        results.append(("mod_list", len(mrows) == 1 and mrows[0]["valid"] and mrows[0]["name"] == "Demo Mod"))
        mdis = disable_mod(sd, mres["filename"])
        mrows2 = list_installed_mods(sd)
        results.append(("mod_disable", mdis.endswith(".disabled") and mrows2[0]["enabled"] is False))
        mena = enable_mod(sd, mdis)
        results.append(("mod_enable", mena == mres["filename"] and list_installed_mods(sd)[0]["enabled"]))
        # 同 modId 另一文件名覆盖安装时应清理旧版本
        zpath2 = Path(td) / "demo-mod-2.0.jar"
        with zipfile.ZipFile(str(zpath2), "w") as zf:
            zf.writestr("META-INF/neoforge.mods.toml",
                        '[[mods]]\nmodId="demomod"\nversion="2.0"\ndisplayName="Demo Mod 2"\n')
        mres2 = install_server_mod_jar(sd, zpath2, overwrite=True)
        results.append(("mod_replace", len(mres2.get("replaced") or []) == 1 and len(list_installed_mods(sd)) == 1))
        delete_mod(sd, mres2["filename"])
        results.append(("mod_delete", len(list_installed_mods(sd)) == 0))
        bad = Path(td) / "notamod.jar"
        with zipfile.ZipFile(str(bad), "w") as zf:
            zf.writestr("plugin.yml", "name: Fake\n")
        results.append(("mod_reject_invalid", (not read_mod_metadata(bad).get("valid"))))
    return results


if __name__ == "__main__":
    ok_all = True
    for nm, ok in selftest():
        print(("OK  " if ok else "FAIL") + " " + nm)
        ok_all = ok_all and ok
    sys.exit(0 if ok_all else 1)
