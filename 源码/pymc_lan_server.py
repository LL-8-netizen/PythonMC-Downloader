# -*- coding: utf-8 -*-
"""PythonMC 全能下载器 v1.5.15.0 局域网共享服务器。

功能：
- 在启动器内一键开启局域网 HTTP 服务器（默认端口 1000，监听 0.0.0.0）；
- 局域网内的电脑用浏览器打开 http://<本机局域网IP>:1000/ 即可下载：
  * 某个 Minecraft 版本的完整包：该版本 + 依赖库 + 资源文件 + 匹配的 Java + 启动脚本，
    全部放在同一个文件夹内；启动脚本会为 Windows / macOS / Linux 自动创建桌面图标；
  * 单独下载 Java 运行环境；
  * PythonMC 大号皮肤资源包；
  * 启动器本体的 EXE / MSI / 命令行版（找到哪个就提供哪个）。
- 版本包采用“边打包边发送”的流式 ZIP，不占额外磁盘空间，适合老电脑。
"""

from __future__ import annotations

import html
import io
import json
import os
import re
import shlex
import socket
import sys
import threading
import time
import urllib.parse
import zipfile
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from socketserver import ThreadingMixIn
from typing import Any, Callable, Dict, Iterable, List, Optional, Tuple

LAN_VERSION = "1.5.15.0"
DEFAULT_LAN_PORT = 1000
SKIN_PACK_NAME = "PythonMC自定义皮肤.zip"
CHUNK = 256 * 1024

try:
    import pymc_v15_backend as _v15  # type: ignore
except Exception:  # pragma: no cover
    _v15 = None  # type: ignore


# ---------------------------------------------------------------------------
# 基础工具
# ---------------------------------------------------------------------------
def safe_filename(text: Any, maxlen: int = 64) -> str:
    s = re.sub(r"[^A-Za-z0-9._\-\u4e00-\u9fff]+", "_", str(text or "").strip()).strip("._")
    return (s or "package")[:maxlen]


def url_quote_seg(text: Any) -> str:
    return urllib.parse.quote(str(text), safe="")


def _is_private_ipv4(ip: str) -> bool:
    return (ip.startswith("192.168.") or ip.startswith("10.")
            or bool(re.match(r"^172\.(1[6-9]|2\d|3[01])\.", ip)))


def get_lan_ipv4_addresses() -> List[str]:
    """返回本机可能的局域网 IPv4 地址（默认出口网卡优先，其次私有网段）。"""
    cands: List[str] = []
    primary = ""

    def add(ip: Any) -> None:
        try:
            s = str(ip).strip()
            if not s or s.startswith("127.") or s.startswith("169.254.") or s == "0.0.0.0":
                return
            parts = s.split(".")
            if len(parts) != 4:
                return
            for p in parts:
                if not p.isdigit() or not (0 <= int(p) <= 255):
                    return
            if s not in cands:
                cands.append(s)
        except Exception:
            pass

    try:
        tmp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            # 不发送数据，只让系统选出默认出口网卡地址
            tmp.connect(("10.255.255.255", 1))
            primary = str(tmp.getsockname()[0])
            add(primary)
        finally:
            tmp.close()
    except Exception:
        pass
    try:
        host = socket.gethostname()
        for info in socket.getaddrinfo(host, None, socket.AF_INET):
            add(info[4][0])
    except Exception:
        pass
    try:
        add(socket.gethostbyname(socket.gethostname()))
    except Exception:
        pass

    def rank(ip: str) -> Tuple[int, int, str]:
        is_primary = 0 if (primary and ip == primary) else 1
        if ip.startswith("192.168."):
            return (is_primary, 0, ip)
        if ip.startswith("10."):
            return (is_primary, 1, ip)
        if re.match(r"^172\.(1[6-9]|2\d|3[01])\.", ip):
            return (is_primary, 2, ip)
        return (is_primary, 3, ip)

    cands.sort(key=rank)
    return cands


def _windows_adapter_map() -> Dict[str, str]:
    """Windows 下解析 ipconfig，得到 IP -> 网卡名称（失败时返回空字典）。"""
    mapping: Dict[str, str] = {}
    if os.name != "nt":
        return mapping
    try:
        import subprocess
        res = subprocess.run(["ipconfig"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=5,
                             creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        raw = res.stdout or b""
        text = ""
        for enc in ("gbk", "utf-8", "cp936", "mbcs"):
            try:
                text = raw.decode(enc)
                break
            except Exception:
                continue
        if not text:
            text = raw.decode("utf-8", errors="ignore")
        cur = ""
        for line in text.splitlines():
            s = line.rstrip()
            if not s.strip():
                continue
            # 网卡标题行：顶格且以冒号结尾，例如“无线局域网适配器 WLAN:”
            if not line[:1].isspace() and s.endswith(":") and any(
                    k in s for k in ("适配器", "adapter", "Adapter", "连接", "网络")):
                cur = re.sub(r"^.*?(适配器|adapter|Adapter|连接)\s*", "", s[:-1]).strip() or s[:-1].strip()
                continue
            m = re.search(r"(?:IPv4\s*地址|IPv4\s*Address|IP\s*Address|IP\s*地址)[^:：]*[:：]\s*([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)", s, re.I)
            if m and cur:
                mapping[m.group(1)] = cur
    except Exception:
        pass
    return mapping


def get_lan_interfaces() -> List[Dict[str, Any]]:
    """返回可供选择的局域网服务端地址列表。

    每项：{"ip", "name", "label", "primary", "private"}；顺序为默认出口网卡优先。
    服务端实际仍监听 0.0.0.0（所有网卡都能访问），这里选择的是用于显示 / 复制的“服务端地址”。
    """
    ips = get_lan_ipv4_addresses()
    names = _windows_adapter_map()
    out: List[Dict[str, Any]] = []
    for idx, ip in enumerate(ips):
        name = names.get(ip) or ("局域网地址 %d" % (idx + 1))
        badge = "（默认出口）" if idx == 0 else ""
        label = "%s · %s%s" % (ip, name, badge)
        out.append({"ip": ip, "name": name, "label": label, "primary": idx == 0,
                    "private": _is_private_ipv4(ip)})
    return out


def get_primary_lan_ip() -> str:
    ips = get_lan_ipv4_addresses()
    return ips[0] if ips else "127.0.0.1"


def test_local_listener(host: str, port: int, timeout: float = 1.2) -> Tuple[bool, str]:
    try:
        with socket.create_connection((str(host), int(port)), timeout=timeout):
            return True, "连接成功"
    except Exception as exc:
        return False, str(exc)


def show_windows_firewall_rule() -> Tuple[bool, str]:
    """检查局域网共享防火墙规则是否存在（仅用于诊断）。"""
    if os.name != "nt":
        return True, "非 Windows 系统"
    if os.environ.get("PYMC_NO_FIREWALL"):
        return True, "已跳过防火墙检查"
    try:
        import subprocess
        res = subprocess.run(
            ["netsh", "advfirewall", "firewall", "show", "rule", "name=" + _FIREWALL_RULE_NAME],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=6,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        raw = res.stdout or b""
        text = raw.decode("gbk", errors="ignore") if os.name == "nt" else raw.decode("utf-8", errors="ignore")
        if res.returncode == 0 and ("PythonMC" in text or "LocalPort" in text or "本地端口" in text):
            m = re.search(r"(?:LocalPort|本地端口)[^\n]*?(\d+)", text)
            return True, ("防火墙规则已存在（本地端口 %s）" % m.group(1)) if m else "防火墙规则已存在"
        return False, "未找到 PythonMC 局域网共享防火墙规则（非管理员时可能无法添加）"
    except Exception as exc:
        return False, "检查防火墙规则失败：%s" % exc


def diagnose_lan_server(share: Optional["LanShareServer"]) -> Dict[str, Any]:
    """检测局域网共享服务端是否真的可连接，返回中文诊断信息。"""
    lines: List[str] = []
    if share is None or not share.running:
        return {"ok": False, "title": "服务端没有运行",
                "lines": ["局域网共享服务端当前是停止状态，所以其他电脑打不开服务器链接。",
                          "点击「开启局域网服务器」或「复制服务器链接」（会自动先开启服务端）。",
                          "如果希望每次打开启动器都自动开启，请勾选「启动器打开时自动开启局域网服务端」。"]}
    port = int(share.port)
    ip = share.primary_ip()
    ok_local, err_local = test_local_listener("127.0.0.1", port)
    ok_lan, err_lan = test_local_listener(ip, port)
    if ok_local and ok_lan:
        lines.append("本机检测：127.0.0.1:%d 与 %s:%d 都可以连接。" % (port, ip, port))
    elif ok_local:
        lines.append("本机 127.0.0.1:%d 可以连接，但 %s:%d 无法连接：说明选择的网卡 IP 不对，或该网卡已被禁用。请在「服务端地址」下拉框换一个地址后重试。" % (port, ip, port))
    else:
        lines.append("本机也无法连接 127.0.0.1:%d：%s。请先停止再重新开启局域网服务器。" % (port, err_local))
    if share.port_changed:
        lines.append("请求的端口 %d 已被占用，已自动改用空闲端口 %d；请使用新链接，不要再用旧端口。" % (share.requested_port, port))
    fw_ok, fw_msg = show_windows_firewall_rule()
    lines.append("防火墙：" + fw_msg + ("。" if not fw_msg.endswith("。") else ""))
    if not fw_ok:
        lines.append("如果其他电脑还是连不上：请右键启动器「以管理员身份运行」后重新开启服务端（会自动添加只允许本地子网的防火墙规则），或手动允许 PythonMC。")
    if share.firewall_status:
        lines.append("启动时防火墙状态：" + str(share.firewall_status))
    lines.append("其他电脑请连接同一个路由器 / Wi-Fi（或同一手机热点），在浏览器输入：%s" % share.primary_url())
    lines.append("如果两台电脑在不同 Wi-Fi、开了 AP 隔离 / 访客网络，或者电脑装了第三方安全软件拦截，也会导致局域网互相连不上。")
    return {"ok": bool(ok_local and ok_lan), "title": "服务端连接正常" if (ok_local and ok_lan) else "服务端检测发现问题", "lines": lines}


def java_home_from_exe(java_exe: Any) -> Optional[Path]:
    """从 java / java.exe 路径反推 JAVA_HOME（macOS 归一到 Contents/Home）。"""
    try:
        p = Path(str(java_exe)).expanduser()
        if p.name.lower() not in ("java", "java.exe"):
            cand = p / "bin" / ("java.exe" if os.name == "nt" else "java")
            if cand.is_file():
                p = cand
            else:
                return None
        home = p.parent.parent
        if not (home / "bin").is_dir():
            # 符号链接或 macOS 布局
            for parent in (home, home.parent, home.parent.parent):
                if (parent / "Contents" / "Home" / "bin").is_dir():
                    return parent / "Contents" / "Home"
                if (parent / "bin").is_dir():
                    return parent
            return None
        if (home.parent / "Contents" / "Home") == home:
            return home
        return home
    except Exception:
        return None


_JAVA_SKIP_DIRS = {"jmods", "include", "man", "demo", "demos", "sample", "samples", "src"}
_JAVA_SKIP_FILES = {"src.zip", "ct.sym"}


def iter_java_runtime_files(java_home: Any) -> Iterable[Tuple[Path, str]]:
    """遍历 Java 运行所需文件（跳过 jmods / include / src.zip 等开发用大文件）。"""
    home = Path(str(java_home))
    for root, dirs, files in os.walk(str(home)):
        rel_root = os.path.relpath(root, str(home))
        rel_root = "" if rel_root == "." else rel_root.replace("\\", "/")
        top = rel_root.split("/")[0].lower() if rel_root else ""
        dirs[:] = [d for d in dirs if d.lower() not in ("__pycache__",) and not (not rel_root and d.lower() in _JAVA_SKIP_DIRS)]
        for fn in files:
            if not rel_root and fn.lower() in _JAVA_SKIP_FILES:
                continue
            if fn.lower().endswith(".pymc.tmp"):
                continue
            p = Path(root) / fn
            rel = (rel_root + "/" + fn) if rel_root else fn
            yield p, rel


def estimate_java_size(java_home: Any) -> int:
    total = 0
    try:
        for p, _rel in iter_java_runtime_files(java_home):
            try:
                total += p.stat().st_size
            except Exception:
                pass
    except Exception:
        pass
    return total


def human_size(n: Any) -> str:
    try:
        v = float(n or 0)
    except Exception:
        v = 0.0
    if v < 1024:
        return "%d B" % int(v)
    if v < 1024 * 1024:
        return "%.1f KB" % (v / 1024.0)
    if v < 1024 * 1024 * 1024:
        return "%.1f MB" % (v / 1024.0 / 1024.0)
    return "%.2f GB" % (v / 1024.0 / 1024.0 / 1024.0)


def discover_launcher_files(app_home: Any, frozen_exe: Any = None) -> List[Dict[str, Any]]:
    """找出可供局域网下载的启动器文件（GUI EXE / MSI / CLI EXE）。"""
    items: List[Dict[str, Any]] = []
    seen = set()

    def add(fid: str, path: Any, label: str, desc: str) -> None:
        try:
            p = Path(str(path))
            if not p.is_file():
                return
            key = str(p.resolve()).lower() if os.name == "nt" else str(p.resolve())
            if key in seen:
                return
            seen.add(key)
            items.append({"id": fid, "name": p.name, "label": label, "desc": desc,
                          "path": str(p), "size": p.stat().st_size})
        except Exception:
            pass

    if frozen_exe:
        add("gui", frozen_exe, "启动器（图形界面版 EXE）", "下载后直接运行，无需安装 Python")
    home = Path(str(app_home))
    add("gui", home / "PythonMC全能下载器.exe", "启动器（图形界面版 EXE）", "下载后直接运行，无需安装 Python")
    add("msi", home / "PythonMC全能下载器_安装包.msi", "启动器安装包（MSI）", "Windows 安装包，安装后可开始菜单 / 桌面启动")
    add("cli", home / "PythonMC全能下载器_命令行版.exe", "启动器（命令行轻量版 EXE）", "无窗口轻量版，适合低配电脑")
    return items


# ---------------------------------------------------------------------------
# 启动参数可移植化 & 启动脚本生成
# ---------------------------------------------------------------------------
def make_portable_argv(argv: List[str], java_exe: str, java_home: str, game_dir: str) -> List[str]:
    """把启动器生成的绝对路径 argv 改成 {JAVA} / {GAME} 占位符，便于在其他电脑运行。"""
    gd_variants = [game_dir, game_dir.replace("\\", "/"), game_dir.replace("/", "\\")]
    resolved = ""
    try:
        resolved = str(Path(game_dir).resolve())
        gd_variants.extend([resolved, resolved.replace("\\", "/")])
    except Exception:
        pass
    jh_variants = [java_home, java_home.replace("\\", "/")]
    jexe_variants = [java_exe, java_exe.replace("\\", "/")]
    try:
        rj = str(Path(java_exe).resolve())
        rjh = str(Path(java_home).resolve())
        jexe_variants.extend([rj, rj.replace("\\", "/")])
        jh_variants.extend([rjh, rjh.replace("\\", "/")])
    except Exception:
        pass
    out: List[str] = []
    gd_prefixes = sorted(set([x for x in gd_variants if x]), key=len, reverse=True)
    jh_prefixes = sorted(set([x for x in jh_variants if x]), key=len, reverse=True)
    jexe_set = set(x for x in jexe_variants if x)

    def convert_paths(text: str) -> str:
        for pre in gd_prefixes:
            if pre and pre in text:
                text = text.replace(pre, "{GAME}")
        for pre in jh_prefixes:
            if pre and pre in text:
                text = text.replace(pre, "{JAVA_HOME}")
        return text

    for i, tok in enumerate(argv):
        t = str(tok)
        if i == 0 and t in jexe_set:
            out.append("{JAVA}")
            continue
        if t in jexe_set:
            out.append("{JAVA}")
            continue
        t = convert_paths(t)
        # 路径分隔符统一：Windows 下保留反斜杠，Unix 下保留斜杠
        if os.name == "nt":
            t = t.replace("{GAME}/", "{GAME}\\").replace("{JAVA_HOME}/", "{JAVA_HOME}\\")
        else:
            t = t.replace("{GAME}\\", "{GAME}/").replace("{JAVA_HOME}\\", "{JAVA_HOME}/")
        out.append(t)
    return out


def _icon_bytes(snapshot: Dict[str, Any], name: str = "grass_block.ico") -> Optional[bytes]:
    cands: List[Path] = []
    ico_path = snapshot.get("icon_ico")
    if ico_path:
        cands.append(Path(str(ico_path)))
    png_path = snapshot.get("icon_png")
    if png_path:
        cands.append(Path(str(png_path)))
    for base in (snapshot.get("assets_dir"), snapshot.get("app_home"), snapshot.get("module_dir")):
        if base:
            cands.append(Path(str(base)) / "assets" / name)
            cands.append(Path(str(base)) / name)
    try:
        cands.append(Path(__file__).resolve().parent.parent / "assets" / name)
    except Exception:
        pass
    for p in cands:
        try:
            if p.is_file():
                return p.read_bytes()
        except Exception:
            pass
    return None


def generate_scripts(spec: Dict[str, Any], folder: str, snapshot: Dict[str, Any]) -> Dict[str, bytes]:
    """生成 Windows / macOS / Linux 启动脚本与桌面图标创建脚本。当前系统对应的脚本会真实可用。"""
    out: Dict[str, bytes] = {}
    vid = str(spec.get("version_id") or "Minecraft")
    argv = list(spec.get("portable_argv") or spec.get("argv") or [])
    if not argv:
        raise RuntimeError("启动参数为空，无法生成启动脚本")
    player = str(spec.get("player") or "Player")
    shortcut_name = "Minecraft " + re.sub(r'[\\/:*?"<>|]+', " ", vid).strip()[:40]
    readme = (
        "PythonMC Minecraft 便携启动包\n"
        "============================\n\n"
        "版本：Minecraft %s\n"
        "玩家名：%s（离线模式；联机请使用正版账号启动器）\n\n"
        "使用方法：\n"
        "1. 把整个压缩包解压到任意文件夹（路径尽量不要含特殊符号）。\n"
        "2. Windows 双击「启动Minecraft.bat」；macOS 双击「启动Minecraft.command」；Linux 运行「启动Minecraft.sh」。\n"
        "3. 首次启动会自动在桌面创建一个带草方块图标的快捷方式，以后直接双击桌面图标即可进入游戏。\n"
        "4. 包内已包含：.minecraft（版本、依赖库、资源文件、MOD、options.txt）、runtime（Java 运行环境）、启动脚本。\n\n"
        "说明：\n"
        "- options.txt 已设置 lang:zh_cn（简体中文），并自动装载 PythonMC自定义皮肤.zip 大号皮肤资源包。\n"
        "- 启动脚本使用包内 runtime 下的 Java，不依赖本机已安装的 Java。\n"
        "- 如果双击后闪退，请确认压缩包已完整解压，并查看 .minecraft\\logs 下的日志。\n"
    ) % (vid, player)
    out["README.txt"] = readme.encode("utf-8-sig")
    out["启动说明.txt"] = readme.encode("utf-8-sig")

    if os.name == "nt" or True:
        # Windows 启动脚本 + 桌面图标 VBS（Win7 / Win10 原生支持 VBScript，不依赖 PowerShell）
        tokens = []
        for tok in argv:
            if tok == "{JAVA}":
                continue  # 由 JAVA 变量传入
            t = str(tok).replace("{GAME}", "%GAME%").replace("{JAVA_HOME}", "%JAVA_HOME%").replace("{JAVA}", "%JAVA%")
            t = t.replace('"', '\\"')
            tokens.append('"%s"' % t)
        args_line = " ".join(tokens)
        bat = (
            "@echo off\r\n"
            "chcp 65001 >nul\r\n"
            "setlocal EnableExtensions\r\n"
            "title Minecraft %s\r\n"
            "cd /d \"%%~dp0\"\r\n"
            "set \"GAME=%%~dp0.minecraft\"\r\n"
            "set \"JAVA_HOME=%%~dp0runtime\"\r\n"
            "set \"JAVA=%%JAVA_HOME%%\\bin\\javaw.exe\"\r\n"
            "if not exist \"%%JAVA%%\" set \"JAVA=%%JAVA_HOME%%\\bin\\java.exe\"\r\n"
            "if not exist \"%%JAVA%%\" (\r\n"
            "  echo [错误] 找不到包内的 Java：%%JAVA%%\r\n"
            "  echo 请确认压缩包已完整解压，没有只复制单个文件。\r\n"
            "  pause\r\n"
            "  exit /b 1\r\n"
            ")\r\n"
            "if not exist \"%%GAME%%\\versions\\%s\\%s.jar\" (\r\n"
            "  echo [提示] 未找到版本主文件，仍尝试启动，请确认压缩包完整解压。\r\n"
            ")\r\n"
            "if exist \"%%~dp0创建桌面图标.vbs\" wscript //nologo \"%%~dp0创建桌面图标.vbs\" >nul 2>nul\r\n"
            "cd /d \"%%GAME%%\"\r\n"
            "start \"\" \"%%JAVA%%\" %s\r\n"
            "exit /b 0\r\n"
        ) % (vid.replace("%", "%%"), vid.replace("%", "%%"), vid.replace("%", "%%"), args_line)
        out["启动Minecraft.bat"] = bat.encode("utf-8")
        vbs = (
            "Option Explicit\r\n"
            "Dim sh, fso, base, desk, lnk, target, iconPath\r\n"
            "Set sh = CreateObject(\"WScript.Shell\")\r\n"
            "Set fso = CreateObject(\"Scripting.FileSystemObject\")\r\n"
            "base = fso.GetParentFolderName(WScript.ScriptFullName)\r\n"
            "desk = sh.SpecialFolders(\"Desktop\")\r\n"
            "target = base & \"\\启动Minecraft.bat\"\r\n"
            "iconPath = base & \"\\icon.ico\"\r\n"
            "If Not fso.FileExists(target) Then WScript.Quit 0\r\n"
            "Set lnk = sh.CreateShortcut(desk & \"\\\" & \"%s\" & \".lnk\")\r\n"
            "lnk.TargetPath = target\r\n"
            "lnk.WorkingDirectory = base\r\n"
            "If fso.FileExists(iconPath) Then lnk.IconLocation = iconPath\r\n"
            "lnk.Description = \"Minecraft %s - PythonMC\"\r\n"
            "lnk.Save\r\n"
        ) % (shortcut_name.replace('"', ""), vid.replace('"', ""))
        out["创建桌面图标.vbs"] = vbs.encode("utf-16")
        ico = _icon_bytes(snapshot, "grass_block.ico")
        if ico:
            out["icon.ico"] = ico

    # macOS / Linux 启动脚本（在对应系统上运行时可用；同时也放进包里方便跨平台）
    def sh_tokens() -> List[str]:
        toks: List[str] = []
        for tok in argv:
            if tok == "{JAVA}":
                continue
            t = str(tok)
            t = t.replace("\\", "/") if os.name == "nt" else t
            t = t.replace('"', '\\"').replace("$", "\\$").replace("`", "\\`")
            t = t.replace("{GAME}", "$GAME").replace("{JAVA_HOME}", "$JAVA_HOME").replace("{JAVA}", "$JAVA")
            toks.append('"%s"' % t)
        return toks

    sh_args = " ".join(sh_tokens())
    common_head = (
        "#!/bin/bash\n"
        "DIR=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\n"
        "GAME=\"$DIR/.minecraft\"\n"
        "JAVA_HOME=\"$DIR/runtime\"\n"
        "JAVA=\"$JAVA_HOME/bin/java\"\n"
        "[ -x \"$JAVA\" ] || JAVA=\"$JAVA_HOME/Contents/Home/bin/java\"\n"
        "if [ ! -x \"$JAVA\" ]; then echo \"[错误] 找不到包内的 Java：$JAVA\"; exit 1; fi\n"
        "cd \"$GAME\" || exit 1\n"
    )
    cmd = common_head + (
        '# 首次启动：在桌面创建 Minecraft 快捷启动图标\n'
        'DESK=\"$HOME/Desktop\"\n'
        'mkdir -p \"$DESK\" 2>/dev/null || true\n'
        'LINK=\"$DESK/%s.command\"\n'
        'if [ ! -f \"$LINK\" ]; then\n'
        '  QDIR=$(printf "%%q" \"$DIR\")\n'
        '  printf \'#!/bin/bash\\ncd %%s\\nexec "./启动Minecraft.command"\\n\' \"$QDIR\" > \"$LINK\"\n'
        '  chmod +x \"$LINK\" 2>/dev/null || true\n'
        'fi\n'
        'exec \"$JAVA\" %s\n'
    ) % (shortcut_name.replace('"', "").replace("$", ""), sh_args)
    out["启动Minecraft.command"] = cmd.encode("utf-8")

    sh_linux = common_head + (
        '# 首次启动：在桌面创建 .desktop 图标（GNOME/KDE/XFCE 等）\n'
        'DESK=\"$HOME/Desktop\"; [ -d \"$DESK\" ] || DESK=\"$HOME/桌面\"\n'
        'if [ -d \"$DESK\" ]; then\n'
        '  DESKTOP_FILE=\"$DESK/%s.desktop\"\n'
        '  if [ ! -f \"$DESKTOP_FILE\" ]; then\n'
        '    {\n'
        '      echo \"[Desktop Entry]\"\n'
        '      echo \"Type=Application\"\n'
        '      echo \"Name=Minecraft %s\"\n'
        '      echo \"Exec=\\\"$DIR/启动Minecraft.sh\\\"\"\n'
        '      echo \"Path=$DIR\"\n'
        '      echo \"Icon=$DIR/icon.png\"\n'
        '      echo \"Terminal=false\"\n'
        '      echo \"Categories=Game;\"\n'
        '    } > \"$DESKTOP_FILE\"\n'
        '    chmod +x \"$DESKTOP_FILE\" 2>/dev/null || true\n'
        '  fi\n'
        'fi\n'
        'exec \"$JAVA\" %s\n'
    ) % (shortcut_name.replace('"', "").replace("$", ""), vid.replace('"', "").replace("$", ""), sh_args)
    out["启动Minecraft.sh"] = sh_linux.encode("utf-8")
    png = _icon_bytes(snapshot, "grass_block.png")
    if png:
        out["icon.png"] = png
    return out


# ---------------------------------------------------------------------------
# 打包条目
# ---------------------------------------------------------------------------
@dataclass
class BundleEntry:
    arcname: str
    path: Optional[str] = None
    data: Optional[bytes] = None
    mode: int = 0o644
    compress: int = zipfile.ZIP_STORED

    def size(self) -> int:
        if self.data is not None:
            return len(self.data)
        if self.path:
            try:
                return os.path.getsize(self.path)
            except Exception:
                return 0
        return 0


def _add_file(entries: List[BundleEntry], seen: set, arcname: str, path: Any, mode: int = 0o644,
              compress: int = zipfile.ZIP_STORED) -> None:
    key = arcname.lower() if os.name == "nt" else arcname
    if key in seen:
        return
    try:
        p = Path(str(path))
        if not p.is_file():
            return
    except Exception:
        return
    seen.add(key)
    entries.append(BundleEntry(arcname=arcname.replace("\\", "/"), path=str(p), mode=mode, compress=compress))


def _add_bytes(entries: List[BundleEntry], seen: set, arcname: str, data: bytes,
               mode: int = 0o644, compress: int = zipfile.ZIP_DEFLATED) -> None:
    key = arcname.lower() if os.name == "nt" else arcname
    if key in seen:
        return
    seen.add(key)
    entries.append(BundleEntry(arcname=arcname.replace("\\", "/"), data=data, mode=mode, compress=compress))


def _walk_files(root: Path, exclude_names: Tuple[str, ...] = ()) -> Iterable[Tuple[Path, str]]:
    if not root.is_dir():
        return
    for cur, dirs, files in os.walk(str(root)):
        dirs[:] = [d for d in dirs if d.lower() not in ("__pycache__", ".git")]
        rel = os.path.relpath(cur, str(root)).replace("\\", "/")
        for fn in files:
            low = fn.lower()
            if low.endswith((".pymc.tmp", ".tmp", ".log", ".lock")) or fn in exclude_names:
                continue
            p = Path(cur) / fn
            arc = fn if rel == "." else rel + "/" + fn
            yield p, arc


def _icon_file(snapshot: Dict[str, Any], ext: str) -> Optional[Path]:
    data = _icon_bytes(snapshot, "grass_block." + ext)
    if data is None:
        return None
    # 返回可读的原始路径（避免临时文件）
    for base in (snapshot.get("assets_dir"), snapshot.get("app_home"), snapshot.get("module_dir")):
        if base:
            p = Path(str(base)) / "assets" / ("grass_block." + ext)
            if p.is_file():
                return p
            p = Path(str(base)) / ("grass_block." + ext)
            if p.is_file():
                return p
    try:
        p = Path(__file__).resolve().parent.parent / "assets" / ("grass_block." + ext)
        if p.is_file():
            return p
    except Exception:
        pass
    return None


def _asset_entries(entries: List[BundleEntry], seen: set, gd: Path, asset_id: str, arc_prefix: str) -> None:
    idx_path = gd / "assets" / "indexes" / (asset_id + ".json")
    if not idx_path.is_file():
        return
    _add_file(entries, seen, arc_prefix + "assets/indexes/" + asset_id + ".json", idx_path)
    try:
        data = json.loads(idx_path.read_text(encoding="utf-8"))
    except Exception:
        return
    objects = data.get("objects") if isinstance(data, dict) else None
    if isinstance(objects, dict):
        for _name, obj in objects.items():
            if not isinstance(obj, dict):
                continue
            h = str(obj.get("hash") or "")
            if len(h) < 4 or "/" in h or "\\" in h or ".." in h:
                continue
            p = gd / "assets" / "objects" / h[:2] / h
            _add_file(entries, seen, arc_prefix + "assets/objects/" + h[:2] + "/" + h, p)
    # 旧版 virtual 资源
    virt = gd / "assets" / "virtual" / asset_id
    if virt.is_dir():
        for p, rel in _walk_files(virt):
            _add_file(entries, seen, arc_prefix + "assets/virtual/" + asset_id + "/" + rel, p)
    # 日志配置
    log_dir = gd / "assets" / "log_configs"
    if log_dir.is_dir():
        for p in log_dir.iterdir():
            if p.is_file():
                _add_file(entries, seen, arc_prefix + "assets/log_configs/" + p.name, p)


def _skin_pack_bytes(snapshot: Dict[str, Any]) -> bytes:
    if _v15 is None:
        raise RuntimeError("皮肤资源包模块不可用")
    candidates: List[Any] = []
    if snapshot.get("skin_png"):
        candidates.append(snapshot.get("skin_png"))
    for base in (snapshot.get("assets_dir"), snapshot.get("module_dir")):
        if base:
            candidates.append(Path(str(base)) / "assets" / "skins" / "zi_min.png")
    candidates.append(Path(__file__).resolve().parent.parent / "assets" / "skins" / "zi_min.png")
    for cand in candidates:
        try:
            p = Path(str(cand))
            if p.is_file():
                return _v15.build_skin_resource_pack_bytes(p)
        except Exception:
            continue
    raise RuntimeError("找不到可用的皮肤纹理（assets/skins）")


def _options_bytes(skin_pack: bool = True) -> bytes:
    lines = ["lang:zh_cn"]
    if skin_pack:
        lines.append('resourcePacks:["vanilla","file/%s"]' % SKIN_PACK_NAME)
        lines.append('incompatibleResourcePacks:["file/%s"]' % SKIN_PACK_NAME)
    return ("\n".join(lines) + "\n").encode("utf-8")


def prepare_version_bundle(snapshot: Dict[str, Any], vid: str, java_id: Optional[str] = None) -> Tuple[List[BundleEntry], Dict[str, Any]]:
    """准备某个 Minecraft 版本的完整包条目（版本 + 依赖库 + 资源 + Java + 脚本）。"""
    gd = Path(str(snapshot.get("game_dir") or ""))
    if not gd.is_dir():
        raise RuntimeError("游戏目录不存在：%s" % gd)
    versions = list(snapshot.get("version_ids") or [])
    if vid not in versions:
        raise KeyError("未找到版本：%s" % vid)
    javas = list(snapshot.get("javas") or [])
    if not javas:
        raise RuntimeError("本机未检测到 Java。请先在启动器「下载 → Java 下载」或「重新检测 Java」后再开启局域网共享。")
    builder = snapshot.get("launch_spec_builder")
    if not callable(builder):
        raise RuntimeError("启动参数生成器未配置")
    # 选择 Java：优先指定，其次匹配版本要求
    java_info = None
    if java_id:
        java_info = next((j for j in javas if str(j.get("id")) == str(java_id)), None)
    if java_info is None:
        required = 8
        try:
            required = int(_read_version_meta(gd, vid).get("required_java") or 8)
        except Exception:
            required = 8
        exact = [j for j in javas if int(j.get("major") or 0) == required]
        higher = sorted([j for j in javas if int(j.get("major") or 0) >= required], key=lambda x: int(x.get("major") or 0))
        lower = sorted([j for j in javas if j.get("major")], key=lambda x: int(x.get("major") or 0), reverse=True)
        java_info = (exact or higher or lower or javas)[0]
    java_home = java_info.get("home") or str(java_home_from_exe(java_info.get("path")) or "")
    if not java_home or not Path(str(java_home)).is_dir():
        raise RuntimeError("无法定位 Java 运行目录：%s" % java_info.get("path"))
    player = str(snapshot.get("player") or "Player")
    mem = int(snapshot.get("memory_mb") or 2048)
    spec = builder(gd, vid, java_info.get("path"), player, mem)
    if not isinstance(spec, dict):
        raise RuntimeError("启动参数生成失败")
    folder = "PythonMC_" + safe_filename(vid, 48)
    entries: List[BundleEntry] = []
    seen: set = set()

    # 1) versions 目录（含继承链上的全部版本文件夹）
    chain_ids = list(spec.get("chain_ids") or [vid])
    if vid not in chain_ids:
        chain_ids.append(vid)
    for cid in chain_ids:
        vdir = gd / "versions" / str(cid)
        if vdir.is_dir():
            for p, rel in _walk_files(vdir):
                _add_file(entries, seen, folder + "/.minecraft/versions/" + str(cid) + "/" + rel, p)
    # 2) 启动所需依赖库 / natives（只打包实际用到的，避免把全部 libraries 塞进去）
    for rel in spec.get("library_rels") or []:
        rel_s = str(rel).replace("\\", "/").lstrip("/")
        if not rel_s or ".." in rel_s.split("/"):
            continue
        _add_file(entries, seen, folder + "/.minecraft/libraries/" + rel_s, gd / "libraries" / rel_s)
    # 3) 资源索引及其引用的资源对象（仅该版本需要的资源）
    if snapshot.get("include_assets", True):
        asset_id = str(spec.get("asset_id") or "")
        if asset_id:
            _asset_entries(entries, seen, gd, asset_id, folder + "/.minecraft/")
    else:
        asset_id = str(spec.get("asset_id") or "")
        if asset_id:
            idx = gd / "assets" / "indexes" / (asset_id + ".json")
            _add_file(entries, seen, folder + "/.minecraft/assets/indexes/" + asset_id + ".json", idx)
    # 4) MOD（如果游戏目录有 mods 文件夹）
    if snapshot.get("include_mods", True):
        mods_dir = gd / "mods"
        if mods_dir.is_dir():
            for p, rel in _walk_files(mods_dir):
                _add_file(entries, seen, folder + "/.minecraft/mods/" + rel, p)
    # 5) 大号皮肤资源包 + options.txt（简体中文 + 自动装载皮肤包）
    try:
        skin_pack = _skin_pack_bytes(snapshot)
        _add_bytes(entries, seen, folder + "/.minecraft/resourcepacks/" + SKIN_PACK_NAME, skin_pack)
        _add_bytes(entries, seen, folder + "/.minecraft/options.txt", _options_bytes(True))
    except Exception as exc:
        _add_bytes(entries, seen, folder + "/.minecraft/options.txt", _options_bytes(False))
        spec.setdefault("warnings", []).append("皮肤资源包生成失败：%s" % exc)
    # 6) Java 运行环境
    jhome_path = Path(str(java_home))
    for p, rel in iter_java_runtime_files(jhome_path):
        _add_file(entries, seen, folder + "/runtime/" + rel, p, mode=0o755 if rel.startswith("bin/") and "/" not in rel[4:] else 0o644)
    # 7) 启动脚本 / 桌面图标脚本 / 说明
    portable = spec.get("portable_argv") or make_portable_argv(list(spec.get("argv") or []), str(java_info.get("path") or ""), str(jhome_path), str(gd))
    script_spec = dict(spec)
    script_spec["portable_argv"] = portable
    scripts = generate_scripts(script_spec, folder, snapshot)
    for name, data in scripts.items():
        mode = 0o755 if name.endswith((".sh", ".command")) else 0o644
        _add_bytes(entries, seen, folder + "/" + name, data, mode=mode)
    ico = _icon_file(snapshot, "ico")
    if ico is not None:
        _add_file(entries, seen, folder + "/icon.ico", ico)
    meta = {
        "folder": folder,
        "version_id": vid,
        "java": java_info,
        "required_java": spec.get("required_java"),
        "java_major": spec.get("java_major"),
        "entry_count": len(entries),
        "total_size": sum(e.size() for e in entries),
        "filename": safe_filename("PythonMC_%s" % vid, 60) + ".zip",
        "skin_pack": True,
    }
    return entries, meta


def prepare_java_bundle(snapshot: Dict[str, Any], java_id: str) -> Tuple[List[BundleEntry], Dict[str, Any]]:
    javas = list(snapshot.get("javas") or [])
    java_info = next((j for j in javas if str(j.get("id")) == str(java_id)), None)
    if java_info is None:
        raise KeyError("未找到该 Java")
    jhome = Path(str(java_info.get("home") or java_home_from_exe(java_info.get("path")) or ""))
    if not jhome.is_dir():
        raise RuntimeError("Java 运行目录不存在")
    major = java_info.get("major") or "?"
    folder = "PythonMC_Java_%s" % safe_filename(str(major), 16)
    entries: List[BundleEntry] = []
    seen: set = set()
    for p, rel in iter_java_runtime_files(jhome):
        _add_file(entries, seen, folder + "/runtime/" + rel, p)
    readme = (
        "PythonMC Java %s 运行环境\n\n"
        "把 runtime 文件夹解压后，在启动器「设置 / 启动页」选择 runtime/bin/%s 即可使用。\n"
        "如需直接游玩某个 Minecraft 版本，请到局域网页面下载「完整版本包」，其中已经带好 Java 和启动脚本。\n"
    ) % (major, "javaw.exe" if os.name == "nt" else "java")
    _add_bytes(entries, seen, folder + "/README.txt", readme.encode("utf-8-sig"))
    meta = {"folder": folder, "entry_count": len(entries), "total_size": sum(e.size() for e in entries),
            "filename": safe_filename("PythonMC_Java_%s" % major, 40) + ".zip"}
    return entries, meta


# ---------------------------------------------------------------------------
# 流式 ZIP 写入
# ---------------------------------------------------------------------------
class _ResponseWriter:
    """给 zipfile 使用的不可 seek 流，直接写入 HTTP 响应，边打包边下载。"""

    def __init__(self, wfile: Any):
        self.wfile = wfile
        self.total = 0

    def write(self, data: Any) -> int:
        if isinstance(data, memoryview):
            data = data.tobytes()
        if not data:
            return 0
        self.wfile.write(data)
        self.total += len(data)
        return len(data)

    def flush(self) -> None:
        try:
            self.wfile.flush()
        except Exception:
            pass


def _zip_info(arcname: str, mtime: Optional[float] = None) -> zipfile.ZipInfo:
    t = time.localtime(mtime if mtime else time.time())[:6]
    if t[0] < 1980:
        t = (1980, 1, 1, 0, 0, 0)
    zi = zipfile.ZipInfo(arcname, date_time=t)
    return zi


def write_bundle_to_stream(entries: List[BundleEntry], writer: _ResponseWriter) -> None:
    zf = zipfile.ZipFile(writer, "w", zipfile.ZIP_STORED, allowZip64=True)  # type: ignore[arg-type]
    try:
        for e in entries:
            mtime = None
            try:
                if e.path and os.path.exists(e.path):
                    mtime = os.path.getmtime(e.path)
            except Exception:
                mtime = None
            zi = _zip_info(e.arcname, mtime)
            zi.compress_type = e.compress
            zi.external_attr = (int(e.mode) & 0xFFFF) << 16
            if e.arcname.endswith((".sh", ".command")):
                zi.create_system = 3
            if e.data is not None:
                zi.file_size = len(e.data)
                zf.writestr(zi, e.data)
            elif e.path:
                try:
                    st = os.stat(e.path)
                    zi.file_size = st.st_size
                except Exception:
                    zi.file_size = 0
                with zf.open(zi, "w") as dst:
                    with open(e.path, "rb") as src:
                        while True:
                            buf = src.read(CHUNK)
                            if not buf:
                                break
                            dst.write(buf)
    finally:
        zf.close()


# ---------------------------------------------------------------------------
# 快照辅助（版本信息 / 页面）
# ---------------------------------------------------------------------------
def _read_version_meta(gd: Path, vid: str) -> Dict[str, Any]:
    """轻量读取版本 JSON 链：返回 loader、required_java、asset_id、chain_ids。"""
    info: Dict[str, Any] = {"loader": "原版", "required_java": 8, "asset_id": "legacy", "chain_ids": [vid],
                            "main_class": "", "inherits": ""}
    cur = vid
    seen = set()
    while cur and cur not in seen:
        seen.add(cur)
        p = gd / "versions" / cur / (cur + ".json")
        if not p.is_file():
            break
        try:
            data = json.loads(p.read_text(encoding="utf-8", errors="ignore"))
        except Exception:
            break
        if not isinstance(data, dict):
            break
        info["chain_ids"].append(cur) if cur not in info["chain_ids"] else None
        low = (cur + " " + str(data.get("mainClass") or "")).lower()
        if info["loader"] == "原版":
            if "neoforge" in low:
                info["loader"] = "NeoForge"
            elif "quilt" in low:
                info["loader"] = "Quilt"
            elif "fabric" in low:
                info["loader"] = "Fabric"
            elif "forge" in low:
                info["loader"] = "Forge"
        if info["main_class"] == "":
            info["main_class"] = str(data.get("mainClass") or "")
        jv = data.get("javaVersion") if isinstance(data.get("javaVersion"), dict) else {}
        try:
            if jv.get("majorVersion"):
                info["required_java"] = int(jv.get("majorVersion"))
        except Exception:
            pass
        ai = data.get("assetIndex") if isinstance(data.get("assetIndex"), dict) else {}
        if ai.get("id"):
            info["asset_id"] = str(ai.get("id"))
        elif data.get("assets") and info["asset_id"] == "legacy":
            info["asset_id"] = str(data.get("assets"))
        parent = data.get("inheritsFrom")
        if not parent:
            break
        cur = str(parent)
    return info


_FIREWALL_RULE_NAME = "PythonMC局域网共享"


def _is_admin_windows() -> bool:
    if os.name != "nt":
        return False
    try:
        import ctypes
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


def ensure_windows_firewall_rule(port: int) -> Tuple[bool, str]:
    """管理员运行时为局域网共享端口放行 Windows 防火墙（只允许本地子网访问）。

    返回 (是否成功/无需配置, 中文说明)。失败不抛异常，由调用方记录日志。
    """
    if os.name != "nt":
        return True, "非 Windows 系统，无需配置 Windows 防火墙"
    if os.environ.get("PYMC_NO_FIREWALL"):
        return True, "已跳过防火墙配置（PYMC_NO_FIREWALL）"
    if not _is_admin_windows():
        return False, ("当前不是管理员权限，未自动放行防火墙；如果局域网电脑打不开页面，"
                       "请右键启动器「以管理员身份运行」后重新开启，或在防火墙里手动允许 PythonMC。")
    try:
        import subprocess
        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        # 先删掉旧规则（端口可能已经变化），再为当前端口添加只允许本地子网的入站规则
        try:
            subprocess.run(
                ["netsh", "advfirewall", "firewall", "delete", "rule", "name=" + _FIREWALL_RULE_NAME],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=8, creationflags=creationflags)
        except Exception:
            pass
        res = subprocess.run(
            ["netsh", "advfirewall", "firewall", "add", "rule", "name=" + _FIREWALL_RULE_NAME,
             "dir=in", "action=allow", "protocol=TCP", "localport=%d" % int(port),
             "remoteip=localsubnet", "profile=any", "enable=yes"],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=8, creationflags=creationflags)
        if res.returncode == 0:
            return True, "已自动放行 Windows 防火墙端口 %d（仅允许本地局域网设备访问）" % int(port)
        raw = (res.stderr or res.stdout or b"")
        try:
            err = raw.decode("gbk", "ignore").strip()
        except Exception:
            err = raw.decode("utf-8", "ignore").strip()
        return False, "自动放行防火墙失败：%s" % (err[:160] or ("netsh 退出码 %d" % res.returncode))
    except Exception as exc:
        return False, "自动放行防火墙失败：%s" % exc


class LanShareServer:
    """局域网 HTTP 共享服务器（一次启动一个实例）。"""

    def __init__(self, port: int = DEFAULT_LAN_PORT, snapshot_getter: Optional[Callable[[], Dict[str, Any]]] = None,
                 log_cb: Optional[Callable[[str], None]] = None, host: str = "0.0.0.0",
                 preferred_ip: str = "", web_theme: str = "dark"):
        self.host = host
        self.port = max(1, min(65535, int(port or DEFAULT_LAN_PORT)))
        self.requested_port = self.port
        self.port_changed = False
        self.port_tries = 0
        self.max_port_tries = 50
        self.firewall_ok: Optional[bool] = None
        self.firewall_status = ""
        self.preferred_ip = str(preferred_ip or "").strip()
        self.web_theme = "light" if str(web_theme or "").lower() in ("light", "white", "白色") else "dark"
        self.snapshot_getter = snapshot_getter
        self.log_cb = log_cb
        self._httpd: Optional[HTTPServer] = None
        self._thread: Optional[threading.Thread] = None
        self._lock = threading.RLock()
        self._size_cache: Dict[str, int] = {}
        self._version_info_cache: Dict[str, Any] = {"token": None, "items": []}
        self.started_at = 0.0
        self.downloads = 0
        self.last_download = ""

    # ---- 生命周期 ----
    @property
    def running(self) -> bool:
        return self._httpd is not None and self._thread is not None and self._thread.is_alive()

    def start(self) -> None:
        if self.running:
            return
        if self.snapshot_getter is None:
            raise RuntimeError("未配置共享数据来源")

        class _Server(ThreadingMixIn, HTTPServer):
            daemon_threads = True
            # Windows 上 SO_REUSEADDR 会允许重复绑定同一端口，必须关闭才能正确判断端口占用
            allow_reuse_address = (os.name != "nt")
            share: Any = None

        start_port = self.port
        end_port = min(65535, start_port + max(1, int(self.max_port_tries)))
        httpd = None
        last_exc: Optional[BaseException] = None
        for cand in range(start_port, end_port + 1):
            self.port_tries += 1
            try:
                httpd = _Server((self.host, cand), _LanHandler)
                self.port = cand
                break
            except OSError as exc:
                last_exc = exc
                text = str(exc).lower()
                in_use = (getattr(exc, "errno", None) in (98, 48, 10048)
                          or "10048" in text or "address already in use" in text or "eaddrinuse" in text)
                if in_use:
                    continue
                raise RuntimeError("无法启动局域网服务器（端口 %d）：%s" % (cand, exc))
        if httpd is None:
            raise RuntimeError("端口 %d 到 %d 都已被占用，无法自动找到空闲端口，请关闭占用端口的程序或手动换一个端口：%s"
                               % (start_port, end_port, last_exc or ""))
        self.port_changed = (self.port != start_port)
        if self.port_changed:
            self._emit("端口 %d 已被占用，已自动检测并改用空闲端口 %d" % (start_port, self.port))
        httpd.share = self  # type: ignore[attr-defined]
        self._httpd = httpd
        self.started_at = time.time()
        self._thread = threading.Thread(target=httpd.serve_forever, kwargs={"poll_interval": 0.25},
                                        name="pymc-lan-http", daemon=True)
        self._thread.start()
        try:
            fw_ok, fw_msg = ensure_windows_firewall_rule(self.port)
            self.firewall_ok = fw_ok
            self.firewall_status = fw_msg
            if fw_msg:
                self._emit(fw_msg)
        except Exception as exc:
            self.firewall_ok = False
            self.firewall_status = "自动放行防火墙失败：%s" % exc
            self._emit(self.firewall_status)
        self._emit("局域网服务器已启动，端口 %d" % self.port)

    def stop(self) -> None:
        httpd, thread = self._httpd, self._thread
        self._httpd = None
        self._thread = None
        if httpd is not None:
            try:
                httpd.shutdown()
            except Exception:
                pass
            try:
                httpd.server_close()
            except Exception:
                pass
        if thread is not None:
            try:
                thread.join(timeout=1.5)
            except Exception:
                pass
        self._emit("局域网服务器已停止")

    def primary_ip(self) -> str:
        ips = get_lan_ipv4_addresses()
        pref = str(self.preferred_ip or "").strip()
        if pref:
            return pref
        return ips[0] if ips else "127.0.0.1"

    def urls(self) -> List[str]:
        ips = get_lan_ipv4_addresses()
        pref = str(self.preferred_ip or "").strip()
        if pref:
            ips = [pref] + [x for x in ips if x != pref]
        return ["http://%s:%d/" % (ip, self.port) for ip in ips]

    def primary_url(self) -> str:
        return "http://%s:%d/" % (self.primary_ip(), self.port)

    def snapshot(self) -> Dict[str, Any]:
        snap = self.snapshot_getter() if self.snapshot_getter else {}
        snap = dict(snap or {})
        snap.setdefault("web_theme", self.web_theme)
        if not snap.get("module_dir"):
            try:
                snap["module_dir"] = str(Path(__file__).resolve().parent.parent)
            except Exception:
                pass
        if snap.get("assets_dir") is None:
            for base in (snap.get("module_dir"), snap.get("app_home")):
                if base:
                    cand = Path(str(base)) / "assets"
                    if cand.is_dir():
                        snap["assets_dir"] = str(cand)
                        break
        return snap

    def _emit(self, msg: str) -> None:
        if self.log_cb:
            try:
                self.log_cb(str(msg))
            except Exception:
                pass

    def note_download(self, what: str) -> None:
        self.downloads += 1
        self.last_download = what
        self._emit("局域网下载：%s" % what)

    # ---- 版本页面信息 ----
    def version_items(self) -> List[Dict[str, Any]]:
        snap = self.snapshot()
        token = snap.get("token") or (snap.get("game_dir"), tuple(snap.get("version_ids") or []),
                                       tuple(j.get("path") for j in snap.get("javas") or []))
        with self._lock:
            if self._version_info_cache.get("token") == token:
                return list(self._version_info_cache.get("items") or [])
        gd = Path(str(snap.get("game_dir") or ""))
        javas = list(snap.get("javas") or [])
        items: List[Dict[str, Any]] = []
        for vid in list(snap.get("version_ids") or []):
            meta = _read_version_meta(gd, vid)
            req = int(meta.get("required_java") or 8)
            exact = [j for j in javas if int(j.get("major") or 0) == req]
            higher = sorted([j for j in javas if int(j.get("major") or 0) >= req], key=lambda x: int(x.get("major") or 0))
            chosen = (exact or higher or javas or [None])[0]
            size = 0
            if chosen:
                key = str(chosen.get("home") or chosen.get("path"))
                if key not in self._size_cache:
                    self._size_cache[key] = estimate_java_size(chosen.get("home") or java_home_from_exe(chosen.get("path")))
                size += self._size_cache[key]
            try:
                size += _estimate_mc_size(gd, vid, meta)
            except Exception:
                pass
            items.append({
                "id": vid,
                "quote": url_quote_seg(vid),
                "safe": safe_filename(vid, 60),
                "loader": meta.get("loader") or "原版",
                "required_java": req,
                "java_id": chosen.get("id") if chosen else "",
                "java_major": chosen.get("major") if chosen else None,
                "size": size,
                "size_text": human_size(size) if size else "自动统计",
                "has_java": chosen is not None,
            })
        with self._lock:
            self._version_info_cache = {"token": token, "items": items}
        return items

    def java_items(self) -> List[Dict[str, Any]]:
        snap = self.snapshot()
        out: List[Dict[str, Any]] = []
        for j in list(snap.get("javas") or []):
            home = j.get("home") or str(java_home_from_exe(j.get("path")) or "")
            key = str(home or j.get("path"))
            size = self._size_cache.get(key)
            if size is None:
                size = estimate_java_size(home)
                self._size_cache[key] = size
            out.append({"id": j.get("id"), "major": j.get("major"), "size": size,
                        "size_text": human_size(size), "home_name": Path(str(home)).name or "Java"})
        return out

    def find_version(self, ident: str) -> Optional[Dict[str, Any]]:
        ident = urllib.parse.unquote(str(ident or ""))
        for it in self.version_items():
            if ident in (str(it["id"]), str(it["safe"]), str(it["quote"])):
                return it
        return None

    def launcher_items(self) -> List[Dict[str, Any]]:
        snap = self.snapshot()
        return list(snap.get("launcher_files") or [])


def _estimate_mc_size(gd: Path, vid: str, meta: Dict[str, Any]) -> int:
    total = 0
    chain_ids = meta.get("chain_ids") or [vid]
    if vid not in chain_ids:
        chain_ids.append(vid)
    for cid in chain_ids:
        vdir = gd / "versions" / str(cid)
        if vdir.is_dir():
            for p, _rel in _walk_files(vdir):
                try:
                    total += p.stat().st_size
                except Exception:
                    pass
    # 资源对象（按索引统计，文件不存在时不强算）
    aid = meta.get("asset_id")
    if aid:
        idx = gd / "assets" / "indexes" / (str(aid) + ".json")
        if idx.is_file():
            try:
                data = json.loads(idx.read_text(encoding="utf-8", errors="ignore"))
                objs = data.get("objects") if isinstance(data, dict) else {}
                if isinstance(objs, dict):
                    for _k, o in objs.items():
                        if isinstance(o, dict):
                            total += int(o.get("size") or 0)
            except Exception:
                pass
    # 粗略估算依赖库与 mods（按版本目录内 JSON 声明，没有则不计算）
    libs_dir = gd / "libraries"
    try:
        libs_size = 0
        count = 0
        if libs_dir.is_dir():
            for _root, _dirs, files in os.walk(str(libs_dir)):
                for fn in files:
                    count += 1
                    if count > 5000:
                        break
                if count > 5000:
                    break
        # 不逐个库精确匹配（交给实际打包）；粗略把 libraries 总量按 15% 计不准确，宁可只显示核心部分
    except Exception:
        pass
    mods = gd / "mods"
    if mods.is_dir():
        for p, _rel in _walk_files(mods):
            try:
                total += p.stat().st_size
            except Exception:
                pass
    return total


# ---------------------------------------------------------------------------
# HTTP 处理
# ---------------------------------------------------------------------------
class _LanHandler(BaseHTTPRequestHandler):
    server_version = "PythonMCLan/" + LAN_VERSION
    protocol_version = "HTTP/1.0"

    @property
    def share(self) -> LanShareServer:
        return self.server.share  # type: ignore[attr-defined]

    def log_message(self, fmt: str, *args: Any) -> None:  # noqa: A003
        if os.environ.get("PYMC_LAN_DEBUG"):
            try:
                sys.stderr.write("[lan] " + (fmt % args) + "\n")
            except Exception:
                pass

    # ---- 响应辅助 ----
    def _send_bytes(self, data: bytes, ctype: str, status: int = 200, extra: Optional[Dict[str, str]] = None,
                    download_name: Optional[str] = None) -> None:
        try:
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            if download_name:
                self.send_header("Content-Disposition", _content_disposition(download_name))
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            self.wfile.write(data)
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass
        self.close_connection = True

    def _send_html(self, html_text: str, status: int = 200) -> None:
        self._send_bytes(html_text.encode("utf-8"), "text/html; charset=utf-8", status=status)

    def _send_error_page(self, status: int, title: str, detail: str) -> None:
        body = (
            "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            "<title>%s</title><style>body{margin:0;background:#0e1116;color:#e6ebf5;"
            "font-family:'Microsoft YaHei',system-ui,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center}"
            ".box{max-width:560px;padding:32px;background:#171c26;border:1px solid #2a3345;border-radius:16px}"
            "h1{margin:0 0 12px;font-size:22px;color:#ff8c7a}p{line-height:1.7;color:#b9c2d6;word-break:break-word}"
            "a{display:inline-block;margin-top:16px;padding:10px 18px;background:#3ba55d;color:#fff;border-radius:10px;text-decoration:none}</style>"
            "</head><body><div class=\"box\"><h1>%s</h1><p>%s</p><a href=\"/\">返回下载首页</a></div></body></html>"
        ) % (html.escape(title), html.escape(title), html.escape(detail))
        self._send_html(body, status=status)

    def _redirect(self, location: str) -> None:
        try:
            self.send_response(302)
            self.send_header("Location", location)
            self.send_header("Content-Length", "0")
            self.send_header("Connection", "close")
            self.end_headers()
        except Exception:
            pass
        self.close_connection = True

    # ---- 路由 ----
    def do_HEAD(self) -> None:  # noqa: N802
        self._send_bytes(b"", "text/plain; charset=utf-8")

    def do_GET(self) -> None:  # noqa: N802
        try:
            parsed = urllib.parse.urlsplit(self.path)
            path = urllib.parse.unquote(parsed.path)
            query = urllib.parse.parse_qs(parsed.query)
            if path in ("/", "/index.html"):
                self._send_html(render_index_html(self.share))
            elif path == "/favicon.ico":
                ico = _icon_bytes(self.share.snapshot(), "grass_block.ico")
                self._send_bytes(ico or b"", "image/x-icon", status=200 if ico else 204)
            elif path == "/robots.txt":
                self._send_bytes(b"User-agent: *\nDisallow: /\n", "text/plain; charset=utf-8")
            elif path == "/api/info":
                items = self.share.version_items()
                payload = {
                    "app": "PythonMC LAN Share", "version": LAN_VERSION, "port": self.share.port,
                    "urls": self.share.urls(), "game_dir": self.share.snapshot().get("game_dir"),
                    "versions": [{"id": i["id"], "loader": i["loader"], "required_java": i["required_java"],
                                  "size": i["size"], "url": "/download/version/%s.zip" % i["quote"]} for i in items],
                    "javas": self.share.java_items(),
                    "launchers": [{"id": l.get("id"), "name": l.get("name"), "size": l.get("size")} for l in self.share.launcher_items()],
                }
                self._send_bytes(json.dumps(payload, ensure_ascii=False, indent=2).encode("utf-8"),
                                 "application/json; charset=utf-8")
            elif path.startswith("/download/version/"):
                ident = path[len("/download/version/"):]
                if ident.lower().endswith(".zip"):
                    ident = ident[:-4]
                self._handle_version(ident, query)
            elif path.startswith("/download/java/"):
                ident = path[len("/download/java/"):]
                if ident.lower().endswith(".zip"):
                    ident = ident[:-4]
                self._handle_java(ident)
            elif path.startswith("/download/launcher/"):
                ident = path[len("/download/launcher/"):]
                self._handle_launcher(ident)
            elif path.startswith("/download/skinpack"):
                self._handle_skinpack()
            else:
                self._send_error_page(404, "页面不存在", "请求的地址 %s 不存在，请返回首页选择需要下载的内容。" % path)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            self.close_connection = True
        except Exception as exc:
            try:
                self._send_error_page(500, "服务器处理失败", "处理下载请求时出现错误：%s" % str(exc))
            except Exception:
                pass

    def _stream_zip(self, entries: List[BundleEntry], filename: str, meta: Optional[Dict[str, Any]] = None) -> None:
        self.send_response(200)
        self.send_header("Content-Type", "application/zip")
        self.send_header("Content-Disposition", _content_disposition(filename))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.send_header("X-PythonMC-Entries", str(len(entries)))
        if meta:
            self.send_header("X-PythonMC-Folder", str(meta.get("folder") or ""))
        self.end_headers()
        self.close_connection = True
        writer = _ResponseWriter(self.wfile)
        try:
            write_bundle_to_stream(entries, writer)
            try:
                self.wfile.flush()
            except Exception:
                pass
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def _handle_version(self, ident: str, query: Dict[str, List[str]]) -> None:
        snap = self.share.snapshot()
        item = self.share.find_version(ident)
        if item is None:
            self._send_error_page(404, "未找到该版本", "游戏目录里没有找到版本「%s」。请在启动器刷新共享列表后再试。" % ident)
            return
        java_id = (query.get("java_id") or [None])[0] or item.get("java_id")
        snap = dict(snap)
        if java_id:
            snap["javas"] = snap.get("javas") or []
        try:
            entries, meta = prepare_version_bundle(snap, str(item["id"]), java_id)
        except KeyError as exc:
            self._send_error_page(404, "未找到对应内容", str(exc))
            return
        except Exception as exc:
            self._send_error_page(500, "打包失败", "无法为 Minecraft %s 生成完整包：%s\n\n请先在启动器中补齐该版本的文件，或确认 Java 可用。" % (item["id"], exc))
            return
        self.share.note_download("Minecraft %s 完整包（%.1f MB，%d 个文件）" % (
            item["id"], meta.get("total_size", 0) / 1024.0 / 1024.0, meta.get("entry_count", 0)))
        self._stream_zip(entries, str(meta.get("filename") or "PythonMC.zip"), meta)

    def _handle_java(self, ident: str) -> None:
        snap = self.share.snapshot()
        try:
            entries, meta = prepare_java_bundle(snap, ident)
        except KeyError:
            self._send_error_page(404, "未找到该 Java", "没有找到编号为 %s 的 Java 运行环境。" % ident)
            return
        except Exception as exc:
            self._send_error_page(500, "打包失败", "无法打包 Java：%s" % exc)
            return
        self.share.note_download("Java %s（%.1f MB）" % (meta.get("folder"), meta.get("total_size", 0) / 1024.0 / 1024.0))
        self._stream_zip(entries, str(meta.get("filename") or "PythonMC_Java.zip"), meta)

    def _handle_launcher(self, ident: str) -> None:
        ident = urllib.parse.unquote(ident)
        files = self.share.launcher_items()
        item = next((f for f in files if str(f.get("id")) == ident), None)
        if item is None:
            self._send_error_page(404, "未找到该启动器文件", "本机没有可提供的启动器文件「%s」。" % ident)
            return
        p = Path(str(item.get("path")))
        try:
            size = p.stat().st_size
            with open(str(p), "rb") as fh:
                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Content-Length", str(size))
                self.send_header("Content-Disposition", _content_disposition(p.name))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Connection", "close")
                self.end_headers()
                self.close_connection = True
                sent = 0
                while True:
                    buf = fh.read(CHUNK)
                    if not buf:
                        break
                    self.wfile.write(buf)
                    sent += len(buf)
                self.wfile.flush()
                self.share.note_download("%s（%.1f MB）" % (item.get("label") or p.name, size / 1024.0 / 1024.0))
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass
        except Exception as exc:
            try:
                self._send_error_page(500, "发送失败", "读取启动器文件失败：%s" % exc)
            except Exception:
                pass

    def _handle_skinpack(self) -> None:
        snap = self.share.snapshot()
        try:
            data = _skin_pack_bytes(snap)
        except Exception as exc:
            self._send_error_page(500, "生成皮肤资源包失败", str(exc))
            return
        try:
            count = len(getattr(_v15, "BUILTIN_SKINS", []) or [])
        except Exception:
            count = 0
        self.share.note_download("PythonMC 大号皮肤资源包（%.1f KB，%d 款内置皮肤）" % (len(data) / 1024.0, count))
        self._send_bytes(data, "application/zip", download_name="PythonMC大号皮肤资源包.zip")


def _content_disposition(filename: str) -> str:
    fn = str(filename or "download.bin").replace("\r", "").replace("\n", "").replace('"', "")
    ascii_fallback = re.sub(r"[^A-Za-z0-9._-]+", "_", fn).strip("._") or "download.bin"
    try:
        quoted = urllib.parse.quote(fn, safe="")
    except Exception:
        quoted = ascii_fallback
    return "attachment; filename=\"%s\"; filename*=UTF-8''%s" % (ascii_fallback, quoted)


# ---------------------------------------------------------------------------
# 网页
# ---------------------------------------------------------------------------
_CSS = """
*{box-sizing:border-box}
:root{--bg:#0b0f15;--bg-grad:radial-gradient(1200px 600px at 20% -10%,#1c3a2a 0,#0d1117 55%,#090c11 100%);
--text:#e8edf6;--muted:#9fb0c6;--hero-bg:linear-gradient(135deg,rgba(35,72,49,.78),rgba(19,25,34,.92));--hero-border:#2a3a31;
--hero-text:#b7c5bb;--card:#141a23;--card-border:#273142;--card-hover:#3c7a55;--tag-bg:#1e2836;--tag-text:#a9bdd4;
--tag-border:#2c3b4f;--green-bg:#183523;--green-text:#8fe09a;--green-border:#2c5d3d;--orange-bg:#3a2c18;--orange-text:#f0c377;
--orange-border:#624a26;--meta:#8e9cb2;--btn:#2f8a52;--btn-border:#48a66c;--btn-hover:#38a05f;--btn-sec:#233247;
--btn-sec-border:#3a506b;--btn-sec-text:#d6e4f5;--btn-sec-hover:#2c4059;--note-bg:#121922;--note-border:#263245;
--origin-bg:#101720;--origin-border:#3b5364;--origin-text:#bcd3e6;--origin-b:#8ee68f;--pill-bg:#23482f;--pill-text:#9be59c;
--pill-border:#356b45;--footer:#6f7f94;--num-bg:#2f7d4b;--tool-bg:#1b2432;--tool-border:#33465c;--tool-text:#dbe7f5;
--shadow:0 12px 36px rgba(0,0,0,.35);--empty-bg:#101620;--empty-border:#34435a;--logo-border:#1b2a18}
html[data-theme="light"]{--bg:#f4f7fb;--bg-grad:radial-gradient(1200px 600px at 20% -10%,#dff0e3 0,#f4f7fb 55%,#eef2f8 100%);
--text:#1f2937;--muted:#4b5563;--hero-bg:linear-gradient(135deg,#ffffff,#eef6ef);--hero-border:#c9dfcf;
--hero-text:#4b5563;--card:#ffffff;--card-border:#d8e0eb;--card-hover:#7fb98c;--tag-bg:#eff3f9;--tag-text:#3f4d61;
--tag-border:#d2dbe8;--green-bg:#e5f5e8;--green-text:#15803d;--green-border:#b8dfc0;--orange-bg:#fff4df;--orange-text:#b45309;
--orange-border:#f0d29b;--meta:#5b6678;--btn:#2f8a52;--btn-border:#26804a;--btn-hover:#277a47;--btn-sec:#eef3fa;
--btn-sec-border:#c5d2e4;--btn-sec-text:#1f3a5f;--btn-sec-hover:#e2ebf7;--note-bg:#ffffff;--note-border:#d8e0eb;
--origin-bg:#ffffff;--origin-border:#a9c0d8;--origin-text:#334155;--origin-b:#15803d;--pill-bg:#e5f5e8;--pill-text:#15803d;
--pill-border:#b8dfc0;--footer:#64748b;--num-bg:#2f8a52;--tool-bg:#ffffff;--tool-border:#c5d2e4;--tool-text:#1f3a5f;
--shadow:0 10px 28px rgba(30,50,80,.12);--empty-bg:#ffffff;--empty-border:#c5d2e4;--logo-border:#1b2a18}
body{margin:0;background:var(--bg-grad);color:var(--text);font-family:'Microsoft YaHei','PingFang SC',system-ui,-apple-system,'Segoe UI',sans-serif;line-height:1.6}
a{color:inherit}
.wrap{max-width:1100px;margin:0 auto;padding:20px 18px 60px}
.topbar{display:flex;justify-content:flex-end;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:10px}
.toolbtn{cursor:pointer;padding:7px 12px;border-radius:9px;background:var(--tool-bg);border:1px solid var(--tool-border);color:var(--tool-text);font-size:13px;font-family:inherit}
.toolbtn:hover{filter:brightness(1.08)}
.copy-tip{display:none;font-size:12px;color:var(--green-text);margin-right:4px}
.hero{display:flex;gap:18px;align-items:center;padding:22px 24px;border:1px solid var(--hero-border);border-radius:18px;
background:var(--hero-bg);box-shadow:var(--shadow)}
.logo{width:74px;height:74px;border-radius:16px;flex:0 0 auto;image-rendering:pixelated;
background:linear-gradient(#6abe4b 0 32%,#8b5a32 32% 100%);border:3px solid var(--logo-border);display:flex;align-items:center;justify-content:center;
font-size:30px;font-weight:900;color:#f4ffe9;text-shadow:2px 2px 0 #25441d}
.hero h1{margin:0 0 4px;font-size:26px;letter-spacing:.5px}
.hero p{margin:0;color:var(--hero-text);font-size:14px}
.pill{display:inline-block;margin-top:8px;padding:3px 10px;border-radius:999px;background:var(--pill-bg);color:var(--pill-text);font-size:12px;border:1px solid var(--pill-border)}
.origin{margin:14px 0 0;padding:14px 16px;border-radius:12px;background:var(--origin-bg);border:1px dashed var(--origin-border);font-size:14px;color:var(--origin-text)}
.origin b{color:var(--origin-b);font-size:17px;letter-spacing:.4px}
h2{font-size:19px;margin:30px 0 12px;display:flex;align-items:center;gap:8px}
h2 .num{display:inline-flex;width:26px;height:26px;border-radius:8px;background:var(--num-bg);color:#fff;align-items:center;justify-content:center;font-size:14px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(310px,1fr));gap:12px}
.card{background:var(--card);border:1px solid var(--card-border);border-radius:14px;padding:15px 16px;display:flex;flex-direction:column;gap:8px;
transition:border-color .15s,transform .15s}
.card:hover{border-color:var(--card-hover);transform:translateY(-1px)}
.card .title{font-size:16px;font-weight:700;word-break:break-word}
.tags{display:flex;flex-wrap:wrap;gap:6px}
.tag{font-size:12px;padding:2px 8px;border-radius:6px;background:var(--tag-bg);color:var(--tag-text);border:1px solid var(--tag-border)}
.tag.green{background:var(--green-bg);color:var(--green-text);border-color:var(--green-border)}
.tag.orange{background:var(--orange-bg);color:var(--orange-text);border-color:var(--orange-border)}
.card .meta{font-size:13px;color:var(--meta)}
.btn{cursor:pointer;font-family:inherit;display:inline-block;margin-top:auto;text-align:center;padding:9px 12px;border-radius:9px;background:var(--btn);color:#fff;text-decoration:none;
font-weight:700;font-size:14px;border:1px solid var(--btn-border)}
.btn:hover{background:var(--btn-hover)}
.btn.sec{background:var(--btn-sec);border-color:var(--btn-sec-border);color:var(--btn-sec-text)}
.btn.sec:hover{background:var(--btn-sec-hover)}
.note{background:var(--note-bg);border:1px solid var(--note-border);border-radius:12px;padding:12px 15px;color:var(--muted);font-size:13px}
.empty{padding:18px;border:1px dashed var(--empty-border);border-radius:12px;color:var(--muted);background:var(--empty-bg)}
ul.tips{margin:8px 0 0;padding-left:20px;color:var(--muted);font-size:13px}
ul.tips li{margin:4px 0}
footer{margin-top:34px;color:var(--footer);font-size:12px;text-align:center}
@media(max-width:600px){.hero{padding:16px}.hero h1{font-size:21px}.logo{width:56px;height:56px;font-size:22px}.wrap{padding:16px 12px 40px}}
"""


def render_index_html(share: LanShareServer) -> str:
    snap = share.snapshot()
    items = share.version_items()
    javas = share.java_items()
    launchers = share.launcher_items()
    esc = html.escape

    version_cards: List[str] = []
    for it in items:
        tags = ['<span class="tag green">%s</span>' % esc(str(it.get("loader") or "原版")),
                '<span class="tag orange">Java %s</span>' % esc(str(it.get("required_java") or "8"))]
        if it.get("has_java"):
            tags.append('<span class="tag">内置 Java %s</span>' % esc(str(it.get("java_major") or "?")))
        else:
            tags.append('<span class="tag">未检测到 Java</span>')
        href = "/download/version/%s.zip" % url_quote_seg(it["id"])
        disabled = ""
        if not it.get("has_java"):
            disabled = " disabled style=\"opacity:.45;pointer-events:none\""
        version_cards.append(
            '<div class="card"><div class="title">Minecraft %s</div><div class="tags">%s</div>'
            '<div class="meta">基础文件约 %s 以上（另含依赖库与 Java）</div>'
            '<a class="btn" href="%s"%s>下载完整包 (.zip)</a></div>'
            % (esc(str(it["id"])), "".join(tags), esc(it.get("size_text") or "自动统计"), esc(href), disabled)
        )
    if not version_cards:
        version_cards.append('<div class="empty">当前游戏目录没有可供分享的 Minecraft 版本。请先在启动器里下载版本，然后点「刷新共享列表」。</div>')

    java_cards: List[str] = []
    for j in javas:
        java_cards.append(
            '<div class="card"><div class="title">Java %s 运行环境</div>'
            '<div class="tags"><span class="tag green">%s</span><span class="tag">%s</span></div>'
            '<div class="meta">独立 Java 压缩包；完整版本包里已经自带匹配的 Java。</div>'
            '<a class="btn sec" href="/download/java/%s.zip">下载 Java (.zip)</a></div>'
            % (esc(str(j.get("major") or "?")), esc(str(j.get("home_name") or "Java")), esc(j.get("size_text") or ""), esc(url_quote_seg(str(j.get("id") or ""))))
        )
    if not java_cards:
        java_cards.append('<div class="empty">未检测到本机 Java。完整版本包需要内置 Java，请先在启动器里下载或检测 Java。</div>')

    launcher_cards: List[str] = []
    for lf in launchers:
        launcher_cards.append(
            '<div class="card"><div class="title">%s</div><div class="meta">%s</div>'
            '<div class="meta">%s · %.1f MB</div>'
            '<a class="btn sec" href="/download/launcher/%s">下载</a></div>'
            % (esc(str(lf.get("label") or lf.get("name"))), esc(str(lf.get("desc") or "")),
               esc(str(lf.get("name") or "")), float(lf.get("size") or 0) / 1024.0 / 1024.0,
               esc(url_quote_seg(str(lf.get("id")))))
        )
    if not launcher_cards:
        launcher_cards.append('<div class="empty">本机暂未找到可分享的启动器 EXE / MSI（从源码直接运行时需要先打包 EXE）。</div>')

    skin_count = len(getattr(_v15, "BUILTIN_SKINS", []) or []) if _v15 is not None else 0
    origins = " ".join(share.urls())
    theme_attr = "light" if str(snap.get("web_theme") or share.web_theme or "dark").lower() == "light" else "dark"
    theme_label = "深色模式" if theme_attr == "light" else "白色模式"
    html_text = """<!doctype html>
<html lang="zh-CN" data-theme="%s"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>PythonMC 局域网共享站</title><style>%s</style></head>
<body><div class="wrap">
<div class="topbar"><span class="copy-tip" id="copyTip"></span><button class="toolbtn" id="themeBtn" onclick="toggleTheme()">%s</button><button class="toolbtn" onclick="copyUrl()">复制服务器链接</button></div>
<div class="hero"><div class="logo">MC</div><div>
<h1>PythonMC 局域网共享站</h1>
<p>把 Minecraft 版本、Java、启动脚本和启动器直接发给同一个局域网里的电脑</p>
<span class="pill">v%s · 端口 %d · 共享中</span></div></div>
<div class="origin">服务器链接（局域网访问地址）：<b id="origin">%s</b> <button class="toolbtn" style="margin-left:6px;padding:4px 9px;font-size:12px" onclick="copyUrl()">复制服务器链接</button><br>同一局域网 / Wi-Fi 下的电脑在浏览器打开上面这个网址即可下载（手机、平板同样可用）。右上角可切换白色 UI 模式。</div>

<h2><span class="num">1</span>下载 Minecraft 完整版本包</h2>
<div class="note">每个压缩包解压后是<b>一个独立文件夹</b>，里面已经有：对应版本的 .minecraft（含版本文件、依赖库、资源、MOD）、匹配的 <b>Java 运行环境</b>、一键启动脚本。首次运行会自动在桌面创建带草方块图标的快捷方式；options.txt 已设为简体中文并自动装载大号皮肤资源包。</div>
<div class="grid" style="margin-top:12px">%s</div>

<h2><span class="num">2</span>单独下载 Java 运行环境</h2>
<div class="grid">%s</div>

<h2><span class="num">3</span>下载皮肤资源包</h2>
<div class="card" style="max-width:640px">
<div class="title">PythonMC 大号皮肤资源包</div>
<div class="tags"><span class="tag green">%d 款内置主播皮肤</span><span class="tag">宽臂 / 细臂</span><span class="tag">pack.png 图标</span><span class="tag">清单 manifest</span></div>
<div class="meta">比旧版资源包扩充了全部内置热门 MC 主播主题皮肤（含中文与海外主播），并带皮肤清单和图标。放进 resourcepacks 并启用后会替换默认史蒂夫 / 艾莉克斯纹理；启动器启动 MC 时也会自动生成并装载。</div>
<a class="btn" href="/download/skinpack.zip">下载皮肤资源包 (.zip)</a></div>

<h2><span class="num">4</span>下载启动器</h2>
<div class="grid">%s</div>

<h2><span class="num">5</span>连不上？看这里</h2>
<div class="note"><ul class="tips">
<li>两台电脑必须连接同一个路由器 / 同一个 Wi-Fi 或手机热点，不能一台用流量、一台用宽带。</li>
<li>第一次开启共享时 Windows 防火墙可能弹窗，请勾选「专用网络」并点「允许访问」；若已点取消，可暂时关闭防火墙或放行 Java / PythonMC。</li>
<li>访问地址要用本机局域网 IP（以 192.168、10. 或 172.16~31. 开头），不要用 127.0.0.1；页面顶部显示的才是实际可用地址；如果本机有多个地址，请在启动器「局域网」页的「服务端地址」下拉框选择正在联网的网卡。</li>
<li>如果提示端口被占用，启动器会自动改用下一个空闲端口，请点击「复制服务器链接」复制最新地址，不要使用旧链接。</li>
<li>下载大版本包时请保持启动器开着、不要关闭窗口，直到浏览器下载完成。</li>
</ul></div>
<footer>PythonMC 全能下载器 v%s · 局域网共享 · 仅供同一局域网内使用</footer>
<script>
(function(){
 var e=document.getElementById('origin');if(e){e.textContent=window.location.origin+'/';}
 var root=document.documentElement;
 function setTheme(t){root.setAttribute('data-theme',t);var b=document.getElementById('themeBtn');if(b){b.textContent=(t==='light')?'深色模式':'白色模式';}}
 try{var saved=localStorage.getItem('pymc-lan-theme');if(saved==='light'||saved==='dark'){setTheme(saved);}else{setTheme(root.getAttribute('data-theme')||'dark');}}catch(err){setTheme(root.getAttribute('data-theme')||'dark');}
 window.toggleTheme=function(){var t=(root.getAttribute('data-theme')==='light')?'dark':'light';setTheme(t);try{localStorage.setItem('pymc-lan-theme',t);}catch(err){}};
 window.copyUrl=function(){var url=window.location.origin+'/';
  function ok(){var b=document.getElementById('copyTip');if(b){b.textContent='已复制：'+url;b.style.display='inline';setTimeout(function(){b.style.display='none';},2800);}}
  function fail(){try{var ta=document.createElement('textarea');ta.value=url;document.body.appendChild(ta);ta.select();document.execCommand('copy');document.body.removeChild(ta);ok();}catch(err){window.prompt('复制服务器链接',url);}}
  if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(url).then(ok,function(){fail();});}else{fail();}
 };
})();
</script>
</div></body></html>""" % (
        theme_attr, _CSS, theme_label, esc(LAN_VERSION), share.port, esc(origins or "http://本机局域网IP:%d/" % share.port),
        "".join(version_cards), "".join(java_cards), skin_count, "".join(launcher_cards), esc(LAN_VERSION),
    )
    return html_text
