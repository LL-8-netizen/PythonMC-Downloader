# -*- coding: utf-8 -*-
"""
PythonMC 全能下载器（单文件版）
================================
一个图形化（tkinter）的 Minecraft 一站式下载工具：

  1. 启动页         —— 选择 .minecraft 游戏目录，自动发现已安装版本与 Java，可一键切换 Java 并离线启动游戏。
  2. Minecraft 下载 —— 通过 Mojang 官方 / BMCLAPI 镜像获取版本列表，
     按标准 .minecraft 目录结构下载客户端、依赖库 libraries、资源文件 assets、服务端 server.jar。
  3. MOD 加载器     —— 查询并下载 Fabric / Quilt / Forge / NeoForge 加载器（类 PCL 布局）。
  4. Java 下载      —— 通过 Adoptium 官方接口获取 Eclipse Temurin JDK 元数据，
     优先走清华 TUNA 镜像下载 ZIP，支持 SHA-256 校验与自动解压，并定位 java.exe。
  5. MOD 下载       —— 通过 Modrinth 公开接口搜索 MOD，按游戏版本 / 加载器筛选，
     下载所选版本，并可自动解析、下载必需的前置依赖（如 Fabric API、Sodium 等）。

可选加速插件：requests（未安装时自动使用 Python 内置 urllib，功能不受影响）。
同目录的「启动_自动补齐Python插件.bat」会自动检测并安装 requests，然后启动本程序。

命令行自测：  python PythonMC全能下载器.py --selftest
"""

from __future__ import annotations

import base64
import hashlib
import io
import json
import os
import platform
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import uuid
import webbrowser
import zipfile
from concurrent.futures import FIRST_COMPLETED, ThreadPoolExecutor, wait
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

APP_NAME = "PythonMC 全能下载器"
APP_VERSION = "1.8.8.0"

SCRIPT_DIR = Path(__file__).resolve().parent
# 源码放在“源码”子目录时，默认下载目录仍然位于程序主目录下，而不是“源码\下载”；
# PyInstaller 单文件 exe 运行时 __file__ 在临时解压目录，必须改用 exe 所在目录作为主目录。
if getattr(sys, "frozen", False):
    APP_HOME_DIR = Path(sys.executable).resolve().parent
else:
    APP_HOME_DIR = SCRIPT_DIR.parent if SCRIPT_DIR.name == "源码" else SCRIPT_DIR
DEFAULT_BASE_DIR = APP_HOME_DIR / "下载"
DEFAULT_MC_DIR = DEFAULT_BASE_DIR / "Minecraft" / ".minecraft"
DEFAULT_JAVA_DIR = DEFAULT_BASE_DIR / "Java"
DEFAULT_MOD_DIR = DEFAULT_BASE_DIR / "ModLibrary"
MAX_CONCURRENT_TASKS = 4          # GUI 可同时运行的下载任务上限
DEFAULT_FILE_WORKERS = 8          # MOD 文件并发下载线程数

# ---------------------------------------------------------------------------
# 可选依赖：requests
# ---------------------------------------------------------------------------
try:
    import requests  # type: ignore

    HAS_REQUESTS = True
except Exception:  # pragma: no cover - 环境相关
    requests = None  # type: ignore
    HAS_REQUESTS = False

# 仅用于测试：强制走内置 urllib 分支
_FORCE_URLLIB = bool(os.environ.get("PYMC_NO_REQUESTS"))
USE_REQUESTS = HAS_REQUESTS and not _FORCE_URLLIB
NET_ENGINE = "requests" if USE_REQUESTS else "urllib"

# 可选插件：Pillow（用于解析 Modrinth 的 WebP 图标；没有也能正常使用）
try:
    from PIL import Image as _PILImage  # type: ignore

    HAS_PIL = True
except Exception:  # pragma: no cover - 环境相关
    _PILImage = None  # type: ignore
    HAS_PIL = False

APP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) PythonMC-Downloader/1.0"
MODRINTH_UA = "PythonMC-Downloader/1.0 (local desktop app; contact: local user)"

# v1.5.0.0 扩展后端（统一 MOD 库、正版登录、皮肤、启动诊断、三系统辅助）
try:
    import pymc_v15_backend as v15  # type: ignore
except Exception as _v15_import_err:  # pragma: no cover
    v15 = None  # type: ignore

# v1.5.5.0 局域网共享服务器（局域网下载版本包 / Java / 启动脚本 / 启动器）
try:
    import pymc_lan_server as lan  # type: ignore
except Exception as _lan_import_err:  # pragma: no cover
    lan = None  # type: ignore

# v1.5.8.0 Minecraft 联机服务端（选择原版 / Paper / Fabric / Forge 并一键开服）
try:
    import pymc_server_manager as srvmgr  # type: ignore
except Exception as _srv_import_err:  # pragma: no cover
    srvmgr = None  # type: ignore

# v1.7.4.0 服务器插件管理（内置插件、启停/删除/本地安装、Modrinth 在线下载）
try:
    import pymc_plugin_manager as pluginmgr  # type: ignore
except Exception as _plugin_import_err:  # pragma: no cover
    pluginmgr = None  # type: ignore

_session = None
if USE_REQUESTS:
    try:
        _session = requests.Session()
        _adapter = requests.adapters.HTTPAdapter(pool_connections=64, pool_maxsize=64, max_retries=0)
        _session.mount("https://", _adapter)
        _session.mount("http://", _adapter)
        _session.headers.update({"User-Agent": APP_UA})
    except Exception:
        _session = None
        USE_REQUESTS = False
        NET_ENGINE = "urllib"


# ---------------------------------------------------------------------------
# 异常与基础工具
# ---------------------------------------------------------------------------
class DownloadError(Exception):
    """通用下载错误（消息可直接展示给用户）。"""


class ChecksumError(DownloadError):
    """大小或哈希校验失败。"""


class TaskCancelled(Exception):
    """用户取消任务。"""


@dataclass
class TaskResult:
    summary: str
    warning: bool = False


def fmt_bytes(n: Any) -> str:
    if n is None:
        return "未知"
    try:
        n = float(n)
    except (TypeError, ValueError):
        return str(n)
    if n < 0:
        n = 0.0
    if n < 1024:
        return f"{int(n)} B"
    if n < 1024 ** 2:
        return f"{n / 1024:.1f} KB"
    if n < 1024 ** 3:
        return f"{n / 1024 ** 2:.1f} MB"
    return f"{n / 1024 ** 3:.2f} GB"


def fmt_count(n: Any) -> str:
    try:
        n = int(n)
    except (TypeError, ValueError):
        return str(n)
    if n >= 100_000_000:
        return f"{n / 100_000_000:.2f} 亿"
    if n >= 10_000:
        return f"{n / 10_000:.1f} 万"
    return f"{n:,}"


def fmt_duration(sec: float) -> str:
    sec = int(max(0, sec))
    h, rem = divmod(sec, 3600)
    m, s = divmod(rem, 60)
    if h:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m:02d}:{s:02d}"


def safe_filename(name: Any) -> str:
    name = str(name or "").replace("\\", "/")
    name = name.rsplit("/", 1)[-1].strip()
    name = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name)
    name = name.strip(" .")
    return name or "download.bin"


def friendly_error(e: Any) -> str:
    if e is None:
        return "未知错误"
    if isinstance(e, TaskCancelled):
        return "已取消"
    if isinstance(e, DownloadError):
        return str(e)
    if requests is not None:
        try:
            if isinstance(e, requests.exceptions.Timeout):
                return "连接超时"
            if isinstance(e, requests.exceptions.SSLError):
                return "SSL 握手失败（网络被拦截或代理异常）"
            if isinstance(e, requests.exceptions.ConnectionError):
                return "网络连接失败"
            if isinstance(e, requests.exceptions.HTTPError):
                resp = getattr(e, "response", None)
                if resp is not None:
                    return f"HTTP {resp.status_code}"
                return "HTTP 请求失败"
            if isinstance(e, requests.exceptions.RequestException):
                return f"网络请求失败（{type(e).__name__}）"
        except Exception:
            pass
    if isinstance(e, urllib.error.HTTPError):
        return f"HTTP {e.code} {e.reason}".strip()
    if isinstance(e, urllib.error.URLError):
        reason = e.reason
        if isinstance(reason, socket.timeout):
            return "连接超时"
        return f"网络连接失败：{reason}"
    if isinstance(e, (TimeoutError, socket.timeout)):
        return "连接超时"
    return f"{type(e).__name__}: {e}"


def _safe_unlink(path: Path) -> None:
    try:
        if path.exists():
            path.unlink()
    except Exception:
        pass


def config_path() -> Path:
    base = os.environ.get("APPDATA")
    if base:
        return Path(base) / "PythonMC下载器" / "config.json"
    return Path.home() / ".config" / "pymc_downloader" / "config.json"


# ---------------------------------------------------------------------------
# 网络层
# ---------------------------------------------------------------------------
def _headers(extra: Optional[Dict[str, str]] = None) -> Dict[str, str]:
    h = {"User-Agent": APP_UA, "Accept": "*/*"}
    if extra:
        h.update(extra)
    return h


def http_get_bytes(url: str, timeout: int = 25, headers: Optional[Dict[str, str]] = None,
                   ctx: "TaskContext" = None) -> bytes:
    """下载一个小文件/接口响应到内存。"""
    if ctx is not None:
        ctx.check_cancel()
    hdrs = _headers(headers)
    if USE_REQUESTS and _session is not None:
        resp = _session.get(url, timeout=timeout, headers=hdrs)
        resp.raise_for_status()
        return resp.content
    req = urllib.request.Request(url, headers=hdrs)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def fetch_json(urls, timeout: int = 25, ctx: "TaskContext" = None,
               headers: Optional[Dict[str, str]] = None) -> Any:
    """依次尝试 urls，返回解析后的 JSON。"""
    if isinstance(urls, (str, bytes)):
        targets = [urls]
    else:
        targets = list(urls)
    last_err: Any = None
    for url in targets:
        if ctx is not None:
            ctx.check_cancel()
        try:
            raw = http_get_bytes(url, timeout=timeout, headers=headers, ctx=ctx)
            return json.loads(raw.decode("utf-8", errors="replace"))
        except TaskCancelled:
            raise
        except Exception as e:
            last_err = e
            if ctx is not None:
                ctx.log(f"请求失败，尝试下一个地址：{url}（{friendly_error(e)}）", "WARN")
    raise DownloadError(f"获取数据失败：{friendly_error(last_err)}")


def _hash_file(path: Path, algos: List[str]) -> Dict[str, str]:
    hs = {a: hashlib.new(a) for a in algos}
    with open(path, "rb") as f:
        while True:
            block = f.read(1024 * 1024)
            if not block:
                break
            for h in hs.values():
                h.update(block)
    return {a: h.hexdigest() for a, h in hs.items()}


def _expected_hashes(sha1: Optional[str], sha256: Optional[str], sha512: Optional[str]) -> Dict[str, str]:
    out: Dict[str, str] = {}
    if sha1:
        out["sha1"] = sha1.lower()
    if sha256:
        out["sha256"] = sha256.lower()
    if sha512:
        out["sha512"] = sha512.lower()
    return out


def _verify_file(path: Path, size: Optional[int], hashes: Dict[str, str]) -> Tuple[bool, str]:
    if not path.is_file():
        return False, "文件不存在"
    actual = path.stat().st_size
    if size is not None and actual != size:
        return False, f"大小不符（{actual} != {size}）"
    if hashes:
        got = _hash_file(path, list(hashes.keys()))
        for algo, expect in hashes.items():
            if got[algo] != expect:
                return False, f"{algo.upper()} 不匹配"
    return True, ""


def download_file(urls, dest: Any, ctx: "TaskContext" = None, size: Optional[int] = None,
                  sha1: Optional[str] = None, sha256: Optional[str] = None, sha512: Optional[str] = None,
                  label: str = "", allow_skip: bool = True, verify_existing: bool = False,
                  verbose: bool = False) -> str:
    """
    下载单个文件到 dest（先写 .part，校验通过后原子替换）。
    urls 中每个地址按顺序尝试，失败/校验不通过自动切换下一个地址；每个地址最多尝试 2 次。
    返回 "ok" 或 "skipped"。
    """
    dest = Path(dest)
    hashes = _expected_hashes(sha1, sha256, sha512)
    display = label or dest.name

    if allow_skip and dest.is_file():
        if verify_existing:
            ok, _why = _verify_file(dest, size, hashes)
        else:
            actual = dest.stat().st_size
            if size is not None:
                ok = actual == size
            else:
                ok = actual > 0
        if ok:
            skipped_bytes = dest.stat().st_size
            if ctx is not None:
                ctx.add_bytes(size if size is not None else skipped_bytes)
                ctx.file_done(skipped=True)
            if verbose and ctx is not None:
                ctx.log(f"已存在且校验通过，跳过：{display}", "DIM")
            return "skipped"

    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_name(dest.name + f".{os.getpid()}_{threading.get_ident()}.part")
    errors: List[str] = []
    algos = list(hashes.keys())

    if isinstance(urls, str):
        urls = [urls]
    for url in urls:
        for attempt in range(2):
            if ctx is not None:
                ctx.check_cancel()
            got = 0
            try:
                if verbose and ctx is not None:
                    ctx.log(f"连接：{url}", "DIM")
                if USE_REQUESTS and _session is not None:
                    with _session.get(url, stream=True, timeout=30, headers=_headers()) as resp:
                        resp.raise_for_status()
                        with open(part, "wb") as f:
                            for chunk in resp.iter_content(chunk_size=131072):
                                if ctx is not None:
                                    ctx.check_cancel()
                                if not chunk:
                                    continue
                                f.write(chunk)
                                got += len(chunk)
                                if ctx is not None:
                                    ctx.add_bytes(len(chunk))
                else:
                    req = urllib.request.Request(url, headers=_headers())
                    with urllib.request.urlopen(req, timeout=30) as resp, open(part, "wb") as f:
                        while True:
                            if ctx is not None:
                                ctx.check_cancel()
                            chunk = resp.read(131072)
                            if not chunk:
                                break
                            f.write(chunk)
                            got += len(chunk)
                            if ctx is not None:
                                ctx.add_bytes(len(chunk))
                actual = part.stat().st_size
                if size is not None and actual != size:
                    raise ChecksumError(f"文件大小不符（期望 {size}，实际 {actual}）")
                if hashes:
                    got_h = _hash_file(part, algos)
                    for algo, expect in hashes.items():
                        if got_h[algo] != expect:
                            raise ChecksumError(f"{algo.upper()} 校验失败")
                os.replace(part, dest)
                if ctx is not None:
                    ctx.file_done()
                if verbose and ctx is not None:
                    ctx.log(f"下载完成：{display}（{fmt_bytes(actual)}）", "OK")
                return "ok"
            except TaskCancelled:
                _safe_unlink(part)
                if ctx is not None and got:
                    ctx.add_bytes(-got)
                raise
            except Exception as e:
                _safe_unlink(part)
                if ctx is not None and got:
                    ctx.add_bytes(-got)
                errors.append(friendly_error(e))
                if verbose and ctx is not None:
                    ctx.log(f"地址失败：{friendly_error(e)}", "WARN")
                if isinstance(e, ChecksumError):
                    break  # 校验失败：立即换下一个源
                if attempt == 0:
                    time.sleep(0.35)
                    continue
                break
        # next url

    tail = "；".join(dict.fromkeys(errors[-2:])) if errors else "无可用地址"
    raise DownloadError(f"下载失败：{display}（{tail}）")


class TaskContext:
    """任务上下文：日志、进度、取消标志（线程安全）。"""

    def __init__(self, emit: Callable[[tuple], None], cancel_event: threading.Event):
        self.emit = emit
        self._cancel = cancel_event
        self._lock = threading.Lock()
        self.total = 0
        self.done = 0
        self.files_total = 0
        self.files_done = 0
        self.files_skipped = 0
        self.status = ""
        self._last_emit = 0.0

    def cancelled(self) -> bool:
        return self._cancel.is_set()

    def cancel(self) -> None:
        self._cancel.set()

    def check_cancel(self) -> None:
        if self._cancel.is_set():
            raise TaskCancelled()

    def log(self, msg: str, level: str = "INFO") -> None:
        self.emit(("log", level, str(msg)))

    def set_totals(self, total_bytes: int, files_total: int, status: str = "") -> None:
        with self._lock:
            self.total = int(total_bytes or 0)
            self.files_total = int(files_total or 0)
            if status:
                self.status = status
        self._emit_progress(True)

    def set_status(self, text: str) -> None:
        with self._lock:
            self.status = str(text)
        self._emit_progress(False)

    def add_bytes(self, n: int) -> None:
        with self._lock:
            self.done += int(n)
            if self.done < 0:
                self.done = 0
        self._emit_progress(False)

    def file_done(self, skipped: bool = False) -> None:
        with self._lock:
            self.files_done += 1
            if skipped:
                self.files_skipped += 1
        self._emit_progress(False)

    def _emit_progress(self, force: bool) -> None:
        now = time.time()
        if not force and now - self._last_emit < 0.12:
            return
        self._last_emit = now
        with self._lock:
            snap = {
                "done": self.done,
                "total": self.total,
                "files_done": self.files_done,
                "files_total": self.files_total,
                "status": self.status,
            }
        self.emit(("progress", snap))

    def force_progress(self) -> None:
        self._emit_progress(True)


@dataclass
class FileJob:
    urls: List[str]
    dest: Path
    size: Optional[int] = None
    sha1: Optional[str] = None
    sha256: Optional[str] = None
    sha512: Optional[str] = None
    label: str = ""


# ===========================================================================
# 一、Minecraft 下载逻辑
# ===========================================================================
MC_OFFICIAL_MANIFEST = "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json"
MC_MIRROR_MANIFEST = "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"
MC_MIRROR_HOST = "https://bmclapi2.bangbang93.com"

MC_SOURCE_LABELS = ["自动（官方优先，失败切镜像）", "官方源（Mojang）", "BMCLAPI 国内镜像"]
MC_SOURCE_KEYS = {
    "自动（官方优先，失败切镜像）": "auto",
    "官方源（Mojang）": "official",
    "BMCLAPI 国内镜像": "bmclapi",
}
MC_SOURCE_CN = {"auto": "自动", "official": "官方源", "bmclapi": "BMCLAPI 镜像"}
MC_TYPE_CN = {"release": "正式版", "snapshot": "快照", "old_beta": "远古 Beta", "old_alpha": "远古 Alpha"}
MC_TYPE_FILTERS = ["全部类型", "正式版", "快照", "远古版本"]


def local_os_name() -> str:
    if sys.platform.startswith("win"):
        return "windows"
    if sys.platform == "darwin":
        return "osx"
    return "linux"


def local_os_arch() -> str:
    if sys.platform.startswith("win"):
        # 32 位 Python 在 64 位 Windows 上 sys.maxsize 仍是 32 位，必须看系统环境变量判断真实架构
        env_arch = (os.environ.get("PROCESSOR_ARCHITEW6432") or os.environ.get("PROCESSOR_ARCHITECTURE") or "").strip().lower()
        if env_arch in ("amd64", "x86_64", "x64"):
            return "x86_64"
        if env_arch in ("arm64", "aarch64"):
            return "arm64"
        if env_arch in ("x86", "i386", "i686"):
            return "x86"
    machine = platform.machine().lower()
    if machine in ("arm64", "aarch64"):
        return "arm64"
    if machine in ("i386", "i686", "x86"):
        return "x86"
    try:
        if sys.maxsize <= 2 ** 32:
            return "x86"
    except Exception:
        pass
    return "x86_64"


def mirror_url(url: str) -> str:
    if not url:
        return url
    repls = [
        ("https://launchermeta.mojang.com", MC_MIRROR_HOST),
        ("https://piston-meta.mojang.com", MC_MIRROR_HOST),
        ("https://piston-data.mojang.com", MC_MIRROR_HOST),
        ("https://launcher.mojang.com", MC_MIRROR_HOST),
        ("https://libraries.minecraft.net", MC_MIRROR_HOST + "/maven"),
        ("https://resources.download.minecraft.net", MC_MIRROR_HOST + "/assets"),
    ]
    for old, new in repls:
        if url.startswith(old):
            return new + url[len(old):]
    return url


def mc_candidates(url: str, source: str = "auto") -> List[str]:
    if not url:
        return []
    mirrored = mirror_url(url)
    if source == "bmclapi":
        order = [mirrored, url]
    else:
        order = [url, mirrored]
    out: List[str] = []
    for u in order:
        if u and u not in out:
            out.append(u)
    return out


def mc_manifest_candidates(source: str = "auto") -> List[str]:
    if source == "bmclapi":
        return [MC_MIRROR_MANIFEST, MC_OFFICIAL_MANIFEST]
    return [MC_OFFICIAL_MANIFEST, MC_MIRROR_MANIFEST]


def fetch_mc_manifest(source: str = "auto", ctx: Optional[TaskContext] = None) -> Dict[str, Any]:
    try:
        data = fetch_json(mc_manifest_candidates(source), timeout=25, ctx=ctx)
    except TaskCancelled:
        raise
    except Exception as e:
        raise DownloadError(f"无法获取 Minecraft 版本列表：{friendly_error(e)}")
    if not isinstance(data, dict) or not isinstance(data.get("versions"), list):
        raise DownloadError("Minecraft 版本列表数据格式异常")
    return data


def rules_allow(rules: Any, os_name: Optional[str] = None, os_arch: Optional[str] = None) -> bool:
    """按 Mojang version json 的 rules 判断当前系统是否允许。"""
    if not rules:
        return True
    os_name = os_name or local_os_name()
    os_arch = os_arch or local_os_arch()
    allowed = False
    for rule in rules:
        if not isinstance(rule, dict):
            continue
        matched = True
        os_rule = rule.get("os")
        if isinstance(os_rule, dict):
            if "name" in os_rule and os_rule.get("name") != os_name:
                matched = False
            if matched and "arch" in os_rule and os_rule.get("arch") != os_arch:
                matched = False
            if matched and "version" in os_rule:
                try:
                    if not re.search(str(os_rule.get("version")), platform.version()):
                        matched = False
                except re.error:
                    pass
        feats = rule.get("features")
        if feats:
            # 启动器特性（demo / custom_resolution 等）本下载器均不启用
            matched = False
        if matched:
            allowed = rule.get("action") == "allow"
    return allowed


def library_matches_arch(name: Any, os_name: Optional[str] = None, os_arch: Optional[str] = None) -> bool:
    """按系统架构过滤 LWJGL 等 natives 分类库（避免 64 位系统误选 x86 / arm64 的 DLL）。"""
    os_name = os_name or local_os_name()
    os_arch = os_arch or local_os_arch()
    low = str(name or "").lower()
    if os_name == "windows":
        if "natives-windows-arm64" in low:
            return os_arch == "arm64"
        if "natives-windows-x86" in low:
            return os_arch == "x86"
        if "natives-windows" in low:
            return os_arch == "x86_64"
    elif os_name == "osx":
        if "natives-macos-arm64" in low:
            return os_arch == "arm64"
        if "natives-macos" in low:
            return os_arch != "arm64"
    elif os_name == "linux":
        if "natives-linux-arm64" in low or "natives-linux-aarch64" in low:
            return os_arch == "arm64"
        if "natives-linux" in low:
            return os_arch != "arm64"
    return True


def maven_path_from_name(name: Any) -> Tuple[Optional[str], Optional[str]]:
    if not name:
        return None, None
    ext = "jar"
    text = str(name)
    if "@" in text:
        text, ext = text.split("@", 1)
    parts = text.split(":")
    if len(parts) < 3:
        return None, None
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = parts[3] if len(parts) > 3 and parts[3] else None
    filename = f"{artifact}-{version}" + (f"-{classifier}" if classifier else "") + f".{ext}"
    path = "/".join(group.split(".")) + f"/{artifact}/{version}/{filename}"
    return path, filename


def iter_mc_libraries(vj: Dict[str, Any], os_name: Optional[str] = None,
                      os_arch: Optional[str] = None):
    """生成当前系统需要下载的依赖库条目（含旧版本 natives 分类器）。"""
    os_name = os_name or local_os_name()
    os_arch = os_arch or local_os_arch()
    bits = "32" if os_arch == "x86" else "64"
    seen = set()
    for lib in vj.get("libraries") or []:
        if not isinstance(lib, dict):
            continue
        if not rules_allow(lib.get("rules"), os_name, os_arch):
            continue
        if not library_matches_arch(lib.get("name"), os_name, os_arch):
            continue
        downloads = lib.get("downloads")
        entries: List[Dict[str, Any]] = []
        if isinstance(downloads, dict):
            art = downloads.get("artifact")
            if isinstance(art, dict) and art.get("path"):
                entries.append(art)
            natives = lib.get("natives")
            if isinstance(natives, dict):
                key = natives.get(os_name)
                if key:
                    key = str(key).replace("${arch}", bits)
                    cls = downloads.get("classifiers") or {}
                    if isinstance(cls, dict) and isinstance(cls.get(key), dict):
                        entries.append(cls[key])
        elif lib.get("name"):
            # 极早期版本没有 downloads 字段：按 Maven 命名规则拼路径
            base = str(lib.get("url") or "https://libraries.minecraft.net/").rstrip("/") + "/"
            path, _fn = maven_path_from_name(lib.get("name"))
            if path:
                entries.append({"path": path, "url": base + path})
            natives = lib.get("natives")
            if isinstance(natives, dict) and natives.get(os_name):
                key = str(natives.get(os_name)).replace("${arch}", bits)
                path, _fn = maven_path_from_name(f"{lib.get('name')}:{key}")
                if path:
                    entries.append({"path": path, "url": base + path})
        for entry in entries:
            raw_path = entry.get("path")
            if not raw_path:
                continue
            raw_path = str(raw_path).replace("\\", "/").lstrip("/")
            if ".." in raw_path.split("/"):
                continue
            if raw_path in seen:
                continue
            seen.add(raw_path)
            url = entry.get("url") or ("https://libraries.minecraft.net/" + raw_path)
            yield {
                "path": raw_path,
                "url": url,
                "sha1": entry.get("sha1"),
                "size": entry.get("size"),
            }


def summarize_mc_version(vj: Dict[str, Any]) -> Dict[str, Any]:
    jv = (vj.get("javaVersion") or {}).get("majorVersion")
    downloads = vj.get("downloads") or {}
    client = downloads.get("client") or {}
    lib_count = 0
    lib_size = 0
    for lib in iter_mc_libraries(vj):
        lib_count += 1
        try:
            lib_size += int(lib.get("size") or 0)
        except (TypeError, ValueError):
            pass
    ai = vj.get("assetIndex") or {}
    return {
        "java": jv,
        "client_size": client.get("size"),
        "lib_count": lib_count,
        "lib_size": lib_size,
        "asset_total": ai.get("totalSize"),
        "asset_id": ai.get("id"),
        "has_server": bool((downloads.get("server") or {}).get("url")),
        "release": (vj.get("releaseTime") or "")[:10],
        "type": vj.get("type") or "",
    }


def build_mc_jobs(vj: Dict[str, Any], game_dir: Any, version_id: str, source: str = "auto",
                  want_client: bool = True, want_libs: bool = True,
                  want_server: bool = False) -> List[FileJob]:
    game_dir = Path(game_dir)
    vdir = game_dir / "versions" / version_id
    jobs: List[FileJob] = []
    downloads = vj.get("downloads") or {}
    if want_client:
        client = downloads.get("client") or {}
        client_url = client.get("url") or vj.get("minecraftUrl")
        if client_url:
            jobs.append(FileJob(
                urls=mc_candidates(client_url, source),
                dest=vdir / f"{version_id}.jar",
                size=client.get("size"),
                sha1=client.get("sha1"),
                label=f"客户端 {version_id}.jar",
            ))
    if want_libs:
        for lib in iter_mc_libraries(vj):
            parts = lib["path"].split("/")
            jobs.append(FileJob(
                urls=mc_candidates(lib["url"], source),
                dest=game_dir.joinpath("libraries", *parts),
                size=lib.get("size"),
                sha1=lib.get("sha1"),
                label=f"依赖库 {parts[-1]}",
            ))
    if want_server:
        server = downloads.get("server") or {}
        if server.get("url"):
            jobs.append(FileJob(
                urls=mc_candidates(server["url"], source),
                dest=game_dir / "server" / version_id / "server.jar",
                size=server.get("size"),
                sha1=server.get("sha1"),
                label=f"服务端 {version_id}/server.jar",
            ))
    return jobs


def build_asset_jobs(index_json_path: Any, game_dir: Any, source: str = "auto",
                     limit: Optional[int] = None) -> Tuple[List[FileJob], int]:
    try:
        idx = json.loads(Path(index_json_path).read_text(encoding="utf-8"))
    except Exception as e:
        raise DownloadError(f"资源索引解析失败：{friendly_error(e)}")
    objects = idx.get("objects") or {}
    jobs: List[FileJob] = []
    seen_hashes = set()
    for _name, info in objects.items():
        if not isinstance(info, dict):
            continue
        h = info.get("hash")
        if not h or len(str(h)) < 2:
            continue
        h = str(h)
        if h in seen_hashes:
            continue  # 多个资源名指向同一哈希，只需下载一次
        seen_hashes.add(h)
        official = f"https://resources.download.minecraft.net/{h[:2]}/{h}"
        jobs.append(FileJob(
            urls=mc_candidates(official, source),
            dest=Path(game_dir) / "assets" / "objects" / h[:2] / h,
            size=info.get("size"),
            sha1=h,
            label="",
        ))
        if limit is not None and len(jobs) >= limit:
            break
    return jobs, len(objects)


def _mc_worker(job: FileJob, ctx: TaskContext) -> str:
    return download_file(job.urls, job.dest, ctx=ctx, size=job.size, sha1=job.sha1,
                         label=job.label, verbose=False)


def run_mc_task(ctx: TaskContext, version_id: str, entry: Dict[str, Any], source: str,
                game_dir: Any, want_client: bool = True, want_libs: bool = True,
                want_assets: bool = True, want_server: bool = False,
                asset_limit: Optional[int] = None) -> TaskResult:
    t0 = time.time()
    game_dir = Path(str(game_dir)).expanduser()
    if not str(game_dir).strip():
        raise DownloadError("保存目录不能为空")
    ctx.log(f"开始任务：Minecraft {version_id} · 下载源：{MC_SOURCE_CN.get(source, source)}", "STEP")
    ctx.set_status("获取版本 JSON…")
    vj = fetch_json(mc_candidates(entry["url"], source), timeout=30, ctx=ctx)
    if not isinstance(vj, dict):
        raise DownloadError("版本 JSON 格式异常")

    vdir = game_dir / "versions" / version_id
    vdir.mkdir(parents=True, exist_ok=True)
    json_dest = vdir / f"{version_id}.json"
    json_dest.write_text(json.dumps(vj, ensure_ascii=False, indent=2), encoding="utf-8")
    jv = (vj.get("javaVersion") or {}).get("majorVersion")
    extra = f"（需要 Java {jv}）" if jv else ""
    ctx.log(f"版本 JSON 已保存：{json_dest}{extra}", "OK")

    jobs = build_mc_jobs(vj, game_dir, version_id, source, want_client, want_libs, want_server)

    if want_assets:
        ai = vj.get("assetIndex") or {}
        if ai.get("url"):
            index_dest = game_dir / "assets" / "indexes" / f"{ai.get('id') or 'index'}.json"
            ctx.set_status("下载资源索引…")
            download_file(mc_candidates(ai["url"], source), index_dest, ctx=ctx,
                          size=ai.get("size"), sha1=ai.get("sha1"), label="资源索引", verbose=False)
            asset_jobs, total_assets = build_asset_jobs(index_dest, game_dir, source, limit=asset_limit)
            jobs.extend(asset_jobs)
            note = f"（测试模式仅取前 {len(asset_jobs)} 个）" if asset_limit is not None else ""
            ctx.log(f"资源索引：{total_assets} 个资源文件，约 {fmt_bytes(ai.get('totalSize'))}{note}", "INFO")
        else:
            ctx.log("该版本没有 assetIndex，跳过资源文件下载。", "WARN")

    # 日志配置（log4j 配置，版本 JSON 中 logging.client.file）：体积很小，顺带下载，方便启动器直接使用
    try:
        _log_client = ((vj.get("logging") or {}).get("client") or {}) if isinstance(vj.get("logging"), dict) else {}
        _log_file = _log_client.get("file") or {} if isinstance(_log_client, dict) else {}
        if isinstance(_log_file, dict) and _log_file.get("url") and _log_file.get("id"):
            jobs.append(FileJob(
                urls=mc_candidates(_log_file["url"], source),
                dest=game_dir / "assets" / "log_configs" / str(_log_file["id"]),
                size=_log_file.get("size"),
                sha1=_log_file.get("sha1"),
                label="日志配置",
            ))
    except Exception:
        pass

    if not jobs:
        raise DownloadError("没有可下载的内容，请至少勾选一项。")

    total_bytes = sum(int(j.size or 0) for j in jobs)
    workers = 4 if source == "bmclapi" else 12
    ctx.set_totals(total_bytes, len(jobs), f"准备下载 {len(jobs)} 个文件")
    ctx.log(f"共 {len(jobs)} 个文件，约 {fmt_bytes(total_bytes)}，开始下载（{workers} 线程）…", "STEP")

    if ctx.cancelled():
        raise TaskCancelled()

    failed: List[Tuple[str, str]] = []
    ex = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="mc-dl")
    futures: Dict[Any, FileJob] = {}
    it = iter(jobs)

    def submit_next() -> bool:
        while True:
            if ctx.cancelled():
                return False
            try:
                job = next(it)
            except StopIteration:
                return False
            futures[ex.submit(_mc_worker, job, ctx)] = job
            return True

    try:
        for _ in range(workers):
            if not submit_next():
                break
        while futures:
            done, _pending = wait(list(futures.keys()), timeout=0.25, return_when=FIRST_COMPLETED)
            for fut in done:
                job = futures.pop(fut)
                try:
                    fut.result()
                except TaskCancelled:
                    pass
                except Exception as e:
                    name = job.label or job.dest.name
                    failed.append((name, friendly_error(e)))
                    ctx.log(f"下载失败：{name} — {friendly_error(e)}", "ERROR")
                if not ctx.cancelled():
                    submit_next()
            if ctx.cancelled():
                break
    finally:
        if ctx.cancelled():
            for fut in futures:
                fut.cancel()
        ex.shutdown(wait=True)

    if ctx.cancelled():
        raise TaskCancelled()

    ok_count = len(jobs) - len(failed)
    ctx.done = ctx.total
    ctx.force_progress()
    elapsed = fmt_duration(time.time() - t0)
    if failed:
        for name, why in failed[:5]:
            ctx.log(f"失败项：{name} — {why}", "ERROR")
        if len(failed) > 5:
            ctx.log(f"另有 {len(failed) - 5} 个失败项，详见上方日志。", "ERROR")
        summary = (f"Minecraft {version_id} 下载完成，但有 {len(failed)} 个文件失败"
                   f"（成功 {ok_count}/{len(jobs)}），用时 {elapsed}。")
        return TaskResult(summary, warning=True)
    summary = (f"Minecraft {version_id} 下载完成：成功 {ok_count}/{len(jobs)} 个文件，"
               f"约 {fmt_bytes(total_bytes)}，用时 {elapsed} → {game_dir}")
    ctx.log(summary, "OK")
    return TaskResult(summary)


# ===========================================================================
# 二、Java 下载逻辑（Adoptium Temurin JDK）
# ===========================================================================
ADOPTIUM_API = "https://api.adoptium.net/v3"
TUNA_ADOPTIUM = "https://mirrors.tuna.tsinghua.edu.cn/Adoptium"

JAVA_ARCH_LABELS = ["x64（64 位 · 推荐）", "x86（32 位）", "arm64（ARM 64 位）"]
JAVA_ARCH_KEYS = {
    "x64（64 位 · 推荐）": "x64",
    "x86（32 位）": "x86",
    "arm64（ARM 64 位）": "arm64",
}
JAVA_API_ARCH = {"x64": "x64", "x86": "x86", "arm64": "aarch64"}
JAVA_TUNA_ARCH = {"x64": "x64", "x86": "x86", "arm64": "aarch64"}
JAVA_SOURCE_LABELS = ["自动（优先清华镜像）", "清华 TUNA 镜像", "Adoptium 官方（GitHub）"]
JAVA_SOURCE_KEYS = {
    "自动（优先清华镜像）": "auto",
    "清华 TUNA 镜像": "tuna",
    "Adoptium 官方（GitHub）": "official",
}


def fetch_adoptium_releases(ctx: Optional[TaskContext] = None) -> Dict[str, Any]:
    data = fetch_json(f"{ADOPTIUM_API}/info/available_releases", timeout=20, ctx=ctx)
    if not isinstance(data, dict):
        raise DownloadError("Adoptium 返回数据格式异常")
    return data


def fetch_java_package(feature: int, arch: str = "x64", ctx: Optional[TaskContext] = None,
                       os_name: Optional[str] = None) -> Dict[str, Any]:
    api_arch = JAVA_API_ARCH.get(arch, arch)
    os_key = v15.platform_key(os_name) if v15 is not None else local_os_name()
    api_os = v15.adoptium_os(os_key) if v15 is not None else ("windows" if os_key == "windows" else ("mac" if os_key == "osx" else "linux"))
    url = (f"{ADOPTIUM_API}/assets/latest/{int(feature)}/hotspot?os={api_os}"
           f"&architecture={urllib.parse.quote(api_arch)}&image_type=jdk&vendor=eclipse")
    data = fetch_json(url, timeout=25, ctx=ctx)
    if not isinstance(data, list) or not data:
        label = v15.platform_label(os_key) if v15 is not None else os_key
        raise DownloadError(f"Adoptium 暂未提供 Java {feature} 的 {label} {arch} 构建，请更换架构或 Java 版本。")
    item = data[0] or {}
    pkg = (item.get("binary") or {}).get("package") or {}
    if not pkg.get("link") or not pkg.get("name"):
        raise DownloadError(f"Adoptium 返回的 Java {feature} 包信息不完整。")
    return {
        "feature": int(feature),
        "arch": arch,
        "os_name": os_key,
        "name": pkg.get("name"),
        "size": pkg.get("size"),
        "checksum": pkg.get("checksum"),
        "link": pkg.get("link"),
        "release_name": item.get("release_name") or "",
        "semver": (item.get("version") or {}).get("semver") or "",
    }


def java_download_urls(meta: Dict[str, Any], source: str = "auto") -> List[str]:
    feature = meta["feature"]
    arch = meta["arch"]
    name = meta["name"]
    os_key = v15.platform_key(meta.get("os_name")) if v15 is not None else local_os_name()
    api_os = v15.adoptium_os(os_key) if v15 is not None else "windows"
    tuna = f"{TUNA_ADOPTIUM}/{feature}/jdk/{JAVA_TUNA_ARCH.get(arch, arch)}/{api_os}/{urllib.parse.quote(name)}"
    official = meta["link"]
    order = [official, tuna] if source == "official" else [tuna, official]
    out: List[str] = []
    for u in order:
        if u and u not in out:
            out.append(u)
    return out


def extract_zip_safe(zip_path: Any, dest_dir: Any, ctx: Optional[TaskContext] = None,
                     os_name: Optional[str] = None) -> Path:
    """安全解压 JDK 压缩包（Windows ZIP / macOS·Linux tar.gz），返回 JDK 根目录。"""
    if v15 is not None:
        os_key = v15.platform_key(os_name)
        # 已解压过则直接复用（离线也能工作）
        try:
            base = Path(str(dest_dir))
            for child in base.iterdir():
                if child.is_dir() and v15.jdk_java_executable(child, os_key) is not None:
                    if ctx is not None:
                        ctx.log(f"已存在解压结果，跳过解压：{child}", "INFO")
                    return child
        except Exception:
            pass
        if ctx is not None:
            ctx.check_cancel()
        def _cb(text: str) -> None:
            if ctx is not None:
                ctx.set_status(text)
        try:
            return v15.extract_jdk_archive(zip_path, dest_dir, os_key, _cb)
        except TaskCancelled:
            raise
        except Exception as e:
            raise DownloadError(f"JDK 解压失败：{friendly_error(e)}")
    # 回退：原 ZIP 安全解压（仅 Windows）
    zip_path = Path(zip_path)
    dest_dir = Path(dest_dir)
    dest_dir.mkdir(parents=True, exist_ok=True)
    try:
        zf = zipfile.ZipFile(zip_path)
    except Exception as e:
        raise DownloadError(f"压缩包无法打开（可能已损坏）：{friendly_error(e)}")
    with zf:
        infos = zf.infolist()
        if not infos:
            raise DownloadError("压缩包为空")
        for info in infos:
            norm = info.filename.replace("\\", "/")
            if norm.startswith("/") or ".." in norm.split("/") or re.match(r"^[A-Za-z]:", norm):
                raise DownloadError("压缩包内包含不安全路径，已中止解压")
        first = infos[0].filename.replace("\\", "/").split("/")[0]
        target = dest_dir / first if first else dest_dir
        if (target / "bin" / "java.exe").is_file():
            return target
        files = [i for i in infos if not i.is_dir()]
        for info in files:
            if ctx is not None:
                ctx.check_cancel()
            zf.extract(info, dest_dir)
        for info in files:
            if info.filename.replace("\\", "/").endswith("/bin/java.exe"):
                return dest_dir / info.filename.replace("\\", "/").rsplit("/bin/java.exe", 1)[0]
        return target


def run_java_task(ctx: TaskContext, feature: int, arch: str, source: str, dest_dir: Any,
                  auto_extract: bool = True, os_name: Optional[str] = None) -> TaskResult:
    t0 = time.time()
    dest_dir = Path(str(dest_dir)).expanduser()
    if not str(dest_dir).strip():
        raise DownloadError("保存目录不能为空")
    os_key = v15.platform_key(os_name) if v15 is not None else local_os_name()
    plat_label = v15.platform_label(os_key) if v15 is not None else os_key
    fmt_label = v15.jdk_format_label(os_key) if v15 is not None else "ZIP"
    ctx.log(f"开始任务：Java {feature}（{arch}）· {plat_label} · {fmt_label} · {v15.java_api_label() if v15 is not None else 'Adoptium API'}", "STEP")
    ctx.set_status("获取 Adoptium 包信息…")
    meta = fetch_java_package(feature, arch, ctx=ctx, os_name=os_key)
    ctx.log(f"最新版本：{meta.get('release_name') or meta.get('semver') or feature}", "INFO")
    ctx.log(f"文件：{meta['name']}（{fmt_bytes(meta.get('size'))}）", "INFO")
    urls = java_download_urls(meta, source)
    order_names = " → ".join("清华 TUNA 镜像" if "tuna.tsinghua" in u else "Adoptium 官方" for u in urls)
    ctx.log(f"下载地址顺序：{order_names}", "INFO")
    checksum = meta.get("checksum") or ""
    if checksum:
        ctx.log(f"SHA-256：{checksum}", "DIM")

    dest_dir.mkdir(parents=True, exist_ok=True)
    zip_path = dest_dir / safe_filename(meta["name"])
    ctx.set_totals(int(meta.get("size") or 0), 1, f"下载 {meta['name']}")
    status = download_file(urls, zip_path, ctx=ctx, size=meta.get("size"), sha256=checksum or None,
                           label=meta["name"], verify_existing=True, verbose=True)
    if status == "skipped":
        ctx.log(f"压缩包已存在且 SHA-256 校验通过：{zip_path}", "OK")
    else:
        ctx.log(f"压缩包已下载并通过校验：{zip_path}", "OK")
    ctx.done = ctx.total
    ctx.files_done = ctx.files_total
    ctx.force_progress()

    warn = False
    if auto_extract:
        ctx.set_status("正在解压 JDK…")
        ctx.log(f"正在解压到：{dest_dir} …", "STEP")
        java_home = extract_zip_safe(zip_path, dest_dir, ctx=ctx, os_name=os_key)
        java_exe = v15.jdk_java_executable(java_home, os_key) if v15 is not None else (java_home / "bin" / "java.exe")
        if java_exe is not None and Path(str(java_exe)).is_file():
            ctx.log(f"Java 解压完成：{java_home}", "OK")
            ctx.log(f"{Path(str(java_exe)).name}：{java_exe}", "OK")
        else:
            warn = True
            ctx.log(f"解压完成，但未找到 Java 可执行文件（bin/java 或 Contents/Home/bin/java），请检查目录：{java_home}", "WARN")
        summary = f"Java {feature}（{arch}）下载并解压完成（{plat_label}）：{java_home}"
    else:
        summary = f"Java {feature}（{arch}）下载完成（{plat_label}）：{zip_path}"
    summary += f" · 用时 {fmt_duration(time.time() - t0)}"
    return TaskResult(summary, warning=warn)


# ===========================================================================
# 三、MOD 下载逻辑（Modrinth）
# ===========================================================================
MODRINTH_API = "https://api.modrinth.com/v2"
MOD_LOADERS = ["全部", "Fabric", "Forge", "NeoForge", "Quilt"]
MOD_SORTS = {"相关度": "relevance", "下载量": "downloads", "最近更新": "updated", "最新发布": "newest"}
MOD_TYPE_CN = {"release": "正式版", "beta": "测试版", "alpha": "内测版"}


def modrinth_get(path: str, params: Optional[Dict[str, str]] = None, timeout: int = 25,
                 ctx: Optional[TaskContext] = None) -> Any:
    url = MODRINTH_API + path
    if params:
        clean = {k: v for k, v in params.items() if v is not None}
        if clean:
            url += "?" + urllib.parse.urlencode(clean)
    raw = http_get_bytes(url, timeout=timeout, ctx=ctx,
                         headers={"User-Agent": MODRINTH_UA, "Accept": "application/json"})
    try:
        return json.loads(raw.decode("utf-8", errors="replace"))
    except Exception as e:
        raise DownloadError(f"Modrinth 返回数据解析失败：{e}")


def modrinth_search(query: str = "", game_version: str = "", loader: str = "",
                    sort: str = "relevance", limit: int = 30,
                    ctx: Optional[TaskContext] = None, project_type: str = "mod") -> Dict[str, Any]:
    facets: List[List[str]] = [["project_type:%s" % (project_type or "mod")]]
    gv = (game_version or "").strip()
    if gv and gv != "全部":
        facets.append([f"versions:{gv}"])
    ld = (loader or "").strip()
    if ld and ld != "全部":
        facets.append([f"categories:{ld.lower()}"])
    params = {
        "query": (query or "").strip(),
        "limit": str(int(limit)),
        "index": sort or "relevance",
        "facets": json.dumps(facets, separators=(",", ":")),
    }
    return modrinth_get("/search", params, ctx=ctx)


def modrinth_versions(project_id: str, game_version: str = "", loader: str = "",
                      ctx: Optional[TaskContext] = None) -> List[Dict[str, Any]]:
    params: Dict[str, str] = {}
    gv = (game_version or "").strip()
    if gv and gv != "全部":
        params["game_versions"] = json.dumps([gv])
    ld = (loader or "").strip()
    if ld and ld != "全部":
        params["loaders"] = json.dumps([ld.lower()])
    data = modrinth_get(f"/project/{urllib.parse.quote(str(project_id))}/version", params, ctx=ctx)
    return data if isinstance(data, list) else []


def primary_mod_file(version: Dict[str, Any]) -> Dict[str, Any]:
    files = version.get("files") or []
    if not files:
        raise DownloadError("该版本没有可下载的文件")
    for f in files:
        if isinstance(f, dict) and f.get("primary"):
            return f
    return files[0]


def resolve_mod_dependencies(root_version: Dict[str, Any], game_version: str = "", loader: str = "",
                             ctx: Optional[TaskContext] = None, max_deps: int = 30) -> List[Dict[str, Any]]:
    """广度优先解析 required 依赖，返回需要一并下载的 version 字典列表。"""
    resolved: List[Dict[str, Any]] = []
    visited_projects = {root_version.get("project_id")}
    visited_versions = {root_version.get("id")}
    queue_list: List[Dict[str, Any]] = [root_version]

    def log(msg: str, level: str = "WARN") -> None:
        if ctx is not None:
            ctx.log(msg, level)

    while queue_list and len(resolved) < max_deps:
        cur = queue_list.pop(0)
        for dep in cur.get("dependencies") or []:
            if not isinstance(dep, dict) or dep.get("dependency_type") != "required":
                continue
            vid = dep.get("version_id")
            pid = dep.get("project_id")
            dv: Optional[Dict[str, Any]] = None
            if vid:
                if vid in visited_versions:
                    continue
                try:
                    dv = modrinth_get(f"/version/{urllib.parse.quote(str(vid))}")
                except Exception as e:
                    log(f"依赖版本获取失败（{vid}）：{friendly_error(e)}")
                    continue
                visited_versions.add(vid)
                pid = dv.get("project_id") or pid
                if not pid or pid in visited_projects:
                    continue
            elif pid:
                if pid in visited_projects:
                    continue
                gv = game_version.strip() if (game_version and game_version.strip() != "全部") else None
                if not gv:
                    gvs = cur.get("game_versions") or []
                    gv = gvs[-1] if gvs else ""
                ld = loader.strip() if (loader and loader.strip() != "全部") else None
                if not ld:
                    cur_loaders = [str(x).lower() for x in (cur.get("loaders") or [])]
                    for cand in ("fabric", "neoforge", "forge", "quilt"):
                        if cand in cur_loaders:
                            ld = cand
                            break
                    if not ld and cur_loaders:
                        ld = cur_loaders[0]
                try:
                    cands = modrinth_versions(pid, gv, ld or "", ctx=None)
                    if not cands and ld:
                        cands = modrinth_versions(pid, gv, "", ctx=None)
                except Exception as e:
                    log(f"依赖 {pid} 查询失败：{friendly_error(e)}")
                    continue
                if not cands:
                    log(f"未找到必需前置 {pid} 的兼容版本（{gv or '任意版本'} / {ld or '任意加载器'}），可手动搜索下载。")
                    continue
                dv = cands[0]
                pid = dv.get("project_id") or pid
            else:
                continue
            if not dv or not pid or pid in visited_projects:
                continue
            visited_projects.add(pid)
            if dv.get("id"):
                visited_versions.add(dv.get("id"))
            resolved.append(dv)
            queue_list.append(dv)
        if len(resolved) >= max_deps:
            log(f"必需前置超过 {max_deps} 个，已停止继续解析。")
            break
    return resolved


def _mod_download_worker(job: FileJob, ctx: TaskContext) -> str:
    return download_file(job.urls, job.dest, ctx=ctx, size=job.size, sha1=job.sha1,
                         sha512=job.sha512, label=job.label, verbose=False)


def run_mod_batch_task(ctx: TaskContext, items: List[Dict[str, Any]], game_version: str, loader: str,
                       dest_dir: Any, auto_deps: bool = True,
                       workers: int = DEFAULT_FILE_WORKERS,
                       library_root: Optional[Any] = None) -> TaskResult:
    """同时下载多个 MOD（每个 item 为 {'title': 项目名, 'version': version dict}）。

    可选自动解析每个 MOD 的必需前置依赖；所有文件通过线程池并发下载。
    library_root 不为空时，文件按「加载器/项目」直接存入统一 MOD 库并登记元数据。
    """
    t0 = time.time()
    dest_dir = Path(str(dest_dir)).expanduser()
    if not str(dest_dir).strip():
        raise DownloadError("保存目录不能为空")
    dest_dir.mkdir(parents=True, exist_ok=True)
    if not items:
        raise DownloadError("没有选择要下载的 MOD")
    try:
        workers = max(1, min(int(workers or DEFAULT_FILE_WORKERS), 16))
    except (TypeError, ValueError):
        workers = DEFAULT_FILE_WORKERS
    titles = "、".join(str(it.get("title") or "?") for it in items[:5])
    if len(items) > 5:
        titles += f" 等 {len(items)} 个"
    ctx.log(f"开始任务：MOD 下载「{titles}」（{workers} 个文件并发下载）", "STEP")

    plan: List[Tuple[str, Dict[str, Any], bool]] = []  # (标题, version, 是否前置依赖)
    seen_keys = set()
    seen_projects = set()
    skipped_items: List[str] = []

    def _add_version(title: str, ver: Dict[str, Any], is_dep: bool) -> bool:
        if not isinstance(ver, dict):
            return False
        vid = ver.get("id")
        try:
            f = primary_mod_file(ver)
            key = str(f.get("url") or f.get("filename") or vid or "")
        except Exception:
            key = str(vid or "")
        if key and key in seen_keys:
            return False
        if key:
            seen_keys.add(key)
        plan.append((title, ver, is_dep))
        return True

    for it in items:
        if ctx.cancelled():
            raise TaskCancelled()
        title = str(it.get("title") or "MOD")
        root_version = it.get("version") or {}
        if not root_version:
            skipped_items.append(title)
            ctx.log(f"「{title}」没有可用版本，已跳过。", "WARN")
            continue
        pid = root_version.get("project_id")
        if pid:
            seen_projects.add(pid)
        _add_version(title, root_version, False)
        if auto_deps:
            ctx.set_status(f"解析「{title}」的必需前置依赖…")
            ctx.log(f"正在解析「{title}」的必需前置依赖…", "STEP")
            try:
                deps = resolve_mod_dependencies(root_version, game_version, loader, ctx=ctx)
            except TaskCancelled:
                raise
            except Exception as e:
                deps = []
                ctx.log(f"「{title}」依赖解析出错（将只下载本体）：{friendly_error(e)}", "WARN")
            added = 0
            for dv in deps:
                dpid = dv.get("project_id")
                if dpid and dpid in seen_projects:
                    continue
                if _add_version(str(dv.get("project_id") or "前置依赖"), dv, True):
                    added += 1
                    if dpid:
                        seen_projects.add(dpid)
            if added:
                ctx.log(f"「{title}」发现 {added} 个必需前置依赖，将一并下载。", "INFO")
            else:
                ctx.log(f"「{title}」没有额外需要下载的必需前置依赖。", "INFO")

    jobs: List[FileJob] = []
    job_titles: List[str] = []
    job_meta: List[Dict[str, Any]] = []
    total_bytes = 0
    bad_plan = 0
    lib_root = Path(str(library_root)).expanduser() if library_root else None
    if lib_root is not None:
        lib_root.mkdir(parents=True, exist_ok=True)
    for title, ver, is_dep in plan:
        try:
            f = primary_mod_file(ver)
        except Exception as e:
            bad_plan += 1
            ctx.log(f"跳过「{title}」：{friendly_error(e)}", "ERROR")
            continue
        filename = safe_filename(f.get("filename"))
        eff_loader = loader
        try:
            v_loaders = ver.get("loaders") or []
            if (not eff_loader or eff_loader in ("全部", "Any")) and v_loaders:
                eff_loader = str(v_loaders[0])
            if eff_loader in ("", "全部"):
                eff_loader = "common"
        except Exception:
            eff_loader = loader or "common"
        if lib_root is not None:
            lkey = v15.canonical_loader_key(eff_loader) if v15 is not None else "common"
            pid_part = safe_filename(str(ver.get("project_id") or title or "unknown"))
            dest = lib_root / lkey / pid_part / filename
            try:
                dest.parent.mkdir(parents=True, exist_ok=True)
            except Exception:
                pass
        else:
            dest = dest_dir / filename
        hashes = f.get("hashes") or {}
        job = FileJob(
            urls=[f.get("url")], dest=dest, size=f.get("size"),
            sha1=hashes.get("sha1"), sha512=hashes.get("sha512"),
            label=filename,
        )
        jobs.append(job)
        job_titles.append(filename if not is_dep else f"{filename}（{title} 的前置）")
        job_meta.append({"title": title, "version": ver, "loader": eff_loader, "is_dep": is_dep})
        try:
            total_bytes += int(f.get("size") or 0)
        except (TypeError, ValueError):
            pass
    if not jobs:
        raise DownloadError("没有找到可下载的 MOD 文件，请检查筛选条件后重试。")

    ctx.set_totals(total_bytes, len(jobs), f"共 {len(jobs)} 个文件（{workers} 线程并发）")
    ctx.log(f"共 {len(jobs)} 个文件，约 {fmt_bytes(total_bytes)}，开始同时下载（{workers} 线程并发）…", "STEP")
    if ctx.cancelled():
        raise TaskCancelled()

    failed: List[Tuple[str, str]] = []
    ex = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="mod-dl")
    futures: Dict[Any, Tuple[FileJob, str]] = {}
    it_jobs = iter(zip(jobs, job_titles))

    def submit_next() -> bool:
        while True:
            if ctx.cancelled():
                return False
            try:
                job, jt = next(it_jobs)
            except StopIteration:
                return False
            futures[ex.submit(_mod_download_worker, job, ctx)] = (job, jt)
            return True

    try:
        for _ in range(workers):
            if not submit_next():
                break
        while futures:
            done, _pending = wait(list(futures.keys()), timeout=0.25, return_when=FIRST_COMPLETED)
            for fut in done:
                job, _jt = futures.pop(fut)
                try:
                    status = fut.result()
                    if status == "skipped":
                        ctx.log(f"已存在，跳过：{job.label}", "INFO")
                    else:
                        ctx.log(f"已下载：{job.label}（{fmt_bytes(job.size)}）", "OK")
                except TaskCancelled:
                    pass
                except Exception as e:
                    failed.append((job.label or job.dest.name, friendly_error(e)))
                    ctx.log(f"下载失败：{job.label or job.dest.name} — {friendly_error(e)}", "ERROR")
                if not ctx.cancelled():
                    submit_next()
            if ctx.cancelled():
                break
    finally:
        if ctx.cancelled():
            for fut in futures:
                fut.cancel()
        ex.shutdown(wait=True)

    if ctx.cancelled():
        raise TaskCancelled()

    # 登记到统一 MOD 库（按加载器分类，可跨版本启用）
    registered = 0
    if lib_root is not None and v15 is not None:
        for job, meta in zip(jobs, job_meta):
            if not job.dest.is_file():
                continue
            ver = meta.get("version") or {}
            try:
                key = v15.register_mod_in_library(
                    lib_root, job.dest,
                    project_id=str(ver.get("project_id") or ""),
                    title=str(meta.get("title") or ""),
                    description="",
                    loader=str(meta.get("loader") or loader or ""),
                    game_versions=list(ver.get("game_versions") or []),
                    version_number=str(ver.get("version_number") or ""),
                    version_id=str(ver.get("id") or ""),
                    filename=job.dest.name,
                )
                if key:
                    registered += 1
            except Exception as e:
                ctx.log(f"MOD 库登记失败：{job.dest.name}（{friendly_error(e)}）", "WARN")
        if registered:
            ctx.log(f"已加入统一 MOD 库（按加载器分类）：{lib_root}，共 {registered} 个文件；可在「MOD 管理」中按版本启用。", "OK")

    ctx.done = ctx.total
    ctx.force_progress()
    elapsed = fmt_duration(time.time() - t0)
    ok_count = len(jobs) - len(failed)
    extra = f"（共 {len(items)} 个 MOD 请求，含自动前置依赖）" if len(items) > 1 else ""
    if failed or skipped_items or bad_plan:
        notes = []
        if failed:
            notes.append(f"{len(failed)} 个文件失败")
        if skipped_items:
            notes.append(f"{len(skipped_items)} 个 MOD 无可用版本")
        note_txt = "，" + "、".join(notes) if notes else ""
        summary = (f"MOD 下载完成{note_txt}（成功 {ok_count}/{len(jobs)} 个文件），"
                   f"用时 {elapsed} → {dest_dir}")
        return TaskResult(summary, warning=True)
    summary = f"MOD 下载完成：{ok_count} 个文件{extra}，用时 {elapsed} → {dest_dir}"
    ctx.log(summary, "OK")
    return TaskResult(summary)


def run_mod_task(ctx: TaskContext, root_version: Dict[str, Any], game_version: str, loader: str,
                 dest_dir: Any, auto_deps: bool = True,
                 project_title: str = "", library_root: Optional[Any] = None,
                 workers: int = DEFAULT_FILE_WORKERS) -> TaskResult:
    title = project_title or root_version.get("project_id") or "MOD"
    return run_mod_batch_task(ctx, [{"title": title, "version": root_version}],
                              game_version, loader, dest_dir, auto_deps,
                              workers=workers, library_root=library_root)


# ===========================================================================
# 四、启动已下载的 Minecraft（离线模式）
# ===========================================================================
def _load_version_chain(game_dir: Any, version_id: str) -> Tuple[Dict[str, Any], List[Tuple[str, Dict[str, Any]]]]:
    """读取版本 JSON（支持 inheritsFrom 继承合并），返回 (合并后的 JSON, 版本链)。"""
    game_dir = Path(str(game_dir)).expanduser()
    chain: List[Tuple[str, Dict[str, Any]]] = []
    seen = set()
    cur = str(version_id or "").strip()
    if not cur:
        raise DownloadError("版本号不能为空")
    while cur and cur not in seen:
        seen.add(cur)
        p = game_dir / "versions" / cur / f"{cur}.json"
        if not p.is_file():
            if not chain:
                raise DownloadError(f"找不到版本 {cur} 的 JSON 文件，请先下载该版本：{p}")
            break
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            raise DownloadError(f"版本 JSON 解析失败：{friendly_error(e)}")
        if not isinstance(data, dict):
            raise DownloadError("版本 JSON 格式异常")
        chain.append((cur, data))
        parent = data.get("inheritsFrom")
        if not parent:
            break
        cur = str(parent)
    if not chain:
        raise DownloadError(f"找不到版本 {version_id}，请先下载该版本。")
    chain_rev = list(reversed(chain))  # 父版本在前
    merged: Dict[str, Any] = {}
    libs: List[Any] = []
    jvm_args: List[Any] = []
    game_args: List[Any] = []
    for _cid, data in chain_rev:
        merged.update({k: v for k, v in data.items() if k not in ("libraries", "arguments")})
        if isinstance(data.get("libraries"), list):
            libs.extend(data["libraries"])
        args = data.get("arguments")
        if isinstance(args, dict):
            if isinstance(args.get("jvm"), list):
                jvm_args.extend(args["jvm"])
            if isinstance(args.get("game"), list):
                game_args.extend(args["game"])
    merged["libraries"] = libs
    if jvm_args or game_args:
        merged["arguments"] = {"jvm": jvm_args, "game": game_args}
    merged["id"] = str(version_id)
    return merged, chain


def load_launch_version_json(game_dir: Any, version_id: str) -> Tuple[Dict[str, Any], Path, List[str]]:
    """读取版本 JSON（支持 inheritsFrom 继承合并），返回 (合并后的 JSON, 客户端 jar 路径, 版本链)。"""
    game_dir = Path(str(game_dir)).expanduser()
    merged, chain = _load_version_chain(game_dir, version_id)
    client_jar: Optional[Path] = None
    for cid, _data in chain:
        p = game_dir / "versions" / cid / f"{cid}.jar"
        if p.is_file():
            client_jar = p
            break
    if client_jar is None:
        raise DownloadError(f"缺少客户端 {version_id}.jar，请先点击「开始下载所选版本」（勾选客户端 client.jar）。")
    return merged, client_jar, [c[0] for c in chain]


def _auto_fill_jobs(jobs: List[FileJob], progress_cb: Optional[Callable[[int, str], Any]],
                    start_pct: int, end_pct: int, label: str) -> int:
    """并发下载自动补齐的文件，并把进度映射到 progress_cb。"""
    if not jobs:
        if progress_cb is not None:
            try:
                progress_cb(int(end_pct), f"{label}：文件完整，无需补齐")
            except Exception:
                pass
        return 0
    total_bytes = sum(int(j.size or 0) for j in jobs)
    cancel_event = threading.Event()

    def emit(evt: tuple) -> None:
        if evt and evt[0] == "progress" and progress_cb is not None:
            snap = evt[1] if len(evt) > 1 and isinstance(evt[1], dict) else {}
            total = int(snap.get("total") or 0)
            done = int(snap.get("done") or 0)
            ft = int(snap.get("files_total") or len(jobs))
            fd = int(snap.get("files_done") or 0)
            if total > 0:
                frac = max(0.0, min(1.0, done / float(total)))
            elif ft > 0:
                frac = max(0.0, min(1.0, fd / float(ft)))
            else:
                frac = 0.0
            pct = int(start_pct + (end_pct - start_pct) * frac)
            if fd >= ft and ft > 0:
                text = f"{label}完成（{fd}/{ft} 个文件）"
            else:
                text = f"{label}（{fd}/{ft} 个文件）"
            try:
                progress_cb(pct, text)
            except Exception:
                pass

    ctx = TaskContext(emit, cancel_event)
    ctx.set_totals(total_bytes, len(jobs), f"准备补齐 {len(jobs)} 个文件")
    failed: List[Tuple[str, str]] = []
    workers = 8
    ex = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="pymc-fill")
    futures: Dict[Any, FileJob] = {}
    it = iter(jobs)

    def submit_next() -> bool:
        try:
            job = next(it)
        except StopIteration:
            return False
        futures[ex.submit(_mc_worker, job, ctx)] = job
        return True

    try:
        for _ in range(workers):
            if not submit_next():
                break
        while futures:
            done, _pending = wait(list(futures.keys()), timeout=0.25, return_when=FIRST_COMPLETED)
            for fut in done:
                job = futures.pop(fut)
                try:
                    fut.result()
                except TaskCancelled:
                    pass
                except Exception as e:
                    failed.append((job.label or job.dest.name, friendly_error(e)))
                submit_next()
    finally:
        ex.shutdown(wait=True)
    if progress_cb is not None:
        try:
            progress_cb(int(end_pct), f"{label}完成（{len(jobs) - len(failed)}/{len(jobs)} 个文件）")
        except Exception:
            pass
    if failed:
        name, why = failed[0]
        more = f" 等 {len(failed)} 个文件" if len(failed) > 1 else ""
        raise DownloadError(f"自动补齐文件失败：{name}{more} — {why}")
    return len(jobs)


def auto_complete_mc_files(game_dir: Any, version_id: str, source: str = "auto",
                           progress_cb: Optional[Callable[[int, str], Any]] = None) -> int:
    """启动游戏前自动检查并补齐缺失的客户端、依赖库、资源索引和资源文件。"""
    def report(pct: int, text: str) -> None:
        if progress_cb is not None:
            try:
                progress_cb(int(pct), str(text))
            except Exception:
                pass

    gd = Path(str(game_dir)).expanduser()
    report(2, "正在检查版本配置和缺失文件…")
    merged, chain = _load_version_chain(gd, version_id)
    core_jobs: List[FileJob] = []

    # 1) 客户端 jar：链上每个声明了 client 下载的版本都检查（含 Forge / NeoForge 的父版本）
    for cid, data in chain:
        downloads = data.get("downloads") if isinstance(data.get("downloads"), dict) else {}
        client = downloads.get("client") if isinstance(downloads.get("client"), dict) else {}
        url = client.get("url")
        if not url:
            continue
        dest = gd / "versions" / cid / f"{cid}.jar"
        need = not dest.is_file()
        if not need and client.get("size"):
            try:
                need = dest.stat().st_size != int(client.get("size"))
            except Exception:
                need = False
        if need:
            core_jobs.append(FileJob(
                urls=mc_candidates(str(url), source),
                dest=dest,
                size=client.get("size"),
                sha1=client.get("sha1"),
                label=f"客户端 {cid}.jar",
            ))

    # 2) 依赖库（含 natives 原生库）
    for lib in iter_mc_libraries(merged):
        rel = str(lib.get("path") or "").replace("\\", "/").lstrip("/")
        if not rel or ".." in rel.split("/"):
            continue
        dest = gd.joinpath("libraries", *rel.split("/"))
        need = not dest.is_file()
        if not need and lib.get("size"):
            try:
                need = dest.stat().st_size != int(lib.get("size"))
            except Exception:
                need = False
        if need:
            core_jobs.append(FileJob(
                urls=mc_candidates(str(lib.get("url") or ""), source),
                dest=dest,
                size=lib.get("size"),
                sha1=lib.get("sha1"),
                label=f"依赖库 {rel.split('/')[-1]}",
            ))

    # 3) 资源索引
    ai = merged.get("assetIndex") if isinstance(merged.get("assetIndex"), dict) else {}
    asset_id = str(ai.get("id") or merged.get("assets") or "legacy")
    index_dest = gd / "assets" / "indexes" / f"{asset_id}.json"
    if ai.get("url"):
        need = not index_dest.is_file()
        if not need and ai.get("size"):
            try:
                need = index_dest.stat().st_size != int(ai.get("size"))
            except Exception:
                need = False
        if need:
            core_jobs.append(FileJob(
                urls=mc_candidates(str(ai.get("url")), source),
                dest=index_dest,
                size=ai.get("size"),
                sha1=ai.get("sha1"),
                label="资源索引",
            ))

    # 4) 日志配置（很小，缺失时顺带补齐）
    try:
        log_client = ((merged.get("logging") or {}).get("client") or {}) if isinstance(merged.get("logging"), dict) else {}
        log_file = log_client.get("file") if isinstance(log_client, dict) else None
        if isinstance(log_file, dict) and log_file.get("url") and log_file.get("id"):
            dest = gd / "assets" / "log_configs" / str(log_file.get("id"))
            need = not dest.is_file()
            if not need and log_file.get("size"):
                try:
                    need = dest.stat().st_size != int(log_file.get("size"))
                except Exception:
                    need = False
            if need:
                core_jobs.append(FileJob(
                    urls=mc_candidates(str(log_file.get("url")), source),
                    dest=dest,
                    size=log_file.get("size"),
                    sha1=log_file.get("sha1"),
                    label="日志配置",
                ))
    except Exception:
        pass

    filled = 0
    if core_jobs:
        report(6, f"发现 {len(core_jobs)} 个缺失的核心文件，正在自动补齐…")
        filled += _auto_fill_jobs(core_jobs, progress_cb, 6, 40, "补齐客户端与依赖库")
    else:
        report(40, "客户端和依赖库完整，正在检查资源文件…")

    # 5) 资源文件（音频、贴图等）
    asset_jobs: List[FileJob] = []
    if index_dest.is_file():
        try:
            all_assets, _total_assets = build_asset_jobs(index_dest, gd, source)
            for job in all_assets:
                need = not job.dest.is_file()
                if not need and job.size is not None:
                    try:
                        need = job.dest.stat().st_size != int(job.size)
                    except Exception:
                        need = False
                if need:
                    asset_jobs.append(job)
        except Exception:
            asset_jobs = []
    if asset_jobs:
        report(42, f"发现 {len(asset_jobs)} 个缺失的资源文件，正在自动补齐…")
        filled += _auto_fill_jobs(asset_jobs, progress_cb, 42, 72, "补齐资源文件")
    else:
        report(72, "资源文件完整，继续启动…")
    report(74, "文件自动补齐检查完成，正在准备启动…")
    return filled


def _iter_process_tree_pids(root_pid: int) -> List[int]:
    """取进程及其子进程 PID（Windows 下用于等待 Minecraft 窗口）。"""
    pids: List[int] = [int(root_pid)]
    if os.name != "nt":
        return pids
    try:
        import ctypes
        from ctypes import wintypes as wt
        TH32CS_SNAPPROCESS = 0x00000002

        class PROCESSENTRY32W(ctypes.Structure):
            _fields_ = [
                ("dwSize", wt.DWORD),
                ("cntUsage", wt.DWORD),
                ("th32ProcessID", wt.DWORD),
                ("th32DefaultHeapID", ctypes.c_void_p),
                ("th32ModuleID", wt.DWORD),
                ("cntThreads", wt.DWORD),
                ("th32ParentProcessID", wt.DWORD),
                ("pcPriClassBase", ctypes.c_long),
                ("dwFlags", wt.DWORD),
                ("szExeFile", ctypes.c_wchar * 260),
            ]

        k32 = ctypes.windll.kernel32
        k32.CreateToolhelp32Snapshot.argtypes = [wt.DWORD, wt.DWORD]
        k32.CreateToolhelp32Snapshot.restype = wt.HANDLE
        k32.Process32FirstW.argtypes = [wt.HANDLE, ctypes.c_void_p]
        k32.Process32FirstW.restype = wt.BOOL
        k32.Process32NextW.argtypes = [wt.HANDLE, ctypes.c_void_p]
        k32.Process32NextW.restype = wt.BOOL
        k32.CloseHandle.argtypes = [wt.HANDLE]
        k32.CloseHandle.restype = wt.BOOL
        snap = k32.CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)
        invalid = int(ctypes.c_void_p(-1).value or 0)
        if snap and int(snap) != invalid:
            pairs: List[Tuple[int, int]] = []
            try:
                pe = PROCESSENTRY32W()
                pe.dwSize = ctypes.sizeof(PROCESSENTRY32W)
                ok = k32.Process32FirstW(snap, ctypes.byref(pe))
                while ok:
                    pairs.append((int(pe.th32ProcessID), int(pe.th32ParentProcessID)))
                    ok = k32.Process32NextW(snap, ctypes.byref(pe))
            finally:
                k32.CloseHandle(snap)
            changed = True
            while changed:
                changed = False
                for pid, ppid in pairs:
                    if ppid in pids and pid not in pids:
                        pids.append(pid)
                        changed = True
    except Exception:
        pass
    return pids


def _find_visible_window_for_pids(pids: List[int]) -> Optional[int]:
    if os.name != "nt":
        return None
    try:
        import ctypes
        from ctypes import wintypes as wt
        user32 = ctypes.windll.user32
        WNDENUMPROC = ctypes.WINFUNCTYPE(wt.BOOL, wt.HWND, wt.LPARAM)
        user32.EnumWindows.argtypes = [WNDENUMPROC, wt.LPARAM]
        user32.EnumWindows.restype = wt.BOOL
        user32.IsWindowVisible.argtypes = [wt.HWND]
        user32.IsWindowVisible.restype = wt.BOOL
        user32.GetWindowThreadProcessId.argtypes = [wt.HWND, ctypes.POINTER(wt.DWORD)]
        user32.GetWindowThreadProcessId.restype = wt.DWORD
        user32.GetWindowRect.argtypes = [wt.HWND, ctypes.POINTER(wt.RECT)]
        user32.GetWindowRect.restype = wt.BOOL
        pid_set = set(int(p) for p in pids)
        found: List[int] = []

        def cb(hwnd: Any, lparam: Any) -> bool:
            try:
                if not user32.IsWindowVisible(hwnd):
                    return True
                pid = wt.DWORD(0)
                user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
                if int(pid.value) not in pid_set:
                    return True
                rect = wt.RECT()
                if user32.GetWindowRect(hwnd, ctypes.byref(rect)):
                    w = int(rect.right) - int(rect.left)
                    h = int(rect.bottom) - int(rect.top)
                    if w >= 160 and h >= 100:
                        found.append(int(hwnd))
                        return False
            except Exception:
                pass
            return True

        user32.EnumWindows(WNDENUMPROC(cb), 0)
        return found[0] if found else None
    except Exception:
        return None


def _unix_game_window_visible(proc: Any) -> Optional[bool]:
    """macOS / Linux 下尝试检测游戏窗口；工具不可用时返回 None，由调用方按进程存活判断。"""
    if sys.platform == "darwin":
        try:
            script = 'tell application "System Events" to count (every process whose unix id is %d and visible is true)' % int(proc.pid)
            r = subprocess.run(["osascript", "-e", script], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=3)
            if r.returncode == 0:
                return int(str(r.stdout.decode("utf-8", "ignore")).strip() or "0") > 0
        except Exception:
            return None
        return None
    try:
        if shutil.which("xdotool"):
            r = subprocess.run(["xdotool", "search", "--onlyvisible", "--pid", str(int(proc.pid))],
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=2)
            if r.returncode == 0:
                return bool(str(r.stdout.decode("utf-8", "ignore")).strip())
        if shutil.which("wmctrl"):
            r = subprocess.run(["wmctrl", "-lp"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=2)
            if r.returncode == 0:
                for line in str(r.stdout.decode("utf-8", "ignore")).splitlines():
                    parts = line.split()
                    if len(parts) >= 3 and parts[2] == str(int(proc.pid)):
                        return True
                return False
    except Exception:
        return None
    return None


def _wait_for_minecraft_window_unix(proc: Any, timeout: float,
                                    progress_cb: Optional[Callable[[int, str], Any]] = None) -> Tuple[bool, str]:
    t0 = time.time()
    last_report = 0.0
    while True:
        elapsed = time.time() - t0
        rc = proc.poll()
        if rc is not None:
            return False, f"游戏进程已退出（退出码 {rc}），没有等到 Minecraft 窗口。请查看日志 logs/pythonmc_launch.log。"
        vis = _unix_game_window_visible(proc)
        if vis:
            try:
                time.sleep(0.35)
            except Exception:
                pass
            if progress_cb is not None:
                try:
                    progress_cb(100, "Minecraft 窗口已出现，启动成功！")
                except Exception:
                    pass
            return True, ""
        # 没有可用的窗口检测工具时，进程连续存活 10 秒即视为启动成功（macOS / Linux 增强兼容）
        if vis is None and elapsed >= 10.0:
            if progress_cb is not None:
                try:
                    progress_cb(100, "Minecraft 进程运行正常，启动成功！")
                except Exception:
                    pass
            return True, ""
        if elapsed >= timeout:
            return False, f"等待 {int(timeout)} 秒仍未检测到 Minecraft 窗口，游戏进程仍在运行，请手动查看游戏窗口或 logs/pythonmc_launch.log。"
        if progress_cb is not None and time.time() - last_report >= 1.0:
            last_report = time.time()
            try:
                progress_cb(int(min(99, 96 + elapsed / max(1.0, timeout) * 2.0)),
                            f"正在等待 Minecraft 窗口出现…（已等待 {int(elapsed)} 秒）")
            except Exception:
                pass
        time.sleep(0.25)


def wait_for_minecraft_window(proc: Any, timeout: float = 180.0,
                              progress_cb: Optional[Callable[[int, str], Any]] = None) -> Tuple[bool, str]:
    """等待 Minecraft 游戏窗口真正弹出后再结束启动进度。"""
    if os.name != "nt":
        return _wait_for_minecraft_window_unix(proc, timeout, progress_cb)
    t0 = time.time()
    last_report = 0.0
    while True:
        elapsed = time.time() - t0
        try:
            pids = _iter_process_tree_pids(proc.pid)
        except Exception:
            pids = [int(proc.pid)]
        if _find_visible_window_for_pids(pids):
            try:
                time.sleep(0.35)
            except Exception:
                pass
            if progress_cb is not None:
                try:
                    progress_cb(100, "Minecraft 窗口已出现，启动成功！")
                except Exception:
                    pass
            return True, ""
        rc = proc.poll()
        if rc is not None:
            return False, f"游戏进程已退出（退出码 {rc}），没有等到 Minecraft 窗口。请查看日志 logs/pythonmc_launch.log。"
        if elapsed >= timeout:
            return False, f"等待 {int(timeout)} 秒仍未检测到 Minecraft 窗口，游戏进程仍在运行，请手动查看游戏窗口或 logs/pythonmc_launch.log。"
        if progress_cb is not None and time.time() - last_report >= 1.0:
            last_report = time.time()
            try:
                progress_cb(int(min(99, 96 + elapsed / max(1.0, timeout) * 2.0)),
                            f"正在等待 Minecraft 窗口出现…（已等待 {int(elapsed)} 秒）")
            except Exception:
                pass
        time.sleep(0.25)


def list_installed_mc_versions(game_dir: Any) -> List[str]:
    """列出目录中已存在版本 JSON 的 Minecraft 版本（按 JSON 修改时间倒序）。"""
    game_dir = Path(str(game_dir)).expanduser()
    vroot = game_dir / "versions"
    out: List[str] = []
    try:
        for child in vroot.iterdir():
            if child.is_dir() and (child / f"{child.name}.json").is_file():
                out.append(child.name)
    except Exception:
        return []

    def _mtime(vid: str) -> float:
        try:
            return (vroot / vid / f"{vid}.json").stat().st_mtime
        except Exception:
            return 0.0

    out.sort(key=_mtime, reverse=True)
    return out


def _collect_launch_files(vj: Dict[str, Any], game_dir: Path, client_jar: Path) -> Dict[str, Any]:
    os_name = local_os_name()
    os_arch = local_os_arch()
    bits = "32" if os_arch == "x86" else "64"
    cp_paths: List[str] = []
    native_jars: List[Path] = []
    missing: List[str] = []
    seen_cp = set()
    seen_native = set()

    def add_cp(rel: Any) -> None:
        rel = str(rel or "").replace("\\", "/").lstrip("/")
        if not rel or ".." in rel.split("/") or rel in seen_cp:
            return
        seen_cp.add(rel)
        p = game_dir / "libraries" / rel
        if not p.is_file():
            missing.append(rel.split("/")[-1])
        cp_paths.append(str(p))

    def add_native(rel: Any) -> None:
        rel = str(rel or "").replace("\\", "/").lstrip("/")
        if not rel or ".." in rel.split("/") or rel in seen_native:
            return
        seen_native.add(rel)
        p = game_dir / "libraries" / rel
        if not p.is_file():
            missing.append(rel.split("/")[-1])
            return
        native_jars.append(p)

    for lib in vj.get("libraries") or []:
        if not isinstance(lib, dict):
            continue
        if not rules_allow(lib.get("rules"), os_name, os_arch):
            continue
        if not library_matches_arch(lib.get("name"), os_name, os_arch):
            continue
        downloads = lib.get("downloads")
        name = str(lib.get("name") or "")
        parts = name.split(":") if name else []
        classifier = parts[3] if len(parts) >= 4 else ""
        artifact_path: Optional[str] = None
        if isinstance(downloads, dict):
            art = downloads.get("artifact")
            if isinstance(art, dict) and art.get("path"):
                artifact_path = str(art.get("path"))
        elif name:
            # 仅极早期没有 downloads 字段的版本库才按 Maven 命名规则拼 artifact；
            # 有 downloads 但没有 artifact 的是「纯 natives 库」（如 jinput-platform），不能加入 classpath。
            path, _fn = maven_path_from_name(name)
            artifact_path = path
        if artifact_path:
            low = artifact_path.lower()
            is_native_artifact = ("natives" in classifier.lower()) or ("-natives-" in low)
            if is_native_artifact:
                add_native(artifact_path)
            else:
                add_cp(artifact_path)
        natives = lib.get("natives")
        if isinstance(natives, dict):
            key = natives.get(os_name)
            if key:
                key = str(key).replace("${arch}", bits)
                classifier_path = None
                if isinstance(downloads, dict):
                    cls = downloads.get("classifiers") or {}
                    if isinstance(cls, dict) and isinstance(cls.get(key), dict):
                        classifier_path = cls[key].get("path")
                if not classifier_path and name:
                    classifier_path, _fn = maven_path_from_name(f"{name}:{key}")
                if classifier_path:
                    add_native(classifier_path)
    return {"classpath": cp_paths + [str(client_jar)], "native_jars": native_jars, "missing": missing}


def extract_minecraft_natives(native_jars: List[Path], natives_dir: Path) -> int:
    """清空并解压 natives 原生库（DLL）到版本目录的 natives 文件夹。"""
    natives_dir.mkdir(parents=True, exist_ok=True)
    for old in list(natives_dir.iterdir()):
        try:
            if old.is_file():
                old.unlink()
            elif old.is_dir():
                shutil.rmtree(old, ignore_errors=True)
        except Exception:
            pass
    count = 0
    for jar in native_jars:
        try:
            zf = zipfile.ZipFile(jar)
        except Exception:
            continue
        with zf:
            for info in zf.infolist():
                if info.is_dir():
                    continue
                name = info.filename.replace("\\", "/")
                if name.upper().startswith("META-INF/") or ".." in name.split("/"):
                    continue
                base = name.rsplit("/", 1)[-1]
                if not base:
                    continue
                out = natives_dir / base
                try:
                    with zf.open(info) as src, open(out, "wb") as dst:
                        shutil.copyfileobj(src, dst)
                    count += 1
                except Exception:
                    continue
    return count


_JAVA_MAJOR_CACHE: Dict[str, Optional[int]] = {}


def _java_major_from_path(java_exe: Path) -> Optional[int]:
    key = str(java_exe)
    if key in _JAVA_MAJOR_CACHE:
        return _JAVA_MAJOR_CACHE[key]
    major: Optional[int] = None
    try:
        release = Path(java_exe).parent.parent / "release"
        if release.is_file():
            text = release.read_text(encoding="utf-8", errors="ignore")
            m = re.search(r'JAVA_VERSION="(?:1\.)?(\d+)', text)
            if m:
                major = int(m.group(1))
    except Exception:
        pass
    if major is None:
        try:
            proc_kwargs: Dict[str, Any] = {"stdout": subprocess.PIPE, "stderr": subprocess.PIPE, "timeout": 8}
            if os.name == "nt":
                flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
                if flags:
                    proc_kwargs["creationflags"] = flags
            proc = subprocess.run([str(java_exe), "-version"], **proc_kwargs)
            text = (proc.stderr or b"").decode("utf-8", errors="ignore") + (proc.stdout or b"").decode("utf-8", errors="ignore")
            m = re.search(r'version "(?:1\.)?(\d+)', text)
            if m:
                major = int(m.group(1))
        except Exception:
            pass
    _JAVA_MAJOR_CACHE[key] = major
    return major


def discover_java_installations(game_dir: Any = None,
                                java_dirs: Optional[List[Any]] = None) -> List[Dict[str, Any]]:
    """查找常见位置的 java.exe 并识别大版本（含 .minecraft/runtime 与常见 JDK 安装目录）。"""
    roots: List[Path] = []
    seen_roots = set()

    def add_root(p: Any) -> None:
        if not p:
            return
        try:
            rp = Path(str(p)).expanduser()
        except Exception:
            return
        key = str(rp).lower() if os.name == "nt" else str(rp)
        if key in seen_roots:
            return
        seen_roots.add(key)
        roots.append(rp)

    for d in (java_dirs or []):
        add_root(d)
    if game_dir:
        try:
            gd = Path(str(game_dir)).expanduser()
            add_root(gd / "Java")
            add_root(gd / "runtime")
            add_root(gd.parent / "Java")
            add_root(gd.parent / "runtime")
            add_root(gd.parent.parent / "Java")
            add_root(gd.parent.parent / "runtime")
        except Exception:
            pass
    add_root(DEFAULT_JAVA_DIR)
    env_jh = os.environ.get("JAVA_HOME")
    if env_jh:
        add_root(env_jh)
    if os.name == "nt":
        pf = os.environ.get("ProgramFiles")
        pfx = os.environ.get("ProgramFiles(x86)")
        lad = os.environ.get("LOCALAPPDATA")
        appd = os.environ.get("APPDATA")
        vendors = ["Java", "Eclipse Adoptium", "AdoptOpenJDK", "Microsoft", "Zulu", "BellSoft",
                   "Amazon Corretto", "Temurin", "Semeru", "Azul", "OpenJDK"]
        for base in (pf, pfx):
            if base:
                for child in vendors:
                    add_root(Path(base) / child)
        if lad:
            for child in vendors:
                add_root(Path(lad) / "Programs" / child)
            add_root(Path(lad) / "Packages" / "Microsoft.4297127D64EC6_8wekyb3d8bbwe"
                     / "LocalCache" / "Local" / "runtime")
        if appd:
            add_root(Path(appd) / ".minecraft" / "runtime")
    else:
        # macOS / Linux 常见 Java 安装位置
        for p in (Path("/usr/bin/java"), Path("/usr/local/bin/java"), Path("/opt/homebrew/bin/java"),
                  Path("/usr/lib/jvm"), Path("/usr/java"), Path("/opt/java"), Path("/opt/jdk"),
                  Path("/Library/Java/JavaVirtualMachines"),
                  Path.home() / "Library" / "Java" / "JavaVirtualMachines",
                  Path.home() / ".minecraft" / "runtime", Path.home() / ".sdkman" / "candidates" / "java"):
            add_root(p)

    cand: List[Path] = []
    seen = set()

    def add(p: Path) -> None:
        try:
            rp = p.resolve()
        except Exception:
            rp = p
        key = str(rp).lower() if os.name == "nt" else str(rp)
        if key in seen:
            return
        seen.add(key)
        cand.append(p)

    exe_names = ("java.exe",) if os.name == "nt" else ("java", "java.exe")
    for root in roots:
        try:
            r = Path(root)
            if not r.exists():
                continue
            if r.is_file():
                if r.name.lower() in ("java.exe", "java"):
                    add(r)
                continue
            if (r / "bin" / exe_names[0]).is_file():
                add(r / "bin" / exe_names[0])
                continue
            if not r.is_dir():
                continue
            stack: List[Tuple[Path, int]] = [(r, 0)]
            visited = 0
            while stack and visited < 1500:
                d, depth = stack.pop()
                if depth >= 3:
                    continue
                try:
                    entries = list(d.iterdir())
                except Exception:
                    continue
                for sub in entries:
                    if visited >= 1500:
                        break
                    if not sub.is_dir():
                        continue
                    visited += 1
                    found = False
                    for exe_name in exe_names:
                        for cand_exe in (sub / "bin" / exe_name, sub / "Contents" / "Home" / "bin" / exe_name):
                            if cand_exe.is_file():
                                add(cand_exe)
                                found = True
                                break
                        if found:
                            break
                    if not found and depth + 1 < 3:
                        stack.append((sub, depth + 1))
        except Exception:
            continue
    which = shutil.which("java.exe") or shutil.which("java")
    if which:
        add(Path(which))
    out: List[Dict[str, Any]] = []
    seen_exe = set()
    for p in cand:
        key = str(p).lower() if os.name == "nt" else str(p)
        if key in seen_exe:
            continue
        seen_exe.add(key)
        out.append({"path": str(p), "major": _java_major_from_path(p)})
    return out


def select_java_for_version(required_major: Optional[int], game_dir: Any = None,
                            explicit_java: Optional[str] = None,
                            java_dirs: Optional[List[Any]] = None) -> Dict[str, Any]:
    warnings: List[str] = []
    if explicit_java:
        p = Path(str(explicit_java)).expanduser()
        if not p.is_file():
            raise DownloadError(f"指定的 Java 不存在：{p}")
        major = _java_major_from_path(p)
        if required_major and major and major != required_major:
            warnings.append(f"指定的 Java 是 Java {major}，但该版本推荐 Java {required_major}，仍按指定路径启动。")
        return {"path": str(p), "major": major, "warnings": warnings}
    installs = discover_java_installations(game_dir, java_dirs)
    if not installs:
        raise DownloadError(
            f"未检测到可用的 Java。该版本需要 Java {required_major or 8}，请先在「Java 下载」页下载并解压，或在「Java」栏填写 java.exe 路径。")
    exact = [i for i in installs if required_major and i.get("major") == required_major]
    if exact:
        chosen = exact[0]
        return {"path": chosen["path"], "major": chosen.get("major"), "warnings": warnings}
    known = [i for i in installs if i.get("major")]
    if known:
        ge = sorted([i for i in known if required_major and i["major"] >= required_major], key=lambda x: x["major"])
        chosen = ge[0] if ge else sorted(known, key=lambda x: x["major"], reverse=True)[0]
    else:
        chosen = installs[0]
    if required_major and chosen.get("major") != required_major:
        warnings.append(
            f"未找到精确匹配的 Java {required_major}，改用 Java {chosen.get('major') or '未知版本'}（{chosen['path']}）。"
            f"如启动报错，请先在「Java 下载」页下载 Java {required_major} 后再试。")
    return {"path": chosen["path"], "major": chosen.get("major"), "warnings": warnings}


def _expand_launch_entries(entries: Any, repl: Dict[str, str], os_name: str, os_arch: str) -> List[str]:
    raw_list: List[str] = []
    if isinstance(entries, list):
        for item in entries:
            if isinstance(item, str):
                raw_list.append(item)
            elif isinstance(item, dict):
                if not rules_allow(item.get("rules"), os_name, os_arch):
                    continue
                val = item.get("value")
                if isinstance(val, str):
                    raw_list.append(val)
                elif isinstance(val, list):
                    for v in val:
                        if isinstance(v, str):
                            raw_list.append(v)

    def _sub(m):
        return str(repl.get(m.group(1), ""))

    return [re.sub(r"\$\{([A-Za-z0-9_]+)\}", _sub, token) for token in raw_list]


def build_minecraft_launch(game_dir: Any, version_id: str, player_name: str = "Player",
                           java_exe: Optional[str] = None, max_mem_mb: int = 2048,
                           min_mem_mb: Optional[int] = None,
                           java_dirs: Optional[List[Any]] = None,
                           progress_cb: Optional[Callable[[int, str], Any]] = None,
                           auth_profile: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """检查已下载的版本文件并生成启动命令（支持微软正版账号 / 离线模式）。"""
    def report(pct: int, text: str) -> None:
        if progress_cb is not None:
            try:
                progress_cb(pct, text)
            except Exception:
                pass

    game_dir = Path(str(game_dir)).expanduser()
    version_id = str(version_id or "").strip()
    if not version_id:
        raise DownloadError("版本号不能为空")
    report(8, "正在读取版本配置…")
    vj, client_jar, chain = load_launch_version_json(game_dir, version_id)
    report(18, "版本配置已读取，正在检查依赖库文件…")
    files = _collect_launch_files(vj, game_dir, client_jar)
    if files["missing"]:
        miss = list(dict.fromkeys(files["missing"]))
        raise DownloadError(f"缺少 {len(miss)} 个依赖库文件（例如 {miss[0]}），请先点击「开始下载所选版本」补全依赖库。")
    report(32, "依赖库检查完成，正在匹配 Java 运行环境…")
    ai = vj.get("assetIndex") or {}
    asset_id = str(ai.get("id") or vj.get("assets") or "legacy")
    index_path = game_dir / "assets" / "indexes" / f"{asset_id}.json"
    if not index_path.is_file():
        raise DownloadError(f"缺少资源索引 {index_path.name}，请先下载该版本并勾选「资源文件 assets」。")
    warnings: List[str] = []
    try:
        max_mem_mb = int(max_mem_mb)
    except (TypeError, ValueError):
        max_mem_mb = 2048
    max_mem_mb = max(256, min(65536, max_mem_mb))
    if min_mem_mb is None:
        min_mem_mb = min(512, max_mem_mb)
    try:
        min_mem_mb = max(128, min(int(min_mem_mb), max_mem_mb))
    except (TypeError, ValueError):
        min_mem_mb = min(512, max_mem_mb)

    jv_major = (vj.get("javaVersion") or {}).get("majorVersion") if isinstance(vj.get("javaVersion"), dict) else None
    try:
        required_major = int(jv_major) if jv_major else 8
    except (TypeError, ValueError):
        required_major = 8
    java_info = select_java_for_version(required_major, game_dir, java_exe, java_dirs)
    java_path = java_info["path"]
    warnings.extend(java_info.get("warnings") or [])
    report(48, f"已匹配 Java {java_info.get('major') or '?'}，正在解压 natives 原生库…")

    natives_dir = game_dir / "versions" / version_id / "natives"
    extracted = extract_minecraft_natives(files["native_jars"], natives_dir)
    if not files["native_jars"]:
        warnings.append("该版本没有 natives 原生库条目，已跳过原生库解压。")
    report(66, f"原生库已就绪（{extracted} 个文件），正在生成启动参数…")

    name = str(player_name or "").strip() or "Player"
    if len(name) > 16:
        name = name[:16]
    offline_uuid = uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest(), version=3).hex
    auth_uuid = offline_uuid
    auth_access_token = "0"
    auth_user_type = "legacy"
    auth_mode = "离线模式"
    auth_source = "offline"
    if isinstance(auth_profile, dict) and str(auth_profile.get("access_token") or "").strip() and str(auth_profile.get("uuid") or "").strip():
        name = str(auth_profile.get("name") or name or "Player").strip()[:16]
        auth_uuid = re.sub(r"[^0-9a-fA-F]", "", str(auth_profile.get("uuid") or "")) or offline_uuid
        auth_access_token = str(auth_profile.get("access_token") or "0")
        auth_user_type = str(auth_profile.get("user_type") or "msa")
        auth_mode = "正版（微软账号）"
        auth_source = str(auth_profile.get("source") or "microsoft")
    cp_str = os.pathsep.join(files["classpath"])
    repl: Dict[str, str] = {
        "auth_player_name": name,
        "version_name": version_id,
        "game_directory": str(game_dir),
        "assets_root": str(game_dir / "assets"),
        "game_assets": str(game_dir / "assets" / "virtual" / asset_id),
        "assets_index_name": asset_id,
        "auth_uuid": auth_uuid,
        "auth_access_token": auth_access_token,
        "auth_session": auth_access_token,
        "clientid": "0",
        "auth_xuid": "0",
        "user_type": auth_user_type,
        "user_properties": "{}",
        "version_type": str(vj.get("type") or "release"),
        "natives_directory": str(natives_dir),
        "launcher_name": "PythonMC",
        "launcher_version": APP_VERSION,
        "classpath": cp_str,
        "classpath_separator": os.pathsep,
        "library_directory": str(game_dir / "libraries"),
        "resolution_width": "",
        "resolution_height": "",
        "quickPlayPath": "",
        "quickPlaySingleplayer": "",
        "quickPlayMultiplayer": "",
        "quickPlayRealms": "",
    }
    os_name = local_os_name()
    os_arch = local_os_arch()
    args_obj = vj.get("arguments") if isinstance(vj.get("arguments"), dict) else {}
    jvm_entries = args_obj.get("jvm") if isinstance(args_obj.get("jvm"), list) else []
    game_entries = args_obj.get("game") if isinstance(args_obj.get("game"), list) else []

    jvm_args: List[str] = [f"-Xms{min_mem_mb}M", f"-Xmx{max_mem_mb}M"]
    if jvm_entries:
        jvm_args.extend(_expand_launch_entries(jvm_entries, repl, os_name, os_arch))
    else:
        jvm_args.append(f"-Djava.library.path={natives_dir}")
    log_obj = vj.get("logging") if isinstance(vj.get("logging"), dict) else {}
    log_client = log_obj.get("client") if isinstance(log_obj.get("client"), dict) else {}
    log_file = log_client.get("file") if isinstance(log_client.get("file"), dict) else {}
    log_arg = log_client.get("argument")
    if log_file.get("id") and log_arg:
        log_path = game_dir / "assets" / "log_configs" / str(log_file.get("id"))
        if log_path.is_file():
            jvm_args.append(str(log_arg).replace("${path}", str(log_path)))
        else:
            warnings.append(f"缺少日志配置文件 {log_file.get('id')}（不影响启动，可重新下载该版本补全）。")
    if not any(a in ("-cp", "-classpath") for a in jvm_args):
        jvm_args.extend(["-cp", cp_str])
    elif cp_str not in jvm_args:
        # 某些版本 JSON 中 -cp 后面没有使用 ${classpath}，补上 classpath 以防万一
        try:
            ci = max(i for i, a in enumerate(jvm_args) if a in ("-cp", "-classpath"))
            if ci == len(jvm_args) - 1:
                jvm_args.append(cp_str)
        except Exception:
            jvm_args.extend(["-cp", cp_str])

    if game_entries:
        game_args = _expand_launch_entries(game_entries, repl, os_name, os_arch)
    else:
        raw = str(vj.get("minecraftArguments") or "")
        if not raw:
            raise DownloadError("版本 JSON 缺少启动参数（arguments / minecraftArguments）。")
        game_args = [re.sub(r"\$\{([A-Za-z0-9_]+)\}",
                            lambda m: str(repl.get(m.group(1), "")), tok) for tok in raw.split()]
    main_class = str(vj.get("mainClass") or "").strip()
    if not main_class:
        raise DownloadError("版本 JSON 缺少 mainClass，无法启动。")
    argv = [java_path] + [a for a in jvm_args if a != ""] + [main_class] + game_args
    report(86, "启动参数已生成，正在启动游戏进程…")
    return {
        "argv": argv,
        "java": java_path,
        "java_major": java_info.get("major"),
        "required_java": required_major,
        "version_id": version_id,
        "game_dir": str(game_dir),
        "natives_dir": str(natives_dir),
        "natives_extracted": extracted,
        "classpath_count": len(files["classpath"]),
        "warnings": warnings,
        "chain": chain,
        "player": name,
        "uuid": auth_uuid,
        "auth_mode": auth_mode,
        "auth_source": auth_source,
    }


def format_launch_plan(plan: Dict[str, Any]) -> str:
    return (f"Minecraft {plan.get('version_id')} 已启动：Java {plan.get('java_major') or '?'}"
            f"（版本推荐 Java {plan.get('required_java')}） · 依赖库 {plan.get('classpath_count')} 个"
            f" · 玩家 {plan.get('player')}")


def start_minecraft_game(plan: Dict[str, Any], no_window: Optional[bool] = None) -> subprocess.Popen:
    """启动 Minecraft Java 进程，返回 Popen 对象。"""
    argv = list(plan.get("argv") or [])
    if not argv:
        raise DownloadError("启动命令为空")
    game_dir = Path(str(plan.get("game_dir") or "."))
    log_path = game_dir / "logs" / "pythonmc_launch.log"
    try:
        log_path.parent.mkdir(parents=True, exist_ok=True)
    except Exception:
        pass
    kwargs: Dict[str, Any] = {"cwd": str(game_dir), "stdin": subprocess.DEVNULL}
    if os.name == "nt":
        use_no_window = True if no_window is None else bool(no_window)
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if use_no_window else 0
        if flags:
            kwargs["creationflags"] = flags
    log_fh = None
    try:
        log_fh = open(str(log_path), "wb")
        kwargs["stdout"] = log_fh
        kwargs["stderr"] = subprocess.STDOUT
    except Exception:
        kwargs["stdout"] = subprocess.DEVNULL
        kwargs["stderr"] = subprocess.DEVNULL
    try:
        proc = subprocess.Popen(argv, **kwargs)
    except Exception as e:
        raise DownloadError(f"无法启动 Java 进程：{friendly_error(e)}")
    finally:
        if log_fh is not None:
            try:
                log_fh.close()
            except Exception:
                pass
    return proc


# ===========================================================================
# 三·五、MOD 加载器下载（Fabric / Quilt / Forge / NeoForge）与游戏目录辅助
# ===========================================================================
LOADER_KINDS = ["Fabric", "Quilt", "Forge", "NeoForge"]
LOADER_DESCRIPTIONS = {
    "Fabric": "轻量、更新快的 MOD 加载器，适合性能优化与小型整合",
    "Quilt": "Fabric 分支加载器，兼容大部分 Fabric MOD",
    "Forge": "老牌 MOD 加载器，大型整合包与内容 MOD 常用",
    "NeoForge": "Forge 分支，面向 Minecraft 1.20.2 及以上版本",
}


def canonical_loader(loader: Any) -> str:
    key = str(loader or "").strip().lower().replace("-", "").replace("_", "")
    if key in ("neoforge", "neoforged"):
        return "NeoForge"
    if key == "fabric":
        return "Fabric"
    if key == "quilt":
        return "Quilt"
    if key == "forge":
        return "Forge"
    raise DownloadError(f"不支持的 MOD 加载器：{loader}（支持 Fabric / Quilt / Forge / NeoForge）")


def loader_uses_installer(loader: Any) -> bool:
    return canonical_loader(loader) in ("Forge", "NeoForge")


def normalize_mc_dir_path(raw: Any) -> Optional[Path]:
    """把用户选择的路径规范成 .minecraft 游戏目录：支持选择 .minecraft 本身、它的上级目录或普通文件夹。"""
    if raw is None:
        return None
    text = str(raw).strip().strip('"')
    if not text:
        return None
    try:
        p = Path(text).expanduser()
        if p.exists():
            try:
                p = p.resolve()
            except Exception:
                pass
        if p.name.lower() == ".minecraft":
            return p
        sub = p / ".minecraft"
        if sub.is_dir():
            try:
                return sub.resolve()
            except Exception:
                return sub
        if (p / "versions").is_dir() or (p / "launcher_profiles.json").is_file():
            return p
        return p
    except Exception:
        return None


def discover_mc_game_dirs(extra_dirs: Optional[List[Any]] = None) -> List[str]:
    """列出已存在的常见 Minecraft 游戏目录（以及用户添加的目录）。"""
    cands: List[Path] = []
    seen = set()

    def add(raw: Any) -> None:
        p = normalize_mc_dir_path(raw)
        if p is None:
            return
        try:
            key = str(p).lower() if os.name == "nt" else str(p)
        except Exception:
            key = str(p)
        if key in seen:
            return
        if not p.is_dir():
            return
        seen.add(key)
        cands.append(p)

    for raw in (extra_dirs or []):
        add(raw)
    appd = os.environ.get("APPDATA")
    if appd:
        add(Path(appd) / ".minecraft")
    try:
        add(Path.home() / "AppData" / "Roaming" / ".minecraft")
    except Exception:
        pass
    add(DEFAULT_MC_DIR)
    return [str(p) for p in cands]


def _guess_loader_kind(version_id: str, vj: Dict[str, Any]) -> str:
    low = (str(version_id) + " " + str(vj.get("mainClass") or "")).lower()
    if "neoforge" in low:
        return "NeoForge"
    if "quilt" in low:
        return "Quilt"
    if "fabric" in low:
        return "Fabric"
    if "forge" in low:
        return "Forge"
    return "原版"


def detect_installed_version_info(game_dir: Any, version_id: str) -> Dict[str, Any]:
    game_dir = Path(str(game_dir)).expanduser()
    vid = str(version_id)
    info: Dict[str, Any] = {"id": vid, "loader": "原版", "java": "?", "base": vid, "type": ""}
    p = game_dir / "versions" / vid / f"{vid}.json"
    if not p.is_file():
        return info
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
    except Exception:
        return info
    if not isinstance(data, dict):
        return info
    info["type"] = str(data.get("type") or "")
    cur_id = vid
    cur: Any = data
    seen = set()
    base = vid
    while isinstance(cur, dict) and cur_id not in seen:
        seen.add(cur_id)
        if info["loader"] == "原版":
            info["loader"] = _guess_loader_kind(cur_id, cur)
        if info["java"] == "?":
            jv = cur.get("javaVersion")
            if isinstance(jv, dict) and jv.get("majorVersion"):
                info["java"] = str(jv.get("majorVersion"))
        parent = cur.get("inheritsFrom")
        if not parent:
            base = cur_id
            break
        cur_id = str(parent)
        base = cur_id
        pp = game_dir / "versions" / cur_id / f"{cur_id}.json"
        if not pp.is_file():
            break
        try:
            cur = json.loads(pp.read_text(encoding="utf-8"))
        except Exception:
            break
    info["base"] = base
    return info


def _fetch_text_urls(urls: List[str], timeout: int = 30, ctx: Optional["TaskContext"] = None) -> str:
    last_err: Any = None
    for url in urls:
        if ctx is not None:
            ctx.check_cancel()
        try:
            raw = http_get_bytes(url, timeout=timeout, ctx=ctx)
            return raw.decode("utf-8", errors="replace")
        except TaskCancelled:
            raise
        except Exception as e:
            last_err = e
            if ctx is not None:
                ctx.log(f"请求失败，尝试下一个地址：{url}（{friendly_error(e)}）", "WARN")
    raise DownloadError(f"获取数据失败：{friendly_error(last_err)}")


_MAVEN_META_CACHE: Dict[str, List[str]] = {}


def _maven_metadata_versions(urls: List[str], ctx: Optional["TaskContext"] = None) -> List[str]:
    last_err: Any = None
    for url in urls:
        if url in _MAVEN_META_CACHE and _MAVEN_META_CACHE[url]:
            return list(_MAVEN_META_CACHE[url])
        for attempt in range(2):
            try:
                text = _fetch_text_urls([url], timeout=30, ctx=ctx)
                versions = re.findall(r"<version>\s*([^<\s]+)\s*</version>", text)
                if versions:
                    _MAVEN_META_CACHE[url] = versions
                    return versions
                last_err = DownloadError("元数据中没有 version 列表")
            except TaskCancelled:
                raise
            except Exception as e:
                last_err = e
                if attempt == 0:
                    time.sleep(0.6)
    raise DownloadError(f"获取加载器版本列表失败：{friendly_error(last_err)}")


def _version_tuple(text: str) -> Tuple[int, ...]:
    nums = [int(x) for x in re.findall(r"\d+", str(text or ""))]
    return tuple(nums)


def _loader_stable_flag(ver: str) -> bool:
    low = str(ver or "").lower()
    return not any(x in low for x in ("beta", "alpha", "rc", "pre", "snapshot"))


def _neoforge_prefixes(mc_version: str) -> List[str]:
    mc = str(mc_version or "").strip()
    parts = mc.split(".")
    if not parts:
        return []
    if parts[0] == "1":
        if len(parts) < 3:
            return []
        try:
            minor = int(parts[1])
            patch = int(parts[2])
        except Exception:
            return []
        if (minor, patch) < (20, 2):
            return []
        return [f"{minor}.{patch}."]
    # 2026+ 新版本号（如 26.4.1 → NeoForge 26.4.1.x）
    prefixes = [mc + "."]
    if len(parts) >= 2:
        prefixes.append(".".join(parts[:2]) + ".")
    return prefixes


def list_loader_versions(loader: Any, mc_version: str,
                         ctx: Optional["TaskContext"] = None) -> List[Dict[str, Any]]:
    """查询指定加载器在指定 Minecraft 版本下的可用版本列表（最新在前）。"""
    kind = canonical_loader(loader)
    mc = str(mc_version or "").strip()
    if not mc:
        raise DownloadError("请先选择或输入 Minecraft 游戏版本")
    quote_mc = urllib.parse.quote(mc, safe="")
    out: List[Dict[str, Any]] = []
    if kind in ("Fabric", "Quilt"):
        if kind == "Fabric":
            api = "https://meta.fabricmc.net/v2/versions/loader/" + quote_mc
            profile_tpl = "https://meta.fabricmc.net/v2/versions/loader/{mc}/{ver}/profile/json"
        else:
            api = "https://meta.quiltmc.org/v3/versions/loader/" + quote_mc
            profile_tpl = "https://meta.quiltmc.org/v3/versions/loader/{mc}/{ver}/profile/json"
        data = fetch_json([api], timeout=30, ctx=ctx)
        if not isinstance(data, list) or not data:
            raise DownloadError(f"{kind} 暂无适用于 Minecraft {mc} 的版本")
        for item in data[:180]:
            if not isinstance(item, dict):
                continue
            lm = item.get("loader") if isinstance(item.get("loader"), dict) else {}
            ver = str(lm.get("version") or "").strip()
            if not ver:
                continue
            if "stable" in lm:
                stable = bool(lm.get("stable"))
            else:
                stable = _loader_stable_flag(ver)
            out.append({
                "loader": kind,
                "version": ver,
                "badge": "稳定版" if stable else "开发版",
                "stable": stable,
                "mc_version": mc,
                "kind": "profile",
                "profile_url": profile_tpl.format(mc=quote_mc, ver=urllib.parse.quote(ver, safe="")),
            })
        if not out:
            raise DownloadError(f"{kind} 暂无适用于 Minecraft {mc} 的可用版本")
        return out

    if kind == "Forge":
        versions = _maven_metadata_versions([
            "https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml",
            "https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/maven-metadata.xml",
        ], ctx=ctx)
        prefix = mc + "-"
        matched = sorted({v for v in versions if v.startswith(prefix)}, key=_version_tuple, reverse=True)
        if not matched:
            raise DownloadError(f"未找到适用于 Minecraft {mc} 的 Forge 版本（可能尚未发布）")
        for v in matched[:150]:
            out.append({
                "loader": kind, "version": v, "badge": "官方安装器", "stable": True,
                "mc_version": mc, "kind": "installer",
                "filename": f"forge-{v}-installer.jar",
                "urls": [
                    f"https://maven.minecraftforge.net/net/minecraftforge/forge/{v}/forge-{v}-installer.jar",
                    f"https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/{v}/forge-{v}-installer.jar",
                ],
            })
        return out

    if kind == "NeoForge":
        prefixes = _neoforge_prefixes(mc)
        if not prefixes:
            raise DownloadError(f"NeoForge 仅支持 Minecraft 1.20.2 及以上版本（当前选择 {mc}）")
        versions = _maven_metadata_versions([
            "https://mirror.sjtu.edu.cn/bmclapi/net/neoforged/neoforge/maven-metadata.xml",
            "https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/maven-metadata.xml",
            "https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml",
        ], ctx=ctx)
        matched = sorted({v for v in versions if any(v.startswith(p) for p in prefixes)},
                         key=_version_tuple, reverse=True)
        if not matched:
            raise DownloadError(f"未找到适用于 Minecraft {mc} 的 NeoForge 版本（可能尚未发布）")
        for v in matched[:150]:
            beta = "beta" in v.lower()
            out.append({
                "loader": kind, "version": v, "badge": "测试版" if beta else "官方安装器", "stable": not beta,
                "mc_version": mc, "kind": "installer",
                "filename": f"neoforge-{v}-installer.jar",
                "urls": [
                    f"https://mirror.sjtu.edu.cn/bmclapi/net/neoforged/neoforge/{v}/neoforge-{v}-installer.jar",
                    f"https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/{v}/neoforge-{v}-installer.jar",
                    f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{v}/neoforge-{v}-installer.jar",
                ],
            })
        return out

    raise DownloadError(f"不支持的 MOD 加载器：{loader}")


def _base_mc_ready(game_dir: Any, mc_version: str) -> bool:
    gd = Path(str(game_dir)).expanduser()
    mc = str(mc_version)
    vj_path = gd / "versions" / mc / f"{mc}.json"
    jar_path = gd / "versions" / mc / f"{mc}.jar"
    if not vj_path.is_file() or not jar_path.is_file():
        return False
    try:
        vj = json.loads(vj_path.read_text(encoding="utf-8"))
        if not isinstance(vj, dict):
            return False
        ai = vj.get("assetIndex") or {}
        aid = str(ai.get("id") or vj.get("assets") or "legacy")
        if not (gd / "assets" / "indexes" / f"{aid}.json").is_file():
            return False
        for lib in iter_mc_libraries(vj):
            parts = str(lib["path"]).split("/")
            if not gd.joinpath("libraries", *parts).is_file():
                return False
        return True
    except Exception:
        return False


def _run_loader_jobs(ctx: "TaskContext", jobs: List[FileJob], workers: int = 8) -> List[Tuple[str, str]]:
    if not jobs:
        return []
    workers = max(1, min(int(workers), len(jobs), 16))
    total_bytes = sum(int(j.size or 0) for j in jobs)
    ctx.set_totals(total_bytes, len(jobs), f"准备下载 {len(jobs)} 个依赖库")
    ctx.log(f"共 {len(jobs)} 个依赖库文件，约 {fmt_bytes(total_bytes)}，开始并发下载（{workers} 线程）…", "STEP")
    if ctx.cancelled():
        raise TaskCancelled()
    failed: List[Tuple[str, str]] = []
    ex = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="loader-dl")
    futures: Dict[Any, FileJob] = {}
    it = iter(jobs)

    def submit_next() -> bool:
        while True:
            if ctx.cancelled():
                return False
            try:
                job = next(it)
            except StopIteration:
                return False
            futures[ex.submit(_mc_worker, job, ctx)] = job
            return True

    try:
        for _ in range(workers):
            if not submit_next():
                break
        while futures:
            done, _pending = wait(list(futures.keys()), timeout=0.25, return_when=FIRST_COMPLETED)
            for fut in done:
                job = futures.pop(fut)
                try:
                    fut.result()
                except TaskCancelled:
                    pass
                except Exception as e:
                    name = job.label or job.dest.name
                    failed.append((name, friendly_error(e)))
                    ctx.log(f"下载失败：{name} — {friendly_error(e)}", "ERROR")
                if not ctx.cancelled():
                    submit_next()
            if ctx.cancelled():
                break
    finally:
        if ctx.cancelled():
            for fut in futures:
                fut.cancel()
        ex.shutdown(wait=True)
    if ctx.cancelled():
        raise TaskCancelled()
    return failed


def run_loader_task(ctx: "TaskContext", loader: Any, mc_version: str, loader_version: str,
                    game_dir: Any, source: str = "auto", auto_base: bool = True,
                    item: Optional[Dict[str, Any]] = None) -> TaskResult:
    """下载并安装 MOD 加载器：Fabric/Quilt 直接写入 .minecraft，Forge/NeoForge 下载官方安装器。"""
    t0 = time.time()
    kind = canonical_loader(loader)
    mc = str(mc_version or "").strip()
    ver = str(loader_version or "").strip()
    if not mc:
        raise DownloadError("Minecraft 游戏版本不能为空")
    if not ver:
        raise DownloadError("加载器版本不能为空")
    game_dir = Path(str(game_dir or "")).expanduser()
    if not str(game_dir).strip() or str(game_dir) == ".":
        raise DownloadError("游戏目录不能为空")
    ctx.log(f"开始任务：MOD 加载器 {kind} {ver} · Minecraft {mc} · 目标目录：{game_dir}", "STEP")

    if not _base_mc_ready(game_dir, mc):
        if not auto_base:
            raise DownloadError(f"游戏目录中尚未安装完整的 Minecraft {mc} 基础版本")
        ctx.log(f"未检测到完整的 Minecraft {mc} 基础版本，将先自动下载基础版本（客户端 + 依赖库 + 资源文件）…", "STEP")
        manifest = fetch_mc_manifest(source, ctx=ctx)
        entry = None
        for v in manifest.get("versions") or []:
            if isinstance(v, dict) and str(v.get("id")) == mc:
                entry = v
                break
        if not entry:
            raise DownloadError(f"找不到 Minecraft {mc} 的版本信息，请检查版本号是否正确")
        base_res = run_mc_task(ctx, mc, entry, source, game_dir, True, True, True, False)
        if base_res.warning:
            raise DownloadError("Minecraft 基础版本下载存在失败项，已停止安装加载器；请查看日志后重试")
        ctx.log(f"Minecraft {mc} 基础版本已就绪。", "OK")
    else:
        ctx.log(f"已检测到完整的 Minecraft {mc} 基础版本。", "INFO")

    if kind in ("Fabric", "Quilt"):
        info = item if isinstance(item, dict) else {}
        profile_url = str(info.get("profile_url") or "").strip()
        if not profile_url:
            if kind == "Fabric":
                base = "https://meta.fabricmc.net/v2/versions/loader"
            else:
                base = "https://meta.quiltmc.org/v3/versions/loader"
            profile_url = base + "/" + urllib.parse.quote(mc, safe="") + "/" + urllib.parse.quote(ver, safe="") + "/profile/json"
        ctx.set_status(f"获取 {kind} {ver} 版本配置…")
        profile = fetch_json([profile_url], timeout=30, ctx=ctx)
        if not isinstance(profile, dict) or not isinstance(profile.get("libraries"), list):
            raise DownloadError(f"{kind} 返回的版本配置格式异常")
        vid = str(profile.get("id") or f"{kind.lower()}-loader-{ver}-{mc}").strip()
        profile["id"] = vid
        if not profile.get("inheritsFrom"):
            profile["inheritsFrom"] = mc
        vdir = game_dir / "versions" / vid
        vdir.mkdir(parents=True, exist_ok=True)
        (vdir / f"{vid}.json").write_text(json.dumps(profile, ensure_ascii=False, indent=2), encoding="utf-8")
        ctx.log(f"{kind} 版本配置已写入：{vid}.json", "OK")
        jobs: List[FileJob] = []
        for lib in iter_mc_libraries(profile):
            rel = str(lib["path"])
            parts = rel.split("/")
            jobs.append(FileJob(
                urls=[lib["url"]],
                dest=game_dir.joinpath("libraries", *parts),
                size=lib.get("size"),
                sha1=lib.get("sha1"),
                label=f"依赖库 {parts[-1]}",
            ))
        failed = _run_loader_jobs(ctx, jobs, workers=8)
        if failed:
            raise DownloadError(f"{kind} 依赖库有 {len(failed)} 个文件下载失败（例如 {failed[0][0]}），请重试")
        if ctx.total > 0:
            ctx.done = ctx.total
            ctx.force_progress()
        elapsed = fmt_duration(time.time() - t0)
        summary = (f"{kind} {ver} 已安装到 Minecraft {mc}：版本「{vid}」，依赖库 {len(jobs)} 个，用时 {elapsed}。"
                   f"可在启动页选择该版本直接启动。")
        ctx.log(summary, "OK")
        return TaskResult(summary)

    # Forge / NeoForge：下载官方安装器 jar
    info = item if isinstance(item, dict) else {}
    ver_full = str(info.get("version") or ver).strip()
    urls = info.get("urls") if isinstance(info.get("urls"), list) else None
    if not urls:
        if kind == "Forge":
            urls = [
                f"https://maven.minecraftforge.net/net/minecraftforge/forge/{ver_full}/forge-{ver_full}-installer.jar",
                f"https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/{ver_full}/forge-{ver_full}-installer.jar",
            ]
        else:
            urls = [
                f"https://mirror.sjtu.edu.cn/bmclapi/net/neoforged/neoforge/{ver_full}/neoforge-{ver_full}-installer.jar",
                f"https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/{ver_full}/neoforge-{ver_full}-installer.jar",
                f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{ver_full}/neoforge-{ver_full}-installer.jar",
            ]
    if kind == "Forge":
        fname = str(info.get("filename") or f"forge-{ver_full}-installer.jar")
    else:
        fname = str(info.get("filename") or f"neoforge-{ver_full}-installer.jar")
    dest = game_dir / "PythonMC加载器" / kind / fname
    ctx.set_totals(0, 1, f"准备下载 {kind} {ver_full} 官方安装器")
    ctx.log(f"下载 {kind} {ver_full} 官方安装器：{fname}", "STEP")
    download_file(urls, dest, ctx=ctx, label=f"{kind} {ver_full} 安装器", verbose=True)
    if ctx.total > 0:
        ctx.done = ctx.total
        ctx.force_progress()
    elapsed = fmt_duration(time.time() - t0)
    summary = (f"{kind} {ver_full} 官方安装器已下载：{dest}（用时 {elapsed}）。"
               f"请用 Java 运行该安装器，选择「Install client」，游戏目录选择 {game_dir}")
    ctx.log(summary, "OK")
    return TaskResult(summary)


# ===========================================================================
# 四、图形界面（tkinter）
# ===========================================================================
import tkinter as tk
from tkinter import filedialog, font as tkfont, messagebox, ttk

UI_THEME_LABELS: Dict[str, str] = {"dark": "深色 UI", "light": "白色 UI（浅色模式）"}
_THEMES: Dict[str, Dict[str, str]] = {
    "dark": {
        "bg": "#13151d", "panel": "#1b1e2a", "panel2": "#242838", "panel3": "#30354c",
        "border": "#2c3146", "text": "#e9ecf5", "muted": "#939bb4", "dim": "#6d748b",
        "accent": "#4f8cff", "accent_hover": "#6da2ff", "accent_disabled": "#2f3c5a",
        "green": "#4fc26b", "yellow": "#e2b14b", "red": "#f56c6c", "selected": "#2d4b8f",
        "input_bg": "#202434", "log_bg": "#0d0f16",
        "heading_bg": "#2a2f44", "scroll_hover": "#3d4560", "tab_fg_selected": "#ffffff",
        "tree_sel_fg": "#ffffff",
        "log_info": "#c9d0e3", "log_ok": "#62d67d", "log_warn": "#e6b450",
        "log_error": "#ff7070", "log_step": "#7da9ff", "log_dim": "#7a829b",
    },
    "light": {
        "bg": "#eef2f7", "panel": "#ffffff", "panel2": "#e9eef6", "panel3": "#d7e0ee",
        "border": "#c9d3e1", "text": "#1f2937", "muted": "#556274", "dim": "#758296",
        "accent": "#2563eb", "accent_hover": "#1d4ed8", "accent_disabled": "#a8c0ef",
        "green": "#15803d", "yellow": "#b45309", "red": "#dc2626", "selected": "#bfdbfe",
        "input_bg": "#ffffff", "log_bg": "#f7f9fc",
        "heading_bg": "#eef2f7", "scroll_hover": "#b8c4d6", "tab_fg_selected": "#1d4ed8",
        "tree_sel_fg": "#1e3a8a",
        "log_info": "#334155", "log_ok": "#15803d", "log_warn": "#b45309",
        "log_error": "#b91c1c", "log_step": "#1d4ed8", "log_dim": "#64748b",
    },
}
CURRENT_THEME = "dark"
C: Dict[str, str] = dict(_THEMES["dark"])


def theme_key_from_text(value: Any) -> str:
    s = str(value or "").strip().lower()
    if s in ("light", "white", "白色", "浅色") or "白色" in s or "浅色" in s or "white" in s:
        return "light"
    return "dark"


def apply_theme(name: Any) -> str:
    """切换界面配色（需要在创建任何 tk 控件之前调用；主题切换后程序会自动重启）。"""
    global CURRENT_THEME
    key = theme_key_from_text(name)
    C.clear()
    C.update(_THEMES[key])
    CURRENT_THEME = key
    return key


FONT_FAMILY = "Microsoft YaHei UI"


def pick_font_family(root: tk.Misc) -> str:
    try:
        fams = set(tkfont.families(root))
        for cand in ("Microsoft YaHei UI", "Microsoft YaHei", "微软雅黑", "Segoe UI", "Arial"):
            if cand in fams:
                return cand
    except Exception:
        pass
    return "TkDefaultFont"


def make_block_icon(root: tk.Misc, scale: int = 1) -> tk.PhotoImage:
    """用像素点绘制一个 16x16 的草方块图标（可选整数倍放大）。"""
    img = tk.PhotoImage(master=root, width=16, height=16)
    grass = ["#6cc04a", "#63b843", "#77cb53", "#57a83a", "#6cc04a", "#5eb33f"]
    dirt = ["#8b5a2b", "#7c4f25", "#976432", "#70471f", "#845427", "#7a4d22"]
    rows = []
    for y in range(16):
        row = []
        for x in range(16):
            if y < 2:
                c = grass[(x + y * 2) % len(grass)]
            elif y < 6:
                edge = 6 + ((x * 5 + 1) % 3)
                c = grass[(x * 2 + y) % len(grass)] if y < edge else dirt[(x * 5 + y * 3) % len(dirt)]
            else:
                c = dirt[(x * 5 + y * 3) % len(dirt)]
            row.append(c)
        rows.append("{" + " ".join(row) + "}")
    img.put(" ".join(rows))
    if scale > 1:
        return img.zoom(scale)
    return img


def make_mod_icon_photo(root: tk.Misc, data: bytes, size: int = 20) -> Optional[tk.PhotoImage]:
    """把 Modrinth 图标（PNG/WebP 等）解码成指定大小的 Tk PhotoImage；失败返回 None。"""
    if not data:
        return None
    if HAS_PIL and _PILImage is not None:
        try:
            from PIL import ImageOps  # type: ignore
            with _PILImage.open(io.BytesIO(data)) as im:
                try:
                    im.seek(0)
                except Exception:
                    pass
                im = im.convert("RGBA")
                try:
                    im = ImageOps.fit(im, (size, size), method=_PILImage.LANCZOS)
                except Exception:
                    im.thumbnail((size, size))
                buf = io.BytesIO()
                im.save(buf, format="PNG")
            return tk.PhotoImage(master=root, data=base64.b64encode(buf.getvalue()).decode("ascii"))
        except Exception:
            pass
    try:
        img = tk.PhotoImage(master=root, data=base64.b64encode(data).decode("ascii"))
        small = min(img.width(), img.height())
        factor = max(1, small // max(1, size))
        if factor > 1:
            img = img.subsample(factor)
        return img
    except Exception:
        return None


def setup_style(root: tk.Tk) -> ttk.Style:
    style = ttk.Style(root)
    try:
        style.theme_use("clam")
    except Exception:
        pass
    style.configure(".", background=C["panel"], foreground=C["text"], fieldbackground=C["input_bg"],
                    bordercolor=C["border"], lightcolor=C["panel"], darkcolor=C["panel"],
                    font=(FONT_FAMILY, 10))
    style.configure("TNotebook", background=C["bg"], borderwidth=0, tabmargins=(6, 6, 0, 0))
    style.configure("TNotebook.Tab", background=C["panel"], foreground=C["muted"], padding=(20, 9),
                    borderwidth=0, focuscolor=C["panel"], font=(FONT_FAMILY, 10, "bold"))
    style.map("TNotebook.Tab",
              background=[("selected", C["panel2"]), ("active", C["panel3"])],
              foreground=[("selected", C["tab_fg_selected"]), ("active", C["text"])],
              expand=[("selected", (0, 0, 0, 0))])
    style.configure("Dark.TCombobox", fieldbackground=C["input_bg"], background=C["panel3"],
                    foreground=C["text"], arrowcolor=C["text"], bordercolor=C["border"],
                    lightcolor=C["input_bg"], darkcolor=C["input_bg"], padding=(8, 5), arrowsize=14)
    style.map("Dark.TCombobox",
              fieldbackground=[("readonly", C["input_bg"]), ("disabled", C["panel"])],
              foreground=[("readonly", C["text"]), ("disabled", C["dim"])],
              selectbackground=[("readonly", C["input_bg"])],
              selectforeground=[("readonly", C["text"])],
              bordercolor=[("focus", C["accent"])],
              arrowcolor=[("disabled", C["dim"])])
    style.configure("Dark.Treeview", background=C["panel"], fieldbackground=C["panel"],
                    foreground=C["text"], rowheight=27, borderwidth=0, font=(FONT_FAMILY, 9))
    style.map("Dark.Treeview", background=[("selected", C["selected"])], foreground=[("selected", C["tree_sel_fg"])])
    style.configure("Dark.Treeview.Heading", background=C["heading_bg"], foreground=C["muted"],
                    borderwidth=0, relief="flat", font=(FONT_FAMILY, 9, "bold"), padding=(8, 7))
    style.map("Dark.Treeview.Heading", background=[("active", C["panel3"])], foreground=[("active", C["text"])])
    try:
        style.layout("Dark.Treeview", [("Dark.Treeview.treearea", {"sticky": "nswe"})])
    except Exception:
        pass
    style.configure("Card.TCheckbutton", background=C["panel"], foreground=C["text"],
                    focuscolor=C["panel"], font=(FONT_FAMILY, 9), padding=(0, 2))
    style.map("Card.TCheckbutton",
              background=[("active", C["panel"])],
              foreground=[("disabled", C["dim"])],
              indicatorcolor=[("selected", C["accent"]), ("!selected", C["panel3"])])
    style.configure("Dark.Vertical.TScrollbar", background=C["panel3"], troughcolor=C["panel2"],
                    bordercolor=C["panel2"], arrowcolor=C["muted"], darkcolor=C["panel3"],
                    lightcolor=C["panel3"], gripcount=0, arrowsize=12)
    style.map("Dark.Vertical.TScrollbar", background=[("active", C["scroll_hover"])])
    style.configure("Dark.Horizontal.TProgressbar", troughcolor=C["panel2"], background=C["accent"],
                    bordercolor=C["panel2"], lightcolor=C["accent"], darkcolor=C["accent"], thickness=10)
    style.configure("Launch.Horizontal.TProgressbar", troughcolor=C["panel2"], background=C["accent"],
                    bordercolor=C["panel2"], lightcolor=C["accent"], darkcolor=C["accent"], thickness=16)
    root.option_add("*TCombobox*Listbox.background", C["input_bg"])
    root.option_add("*TCombobox*Listbox.foreground", C["text"])
    root.option_add("*TCombobox*Listbox.selectBackground", C["selected"])
    root.option_add("*TCombobox*Listbox.selectForeground", C["tree_sel_fg"])
    root.option_add("*TCombobox*Listbox.font", (FONT_FAMILY, 10))
    return style


def ui_label(parent: tk.Misc, text: str = "", size: int = 10, bold: bool = False,
             fg: Optional[str] = None, bg: Optional[str] = None, **kw) -> tk.Label:
    return tk.Label(parent, text=text, font=(FONT_FAMILY, size, "bold" if bold else "normal"),
                    fg=fg or C["text"], bg=bg or C["panel"], **kw)


def ui_entry(parent: tk.Misc, textvariable: tk.Variable, width: int = 24, **kw) -> tk.Entry:
    return tk.Entry(parent, textvariable=textvariable, width=width, bg=C["input_bg"], fg=C["text"],
                    insertbackground=C["text"], relief="flat", highlightthickness=1,
                    highlightbackground=C["border"], highlightcolor=C["accent"],
                    font=(FONT_FAMILY, 10), **kw)


def ui_combo(parent: tk.Misc, textvariable: tk.Variable, values: List[str], width: int = 20,
             state: str = "readonly") -> ttk.Combobox:
    return ttk.Combobox(parent, textvariable=textvariable, values=values, width=width, state=state,
                        style="Dark.TCombobox")


class LaunchProgressDialog:
    """启动 Minecraft 游戏时的进度窗口（Win7 / 老电脑同样可用）。"""

    def __init__(self, root: tk.Tk, version_id: str):
        self.root = root
        self.closed = False
        self._shown = 0.0
        self._target = 0.0
        self._tick_job = None
        self._finish_cb: Optional[Callable[[], Any]] = None
        self.win = tk.Toplevel(root)
        self.win.title(f"正在启动 Minecraft {version_id}")
        self.win.configure(bg=C["border"])
        try:
            self.win.transient(root)
            self.win.attributes("-topmost", True)
            self.win.resizable(False, False)
        except Exception:
            pass
        w, h = 520, 236
        try:
            root.update_idletasks()
            rx = root.winfo_rootx()
            ry = root.winfo_rooty()
            rw = root.winfo_width()
            rh = root.winfo_height()
            x = max(10, rx + max(0, (rw - w) // 2))
            y = max(10, ry + max(0, (rh - h) // 2))
            self.win.geometry(f"{w}x{h}+{x}+{y}")
        except Exception:
            self.win.geometry(f"{w}x{h}")
        self.win.protocol("WM_DELETE_WINDOW", self._on_close_request)

        outer = tk.Frame(self.win, bg=C["panel"])
        outer.pack(fill="both", expand=True, padx=1, pady=1)
        tk.Frame(outer, bg=C["accent"], height=4).pack(fill="x")
        body = tk.Frame(outer, bg=C["panel"])
        body.pack(fill="both", expand=True, padx=26, pady=18)
        top = tk.Frame(body, bg=C["panel"])
        top.pack(fill="x")
        try:
            self.logo = make_block_icon(self.win, 3)
            tk.Label(top, image=self.logo, bg=C["panel"]).pack(side="left", padx=(0, 12))
        except Exception:
            self.logo = None
        title_box = tk.Frame(top, bg=C["panel"])
        title_box.pack(side="left", fill="x", expand=True)
        tk.Label(title_box, text="正在启动 Minecraft 游戏", font=(FONT_FAMILY, 14, "bold"),
                 fg=C["text"], bg=C["panel"]).pack(anchor="w")
        tk.Label(title_box, text=f"版本：{version_id}  ·  离线模式  ·  正在准备文件与 Java",
                 font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(anchor="w", pady=(2, 0))

        self.status_var = tk.StringVar(value="正在准备启动…")
        tk.Label(body, textvariable=self.status_var, font=(FONT_FAMILY, 10),
                 fg=C["text"], bg=C["panel"]).pack(anchor="w", pady=(14, 2))
        bar_row = tk.Frame(body, bg=C["panel"])
        bar_row.pack(fill="x", pady=(6, 4))
        self.bar = ttk.Progressbar(bar_row, style="Launch.Horizontal.TProgressbar",
                                   mode="determinate", maximum=100, value=0)
        self.bar.pack(side="left", fill="x", expand=True)
        self.pct_var = tk.StringVar(value="0%")
        tk.Label(bar_row, textvariable=self.pct_var, width=5, anchor="e",
                 font=(FONT_FAMILY, 10, "bold"), fg=C["accent"], bg=C["panel"]).pack(side="left", padx=(8, 0))
        tk.Label(body, text="正在检查依赖库 / 解压 natives / 匹配 Java，首次启动可能需要几秒钟…",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(anchor="w", pady=(6, 0))
        try:
            self.win.update_idletasks()
            self.win.deiconify()
            self.win.lift()
        except Exception:
            pass

    def _on_close_request(self) -> None:
        # 启动过程中关闭窗口容易让人误以为任务被取消，这里只把进度窗口提到前面
        try:
            self.win.lift()
            self.win.focus_force()
        except Exception:
            pass

    def set_progress(self, pct: float, text: Optional[str] = None) -> None:
        if self.closed:
            return
        try:
            self._target = max(self._target, max(0.0, min(100.0, float(pct))))
            if text:
                self.status_var.set(text)
        except Exception:
            pass
        self._schedule()

    def _schedule(self) -> None:
        if self.closed or self._tick_job is not None:
            return
        try:
            self._tick_job = self.root.after(30, self._tick)
        except Exception:
            self._tick_job = None

    def _tick(self) -> None:
        self._tick_job = None
        if self.closed:
            return
        try:
            if self._shown < self._target:
                step = max(1.5, (self._target - self._shown) * 0.18)
                self._shown = min(self._target, self._shown + step)
                if self._target - self._shown < 0.4:
                    self._shown = self._target
                self.bar.configure(value=self._shown)
                self.pct_var.set(f"{int(round(self._shown))}%")
                self._schedule()
                return
            if self._target >= 100.0 and self._finish_cb is not None:
                cb = self._finish_cb
                self._finish_cb = None
                self.close()
                try:
                    cb()
                except Exception:
                    pass
        except Exception:
            pass

    def finish(self, text: Optional[str] = None, callback: Optional[Callable[[], Any]] = None) -> None:
        if self.closed:
            if callback:
                try:
                    callback()
                except Exception:
                    pass
            return
        if text:
            try:
                self.status_var.set(text)
            except Exception:
                pass
        self._target = 100.0
        self._finish_cb = callback
        self._schedule()

    def close(self) -> None:
        if self.closed:
            return
        self.closed = True
        try:
            if self._tick_job is not None:
                self.root.after_cancel(self._tick_job)
        except Exception:
            pass
        self._tick_job = None
        try:
            self.win.destroy()
        except Exception:
            pass


class PythonMCApp:
    def __init__(self, root: tk.Tk):
        global FONT_FAMILY
        self.root = root
        FONT_FAMILY = pick_font_family(root)
        self.cfg = self._load_config()
        # v1.5.8.0 白色 UI 模式：必须在创建任何 tk 控件之前应用配色
        self.ui_theme_key = theme_key_from_text(self.cfg.get("ui_theme") or "dark")
        apply_theme(self.ui_theme_key)
        self._restarting = False
        self.no_popup = bool(os.environ.get("PYMC_NO_POPUP"))
        self.queue: "queue.Queue[tuple]" = queue.Queue()
        self.busy = False
        self.cancel_event = threading.Event()
        self._action_btns: List[tk.Button] = []
        self._speed = 0.0
        self._speed_time = time.time()
        self._speed_bytes = 0
        self._mc_search_job = None

        # ---- 状态 ----
        self.mc_manifest: Optional[Dict[str, Any]] = None
        self.mc_manifest_map: Dict[str, Dict[str, Any]] = {}
        self.mc_detail_cache: Dict[str, Dict[str, Any]] = {}
        self.mc_current_vid: Optional[str] = None
        self.java_feature_map: Dict[str, int] = {}
        self.java_meta_cache: Dict[Tuple[int, str], Dict[str, Any]] = {}
        self.java_meta_current: Optional[Dict[str, Any]] = None
        self._java_meta_key: Optional[Tuple[int, str]] = None
        self.mod_hits: Dict[str, Dict[str, Any]] = {}
        self.mod_current_pid: Optional[str] = None
        self.mod_current_project: Optional[Dict[str, Any]] = None
        self.mod_versions_list: List[Dict[str, Any]] = []
        self.mod_selected_version: Optional[Dict[str, Any]] = None
        self.mod_search_token = 0
        self.mod_versions_token = 0
        self.mod_row_icons: Dict[str, Any] = {}
        self.mod_icon_cache: Dict[str, bytes] = {}
        self.mod_default_icon = None
        self.active_tasks: Dict[int, Dict[str, Any]] = {}
        self._task_seq = 0
        self._cancelling = False
        self._launching = False
        self.launch_dialog: Optional[LaunchProgressDialog] = None

        # ---- 启动页 / MOD 加载器 状态 ----
        self.home_versions: List[str] = []
        self.home_selected_vid: Optional[str] = None
        self.home_java_map: Dict[str, str] = {}
        self.home_java_items: List[Dict[str, Any]] = []
        self._home_java_busy = False
        self.loader_items: List[Dict[str, Any]] = []
        self.loader_selected: Optional[Dict[str, Any]] = None
        self.loader_token = 0
        self.mc_dirs: List[str] = []
        _raw_dirs = self.cfg.get("mc_dirs")
        if isinstance(_raw_dirs, list):
            for _d in _raw_dirs:
                _p = normalize_mc_dir_path(_d)
                if _p:
                    _s = str(_p)
                    _k = _s.lower() if os.name == "nt" else _s
                    if all((x.lower() if os.name == "nt" else x) != _k for x in self.mc_dirs):
                        self.mc_dirs.append(_s)

        # ---- 变量 ----
        cfg = self.cfg
        mc_source = cfg.get("mc_source") if cfg.get("mc_source") in MC_SOURCE_LABELS else MC_SOURCE_LABELS[0]
        java_arch = cfg.get("java_arch") if cfg.get("java_arch") in JAVA_ARCH_LABELS else JAVA_ARCH_LABELS[0]
        java_source = cfg.get("java_source") if cfg.get("java_source") in JAVA_SOURCE_LABELS else JAVA_SOURCE_LABELS[0]
        mod_loader = cfg.get("mod_loader") if cfg.get("mod_loader") in MOD_LOADERS else MOD_LOADERS[0]
        mod_sort = cfg.get("mod_sort") if cfg.get("mod_sort") in MOD_SORTS else "相关度"

        self.mc_source_var = tk.StringVar(value=mc_source)
        self.mc_dir_var = tk.StringVar(value=str(cfg.get("mc_dir") or DEFAULT_MC_DIR))
        self.mc_search_var = tk.StringVar()
        self.mc_type_var = tk.StringVar(value=MC_TYPE_FILTERS[0])
        self.mc_chk_client = tk.BooleanVar(value=True)
        self.mc_chk_libs = tk.BooleanVar(value=True)
        self.mc_chk_assets = tk.BooleanVar(value=True)
        self.mc_chk_server = tk.BooleanVar(value=False)
        self.launch_player_var = tk.StringVar(value=str(cfg.get("launch_player") or "Player"))
        self.launch_mem_var = tk.StringVar(value=str(cfg.get("launch_mem_mb") or "2048"))
        self.launch_java_var = tk.StringVar(value=str(cfg.get("launch_java") or ""))

        self.java_feature_var = tk.StringVar(value="")
        self.java_arch_var = tk.StringVar(value=java_arch)
        self.java_source_var = tk.StringVar(value=java_source)
        self.java_dir_var = tk.StringVar(value=str(cfg.get("java_dir") or DEFAULT_JAVA_DIR))
        self.java_extract_var = tk.BooleanVar(value=bool(cfg.get("java_extract", True)))

        self.mod_query_var = tk.StringVar(value=str(cfg.get("mod_query") or ""))
        self.mod_gv_var = tk.StringVar(value=str(cfg.get("mod_gv") or ""))
        self.mod_loader_var = tk.StringVar(value=mod_loader)
        self.mod_sort_var = tk.StringVar(value=mod_sort)
        _mod_dir_cfg = str(cfg.get("mod_dir") or DEFAULT_MOD_DIR)
        try:
            _mp = Path(_mod_dir_cfg)
            if _mp.name.lower() == "mods" and _mp.parent.name.lower() == "下载":
                _mod_dir_cfg = str(_mp.parent / "ModLibrary")
        except Exception:
            pass
        self.mod_dir_var = tk.StringVar(value=_mod_dir_cfg)
        self.mod_auto_deps_var = tk.BooleanVar(value=bool(cfg.get("mod_auto_deps", True)))

        # v1.5.15.0 整合包下载
        self.modpack_dir_var = tk.StringVar(value=str(cfg.get("modpack_dir") or (Path(DEFAULT_BASE_DIR) / "整合包")))
        self.modpack_query_var = tk.StringVar(value=str(cfg.get("modpack_query") or ""))
        self.modpack_gv_var = tk.StringVar(value=str(cfg.get("modpack_gv") or ""))
        _mp_loader_cfg = str(cfg.get("modpack_loader") or "全部")
        if _mp_loader_cfg not in MOD_LOADERS:
            _mp_loader_cfg = "全部"
        self.modpack_loader_var = tk.StringVar(value=_mp_loader_cfg)
        _mp_sort_cfg = str(cfg.get("modpack_sort") or "下载量")
        if _mp_sort_cfg not in MOD_SORTS:
            _mp_sort_cfg = "下载量"
        self.modpack_sort_var = tk.StringVar(value=_mp_sort_cfg)
        self.modpack_hits: Dict[str, Dict[str, Any]] = {}
        self.modpack_current_pid: Optional[str] = None
        self.modpack_current_project: Optional[Dict[str, Any]] = None
        self.modpack_versions_list: List[Dict[str, Any]] = []
        self.modpack_selected_version: Optional[Dict[str, Any]] = None
        self.modpack_search_token = 0
        self.modpack_versions_token = 0

        # v1.5.0.0 新增设置 / 账号 / 皮肤 / 音乐
        try:
            workers_cfg = int(cfg.get("download_workers") or DEFAULT_FILE_WORKERS)
        except Exception:
            workers_cfg = DEFAULT_FILE_WORKERS
        self.download_workers_var = tk.StringVar(value=str(max(1, min(16, workers_cfg))))
        self.launch_auto_fill_var = tk.BooleanVar(value=bool(cfg.get("launch_auto_fill", True)))
        try:
            wait_cfg = int(cfg.get("launch_wait_timeout") or 180)
        except Exception:
            wait_cfg = 180
        self.launch_wait_timeout_var = tk.StringVar(value=str(max(30, min(600, wait_cfg))))
        self.launch_diag_var = tk.BooleanVar(value=bool(cfg.get("launch_diag", True)))
        self.mod_auto_conflict_var = tk.BooleanVar(value=bool(cfg.get("mod_auto_conflict", True)))
        self.mod_auto_translate_var = tk.BooleanVar(value=bool(cfg.get("mod_auto_translate", True)))
        self.mod_auto_deps_var = tk.BooleanVar(value=bool(cfg.get("mod_auto_deps", True)))
        self.ms_client_id_var = tk.StringVar(value=str(cfg.get("ms_client_id") or ""))
        self.music_enabled_var = tk.BooleanVar(value=bool(cfg.get("music_enabled", True)))
        self.music_launcher_chance_var = tk.StringVar(value=str(cfg.get("music_launcher_chance", 20)))
        self.music_game_chance_var = tk.StringVar(value=str(cfg.get("music_game_chance", 10)))
        self.music_volume_var = tk.StringVar(value=str(cfg.get("music_volume", 65)))
        self.window_topmost_var = tk.BooleanVar(value=bool(cfg.get("window_topmost", False)))
        self.skin_use_local_var = tk.BooleanVar(value=bool(cfg.get("skin_use_local", True)))
        self.skin_selected_var = tk.StringVar(value=str(cfg.get("skin_selected") or "builtin:zi_min"))
        # v1.5.5.0 局域网共享（v1.5.8.0 增加服务端地址选择、自动开启、诊断与复制服务器链接）
        try:
            lan_port_cfg = int(cfg.get("lan_port") or 1000)
        except Exception:
            lan_port_cfg = 1000
        self.lan_port_var = tk.StringVar(value=str(max(1, min(65535, lan_port_cfg))))
        self.lan_include_assets_var = tk.BooleanVar(value=bool(cfg.get("lan_include_assets", True)))
        self.lan_include_mods_var = tk.BooleanVar(value=bool(cfg.get("lan_include_mods", True)))
        self.lan_auto_start_var = tk.BooleanVar(value=bool(cfg.get("lan_auto_start", True)))
        self.lan_ip_var = tk.StringVar(value="")
        self.lan_ip_map: Dict[str, str] = {}
        self._lan_ip_cfg = str(cfg.get("lan_ip") or "")
        self.lan_server: Any = None
        self._lan_snapshot_cache: Optional[Dict[str, Any]] = None
        self._lan_snapshot_version = 0
        self._lan_diag_result: Optional[Dict[str, Any]] = None

        # v1.5.8.0 白色 UI / Minecraft 联机服务端
        self.ui_theme_var = tk.StringVar(value=UI_THEME_LABELS.get(self.ui_theme_key, UI_THEME_LABELS["dark"]))
        _srv_kind_keys = [x["key"] for x in (srvmgr.SERVER_KINDS if srvmgr is not None else [])] or ["vanilla"]
        _srv_kind_cfg = str(cfg.get("server_kind") or "vanilla")
        if _srv_kind_cfg not in _srv_kind_keys:
            _srv_kind_cfg = _srv_kind_keys[0]
        _srv_kind_label = (srvmgr.SERVER_KIND_BY_KEY.get(_srv_kind_cfg, {}).get("label")
                           if srvmgr is not None else "原版 Vanilla")
        self.server_kind_var = tk.StringVar(value=_srv_kind_label or "原版 Vanilla")
        self.server_version_var = tk.StringVar(value=str(cfg.get("server_mc_version") or ""))
        self._server_version_user_set = bool(str(cfg.get("server_mc_version") or "").strip())
        self.server_dir_var = tk.StringVar(value=str(cfg.get("server_dir") or (Path(DEFAULT_BASE_DIR) / "Server")))
        self.server_port_var = tk.StringVar(value=str(cfg.get("server_port") or 25565))
        self.server_players_var = tk.StringVar(value=str(cfg.get("server_max_players") or 8))
        self.server_mem_var = tk.StringVar(value=str(cfg.get("server_mem_mb") or 2048))
        self.server_online_var = tk.BooleanVar(value=bool(cfg.get("server_online_mode", False)))
        self.server_motd_var = tk.StringVar(value=str(cfg.get("server_motd") or "PythonMC LAN Server"))
        self.server_java_var = tk.StringVar(value="自动匹配（按服务端版本选择 Java）")
        self.server_ip_var = tk.StringVar(value="")
        self._server_java_cfg = str(cfg.get("server_java") or "")
        self._server_ip_cfg = str(cfg.get("server_ip") or "")
        self.server_java_map: Dict[str, str] = {}
        self.server_ip_map: Dict[str, str] = {}
        self.mc_server: Any = None
        self._server_installing = False
        self._server_state = "stopped"
        self._server_java_major: Optional[int] = None
        self._server_install_for_start = False
        self._server_versions_filled = False
        # v1.7.4.0 服务器插件管理
        self.plugin_query_var = tk.StringVar(value="")
        self.plugin_gv_var = tk.StringVar(value="全部")
        self.plugin_sort_var = tk.StringVar(value="下载量")
        self.plugin_version_var = tk.StringVar(value="")
        self.plugin_hits: Dict[str, Dict[str, Any]] = {}
        self.plugin_versions_list: List[Dict[str, Any]] = []
        self.plugin_selected_version: Optional[Dict[str, Any]] = None
        self.plugin_current_project: Optional[Dict[str, Any]] = None
        self.plugin_search_token = 0
        self.plugin_versions_token = 0
        self._plugin_rows: Dict[str, Dict[str, Any]] = {}
        self._plugin_builtin_rows: Dict[str, Dict[str, Any]] = {}
        self._plugin_builtin_items: List[Dict[str, Any]] = []
        self._plugin_online_ready = False
        self._plugin_github_auto_checked = False
        self._plugin_github_busy = False
        # v1.8.6.0 混合服服务端 MOD 管理
        self.smod_query_var = tk.StringVar(value="")
        self.smod_loader_var = tk.StringVar(value="自动（Forge/NeoForge/Fabric）")
        self.smod_gv_var = tk.StringVar(value="全部")
        self.smod_sort_var = tk.StringVar(value="下载量")
        self.smod_version_var = tk.StringVar(value="")
        self.smod_hits: Dict[str, Dict[str, Any]] = {}
        self.smod_versions_list: List[Dict[str, Any]] = []
        self.smod_selected_version: Optional[Dict[str, Any]] = None
        self.smod_current_project: Optional[Dict[str, Any]] = None
        self.smod_search_token = 0
        self.smod_versions_token = 0
        self._smod_install_rows: Dict[str, Dict[str, Any]] = {}
        self.account_profile: Optional[Dict[str, Any]] = cfg.get("ms_profile") if isinstance(cfg.get("ms_profile"), dict) else None
        self._ms_login_cancel = threading.Event()
        self._ms_login_busy = False
        self._modlib_entries: List[Dict[str, Any]] = []
        self._modlib_ready = False
        self._translation_cache_local: Dict[str, Tuple[str, str]] = {}
        self._skin_custom_paths: Dict[str, str] = {}
        self.skin_store_dir = config_path().parent / "custom_skins"
        try:
            self._skin_default_id = "builtin:zi_min"
            if self.skin_selected_var.get().startswith("custom:"):
                cand = self.skin_store_dir / (self.skin_selected_var.get().split(":", 1)[1] + ".png")
                if cand.is_file():
                    self._skin_custom_paths[self.skin_selected_var.get()] = str(cand)
            elif self.skin_selected_var.get().startswith("official:"):
                cand = self.skin_store_dir / ("official_" + self.skin_selected_var.get().split(":", 1)[1] + ".png")
                if cand.is_file():
                    self._skin_custom_paths[self.skin_selected_var.get()] = str(cand)
        except Exception:
            pass

        self.home_dir_var = tk.StringVar(value=str(cfg.get("mc_dir") or DEFAULT_MC_DIR))
        self.home_java_var = tk.StringVar(value="自动选择（按游戏版本自动匹配）")
        self.loader_mc_var = tk.StringVar(value=str(cfg.get("loader_mc_version") or ""))
        loader_kind_cfg = cfg.get("loader_kind") if cfg.get("loader_kind") in LOADER_KINDS else LOADER_KINDS[0]
        self.loader_kind_var = tk.StringVar(value=loader_kind_cfg)

        # ---- 窗口 ----
        root.title(f"{APP_NAME} v{APP_VERSION}")
        root.configure(bg=C["bg"])
        self._center_window(1200, 900)
        try:
            _sw = root.winfo_screenwidth()
            _sh = root.winfo_screenheight()
            root.minsize(min(1040, max(900, _sw - 60)), min(740, max(620, _sh - 100)))
        except Exception:
            root.minsize(1040, 740)
        try:
            self.icon_img = make_block_icon(root, 1)
            self.logo_img = self.icon_img.zoom(3)
            root.iconphoto(True, self.icon_img)
        except Exception:
            self.icon_img = None
            self.logo_img = None
        setup_style(root)

        self._build_ui()
        self._bind_events()
        root.protocol("WM_DELETE_WINDOW", self._on_close)
        root.after(60, self._poll_queue)
        root.after(150, self._startup)

    # ------------------------------------------------------------------ 窗口与样式
    def _center_window(self, w: int, h: int) -> None:
        try:
            sw = self.root.winfo_screenwidth()
            sh = self.root.winfo_screenheight()
            w = min(w, max(960, sw - 60))
            h = min(h, max(660, sh - 100))
            x = max(0, (sw - w) // 2)
            y = max(0, (sh - h) // 2 - 20)
            self.root.geometry(f"{w}x{h}+{x}+{y}")
        except Exception:
            self.root.geometry(f"{w}x{h}")

    def _load_config(self) -> Dict[str, Any]:
        try:
            p = config_path()
            if p.is_file():
                data = json.loads(p.read_text(encoding="utf-8"))
                if isinstance(data, dict):
                    return data
        except Exception:
            pass
        return {}

    def _selected_theme_key(self) -> str:
        try:
            return theme_key_from_text(self.ui_theme_var.get())
        except Exception:
            return getattr(self, "ui_theme_key", "dark")

    def _selected_lan_ip(self) -> str:
        try:
            label = self.lan_ip_var.get().strip()
            ip = self.lan_ip_map.get(label, "")
            if ip:
                return ip
        except Exception:
            pass
        try:
            return str(getattr(self, "_lan_ip_cfg", "") or "").strip()
        except Exception:
            return ""

    def _selected_server_kind(self) -> str:
        label = self.server_kind_var.get().strip() if hasattr(self, "server_kind_var") else ""
        if srvmgr is not None:
            info = srvmgr.SERVER_KIND_BY_LABEL.get(label)
            if info:
                return info["key"]
        return "vanilla"

    def _selected_server_java(self) -> str:
        try:
            return self.server_java_map.get(self.server_java_var.get().strip(), "")
        except Exception:
            return ""

    def _selected_server_ip(self) -> str:
        try:
            return self.server_ip_map.get(self.server_ip_var.get().strip(), "")
        except Exception:
            return ""

    def _server_int(self, attr: str, default: int, lo: int, hi: int) -> int:
        try:
            v = int(str(getattr(self, attr).get()).strip())
        except Exception:
            v = int(default)
        return max(lo, min(hi, v))

    def _save_config(self) -> None:
        try:
            data = {
                "mc_dir": self.mc_dir_var.get().strip(),
                "mc_source": self.mc_source_var.get(),
                "java_dir": self.java_dir_var.get().strip(),
                "java_arch": self.java_arch_var.get(),
                "java_source": self.java_source_var.get(),
                "java_feature": self._java_feature_value(),
                "java_extract": bool(self.java_extract_var.get()),
                "mod_dir": self.mod_dir_var.get().strip(),
                "mod_query": self.mod_query_var.get().strip(),
                "mod_gv": self.mod_gv_var.get().strip(),
                "mod_loader": self.mod_loader_var.get(),
                "mod_sort": self.mod_sort_var.get(),
                "mod_auto_deps": bool(self.mod_auto_deps_var.get()),
                "modpack_dir": self.modpack_dir_var.get().strip(),
                "modpack_query": self.modpack_query_var.get().strip(),
                "modpack_gv": self.modpack_gv_var.get().strip(),
                "modpack_loader": self.modpack_loader_var.get(),
                "modpack_sort": self.modpack_sort_var.get(),
                "launch_player": self.launch_player_var.get().strip() or "Player",
                "launch_mem_mb": self.launch_mem_var.get().strip() or "2048",
                "launch_java": self.launch_java_var.get().strip(),
                "mc_dirs": self._collect_known_mc_dirs(),
                "loader_mc_version": self.loader_mc_var.get().strip(),
                "loader_kind": self.loader_kind_var.get(),
                "download_workers": self._download_workers(),
                "launch_auto_fill": bool(self.launch_auto_fill_var.get()),
                "launch_wait_timeout": self._settings_int("launch_wait_timeout_var", 180, 30, 600),
                "launch_diag": bool(self.launch_diag_var.get()),
                "mod_auto_conflict": bool(self.mod_auto_conflict_var.get()),
                "mod_auto_translate": bool(self.mod_auto_translate_var.get()),
                "ms_client_id": self.ms_client_id_var.get().strip(),
                "ms_profile": self.account_profile,
                "music_enabled": bool(self.music_enabled_var.get()),
                "music_launcher_chance": self._settings_int("music_launcher_chance_var", 20, 0, 100),
                "music_game_chance": self._settings_int("music_game_chance_var", 10, 0, 100),
                "music_volume": self._settings_int("music_volume_var", 65, 0, 100),
                "window_topmost": bool(self.window_topmost_var.get()),
                "skin_use_local": bool(self.skin_use_local_var.get()),
                "skin_selected": self.skin_selected_var.get(),
                "ui_theme": self._selected_theme_key(),
                "lan_port": self._lan_port_value(),
                "lan_include_assets": bool(self.lan_include_assets_var.get()),
                "lan_include_mods": bool(self.lan_include_mods_var.get()),
                "lan_auto_start": bool(self.lan_auto_start_var.get()),
                "lan_ip": self._selected_lan_ip(),
                "server_kind": self._selected_server_kind(),
                "server_mc_version": self.server_version_var.get().strip(),
                "server_dir": self.server_dir_var.get().strip(),
                "server_port": self._server_int("server_port_var", 25565, 1, 65535),
                "server_max_players": self._server_int("server_players_var", 8, 1, 200),
                "server_mem_mb": self._server_int("server_mem_var", 2048, 256, 65536),
                "server_online_mode": bool(self.server_online_var.get()),
                "server_motd": self.server_motd_var.get().strip() or "PythonMC LAN Server",
                "server_java": self._selected_server_java(),
                "server_ip": self._selected_server_ip(),
            }
            p = config_path()
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def make_button(self, parent: tk.Misc, text: str, command: Callable, kind: str = "normal",
                    font_size: int = 10, padx: int = 12, pady: int = 6) -> tk.Button:
        if kind == "accent":
            bg, fg, hbg, hfg = C["accent"], "#ffffff", C["accent_hover"], "#ffffff"
        else:
            bg, fg, hbg, hfg = C["panel2"], C["text"], C["panel3"], C["text"]
        is_accent = kind == "accent"
        btn = tk.Button(parent, text=text, command=command, bg=bg, fg=fg,
                        activebackground=hbg, activeforeground=hfg, relief="flat", bd=0,
                        highlightthickness=0, cursor="hand2",
                        font=(FONT_FAMILY, font_size, "bold" if is_accent else "normal"),
                        padx=padx, pady=pady, disabledforeground=C["dim"])
        btn._normal_bg = bg       # type: ignore[attr-defined]
        btn._hover_bg = hbg       # type: ignore[attr-defined]
        btn._normal_fg = fg       # type: ignore[attr-defined]
        btn._hover_fg = hfg       # type: ignore[attr-defined]
        btn._is_accent = is_accent  # type: ignore[attr-defined]

        def on_enter(_e=None):
            if str(btn["state"]) != "disabled":
                btn.configure(bg=hbg, fg=hfg)

        def on_leave(_e=None):
            if str(btn["state"]) != "disabled":
                btn.configure(bg=bg, fg=fg)

        btn.bind("<Enter>", on_enter)
        btn.bind("<Leave>", on_leave)
        return btn

    def _make_scroll_panel(self, parent: tk.Misc, bg: str, width: int = 0, height: int = 10):
        """创建带右侧滚动条的竖向滚动容器，返回 (wrapper, inner, canvas)。"""
        wrapper = tk.Frame(parent, bg=bg)
        wrapper.grid_rowconfigure(0, weight=1)
        wrapper.grid_columnconfigure(0, weight=1)
        kw = {"bg": bg, "highlightthickness": 0, "bd": 0, "height": height}
        if width:
            kw["width"] = width
        canvas = tk.Canvas(wrapper, **kw)
        sb = ttk.Scrollbar(wrapper, orient="vertical", command=canvas.yview,
                           style="Dark.Vertical.TScrollbar")
        canvas.configure(yscrollcommand=sb.set)
        canvas.grid(row=0, column=0, sticky="nsew")
        sb.grid(row=0, column=1, sticky="ns")
        inner = tk.Frame(canvas, bg=bg)
        win_id = canvas.create_window((0, 0), window=inner, anchor="nw")

        def _sync(_e=None):
            try:
                canvas.configure(scrollregion=canvas.bbox("all"))
            except Exception:
                pass

        def _resize(e):
            try:
                canvas.itemconfigure(win_id, width=e.width)
            except Exception:
                pass

        inner.bind("<Configure>", _sync)
        canvas.bind("<Configure>", _resize)

        def _wheel(e):
            try:
                first, last = canvas.yview()
                if first <= 0.0 and last >= 1.0:
                    return
                delta = getattr(e, "delta", 0)
                if delta:
                    step = max(1, abs(int(delta / 120)))
                    canvas.yview_scroll((-step if delta > 0 else step), "units")
                elif getattr(e, "num", None) == 4:
                    canvas.yview_scroll(-3, "units")
                elif getattr(e, "num", None) == 5:
                    canvas.yview_scroll(3, "units")
            except Exception:
                pass

        def _bind_wheel(w):
            if not isinstance(w, ttk.Treeview):
                w.bind("<MouseWheel>", _wheel, add="+")
                w.bind("<Button-4>", _wheel, add="+")
                w.bind("<Button-5>", _wheel, add="+")
            for ch in w.winfo_children():
                _bind_wheel(ch)

        inner._bind_scroll_wheel = _bind_wheel  # type: ignore[attr-defined]
        inner._scroll_canvas = canvas  # type: ignore[attr-defined]
        return wrapper, inner, canvas

    def _register_action_btn(self, btn: tk.Button) -> None:
        self._action_btns.append(btn)

    def _set_busy_ui(self, busy: bool) -> None:
        """只切换「取消任务」按钮；下载/启动按钮保持可用，允许同时发起多个任务。"""
        self.busy = busy
        if busy:
            self.btn_cancel.configure(state="normal", bg=C["panel2"], fg=C["text"], cursor="hand2")
        else:
            self.btn_cancel.configure(state="disabled", bg=C["panel"], fg=C["dim"], cursor="arrow")
        for btn in self._action_btns:
            try:
                btn.configure(state="normal", bg=btn._normal_bg, fg=btn._normal_fg, cursor="hand2")  # type: ignore[attr-defined]
            except Exception:
                pass

    # ------------------------------------------------------------------ 界面构建
    def _build_ui(self) -> None:
        self._build_header()
        self._build_bottom()
        self._build_notebook()

    def _build_header(self) -> None:
        header = tk.Frame(self.root, bg=C["bg"])
        header.pack(fill="x", padx=18, pady=(12, 6))
        if self.logo_img is not None:
            tk.Label(header, image=self.logo_img, bg=C["bg"]).pack(side="left", padx=(0, 12))
        txt = tk.Frame(header, bg=C["bg"])
        txt.pack(side="left")
        tk.Label(txt, text=APP_NAME, font=(FONT_FAMILY, 19, "bold"), fg=C["text"], bg=C["bg"]).pack(anchor="w")
        plat_txt = ""
        if v15 is not None:
            plat_txt = f"{v15.platform_label()} {local_os_arch()}  ·  {v15.java_api_label()}  ·  "
        tk.Label(header, text=f"{plat_txt}v{APP_VERSION}", font=(FONT_FAMILY, 9), fg=C["dim"],
                 bg=C["bg"]).pack(side="right", anchor="s")
        try:
            self.btn_theme_quick = self.make_button(
                header, ("深色 UI" if self.ui_theme_key == "light" else "白色 UI"),
                self._on_toggle_theme_ui, font_size=8, padx=9, pady=3)
            self.btn_theme_quick.pack(side="right", anchor="s", padx=(0, 12), pady=(0, 1))
        except Exception:
            pass

    def _build_bottom(self) -> None:
        bottom = tk.Frame(self.root, bg=C["bg"])
        bottom.pack(side="bottom", fill="x", padx=18, pady=(6, 12))

        row = tk.Frame(bottom, bg=C["bg"])
        row.pack(fill="x")
        self.pb = ttk.Progressbar(row, style="Dark.Horizontal.TProgressbar", mode="determinate",
                                  maximum=100, value=0)
        self.pb.pack(side="left", fill="x", expand=True, ipady=2)
        self.lbl_percent = tk.Label(row, text="0.0%", width=7, anchor="e",
                                    font=(FONT_FAMILY, 10, "bold"), fg=C["accent"], bg=C["bg"])
        self.lbl_percent.pack(side="left", padx=(10, 10))
        self.btn_cancel = self.make_button(row, "取消任务", self._on_cancel, font_size=9, padx=10, pady=4)
        self.btn_cancel.configure(state="disabled", bg=C["panel"], fg=C["dim"], cursor="arrow")
        self.btn_cancel.pack(side="left", padx=(0, 6))
        btn_open = self.make_button(row, "打开当前目录", self._open_current_dir, font_size=9, padx=10, pady=4)
        btn_open.pack(side="left", padx=(0, 6))
        btn_clear = self.make_button(row, "清空日志", self._clear_log, font_size=9, padx=10, pady=4)
        btn_clear.pack(side="left")

        self.lbl_status = tk.Label(bottom, text="就绪 · 等待操作", anchor="w", font=(FONT_FAMILY, 9),
                                   fg=C["muted"], bg=C["bg"])
        self.lbl_status.pack(fill="x", pady=(6, 4))

        log_wrap = tk.Frame(bottom, bg=C["border"], highlightthickness=1, highlightbackground=C["border"])
        log_wrap.pack(fill="x")
        self.log_text = tk.Text(log_wrap, height=6, bg=C["log_bg"], fg=C["text"], relief="flat", bd=0,
                                wrap="word", state="disabled", font=(FONT_FAMILY, 9), padx=10, pady=7,
                                insertbackground=C["text"], highlightthickness=0)
        self.log_text.pack(side="left", fill="both", expand=True)
        lsb = ttk.Scrollbar(log_wrap, orient="vertical", command=self.log_text.yview,
                            style="Dark.Vertical.TScrollbar")
        self.log_text.configure(yscrollcommand=lsb.set)
        lsb.pack(side="right", fill="y")
        for tag, key in (("INFO", "log_info"), ("OK", "log_ok"), ("WARN", "log_warn"),
                         ("ERROR", "log_error"), ("STEP", "log_step"), ("DIM", "log_dim")):
            self.log_text.tag_configure(tag, foreground=C[key])

    def _build_notebook(self) -> None:
        self.nb = ttk.Notebook(self.root)
        self.nb.pack(fill="both", expand=True, padx=14, pady=(0, 0))
        self.tab_home = tk.Frame(self.nb, bg=C["bg"], padx=14, pady=12)
        self.tab_download = tk.Frame(self.nb, bg=C["bg"])
        self.tab_modlib = tk.Frame(self.nb, bg=C["bg"], padx=14, pady=12)
        self.tab_lan = tk.Frame(self.nb, bg=C["bg"])
        self.tab_settings = tk.Frame(self.nb, bg=C["bg"])
        self.nb.add(self.tab_home, text="  启动页  ")
        self.nb.add(self.tab_download, text="  下载  ")
        self.nb.add(self.tab_modlib, text="  MOD 管理  ")
        self.nb.add(self.tab_lan, text="  局域网设置  ")
        self.nb.add(self.tab_settings, text="  设置  ")

        # 下载大栏目下的五个子栏目
        self.download_nb = ttk.Notebook(self.tab_download)
        self.download_nb.pack(fill="both", expand=True, padx=6, pady=(6, 0))
        self.tab_mc = tk.Frame(self.download_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_loader = tk.Frame(self.download_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_mod = tk.Frame(self.download_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_modpack = tk.Frame(self.download_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_java = tk.Frame(self.download_nb, bg=C["bg"], padx=14, pady=12)
        self.download_nb.add(self.tab_mc, text="  Minecraft 下载  ")
        self.download_nb.add(self.tab_loader, text="  MOD 加载器  ")
        self.download_nb.add(self.tab_mod, text="  MOD 下载  ")
        self.download_nb.add(self.tab_modpack, text="  整合包下载  ")
        self.download_nb.add(self.tab_java, text="  Java 下载  ")

        # 「局域网设置」：局域网共享 + 联机服务端合并，顶部固定管理员操作条
        self.tab_lan.grid_columnconfigure(0, weight=1)
        self.tab_lan.grid_rowconfigure(1, weight=1)
        admin_bar = tk.Frame(self.tab_lan, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        admin_bar.grid(row=0, column=0, sticky="ew", padx=14, pady=(10, 6))
        self.lbl_lan_admin_state = tk.Label(admin_bar, text="正在检测管理员权限…", font=(FONT_FAMILY, 9, "bold"),
                                            fg=C["muted"], bg=C["panel"], anchor="w")
        self.lbl_lan_admin_state.pack(side="left", padx=(12, 8), pady=7)
        self.btn_lan_admin_launch = self.make_button(admin_bar, "以服务器管理员启动游戏", self._on_lan_admin_launch,
                                                     kind="accent", font_size=9, padx=10, pady=4)
        self.btn_lan_admin_launch.pack(side="right", padx=(6, 10), pady=5)
        self._register_action_btn(self.btn_lan_admin_launch)
        self.btn_lan_elevate = self.make_button(admin_bar, "以管理员身份重启启动器", self._on_lan_elevate_restart,
                                                font_size=9, padx=8, pady=4)
        self.btn_lan_elevate.pack(side="right", padx=(0, 4), pady=5)
        self.lan_settings_nb = ttk.Notebook(self.tab_lan)
        self.lan_settings_nb.grid(row=1, column=0, sticky="nsew", padx=6, pady=(0, 0))
        self.tab_lan_share = tk.Frame(self.lan_settings_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_server = tk.Frame(self.lan_settings_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_plugins = tk.Frame(self.lan_settings_nb, bg=C["bg"], padx=0, pady=0)
        self.lan_settings_nb.add(self.tab_lan_share, text="  局域网共享  ")
        self.lan_settings_nb.add(self.tab_server, text="  联机服务端  ")
        self.lan_settings_nb.add(self.tab_plugins, text="  插件 / MOD  ")
        self.lan_settings_nb.bind("<<NotebookTabChanged>>", lambda e: self._on_lan_settings_subtab_changed())

        # 「设置」：常规设置 + 皮肤设置合并
        self.settings_nb = ttk.Notebook(self.tab_settings)
        self.settings_nb.pack(fill="both", expand=True, padx=6, pady=(6, 0))
        self.tab_settings_general = tk.Frame(self.settings_nb, bg=C["bg"], padx=14, pady=12)
        self.tab_skin = tk.Frame(self.settings_nb, bg=C["bg"], padx=14, pady=12)
        self.settings_nb.add(self.tab_settings_general, text="  常规设置  ")
        self.settings_nb.add(self.tab_skin, text="  皮肤设置  ")
        self.settings_nb.bind("<<NotebookTabChanged>>", lambda e: self._on_settings_subtab_changed())

        self._build_home_tab()
        self._build_mc_tab()
        self._build_loader_tab()
        self._build_mod_tab()
        self._build_modpack_tab()
        self._build_java_tab()
        self._build_modlib_tab()
        self._build_skin_tab()
        self._build_lan_tab()
        self._build_server_tab()
        self._build_plugin_tab()
        self._build_settings_tab()
        try:
            self.nb.select(self.tab_home)
        except Exception:
            pass

    # ------------------------------------------------------------------ 启动页（首页）
    def _build_home_tab(self) -> None:
        tab = self.tab_home
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(1, weight=1)

        hero = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        hero.grid(row=0, column=0, sticky="ew", pady=(0, 10))
        hin = tk.Frame(hero, bg=C["panel"])
        hin.pack(fill="x", padx=16, pady=10)
        if self.logo_img is not None:
            tk.Label(hin, image=self.logo_img, bg=C["panel"]).pack(side="left", padx=(0, 12))
        htxt = tk.Frame(hin, bg=C["panel"])
        htxt.pack(side="left", fill="x", expand=True)
        tk.Label(htxt, text="Minecraft 启动中心", font=(FONT_FAMILY, 15, "bold"),
                 fg=C["text"], bg=C["panel"]).pack(anchor="w")
        tk.Label(htxt, text="选择游戏目录与版本一键启动  ·  支持正版登录 / 离线模式  ·  Fabric / Quilt / Forge / NeoForge",
                 font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"]).pack(anchor="w", pady=(1, 0))
        self.lbl_home_summary = tk.Label(hin, text="正在检测…", font=(FONT_FAMILY, 8),
                                        fg=C["muted"], bg=C["panel"], justify="right", wraplength=430)
        self.lbl_home_summary.pack(side="right", anchor="center")

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=1, column=0, sticky="nsew")
        body.grid_columnconfigure(0, weight=3, uniform="homecol")
        body.grid_columnconfigure(1, weight=2, uniform="homecol")
        body.grid_rowconfigure(0, weight=1)

        # ---- 左：游戏目录 + 已安装版本列表 ----
        left = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        left.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lhead = tk.Frame(left, bg=C["panel"])
        lhead.pack(fill="x", padx=12, pady=(10, 4))
        tk.Label(lhead, text="游戏目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.home_dir_cb = ui_combo(lhead, self.home_dir_var, [str(DEFAULT_MC_DIR)], width=24, state="normal")
        self.home_dir_cb.pack(side="left", fill="x", expand=True, padx=(6, 6))
        btn_add = self.make_button(lhead, "添加文件夹", self._on_home_add_folder, font_size=9, padx=8, pady=4)
        btn_add.pack(side="left")
        btn_ref = self.make_button(lhead, "刷新", self._on_home_refresh, font_size=9, padx=8, pady=4)
        btn_ref.pack(side="left", padx=(6, 0))
        tk.Label(left, text="可添加任意 .minecraft 文件夹（或它的上级目录）；程序会自动在该目录及其上级与常见位置查找 Java。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w",
                 justify="left", wraplength=580).pack(fill="x", padx=12, pady=(0, 8))

        vhead = tk.Frame(left, bg=C["panel"])
        vhead.pack(fill="x", padx=12, pady=(0, 5))
        tk.Label(vhead, text="已安装版本", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(side="left")
        self.lbl_home_versions_count = tk.Label(vhead, text="正在检测…", font=(FONT_FAMILY, 9),
                                                fg=C["muted"], bg=C["panel"])
        self.lbl_home_versions_count.pack(side="right")
        self.btn_home_delete = self.make_button(vhead, "删除选中版本", self._on_home_delete_version,
                                                font_size=8, padx=7, pady=3)
        self.btn_home_delete.pack(side="right", padx=(0, 8))
        vwrap = tk.Frame(left, bg=C["panel"])
        vwrap.pack(fill="both", expand=True, padx=(12, 0), pady=(0, 6))
        self.home_versions_tree = ttk.Treeview(vwrap, columns=("loader", "java"),
                                               show="tree headings", style="Dark.Treeview",
                                               selectmode="browse", height=5)
        self.home_versions_tree.heading("#0", text="版本名称（双击启动）", anchor="w")
        self.home_versions_tree.column("#0", width=230, minwidth=150, stretch=True, anchor="w")
        self.home_versions_tree.heading("loader", text="类型", anchor="w")
        self.home_versions_tree.column("loader", width=82, minwidth=62, stretch=False, anchor="w")
        self.home_versions_tree.heading("java", text="推荐 Java", anchor="w")
        self.home_versions_tree.column("java", width=80, minwidth=64, stretch=False, anchor="w")
        hsb = ttk.Scrollbar(vwrap, orient="vertical", command=self.home_versions_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.home_versions_tree.configure(yscrollcommand=hsb.set)
        self.home_versions_tree.pack(side="left", fill="both", expand=True)
        hsb.pack(side="right", fill="y")

        quick = tk.Frame(left, bg=C["panel"])
        quick.pack(fill="x", padx=12, pady=(2, 10))
        tk.Label(quick, text="快速下载：", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        for _txt, _key in (("Minecraft", "mc"), ("MOD 加载器", "loader"), ("MOD", "mod"), ("整合包", "modpack"), ("Java", "java")):
            _b = self.make_button(quick, _txt, (lambda k=_key: self._select_tab(k)),
                                  font_size=9, padx=8, pady=3)
            _b.pack(side="left", padx=(0, 6))

        # ---- 右：启动设置 ----
        right = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        right.grid(row=0, column=1, sticky="nsew")
        rin = tk.Frame(right, bg=C["panel"])
        rin.pack(fill="both", expand=True, padx=14, pady=12)
        tk.Label(rin, text="启动设置", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(anchor="w")
        self.lbl_home_selected = tk.Label(rin, text="尚未选择版本", font=(FONT_FAMILY, 13, "bold"),
                                         fg=C["text"], bg=C["panel"], anchor="w", justify="left")
        self.lbl_home_selected.pack(fill="x", pady=(8, 2))
        self.lbl_home_meta = tk.Label(rin, text="在左侧列表选择已安装版本，或先下载新版本。",
                                     font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                     anchor="w", justify="left", wraplength=370)
        self.lbl_home_meta.pack(fill="x", pady=(0, 6))

        # 账号 / 皮肤预览 / 正版说明
        acc_wrap = tk.Frame(rin, bg=C["panel2"], highlightthickness=1, highlightbackground=C["border"])
        acc_wrap.pack(fill="x", pady=(0, 8))
        self.home_skin_canvas = tk.Canvas(acc_wrap, width=66, height=96, bg=C["panel"], highlightthickness=0)
        self.home_skin_canvas.pack(side="left", padx=(8, 6), pady=6)
        acc_col = tk.Frame(acc_wrap, bg=C["panel2"])
        acc_col.pack(side="left", fill="x", expand=True, padx=(0, 8), pady=6)
        self.lbl_home_account = tk.Label(acc_col, text="当前模式：离线模式", font=(FONT_FAMILY, 9, "bold"),
                                         fg=C["text"], bg=C["panel2"], anchor="w")
        self.lbl_home_account.pack(fill="x")
        self.lbl_home_official_notice = tk.Label(
            acc_col, text="支持正版：请使用已购买 Minecraft Java 版的微软账号登录；正版登录可读取正版 UUID 与正版皮肤，皮肤版权归 Mojang 所有。",
            font=(FONT_FAMILY, 7), fg=C["muted"], bg=C["panel2"], anchor="w", justify="left", wraplength=250)
        self.lbl_home_official_notice.pack(fill="x", pady=(2, 4))
        acc_btns = tk.Frame(acc_col, bg=C["panel2"])
        acc_btns.pack(fill="x")
        self.btn_ms_login = self.make_button(acc_btns, "正版登录", self._on_ms_login, kind="accent",
                                             font_size=8, padx=8, pady=3)
        self.btn_ms_login.pack(side="left", padx=(0, 4))
        self.btn_offline_mode = self.make_button(acc_btns, "离线模式", self._on_offline_mode,
                                                 font_size=8, padx=8, pady=3)
        self.btn_offline_mode.pack(side="left", padx=(0, 4))
        self.btn_official_help = self.make_button(acc_btns, "正版说明", self._show_official_help,
                                                  font_size=8, padx=8, pady=3)
        self.btn_official_help.pack(side="left")

        # 底部按钮固定在最下方，避免窗口高度较小时被截断
        self.btn_home_launch = self.make_button(rin, "启动游戏", self._on_home_launch,
                                                kind="accent", font_size=13, padx=16, pady=9)
        self.btn_home_launch.pack(side="bottom", fill="x")
        self._register_action_btn(self.btn_home_launch)
        hbtm = tk.Frame(rin, bg=C["panel"])
        hbtm.pack(side="bottom", fill="x", pady=(0, 8))
        btn_open = self.make_button(hbtm, "打开游戏目录", self._open_home_dir, font_size=9, padx=8, pady=4)
        btn_open.pack(side="left", fill="x", expand=True, padx=(0, 4))
        btn_mc_cfg = self.make_button(hbtm, "更多启动设置", lambda: self._select_tab("settings"),
                                      font_size=9, padx=8, pady=4)
        btn_mc_cfg.pack(side="left", fill="x", expand=True, padx=(4, 0))

        form = tk.Frame(rin, bg=C["panel"])
        form.pack(fill="x", pady=(0, 4))
        form.grid_columnconfigure(1, weight=1)
        tk.Label(form, text="玩家名", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=0, column=0, sticky="w", pady=4)
        ui_entry(form, self.launch_player_var, width=14).grid(
            row=0, column=1, sticky="ew", padx=(8, 0), ipady=4, pady=4)
        tk.Label(form, text="最大内存 (MB)", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=1, column=0, sticky="w", pady=4)
        ui_entry(form, self.launch_mem_var, width=14).grid(
            row=1, column=1, sticky="ew", padx=(8, 0), ipady=4, pady=4)
        tk.Label(form, text="Java 版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=2, column=0, sticky="w", pady=4)
        self.home_java_cb = ui_combo(form, self.home_java_var,
                                     ["自动选择（按游戏版本自动匹配）"], width=1, state="readonly")
        self.home_java_cb.grid(row=2, column=1, sticky="ew", padx=(8, 0), pady=4)
        btn_java_find = self.make_button(form, "重新检测 Java", self._refresh_home_java,
                                         font_size=9, padx=8, pady=3)
        btn_java_find.grid(row=3, column=1, sticky="w", padx=(8, 0), pady=(2, 0))

        self.lbl_home_java_hint = tk.Label(rin, text="启动时自动按游戏版本匹配最佳 Java。",
                                          font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"],
                                          anchor="w", justify="left", wraplength=370)
        self.lbl_home_java_hint.pack(fill="x", pady=(6, 8))

    # ------------------------------------------------------------------ Tab 1: MC
    def _build_mc_tab(self) -> None:
        tab = self.tab_mc
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_columnconfigure(1, weight=0)
        tab.grid_rowconfigure(1, weight=1)

        top = tk.Frame(tab, bg=C["bg"])
        top.grid(row=0, column=0, columnspan=2, sticky="ew", pady=(0, 10))
        tk.Label(top, text="下载源", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["bg"]).pack(side="left")
        self.mc_source_cb = ui_combo(top, self.mc_source_var, MC_SOURCE_LABELS, width=27)
        self.mc_source_cb.pack(side="left", padx=(6, 10))
        btn_refresh = self.make_button(top, "刷新版本列表", self._on_mc_refresh, font_size=9, padx=10, pady=4)
        btn_refresh.pack(side="left", padx=(0, 8))
        btn_latest = self.make_button(top, "选中最新正式版", self._on_mc_pick_latest, font_size=9, padx=10, pady=4)
        btn_latest.pack(side="left")
        self.lbl_mc_latest = tk.Label(top, text="正在获取版本信息…", font=(FONT_FAMILY, 9),
                                      fg=C["muted"], bg=C["bg"])
        self.lbl_mc_latest.pack(side="right")

        # ---- 左：版本列表 ----
        left = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        left.grid(row=1, column=0, sticky="nsew", padx=(0, 12))

        lf_head = tk.Frame(left, bg=C["panel"])
        lf_head.pack(fill="x", padx=12, pady=(10, 6))
        tk.Label(lf_head, text="版本列表", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(side="left")
        self.lbl_mc_count = tk.Label(lf_head, text="正在获取版本列表…", font=(FONT_FAMILY, 9),
                                     fg=C["muted"], bg=C["panel"])
        self.lbl_mc_count.pack(side="right")

        lf_filter = tk.Frame(left, bg=C["panel"])
        lf_filter.pack(fill="x", padx=12, pady=(0, 8))
        tk.Label(lf_filter, text="搜索", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mc_search_entry = ui_entry(lf_filter, self.mc_search_var, width=18)
        self.mc_search_entry.pack(side="left", padx=(6, 10), ipady=3)
        tk.Label(lf_filter, text="类型", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mc_type_cb = ui_combo(lf_filter, self.mc_type_var, MC_TYPE_FILTERS, width=10)
        self.mc_type_cb.pack(side="left", padx=(6, 0))

        tree_wrap = tk.Frame(left, bg=C["panel"])
        tree_wrap.pack(fill="both", expand=True, padx=(12, 0), pady=(0, 12))
        self.mc_tree = ttk.Treeview(tree_wrap, columns=("type", "time"), show="tree headings",
                                    style="Dark.Treeview", selectmode="browse", height=12)
        self.mc_tree.heading("#0", text="版本号", anchor="w")
        self.mc_tree.column("#0", width=210, minwidth=120, stretch=True, anchor="w")
        self.mc_tree.heading("type", text="类型", anchor="w")
        self.mc_tree.column("type", width=95, minwidth=70, stretch=False, anchor="w")
        self.mc_tree.heading("time", text="发布时间", anchor="w")
        self.mc_tree.column("time", width=170, minwidth=110, stretch=False, anchor="w")
        mc_sb = ttk.Scrollbar(tree_wrap, orient="vertical", command=self.mc_tree.yview,
                              style="Dark.Vertical.TScrollbar")
        self.mc_tree.configure(yscrollcommand=mc_sb.set)
        self.mc_tree.pack(side="left", fill="both", expand=True)
        mc_sb.pack(side="right", fill="y")

        # ---- 右：版本详情（内容可滚动，底部按钮固定显示） ----
        right = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        right.grid(row=1, column=1, sticky="nsew")
        right.grid_rowconfigure(0, weight=1)
        right.grid_columnconfigure(0, weight=1)

        detail_wrap, inner, _detail_canvas = self._make_scroll_panel(right, C["panel"], width=330)
        detail_wrap.grid(row=0, column=0, sticky="nsew", padx=(14, 4), pady=(8, 0))

        tk.Label(inner, text="版本详情", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(anchor="w")
        self.mc_detail_name = tk.Label(inner, text="请选择版本", font=(FONT_FAMILY, 17, "bold"),
                                       fg=C["text"], bg=C["panel"], anchor="w")
        self.mc_detail_name.pack(fill="x", pady=(1, 2))
        self.mc_detail_sub = tk.Label(inner, text="在左侧列表中选择一个 Minecraft 版本", font=(FONT_FAMILY, 9),
                                      fg=C["muted"], bg=C["panel"], anchor="w", justify="left", wraplength=300)
        self.mc_detail_sub.pack(fill="x")
        self.mc_detail_info = tk.Label(inner, text="", font=(FONT_FAMILY, 9), fg=C["text"], bg=C["panel"],
                                       anchor="w", justify="left", wraplength=300)
        self.mc_detail_info.pack(fill="x", pady=(4, 0))

        tk.Frame(inner, bg=C["border"], height=1).pack(fill="x", pady=5)
        tk.Label(inner, text="下载内容", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(anchor="w")
        chk = tk.Frame(inner, bg=C["panel"])
        chk.pack(fill="x", pady=(2, 2))
        ttk.Checkbutton(chk, text="客户端 client.jar", variable=self.mc_chk_client,
                        style="Card.TCheckbutton").grid(row=0, column=0, sticky="w", padx=(0, 14), pady=1)
        ttk.Checkbutton(chk, text="依赖库 libraries", variable=self.mc_chk_libs,
                        style="Card.TCheckbutton").grid(row=0, column=1, sticky="w", pady=1)
        ttk.Checkbutton(chk, text="资源文件 assets", variable=self.mc_chk_assets,
                        style="Card.TCheckbutton").grid(row=1, column=0, sticky="w", padx=(0, 14), pady=1)
        ttk.Checkbutton(chk, text="服务端 server.jar", variable=self.mc_chk_server,
                        style="Card.TCheckbutton").grid(row=1, column=1, sticky="w", pady=1)

        tk.Label(inner, text="游戏目录（.minecraft 结构）", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(anchor="w", pady=(5, 2))
        drow = tk.Frame(inner, bg=C["panel"])
        drow.pack(fill="x")
        self.mc_dir_entry = ui_entry(drow, self.mc_dir_var, width=1)
        self.mc_dir_entry.pack(side="left", fill="x", expand=True, ipady=5)
        btn_browse = self.make_button(drow, "浏览…", self._browse_mc_dir, font_size=9, padx=8, pady=4)
        btn_browse.pack(side="left", padx=(6, 0))
        tk.Label(inner, text="标准 .minecraft 结构，可被 HMCL / PCL2 等启动器直接识别。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], wraplength=300,
                 justify="left").pack(anchor="w", pady=(3, 0))

        tk.Frame(inner, bg=C["border"], height=1).pack(fill="x", pady=(5, 4))
        tk.Label(inner, text="启动游戏（离线模式）", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(anchor="w")
        lrow1 = tk.Frame(inner, bg=C["panel"])
        lrow1.pack(fill="x", pady=(4, 0))
        tk.Label(lrow1, text="玩家名", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(lrow1, self.launch_player_var, width=10).pack(side="left", padx=(4, 10), ipady=2)
        tk.Label(lrow1, text="最大内存(MB)", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(lrow1, self.launch_mem_var, width=6).pack(side="left", padx=(4, 0), ipady=2)
        lrow2 = tk.Frame(inner, bg=C["panel"])
        lrow2.pack(fill="x", pady=(4, 0))
        tk.Label(lrow2, text="Java", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(lrow2, self.launch_java_var, width=1).pack(side="left", fill="x", expand=True, padx=(4, 4), ipady=2)
        btn_jb = self.make_button(lrow2, "浏览…", self._browse_java_exe, font_size=9, padx=6, pady=3)
        btn_jb.pack(side="left")
        tk.Label(inner, text="Java 留空=自动匹配该版本所需 Java（含「Java 下载」目录）",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], wraplength=300,
                 justify="left").pack(anchor="w", pady=(2, 0))
        inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]

        btn_row = tk.Frame(right, bg=C["panel"])
        btn_row.grid(row=1, column=0, sticky="ew", padx=16, pady=(8, 10))
        self.btn_mc_download = self.make_button(btn_row, "开始下载所选版本", self._on_mc_download,
                                                kind="accent", font_size=10, padx=8, pady=6)
        self.btn_mc_download.pack(side="left", fill="x", expand=True, padx=(0, 5))
        self.btn_mc_launch = self.make_button(btn_row, "启动游戏", self._on_mc_launch,
                                              kind="accent", font_size=10, padx=12, pady=6)
        self.btn_mc_launch.pack(side="left")
        self._register_action_btn(self.btn_mc_download)
        self._register_action_btn(self.btn_mc_launch)

    # ------------------------------------------------------------------ Tab 2: Java
    # ------------------------------------------------------------------ MOD 加载器页
    def _build_loader_tab(self) -> None:
        tab = self.tab_loader
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(1, weight=1)

        card = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        card.grid(row=0, column=0, sticky="ew", pady=(0, 10))
        inner = tk.Frame(card, bg=C["panel"])
        inner.pack(fill="x", padx=14, pady=10)
        r1 = tk.Frame(inner, bg=C["panel"])
        r1.pack(fill="x")
        tk.Label(r1, text="Minecraft 版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.loader_mc_cb = ui_combo(r1, self.loader_mc_var, [], width=12, state="normal")
        self.loader_mc_cb.pack(side="left", padx=(6, 12))
        tk.Label(r1, text="MOD 加载器", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.loader_kind_cb = ui_combo(r1, self.loader_kind_var, LOADER_KINDS, width=10)
        self.loader_kind_cb.pack(side="left", padx=(6, 12))
        self.btn_loader_query = self.make_button(r1, "查询可用版本", self._on_loader_query,
                                                 kind="accent", font_size=10, padx=16, pady=5)
        self.btn_loader_query.pack(side="right")
        self._register_action_btn(self.btn_loader_query)

        r2 = tk.Frame(inner, bg=C["panel"])
        r2.pack(fill="x", pady=(8, 0))
        tk.Label(r2, text="游戏目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.loader_dir_entry = ui_entry(r2, self.mc_dir_var, width=1)
        self.loader_dir_entry.pack(side="left", fill="x", expand=True, padx=(6, 6), ipady=4)
        btn_browse = self.make_button(r2, "浏览…", self._on_loader_browse_dir, font_size=9, padx=8, pady=3)
        btn_browse.pack(side="left")
        tk.Label(inner, text="Fabric / Quilt：直接安装到 .minecraft（缺少基础版本会自动先下载）。Forge / NeoForge：下载官方安装器 .jar 到「PythonMC加载器」文件夹。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(anchor="w", pady=(7, 0))

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=1, column=0, sticky="nsew")
        body.grid_columnconfigure(0, weight=11, uniform="loadercol")
        body.grid_columnconfigure(1, weight=9, uniform="loadercol")
        body.grid_rowconfigure(0, weight=1)

        lcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        lcard.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lhead = tk.Frame(lcard, bg=C["panel"])
        lhead.pack(fill="x", padx=12, pady=(10, 6))
        tk.Label(lhead, text="可用加载器版本", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(side="left")
        self.lbl_loader_count = tk.Label(lhead, text="请选择版本与加载器后点击「查询可用版本」",
                                         font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"])
        self.lbl_loader_count.pack(side="right")
        lwrap = tk.Frame(lcard, bg=C["panel"])
        lwrap.pack(fill="both", expand=True, padx=(12, 0), pady=(0, 10))
        self.loader_versions_tree = ttk.Treeview(lwrap, columns=("badge", "desc"),
                                                show="tree headings", style="Dark.Treeview",
                                                selectmode="browse", height=8)
        self.loader_versions_tree.heading("#0", text="版本号（双击下载）", anchor="w")
        self.loader_versions_tree.column("#0", width=150, minwidth=100, stretch=True, anchor="w")
        self.loader_versions_tree.heading("badge", text="类型", anchor="w")
        self.loader_versions_tree.column("badge", width=86, minwidth=66, stretch=False, anchor="w")
        self.loader_versions_tree.heading("desc", text="说明", anchor="w")
        self.loader_versions_tree.column("desc", width=210, minwidth=120, stretch=True, anchor="w")
        lsb = ttk.Scrollbar(lwrap, orient="vertical", command=self.loader_versions_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.loader_versions_tree.configure(yscrollcommand=lsb.set)
        self.loader_versions_tree.pack(side="left", fill="both", expand=True)
        lsb.pack(side="right", fill="y")

        rcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        rcard.grid(row=0, column=1, sticky="nsew")
        rcard.grid_rowconfigure(0, weight=1)
        rcard.grid_columnconfigure(0, weight=1)

        loader_wrap, rinner, _loader_canvas = self._make_scroll_panel(rcard, C["panel"], width=360)
        loader_wrap.grid(row=0, column=0, sticky="nsew", padx=(14, 4), pady=(10, 0))
        tk.Label(rinner, text="下载与安装", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(anchor="w")
        self.lbl_loader_title = tk.Label(rinner, text="尚未选择加载器版本", font=(FONT_FAMILY, 13, "bold"),
                                        fg=C["text"], bg=C["panel"], anchor="w", justify="left", wraplength=330)
        self.lbl_loader_title.pack(fill="x", pady=(10, 4))
        self.lbl_loader_desc = tk.Label(rinner, text="选择左侧版本后，这里会显示下载与安装说明。",
                                       font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"],
                                       anchor="nw", justify="left", wraplength=330)
        self.lbl_loader_desc.pack(fill="x")
        self.lbl_loader_result = tk.Label(rinner, text="", font=(FONT_FAMILY, 8), fg=C["muted"],
                                         bg=C["panel"], anchor="w", justify="left", wraplength=330)
        self.lbl_loader_result.pack(fill="x", pady=(0, 8))
        rinner._bind_scroll_wheel(rinner)  # type: ignore[attr-defined]

        lfooter = tk.Frame(rcard, bg=C["panel"])
        lfooter.grid(row=1, column=0, sticky="ew", padx=14, pady=(8, 12))
        self.btn_loader_install = self.make_button(lfooter, "下载并安装所选加载器", self._on_loader_install,
                                                   kind="accent", font_size=11, padx=14, pady=8)
        self.btn_loader_install.pack(fill="x")
        self.btn_loader_open = self.make_button(lfooter, "打开游戏目录", self._on_loader_open_dir,
                                                font_size=9, padx=10, pady=5)
        self.btn_loader_open.pack(fill="x", pady=(6, 0))
        self._register_action_btn(self.btn_loader_install)

    def _build_java_tab(self) -> None:
        tab = self.tab_java
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(0, weight=1)

        card = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        card.grid(row=0, column=0, sticky="nsew")
        card.grid_rowconfigure(0, weight=1)
        card.grid_columnconfigure(0, weight=1)

        java_wrap, inner, _java_canvas = self._make_scroll_panel(card, C["panel"], width=860)
        java_wrap.grid(row=0, column=0, sticky="nsew", padx=(18, 4), pady=(14, 4))

        tk.Label(inner, text="Java 运行时下载（Eclipse Temurin JDK）", font=(FONT_FAMILY, 14, "bold"),
                 fg=C["text"], bg=C["panel"]).pack(anchor="w")
        if v15 is not None:
            java_sub = (f"当前平台：{v15.platform_label()} {local_os_arch()}  ·  Java API：{v15.java_api_label()}  ·  "
                        f"JDK 包格式：{v15.jdk_format_label()}  ·  自动校验 SHA-256")
        else:
            java_sub = "用于启动 Minecraft / 整合包 / 服务端  ·  包信息来自 Adoptium 官方接口  ·  自动校验 SHA-256"
        tk.Label(inner, text=java_sub, font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(anchor="w", pady=(3, 12))

        form = tk.Frame(inner, bg=C["panel"])
        form.pack(fill="x")
        form.grid_columnconfigure(1, weight=1)
        form.grid_columnconfigure(3, weight=1)

        tk.Label(form, text="Java 版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=0, column=0, sticky="w", padx=(0, 8), pady=5)
        self.java_feature_cb = ui_combo(form, self.java_feature_var, ["正在获取可用版本…"], width=28)
        self.java_feature_cb.grid(row=0, column=1, sticky="w", padx=(0, 24))
        tk.Label(form, text="系统架构", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=0, column=2, sticky="w", padx=(0, 8), pady=5)
        self.java_arch_cb = ui_combo(form, self.java_arch_var, JAVA_ARCH_LABELS, width=22)
        self.java_arch_cb.grid(row=0, column=3, sticky="w")

        tk.Label(form, text="下载源", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=1, column=0, sticky="w", padx=(0, 8), pady=5)
        self.java_source_cb = ui_combo(form, self.java_source_var, JAVA_SOURCE_LABELS, width=28)
        self.java_source_cb.grid(row=1, column=1, sticky="w", padx=(0, 24))
        java_exe_label = "java.exe" if local_os_name() == "windows" else ("Contents/Home/bin/java（macOS）" if local_os_name() == "osx" else "bin/java（Linux）")
        self.java_extract_chk = ttk.Checkbutton(form, text=f"下载后自动解压并定位 {java_exe_label}",
                                                variable=self.java_extract_var, style="Card.TCheckbutton")
        self.java_extract_chk.grid(row=1, column=2, columnspan=2, sticky="w", pady=5)

        tk.Label(form, text="保存目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(
            row=2, column=0, sticky="w", padx=(0, 8), pady=5)
        dbox = tk.Frame(form, bg=C["panel"])
        dbox.grid(row=2, column=1, columnspan=3, sticky="ew", pady=5)
        self.java_dir_entry = ui_entry(dbox, self.java_dir_var, width=1)
        self.java_dir_entry.pack(side="left", fill="x", expand=True, ipady=5)
        btn_browse = self.make_button(dbox, "浏览…", lambda: self._ask_dir(self.java_dir_var, "选择 Java 保存目录"),
                                      font_size=9, padx=8, pady=4)
        btn_browse.pack(side="left", padx=(8, 0))

        info_box = tk.Frame(inner, bg=C["panel2"], highlightthickness=1, highlightbackground=C["border"])
        info_box.pack(fill="x", pady=(10, 0))
        self.java_info = tk.Label(info_box, text="正在读取 Java 包信息…", font=(FONT_FAMILY, 9),
                                  fg=C["text"], bg=C["panel2"], justify="left", anchor="w",
                                  wraplength=840)
        self.java_info.pack(fill="x", padx=14, pady=9)

        tk.Label(inner, text="常用对照：旧版整合包 → Java 8   ｜   MC 1.17 ~ 1.20.4 → Java 17   ｜   MC 1.20.5 之后 → Java 21 或 25（具体以「Minecraft 下载」页显示的所需 Java 为准）",
                 font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"], justify="left",
                 wraplength=850).pack(anchor="w", pady=(10, 0))
        inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]

        arow = tk.Frame(card, bg=C["panel"])
        arow.grid(row=1, column=0, sticky="ew", padx=20, pady=(8, 14))
        self.btn_java_download = self.make_button(arow, "下载 Java", self._on_java_download,
                                                  kind="accent", font_size=11, padx=18, pady=9)
        self.btn_java_download.pack(side="left")
        self._register_action_btn(self.btn_java_download)
        tk.Label(arow, text="解压完成后会直接显示 Java 可执行文件完整路径（Windows：java.exe ｜ macOS / Linux：bin/java）。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], justify="left",
                 wraplength=620).pack(side="left", padx=(12, 0))

    # ------------------------------------------------------------------ Tab 3: MOD
    def _build_mod_tab(self) -> None:
        tab = self.tab_mod
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(1, weight=1)

        scard = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        scard.grid(row=0, column=0, sticky="ew", pady=(0, 10))
        sin = tk.Frame(scard, bg=C["panel"])
        sin.pack(fill="x", padx=14, pady=10)
        r1 = tk.Frame(sin, bg=C["panel"])
        r1.pack(fill="x")
        tk.Label(r1, text="关键词", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mod_query_entry = ui_entry(r1, self.mod_query_var, width=24)
        self.mod_query_entry.pack(side="left", padx=(6, 12), ipady=4)
        tk.Label(r1, text="游戏版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mod_gv_cb = ui_combo(r1, self.mod_gv_var, ["全部"], width=10, state="normal")
        self.mod_gv_cb.pack(side="left", padx=(6, 12))
        tk.Label(r1, text="加载器", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mod_loader_cb = ui_combo(r1, self.mod_loader_var, MOD_LOADERS, width=9)
        self.mod_loader_cb.pack(side="left", padx=(6, 12))
        tk.Label(r1, text="排序", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mod_sort_cb = ui_combo(r1, self.mod_sort_var, list(MOD_SORTS.keys()), width=9)
        self.mod_sort_cb.pack(side="left", padx=(6, 12))
        self.btn_mod_search = self.make_button(r1, "搜索", self._on_mod_search, kind="accent",
                                               font_size=10, padx=18, pady=5)
        self.btn_mod_search.pack(side="right")
        tk.Label(sin, text="数据来源：Modrinth 公开接口  ·  英文关键词更准确，留空关键词可按筛选浏览热门 MOD  ·  勾选「自动下载必需前置」后会连同 Fabric API、Sodium 等依赖一起下载",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(anchor="w", pady=(7, 0))

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=1, column=0, sticky="nsew")
        body.grid_columnconfigure(0, weight=11, uniform="modcol")
        body.grid_columnconfigure(1, weight=13, uniform="modcol")
        body.grid_rowconfigure(0, weight=1)

        # ---- 左：搜索结果 ----
        lcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        lcard.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lcard.grid_rowconfigure(1, weight=1)
        lcard.grid_columnconfigure(0, weight=1)
        lhead = tk.Frame(lcard, bg=C["panel"])
        lhead.grid(row=0, column=0, sticky="ew", padx=12, pady=(10, 6))
        tk.Label(lhead, text="搜索结果", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(side="left")
        self.lbl_mod_count = tk.Label(lhead, text="输入关键词后点击搜索", font=(FONT_FAMILY, 9),
                                      fg=C["muted"], bg=C["panel"])
        self.lbl_mod_count.pack(side="right")
        lwrap = tk.Frame(lcard, bg=C["panel"])
        lwrap.grid(row=1, column=0, sticky="nsew", padx=(12, 0), pady=(0, 6))
        self.mod_results_tree = ttk.Treeview(lwrap, columns=("desc", "downloads", "loaders"),
                                             show="tree headings", style="Dark.Treeview",
                                             selectmode="extended", height=10)
        self.mod_results_tree.heading("#0", text="MOD 名称（Ctrl/Shift 可多选）", anchor="w")
        self.mod_results_tree.column("#0", width=150, minwidth=110, stretch=False, anchor="w")
        self.mod_results_tree.heading("desc", text="简介", anchor="w")
        self.mod_results_tree.column("desc", width=170, minwidth=80, stretch=True, anchor="w")
        self.mod_results_tree.heading("downloads", text="下载量", anchor="e")
        self.mod_results_tree.column("downloads", width=66, minwidth=58, stretch=False, anchor="e")
        self.mod_results_tree.heading("loaders", text="加载器", anchor="w")
        self.mod_results_tree.column("loaders", width=122, minwidth=80, stretch=False, anchor="w")
        msb = ttk.Scrollbar(lwrap, orient="vertical", command=self.mod_results_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.mod_results_tree.configure(yscrollcommand=msb.set)
        self.mod_results_tree.pack(side="left", fill="both", expand=True)
        msb.pack(side="right", fill="y")
        bbar = tk.Frame(lcard, bg=C["panel"])
        bbar.grid(row=2, column=0, sticky="ew", padx=12, pady=(0, 10))
        self.btn_mod_batch = self.make_button(bbar, "同时下载选中的多个 MOD（各自取最新兼容版）",
                                              self._on_mod_batch_download, kind="accent",
                                              font_size=9, padx=8, pady=5)
        self.btn_mod_batch.pack(fill="x")
        self._register_action_btn(self.btn_mod_batch)

        # ---- 右：项目详情与版本（内容可滚动，底部保存/下载按钮固定显示） ----
        rcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        rcard.grid(row=0, column=1, sticky="nsew")
        rcard.grid_rowconfigure(0, weight=1)
        rcard.grid_columnconfigure(0, weight=1)

        mod_wrap, inner, _mod_canvas = self._make_scroll_panel(rcard, C["panel"], width=460)
        mod_wrap.grid(row=0, column=0, sticky="nsew", padx=(12, 4), pady=(10, 0))

        head = tk.Frame(inner, bg=C["panel"])
        head.pack(fill="x")
        self.mod_icon_box = tk.Frame(head, bg=C["panel2"], width=56, height=56,
                                     highlightthickness=1, highlightbackground=C["border"])
        self.mod_icon_box.pack(side="left")
        self.mod_icon_box.pack_propagate(False)
        self.mod_icon_lbl = tk.Label(self.mod_icon_box, text="MOD", font=(FONT_FAMILY, 10, "bold"),
                                     fg=C["dim"], bg=C["panel2"])
        self.mod_icon_lbl.pack(fill="both", expand=True)
        hinfo = tk.Frame(head, bg=C["panel"])
        hinfo.pack(side="left", fill="x", expand=True, padx=(10, 0))
        self.mod_title_lbl = tk.Label(hinfo, text="请选择左侧搜索结果", font=(FONT_FAMILY, 13, "bold"),
                                      fg=C["text"], bg=C["panel"], anchor="w", justify="left", wraplength=360)
        self.mod_title_lbl.pack(fill="x", anchor="w")
        self.mod_meta_lbl = tk.Label(hinfo, text="", font=(FONT_FAMILY, 8), fg=C["muted"],
                                     bg=C["panel"], anchor="w")
        self.mod_meta_lbl.pack(fill="x", anchor="w", pady=(2, 0))
        self.mod_desc_lbl = tk.Label(inner, text="搜索并选择一个 MOD 后，这里会显示可用版本列表。",
                                     font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"], anchor="w",
                                     justify="left", wraplength=440, height=2)
        self.mod_desc_lbl.pack(fill="x", pady=(8, 4))

        vrow = tk.Frame(inner, bg=C["panel"])
        vrow.pack(fill="x", pady=(4, 3))
        tk.Label(vrow, text="可用版本", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(side="left")
        self.mod_version_filter_lbl = tk.Label(vrow, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"])
        self.mod_version_filter_lbl.pack(side="right")

        vbox = tk.Frame(inner, bg=C["panel2"])
        vbox.pack(fill="both", expand=True)
        self.mod_versions_tree = ttk.Treeview(vbox, columns=("loader", "size", "type", "date"),
                                              show="tree headings", style="Dark.Treeview",
                                              selectmode="browse", height=3)
        self.mod_versions_tree.heading("#0", text="版本号", anchor="w")
        self.mod_versions_tree.column("#0", width=155, minwidth=100, stretch=True, anchor="w")
        self.mod_versions_tree.heading("loader", text="加载器", anchor="w")
        self.mod_versions_tree.column("loader", width=78, minwidth=60, stretch=False, anchor="w")
        self.mod_versions_tree.heading("size", text="大小", anchor="e")
        self.mod_versions_tree.column("size", width=68, minwidth=56, stretch=False, anchor="e")
        self.mod_versions_tree.heading("type", text="类型", anchor="w")
        self.mod_versions_tree.column("type", width=54, minwidth=46, stretch=False, anchor="w")
        self.mod_versions_tree.heading("date", text="发布日期", anchor="w")
        self.mod_versions_tree.column("date", width=82, minwidth=72, stretch=False, anchor="w")
        vsb = ttk.Scrollbar(vbox, orient="vertical", command=self.mod_versions_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.mod_versions_tree.configure(yscrollcommand=vsb.set)
        self.mod_versions_tree.pack(side="left", fill="both", expand=True)
        vsb.pack(side="right", fill="y")

        self.lbl_mod_version_hint = tk.Label(inner, text="", font=(FONT_FAMILY, 8), fg=C["dim"],
                                             bg=C["panel"], anchor="w", justify="left", wraplength=440)
        self.lbl_mod_version_hint.pack(fill="x", pady=(4, 0))
        inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]

        mod_footer = tk.Frame(rcard, bg=C["panel"])
        mod_footer.grid(row=1, column=0, sticky="ew", padx=14, pady=(8, 10))
        dest_row = tk.Frame(mod_footer, bg=C["panel"])
        dest_row.pack(fill="x")
        tk.Label(dest_row, text="MOD 总库", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.mod_dir_entry = ui_entry(dest_row, self.mod_dir_var, width=1)
        self.mod_dir_entry.pack(side="left", fill="x", expand=True, padx=(6, 6), ipady=4)
        btn_browse = self.make_button(dest_row, "浏览…", lambda: self._ask_dir(self.mod_dir_var, "选择 MOD 总库目录"),
                                      font_size=9, padx=8, pady=3)
        btn_browse.pack(side="left")

        orow = tk.Frame(mod_footer, bg=C["panel"])
        orow.pack(fill="x", pady=(8, 0))
        ttk.Checkbutton(orow, text="自动下载必需前置依赖", variable=self.mod_auto_deps_var,
                        style="Card.TCheckbutton").pack(side="left")
        self.btn_mod_download = self.make_button(orow, "下载选中版本", self._on_mod_download,
                                                 kind="accent", font_size=10, padx=14, pady=6)
        self.btn_mod_download.pack(side="right")
        self._register_action_btn(self.btn_mod_download)

    # ------------------------------------------------------------------ 整合包下载（Modrinth .mrpack）
    def _build_modpack_tab(self) -> None:
        tab = self.tab_modpack
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(1, weight=1)

        scard = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        scard.grid(row=0, column=0, sticky="ew", pady=(0, 10))
        sin = tk.Frame(scard, bg=C["panel"])
        sin.pack(fill="x", padx=14, pady=10)
        r1 = tk.Frame(sin, bg=C["panel"])
        r1.pack(fill="x")
        tk.Label(r1, text="关键词", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.modpack_query_entry = ui_entry(r1, self.modpack_query_var, width=22)
        self.modpack_query_entry.pack(side="left", padx=(6, 10), ipady=4)
        tk.Label(r1, text="游戏版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.modpack_gv_cb = ui_combo(r1, self.modpack_gv_var, ["全部"], width=9, state="normal")
        self.modpack_gv_cb.pack(side="left", padx=(6, 10))
        tk.Label(r1, text="加载器", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.modpack_loader_cb = ui_combo(r1, self.modpack_loader_var, MOD_LOADERS, width=8)
        self.modpack_loader_cb.pack(side="left", padx=(6, 10))
        tk.Label(r1, text="排序", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.modpack_sort_cb = ui_combo(r1, self.modpack_sort_var, list(MOD_SORTS.keys()), width=8)
        self.modpack_sort_cb.pack(side="left", padx=(6, 10))
        self.btn_modpack_search = self.make_button(r1, "搜索整合包", self._on_modpack_search, kind="accent",
                                                   font_size=10, padx=16, pady=5)
        self.btn_modpack_search.pack(side="right")
        tk.Label(sin, text="数据来源：Modrinth 整合包（.mrpack）  ·  支持 Fabric / Forge / NeoForge / Quilt  ·  下载后保存到下方目录，可在 PCL2 / HMCL / Prism 等支持 .mrpack 的启动器中导入",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(anchor="w", pady=(7, 0))

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=1, column=0, sticky="nsew")
        body.grid_columnconfigure(0, weight=11, uniform="mpcol")
        body.grid_columnconfigure(1, weight=13, uniform="mpcol")
        body.grid_rowconfigure(0, weight=1)

        # 左：整合包搜索结果
        lcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        lcard.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lcard.grid_rowconfigure(1, weight=1)
        lcard.grid_columnconfigure(0, weight=1)
        lhead = tk.Frame(lcard, bg=C["panel"])
        lhead.grid(row=0, column=0, sticky="ew", padx=12, pady=(10, 6))
        tk.Label(lhead, text="整合包搜索结果", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(side="left")
        self.lbl_modpack_count = tk.Label(lhead, text="输入关键词或直接点击搜索", font=(FONT_FAMILY, 9),
                                          fg=C["muted"], bg=C["panel"])
        self.lbl_modpack_count.pack(side="right")
        lwrap = tk.Frame(lcard, bg=C["panel"])
        lwrap.grid(row=1, column=0, sticky="nsew", padx=(12, 0), pady=(0, 6))
        self.modpack_results_tree = ttk.Treeview(lwrap, columns=("desc", "downloads", "loaders"),
                                                 show="tree headings", style="Dark.Treeview",
                                                 selectmode="browse", height=10)
        self.modpack_results_tree.heading("#0", text="整合包名称", anchor="w")
        self.modpack_results_tree.column("#0", width=170, minwidth=110, stretch=False, anchor="w")
        self.modpack_results_tree.heading("desc", text="简介", anchor="w")
        self.modpack_results_tree.column("desc", width=170, minwidth=80, stretch=True, anchor="w")
        self.modpack_results_tree.heading("downloads", text="下载量", anchor="e")
        self.modpack_results_tree.column("downloads", width=66, minwidth=58, stretch=False, anchor="e")
        self.modpack_results_tree.heading("loaders", text="加载器", anchor="w")
        self.modpack_results_tree.column("loaders", width=118, minwidth=80, stretch=False, anchor="w")
        msb = ttk.Scrollbar(lwrap, orient="vertical", command=self.modpack_results_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.modpack_results_tree.configure(yscrollcommand=msb.set)
        self.modpack_results_tree.pack(side="left", fill="both", expand=True)
        msb.pack(side="right", fill="y")
        mbar = tk.Frame(lcard, bg=C["panel"])
        mbar.grid(row=2, column=0, sticky="ew", padx=12, pady=(0, 10))
        self.make_button(mbar, "打开整合包保存目录", self._on_modpack_open_dir, font_size=9, padx=8, pady=5).pack(fill="x")

        # 右：整合包详情与版本
        rcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        rcard.grid(row=0, column=1, sticky="nsew")
        rcard.grid_rowconfigure(0, weight=1)
        rcard.grid_columnconfigure(0, weight=1)
        mp_wrap, inner, _mp_canvas = self._make_scroll_panel(rcard, C["panel"], width=460)
        mp_wrap.grid(row=0, column=0, sticky="nsew", padx=(12, 4), pady=(10, 0))
        self.modpack_title_lbl = tk.Label(inner, text="请选择左侧整合包", font=(FONT_FAMILY, 13, "bold"),
                                          fg=C["text"], bg=C["panel"], anchor="w", justify="left", wraplength=430)
        self.modpack_title_lbl.pack(fill="x", anchor="w")
        self.modpack_meta_lbl = tk.Label(inner, text="", font=(FONT_FAMILY, 8), fg=C["muted"],
                                         bg=C["panel"], anchor="w")
        self.modpack_meta_lbl.pack(fill="x", anchor="w", pady=(2, 0))
        self.modpack_desc_lbl = tk.Label(inner, text="搜索并选择一个整合包后，这里会显示可用版本列表。",
                                         font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"], anchor="w",
                                         justify="left", wraplength=430, height=3)
        self.modpack_desc_lbl.pack(fill="x", pady=(8, 4))
        vrow = tk.Frame(inner, bg=C["panel"])
        vrow.pack(fill="x", pady=(4, 3))
        tk.Label(vrow, text="可用整合包版本（.mrpack）", font=(FONT_FAMILY, 9, "bold"), fg=C["muted"],
                 bg=C["panel"]).pack(side="left")
        self.modpack_version_filter_lbl = tk.Label(vrow, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"])
        self.modpack_version_filter_lbl.pack(side="right")
        vbox = tk.Frame(inner, bg=C["panel2"])
        vbox.pack(fill="both", expand=True)
        self.modpack_versions_tree = ttk.Treeview(vbox, columns=("loader", "size", "type", "date"),
                                                  show="tree headings", style="Dark.Treeview",
                                                  selectmode="browse", height=8)
        self.modpack_versions_tree.heading("#0", text="版本号", anchor="w")
        self.modpack_versions_tree.column("#0", width=150, minwidth=100, stretch=True, anchor="w")
        self.modpack_versions_tree.heading("loader", text="加载器", anchor="w")
        self.modpack_versions_tree.column("loader", width=78, minwidth=60, stretch=False, anchor="w")
        self.modpack_versions_tree.heading("size", text="大小", anchor="e")
        self.modpack_versions_tree.column("size", width=68, minwidth=56, stretch=False, anchor="e")
        self.modpack_versions_tree.heading("type", text="类型", anchor="w")
        self.modpack_versions_tree.column("type", width=54, minwidth=46, stretch=False, anchor="w")
        self.modpack_versions_tree.heading("date", text="发布日期", anchor="w")
        self.modpack_versions_tree.column("date", width=82, minwidth=72, stretch=False, anchor="w")
        vpsb = ttk.Scrollbar(vbox, orient="vertical", command=self.modpack_versions_tree.yview,
                             style="Dark.Vertical.TScrollbar")
        self.modpack_versions_tree.configure(yscrollcommand=vpsb.set)
        self.modpack_versions_tree.pack(side="left", fill="both", expand=True)
        vpsb.pack(side="right", fill="y")
        self.lbl_modpack_version_hint = tk.Label(inner, text="", font=(FONT_FAMILY, 8), fg=C["dim"],
                                                 bg=C["panel"], anchor="w", justify="left", wraplength=430)
        self.lbl_modpack_version_hint.pack(fill="x", pady=(4, 0))
        try:
            inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]
        except Exception:
            pass

        mp_footer = tk.Frame(rcard, bg=C["panel"])
        mp_footer.grid(row=1, column=0, sticky="ew", padx=14, pady=(8, 10))
        dest_row = tk.Frame(mp_footer, bg=C["panel"])
        dest_row.pack(fill="x")
        tk.Label(dest_row, text="保存目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.modpack_dir_entry = ui_entry(dest_row, self.modpack_dir_var, width=1)
        self.modpack_dir_entry.pack(side="left", fill="x", expand=True, padx=(6, 6), ipady=4)
        self.make_button(dest_row, "浏览…", lambda: self._ask_dir(self.modpack_dir_var, "选择整合包保存目录"),
                         font_size=9, padx=8, pady=3).pack(side="left")
        orow = tk.Frame(mp_footer, bg=C["panel"])
        orow.pack(fill="x", pady=(8, 0))
        tk.Label(orow, text="下载完成后是 .mrpack 整合包文件，可直接导入支持该格式的启动器。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(side="left")
        self.btn_modpack_download = self.make_button(orow, "下载选中整合包", self._on_modpack_download,
                                                     kind="accent", font_size=10, padx=14, pady=6)
        self.btn_modpack_download.pack(side="right")
        self._register_action_btn(self.btn_modpack_download)

    # ------------------------------------------------------------------ 事件绑定
    def _bind_events(self) -> None:
        self.nb.bind("<<NotebookTabChanged>>", self._on_tab_changed)
        self.home_dir_cb.bind("<<ComboboxSelected>>", lambda e: self._on_home_dir_selected())
        self.home_dir_cb.bind("<Return>", lambda e: self._on_home_dir_selected())
        self.home_java_cb.bind("<<ComboboxSelected>>", lambda e: self._on_home_java_changed())
        self.home_versions_tree.bind("<<TreeviewSelect>>", self._on_home_version_select)
        self.home_versions_tree.bind("<Double-1>", lambda e: self._on_home_launch())
        self.loader_kind_cb.bind("<<ComboboxSelected>>", lambda e: self._on_loader_kind_changed())
        self.loader_versions_tree.bind("<<TreeviewSelect>>", self._on_loader_version_select)
        self.loader_versions_tree.bind("<Double-1>", lambda e: self._on_loader_install())

        self.mc_source_cb.bind("<<ComboboxSelected>>", lambda e: self._on_mc_source_changed())
        self.mc_type_cb.bind("<<ComboboxSelected>>", lambda e: self._populate_mc_versions())
        self.mc_search_entry.bind("<KeyRelease>", self._on_mc_search_key)
        self.mc_tree.bind("<<TreeviewSelect>>", self._on_mc_tree_select)

        self.java_feature_cb.bind("<<ComboboxSelected>>", lambda e: self._on_java_selection_changed())
        self.java_arch_cb.bind("<<ComboboxSelected>>", lambda e: self._on_java_selection_changed())
        self.java_source_cb.bind("<<ComboboxSelected>>", lambda e: self._on_java_source_changed())
        self.java_extract_var.trace_add("write", lambda *a: self._update_java_btn_text())

        self.mod_results_tree.bind("<<TreeviewSelect>>", self._on_mod_results_select)
        self.mod_versions_tree.bind("<<TreeviewSelect>>", lambda e: self._on_mod_version_select())
        self.mod_gv_cb.bind("<<ComboboxSelected>>", lambda e: self._on_mod_filter_changed())
        self.mod_loader_cb.bind("<<ComboboxSelected>>", lambda e: self._on_mod_filter_changed())
        self.mod_query_entry.bind("<Return>", self._on_mod_search)
        self.mod_gv_cb.bind("<Return>", self._on_mod_search)
        self.modpack_results_tree.bind("<<TreeviewSelect>>", self._on_modpack_results_select)
        self.modpack_versions_tree.bind("<<TreeviewSelect>>", lambda e: self._on_modpack_version_select())
        self.modpack_gv_cb.bind("<<ComboboxSelected>>", lambda e: self._on_modpack_filter_changed())
        self.modpack_loader_cb.bind("<<ComboboxSelected>>", lambda e: self._on_modpack_filter_changed())
        self.modpack_query_entry.bind("<Return>", self._on_modpack_search)
        self.modpack_gv_cb.bind("<Return>", self._on_modpack_search)
        self.plugin_installed_tree.bind("<<TreeviewSelect>>", self._on_plugin_select)
        self.plugin_installed_tree.bind("<Double-1>", lambda e: self._on_plugin_toggle())
        self.plugin_builtin_tree.bind("<<TreeviewSelect>>", self._on_plugin_builtin_select)
        self.plugin_builtin_tree.bind("<Double-1>", lambda e: self._on_plugin_builtin_install())
        self.plugin_results_tree.bind("<<TreeviewSelect>>", self._on_plugin_result_select)
        self.plugin_version_cb.bind("<<ComboboxSelected>>", lambda e: self._on_plugin_version_combo_changed())
        self.plugin_query_entry.bind("<Return>", self._on_plugin_search)
        try:
            self.smod_query_entry.bind("<Return>", self._on_smod_search)
        except Exception:
            pass
        self.plugin_gv_cb.bind("<<ComboboxSelected>>", lambda e: self._on_plugin_online_filter_changed())
        self.plugin_sort_cb.bind("<<ComboboxSelected>>", lambda e: self._on_plugin_online_filter_changed())
        self.plugin_right_nb.bind("<<NotebookTabChanged>>", lambda e: self._on_plugin_right_tab_changed())

    # ------------------------------------------------------------------ 队列与日志/进度
    def _poll_queue(self) -> None:
        try:
            while True:
                try:
                    evt = self.queue.get_nowait()
                except queue.Empty:
                    break
                try:
                    self._handle_event(evt)
                except Exception:
                    traceback.print_exc()
        finally:
            self.root.after(60, self._poll_queue)

    def _handle_event(self, evt: tuple) -> None:
        kind = evt[0]
        if kind == "log":
            self._append_log(evt[1], evt[2])
        elif kind == "progress":
            self._apply_progress(evt[1] if len(evt) > 1 else None)
        elif kind == "done":
            self._handle_done(evt[1])
        elif kind == "mc_manifest":
            self._handle_mc_manifest(evt[1])
        elif kind == "mc_detail":
            self._handle_mc_detail(evt[1])
        elif kind == "java_releases":
            self._handle_java_releases(evt[1])
        elif kind == "java_meta":
            self._handle_java_meta(evt[1])
        elif kind == "mod_search":
            self._handle_mod_search(evt[1])
        elif kind == "mod_versions":
            self._handle_mod_versions(evt[1])
        elif kind == "modpack_search":
            self._handle_modpack_search(evt[1])
        elif kind == "modpack_versions":
            self._handle_modpack_versions(evt[1])
        elif kind == "mod_icon":
            self._handle_mod_icon(evt[1])
        elif kind == "mod_list_icon":
            self._handle_mod_list_icon(evt[1])
        elif kind == "launch_progress":
            data = evt[1] if len(evt) > 1 and isinstance(evt[1], dict) else {}
            if self.launch_dialog is not None:
                self.launch_dialog.set_progress(data.get("pct", 0), data.get("text"))
        elif kind == "launch_result":
            self._handle_launch_result(evt[1])
        elif kind == "home_java":
            self._handle_home_java(evt[1])
        elif kind == "loader_versions":
            self._handle_loader_versions(evt[1])
        elif kind == "loader_result":
            self._handle_loader_result(evt[1])
        elif kind == "ms_event":
            self._handle_ms_event(evt[1])
        elif kind == "mod_translation":
            self._handle_mod_translation(evt[1])
        elif kind == "modlib_changed":
            self._refresh_modlib()
        elif kind == "modlib_clear":
            self._modlib_clear_done(evt[1])
        elif kind == "skin_official_result":
            self._handle_official_skin_result(evt[1])
        elif kind == "skin_error":
            self._append_log("ERROR", evt[1])
        elif kind == "launch_diag_done":
            self._handle_launch_diag_event(evt[1])
        elif kind == "lan_diag":
            self._handle_lan_diag(evt[1])
        elif kind == "server_console":
            self._handle_server_console(evt[1])
        elif kind == "server_install_progress":
            self._handle_server_install_progress(evt[1])
        elif kind == "server_install_done":
            self._handle_server_install_done(evt[1])
        elif kind == "server_state":
            self._handle_server_state(evt[1])
        elif kind == "server_start_error":
            self._handle_server_start_error(evt[1])
        elif kind == "plugin_search":
            self._handle_plugin_search(evt[1])
        elif kind == "plugin_versions":
            self._handle_plugin_versions(evt[1])
        elif kind == "plugin_refresh":
            self._handle_plugin_refresh_event()
        elif kind == "smod_search":
            self._handle_smod_search(evt[1])
        elif kind == "smod_versions":
            self._handle_smod_versions(evt[1])
        elif kind == "plugin_github_update":
            self._handle_plugin_github_result(evt[1])
        elif kind == "plugin_github_auto":
            self._handle_plugin_github_result(evt[1])

    def _append_log(self, level: str, msg: str) -> None:
        ts = time.strftime("%H:%M:%S")
        prefix = {"INFO": "•", "OK": "✔", "WARN": "!", "ERROR": "✘", "STEP": "▶", "DIM": "·"}.get(level, "•")
        line = f"[{ts}] {prefix} {msg}\n"
        try:
            self.log_text.configure(state="normal")
            self.log_text.insert("end", line, level if level in ("INFO", "OK", "WARN", "ERROR", "STEP", "DIM") else "INFO")
            if int(self.log_text.index("end-1c").split(".")[0]) > 1500:
                self.log_text.delete("1.0", "400.0")
            self.log_text.see("end")
            self.log_text.configure(state="disabled")
        except Exception:
            pass

    def _clear_log(self) -> None:
        try:
            self.log_text.configure(state="normal")
            self.log_text.delete("1.0", "end")
            self.log_text.configure(state="disabled")
            self._append_log("INFO", "日志已清空")
        except Exception:
            pass

    def _apply_progress(self, task_id: Any = None) -> None:
        snaps: List[Dict[str, Any]] = []
        active_n = 0
        for info in list(self.active_tasks.values()):
            snap = info.get("progress")
            if snap:
                snaps.append(snap)
                if int(snap.get("total") or 0) > 0 or int(snap.get("files_total") or 0) > 0:
                    active_n += 1
        if not snaps:
            return
        done = sum(int(x.get("done") or 0) for x in snaps)
        total = sum(int(x.get("total") or 0) for x in snaps)
        fd = sum(int(x.get("files_done") or 0) for x in snaps)
        ft = sum(int(x.get("files_total") or 0) for x in snaps)
        if total > 0:
            pct = min(100.0, max(0.0, done * 100.0 / total))
        elif ft > 0:
            pct = min(100.0, max(0.0, fd * 100.0 / ft))
        else:
            pct = 0.0
        now = time.time()
        try:
            self.pb.configure(value=pct)
            self.lbl_percent.configure(text=f"{pct:.1f}%")
        except Exception:
            pass
        dt = now - self._speed_time
        if dt >= 0.5:
            inst = (done - self._speed_bytes) / dt
            if inst >= 0:
                self._speed = inst if self._speed <= 0 else self._speed * 0.5 + inst * 0.5
            self._speed_time = now
            self._speed_bytes = done
        parts = []
        n_tasks = len(self.active_tasks)
        if n_tasks > 1:
            parts.append(f"同时 {n_tasks} 个任务（{active_n or n_tasks} 个下载中）")
        if ft:
            parts.append(f"文件 {fd:,}/{ft:,}")
        if total:
            parts.append(f"{fmt_bytes(done)} / {fmt_bytes(total)}")
        if self._speed > 1024:
            parts.append(f"{fmt_bytes(int(self._speed))}/s")
        if n_tasks == 1:
            for snap in reversed(snaps):
                if snap.get("status"):
                    parts.append(str(snap["status"]))
                    break
        elif snaps:
            st = [str(x.get("status") or "").strip() for x in snaps if x.get("status")]
            st = [x for x in st if x]
            if st:
                parts.append(st[-1])
        try:
            self.lbl_status.configure(text="  ·  ".join(parts) if parts else "就绪")
        except Exception:
            pass

    # ------------------------------------------------------------------ 任务控制
    def _start_task(self, title: str, fn: Callable[[TaskContext], TaskResult]) -> None:
        if self._cancelling:
            if not self.no_popup:
                messagebox.showinfo("提示", "正在取消任务，请等待取消完成后再开始新任务。", parent=self.root)
            return
        if len(self.active_tasks) >= MAX_CONCURRENT_TASKS:
            msg = f"同时运行的任务已达上限（{MAX_CONCURRENT_TASKS} 个），请等待部分任务完成，或点击「取消任务」。"
            if not self.no_popup:
                messagebox.showinfo("提示", msg, parent=self.root)
            return
        if not self.active_tasks:
            self.cancel_event = threading.Event()
            self._speed = 0.0
            self._speed_time = time.time()
            self._speed_bytes = 0
            self.pb.configure(mode="determinate", value=0)
            self.lbl_percent.configure(text="0.0%")
        self._task_seq += 1
        task_id = self._task_seq
        self.active_tasks[task_id] = {"title": title, "progress": {}, "ctx": None}
        self.busy = True
        self._set_busy_ui(True)
        n_running = len(self.active_tasks)
        status_tail = f"（同时 {n_running} 个任务）" if n_running > 1 else ""
        self.lbl_status.configure(text=f"{title}：准备中…{status_tail}")
        self._append_log("STEP", f"===== 开始：{title} =====")
        cancel_event = self.cancel_event

        def emit_for_task(evt: tuple) -> None:
            kind = evt[0]
            if kind == "log":
                self.queue.put(("log", evt[1], f"[{title}] {evt[2]}"))
            elif kind == "progress":
                info = self.active_tasks.get(task_id)
                if info is not None:
                    info["progress"] = evt[1]
                self.queue.put(("progress", task_id))

        ctx = TaskContext(emit_for_task, cancel_event)
        self.active_tasks[task_id]["ctx"] = ctx

        def runner() -> None:
            res = {"name": title, "task_id": task_id, "ok": True, "cancelled": False,
                   "warning": False, "summary": ""}
            try:
                out = fn(ctx)
                if isinstance(out, TaskResult):
                    res["summary"] = out.summary
                    res["warning"] = out.warning
                elif out:
                    res["summary"] = str(out)
                else:
                    res["summary"] = f"{title} 完成"
            except TaskCancelled:
                res["cancelled"] = True
                res["ok"] = False
                res["summary"] = "任务已取消"
            except Exception as e:
                res["ok"] = False
                res["summary"] = f"{title} 失败：{friendly_error(e)}"
                self.queue.put(("log", "ERROR", f"[{title}] 异常：{friendly_error(e)}"))
                for line in traceback.format_exc().strip().splitlines()[-3:]:
                    self.queue.put(("log", "DIM", line.strip()))
            self.queue.put(("done", res))

        threading.Thread(target=runner, name=f"pymc-task-{task_id}", daemon=True).start()

    def _handle_done(self, res: Dict[str, Any]) -> None:
        task_id = res.get("task_id")
        self.active_tasks.pop(task_id, None)
        remaining = len(self.active_tasks)
        self.busy = remaining > 0
        if not self.busy:
            self._cancelling = False
            self._set_busy_ui(False)
        name = res.get("name") or "任务"
        summary = res.get("summary") or "任务结束"
        if res.get("cancelled"):
            self._append_log("WARN", f"[{name}] 任务已取消")
            if remaining > 0:
                self._apply_progress(None)
                return
            self.lbl_status.configure(text="任务已取消")
            self.lbl_percent.configure(text="0.0%")
            self.pb.configure(value=0)
            return
        if res.get("ok"):
            level = "WARN" if res.get("warning") else "OK"
            self._append_log(level, f"[{name}] {summary}")
            if remaining > 0:
                self._apply_progress(None)
                self.lbl_status.configure(
                    text=f"[{name}] 完成 · 还有 {remaining} 个任务进行中 · {self.lbl_status.cget('text')}")
                return
            self.lbl_status.configure(text=summary if len(summary) <= 130 else summary[:127] + "…")
            self.lbl_percent.configure(text="100.0%")
            self.pb.configure(value=100)
            if not self.no_popup:
                if res.get("warning"):
                    messagebox.showwarning("完成（有警告）", summary, parent=self.root)
                else:
                    messagebox.showinfo("完成", summary, parent=self.root)
        else:
            self._append_log("ERROR", f"[{name}] {summary}")
            if remaining > 0:
                self._apply_progress(None)
                if not self.no_popup:
                    messagebox.showerror("任务失败", summary, parent=self.root)
                return
            self.lbl_status.configure(text=summary if len(summary) <= 130 else summary[:127] + "…")
            self.pb.configure(value=0)
            if not self.no_popup:
                messagebox.showerror("任务失败", summary, parent=self.root)

    def _on_cancel(self) -> None:
        if not self.active_tasks:
            return
        self._cancelling = True
        self.cancel_event.set()
        self.btn_cancel.configure(state="disabled", fg=C["dim"], bg=C["panel"], cursor="arrow")
        n = len(self.active_tasks)
        self.lbl_status.configure(text=f"正在取消全部 {n} 个任务…（等待当前文件中断）")
        self._append_log("WARN", f"用户请求取消任务（共 {n} 个）…")

    # ------------------------------------------------------------------ 路径工具
    def _ask_dir(self, var: tk.StringVar, title: str) -> None:
        cur = var.get().strip()
        init = cur if cur and Path(cur).exists() else str(APP_HOME_DIR)
        chosen = filedialog.askdirectory(title=title, initialdir=init, parent=self.root)
        if chosen:
            var.set(str(Path(chosen)))

    def _browse_mc_dir(self) -> None:
        self._ask_dir(self.mc_dir_var, "选择 .minecraft 游戏目录")

    def _browse_java_exe(self) -> None:
        cur = self.launch_java_var.get().strip()
        init = str(Path(cur).parent) if cur and Path(cur).parent.exists() else str(APP_HOME_DIR)
        chosen = filedialog.askopenfilename(
            title="选择 java.exe（留空则自动查找）", initialdir=init, parent=self.root,
            filetypes=[("java.exe", "java.exe"), ("Java 可执行文件", "java*.*"), ("所有文件", "*.*")])
        if chosen:
            self.launch_java_var.set(str(Path(chosen)))

    def _open_current_dir(self) -> None:
        try:
            idx = self.nb.index(self.nb.select())
        except Exception:
            idx = 0
        if idx == 0:
            p = Path(self.mc_dir_var.get().strip() or str(DEFAULT_MC_DIR))
        elif idx == 1:
            p = Path(self.java_dir_var.get().strip() or str(DEFAULT_JAVA_DIR))
        else:
            p = Path(self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR))
        try:
            p.mkdir(parents=True, exist_ok=True)
            if hasattr(os, "startfile"):
                os.startfile(str(p))  # type: ignore[attr-defined]
            else:
                webbrowser.open(p.as_uri())
        except Exception as e:
            self._append_log("ERROR", f"无法打开目录：{friendly_error(e)}")

    # ------------------------------------------------------------------ 启动
    def _startup(self) -> None:
        self._append_log("STEP", f"欢迎使用 {APP_NAME} v{APP_VERSION}")
        engine = "requests（已安装，bat 自动补齐生效）" if USE_REQUESTS else "内置 urllib（未安装 requests，仍可正常下载）"
        self._append_log("INFO", f"网络引擎：{engine}")
        self._append_log("DIM", f"默认下载根目录：{DEFAULT_BASE_DIR}")
        self._append_log("DIM", "已打开启动页")
        if v15 is not None:
            self._append_log("DIM", f"运行平台：{v15.platform_label()} {local_os_arch()} · Java API：{v15.java_api_label()} · 包格式：{v15.jdk_format_label()}")
        self._apply_topmost()
        self._refresh_home_dir_choices()
        self._refresh_home_versions()
        self._refresh_home_java()
        self._refresh_modlib()
        self._refresh_skin_lists()
        self._update_home_account_ui()
        try:
            self._refresh_server_ip_choices()
            self._refresh_server_versions()
            self._refresh_server_java_choices()
            self._update_server_ui()
            self._update_lan_admin_state()
        except Exception:
            pass
        self._reload_mc_manifest()
        threading.Thread(target=self._java_releases_worker, daemon=True).start()
        # v1.5.8.0：启动器打开时自动开启局域网共享服务端（可在「局域网」页关闭）
        try:
            if bool(self.lan_auto_start_var.get()) and lan is not None and not os.environ.get("PYMC_NO_LAN_AUTOSTART"):
                self.root.after(1100, self._auto_start_lan)
        except Exception:
            pass
        # 打开启动器时 20% 概率播放《雨爱（司凤版）》人声前的前奏
        try:
            self.root.after(650, lambda: self._maybe_play_random_music("yuwai_intro", "music_launcher_chance_var"))
        except Exception:
            pass

    # ------------------------------------------------------------------ Minecraft
    def _mc_source_key(self) -> str:
        return MC_SOURCE_KEYS.get(self.mc_source_var.get(), "auto")

    def _on_mc_source_changed(self) -> None:
        self._append_log("INFO", f"Minecraft 下载源已切换为：{self.mc_source_var.get()}")
        self._reload_mc_manifest()

    def _reload_mc_manifest(self) -> None:
        src = self._mc_source_key()
        self.lbl_mc_count.configure(text="正在获取版本列表…")
        threading.Thread(target=self._mc_manifest_worker, args=(src,), daemon=True).start()

    def _on_mc_refresh(self) -> None:
        self._append_log("STEP", f"正在刷新 Minecraft 版本列表（{MC_SOURCE_CN.get(self._mc_source_key(), '')}）…")
        self._reload_mc_manifest()

    def _mc_manifest_worker(self, src: str) -> None:
        ctx = TaskContext(self.queue.put, threading.Event())
        try:
            data = fetch_mc_manifest(src, ctx=ctx)
            self.queue.put(("mc_manifest", {"source": src, "data": data, "error": None}))
        except Exception as e:
            self.queue.put(("mc_manifest", {"source": src, "data": None, "error": friendly_error(e)}))

    def _handle_mc_manifest(self, evt: Dict[str, Any]) -> None:
        if evt.get("source") != self._mc_source_key():
            return
        if not evt.get("data"):
            self.lbl_mc_count.configure(text="版本列表获取失败")
            self.lbl_mc_latest.configure(text="获取失败，可点击「刷新版本列表」重试")
            self._append_log("ERROR", f"获取 Minecraft 版本列表失败：{evt.get('error')}")
            return
        manifest = evt["data"]
        self.mc_manifest = manifest
        self.mc_manifest_map = {}
        for v in manifest.get("versions") or []:
            if isinstance(v, dict) and v.get("id"):
                self.mc_manifest_map[v["id"]] = v
        latest = manifest.get("latest") or {}
        self.lbl_mc_latest.configure(text=f"最新正式版 {latest.get('release', '?')}  ·  最新快照 {latest.get('snapshot', '?')}")
        self._append_log("OK", f"Minecraft 版本列表已加载：共 {len(self.mc_manifest_map)} 个版本（最新正式版 {latest.get('release', '?')}）")
        self._update_mod_gv_choices(latest.get("release"))
        self._update_modpack_gv_choices(latest.get("release"))
        self._update_loader_mc_choices(latest.get("release"))
        self._populate_mc_versions()
        self._refresh_server_versions()

    def _update_mod_gv_choices(self, latest_release: Optional[str]) -> None:
        releases: List[str] = []
        for v in (self.mc_manifest or {}).get("versions") or []:
            if isinstance(v, dict) and v.get("type") == "release" and v.get("id"):
                releases.append(str(v["id"]))
        values = ["全部"] + releases
        try:
            self.mod_gv_cb["values"] = values
        except Exception:
            pass
        cur = self.mod_gv_var.get().strip()
        if not cur:
            self.mod_gv_var.set(latest_release or "全部")

    def _update_modpack_gv_choices(self, latest_release: Optional[str]) -> None:
        releases: List[str] = []
        for v in (self.mc_manifest or {}).get("versions") or []:
            if isinstance(v, dict) and v.get("type") == "release" and v.get("id"):
                releases.append(str(v["id"]))
        values = ["全部"] + releases
        try:
            self.modpack_gv_cb["values"] = values
        except Exception:
            pass
        cur = self.modpack_gv_var.get().strip()
        if not cur:
            self.modpack_gv_var.set(latest_release or "全部")

    def _populate_mc_versions(self) -> None:
        self._mc_search_job = None
        try:
            self.mc_tree.delete(*self.mc_tree.get_children())
        except Exception:
            return
        if not self.mc_manifest:
            return
        q = self.mc_search_var.get().strip().lower()
        type_filter = self.mc_type_var.get()
        want = {"全部类型": None, "正式版": "release", "快照": "snapshot", "远古版本": ("old_beta", "old_alpha")}.get(type_filter)
        count = 0
        for v in self.mc_manifest.get("versions") or []:
            if not isinstance(v, dict):
                continue
            vid = str(v.get("id") or "")
            if not vid:
                continue
            vtype = v.get("type") or ""
            if q and q not in vid.lower():
                continue
            if want:
                if isinstance(want, tuple):
                    if vtype not in want:
                        continue
                elif vtype != want:
                    continue
                pass
            label = MC_TYPE_CN.get(vtype, vtype or "未知")
            date = str(v.get("releaseTime") or "").replace("T", " ")[:16]
            try:
                self.mc_tree.insert("", "end", iid=vid, text=vid, values=(label, date))
                count += 1
            except Exception:
                pass
        if count:
            self.lbl_mc_count.configure(text=f"共 {count} 个版本")
        else:
            self.lbl_mc_count.configure(text="没有匹配的版本")
        children = self.mc_tree.get_children()
        if self.mc_current_vid and self.mc_current_vid in children:
            self.mc_tree.selection_set(self.mc_current_vid)
            self.mc_tree.see(self.mc_current_vid)
        elif self.mc_current_vid:
            self._clear_mc_detail()

    def _clear_mc_detail(self) -> None:
        self.mc_current_vid = None
        try:
            self.mc_detail_name.configure(text="请选择版本", fg=C["text"])
            self.mc_detail_sub.configure(text="在左侧列表中选择一个 Minecraft 版本")
            self.mc_detail_info.configure(text="")
        except Exception:
            pass

    def _on_mc_search_key(self, _e=None) -> None:
        if self._mc_search_job is not None:
            try:
                self.root.after_cancel(self._mc_search_job)
            except Exception:
                pass
        self._mc_search_job = self.root.after(260, self._populate_mc_versions)

    def _on_mc_pick_latest(self) -> None:
        if not self.mc_manifest:
            self._append_log("WARN", "版本列表尚未加载完成，请稍候再试。")
            return
        rel = (self.mc_manifest.get("latest") or {}).get("release")
        if not rel:
            return
        children = self.mc_tree.get_children()
        if rel not in children:
            self.mc_search_var.set("")
            self.mc_type_var.set(MC_TYPE_FILTERS[0])
            self._populate_mc_versions()
        try:
            self.mc_tree.selection_set(rel)
            self.mc_tree.see(rel)
            self.mc_tree.focus(rel)
        except Exception:
            pass

    def _on_mc_tree_select(self, _e=None) -> None:
        sel = self.mc_tree.selection()
        if not sel:
            return
        vid = sel[0]
        self._request_mc_detail(vid)

    def _request_mc_detail(self, vid: str) -> None:
        entry = self.mc_manifest_map.get(vid)
        if not entry:
            return
        self.mc_current_vid = vid
        cached = self.mc_detail_cache.get(vid)
        if cached:
            self._show_mc_detail(vid, cached)
            return
        try:
            self.mc_detail_name.configure(text=vid, fg=C["text"])
            self.mc_detail_sub.configure(text="正在读取版本详情…")
            self.mc_detail_info.configure(text="")
        except Exception:
            pass
        threading.Thread(target=self._mc_detail_worker, args=(vid, entry.get("url"), self._mc_source_key()),
                         daemon=True).start()

    def _mc_detail_worker(self, vid: str, url: Optional[str], source: str) -> None:
        try:
            if not url:
                raise DownloadError("该版本缺少 JSON 地址")
            vj = fetch_json(mc_candidates(url, source), timeout=25)
            if not isinstance(vj, dict):
                raise DownloadError("版本 JSON 格式异常")
            detail = summarize_mc_version(vj)
            self.mc_detail_cache[vid] = detail
            self.queue.put(("mc_detail", {"vid": vid, "data": detail, "error": None}))
        except Exception as e:
            self.queue.put(("mc_detail", {"vid": vid, "data": None, "error": friendly_error(e)}))

    def _handle_mc_detail(self, evt: Dict[str, Any]) -> None:
        if evt.get("vid") != self.mc_current_vid:
            return
        if evt.get("data"):
            self._show_mc_detail(evt["vid"], evt["data"])
        else:
            try:
                self.mc_detail_sub.configure(text=f"详情读取失败：{evt.get('error')}（仍可直接尝试下载）")
            except Exception:
                pass

    def _show_mc_detail(self, vid: str, d: Dict[str, Any]) -> None:
        self.mc_current_vid = vid
        type_cn = MC_TYPE_CN.get(d.get("type") or "", d.get("type") or "未知")
        jv = d.get("java")
        java_txt = f"Java {jv}" if jv else "未知（旧版本通常为 Java 8）"
        client_txt = fmt_bytes(d.get("client_size"))
        asset_txt = fmt_bytes(d.get("asset_total")) if d.get("asset_total") is not None else "未知"
        lines = [
            f"所需 Java：{java_txt}    客户端：{client_txt}",
            f"依赖库：{d.get('lib_count', 0)} 个（约 {fmt_bytes(d.get('lib_size'))}）",
            f"资源文件：约 {asset_txt}" + ("" if d.get("has_server") else "    · 该版本无官方服务端"),
        ]
        try:
            self.mc_detail_name.configure(text=vid, fg=C["text"])
            self.mc_detail_sub.configure(text=f"发布时间：{d.get('release') or '未知'}  ·  类型：{type_cn}")
            self.mc_detail_info.configure(text="\n".join(lines))
        except Exception:
            pass

    def _on_mc_download(self) -> None:
        vid = self.mc_current_vid
        if not vid or vid not in self.mc_manifest_map:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在左侧版本列表中选择一个 Minecraft 版本。", parent=self.root)
            self._append_log("WARN", "尚未选择 Minecraft 版本。")
            return
        opts = {
            "want_client": bool(self.mc_chk_client.get()),
            "want_libs": bool(self.mc_chk_libs.get()),
            "want_assets": bool(self.mc_chk_assets.get()),
            "want_server": bool(self.mc_chk_server.get()),
        }
        if not any(opts.values()):
            if not self.no_popup:
                messagebox.showwarning("提示", "请至少勾选一项下载内容。", parent=self.root)
            return
        dest = self.mc_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请填写游戏目录。", parent=self.root)
            return
        entry = self.mc_manifest_map[vid]
        source = self._mc_source_key()

        def task(ctx: TaskContext) -> TaskResult:
            return run_mc_task(ctx, vid, entry, source, Path(dest), **opts)

        self._start_task(f"Minecraft {vid} 下载", task)

    def _on_mc_launch(self) -> None:
        if self._launching:
            self._append_log("WARN", "正在准备启动游戏，请稍候…")
            return
        dest = self.mc_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先填写游戏目录。", parent=self.root)
            return
        vid = self.mc_current_vid
        installed = list_installed_mc_versions(dest)
        if not vid or vid not in installed:
            if installed:
                vid = installed[0]
                self._append_log("INFO", f"当前未选中已下载版本，自动选择最近下载的版本：{vid}")
            else:
                msg = "还没有已下载的 Minecraft 版本。请先在左侧选择版本，点击「开始下载所选版本」（至少勾选客户端、依赖库、资源文件）。"
                if not self.no_popup:
                    messagebox.showwarning("提示", msg, parent=self.root)
                self._append_log("WARN", msg)
                return
        player = self.launch_player_var.get().strip() or "Player"
        auth_profile = self.account_profile if isinstance(self.account_profile, dict) and self.account_profile.get("access_token") else None
        if auth_profile and auth_profile.get("name"):
            player = str(auth_profile.get("name"))
        mem_text = self.launch_mem_var.get().strip() or "2048"
        try:
            mem = int(mem_text)
        except (TypeError, ValueError):
            if not self.no_popup:
                messagebox.showwarning("提示", "最大内存请输入整数（MB），例如 2048。", parent=self.root)
            return
        if mem < 256 or mem > 65536:
            if not self.no_popup:
                messagebox.showwarning("提示", "最大内存范围：256 ~ 65536 MB（例如 2048）。", parent=self.root)
            return
        java_exe = self.launch_java_var.get().strip()
        java_dirs = []
        jd = self.java_dir_var.get().strip()
        if jd:
            java_dirs.append(jd)
        self._launching = True
        mode_txt = "正版（微软）" if auth_profile else "离线模式"
        self._append_log("STEP", f"准备启动 Minecraft {vid}（{mode_txt}，玩家 {player}，最大内存 {mem} MB）…")
        try:
            if self.launch_dialog is not None:
                try:
                    self.launch_dialog.close()
                except Exception:
                    pass
            self.launch_dialog = LaunchProgressDialog(self.root, vid)
        except Exception:
            self.launch_dialog = None

        launch_source = self._mc_source_key()
        do_auto_fill = bool(self.launch_auto_fill_var.get())
        wait_timeout = float(self._settings_int("launch_wait_timeout_var", 180, 30, 600))
        do_diag = bool(self.launch_diag_var.get())
        do_conflict = bool(self.mod_auto_conflict_var.get())
        do_skin_auto = bool(self.skin_use_local_var.get())
        skin_path_obj = self._get_selected_skin_path() if do_skin_auto else None
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        play_game_sound = False
        if v15 is not None and bool(self.music_enabled_var.get()):
            play_game_sound = v15.roll_chance(self._settings_int("music_game_chance_var", 10, 0, 100))
            sound_vol = self._settings_int("music_volume_var", 65, 0, 100) / 100.0

        def worker() -> None:
            plan: Optional[Dict[str, Any]] = None

            def report(pct: float, text: str) -> None:
                self.queue.put(("launch_progress", {"pct": pct, "text": text}))
            try:
                report(3, "正在准备启动环境…")
                # 1) 同步统一 MOD 库中当前版本启用的 MOD
                if v15 is not None and Path(lib_root).is_dir():
                    try:
                        loc_loader = str(detect_installed_version_info(dest, vid).get("loader") or "原版")
                        stats = v15.sync_mod_library_to_game(lib_root, dest, vid, loc_loader if loc_loader != "原版" else "common")
                        if stats.get("enabled") or stats.get("removed"):
                            self.queue.put(("log", "INFO", f"MOD 库同步：Minecraft {vid} 启用 {stats.get('enabled')} 个 MOD"
                                                           + (f"，清理 {len(stats.get('removed') or [])} 个已停用 MOD" if stats.get("removed") else "")))
                        if stats.get("skipped_loader"):
                            self.queue.put(("log", "WARN", "以下 MOD 与当前加载器不匹配已跳过：" + "、".join(str(x) for x in stats["skipped_loader"])))
                    except Exception as e:
                        self.queue.put(("log", "WARN", f"MOD 库同步失败（继续启动）：{friendly_error(e)}"))
                # 2) 自动补齐缺失文件
                if do_auto_fill:
                    filled = auto_complete_mc_files(dest, vid, source=launch_source, progress_cb=report)
                    if filled > 0:
                        self.queue.put(("log", "INFO", f"启动前已自动补齐 {filled} 个缺失文件"))
                else:
                    self.queue.put(("log", "INFO", "已在设置中关闭启动前自动补齐，跳过文件检查。"))
                # 3) 可选：自动检测 MOD 冲突
                if do_conflict and v15 is not None:
                    try:
                        loc_loader = str(detect_installed_version_info(dest, vid).get("loader") or "原版")
                        issues = v15.scan_mods_folder_for_conflicts(Path(dest) / "mods", vid, loc_loader)
                        if issues:
                            self.queue.put(("log", "WARN", f"启动前 MOD 冲突检测发现 {len(issues)} 个问题："))
                            for it in issues[:8]:
                                self.queue.put(("log", "WARN", f"  [{it.get('title')}] {it.get('detail')} → {it.get('solution')}"))
                        else:
                            self.queue.put(("log", "INFO", "启动前 MOD 冲突检测：未发现明显冲突。"))
                    except Exception:
                        pass
                # 4) 启动前修改 MC 配置：语言强制简体中文；自动装载大号皮肤资源包（正版 / 离线都生效）
                if v15 is not None:
                    try:
                        cfg_info = v15.configure_mc_launch_config(dest, skin_path_obj if do_skin_auto else None,
                                                                  language="zh_cn", enable_skin_pack=do_skin_auto)
                        msg = "启动前已把游戏语言设为简体中文（lang:zh_cn）"
                        if cfg_info.get("regenerated"):
                            msg += f"，并自动装载大号皮肤资源包：{Path(str(cfg_info.get('resource_pack') or '')).name}"
                        elif cfg_info.get("skin_pack_enabled"):
                            msg += "，并自动启用皮肤资源包"
                        else:
                            msg += "（未启用自动皮肤资源包）"
                        self.queue.put(("log", "INFO", msg))
                    except Exception as e:
                        self.queue.put(("log", "WARN", f"启动前修改 MC 配置失败（继续启动）：{friendly_error(e)}"))

                def build_report(pct: float, text: str) -> None:
                    try:
                        mapped = 74.0 + (max(8.0, min(86.0, float(pct))) - 8.0) * (94.0 - 74.0) / 78.0
                    except Exception:
                        mapped = 80.0
                    report(mapped, text)

                plan = build_minecraft_launch(dest, vid, player_name=player, java_exe=java_exe or None,
                                              max_mem_mb=mem, java_dirs=java_dirs, progress_cb=build_report,
                                              auth_profile=auth_profile)
                report(95, "正在启动游戏进程…")
                proc = start_minecraft_game(plan, no_window=True)
                if play_game_sound and v15 is not None:
                    try:
                        v15.play_random_music("ussr_stinger", APP_HOME_DIR, SCRIPT_DIR, volume=sound_vol)
                        self.queue.put(("log", "INFO", "随机音乐触发（10%）：苏联国歌·破音开场「喷」"))
                    except Exception:
                        pass
                report(96, "游戏进程已启动，正在等待 Minecraft 窗口出现…")
                win_ok, win_err = wait_for_minecraft_window(proc, timeout=wait_timeout, progress_cb=report)
                if not win_ok:
                    rc = None
                    mm = re.search(r"退出码\s*(-?\d+)", str(win_err or ""))
                    if mm:
                        try:
                            rc = int(mm.group(1))
                        except Exception:
                            rc = None
                    diag = None
                    if v15 is not None and do_diag:
                        try:
                            diag = v15.diagnose_launch_failure(dest, vid, error_text=str(win_err), exit_code=rc, plan=plan)
                        except Exception:
                            diag = None
                    self.queue.put(("launch_result", {"ok": False, "vid": vid, "error": friendly_error(DownloadError(win_err)),
                                                      "diag": diag, "plan": plan}))
                    return
                self.queue.put(("launch_result", {"ok": True, "vid": vid, "pid": proc.pid,
                                                  "plan": plan, "error": None}))
            except Exception as e:
                diag = None
                if v15 is not None and do_diag:
                    try:
                        diag = v15.diagnose_launch_failure(dest, vid, error_text=str(e), plan=plan)
                    except Exception:
                        diag = None
                self.queue.put(("launch_result", {"ok": False, "vid": vid, "error": friendly_error(e), "diag": diag, "plan": plan}))

        threading.Thread(target=worker, name="pymc-launch", daemon=True).start()

    def _handle_launch_result(self, evt: Dict[str, Any]) -> None:
        self._launching = False
        dialog = self.launch_dialog
        if evt.get("ok"):
            plan = evt.get("plan") or {}
            for w in plan.get("warnings") or []:
                self._append_log("WARN", w)
            summary = format_launch_plan(plan).replace("已启动", "启动成功")
            pid = evt.get("pid")
            self._append_log("OK", f"{summary} · 进程 PID {pid}")
            self.lbl_status.configure(text=f"{summary} · PID {pid}")

            def _after_success() -> None:
                self.launch_dialog = None
                if not self.no_popup:
                    log_path = Path(plan.get("game_dir") or "") / "logs" / "pythonmc_launch.log"
                    messagebox.showinfo("游戏已启动",
                                        f"{summary}\n\n登录方式：{plan.get('auth_mode') or '离线模式'}\n游戏进程 PID：{pid}\n日志输出：{log_path}\n\nMinecraft 窗口已经成功出现。",
                                        parent=self.root)
            if dialog is not None:
                dialog.finish("启动成功，Minecraft 窗口已出现！", _after_success)
            else:
                _after_success()
        else:
            if dialog is not None:
                try:
                    dialog.close()
                except Exception:
                    pass
                self.launch_dialog = None
            diag = evt.get("diag") if isinstance(evt.get("diag"), dict) else None
            msg = f"启动 Minecraft {evt.get('vid') or ''} 失败：{evt.get('error')}"
            if diag:
                msg += f"\n原因：{diag.get('reason')}"
            self._append_log("ERROR", msg)
            if diag:
                self._append_log("WARN", "失败分析：" + str(diag.get("summary") or ""))
                for i, sol in enumerate(diag.get("solutions") or [], 1):
                    self._append_log("INFO", f"解决方法 {i}：{sol}")
                if diag.get("report_path"):
                    self._append_log("DIM", f"完整诊断报告已保存：{diag.get('report_path')}")
            self.lbl_status.configure(text=msg if len(msg) <= 130 else msg[:127] + "…")
            if not self.no_popup:
                if diag and v15 is not None:
                    detail = v15.format_diagnosis(diag)
                    if len(detail) > 3200:
                        detail = detail[:3200] + "\n…（完整内容见日志 / 诊断报告）"
                    messagebox.showerror("启动失败 · 原因分析与解决方法", detail, parent=self.root)
                else:
                    messagebox.showerror("启动失败", msg, parent=self.root)

    # ------------------------------------------------------------------ Java
    def _java_arch_value(self) -> str:
        return JAVA_ARCH_KEYS.get(self.java_arch_var.get(), "x64")

    def _java_source_value(self) -> str:
        return JAVA_SOURCE_KEYS.get(self.java_source_var.get(), "auto")

    def _java_feature_value(self) -> Optional[int]:
        label = self.java_feature_var.get().strip()
        f = getattr(self, "java_feature_map", {}).get(label)
        if f:
            return int(f)
        m = re.search(r"Java\s*(\d+)", label)
        if m:
            return int(m.group(1))
        return None

    def _java_releases_worker(self) -> None:
        try:
            rel = fetch_adoptium_releases()
            self.queue.put(("java_releases", {"data": rel, "error": None}))
        except Exception as e:
            self.queue.put(("java_releases", {"data": None, "error": friendly_error(e)}))

    def _handle_java_releases(self, evt: Dict[str, Any]) -> None:
        rel = evt.get("data")
        if not rel:
            self._append_log("WARN", f"获取 Adoptium 版本列表失败：{evt.get('error')}，已使用内置列表（Java 25 / 21 / 17 / 11 / 8）")
            rel = {"available_lts_releases": [8, 11, 17, 21, 25], "most_recent_lts": 25, "most_recent_feature_release": None}
        self._populate_java_features(rel)

    def _populate_java_features(self, rel: Dict[str, Any]) -> None:
        lts: List[int] = []
        for x in rel.get("available_lts_releases") or []:
            try:
                lts.append(int(x))
            except (TypeError, ValueError):
                pass
        lts = sorted(set(lts), reverse=True) or [25, 21, 17, 11, 8]
        try:
            most_lts = int(rel.get("most_recent_lts") or lts[0])
        except (TypeError, ValueError):
            most_lts = lts[0]
        most_feat_raw = rel.get("most_recent_feature_release")

        labels: List[str] = []
        self.java_feature_map = {}

        def add(feature: int, tag: str) -> None:
            lbl = f"Java {feature}（{tag}）"
            labels.append(lbl)
            self.java_feature_map[lbl] = feature

        if most_feat_raw is not None:
            try:
                mf = int(most_feat_raw)
                if mf not in lts:
                    add(mf, "最新功能版")
            except (TypeError, ValueError):
                pass
        for f in lts:
            add(f, "LTS · 最新 LTS" if f == most_lts else "LTS")
        if not labels:
            add(most_lts, "LTS")

        try:
            self.java_feature_cb["values"] = labels
        except Exception:
            pass
        saved = self.cfg.get("java_feature")
        pick: Optional[str] = None
        try:
            saved_int = int(saved) if saved is not None else None
        except (TypeError, ValueError):
            saved_int = None
        if saved_int is not None:
            for lbl, f in self.java_feature_map.items():
                if f == saved_int:
                    pick = lbl
                    break
        if pick is None:
            for lbl, f in self.java_feature_map.items():
                if f == most_lts:
                    pick = lbl
                    break
        if pick is None:
            pick = labels[0]
        self.java_feature_var.set(pick)
        self._request_java_meta()

    def _on_java_selection_changed(self) -> None:
        self._request_java_meta()

    def _on_java_source_changed(self) -> None:
        if self.java_meta_current is not None and self._java_meta_key == (self.java_meta_current.get("feature"), self.java_meta_current.get("arch")):
            self._render_java_meta(self.java_meta_current)
        else:
            self._request_java_meta()

    def _request_java_meta(self) -> None:
        feature = self._java_feature_value()
        if not feature:
            return
        arch = self._java_arch_value()
        key = (feature, arch)
        self._java_meta_key = key
        self.java_meta_current = None
        cached = self.java_meta_cache.get(key)
        if cached:
            self.java_meta_current = cached
            self._render_java_meta(cached)
            return
        try:
            self.java_info.configure(text=f"正在读取 Java {feature}（{arch}）的包信息…")
            self.btn_java_download.configure(text=f"下载 Java {feature}")
        except Exception:
            pass
        threading.Thread(target=self._java_meta_worker, args=(feature, arch), daemon=True).start()

    def _java_meta_worker(self, feature: int, arch: str) -> None:
        try:
            meta = fetch_java_package(feature, arch, os_name=local_os_name())
            self.queue.put(("java_meta", {"key": (feature, arch), "data": meta, "error": None}))
        except Exception as e:
            self.queue.put(("java_meta", {"key": (feature, arch), "data": None, "error": friendly_error(e)}))

    def _handle_java_meta(self, evt: Dict[str, Any]) -> None:
        if evt.get("key") != self._java_meta_key:
            return
        if not evt.get("data"):
            feature, arch = evt.get("key") or (0, "")
            try:
                self.java_info.configure(
                    text=f"未能获取 Java {feature}（{arch}）的包信息：{evt.get('error')}\n提示：可更换 Java 版本 / 架构，或直接点击下载重试。")
            except Exception:
                pass
            return
        meta = evt["data"]
        self.java_meta_cache[evt["key"]] = meta
        self.java_meta_current = meta
        self._render_java_meta(meta)

    def _render_java_meta(self, meta: Optional[Dict[str, Any]]) -> None:
        if not meta:
            return
        src = self._java_source_value()
        urls = java_download_urls(meta, src)
        order = "  →  ".join("清华 TUNA 镜像" if "tuna.tsinghua" in u else "Adoptium 官方（GitHub）" for u in urls)
        checksum = meta.get("checksum") or ""
        plat_line = ""
        if v15 is not None:
            plat_line = f"平台：{v15.platform_label(meta.get('os_name'))}  ·  Java API：{v15.java_api_label()}  ·  包格式：{v15.jdk_format_label(meta.get('os_name'))}"
        lines = [
            f"文件名：{meta.get('name')}",
            f"版本：{meta.get('release_name') or meta.get('semver') or meta.get('feature')}    大小：{fmt_bytes(meta.get('size'))}",
            plat_line,
            f"下载顺序：{order}",
        ]
        lines = [x for x in lines if x]
        if checksum:
            lines.append(f"SHA-256：{checksum[:24]}…{checksum[-8:]}（下载完成后自动校验）")
        try:
            self.java_info.configure(text="\n".join(lines))
        except Exception:
            pass
        self._update_java_btn_text()

    def _update_java_btn_text(self) -> None:
        try:
            feat = self._java_feature_value()
            if not feat:
                self.btn_java_download.configure(text="下载 Java")
            elif self.java_extract_var.get():
                self.btn_java_download.configure(text=f"下载并解压 Java {feat}")
            else:
                self.btn_java_download.configure(text=f"下载 Java {feat} 压缩包")
        except Exception:
            pass

    def _on_java_download(self) -> None:
        feature = self._java_feature_value()
        if not feature:
            if not self.no_popup:
                messagebox.showwarning("提示", "Java 版本列表尚未加载完成，请稍候。", parent=self.root)
            return
        arch = self._java_arch_value()
        source = self._java_source_value()
        dest = self.java_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请选择 Java 保存目录。", parent=self.root)
            return
        auto_extract = bool(self.java_extract_var.get())

        def task(ctx: TaskContext) -> TaskResult:
            return run_java_task(ctx, feature, arch, source, Path(dest), auto_extract, os_name=local_os_name())

        self._start_task(f"Java {feature} 下载", task)

    # ------------------------------------------------------------------ MOD
    def _on_mod_search(self, _e=None) -> None:
        q = self.mod_query_var.get().strip()
        gv = self.mod_gv_var.get().strip()
        loader = self.mod_loader_var.get().strip()
        sort = MOD_SORTS.get(self.mod_sort_var.get(), "relevance")
        self.mod_search_token += 1
        token = self.mod_search_token
        self.lbl_mod_count.configure(text="搜索中…")
        self._append_log("STEP", f"搜索 MOD：关键词「{q or '（空）'}」 游戏版本「{gv or '全部'}」 加载器「{loader or '全部'}」 排序「{self.mod_sort_var.get()}」")
        threading.Thread(target=self._mod_search_worker, args=(token, q, gv, loader, sort), daemon=True).start()

    def _mod_search_worker(self, token: int, q: str, gv: str, loader: str, sort: str) -> None:
        try:
            res = modrinth_search(q, gv, loader, sort, limit=30)
            self.queue.put(("mod_search", {"token": token, "data": res, "error": None, "q": q}))
        except Exception as e:
            self.queue.put(("mod_search", {"token": token, "data": None, "error": friendly_error(e), "q": q}))

    def _handle_mod_search(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.mod_search_token:
            return
        try:
            self.mod_results_tree.delete(*self.mod_results_tree.get_children())
        except Exception:
            pass
        self.mod_hits = {}
        self.mod_row_icons = {}
        if self.mod_default_icon is None:
            try:
                self.mod_default_icon = make_block_icon(self.root, 1)
            except Exception:
                self.mod_default_icon = None
        if not evt.get("data"):
            self.lbl_mod_count.configure(text="搜索失败")
            self._append_log("ERROR", f"MOD 搜索失败：{evt.get('error')}")
            self._reset_mod_detail()
            return
        res = evt["data"]
        hits = res.get("hits") or []
        icon_jobs: List[Tuple[str, Dict[str, Any]]] = []
        for i, h in enumerate(hits):
            if not isinstance(h, dict):
                continue
            iid = f"hit_{i}"
            self.mod_hits[iid] = h
            desc = str(h.get("description") or "").replace("\n", " ").strip()
            if len(desc) > 46:
                desc = desc[:45] + "…"
            cats = [str(x) for x in (h.get("categories") or [])]
            loaders = " / ".join([x for x in cats if x in ("fabric", "forge", "neoforge", "quilt", "datapack", "paper", "spigot")]) or "—"
            try:
                self.mod_results_tree.insert("", "end", iid=iid, text=str(h.get("title") or h.get("slug") or "?"),
                                             image=self.mod_default_icon if self.mod_default_icon is not None else "",
                                             values=(desc, fmt_count(h.get("downloads")), loaders))
            except Exception:
                pass
            if h.get("icon_url"):
                icon_jobs.append((iid, h))
        total = res.get("total_hits", len(hits))
        self.lbl_mod_count.configure(text=f"共 {total:,} 个结果（显示前 {len(hits)} 个）" if isinstance(total, int) else f"显示 {len(hits)} 个结果")
        self._append_log("OK", f"MOD 搜索完成：共 {total} 个匹配结果（列表图标自动加载，无需逐个预览）")
        token = self.mod_search_token
        if icon_jobs:
            self._start_mod_list_icons(token, icon_jobs)
        if v15 is not None and bool(self.mod_auto_translate_var.get()) and self.mod_hits:
            trans_rows = []
            for iid, h in list(self.mod_hits.items())[:20]:
                trans_rows.append((iid, str(h.get("title") or h.get("slug") or ""), str(h.get("description") or "")))
            if trans_rows:
                self._start_mod_translations(token, trans_rows)
        self._reset_mod_detail()
        if self.mod_hits:
            first = "hit_0"
            try:
                self.mod_results_tree.selection_set(first)
                self.mod_results_tree.focus(first)
                self._on_mod_results_select()
            except Exception:
                pass

    def _start_mod_list_icons(self, token: int, icon_jobs: List[Tuple[str, Dict[str, Any]]]) -> None:
        """后台并行下载搜索结果列表中每个 MOD 的图标。"""
        jobs_copy = list(icon_jobs)

        def worker() -> None:
            def fetch(item: Tuple[str, Dict[str, Any]]) -> None:
                iid, hit = item
                url = hit.get("icon_url")
                data = None
                try:
                    data = http_get_bytes(str(url), timeout=15, headers={"User-Agent": MODRINTH_UA})
                except Exception:
                    data = None
                if data:
                    pid = str(hit.get("project_id") or hit.get("slug") or "")
                    if pid:
                        self.mod_icon_cache[pid] = data
                self.queue.put(("mod_list_icon", {"token": token, "iid": iid, "data": data}))

            try:
                with ThreadPoolExecutor(max_workers=6, thread_name_prefix="mod-icon") as ex:
                    list(ex.map(fetch, jobs_copy))
            except Exception:
                pass

        threading.Thread(target=worker, name="mod-icons", daemon=True).start()

    def _handle_mod_list_icon(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.mod_search_token:
            return
        iid = evt.get("iid")
        data = evt.get("data")
        if not iid or not data or iid not in self.mod_hits:
            return
        img = make_mod_icon_photo(self.root, data, 20)
        if img is None:
            return
        try:
            self.mod_row_icons[iid] = img
            self.mod_results_tree.item(iid, image=img)
        except Exception:
            pass

    def _reset_mod_detail(self) -> None:
        self.mod_current_pid = None
        self.mod_current_project = None
        self.mod_versions_list = []
        self.mod_selected_version = None
        self.mod_versions_token += 1  # 使旧请求失效
        try:
            self.mod_versions_tree.delete(*self.mod_versions_tree.get_children())
            self.mod_icon_lbl.configure(image="", text="MOD")
            self.mod_icon_lbl.image = None
            self.mod_title_lbl.configure(text="请选择左侧搜索结果")
            self.mod_meta_lbl.configure(text="")
            self.mod_desc_lbl.configure(text="搜索并选择一个 MOD 后，这里会显示可用版本列表。")
            self.mod_version_filter_lbl.configure(text="")
            self.lbl_mod_version_hint.configure(text="")
        except Exception:
            pass

    def _on_mod_results_select(self, _e=None) -> None:
        sel = self.mod_results_tree.selection()
        if not sel:
            return
        hit = self.mod_hits.get(sel[0])
        if not hit:
            return
        pid = hit.get("project_id") or hit.get("slug")
        if not pid:
            return
        if pid == self.mod_current_pid and self.mod_current_project is hit:
            return
        self.mod_current_pid = pid
        self.mod_current_project = hit
        self.mod_versions_list = []
        self.mod_selected_version = None
        self.mod_versions_token += 1
        try:
            self.mod_versions_tree.delete(*self.mod_versions_tree.get_children())
            self.mod_icon_lbl.configure(image="", text="MOD")
            self.mod_icon_lbl.image = None
            zh_title = str(hit.get("_zh_title") or "").strip()
            orig_title = str(hit.get("title") or pid)
            self.mod_title_lbl.configure(text=(f"{orig_title}（{zh_title}）" if zh_title and zh_title != orig_title else orig_title))
            self.mod_meta_lbl.configure(
                text=f"作者：{hit.get('author') or '未知'}  ·  下载：{fmt_count(hit.get('downloads'))}  ·  关注：{fmt_count(hit.get('follows'))}")
            desc = str(hit.get("_zh_desc") or hit.get("description") or "").strip()
            orig_desc = str(hit.get("description") or "").strip()
            if hit.get("_zh_desc") and orig_desc and hit.get("_zh_desc") != orig_desc:
                desc = f"{hit.get('_zh_desc')}\n原文：{orig_desc}"
            self.mod_desc_lbl.configure(text=desc or "（暂无简介）")
            self.lbl_mod_version_hint.configure(text="正在获取可用版本列表…")
        except Exception:
            pass
        icon_url = hit.get("icon_url")
        cached_icon = self.mod_icon_cache.get(str(pid))
        if cached_icon:
            self._apply_mod_detail_icon(cached_icon)
        elif icon_url:
            threading.Thread(target=self._mod_icon_worker, args=(str(pid), icon_url), daemon=True).start()
        self._refresh_mod_versions()

    def _on_mod_filter_changed(self, _e=None) -> None:
        if self.mod_current_pid:
            self._refresh_mod_versions()

    def _refresh_mod_versions(self) -> None:
        pid = self.mod_current_pid
        if not pid:
            return
        gv = self.mod_gv_var.get().strip()
        loader = self.mod_loader_var.get().strip()
        self.mod_versions_token += 1
        token = self.mod_versions_token
        self.mod_versions_list = []
        self.mod_selected_version = None
        try:
            self.mod_versions_tree.delete(*self.mod_versions_tree.get_children())
            self.lbl_mod_version_hint.configure(text="正在获取可用版本列表…")
            self.mod_version_filter_lbl.configure(text=f"筛选：{gv or '全部'} · {loader or '全部'}")
        except Exception:
            pass
        threading.Thread(target=self._mod_versions_worker, args=(token, pid, gv, loader), daemon=True).start()

    def _mod_versions_worker(self, token: int, pid: str, gv: str, loader: str) -> None:
        try:
            versions = modrinth_versions(pid, gv, loader)
            self.queue.put(("mod_versions", {"token": token, "pid": pid, "data": versions, "error": None}))
        except Exception as e:
            self.queue.put(("mod_versions", {"token": token, "pid": pid, "data": None, "error": friendly_error(e)}))

    def _handle_mod_versions(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.mod_versions_token:
            return
        if evt.get("pid") != self.mod_current_pid:
            return
        try:
            self.mod_versions_tree.delete(*self.mod_versions_tree.get_children())
        except Exception:
            pass
        self.mod_versions_list = []
        self.mod_selected_version = None
        if evt.get("data") is None:
            try:
                self.lbl_mod_version_hint.configure(text=f"获取版本列表失败：{evt.get('error')}")
            except Exception:
                pass
            return
        versions = evt["data"]
        self.mod_versions_list = versions
        for i, v in enumerate(versions):
            if not isinstance(v, dict):
                continue
            try:
                f = primary_mod_file(v)
                size = fmt_bytes(f.get("size")) if f else "—"
            except Exception:
                size = "—"
            loaders = ", ".join(str(x) for x in (v.get("loaders") or [])) or "—"
            vtype = MOD_TYPE_CN.get(v.get("version_type") or "", v.get("version_type") or "—")
            date = str(v.get("date_published") or "")[:10]
            try:
                self.mod_versions_tree.insert("", "end", iid=f"v{i}",
                                              text=str(v.get("version_number") or v.get("name") or f"#{i}"),
                                              values=(loaders, size, vtype, date))
            except Exception:
                pass
        try:
            if not versions:
                self.lbl_mod_version_hint.configure(text="没有匹配当前筛选的版本：可把「游戏版本」或「加载器」改为「全部」后重试。")
            else:
                self.lbl_mod_version_hint.configure(text=f"共 {len(versions)} 个兼容版本，已默认选中最新版；可在列表中切换。")
                self.mod_versions_tree.selection_set("v0")
                self.mod_versions_tree.focus("v0")
                self._on_mod_version_select()
        except Exception:
            pass

    def _on_mod_version_select(self, _e=None) -> None:
        sel = self.mod_versions_tree.selection()
        if not sel:
            return
        s = str(sel[0])
        if not s.startswith("v"):
            return
        try:
            idx = int(s[1:])
        except ValueError:
            return
        if 0 <= idx < len(self.mod_versions_list):
            v = self.mod_versions_list[idx]
            self.mod_selected_version = v
            try:
                f = primary_mod_file(v)
                fname = str(f.get("filename") or "—")
                fsize = fmt_bytes(f.get("size"))
            except Exception:
                fname, fsize = "—", "—"
            deps = [d for d in (v.get("dependencies") or []) if isinstance(d, dict) and d.get("dependency_type") == "required"]
            try:
                self.lbl_mod_version_hint.configure(
                    text=f"已选：{v.get('version_number') or v.get('name')}  ·  {fname}（{fsize}）  ·  前置 {len(deps)} 个")
            except Exception:
                pass

    def _mod_icon_worker(self, pid: str, url: str) -> None:
        data = None
        try:
            data = http_get_bytes(url, timeout=15, headers={"User-Agent": MODRINTH_UA})
        except Exception:
            data = None
        if data:
            self.mod_icon_cache[str(pid)] = data
        self.queue.put(("mod_icon", {"pid": pid, "data": data}))

    def _apply_mod_detail_icon(self, data: bytes) -> None:
        img = make_mod_icon_photo(self.root, data, 52)
        if img is None:
            return
        try:
            self.mod_icon_lbl.configure(image=img, text="")
            self.mod_icon_lbl.image = img  # type: ignore[attr-defined]
        except Exception:
            pass

    def _handle_mod_icon(self, evt: Dict[str, Any]) -> None:
        if evt.get("pid") != self.mod_current_pid or not evt.get("data"):
            return
        self._apply_mod_detail_icon(evt["data"])

    def _on_mod_batch_download(self) -> None:
        sel = list(self.mod_results_tree.selection())
        if not sel:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在左侧搜索结果中选中一个或多个 MOD（按住 Ctrl 或 Shift 可多选）。",
                                       parent=self.root)
            self._append_log("WARN", "尚未选择要批量下载的 MOD。")
            return
        dest = self.mod_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请选择 MOD 保存目录。", parent=self.root)
            return
        hits: List[Dict[str, Any]] = []
        for iid in sel:
            h = self.mod_hits.get(iid)
            if h:
                hits.append(h)
        if not hits:
            return
        gv = self.mod_gv_var.get().strip()
        loader = self.mod_loader_var.get().strip()
        auto_deps = bool(self.mod_auto_deps_var.get())
        dest_dir = Path(dest)

        def task(ctx: TaskContext) -> TaskResult:
            picked: List[Dict[str, Any]] = []
            skipped: List[str] = []
            q_gv = "" if gv in ("", "全部") else gv
            q_ld = "" if loader in ("", "全部") else loader
            total = len(hits)
            for idx, h in enumerate(hits, 1):
                if ctx.cancelled():
                    raise TaskCancelled()
                pid = str(h.get("project_id") or h.get("slug") or "")
                title = str(h.get("title") or pid or "MOD")
                ctx.log(f"[{idx}/{total}] 查询「{title}」的最新兼容版本…", "INFO")
                ctx.set_status(f"查询版本 {idx}/{total}：{title}")
                try:
                    versions = modrinth_versions(pid, q_gv, q_ld, ctx=ctx)
                    if not versions and q_ld:
                        versions = modrinth_versions(pid, q_gv, "", ctx=ctx)
                        if versions:
                            ctx.log(f"「{title}」没有 {q_ld} 加载器版本，改用其它加载器的最新版本。", "WARN")
                except TaskCancelled:
                    raise
                except Exception as e:
                    ctx.log(f"「{title}」版本查询失败：{friendly_error(e)}", "WARN")
                    skipped.append(title)
                    continue
                versions = [v for v in (versions or []) if isinstance(v, dict)]
                if not versions:
                    ctx.log(f"「{title}」在当前筛选条件下没有可用版本，已跳过。", "WARN")
                    skipped.append(title)
                    continue
                picked.append({"title": title, "version": versions[0]})
            if not picked:
                raise DownloadError("选中的 MOD 都没有找到可用版本，请把「游戏版本」或「加载器」设为全部后重试。")
            res = run_mod_batch_task(ctx, picked, gv, loader, dest_dir, auto_deps, workers=self._download_workers(), library_root=dest_dir)
            self.queue.put(("modlib_changed", None))
            if skipped:
                return TaskResult(res.summary, warning=True)
            return res

        self._start_task(f"批量下载 {len(hits)} 个 MOD", task)

    def _on_mod_download(self) -> None:
        v = self.mod_selected_version
        if not v or not self.mod_current_pid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先搜索，并在右侧「可用版本」列表中选择一个版本。", parent=self.root)
            self._append_log("WARN", "尚未选择要下载的 MOD 版本。")
            return
        dest = self.mod_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请选择 MOD 保存目录。", parent=self.root)
            return
        gv = self.mod_gv_var.get().strip()
        loader = self.mod_loader_var.get().strip()
        auto_deps = bool(self.mod_auto_deps_var.get())
        title = str((self.mod_current_project or {}).get("title") or self.mod_current_pid)
        version = v

        def task(ctx: TaskContext) -> TaskResult:
            res = run_mod_task(ctx, version, gv, loader, Path(dest), auto_deps, title, library_root=dest, workers=self._download_workers())
            self.queue.put(("modlib_changed", None))
            return res

        self._start_task(f"MOD 下载：{title}", task)

    # ------------------------------------------------------------------ 整合包下载逻辑
    def _on_modpack_open_dir(self) -> None:
        dest = self.modpack_dir_var.get().strip()
        if not dest:
            return
        try:
            self._open_dir_path(dest)
        except Exception as e:
            self._append_log("ERROR", "无法打开整合包目录：" + friendly_error(e))

    def _on_modpack_search(self, _e=None) -> None:
        q = self.modpack_query_var.get().strip()
        gv = self.modpack_gv_var.get().strip() or "全部"
        loader = self.modpack_loader_var.get().strip() or "全部"
        sort = MOD_SORTS.get(self.modpack_sort_var.get(), "downloads")
        self.modpack_search_token += 1
        token = self.modpack_search_token
        try:
            self.lbl_modpack_count.configure(text="搜索中…")
        except Exception:
            pass
        self._append_log("STEP", "搜索整合包：关键词「%s」 游戏版本「%s」 加载器「%s」 排序「%s」" %
                         (q or "（空）", gv, loader, self.modpack_sort_var.get()))
        threading.Thread(target=self._modpack_search_worker, args=(token, q, gv, loader, sort),
                         name="pymc-modpack-search", daemon=True).start()

    def _modpack_search_worker(self, token: int, q: str, gv: str, loader: str, sort: str) -> None:
        try:
            res = modrinth_search(q, gv, loader, sort, limit=30, project_type="modpack")
            self.queue.put(("modpack_search", {"token": token, "data": res, "error": None, "q": q}))
        except Exception as e:
            self.queue.put(("modpack_search", {"token": token, "data": None, "error": friendly_error(e), "q": q}))

    def _handle_modpack_search(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.modpack_search_token:
            return
        try:
            self.modpack_results_tree.delete(*self.modpack_results_tree.get_children())
        except Exception:
            pass
        self.modpack_hits = {}
        if not evt.get("data"):
            try:
                self.lbl_modpack_count.configure(text="搜索失败")
            except Exception:
                pass
            self._append_log("ERROR", "整合包搜索失败：%s" % evt.get("error"))
            self._reset_modpack_detail()
            return
        res = evt["data"]
        hits = res.get("hits") or []
        for i, h in enumerate(hits):
            if not isinstance(h, dict):
                continue
            iid = "mp_%d" % i
            self.modpack_hits[iid] = h
            desc = str(h.get("description") or "").replace("\n", " ").strip()
            if len(desc) > 46:
                desc = desc[:45] + "…"
            cats = [str(x) for x in (h.get("categories") or [])]
            loaders = " / ".join([x for x in cats if x in ("fabric", "forge", "neoforge", "quilt")]) or "—"
            try:
                self.modpack_results_tree.insert("", "end", iid=iid, text=str(h.get("title") or h.get("slug") or "?"),
                                                 values=(desc, fmt_count(h.get("downloads")), loaders))
            except Exception:
                pass
        total = res.get("total_hits", len(hits))
        try:
            self.lbl_modpack_count.configure(
                text=("共 %s 个结果（显示前 %d 个）" % (format(total, ","), len(hits))) if isinstance(total, int)
                else ("显示 %d 个结果" % len(hits)))
        except Exception:
            pass
        self._append_log("OK", "整合包搜索完成：共 %s 个匹配结果" % total)
        self._reset_modpack_detail()
        if self.modpack_hits:
            first = "mp_0"
            try:
                self.modpack_results_tree.selection_set(first)
                self.modpack_results_tree.focus(first)
                self._on_modpack_results_select()
            except Exception:
                pass

    def _reset_modpack_detail(self) -> None:
        self.modpack_current_pid = None
        self.modpack_current_project = None
        self.modpack_versions_list = []
        self.modpack_selected_version = None
        self.modpack_versions_token += 1
        try:
            self.modpack_versions_tree.delete(*self.modpack_versions_tree.get_children())
            self.modpack_title_lbl.configure(text="请选择左侧整合包")
            self.modpack_meta_lbl.configure(text="")
            self.modpack_desc_lbl.configure(text="搜索并选择一个整合包后，这里会显示可用版本列表。")
            self.modpack_version_filter_lbl.configure(text="")
            self.lbl_modpack_version_hint.configure(text="")
        except Exception:
            pass

    def _on_modpack_results_select(self, _e=None) -> None:
        try:
            sel = self.modpack_results_tree.selection()
        except Exception:
            sel = ()
        if not sel:
            return
        hit = self.modpack_hits.get(sel[0])
        if not hit:
            return
        pid = str(hit.get("project_id") or hit.get("slug") or "")
        if not pid:
            return
        if pid == self.modpack_current_pid and self.modpack_current_project is hit:
            return
        self.modpack_current_pid = pid
        self.modpack_current_project = hit
        self.modpack_versions_list = []
        self.modpack_selected_version = None
        self.modpack_versions_token += 1
        try:
            self.modpack_versions_tree.delete(*self.modpack_versions_tree.get_children())
            self.modpack_title_lbl.configure(text=str(hit.get("title") or pid))
            self.modpack_meta_lbl.configure(
                text="作者：%s  ·  下载：%s  ·  关注：%s" %
                     (hit.get("author") or "未知", fmt_count(hit.get("downloads")), fmt_count(hit.get("follows"))))
            self.modpack_desc_lbl.configure(text=str(hit.get("description") or "（暂无简介）").strip())
            self.lbl_modpack_version_hint.configure(text="正在获取可用整合包版本…")
        except Exception:
            pass
        self._refresh_modpack_versions()

    def _on_modpack_filter_changed(self, _e=None) -> None:
        if self.modpack_current_pid:
            self._refresh_modpack_versions()

    def _refresh_modpack_versions(self) -> None:
        pid = self.modpack_current_pid
        if not pid:
            return
        gv = self.modpack_gv_var.get().strip()
        loader = self.modpack_loader_var.get().strip()
        self.modpack_versions_token += 1
        token = self.modpack_versions_token
        self.modpack_versions_list = []
        self.modpack_selected_version = None
        try:
            self.modpack_versions_tree.delete(*self.modpack_versions_tree.get_children())
            self.lbl_modpack_version_hint.configure(text="正在获取可用整合包版本…")
            self.modpack_version_filter_lbl.configure(text="筛选：%s · %s" % (gv or "全部", loader or "全部"))
        except Exception:
            pass
        threading.Thread(target=self._modpack_versions_worker, args=(token, pid, gv, loader),
                         name="pymc-modpack-versions", daemon=True).start()

    def _modpack_versions_worker(self, token: int, pid: str, gv: str, loader: str) -> None:
        try:
            versions = modrinth_versions(pid, gv, loader)
            self.queue.put(("modpack_versions", {"token": token, "pid": pid, "data": versions, "error": None}))
        except Exception as e:
            self.queue.put(("modpack_versions", {"token": token, "pid": pid, "data": None,
                                                 "error": friendly_error(e)}))

    def _handle_modpack_versions(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.modpack_versions_token:
            return
        if evt.get("pid") != self.modpack_current_pid:
            return
        try:
            self.modpack_versions_tree.delete(*self.modpack_versions_tree.get_children())
        except Exception:
            pass
        self.modpack_versions_list = []
        self.modpack_selected_version = None
        if evt.get("data") is None:
            try:
                self.lbl_modpack_version_hint.configure(text="获取整合包版本失败：%s" % evt.get("error"))
            except Exception:
                pass
            return
        versions = [v for v in (evt.get("data") or []) if isinstance(v, dict)]
        self.modpack_versions_list = versions
        for i, v in enumerate(versions):
            try:
                f = primary_mod_file(v)
                size = fmt_bytes(f.get("size")) if f else "—"
            except Exception:
                size = "—"
            loaders = ", ".join(str(x) for x in (v.get("loaders") or [])) or "—"
            vtype = MOD_TYPE_CN.get(v.get("version_type") or "", v.get("version_type") or "—")
            date = str(v.get("date_published") or "")[:10]
            try:
                self.modpack_versions_tree.insert("", "end", iid="mpv%d" % i,
                                                  text=str(v.get("version_number") or v.get("name") or ("#%d" % i)),
                                                  values=(loaders, size, vtype, date))
            except Exception:
                pass
        try:
            if not versions:
                self.lbl_modpack_version_hint.configure(text="没有匹配当前筛选的整合包版本：可把「游戏版本」或「加载器」改为「全部」后重试。")
            else:
                self.lbl_modpack_version_hint.configure(text="共 %d 个兼容版本，已默认选中最新版；可在列表中切换。" % len(versions))
                self.modpack_versions_tree.selection_set("mpv0")
                self.modpack_versions_tree.focus("mpv0")
                self._on_modpack_version_select()
        except Exception:
            pass

    def _on_modpack_version_select(self, _e=None) -> None:
        try:
            sel = self.modpack_versions_tree.selection()
        except Exception:
            sel = ()
        if not sel:
            return
        s = str(sel[0])
        if not s.startswith("mpv"):
            return
        try:
            idx = int(s[3:])
        except ValueError:
            return
        if 0 <= idx < len(self.modpack_versions_list):
            v = self.modpack_versions_list[idx]
            self.modpack_selected_version = v
            try:
                f = primary_mod_file(v)
                fname = str(f.get("filename") or "—")
                fsize = fmt_bytes(f.get("size"))
            except Exception:
                fname, fsize = "—", "—"
            try:
                self.lbl_modpack_version_hint.configure(
                    text="已选：%s  ·  %s（%s）" % (v.get("version_number") or v.get("name") or "?", fname, fsize))
            except Exception:
                pass

    def _on_modpack_download(self) -> None:
        v = self.modpack_selected_version
        if not v or not self.modpack_current_pid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先搜索，并在右侧「可用整合包版本」列表中选择一个版本。", parent=self.root)
            self._append_log("WARN", "尚未选择要下载的整合包版本。")
            return
        dest = self.modpack_dir_var.get().strip()
        if not dest:
            if not self.no_popup:
                messagebox.showwarning("提示", "请选择整合包保存目录。", parent=self.root)
            return
        try:
            f = primary_mod_file(v)
        except Exception as e:
            self._append_log("ERROR", "整合包文件信息无效：" + friendly_error(e))
            return
        urls = f.get("url")
        if not urls:
            if not self.no_popup:
                messagebox.showwarning("提示", "该整合包版本没有可下载的文件地址。", parent=self.root)
            return
        fname = str(f.get("filename") or ("%s.mrpack" % (self.modpack_current_pid or "modpack")))
        try:
            size = int(f.get("size") or 0)
        except Exception:
            size = 0
        hashes = f.get("hashes") or {}
        sha1 = hashes.get("sha1") if isinstance(hashes, dict) else None
        sha512 = hashes.get("sha512") if isinstance(hashes, dict) else None
        title = str((self.modpack_current_project or {}).get("title") or self.modpack_current_pid)
        ver_txt = str(v.get("version_number") or v.get("name") or "")
        dest_path = Path(dest) / fname
        if not fname.lower().endswith(".mrpack"):
            self._append_log("WARN", "该文件不是 .mrpack 后缀（%s），可能不是标准整合包，仍会尝试下载。" % fname)

        def task(ctx: TaskContext) -> TaskResult:
            ctx.set_totals(size, 1, "准备下载整合包：%s" % fname)
            ctx.log("下载整合包「%s」%s → %s" % (title, ver_txt, dest_path), "INFO")
            ctx.set_status("下载整合包：%s" % fname)
            status = download_file(urls if isinstance(urls, list) else [str(urls)], dest_path, ctx=ctx,
                                   size=size or None, sha1=sha1, sha512=sha512, label=fname,
                                   allow_skip=True, verify_existing=True, verbose=True)
            if status == "skipped":
                ctx.log("文件已存在且校验通过，跳过下载：%s" % dest_path, "INFO")
            ctx.set_status("整合包下载完成")
            return TaskResult("整合包已保存：%s（%s）· 可使用支持 .mrpack 的启动器导入"
                              % (dest_path, fmt_bytes(size if size else dest_path.stat().st_size)))

        self._start_task("下载整合包：%s" % title, task)

    # ------------------------------------------------------------------ 关闭
    # ------------------------------------------------------------------ 启动页逻辑
    def _select_tab(self, key: str) -> None:
        key = (key or "").strip().lower()
        sub_map = {"mc": getattr(self, "tab_mc", None),
                   "loader": getattr(self, "tab_loader", None),
                   "mod": getattr(self, "tab_mod", None),
                   "modpack": getattr(self, "tab_modpack", None),
                   "java": getattr(self, "tab_java", None)}
        if key in sub_map:
            try:
                self.nb.select(self.tab_download)
                if sub_map[key] is not None:
                    self.download_nb.select(sub_map[key])
            except Exception:
                pass
            return
        if key in ("lan", "server", "lan_share", "lan_settings", "plugins", "server_plugins"):
            try:
                self.nb.select(self.tab_lan)
                if key == "server":
                    self.lan_settings_nb.select(self.tab_server)
                elif key in ("plugins", "server_plugins"):
                    self.lan_settings_nb.select(self.tab_plugins)
                elif key == "lan":
                    self.lan_settings_nb.select(self.tab_lan_share)
                self._update_lan_admin_state()
                self._on_lan_settings_subtab_changed()
            except Exception:
                pass
            return
        if key in ("skin", "settings"):
            try:
                self.nb.select(self.tab_settings)
                if key == "skin":
                    self.settings_nb.select(self.tab_skin)
                else:
                    self.settings_nb.select(self.tab_settings_general)
                self._on_settings_subtab_changed()
            except Exception:
                pass
            return
        tab = {"home": getattr(self, "tab_home", None),
               "download": getattr(self, "tab_download", None),
               "modlib": getattr(self, "tab_modlib", None)}.get(key)
        if tab is not None:
            try:
                self.nb.select(tab)
            except Exception:
                pass

    def _collect_known_mc_dirs(self) -> List[str]:
        out: List[str] = []
        seen = set()

        def add(raw: Any) -> None:
            p = normalize_mc_dir_path(raw)
            if p is None:
                return
            text = str(p)
            key = text.lower() if os.name == "nt" else text
            if key in seen:
                return
            seen.add(key)
            out.append(text)

        add(self.home_dir_var.get().strip())
        add(self.mc_dir_var.get().strip())
        for raw in getattr(self, "mc_dirs", []):
            add(raw)
        for raw in discover_mc_game_dirs([]):
            add(raw)
        if not out:
            out.append(str(DEFAULT_MC_DIR))
        return out

    def _refresh_home_dir_choices(self) -> None:
        try:
            self.home_dir_cb["values"] = self._collect_known_mc_dirs()
        except Exception:
            pass

    def _remember_mc_dir(self, path: str) -> None:
        p = normalize_mc_dir_path(path)
        if p is None:
            return
        text = str(p)
        key = text.lower() if os.name == "nt" else text
        rest = [x for x in getattr(self, "mc_dirs", [])
                if (x.lower() if os.name == "nt" else x) != key]
        self.mc_dirs = [text] + rest[:15]

    def _update_home_summary(self) -> None:
        try:
            d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip() or str(DEFAULT_MC_DIR)
            self.lbl_home_summary.configure(
                text=f"已安装版本 {len(self.home_versions)} 个  ·  Java {len(self.home_java_items)} 个\n{d}")
        except Exception:
            pass

    def _apply_home_dir(self, raw: str, refresh_java: bool = True) -> None:
        p = normalize_mc_dir_path(raw)
        if p is None:
            self._append_log("WARN", "游戏目录为空或路径无效。")
            return
        text = str(p)
        self.mc_dir_var.set(text)
        self.home_dir_var.set(text)
        self._remember_mc_dir(text)
        self._refresh_home_dir_choices()
        self._refresh_home_versions()
        if refresh_java:
            self._refresh_home_java()
        self._save_config()
        try:
            if v15 is not None and self.skin_use_local_var.get():
                self._sync_skin_to_all_mc_configs(silent=True)
        except Exception:
            pass

    def _on_home_dir_selected(self) -> None:
        self._apply_home_dir(self.home_dir_var.get().strip())

    def _on_home_add_folder(self) -> None:
        cur = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        init = cur if cur and Path(cur).exists() else str(APP_HOME_DIR)
        chosen = filedialog.askdirectory(title="选择 Minecraft 游戏目录（.minecraft 或其上级目录）",
                                         initialdir=init, parent=self.root)
        if not chosen:
            return
        p = normalize_mc_dir_path(chosen)
        if p is None:
            return
        self._append_log("INFO", f"已添加 MC 文件夹：{p}")
        self._apply_home_dir(str(p))

    def _on_home_refresh(self) -> None:
        d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        if not d:
            d = str(DEFAULT_MC_DIR)
        self._append_log("INFO", "正在刷新游戏目录、已安装版本与 Java 列表…")
        self._apply_home_dir(d)

    def _open_home_dir(self) -> None:
        d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        self._open_dir_path(d)

    def _open_dir_path(self, raw: str) -> None:
        if not str(raw or "").strip():
            self._append_log("WARN", "游戏目录为空。")
            return
        p = normalize_mc_dir_path(raw) or Path(str(raw).strip())
        try:
            p.mkdir(parents=True, exist_ok=True)
            if os.name == "nt":
                os.startfile(str(p))  # type: ignore[attr-defined]
            elif sys.platform == "darwin":
                subprocess.Popen(["open", str(p)])
            else:
                subprocess.Popen(["xdg-open", str(p)])
        except Exception as e:
            self._append_log("ERROR", f"无法打开目录：{friendly_error(e)}")

    def _refresh_home_versions(self) -> None:
        d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        versions = list_installed_mc_versions(d) if d else []
        self.home_versions = versions
        try:
            self.home_versions_tree.delete(*self.home_versions_tree.get_children())
        except Exception:
            self._update_home_summary()
            return
        for vid in versions[:200]:
            info = detect_installed_version_info(d, vid)
            try:
                self.home_versions_tree.insert("", "end", iid=vid, text=vid,
                                               values=(info.get("loader") or "原版",
                                                       f"Java {info.get('java') or '?'}"))
            except Exception:
                pass
        try:
            self.lbl_home_versions_count.configure(
                text=f"{len(versions)} 个版本" if versions else "暂无已安装版本")
        except Exception:
            pass
        if versions:
            target = self.home_selected_vid if self.home_selected_vid in versions else versions[0]
            self.home_selected_vid = target
            try:
                self.home_versions_tree.selection_set(target)
                self.home_versions_tree.see(target)
            except Exception:
                pass
            self._update_home_selected_info(target)
        else:
            self.home_selected_vid = None
            self._update_home_selected_info(None)
        self._update_home_summary()

    def _update_home_selected_info(self, vid: Optional[str]) -> None:
        try:
            if not vid:
                self.lbl_home_selected.configure(text="尚未选择版本")
                self.lbl_home_meta.configure(
                    text="还没有已安装的 Minecraft 版本。\n可在左下角快速进入「Minecraft」下载，或在「MOD 加载器」页下载带加载器的版本。")
                return
            d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
            info = detect_installed_version_info(d, vid)
            self.lbl_home_selected.configure(text=f"Minecraft {vid}")
            meta = f"加载器：{info.get('loader') or '原版'}  ·  推荐 Java {info.get('java') or '?'}"
            if info.get("base") and info.get("base") != vid:
                meta += f"  ·  基础版本：{info.get('base')}"
            self.lbl_home_meta.configure(text=meta)
        except Exception:
            pass

    def _on_home_version_select(self, _e=None) -> None:
        try:
            sel = self.home_versions_tree.selection()
        except Exception:
            sel = ()
        if not sel:
            return
        self.home_selected_vid = sel[0]
        self._update_home_selected_info(sel[0])

    def _on_home_delete_version(self) -> None:
        d = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        if not d:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先选择 Minecraft 游戏目录。", parent=self.root)
            return
        try:
            sel = self.home_versions_tree.selection()
        except Exception:
            sel = ()
        vid = sel[0] if sel else self.home_selected_vid
        if not vid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在「已安装版本」列表中选择要删除的版本。", parent=self.root)
            self._append_log("WARN", "未选择要删除的 Minecraft 版本。")
            return
        try:
            versions_dir = (Path(d) / "versions").resolve()
            vdir = (versions_dir / str(vid)).resolve()
            vdir.relative_to(versions_dir)
        except Exception:
            msg = "版本名称不合法，已取消删除：%s" % vid
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showerror("删除失败", msg, parent=self.root)
            return
        if not vdir.is_dir():
            msg = "找不到该版本的目录：%s" % vdir
            self._append_log("WARN", msg)
            self._refresh_home_versions()
            if not self.no_popup:
                messagebox.showwarning("提示", msg, parent=self.root)
            return
        confirmed = os.environ.get("PYMC_TEST_AUTO_CONFIRM_DELETE") == "1"
        if not confirmed and not self.no_popup:
            confirmed = messagebox.askyesno(
                "删除 Minecraft 版本",
                "确定要删除已安装版本「%s」吗？\n\n将删除目录：%s\n\n只会删除这个版本的文件夹，不会删除其他版本、共享依赖库或存档；删除后无法恢复。" % (vid, vdir),
                parent=self.root)
        if not confirmed:
            self._append_log("INFO", "已取消删除版本：%s" % vid)
            return
        try:
            shutil.rmtree(str(vdir))
        except Exception as e:
            msg = "删除版本「%s」失败：%s" % (vid, friendly_error(e))
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showerror("删除失败", msg, parent=self.root)
            return
        if self.home_selected_vid == vid:
            self.home_selected_vid = None
        if getattr(self, "mc_current_vid", None) == vid:
            self.mc_current_vid = None
            try:
                self._clear_mc_detail()
            except Exception:
                pass
        self._append_log("OK", "已删除 Minecraft 版本：%s（目录 %s）" % (vid, vdir))
        self._refresh_home_versions()
        if not self.no_popup:
            messagebox.showinfo("已删除", "已删除 Minecraft 版本「%s」。\n其他版本、共享依赖库和存档未受影响。" % vid,
                                parent=self.root)

    def _refresh_home_java(self) -> None:
        if getattr(self, "_home_java_busy", False):
            return
        self._home_java_busy = True
        try:
            self.lbl_home_java_hint.configure(text="正在自动查找 Java（游戏目录、runtime、常见 JDK 路径）…")
        except Exception:
            pass
        mc_dir = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        extra: List[str] = []
        jd = self.java_dir_var.get().strip()
        if jd:
            extra.append(jd)

        def worker() -> None:
            try:
                installs = discover_java_installations(mc_dir, extra)
                self.queue.put(("home_java", {"installs": installs, "error": None}))
            except Exception as e:
                self.queue.put(("home_java", {"installs": [], "error": friendly_error(e)}))

        threading.Thread(target=worker, name="pymc-java-scan", daemon=True).start()

    def _handle_home_java(self, evt: Dict[str, Any]) -> None:
        self._home_java_busy = False
        installs = evt.get("installs") or []
        self.home_java_items = installs
        auto_label = "自动选择（按游戏版本自动匹配）"
        values = [auto_label]
        mapping: Dict[str, str] = {auto_label: ""}
        used = set()
        for inst in installs:
            path = str(inst.get("path") or "")
            if not path:
                continue
            major = inst.get("major")
            label = f"Java {major if major else '?'} · {path}"
            base_label = label
            n = 2
            while label in used:
                label = f"{base_label} ({n})"
                n += 1
            used.add(label)
            values.append(label)
            mapping[label] = path
        self.home_java_map = mapping
        try:
            self.home_java_cb["values"] = values
        except Exception:
            pass
        cur_path = self.launch_java_var.get().strip()
        chosen = auto_label
        if cur_path:
            try:
                ck = str(Path(cur_path).resolve()).lower() if os.name == "nt" else str(Path(cur_path).resolve())
            except Exception:
                ck = cur_path.lower() if os.name == "nt" else cur_path
            for lab, pth in mapping.items():
                if not pth:
                    continue
                try:
                    pk = str(Path(pth).resolve()).lower() if os.name == "nt" else str(Path(pth).resolve())
                except Exception:
                    pk = pth.lower() if os.name == "nt" else pth
                if pk == ck:
                    chosen = lab
                    break
        try:
            self.home_java_var.set(chosen)
        except Exception:
            pass
        try:
            if installs:
                majors: List[int] = []
                for inst in installs:
                    m = inst.get("major")
                    if m and m not in majors:
                        majors.append(m)
                majors.sort()
                maj_txt = "、".join(f"Java {m}" for m in majors) or "版本未知"
                self.lbl_home_java_hint.configure(
                    text=f"已自动检测到 {len(installs)} 个 Java（{maj_txt}）。可在上方下拉框便捷切换版本，或保持自动匹配。")
            else:
                msg = evt.get("error")
                self.lbl_home_java_hint.configure(
                    text=("自动查找 Java 失败：" + str(msg)) if msg else
                    "未检测到 Java。可在「Java 下载」页下载并解压，或把 Java 放到游戏目录的 Java / runtime 子文件夹后点击「重新检测 Java」。")
        except Exception:
            pass
        self._update_home_summary()
        try:
            self._refresh_server_java_choices()
            self._update_server_ui()
        except Exception:
            pass

    def _on_home_java_changed(self) -> None:
        label = self.home_java_var.get()
        path = self.home_java_map.get(label, "")
        self.launch_java_var.set(path)
        if path:
            self._append_log("INFO", f"已切换 Java 版本：{label}")
            try:
                self.lbl_home_java_hint.configure(text=f"已固定使用：{path}")
            except Exception:
                pass
        else:
            self._append_log("INFO", "Java 版本已切换为：自动匹配（按游戏版本选择最合适的 Java）")
            try:
                count = len(self.home_java_items)
                self.lbl_home_java_hint.configure(
                    text=f"启动时自动按游戏版本匹配最佳 Java（已检测到 {count} 个 Java）。")
            except Exception:
                pass
        self._save_config()

    def _on_tab_changed(self, _e=None) -> None:
        try:
            cur = self.nb.select()
            if cur == str(self.tab_home):
                cur_mc = self.mc_dir_var.get().strip()
                p = normalize_mc_dir_path(cur_mc)
                if p is not None and str(p) != self.home_dir_var.get().strip():
                    self.home_dir_var.set(str(p))
                self._refresh_home_dir_choices()
                self._refresh_home_versions()
                self._refresh_home_java()
                self._update_home_account_ui()
            elif cur == str(self.tab_modlib):
                self._refresh_modlib()
            elif cur == str(self.tab_lan):
                self._update_lan_admin_state()
                self._on_lan_settings_subtab_changed()
            elif cur == str(self.tab_settings):
                self._on_settings_subtab_changed()
        except Exception:
            pass

    def _on_lan_settings_subtab_changed(self, _e=None) -> None:
        try:
            if not hasattr(self, "lan_settings_nb"):
                return
            cur = self.lan_settings_nb.select()
            if cur == str(getattr(self, "tab_lan_share", "")):
                self._refresh_lan_ip_choices()
                self._update_lan_ui()
                self._update_lan_summary()
            elif cur == str(getattr(self, "tab_server", "")):
                self._refresh_server_ip_choices()
                self._refresh_server_versions()
                self._update_server_meta_hint()
                self._update_server_ui()
            elif cur == str(getattr(self, "tab_plugins", "")):
                self._refresh_plugin_tab()
        except Exception:
            pass

    def _on_settings_subtab_changed(self, _e=None) -> None:
        try:
            if not hasattr(self, "settings_nb"):
                return
            if self.settings_nb.select() == str(getattr(self, "tab_skin", "")):
                self._refresh_skin_lists()
        except Exception:
            pass

    def _on_home_launch(self) -> None:
        if self._launching:
            self._append_log("WARN", "正在准备启动游戏，请稍候…")
            return
        d_raw = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        if not d_raw:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先选择或填写 Minecraft 游戏目录。", parent=self.root)
            return
        p = normalize_mc_dir_path(d_raw) or Path(d_raw)
        d = str(p)
        self.home_dir_var.set(d)
        self.mc_dir_var.set(d)
        versions = list_installed_mc_versions(d)
        if not versions:
            msg = "当前游戏目录还没有已下载的 Minecraft 版本。请先在「Minecraft 下载」页下载，或在「MOD 加载器」页下载 Fabric/Quilt 版本。"
            if not self.no_popup:
                messagebox.showwarning("提示", msg, parent=self.root)
            self._append_log("WARN", msg)
            return
        vid = self.home_selected_vid if self.home_selected_vid in versions else versions[0]
        self.home_selected_vid = vid
        self.mc_current_vid = vid
        self._append_log("INFO", f"启动页选择版本：{vid}（目录 {d}）")
        self._on_mc_launch()

    # ------------------------------------------------------------------ MOD 加载器逻辑
    def _update_loader_mc_choices(self, latest_release: Optional[str]) -> None:
        releases: List[str] = []
        for v in (self.mc_manifest or {}).get("versions") or []:
            if isinstance(v, dict) and v.get("type") == "release" and v.get("id"):
                releases.append(str(v["id"]))
        try:
            self.loader_mc_cb["values"] = releases
        except Exception:
            pass
        if not self.loader_mc_var.get().strip():
            self.loader_mc_var.set(latest_release or (releases[0] if releases else ""))

    def _on_loader_kind_changed(self) -> None:
        kind = self.loader_kind_var.get()
        try:
            if loader_uses_installer(kind):
                self.btn_loader_install.configure(text="下载官方安装器")
            else:
                self.btn_loader_install.configure(text="下载并安装所选加载器")
        except Exception:
            pass
        self._append_log("INFO", f"已选择加载器：{kind}")

    def _on_loader_browse_dir(self) -> None:
        cur = self.mc_dir_var.get().strip()
        p_cur = normalize_mc_dir_path(cur) if cur else None
        init = str(p_cur) if p_cur and p_cur.is_dir() else str(APP_HOME_DIR)
        chosen = filedialog.askdirectory(title="选择 Minecraft 游戏目录（.minecraft 或其上级目录）",
                                         initialdir=init, parent=self.root)
        if not chosen:
            return
        p = normalize_mc_dir_path(chosen)
        if p is None:
            return
        text = str(p)
        self.mc_dir_var.set(text)
        self.home_dir_var.set(text)
        self._remember_mc_dir(text)
        self._refresh_home_dir_choices()
        self._refresh_home_versions()
        self._refresh_home_java()
        self._save_config()
        self._append_log("INFO", f"游戏目录已设置为：{text}")

    def _on_loader_open_dir(self) -> None:
        d = self.mc_dir_var.get().strip() or self.home_dir_var.get().strip()
        self._open_dir_path(d)

    def _on_loader_query(self) -> None:
        kind = self.loader_kind_var.get()
        mc = self.loader_mc_var.get().strip()
        if not mc:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先选择或输入 Minecraft 游戏版本（例如 1.20.1）。", parent=self.root)
            self._append_log("WARN", "尚未填写 Minecraft 版本，无法查询加载器。")
            return
        self.loader_token += 1
        token = self.loader_token
        self.loader_items = []
        self.loader_selected = None
        try:
            self.loader_versions_tree.delete(*self.loader_versions_tree.get_children())
        except Exception:
            pass
        try:
            self.lbl_loader_count.configure(text=f"正在查询 {kind} 适用版本…")
            self.lbl_loader_title.configure(text=f"{kind} · Minecraft {mc}")
            self.lbl_loader_desc.configure(text="正在从官方接口获取可用版本列表，请稍候…")
            self.lbl_loader_result.configure(text="")
            self.btn_loader_query.configure(state="disabled")
        except Exception:
            pass
        self._append_log("STEP", f"查询 {kind} 加载器版本（Minecraft {mc}）…")
        threading.Thread(target=self._loader_versions_worker, args=(token, kind, mc), daemon=True).start()

    def _loader_versions_worker(self, token: int, kind: str, mc: str) -> None:
        ctx = TaskContext(self.queue.put, threading.Event())
        try:
            data = list_loader_versions(kind, mc, ctx=ctx)
            self.queue.put(("loader_versions", {"token": token, "loader": kind, "mc": mc,
                                                "data": data, "error": None}))
        except Exception as e:
            self.queue.put(("loader_versions", {"token": token, "loader": kind, "mc": mc,
                                                "data": None, "error": friendly_error(e)}))

    def _handle_loader_versions(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.loader_token:
            return
        try:
            self.btn_loader_query.configure(state="normal")
        except Exception:
            pass
        kind = evt.get("loader") or self.loader_kind_var.get()
        mc = evt.get("mc") or self.loader_mc_var.get().strip()
        if not evt.get("data"):
            err = evt.get("error") or "未知错误"
            try:
                self.lbl_loader_count.configure(text="未找到可用版本")
                self.lbl_loader_title.configure(text=f"{kind} · Minecraft {mc}")
                self.lbl_loader_desc.configure(text=f"查询失败：{err}")
            except Exception:
                pass
            self._append_log("ERROR", f"查询 {kind} 版本失败：{err}")
            return
        self.loader_items = list(evt["data"])
        self._populate_loader_versions(kind, mc)

    def _populate_loader_versions(self, kind: str, mc: str) -> None:
        try:
            self.loader_versions_tree.delete(*self.loader_versions_tree.get_children())
        except Exception:
            return
        for idx, item in enumerate(self.loader_items):
            ver = str(item.get("version") or "")
            badge = str(item.get("badge") or "可用")
            if item.get("kind") == "installer":
                desc = "官方 .jar 安装器（需 Java 运行）"
            else:
                desc = "一键安装到 .minecraft"
            if idx == 0:
                desc = "最新版本 · " + desc
            try:
                self.loader_versions_tree.insert("", "end", iid=str(idx), text=ver, values=(badge, desc))
            except Exception:
                pass
        try:
            self.lbl_loader_count.configure(text=f"共 {len(self.loader_items)} 个版本（最新在最上方）")
        except Exception:
            pass
        if self.loader_items:
            try:
                self.loader_versions_tree.selection_set("0")
                self.loader_versions_tree.focus("0")
            except Exception:
                pass
            self._on_loader_version_select()
        self._append_log("OK", f"已获取 {kind} 适用于 Minecraft {mc} 的 {len(self.loader_items)} 个版本")

    def _on_loader_version_select(self, _e=None) -> None:
        try:
            sel = self.loader_versions_tree.selection()
        except Exception:
            sel = ()
        if not sel:
            return
        try:
            idx = int(sel[0])
        except Exception:
            return
        if not (0 <= idx < len(self.loader_items)):
            return
        item = self.loader_items[idx]
        self.loader_selected = item
        kind = str(item.get("loader") or self.loader_kind_var.get())
        mc = str(item.get("mc_version") or self.loader_mc_var.get().strip())
        ver = str(item.get("version") or "")
        installer = item.get("kind") == "installer"
        try:
            self.lbl_loader_title.configure(text=f"{kind} {ver}")
        except Exception:
            pass
        if installer:
            text = (f"适用于 Minecraft {mc} 的官方安装器。\n"
                    f"点击「下载官方安装器」后保存到：\n游戏目录\\PythonMC加载器\\{kind}\\{item.get('filename') or ''}\n\n"
                    f"下载完成后请用 Java 运行该安装器，选择「Install client」，安装目录选当前游戏目录。")
            try:
                self.btn_loader_install.configure(text="下载官方安装器")
            except Exception:
                pass
        else:
            text = (f"适用于 Minecraft {mc} 的 {kind} 加载器。\n"
                    f"点击「下载并安装所选加载器」会直接写入 .minecraft：\n"
                    f"创建可启动版本（约 {kind.lower()}-loader-{ver}-{mc}）并下载所需依赖库；\n"
                    f"若尚未安装 Minecraft {mc} 基础版本，会自动先下载基础版本。")
            try:
                self.btn_loader_install.configure(text="下载并安装所选加载器")
            except Exception:
                pass
        try:
            self.lbl_loader_desc.configure(text=text)
        except Exception:
            pass

    def _on_loader_install(self) -> None:
        item = self.loader_selected
        if not item:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先查询并选择一个加载器版本。", parent=self.root)
            self._append_log("WARN", "尚未选择加载器版本。")
            return
        kind = str(item.get("loader") or self.loader_kind_var.get())
        mc = str(item.get("mc_version") or self.loader_mc_var.get().strip())
        ver = str(item.get("version") or "")
        dest_raw = self.mc_dir_var.get().strip() or self.home_dir_var.get().strip()
        if not dest_raw:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先填写游戏目录。", parent=self.root)
            return
        dest_path = normalize_mc_dir_path(dest_raw) or Path(dest_raw)
        dest = str(dest_path)
        self.mc_dir_var.set(dest)
        self.home_dir_var.set(dest)
        self._remember_mc_dir(dest)
        self._refresh_home_dir_choices()
        try:
            self.lbl_loader_result.configure(text="任务已开始，进度见窗口底部日志。", fg=C["muted"])
            self.lbl_loader_desc.configure(text="正在下载/安装，请耐心等待；可在窗口底部查看进度与日志。")
        except Exception:
            pass
        loader_source = self._mc_source_key()
        kind_type = item.get("kind")

        def task(ctx: TaskContext) -> TaskResult:
            res = run_loader_task(ctx, kind, mc, ver, dest_path, source=loader_source,
                                  auto_base=True, item=item)
            self.queue.put(("loader_result", {"ok": True, "loader": kind, "mc": mc, "version": ver,
                                               "dest": dest, "kind": kind_type, "summary": res.summary}))
            return res

        self._start_task(f"{kind} {ver} 加载器下载", task)

    def _handle_loader_result(self, evt: Dict[str, Any]) -> None:
        if not evt.get("ok"):
            return
        kind = str(evt.get("loader") or "")
        mc = str(evt.get("mc") or "")
        ver = str(evt.get("version") or "")
        dest = str(evt.get("dest") or "")
        self._refresh_home_versions()
        self._refresh_home_java()
        if evt.get("kind") == "profile":
            msg = f"{kind} {ver} 已安装到 Minecraft {mc}，可在「启动页」选择新版本直接启动。"
            try:
                self.lbl_loader_result.configure(text=f"✔ 已安装：{kind} {ver}\n{msg}", fg=C["green"])
                self.lbl_loader_desc.configure(text=msg)
            except Exception:
                pass
            self._append_log("OK", msg)
            if not self.no_popup:
                messagebox.showinfo("加载器安装完成", msg, parent=self.root)
        else:
            folder = Path(dest) / "PythonMC加载器" / kind
            msg = (f"{kind} {ver} 官方安装器已下载到：\n{folder}\n\n"
                   f"请用 Java 运行该目录下的安装器，选择「Install client」，安装目录选择：\n{dest}")
            try:
                self.lbl_loader_result.configure(text=f"✔ 安装器已下载：{kind} {ver}\n{msg}", fg=C["green"])
                self.lbl_loader_desc.configure(text=msg)
            except Exception:
                pass
            self._append_log("OK", f"{kind} 官方安装器已下载到 {folder}，请运行安装器并选择 Install client。")
            if not self.no_popup:
                messagebox.showinfo("安装器已下载", msg, parent=self.root)


    # ================================================================== v1.5.0.0 扩展
    def _settings_int(self, attr: str, default: int, lo: int, hi: int) -> int:
        try:
            v = int(str(getattr(self, attr).get()).strip())
        except Exception:
            v = int(default)
        return max(lo, min(hi, v))

    def _download_workers(self) -> int:
        return self._settings_int("download_workers_var", DEFAULT_FILE_WORKERS, 1, 16)

    def _apply_topmost(self) -> None:
        try:
            self.root.attributes("-topmost", bool(self.window_topmost_var.get()))
        except Exception:
            pass

    def _maybe_play_random_music(self, kind: str, chance_attr: str) -> None:
        if v15 is None or not bool(self.music_enabled_var.get()):
            return
        chance = self._settings_int(chance_attr, 0, 0, 100)
        if chance <= 0 or not v15.roll_chance(chance):
            return
        vol = self._settings_int("music_volume_var", 65, 0, 100) / 100.0
        ok = v15.play_random_music(kind, APP_HOME_DIR, SCRIPT_DIR, volume=vol)
        labels = {"yuwai_intro": "雨爱（司凤版）前奏（人声前）", "ussr_stinger": "苏联国歌·破音开场「喷」"}
        if ok:
            self._append_log("INFO", f"随机音乐触发（{chance}%）：{labels.get(kind, kind)}")
        else:
            self._append_log("DIM", f"随机音乐触发但未能播放：{labels.get(kind, kind)}")

    def _test_music(self, kind: str) -> None:
        if v15 is None:
            return
        vol = self._settings_int("music_volume_var", 65, 0, 100) / 100.0
        ok = v15.play_random_music(kind, APP_HOME_DIR, SCRIPT_DIR, volume=vol)
        if ok:
            self._append_log("OK", f"试听：{kind}（音量 {int(vol * 100)}%）")
        else:
            if not self.no_popup:
                messagebox.showwarning("提示", "没有找到内置音乐素材或当前系统没有可用的音频播放器。", parent=self.root)
            self._append_log("WARN", f"试听失败：{kind}")

    def _on_launch_diag_event(self, evt: Dict[str, Any]) -> None:
        pass

    def _modlib_clear_done(self, evt: Any = None) -> None:
        self._refresh_modlib()

    # ------------------------------------------------------------------ MOD 管理
    def _build_modlib_tab(self) -> None:
        tab = self.tab_modlib
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(1, weight=1)

        card = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        card.grid(row=0, column=0, sticky="ew", pady=(0, 10))
        inn = tk.Frame(card, bg=C["panel"])
        inn.pack(fill="x", padx=14, pady=10)
        self.lbl_modlib_target = tk.Label(inn, text="MOD 管理：选择启动页的游戏版本后，可在这里启用/停用统一 MOD 库中的 MOD",
                                          font=(FONT_FAMILY, 10, "bold"), fg=C["text"], bg=C["panel"], anchor="w")
        self.lbl_modlib_target.pack(fill="x")
        tk.Label(inn, text="所有下载的 MOD 统一保存在总库中并按加载器分类（fabric / quilt / forge / neoforge），无需每个版本重复下载；启用后启动该版本时自动复制到 mods 文件夹，停用自动移除。",
                 font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"], anchor="w", justify="left", wraplength=1020).pack(fill="x", pady=(3, 8))
        row = tk.Frame(inn, bg=C["panel"])
        row.pack(fill="x")
        for text, cmd, kind in (
            ("刷新 MOD 库", self._refresh_modlib, "normal"),
            ("启用所选", self._on_modlib_enable, "accent"),
            ("停用所选", self._on_modlib_disable, "normal"),
            ("同步到当前版本", self._on_modlib_sync, "normal"),
            ("自动检测 MOD 冲突", self._on_modlib_detect, "normal"),
            ("打开 MOD 库目录", self._on_modlib_open, "normal"),
        ):
            b = self.make_button(row, text, cmd, kind=kind, font_size=9, padx=10, pady=4)
            b.pack(side="left", padx=(0, 6))
        self.lbl_modlib_stats = tk.Label(row, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"])
        self.lbl_modlib_stats.pack(side="right")

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=1, column=0, sticky="nsew")
        body.grid_columnconfigure(0, weight=3, uniform="mlcol")
        body.grid_columnconfigure(1, weight=2, uniform="mlcol")
        body.grid_rowconfigure(0, weight=1)

        lcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        lcard.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lwrap = tk.Frame(lcard, bg=C["panel"])
        lwrap.pack(fill="both", expand=True, padx=(10, 0), pady=10)
        self.modlib_tree = ttk.Treeview(lwrap, columns=("loader", "version", "state", "file"),
                                         show="tree headings", style="Dark.Treeview", selectmode="extended")
        self.modlib_tree.heading("#0", text="MOD 名称（双击切换启用/停用）", anchor="w")
        self.modlib_tree.column("#0", width=200, minwidth=120, stretch=True, anchor="w")
        self.modlib_tree.heading("loader", text="加载器", anchor="w")
        self.modlib_tree.column("loader", width=72, minwidth=56, stretch=False, anchor="w")
        self.modlib_tree.heading("version", text="版本", anchor="w")
        self.modlib_tree.column("version", width=90, minwidth=60, stretch=False, anchor="w")
        self.modlib_tree.heading("state", text="当前版本", anchor="w")
        self.modlib_tree.column("state", width=74, minwidth=60, stretch=False, anchor="w")
        self.modlib_tree.heading("file", text="文件", anchor="w")
        self.modlib_tree.column("file", width=150, minwidth=80, stretch=True, anchor="w")
        msb = ttk.Scrollbar(lwrap, orient="vertical", command=self.modlib_tree.yview, style="Dark.Vertical.TScrollbar")
        self.modlib_tree.configure(yscrollcommand=msb.set)
        self.modlib_tree.pack(side="left", fill="both", expand=True)
        msb.pack(side="right", fill="y")
        self.modlib_tree.bind("<Double-1>", self._on_modlib_double)

        rcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        rcard.grid(row=0, column=1, sticky="nsew")
        rn = tk.Frame(rcard, bg=C["panel"])
        rn.pack(fill="both", expand=True, padx=12, pady=10)
        tk.Label(rn, text="MOD 冲突检测 / 加载器说明", font=(FONT_FAMILY, 10, "bold"),
                 fg=C["text"], bg=C["panel"]).pack(anchor="w")
        self.modlib_issue_text = tk.Text(rn, height=12, bg=C["log_bg"], fg=C["text"], relief="flat", bd=0,
                                         wrap="word", state="disabled", font=(FONT_FAMILY, 9), padx=8, pady=6)
        self.modlib_issue_text.pack(fill="both", expand=True, pady=(6, 0))
        self._modlib_set_issues_text("点击「自动检测 MOD 冲突」后，这里会列出重复 MOD、加载器不匹配、缺少前置依赖等问题及解决方法。\n\n提示：启动游戏前如果开启了「自动检测 MOD 冲突」，启动日志也会显示检测结果。")

    def _modlib_set_issues_text(self, text: str) -> None:
        try:
            self.modlib_issue_text.configure(state="normal")
            self.modlib_issue_text.delete("1.0", "end")
            self.modlib_issue_text.insert("1.0", text)
            self.modlib_issue_text.configure(state="disabled")
        except Exception:
            pass

    def _modlib_target(self) -> Tuple[str, str, str]:
        game_dir = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip() or str(DEFAULT_MC_DIR)
        versions = list_installed_mc_versions(game_dir)
        vid = self.home_selected_vid if self.home_selected_vid in versions else (versions[0] if versions else "")
        loader = "原版"
        if vid:
            try:
                loader = str(detect_installed_version_info(game_dir, vid).get("loader") or "原版")
            except Exception:
                loader = "原版"
        return game_dir, vid, loader

    def _refresh_modlib(self) -> None:
        if v15 is None:
            return
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        game_dir, vid, loader = self._modlib_target()
        vkey = v15.mod_version_key(game_dir, vid) if vid else ""
        try:
            self.lbl_modlib_target.configure(
                text=f"当前目标：{game_dir}  ·  版本：{vid or '未选择'}  ·  加载器：{loader}  ·  MOD 库：{lib_root}")
        except Exception:
            pass
        try:
            self.modlib_tree.delete(*self.modlib_tree.get_children())
        except Exception:
            return
        entries = v15.mod_library_entries(lib_root)
        self._modlib_entries = entries
        enabled_n = 0
        for e in entries:
            en = e.get("enabled") if isinstance(e.get("enabled"), dict) else {}
            active = bool(vkey and en.get(vkey))
            if active:
                enabled_n += 1
            title = str(e.get("title") or e.get("mod_name") or e.get("filename") or "MOD")
            state = "已启用" if active else "未启用"
            try:
                self.modlib_tree.insert("", "end", iid=str(e.get("key")),
                                        text=title,
                                        values=(e.get("loader") or "—", e.get("version_number") or "—",
                                                state, e.get("filename") or ""))
            except Exception:
                pass
        try:
            self.lbl_modlib_stats.configure(
                text=f"总库 {len(entries)} 个 MOD，当前版本已启用 {enabled_n} 个" if entries else "MOD 库为空，请到「下载 → MOD 下载」下载")
        except Exception:
            pass

    def _selected_modlib_keys(self) -> List[str]:
        try:
            return [str(x) for x in self.modlib_tree.selection()]
        except Exception:
            return []

    def _set_selected_modlib_enabled(self, enabled: bool) -> None:
        if v15 is None:
            return
        keys = self._selected_modlib_keys()
        if not keys:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在列表中选择要启用或停用的 MOD。", parent=self.root)
            return
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        game_dir, vid, loader = self._modlib_target()
        if not vid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在启动页选择已安装的 Minecraft 版本。", parent=self.root)
            return
        vkey = v15.mod_version_key(game_dir, vid)
        for key in keys:
            entry = next((e for e in self._modlib_entries if str(e.get("key")) == key), None)
            if not entry:
                continue
            if enabled and loader not in ("原版", "") and v15.canonical_loader_key(loader) not in ("common",) \
                    and entry.get("loader_key") not in (v15.canonical_loader_key(loader), "common"):
                self._append_log("WARN", f"「{entry.get('title')}」是 {entry.get('loader')} MOD，当前版本是 {loader}，启用后启动时会跳过。")
            v15.set_mod_enabled(lib_root, key, vkey, enabled)
        stats = v15.sync_mod_library_to_game(lib_root, game_dir, vid, loader if loader != "原版" else "common")
        self._append_log("OK" if enabled else "INFO",
                         f"MOD 已{'启用' if enabled else '停用'}并同步到 Minecraft {vid}：当前启用 {stats.get('enabled')} 个"
                         + (f"，清理 {len(stats.get('removed') or [])} 个" if stats.get("removed") else ""))
        if stats.get("skipped_loader"):
            self._append_log("WARN", "加载器不匹配被跳过：" + "、".join(str(x) for x in stats["skipped_loader"]))
        self._refresh_modlib()

    def _on_modlib_enable(self) -> None:
        self._set_selected_modlib_enabled(True)

    def _on_modlib_disable(self) -> None:
        self._set_selected_modlib_enabled(False)

    def _on_modlib_double(self, _e=None) -> None:
        keys = self._selected_modlib_keys()
        if not keys:
            return
        game_dir, vid, _loader = self._modlib_target()
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        if not vid or v15 is None:
            return
        vkey = v15.mod_version_key(game_dir, vid)
        entry = next((e for e in self._modlib_entries if str(e.get("key")) == keys[0]), None)
        if not entry:
            return
        active = bool((entry.get("enabled") or {}).get(vkey))
        self._set_selected_modlib_enabled(not active)

    def _on_modlib_sync(self) -> None:
        if v15 is None:
            return
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        game_dir, vid, loader = self._modlib_target()
        if not vid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在启动页选择已安装的 Minecraft 版本。", parent=self.root)
            return
        stats = v15.sync_mod_library_to_game(lib_root, game_dir, vid, loader if loader != "原版" else "common")
        msg = f"已同步 Minecraft {vid}：启用 {stats.get('enabled')} 个 MOD → {stats.get('mods_dir')}"
        self._append_log("OK", msg)
        if not self.no_popup:
            messagebox.showinfo("同步完成", msg, parent=self.root)
        self._refresh_modlib()

    def _show_mod_conflicts(self, issues: List[Dict[str, Any]]) -> str:
        if v15 is None:
            return ""
        if not issues:
            text = "✔ 未检测到明显 MOD 冲突（无重复 MOD、无加载器不匹配、无缺失前置）。"
            self._modlib_set_issues_text(text)
            return text
        lines = [f"检测到 {len(issues)} 个 MOD 问题：", ""]
        for i, it in enumerate(issues, 1):
            lines.append("%d. [%s] %s" % (i, "严重" if it.get("severity") == "error" else "警告", it.get("title") or ""))
            lines.append("   原因：" + str(it.get("detail") or ""))
            lines.append("   解决：" + str(it.get("solution") or ""))
            lines.append("")
        text = "\n".join(lines).strip()
        self._modlib_set_issues_text(text)
        return text

    def _on_modlib_detect(self) -> None:
        if v15 is None:
            return
        lib_root = self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR)
        game_dir, vid, loader = self._modlib_target()
        if not vid:
            if not self.no_popup:
                messagebox.showwarning("提示", "请先在启动页选择已安装的 Minecraft 版本。", parent=self.root)
            return
        # 先同步当前启用项，再扫描 mods 文件夹
        v15.sync_mod_library_to_game(lib_root, game_dir, vid, loader if loader != "原版" else "common")
        issues = v15.scan_mods_folder_for_conflicts(Path(game_dir) / "mods", vid, loader)
        text = self._show_mod_conflicts(issues)
        if issues:
            self._append_log("WARN", f"MOD 冲突检测：发现 {len(issues)} 个问题，详情见「MOD 管理」右侧。")
        else:
            self._append_log("OK", "MOD 冲突检测：未发现明显冲突。")
        if not self.no_popup:
            if issues:
                messagebox.showwarning("MOD 冲突检测", text[:1500], parent=self.root)
            else:
                messagebox.showinfo("MOD 冲突检测", text, parent=self.root)

    def _on_modlib_open(self) -> None:
        self._open_dir_path(self.mod_dir_var.get().strip() or str(DEFAULT_MOD_DIR))

    # ------------------------------------------------------------------ 皮肤
    def _build_skin_tab(self) -> None:
        tab = self.tab_skin
        tab.grid_columnconfigure(0, weight=2, uniform="skcol")
        tab.grid_columnconfigure(1, weight=3, uniform="skcol")
        tab.grid_rowconfigure(0, weight=1)

        left = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        left.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        ln = tk.Frame(left, bg=C["panel"])
        ln.pack(fill="both", expand=True, padx=12, pady=10)
        _skin_total = len(v15.BUILTIN_SKINS) if v15 is not None else 20
        tk.Label(ln, text=f"内置热门 MC 主播皮肤（{_skin_total} 款）", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w")
        tk.Label(ln, text="点击设为启动器皮肤，切换后自动同步到所有 MC 配置目录；资源包收录全部内置皮肤", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"]).pack(anchor="w", pady=(1, 4))
        bwrap = tk.Frame(ln, bg=C["panel"])
        bwrap.pack(fill="both", expand=True, pady=(0, 8))
        self.skin_builtin_tree = ttk.Treeview(bwrap, columns=("desc",), show="tree headings", style="Dark.Treeview", selectmode="browse", height=4)
        self.skin_builtin_tree.heading("#0", text="主播", anchor="w")
        self.skin_builtin_tree.column("#0", width=100, minwidth=70, stretch=False, anchor="w")
        self.skin_builtin_tree.heading("desc", text="皮肤说明", anchor="w")
        self.skin_builtin_tree.column("desc", width=220, minwidth=100, stretch=True, anchor="w")
        bsb = ttk.Scrollbar(bwrap, orient="vertical", command=self.skin_builtin_tree.yview, style="Dark.Vertical.TScrollbar")
        self.skin_builtin_tree.configure(yscrollcommand=bsb.set)
        self.skin_builtin_tree.pack(side="left", fill="both", expand=True)
        bsb.pack(side="right", fill="y")
        self.skin_builtin_tree.bind("<<TreeviewSelect>>", self._on_skin_select_builtin)

        btns1 = tk.Frame(ln, bg=C["panel"])
        btns1.pack(fill="x", pady=(0, 4))
        self.make_button(btns1, "选择本地 PNG 皮肤", self._on_skin_upload, kind="accent", font_size=9, padx=8, pady=4).pack(side="left", padx=(0, 6))
        self.make_button(btns1, "按正版玩家名获取皮肤", self._on_skin_fetch_official, font_size=9, padx=8, pady=4).pack(side="left")

        tk.Label(ln, text="我的皮肤 / 正版玩家皮肤", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w", pady=(4, 2))
        cwrap = tk.Frame(ln, bg=C["panel"])
        cwrap.pack(fill="both", expand=True, pady=(0, 8))
        self.skin_custom_tree = ttk.Treeview(cwrap, columns=("kind",), show="tree headings", style="Dark.Treeview", selectmode="browse", height=3)
        self.skin_custom_tree.heading("#0", text="名称", anchor="w")
        self.skin_custom_tree.column("#0", width=180, minwidth=100, stretch=True, anchor="w")
        self.skin_custom_tree.heading("kind", text="来源", anchor="w")
        self.skin_custom_tree.column("kind", width=70, minwidth=50, stretch=False, anchor="w")
        csb = ttk.Scrollbar(cwrap, orient="vertical", command=self.skin_custom_tree.yview, style="Dark.Vertical.TScrollbar")
        self.skin_custom_tree.configure(yscrollcommand=csb.set)
        self.skin_custom_tree.pack(side="left", fill="both", expand=True)
        csb.pack(side="right", fill="y")
        self.skin_custom_tree.bind("<<TreeviewSelect>>", self._on_skin_select_custom)

        tk.Label(ln, text="支持 64×64（或旧版 64×32）PNG 皮肤；正版玩家皮肤通过 Mojang 官方接口查询，需联网。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left", wraplength=360).pack(fill="x")

        right = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        right.grid(row=0, column=1, sticky="nsew")
        rn = tk.Frame(right, bg=C["panel"])
        rn.pack(fill="both", expand=True, padx=14, pady=12)
        tk.Label(rn, text="皮肤预览", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w")
        self.skin_preview_canvas = tk.Canvas(rn, width=220, height=250, bg=C["panel2"], highlightthickness=1,
                                             highlightbackground=C["border"])
        self.skin_preview_canvas.pack(pady=(6, 8))
        self.lbl_skin_name = tk.Label(rn, text="未选择皮肤", font=(FONT_FAMILY, 12, "bold"), fg=C["text"], bg=C["panel"])
        self.lbl_skin_name.pack(anchor="w")
        self.lbl_skin_desc = tk.Label(rn, text="", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"],
                                      anchor="w", justify="left", wraplength=500)
        self.lbl_skin_desc.pack(fill="x", pady=(2, 8))
        ttk.Checkbutton(rn, text="启动游戏时自动应用所选皮肤为大号资源包，并把游戏语言设为简体中文（正版 / 离线均生效）",
                        variable=self.skin_use_local_var, style="Card.TCheckbutton").pack(anchor="w", pady=(0, 6))
        sbtn = tk.Frame(rn, bg=C["panel"])
        sbtn.pack(fill="x")
        self.make_button(sbtn, "同步皮肤到全部 MC 配置", self._on_skin_apply_to_game, kind="accent", font_size=9, padx=10, pady=5).pack(side="left", padx=(0, 6))
        self.make_button(sbtn, "应用并启动设置", lambda: (self._on_skin_apply_to_game(), self._select_tab("home")), font_size=9, padx=10, pady=5).pack(side="left", padx=(0, 6))
        self.make_button(sbtn, "查看正版皮肤说明", self._show_official_help, font_size=9, padx=10, pady=5).pack(side="left")
        tk.Label(rn, text="说明：正版账号登录后，游戏中会显示 Mojang 正版皮肤；本地自定义皮肤通过生成资源包替换默认玩家纹理，适用于离线 / 默认皮肤模型。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left", wraplength=520).pack(fill="x", pady=(10, 0))

    def _refresh_skin_lists(self) -> None:
        try:
            self.skin_builtin_tree.delete(*self.skin_builtin_tree.get_children())
        except Exception:
            pass
        if v15 is not None:
            for s in v15.BUILTIN_SKINS:
                try:
                    self.skin_builtin_tree.insert("", "end", iid="builtin:" + s["id"], text=s["name"], values=(s.get("desc") or "",))
                except Exception:
                    pass
        # 扫描自定义 / 正版皮肤文件
        try:
            self.skin_store_dir.mkdir(parents=True, exist_ok=True)
            for pth in sorted(self.skin_store_dir.glob("*.png")):
                ok, _ = v15.validate_skin_file(pth) if v15 is not None else (True, "")
                if not ok:
                    continue
                if pth.stem.startswith("official_"):
                    sid = "official:" + pth.stem[len("official_"):]
                    kind = "正版"
                else:
                    sid = "custom:" + pth.stem
                    kind = "本地"
                self._skin_custom_paths[sid] = str(pth)
        except Exception:
            pass
        try:
            self.skin_custom_tree.delete(*self.skin_custom_tree.get_children())
            for sid in sorted(self._skin_custom_paths.keys()):
                if sid.startswith("official:"):
                    name = "正版玩家：" + sid.split(":", 1)[1]
                    kind = "正版"
                else:
                    name = sid.split(":", 1)[1]
                    kind = "本地"
                try:
                    self.skin_custom_tree.insert("", "end", iid=sid, text=name, values=(kind,))
                except Exception:
                    pass
        except Exception:
            pass
        self._select_skin_id(self.skin_selected_var.get(), redraw_only=True)

    def _get_selected_skin_path(self) -> Optional[Path]:
        sid = self.skin_selected_var.get().strip()
        if v15 is None:
            return None
        if sid.startswith("builtin:"):
            b = sid.split(":", 1)[1]
            fname = v15.SKIN_FILE_MAP.get(b)
            if fname:
                return v15.asset_path("skins/" + fname, APP_HOME_DIR, SCRIPT_DIR)
            return None
        if sid.startswith("custom:") or sid.startswith("official:"):
            p = self._skin_custom_paths.get(sid)
            if p and Path(p).is_file():
                return Path(p)
            name = sid.split(":", 1)[1]
            cand = self.skin_store_dir / (("official_" if sid.startswith("official:") else "") + name + ".png")
            if cand.is_file():
                self._skin_custom_paths[sid] = str(cand)
                return cand
        return None

    def _draw_skin_preview(self, canvas: tk.Canvas, path: Optional[Path]) -> None:
        try:
            canvas.delete("all")
        except Exception:
            return
        if path is None or not Path(path).is_file() or _PILImage is None:
            try:
                canvas.create_text(int(canvas.cget("width")) // 2, int(canvas.cget("height")) // 2,
                                   text="无皮肤\n预览", fill=C["dim"], font=(FONT_FAMILY, 8), justify="center")
            except Exception:
                pass
            return
        try:
            from PIL import ImageTk  # type: ignore
            img = _PILImage.open(str(path)).convert("RGBA")
            sheet = _PILImage.new("RGBA", (16, 32), (0, 0, 0, 0))

            def paste(sx: int, sy: int, sw: int, sh: int, dx: int, dy: int) -> None:
                if sx + sw > img.width or sy + sh > img.height:
                    return
                region = img.crop((sx, sy, sx + sw, sy + sh))
                sheet.paste(region, (dx, dy), region)

            # 头部 + 帽子外层 / 身体 / 左右手臂 / 左右腿（正面合成）
            paste(8, 8, 8, 8, 4, 0)
            paste(20, 20, 8, 12, 4, 8)
            paste(44, 20, 4, 12, 0, 8)
            if img.height >= 64:
                paste(36, 52, 4, 12, 12, 8)
                paste(4, 20, 4, 12, 4, 20)
                paste(20, 52, 4, 12, 8, 20)
            else:
                paste(44, 20, 4, 12, 12, 8)
                paste(4, 20, 4, 12, 4, 20)
                paste(4, 20, 4, 12, 8, 20)
            paste(40, 8, 8, 8, 4, 0)
            cw = int(canvas.cget("width"))
            ch = int(canvas.cget("height"))
            sc = max(1, min((cw - 16) // 16, (ch - 16) // 32))
            out = sheet.resize((16 * sc, 32 * sc), _PILImage.NEAREST)
            photo = ImageTk.PhotoImage(out)
            canvas.create_image(cw // 2, ch // 2, image=photo, anchor="center")
            canvas.photo_ref = photo
        except Exception:
            try:
                canvas.create_text(int(canvas.cget("width")) // 2, int(canvas.cget("height")) // 2,
                                   text="预览失败", fill=C["dim"], font=(FONT_FAMILY, 8))
            except Exception:
                pass

    def _redraw_all_skin_previews(self) -> None:
        p = self._get_selected_skin_path()
        if hasattr(self, "home_skin_canvas"):
            self._draw_skin_preview(self.home_skin_canvas, p)
        if hasattr(self, "skin_preview_canvas"):
            self._draw_skin_preview(self.skin_preview_canvas, p)

    def _sync_skin_to_all_mc_configs(self, only_dirs: Optional[List[str]] = None,
                                     silent: bool = True, quiet_if_empty: bool = False) -> Optional[Dict[str, Any]]:
        """把当前所选皮肤同步到所有已知 MC 配置目录的 options.txt 与资源包。"""
        if v15 is None:
            return None
        p = self._get_selected_skin_path()
        if p is None or not p.is_file():
            return None
        dirs = list(only_dirs) if only_dirs is not None else self._collect_known_mc_dirs()
        if not dirs:
            return None
        try:
            info = v15.apply_local_skin_resource_pack_all(dirs, p)
        except Exception as e:
            if not silent:
                self._append_log("ERROR", f"同步皮肤到 MC 配置失败：{friendly_error(e)}")
            return None
        count = int(info.get("count") or 0)
        if count > 0:
            self._append_log("OK", f"所选皮肤已同步应用到 {count} 个 MC 配置（options.txt + 皮肤资源包）")
        elif not quiet_if_empty:
            self._append_log("WARN", "没有找到可写入的 MC 配置目录，请先选择有效的游戏目录。")
        for err in (info.get("errors") or [])[:3]:
            self._append_log("WARN", f"皮肤同步失败：{err}")
        return info

    def _select_skin_id(self, sid: str, redraw_only: bool = False) -> None:
        self.skin_selected_var.set(sid)
        p = self._get_selected_skin_path()
        title = "未选择皮肤"
        desc = ""
        if v15 is not None and sid.startswith("builtin:"):
            b = sid.split(":", 1)[1]
            info = next((x for x in v15.BUILTIN_SKINS if x["id"] == b), None)
            if info:
                title = info["name"] + "（内置主播皮肤）"
                desc = info.get("desc") or ""
        elif sid.startswith("official:"):
            title = "正版玩家：" + sid.split(":", 1)[1]
            desc = "通过 Mojang 官方接口获取的正版玩家皮肤；在游戏中使用正版登录时会自动显示官方皮肤。"
        elif sid.startswith("custom:"):
            title = sid.split(":", 1)[1]
            desc = "本地自定义 PNG 皮肤；选择后会自动同步到所有 MC 配置目录，也可点击下方按钮手动同步。"
        try:
            self.lbl_skin_name.configure(text=title)
            self.lbl_skin_desc.configure(text=desc)
            for tree, iid in ((self.skin_builtin_tree, sid), (self.skin_custom_tree, sid)):
                if tree.exists(iid):
                    tree.selection_set(iid)
                    tree.see(iid)
        except Exception:
            pass
        self._redraw_all_skin_previews()
        if not redraw_only:
            self._save_config()
            self._update_home_account_ui()
            if bool(self.skin_use_local_var.get()):
                self._sync_skin_to_all_mc_configs(silent=True)

    def _on_skin_select_builtin(self, _e=None) -> None:
        try:
            sel = self.skin_builtin_tree.selection()
        except Exception:
            sel = ()
        if sel and str(sel[0]) != self.skin_selected_var.get().strip():
            self._select_skin_id(str(sel[0]))

    def _on_skin_select_custom(self, _e=None) -> None:
        try:
            sel = self.skin_custom_tree.selection()
        except Exception:
            sel = ()
        if sel and str(sel[0]) != self.skin_selected_var.get().strip():
            self._select_skin_id(str(sel[0]))

    def _on_skin_upload(self) -> None:
        if v15 is None:
            return
        path = filedialog.askopenfilename(title="选择 Minecraft 皮肤 PNG（64×64 或 64×32）",
                                          filetypes=[("PNG 皮肤", "*.png"), ("所有文件", "*.*")], parent=self.root)
        if not path:
            return
        ok, msg = v15.validate_skin_file(path)
        if not ok:
            if not self.no_popup:
                messagebox.showwarning("皮肤无效", f"无法使用该图片：{msg}", parent=self.root)
            self._append_log("WARN", f"皮肤无效：{msg}")
            return
        try:
            dest = v15.save_custom_skin(path, self.skin_store_dir)
        except Exception as e:
            if not self.no_popup:
                messagebox.showerror("保存失败", friendly_error(e), parent=self.root)
            return
        sid = "custom:" + dest.stem
        self._skin_custom_paths[sid] = str(dest)
        self._refresh_skin_lists()
        self._select_skin_id(sid)
        self._append_log("OK", f"已添加本地皮肤：{dest.name}（{msg}）")

    def _on_skin_fetch_official(self) -> None:
        if v15 is None:
            return
        default_name = ""
        if self.account_profile and self.account_profile.get("name"):
            default_name = str(self.account_profile.get("name"))
        else:
            default_name = self.launch_player_var.get().strip()
        name = simpledialog.askstring("获取正版玩家皮肤", "输入正版 Minecraft 玩家名（Java 版）：",
                                      initialvalue=default_name if default_name != "Player" else "", parent=self.root)
        if not name or not name.strip():
            return
        nm = name.strip()
        self._append_log("STEP", f"正在从 Mojang 官方接口获取正版玩家「{nm}」的皮肤…")

        def worker() -> None:
            try:
                prof, data = v15.mojang_skin_by_name(nm)
                if not prof or not data:
                    self.queue.put(("skin_official_result", {"ok": False, "name": nm}))
                    return
                safe = re.sub(r"[^A-Za-z0-9_\-]+", "_", str(prof.get("name") or nm)).strip("_") or "player"
                self.skin_store_dir.mkdir(parents=True, exist_ok=True)
                dest = self.skin_store_dir / ("official_" + safe + ".png")
                dest.write_bytes(data)
                self.queue.put(("skin_official_result", {"ok": True, "name": str(prof.get("name") or nm),
                                                         "path": str(dest), "uuid": str(prof.get("uuid") or ""),
                                                         "from_login": False}))
            except Exception as e:
                self.queue.put(("skin_error", f"获取正版皮肤失败：{friendly_error(e)}"))

        threading.Thread(target=worker, daemon=True).start()

    def _handle_official_skin_result(self, evt: Dict[str, Any]) -> None:
        if not evt.get("ok"):
            msg = f"未找到正版玩家「{evt.get('name')}」或该玩家没有公开皮肤。"
            self._append_log("WARN", msg)
            if not self.no_popup:
                messagebox.showwarning("获取失败", msg, parent=self.root)
            return
        name = str(evt.get("name") or "player")
        path = str(evt.get("path") or "")
        sid = "official:" + name
        self._skin_custom_paths[sid] = path
        self._refresh_skin_lists()
        self._select_skin_id(sid)
        self._append_log("OK", f"已获取正版玩家「{name}」的皮肤并设为当前启动器皮肤。")

    def _on_skin_apply_to_game(self) -> None:
        if v15 is None:
            return
        p = self._get_selected_skin_path()
        if p is None or not p.is_file():
            if not self.no_popup:
                messagebox.showwarning("提示", "请先选择一个皮肤。", parent=self.root)
            return
        dirs = self._collect_known_mc_dirs()
        info = self._sync_skin_to_all_mc_configs(only_dirs=dirs, silent=False, quiet_if_empty=False)
        if info and int(info.get("count") or 0) > 0:
            applied = info.get("dirs") or []
            shown = "\n".join(applied[:8]) + ("\n…" if len(applied) > 8 else "")
            msg = (f"已将所选皮肤同步应用到 {info.get('count')} 个 MC 配置目录：\n{shown}\n\n"
                   "每个配置目录都生成并启用了 PythonMC 皮肤资源包，options.txt 已写入简体中文与资源包设置。")
            if not self.no_popup:
                messagebox.showinfo("皮肤已同步", msg, parent=self.root)
        else:
            if not self.no_popup:
                messagebox.showwarning("提示", "没有找到可写入的 MC 配置目录，请先在启动页选择或添加 MC 文件夹。", parent=self.root)

    # ------------------------------------------------------------------ 局域网共享
    def _lan_port_value(self) -> int:
        try:
            port = int(str(self.lan_port_var.get()).strip())
        except Exception:
            port = 1000
        return max(1, min(65535, port))

    def _build_lan_tab(self) -> None:
        tab = self.tab_lan_share
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(0, weight=1)
        wrapper, inner, canvas = self._make_scroll_panel(tab, C["bg"], height=200)
        wrapper.grid(row=0, column=0, sticky="nsew")

        # ---- 状态卡片 ----
        status = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        status.pack(fill="x", pady=(0, 10))
        srow = tk.Frame(status, bg=C["panel"])
        srow.pack(fill="x", padx=16, pady=(12, 4))
        left = tk.Frame(srow, bg=C["panel"])
        left.pack(side="left", fill="x", expand=True)
        self.lbl_lan_state = tk.Label(left, text="○ 未启动", font=(FONT_FAMILY, 13, "bold"),
                                      fg=C["muted"], bg=C["panel"], anchor="w")
        self.lbl_lan_state.pack(anchor="w")
        self.lbl_lan_url = tk.Label(left, text="点击右侧按钮开启局域网服务器", font=(FONT_FAMILY, 15, "bold"),
                                    fg=C["accent"], bg=C["panel"], anchor="w", justify="left", wraplength=640)
        self.lbl_lan_url.pack(anchor="w", pady=(3, 0))
        self.lbl_lan_urls = tk.Label(left, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                     anchor="w", justify="left", wraplength=640)
        self.lbl_lan_urls.pack(anchor="w", pady=(2, 0))
        btns = tk.Frame(srow, bg=C["panel"])
        btns.pack(side="right", anchor="n")
        self.btn_lan_toggle = self.make_button(btns, "开启局域网服务器", self._on_lan_toggle,
                                               kind="accent", font_size=10, padx=12, pady=7)
        self.btn_lan_toggle.pack(fill="x", pady=(0, 6))
        b2 = tk.Frame(btns, bg=C["panel"])
        b2.pack(fill="x")
        self.btn_lan_copy = self.make_button(b2, "复制服务器链接", self._on_lan_copy_url, font_size=8, padx=7, pady=4)
        self.btn_lan_copy.pack(side="left", padx=(0, 4))
        self.make_button(b2, "打开页面", self._on_lan_open_page, font_size=8, padx=7, pady=4).pack(side="left", padx=(0, 4))
        self.make_button(b2, "刷新共享列表", self._on_lan_refresh, font_size=8, padx=7, pady=4).pack(side="left")
        self.make_button(btns, "打开万维网服务器 EXE", self._on_open_web_server, font_size=8, padx=8, pady=4).pack(fill="x", pady=(6, 0))

        info = tk.Frame(status, bg=C["panel"])
        info.pack(fill="x", padx=16, pady=(4, 12))
        tk.Label(info, text="局域网里的电脑用浏览器打开上面的网址，就能下载：① Minecraft 完整版本包（版本 + 依赖库 + 资源 + 匹配 Java + 启动脚本，全部在一个文件夹里，首次启动自动创建桌面图标）；② 单独的 Java；③ 大号皮肤资源包；④ 启动器 EXE / MSI / 命令行版。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left", wraplength=980).pack(fill="x")

        # ---- 共享选项 ----
        opts = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        opts.pack(fill="x", pady=(0, 10))
        # 服务端地址选择（多网卡 / 虚拟网卡时选择真正连局域网的地址）
        iprow = tk.Frame(opts, bg=C["panel"])
        iprow.pack(fill="x", padx=16, pady=(10, 4))
        tk.Label(iprow, text="服务端地址（其他电脑用这个地址访问）", font=(FONT_FAMILY, 9, "bold"),
                 fg=C["text"], bg=C["panel"]).pack(side="left")
        self.lan_ip_cb = ui_combo(iprow, self.lan_ip_var, [], width=46)
        self.lan_ip_cb.pack(side="left", padx=(8, 6))
        self.lan_ip_cb.bind("<<ComboboxSelected>>", self._on_lan_ip_changed)
        self.make_button(iprow, "刷新地址", self._on_lan_refresh_ip, font_size=8, padx=7, pady=3).pack(side="left", padx=(0, 4))
        self.make_button(iprow, "检测服务端", self._on_lan_diagnose, font_size=8, padx=7, pady=3).pack(side="left")
        self.lan_auto_chk = ttk.Checkbutton(opts, text="启动器打开时自动开启局域网服务端（推荐：这样随时都能连上服务器链接）",
                                            variable=self.lan_auto_start_var, style="Card.TCheckbutton",
                                            command=self._on_lan_auto_changed)
        self.lan_auto_chk.pack(anchor="w", padx=16, pady=(0, 4))
        orow = tk.Frame(opts, bg=C["panel"])
        orow.pack(fill="x", padx=16, pady=(4, 6))
        tk.Label(orow, text="监听端口", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(orow, self.lan_port_var, width=7).pack(side="left", padx=(6, 12), ipady=3)
        ttk.Checkbutton(orow, text="版本包包含资源文件 assets（推荐，包更大但可直接玩）",
                        variable=self.lan_include_assets_var, style="Card.TCheckbutton").pack(side="left", padx=(0, 12))
        ttk.Checkbutton(orow, text="版本包包含 MOD 文件夹",
                        variable=self.lan_include_mods_var, style="Card.TCheckbutton").pack(side="left")
        self.lbl_lan_diag = tk.Label(opts, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                     anchor="w", justify="left", wraplength=980)
        self.lbl_lan_diag.pack(fill="x", padx=16, pady=(0, 4))
        tk.Label(opts, text="服务端实际监听所有网卡（0.0.0.0），这里选择的是对外显示和「复制服务器链接」使用的地址；本机有多块网卡（Wi-Fi、有线、虚拟机、WSL）时请选正在联网的那一个。端口被占用会自动改用下一个空闲端口并同步更新链接；以管理员身份运行时自动放行 Windows 防火墙。修改端口或勾选项后，需要点「停止」再「开启」并刷新共享列表。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left", wraplength=980).pack(fill="x", padx=16, pady=(0, 10))

        # ---- 共享内容一览 ----
        summ = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        summ.pack(fill="x", pady=(0, 10))
        tk.Label(summ, text="本次共享内容", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w", padx=16, pady=(10, 4))
        self.lbl_lan_summary = tk.Label(summ, text="尚未刷新共享列表。点击「刷新共享列表」查看当前游戏目录里的版本、Java 与启动器文件。",
                                        font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"], anchor="w", justify="left", wraplength=980)
        self.lbl_lan_summary.pack(fill="x", padx=16, pady=(0, 12))

        # ---- 防火墙提醒 ----
        tips = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        tips.pack(fill="x", pady=(0, 10))
        tk.Label(tips, text="使用提示（老电脑 / Win7 也能用）", font=(FONT_FAMILY, 10, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w", padx=16, pady=(10, 4))
        tips_text = ("• 另一台电脑必须和本机连同一个路由器 / Wi-Fi / 手机热点；在它的浏览器地址栏输入本页显示的网址（不要输 127.0.0.1）。\n"
                     "• 端口被占用时会自动换到下一个空闲端口，本页网址会同步变化，请以页面实际显示的为准。\n"
                     "• 以管理员身份运行时，开启服务器会自动在 Windows 防火墙放行当前端口（仅允许本地局域网访问）；不是管理员时首次开启可能弹窗，请选「专用网络」并点「允许访问」。\n"
                     "• 完整版本包采用边打包边发送，不占本机额外磁盘空间；下载期间请保持启动器和本页面开启。\n"
                     "• 包内启动脚本使用自带的 Java 运行环境，解压后双击「启动Minecraft.bat」即可；首次运行自动在桌面创建带草方块图标的快捷方式。\n"
                     "• 包内 options.txt 已写入 lang:zh_cn（简体中文）并自动装载 PythonMC 大号皮肤资源包。\n"
                     "• 共享仅在局域网内可见，停止服务器后网址立即失效。")
        tk.Label(tips, text=tips_text, font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w",
                 justify="left", wraplength=980).pack(fill="x", padx=16, pady=(0, 10))

        inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]
        self._refresh_lan_ip_choices()
        self._update_lan_ui()

    def _lan_local_urls(self, port: Optional[int] = None) -> List[str]:
        p = int(port or self._lan_port_value())
        if lan is None:
            return []
        sel = self._selected_lan_ip()
        ips = lan.get_lan_ipv4_addresses()
        if sel:
            ips = [sel] + [x for x in ips if x != sel]
        return ["http://%s:%d/" % (ip, p) for ip in ips]

    def _refresh_lan_ip_choices(self) -> None:
        """刷新「服务端地址」下拉框（默认出口网卡 / 192.168 等局域网地址优先）。"""
        if lan is None or not hasattr(self, "lan_ip_cb"):
            return
        try:
            infos = lan.get_lan_interfaces()
        except Exception:
            infos = []
        want = self._selected_lan_ip() or str(getattr(self, "_lan_ip_cfg", "") or "")
        values: List[str] = []
        mapping: Dict[str, str] = {}
        selected_label = None
        last_ips = set()
        for inf in infos:
            ip = str(inf.get("ip") or "")
            label = str(inf.get("label") or ip)
            values.append(label)
            mapping[label] = ip
            last_ips.add(ip)
            if want and ip == want:
                selected_label = label
        if not values:
            fallback = "（未检测到局域网 IP，仅本机 127.0.0.1 可用）"
            values = [fallback]
            mapping[fallback] = ""
            selected_label = fallback
        elif selected_label is None:
            selected_label = values[0]
        self.lan_ip_map = mapping
        try:
            self.lan_ip_cb["values"] = values
            self.lan_ip_var.set(selected_label)
        except Exception:
            pass
        self._lan_ip_cfg = mapping.get(selected_label, "")
        # 同步服务端页的外网 IP 下拉框（如果已经创建）
        try:
            if hasattr(self, "server_ip_cb"):
                self._refresh_server_ip_choices()
        except Exception:
            pass

    def _on_lan_ip_changed(self, _e=None) -> None:
        ip = self._selected_lan_ip()
        self._lan_ip_cfg = ip
        srv = self.lan_server
        if srv is not None:
            try:
                srv.preferred_ip = ip
            except Exception:
                pass
        self._save_config()
        self._update_lan_ui()
        self._update_lan_summary()
        if srv is not None and srv.running:
            self._append_log("OK", "服务端地址已切换为 %s，服务器链接：%s" % (ip or "自动", srv.primary_url()))
            self._refresh_server_ip_choices()
            self._update_server_ui()
        else:
            self._append_log("INFO", "已选择服务端地址：%s" % (ip or "自动选择默认出口网卡"))

    def _on_lan_refresh_ip(self) -> None:
        self._refresh_lan_ip_choices()
        ip = self._selected_lan_ip()
        self._lan_ip_cfg = ip
        srv = self.lan_server
        if srv is not None:
            try:
                srv.preferred_ip = ip
            except Exception:
                pass
        self._save_config()
        self._update_lan_ui()
        self._update_lan_summary()
        self._append_log("INFO", "已刷新本机局域网地址：%s" % (ip or "未检测到局域网 IP"))

    def _on_lan_auto_changed(self) -> None:
        self._save_config()
        if self.lan_auto_start_var.get():
            self._append_log("INFO", "已开启「启动器打开时自动开启局域网服务端」。")
            srv = self.lan_server
            if srv is None or not srv.running:
                self.root.after(100, lambda: self._start_lan_server(auto=True))
        else:
            self._append_log("INFO", "已关闭「启动器打开时自动开启局域网服务端」；当前服务端不会被自动停止。")

    def _auto_start_lan(self) -> None:
        if getattr(self, "_restarting", False):
            return
        try:
            if not bool(self.lan_auto_start_var.get()):
                return
            if self.lan_server is not None and self.lan_server.running:
                return
            self._start_lan_server(auto=True)
        except Exception as e:
            self._append_log("WARN", "自动开启局域网服务端失败：%s" % friendly_error(e))

    def _lan_log(self, msg: str) -> None:
        """供局域网服务器线程回调，统一投递到 UI 队列。"""
        try:
            self.queue.put(("log", "INFO", str(msg)))
        except Exception:
            pass

    def _build_lan_snapshot(self) -> Dict[str, Any]:
        """收集当前游戏目录、版本、Java、启动器文件、皮肤等，生成局域网共享快照。"""
        raw_dir = self.home_dir_var.get().strip() or self.mc_dir_var.get().strip()
        gd = normalize_mc_dir_path(raw_dir) or Path(raw_dir or str(DEFAULT_MC_DIR))
        versions: List[str] = []
        if gd.is_dir():
            try:
                versions = list_installed_mc_versions(str(gd))
            except Exception:
                versions = []
        extra_dirs: List[str] = []
        for cand in (self.java_dir_var.get().strip(),):
            if cand:
                extra_dirs.append(cand)
        javas: List[Dict[str, Any]] = []
        seen_home = set()
        try:
            installs = discover_java_installations(str(gd) if gd.is_dir() else None, extra_dirs)
        except Exception:
            installs = []
        for inst in installs:
            exe = str(inst.get("path") or "")
            if not exe:
                continue
            home = lan.java_home_from_exe(exe) if lan is not None else None
            if home is None or not Path(home).is_dir():
                continue
            key = str(home).lower() if os.name == "nt" else str(home)
            if key in seen_home:
                continue
            seen_home.add(key)
            javas.append({"path": exe, "home": str(home), "major": inst.get("major")})
        javas.sort(key=lambda j: (j.get("major") is not None, j.get("major") or 0), reverse=True)
        for i, j in enumerate(javas):
            j["id"] = "j%d" % i
        launcher_files: List[Dict[str, Any]] = []
        if lan is not None:
            try:
                launcher_files = lan.discover_launcher_files(
                    APP_HOME_DIR, sys.executable if getattr(sys, "frozen", False) else None)
            except Exception:
                launcher_files = []
        # 皮肤：当前所选皮肤，否则使用内置默认
        skin_png = ""
        try:
            sp = self._get_selected_skin_path()
            if sp is not None and sp.is_file():
                skin_png = str(sp)
        except Exception:
            pass
        assets_dir = ""
        for cand in (APP_HOME_DIR / "assets", SCRIPT_DIR / "assets", SCRIPT_DIR.parent / "assets"):
            try:
                if (cand / "skins").is_dir():
                    assets_dir = str(cand)
                    break
            except Exception:
                continue
        if not assets_dir and v15 is not None:
            try:
                p = v15.asset_path("grass_block.png", APP_HOME_DIR, SCRIPT_DIR)
                if p is not None:
                    assets_dir = str(p.parent)
            except Exception:
                pass
        if not skin_png and assets_dir:
            cand = Path(assets_dir) / "skins" / "zi_min.png"
            if cand.is_file():
                skin_png = str(cand)
        icon_ico = ""
        icon_png = ""
        for base in (assets_dir, str(APP_HOME_DIR), str(SCRIPT_DIR), str(SCRIPT_DIR.parent)):
            if not base:
                continue
            for ext, key in (("ico", "icon_ico"), ("png", "icon_png")):
                cand = Path(base) / ("grass_block." + ext) if base == assets_dir else Path(base) / "assets" / ("grass_block." + ext)
                if cand.is_file():
                    if key == "icon_ico" and not icon_ico:
                        icon_ico = str(cand)
                    if key == "icon_png" and not icon_png:
                        icon_png = str(cand)
        if not icon_ico and v15 is not None:
            try:
                p = v15.asset_path("grass_block.ico", APP_HOME_DIR, SCRIPT_DIR)
                if p is not None:
                    icon_ico = str(p)
            except Exception:
                pass
        if not icon_png and v15 is not None:
            try:
                p = v15.asset_path("grass_block.png", APP_HOME_DIR, SCRIPT_DIR)
                if p is not None:
                    icon_png = str(p)
            except Exception:
                pass
        try:
            mem = int(str(self.launch_mem_var.get()).strip() or 2048)
        except Exception:
            mem = 2048
        mem = max(256, min(65536, mem))
        self._lan_snapshot_version += 1
        snap: Dict[str, Any] = {
            "token": "t%d" % self._lan_snapshot_version,
            "game_dir": str(gd),
            "version_ids": versions,
            "javas": javas,
            "launcher_files": launcher_files,
            "player": self.launch_player_var.get().strip() or "Player",
            "memory_mb": mem,
            "skin_png": skin_png,
            "assets_dir": assets_dir,
            "icon_ico": icon_ico,
            "icon_png": icon_png,
            "app_home": str(APP_HOME_DIR),
            "module_dir": str(SCRIPT_DIR.parent),
            "include_assets": bool(self.lan_include_assets_var.get()),
            "include_mods": bool(self.lan_include_mods_var.get()),
            "web_theme": getattr(self, "ui_theme_key", "dark"),
            "launch_spec_builder": self._make_portable_launch_spec,
            "launcher_version": APP_VERSION,
        }
        self._lan_snapshot_cache = snap
        return snap

    def _make_portable_launch_spec(self, game_dir: Any, version_id: str, java_exe: Any, player: str, memory_mb: int) -> Dict[str, Any]:
        """为局域网版本包生成可移植启动参数（{GAME} / {JAVA} 占位符）与所需库文件列表。"""
        gd = Path(str(game_dir)).expanduser()
        vid = str(version_id)
        jexe = str(java_exe or "").strip()
        if not jexe or not Path(jexe).is_file():
            raise DownloadError("找不到可用的 Java：%s" % jexe)
        if lan is None:
            raise DownloadError("局域网模块不可用")
        merged, chain = _load_version_chain(gd, vid)
        client_jar: Optional[Path] = None
        for cid, _data in chain:
            p = gd / "versions" / str(cid) / (str(cid) + ".jar")
            if p.is_file():
                client_jar = p
                break
        if client_jar is None:
            raise DownloadError("缺少客户端 jar，请先在启动器中补齐该版本的文件")
        files = _collect_launch_files(merged, gd, client_jar)
        if files.get("missing"):
            miss = list(dict.fromkeys(files["missing"]))
            raise DownloadError("缺少 %d 个依赖库（例如 %s），请先在启动器中补齐该版本" % (len(miss), miss[0]))
        plan = build_minecraft_launch(gd, vid, player_name=player or "Player", java_exe=jexe,
                                      max_mem_mb=int(memory_mb or 2048))
        jhome = lan.java_home_from_exe(jexe)
        if jhome is None:
            jhome = Path(jexe).parent.parent
        lib_rels: List[str] = []
        for pstr in list(files.get("classpath") or []) + [str(x) for x in (files.get("native_jars") or [])]:
            try:
                rel = Path(str(pstr)).resolve().relative_to(gd.resolve()).as_posix()
            except Exception:
                continue
            if rel.startswith("libraries/") and rel not in lib_rels:
                lib_rels.append(rel[len("libraries/"):])
        ai = merged.get("assetIndex") if isinstance(merged.get("assetIndex"), dict) else {}
        asset_id = str(ai.get("id") or merged.get("assets") or "legacy")
        portable = lan.make_portable_argv(list(plan.get("argv") or []), jexe, str(jhome), str(gd))
        return {
            "version_id": vid,
            "player": plan.get("player") or player or "Player",
            "java_major": plan.get("java_major"),
            "required_java": plan.get("required_java"),
            "chain_ids": [c[0] for c in chain],
            "asset_id": asset_id,
            "library_rels": lib_rels,
            "portable_argv": portable,
            "warnings": list(plan.get("warnings") or []),
        }

    def _on_lan_toggle(self) -> None:
        srv = self.lan_server
        if srv is not None and srv.running:
            self._stop_lan_server()
        else:
            self._start_lan_server()

    def _start_lan_server(self, auto: bool = False) -> None:
        if lan is None:
            msg = "局域网模块 pymc_lan_server.py 加载失败，请确认源码文件完整。"
            self._append_log("ERROR", msg)
            if not self.no_popup and not auto:
                messagebox.showerror("局域网服务器", msg, parent=self.root)
            return
        if self.lan_server is not None and self.lan_server.running:
            return
        port = self._lan_port_value()
        self.lan_port_var.set(str(port))
        if not auto:
            self._append_log("STEP", "正在收集可共享的版本、Java 与启动器文件…")
        try:
            snap = self._build_lan_snapshot()
        except Exception as e:
            self._append_log("ERROR", f"收集共享内容失败：{friendly_error(e)}")
            return
        self._refresh_lan_ip_choices()
        selected_ip = self._selected_lan_ip()
        try:
            srv = lan.LanShareServer(port=port, snapshot_getter=lambda: self._lan_snapshot_cache or {},
                                     log_cb=self._lan_log, preferred_ip=selected_ip,
                                     web_theme=getattr(self, "ui_theme_key", "dark"))
            srv.start()
        except Exception as e:
            self._append_log("ERROR", f"开启局域网服务器失败：{friendly_error(e)}")
            if not self.no_popup and not auto:
                messagebox.showerror("开启失败", friendly_error(e), parent=self.root)
            self._update_lan_ui()
            return
        self.lan_server = srv
        try:
            # 后台预热版本/Java 大小缓存，朋友第一次打开网页时无需等待统计
            threading.Thread(target=lambda: (srv.version_items(), srv.java_items()), name="pymc-lan-warm", daemon=True).start()
        except Exception:
            pass
        if not srv.preferred_ip:
            try:
                srv.preferred_ip = srv.primary_ip()
            except Exception:
                pass
        if srv.port != port:
            self.lan_port_var.set(str(srv.port))
            self._append_log("WARN", f"端口 {port} 已被占用，已自动检测并改用空闲端口 {srv.port}，服务器链接已同步更新。")
        self._lan_diag_result = None
        self._save_config()
        self._update_lan_ui()
        self._update_lan_summary()
        urls = srv.urls()
        if urls:
            self._append_log("OK", ("已自动开启局域网服务端：" if auto else "局域网服务器已开启：") + "  ".join(urls))
            self._append_log("INFO", "局域网里的电脑用浏览器打开上面的链接，即可下载版本完整包、Java、启动脚本和启动器；点「复制服务器链接」可复制当前实际地址。")
        else:
            self._append_log("WARN", f"局域网服务器已在端口 {srv.port} 启动，但未检测到局域网 IP。请检查网络连接（本机仍可访问 http://127.0.0.1:{srv.port}/）。")

    def _stop_lan_server(self) -> None:
        srv = self.lan_server
        if srv is not None:
            try:
                srv.stop()
            except Exception:
                pass
        self.lan_server = None
        self._lan_diag_result = None
        try:
            if hasattr(self, "lbl_lan_diag"):
                self.lbl_lan_diag.configure(text="")
        except Exception:
            pass
        self._update_lan_ui()
        self._append_log("INFO", "局域网服务器已停止，共享链接已失效。")

    def _on_lan_refresh(self) -> None:
        try:
            self._build_lan_snapshot()
            if self.lan_server is not None:
                self.lan_server._size_cache.clear()  # type: ignore[attr-defined]
                self.lan_server._version_info_cache = {"token": None, "items": []}  # type: ignore[attr-defined]
            self._refresh_lan_ip_choices()
            self._update_lan_ui()
            self._update_lan_summary()
            self._append_log("OK", "局域网共享列表已刷新。")
        except Exception as e:
            self._append_log("ERROR", f"刷新共享列表失败：{friendly_error(e)}")

    def _on_lan_copy_url(self) -> None:
        srv = self.lan_server
        if srv is None or not srv.running:
            # 没有服务端时先自动开启，避免复制到一个打不开的链接
            self._append_log("INFO", "局域网服务端尚未开启，正在自动开启后再复制服务器链接…")
            self._start_lan_server(auto=True)
            srv = self.lan_server
        if srv is None or not srv.running:
            msg = "服务器没有成功启动，无法复制服务器链接；请查看日志里的错误原因。"
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showerror("复制服务器链接", msg, parent=self.root)
            return
        url = srv.primary_url()
        try:
            self.root.clipboard_clear()
            self.root.clipboard_append(url)
            self.root.update_idletasks()
            self._append_log("OK", f"已复制服务器链接：{url}")
            try:
                self.lbl_lan_diag.configure(text=f"已复制服务器链接：{url}（服务端正在运行，其他电脑可直接打开）", fg=C["green"])
            except Exception:
                pass
        except Exception as e:
            self._append_log("ERROR", f"复制到剪贴板失败：{friendly_error(e)}")

    def _on_lan_open_page(self) -> None:
        srv = self.lan_server
        if srv is None or not srv.running:
            self._start_lan_server(auto=True)
            srv = self.lan_server
        if srv is None or not srv.running:
            if not self.no_popup:
                messagebox.showwarning("局域网服务器", "局域网服务端未能启动，请查看日志。", parent=self.root)
            return
        try:
            webbrowser.open(srv.primary_url())
        except Exception as e:
            self._append_log("ERROR", f"打开浏览器失败：{friendly_error(e)}")

    def _on_open_web_server(self) -> None:
        try:
            exe_name = "PythonMC万维网服务器.exe"
            candidates = [APP_HOME_DIR / exe_name]
            if getattr(sys, "frozen", False):
                candidates.append(Path(sys.executable).resolve().parent / exe_name)
            for p in candidates:
                if p.is_file():
                    subprocess.Popen([str(p)], cwd=str(p.parent))
                    self._append_log("OK", f"已启动独立万维网服务器：{p}")
                    return
            script = Path(__file__).resolve().parent / "PythonMC万维网服务器.py"
            if script.is_file():
                subprocess.Popen([sys.executable, str(script)], cwd=str(script.parent))
                self._append_log("OK", f"已启动万维网服务器脚本：{script}")
                return
            msg = f"没有找到 {exe_name}。请把它放在启动器同目录，或下载完整压缩包。"
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showwarning("万维网服务器", msg, parent=self.root)
        except Exception as e:
            self._append_log("ERROR", f"启动万维网服务器失败：{friendly_error(e)}")

    def _on_lan_diagnose(self) -> None:
        def worker() -> None:
            try:
                if lan is None:
                    res = {"ok": False, "title": "局域网模块不可用", "lines": ["pymc_lan_server.py 未加载，无法检测。"]}
                else:
                    res = lan.diagnose_lan_server(self.lan_server)
            except Exception as e:
                res = {"ok": False, "title": "检测失败", "lines": [friendly_error(e)]}
            try:
                self.queue.put(("lan_diag", res))
            except Exception:
                pass
        self._append_log("STEP", "正在检测局域网服务端是否可连接…")
        threading.Thread(target=worker, name="pymc-lan-diag", daemon=True).start()

    def _handle_lan_diag(self, res: Dict[str, Any]) -> None:
        self._lan_diag_result = res
        title = str(res.get("title") or "检测结果")
        lines = list(res.get("lines") or [])
        ok = bool(res.get("ok"))
        text = "【%s】\n%s" % (title, "\n".join("• " + str(x) for x in lines))
        try:
            self.lbl_lan_diag.configure(text=text, fg=C["green"] if ok else C["yellow"])
        except Exception:
            pass
        for ln in lines:
            self._append_log("OK" if ok else "WARN", str(ln))

    def _update_lan_ui(self) -> None:
        srv = self.lan_server
        running = srv is not None and srv.running
        port = srv.port if running else self._lan_port_value()
        try:
            if running:
                primary = srv.primary_url()
                urls = srv.urls()
                self.lbl_lan_state.configure(text="● 运行中 · 端口 %d · 共享中" % port, fg=C["green"])
                self.btn_lan_toggle.configure(text="停止局域网服务器")
                self.lbl_lan_url.configure(text=primary)
                others = [u for u in urls if u != primary]
                if others:
                    self.lbl_lan_urls.configure(text="当前选中的服务端地址已用于复制；其他可用地址：" + "  ".join(others))
                else:
                    self.lbl_lan_urls.configure(text="局域网内的电脑在浏览器打开上面的链接即可下载；左上「服务端地址」可切换网卡。")
            else:
                urls = self._lan_local_urls(port)
                self.lbl_lan_state.configure(text="○ 未启动（其他电脑现在连不上，点开启或复制链接会自动启动）", fg=C["muted"])
                self.btn_lan_toggle.configure(text="开启局域网服务器（端口 %d）" % port)
                if urls:
                    self.lbl_lan_url.configure(text=urls[0])
                    self.lbl_lan_urls.configure(text="当前未开启；点「开启局域网服务器」或「复制服务器链接」会自动启动服务端并复制实际链接。")
                else:
                    self.lbl_lan_url.configure(text="点击开启后显示服务器链接")
                    self.lbl_lan_urls.configure(text="未检测到局域网 IP，请检查网络连接。")
            if hasattr(self, "lbl_lan_diag") and not self._lan_diag_result:
                self.lbl_lan_diag.configure(
                    text="提示：点「复制服务器链接」会自动先开启服务端；如果另一台电脑还是打不开，点「检测服务端」查看原因和解决方法。",
                    fg=C["muted"])
        except Exception:
            pass

    def _update_lan_summary(self) -> None:
        snap = self._lan_snapshot_cache
        if not snap or not hasattr(self, "lbl_lan_summary"):
            return
        versions = list(snap.get("version_ids") or [])
        javas = list(snap.get("javas") or [])
        launchers = list(snap.get("launcher_files") or [])
        v_txt = "、".join(versions[:10]) + (" 等" if len(versions) > 10 else "") if versions else "无（请先在启动器里下载版本）"
        j_txt = "、".join("Java %s" % (j.get("major") or "?") for j in javas) if javas else "未检测到 Java（版本包需要 Java）"
        l_txt = "、".join(str(l.get("name") or "") for l in launchers) if launchers else "暂无可分享的启动器 EXE / MSI"
        lines = [
            "游戏目录：%s" % snap.get("game_dir", ""),
            "可下载版本（%d 个）：%s" % (len(versions), v_txt),
            "可打包的 Java（%d 个）：%s" % (len(javas), j_txt),
            "可下载的启动器文件：%s" % l_txt,
            "版本包内容：版本文件 + 依赖库 + %s + %s + 匹配 Java + 启动脚本（自动创建桌面图标）" % (
                "资源文件" if snap.get("include_assets", True) else "仅资源索引",
                "MOD 文件夹" if snap.get("include_mods", True) else "不含 MOD"),
            "启动配置：options.txt 写入 lang:zh_cn（简体中文）并自动装载大号皮肤资源包（%d 款内置主播皮肤）" % (
                len(v15.BUILTIN_SKINS) if v15 is not None else 20),
        ]
        srv = self.lan_server
        if srv is not None and srv.running:
            lines.append("服务器链接：%s（已选服务端地址 %s）" % (srv.primary_url(), srv.primary_ip()))
            if getattr(srv, "port_changed", False):
                lines.append("端口检测：原端口 %d 已被占用，已自动改用端口 %d" % (srv.requested_port, srv.port))
            fw = getattr(srv, "firewall_status", "")
            if fw:
                lines.append("防火墙：" + fw)
        else:
            lines.append("服务端状态：未启动（点「复制服务器链接」会自动开启；开启自动启动选项后每次打开启动器都会自动运行）")
            lines.append("已选服务端地址：%s" % (self._selected_lan_ip() or "自动选择默认出口网卡"))
        try:
            self.lbl_lan_summary.configure(text="\n".join(lines))
        except Exception:
            pass

    # ------------------------------------------------------------------ Minecraft 联机服务端（v1.5.8.0）
    def _server_dir_path(self) -> Path:
        raw = self.server_dir_var.get().strip() if hasattr(self, "server_dir_var") else ""
        if not raw:
            raw = str(Path(DEFAULT_BASE_DIR) / "Server")
        return Path(raw).expanduser()

    def _server_kind_label(self) -> str:
        return self.server_kind_var.get().strip() if hasattr(self, "server_kind_var") else "原版 Vanilla"

    def _estimate_server_java(self, mc: Optional[str] = None) -> int:
        mc = str(mc if mc is not None else (self.server_version_var.get() if hasattr(self, "server_version_var") else "")).strip()
        m = re.match(r"^1\.(\d+)(?:\.(\d+))?", mc)
        try:
            if m:
                minor = int(m.group(1)); patch = int(m.group(2) or 0)
                if minor <= 16:
                    return 8
                if minor <= 19:
                    return 17
                if minor == 20 and patch <= 4:
                    return 17
                return 21
            if mc and int(mc.split(".")[0]) >= 26:
                return 21
        except Exception:
            pass
        return 8

    def _refresh_server_versions(self) -> None:
        if not hasattr(self, "server_version_cb"):
            return
        manifest_releases: List[str] = []
        try:
            for v in (self.mc_manifest or {}).get("versions") or []:
                if isinstance(v, dict) and v.get("type") == "release" and v.get("id"):
                    manifest_releases.append(str(v["id"]))
        except Exception:
            manifest_releases = []
        cur = self.server_version_var.get().strip()
        if manifest_releases:
            values = manifest_releases
            if (not getattr(self, "_server_version_user_set", False)) or cur not in values:
                latest = ""
                try:
                    latest = str((self.mc_manifest or {}).get("latest", {}).get("release") or "")
                except Exception:
                    latest = ""
                self.server_version_var.set(latest if latest in values else values[0])
        else:
            # 版本清单还没加载完（或离线）：先用本机已安装的正式版本号兜底，过滤掉整合包/自制版本名
            values = []
            try:
                gd = normalize_mc_dir_path(self.home_dir_var.get().strip() or self.mc_dir_var.get().strip())
                if gd is not None:
                    for v in list_installed_mc_versions(str(gd)):
                        if re.match(r"^\d+(?:\.\d+)+$", str(v).strip()):
                            values.append(str(v).strip())
            except Exception:
                values = []
            if cur and not re.match(r"^\d+(?:\.\d+)+$", cur):
                cur = ""
                self.server_version_var.set("")
            if cur and cur not in values:
                values = [cur] + values
            if not cur and values:
                self.server_version_var.set(values[0])
        try:
            self.server_version_cb["values"] = values
        except Exception:
            pass
        self._update_server_meta_hint()
        self._update_server_ui()

    def _update_server_meta_hint(self) -> None:
        label = self._server_kind_label()
        desc = ""
        kind = self._selected_server_kind()
        mc = self.server_version_var.get().strip() if hasattr(self, "server_version_var") else ""
        if srvmgr is not None:
            info = srvmgr.SERVER_KIND_BY_LABEL.get(label)
            if info:
                desc = info.get("desc") or ""
        desc_color = C["dim"]
        if kind == "hybrid" and srvmgr is not None:
            core = srvmgr.hybrid_core_info(mc)
            if core:
                desc = ("混合服：Bukkit / Spigot / Paper 插件放进 plugins/，%s MOD 放进 mods/，两类可同时加载。"
                        "当前 Minecraft %s 将使用 %s（%s）混合核心。"
                        % (core.get("loader_name") or "", mc, core.get("core_name") or "",
                           core.get("loader_name") or ""))
                desc_color = C["green"]
            else:
                desc = ("混合服当前不支持 Minecraft %s；已支持版本：%s。请把右上角 Minecraft 版本改成支持的版本，"
                        "或改选 Paper 插件服务端。" % (mc or "未选择", srvmgr.HYBRID_SUPPORTED_DESC))
                desc_color = C["red"]
        req = self._estimate_server_java(mc)
        try:
            self.lbl_server_kind_desc.configure(text="服务端说明：" + (desc or "请选择服务端类型"), fg=desc_color)
        except Exception:
            pass
        meta = {}
        try:
            meta = srvmgr.read_server_meta(self._server_dir_path()) if srvmgr is not None else {}
        except Exception:
            meta = {}
        if meta and str(meta.get("mc_version") or "") == mc and str(meta.get("kind") or "") == self._selected_server_kind():
            try:
                req = int(meta.get("required_java") or req)
            except Exception:
                pass
        try:
            self.lbl_server_java_req.configure(text="Minecraft %s 约需 Java %s（安装时自动使用匹配的 Java）" % (mc or "?", req))
        except Exception:
            pass
        try:
            if self._server_installed_matches():
                extra = ""
                if kind == "hybrid" and meta:
                    extra = "（%s %s）" % (meta.get("hybrid_core_name") or "", meta.get("loader_version") or "")
                self.lbl_server_install_state.configure(
                    text="已安装匹配的服务端：%s%s · Minecraft %s（可直接开启；重新点击「下载 / 更新服务端」可覆盖更新）" % (label, extra, mc),
                    fg=C["green"])
            else:
                self.lbl_server_install_state.configure(
                    text="尚未安装：%s · Minecraft %s（点击「开启服务端（一键开服）」会自动下载安装并启动）" % (label, mc or "未选择版本"),
                    fg=C["yellow"])
        except Exception:
            pass

    def _on_server_kind_changed(self, _e=None) -> None:
        self._update_server_meta_hint()
        self._save_config()
        self._update_server_ui()
        self._append_log("INFO", "服务端类型已切换为：%s" % self._server_kind_label())
        if self._selected_server_kind() == "hybrid" and srvmgr is not None:
            mc = self.server_version_var.get().strip() if hasattr(self, "server_version_var") else ""
            core = srvmgr.hybrid_core_info(mc)
            if core:
                self._append_log("INFO", "混合服将使用 %s %s 核心：插件放 plugins/，MOD 放 mods/，可同时加载。"
                                 % (core.get("core_name") or "", core.get("loader_name") or ""))
            else:
                msg = srvmgr.hybrid_unsupported_message(mc)
                self._append_log("WARN", msg.replace("\n", " "))
                if not self.no_popup:
                    messagebox.showwarning("混合服版本提示", msg, parent=self.root)
        if hasattr(self, "plugin_installed_tree"):
            self._refresh_plugin_tab()

    def _on_server_version_changed(self, _e=None) -> None:
        self._server_version_user_set = True
        self._update_server_meta_hint()
        self._save_config()
        self._update_server_ui()

    def _refresh_server_java_choices(self) -> None:
        if not hasattr(self, "server_java_cb"):
            return
        auto_label = "自动匹配（按服务端版本选择 Java）"
        values = [auto_label]
        mapping: Dict[str, str] = {auto_label: ""}
        used = set()
        prev_path = self._selected_server_java()
        cfg_path = str(getattr(self, "_server_java_cfg", "") or "")
        for inst in list(getattr(self, "home_java_items", []) or []):
            path = str(inst.get("path") or "")
            if not path:
                continue
            major = inst.get("major")
            label = "Java %s · %s" % (major if major else "?", path)
            base = label
            n = 2
            while label in used:
                label = "%s (%d)" % (base, n)
                n += 1
            used.add(label)
            values.append(label)
            mapping[label] = path
        self.server_java_map = mapping
        try:
            self.server_java_cb["values"] = values
        except Exception:
            pass
        chosen = auto_label
        for label, path in mapping.items():
            if not path:
                continue
            if path == prev_path or path == cfg_path:
                chosen = label
                break
        self.server_java_var.set(chosen)
        try:
            count = len([v for v in values if v != auto_label])
            if count:
                self.lbl_server_java_hint.configure(
                    text="已检测到 %d 个 Java；保持自动匹配最省心，也可以手动固定某个版本。" % count)
            else:
                self.lbl_server_java_hint.configure(
                    text="未检测到 Java：请先在「下载 → Java 下载」里下载所需 Java，或点「重新检测 Java」。")
        except Exception:
            pass

    def _on_server_java_changed(self, _e=None) -> None:
        self._save_config()
        self._update_server_ui()
        p = self._selected_server_java()
        self._append_log("INFO", "联机服务端 Java 已切换为：%s" % (p or "自动匹配"))

    def _refresh_server_ip_choices(self) -> None:
        if lan is None or not hasattr(self, "server_ip_cb"):
            return
        try:
            infos = lan.get_lan_interfaces()
        except Exception:
            infos = []
        want = self._selected_server_ip() or str(getattr(self, "_server_ip_cfg", "") or "") or self._selected_lan_ip()
        values: List[str] = []
        mapping: Dict[str, str] = {}
        chosen = None
        for inf in infos:
            ip = str(inf.get("ip") or "")
            label = str(inf.get("label") or ip)
            values.append(label)
            mapping[label] = ip
            if want and ip == want:
                chosen = label
        if not values:
            fb = "（未检测到局域网 IP，仅本机 127.0.0.1）"
            values = [fb]
            mapping[fb] = ""
            chosen = fb
        elif chosen is None:
            chosen = values[0]
        self.server_ip_map = mapping
        try:
            self.server_ip_cb["values"] = values
            self.server_ip_var.set(chosen)
        except Exception:
            pass
        self._server_ip_cfg = mapping.get(chosen, "")
        try:
            self.lbl_server_net.configure(
                text="对外地址使用的服务端 IP：%s（可在下拉框选择网卡；与「局域网」页的地址选择相互独立）"
                     % (self._server_ip_cfg or "自动"))
        except Exception:
            pass

    def _on_server_ip_changed(self, _e=None) -> None:
        self._server_ip_cfg = self._selected_server_ip()
        self._save_config()
        self._update_server_ui()
        self._append_log("INFO", "联机服务端对外 IP 已切换为：%s" % (self._server_ip_cfg or "自动"))

    def _server_address(self) -> str:
        ip = self._selected_server_ip() or self._selected_lan_ip()
        if not ip and lan is not None:
            try:
                ip = lan.get_primary_lan_ip()
            except Exception:
                ip = ""
        ip = ip or "127.0.0.1"
        port = self._server_int("server_port_var", 25565, 1, 65535)
        return "%s:%d" % (ip, port)

    def _server_installed_matches(self) -> bool:
        if srvmgr is None:
            return False
        kind = self._selected_server_kind()
        mc = self.server_version_var.get().strip() if hasattr(self, "server_version_var") else ""
        if not mc:
            return False
        try:
            return bool(srvmgr.is_server_installed(self._server_dir_path(), kind, mc))
        except Exception:
            return False

    def _build_server_tab(self) -> None:
        tab = self.tab_server
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(0, weight=1)
        wrapper, inner, canvas = self._make_scroll_panel(tab, C["bg"], height=200)
        wrapper.grid(row=0, column=0, sticky="nsew")

        # ---- 顶部状态卡片 ----
        status = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        status.pack(fill="x", pady=(0, 10))
        srow = tk.Frame(status, bg=C["panel"])
        srow.pack(fill="x", padx=16, pady=(12, 6))
        left = tk.Frame(srow, bg=C["panel"])
        left.pack(side="left", fill="x", expand=True)
        self.lbl_server_state = tk.Label(left, text="○ 未启动（其他玩家现在连不上）", font=(FONT_FAMILY, 13, "bold"),
                                         fg=C["muted"], bg=C["panel"], anchor="w")
        self.lbl_server_state.pack(anchor="w")
        self.lbl_server_addr = tk.Label(left, text="服务器地址：%s" % self._server_address(), font=(FONT_FAMILY, 15, "bold"),
                                        fg=C["accent"], bg=C["panel"], anchor="w", justify="left", wraplength=640)
        self.lbl_server_addr.pack(anchor="w", pady=(3, 0))
        self.lbl_server_addr_sub = tk.Label(left, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                            anchor="w", justify="left", wraplength=640)
        self.lbl_server_addr_sub.pack(anchor="w", pady=(2, 0))
        btns = tk.Frame(srow, bg=C["panel"])
        btns.pack(side="right", anchor="n")
        self.btn_server_toggle = self.make_button(btns, "开启服务端（一键开服）", self._on_server_toggle,
                                                  kind="accent", font_size=10, padx=12, pady=7)
        self.btn_server_toggle.pack(fill="x", pady=(0, 6))
        b2 = tk.Frame(btns, bg=C["panel"])
        b2.pack(fill="x")
        self.make_button(b2, "复制服务器链接", self._on_server_copy_link, font_size=8, padx=7, pady=4).pack(side="left", padx=(0, 4))
        self.make_button(b2, "检测服务器", self._on_server_diagnose, font_size=8, padx=7, pady=4).pack(side="left", padx=(0, 4))
        self.make_button(b2, "打开服务端目录", self._on_server_open_dir, font_size=8, padx=7, pady=4).pack(side="left")

        tk.Label(status, text="「服务端」是真正的 Minecraft 联机服务器（开服后其他玩家可以在游戏「多人游戏 → 添加服务器」里输入上面的地址加入），不是「局域网」页的网页文件下载服务。首次点击「开启服务端」会自动按所选类型和版本下载/安装服务端（原版约 50MB，Fabric / Forge / 混合服会下载核心与依赖库），写入 eula.txt、server.properties 和 ops.json 后后台运行。开服电脑上的玩家（启动页当前玩家名）会自动设为 4 级管理员（OP）。想同时装插件和 MOD，请选择「混合服（插件 + MOD）」：1.20.6 使用 Cardboard（Fabric 模组 + 插件），1.20.2 / 1.20.1 / 1.19.4 / 1.19.2 使用 Mohist（Forge），1.20.4 / 1.19.3 使用 Arclight（Forge），1.21.1 使用 Youer（NeoForge），在「插件 / MOD」页分别管理 plugins 和 mods 文件夹。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left", wraplength=980).pack(fill="x", padx=16, pady=(0, 10))

        # ---- 服务端配置卡片 ----
        cfg_card = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        cfg_card.pack(fill="x", pady=(0, 10))
        tk.Label(cfg_card, text="选择服务端与开服设置", font=(FONT_FAMILY, 11, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(anchor="w", padx=16, pady=(10, 4))
        form = tk.Frame(cfg_card, bg=C["panel"])
        form.pack(fill="x", padx=16, pady=(0, 8))
        form.grid_columnconfigure(1, weight=1)
        form.grid_columnconfigure(3, weight=1)

        tk.Label(form, text="服务端类型", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=0, sticky="w", pady=3)
        kind_labels = [x["label"] for x in srvmgr.SERVER_KINDS] if srvmgr is not None else ["原版 Vanilla"]
        self.server_kind_cb = ui_combo(form, self.server_kind_var, kind_labels, width=26)
        self.server_kind_cb.grid(row=0, column=1, sticky="w", padx=(8, 16), pady=3)
        self.server_kind_cb.bind("<<ComboboxSelected>>", self._on_server_kind_changed)
        tk.Label(form, text="Minecraft 版本", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=2, sticky="w", pady=3)
        self.server_version_cb = ui_combo(form, self.server_version_var, [], width=20)
        self.server_version_cb.grid(row=0, column=3, sticky="w", padx=(8, 0), pady=3)
        self.server_version_cb.bind("<<ComboboxSelected>>", self._on_server_version_changed)
        self.lbl_server_kind_desc = tk.Label(form, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left")
        self.lbl_server_kind_desc.grid(row=1, column=0, columnspan=4, sticky="w", pady=(0, 2))
        self.lbl_server_java_req = tk.Label(form, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left")
        self.lbl_server_java_req.grid(row=2, column=0, columnspan=4, sticky="w", pady=(0, 4))

        tk.Label(form, text="服务端目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=3, column=0, sticky="w", pady=3)
        self.server_dir_entry = ui_entry(form, self.server_dir_var, width=52)
        self.server_dir_entry.grid(row=3, column=1, columnspan=3, sticky="ew", padx=(8, 6), pady=3, ipady=3)
        self.make_button(form, "浏览…", lambda: self._ask_dir(self.server_dir_var, "选择服务端目录"),
                         font_size=8, padx=7, pady=3).grid(row=3, column=4, sticky="w", pady=3)

        tk.Label(form, text="服务端 Java", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=4, column=0, sticky="w", pady=3)
        self.server_java_cb = ui_combo(form, self.server_java_var, ["自动匹配（按服务端版本选择 Java）"], width=46)
        self.server_java_cb.grid(row=4, column=1, sticky="w", padx=(8, 16), pady=3)
        self.server_java_cb.bind("<<ComboboxSelected>>", self._on_server_java_changed)
        self.lbl_server_java_hint = tk.Label(form, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left")
        self.lbl_server_java_hint.grid(row=4, column=2, columnspan=3, sticky="w", pady=3)

        tk.Label(form, text="对外 IP", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=5, column=0, sticky="w", pady=3)
        self.server_ip_cb = ui_combo(form, self.server_ip_var, [], width=44)
        self.server_ip_cb.grid(row=5, column=1, sticky="w", padx=(8, 16), pady=3)
        self.server_ip_cb.bind("<<ComboboxSelected>>", self._on_server_ip_changed)
        self.lbl_server_net = tk.Label(form, text="", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left")
        self.lbl_server_net.grid(row=5, column=2, columnspan=3, sticky="w", pady=3)

        row_opt = tk.Frame(form, bg=C["panel"])
        row_opt.grid(row=6, column=0, columnspan=5, sticky="w", pady=(4, 2))
        tk.Label(row_opt, text="端口", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(row_opt, self.server_port_var, width=7).pack(side="left", padx=(6, 14), ipady=3)
        tk.Label(row_opt, text="最大玩家", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(row_opt, self.server_players_var, width=5).pack(side="left", padx=(6, 14), ipady=3)
        tk.Label(row_opt, text="最大内存 MB", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(row_opt, self.server_mem_var, width=7).pack(side="left", padx=(6, 14), ipady=3)
        self.server_online_chk = ttk.Checkbutton(row_opt, text="正版验证（online-mode，朋友必须用正版账号）",
                                                 variable=self.server_online_var, style="Card.TCheckbutton")
        self.server_online_chk.pack(side="left")

        row_motd = tk.Frame(form, bg=C["panel"])
        row_motd.grid(row=7, column=0, columnspan=5, sticky="ew", pady=(2, 4))
        tk.Label(row_motd, text="服务器 MOTD（列表里显示的名字）", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).pack(side="left")
        ui_entry(row_motd, self.server_motd_var, width=46).pack(side="left", fill="x", expand=True, padx=(8, 0), ipady=3)

        row_install = tk.Frame(form, bg=C["panel"])
        row_install.grid(row=8, column=0, columnspan=5, sticky="ew", pady=(4, 0))
        self.make_button(row_install, "下载 / 更新服务端", lambda: self._on_server_install(False),
                         font_size=9, padx=10, pady=4).pack(side="left", padx=(0, 6))
        self.pb_server = ttk.Progressbar(row_install, style="Dark.Horizontal.TProgressbar", mode="determinate",
                                         maximum=100, value=0, length=260)
        self.pb_server.pack(side="left", padx=(4, 10))
        self.lbl_server_progress = tk.Label(row_install, text="", font=(FONT_FAMILY, 8), fg=C["muted"],
                                            bg=C["panel"], anchor="w", justify="left")
        self.lbl_server_progress.pack(side="left", fill="x", expand=True)
        self.lbl_server_install_state = tk.Label(form, text="", font=(FONT_FAMILY, 8), fg=C["yellow"], bg=C["panel"],
                                                 anchor="w", justify="left", wraplength=960)
        self.lbl_server_install_state.grid(row=9, column=0, columnspan=5, sticky="w", pady=(4, 0))

        # ---- 控制台卡片 ----
        cons_card = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        cons_card.pack(fill="x", pady=(0, 10))
        chead = tk.Frame(cons_card, bg=C["panel"])
        chead.pack(fill="x", padx=16, pady=(10, 4))
        tk.Label(chead, text="服务端控制台（最近输出，完整日志：服务端目录\\logs\\pythonmc_server.log）",
                 font=(FONT_FAMILY, 10, "bold"), fg=C["text"], bg=C["panel"]).pack(side="left")
        self.make_button(chead, "清空控制台", self._clear_server_console, font_size=8, padx=7, pady=3).pack(side="right")
        self.make_button(chead, "发停止命令", lambda: self._send_server_command("stop"), font_size=8, padx=7, pady=3).pack(side="right", padx=(0, 6))
        self.make_button(chead, "发 save-all 保存", lambda: self._send_server_command("save-all"), font_size=8, padx=7, pady=3).pack(side="right", padx=(0, 6))

        cwrap = tk.Frame(cons_card, bg=C["panel"])
        cwrap.pack(fill="x", padx=16, pady=(0, 12))
        self.server_console_text = tk.Text(cwrap, height=11, bg=C["log_bg"], fg=C["text"], relief="flat", bd=0,
                                           wrap="word", state="disabled", font=(FONT_FAMILY, 9), padx=10, pady=7,
                                           insertbackground=C["text"], highlightthickness=0)
        self.server_console_text.pack(side="left", fill="both", expand=True)
        csb = ttk.Scrollbar(cwrap, orient="vertical", command=self.server_console_text.yview,
                            style="Dark.Vertical.TScrollbar")
        self.server_console_text.configure(yscrollcommand=csb.set)
        csb.pack(side="right", fill="y")

        # ---- 说明卡片 ----
        tips = tk.Frame(inner, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        tips.pack(fill="x", pady=(0, 10))
        tk.Label(tips, text="联机说明 / 连不上怎么办", font=(FONT_FAMILY, 10, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w", padx=16, pady=(10, 4))
        tips_text = ("• 其他玩家必须和开服电脑在同一个局域网 / 同一个 Wi-Fi / 同一手机热点；他们在 Minecraft「多人游戏 → 添加服务器」里填写上方复制的服务器链接（IP:端口）。\n"
                     "• 点「复制服务器链接」会复制当前对外 IP + 端口的地址；服务端未启动时其他玩家连不上，请先点「开启服务端（一键开服）」。\n"
                     "• 默认 online-mode 关闭，离线/正版玩家都可以进；勾选「正版验证」后只允许正版账号进入。\n"
                     "• 开服电脑的玩家（启动页里的玩家名）会自动写入 ops.json 成为 4 级管理员（OP），进游戏可直接用 /gamemode、/tp、/ban 等命令；正版验证模式使用当前登录正版账号的 UUID，离线模式使用离线 UUID。\n"
                     "• 以管理员身份运行时，开服会自动在 Windows 防火墙放行当前端口（只允许本地子网）；不是管理员时首次开服请允许 Java 通过防火墙。\n"
                     "• 如果提示端口被占用，把端口改成 25566 等空闲端口后重新开启服务端；如果 Java 版本不够，请在「下载 → Java 下载」里安装提示的 Java 版本。\n"
                     "• 服务器关闭窗口后不会退出：由启动器后台托管；关闭启动器或点「停止服务端」时才会停止服务端并保存世界。")
        tk.Label(tips, text=tips_text, font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w",
                 justify="left", wraplength=980).pack(fill="x", padx=16, pady=(0, 10))

        inner._bind_scroll_wheel(inner)  # type: ignore[attr-defined]
        self._append_server_console("提示：选择服务端类型和版本后，点击「开启服务端（一键开服）」会自动下载/安装并启动；也可以用「下载 / 更新服务端」只安装不启动。")
        self._refresh_server_ip_choices()
        self._refresh_server_versions()
        self._refresh_server_java_choices()
        self._update_server_meta_hint()
        self._update_server_ui()

    def _append_server_console(self, line: str) -> None:
        try:
            txt = self.server_console_text
            txt.configure(state="normal")
            txt.insert("end", str(line).rstrip("\r\n") + "\n")
            try:
                if int(txt.index("end-1c").split(".")[0]) > 600:
                    txt.delete("1.0", "200.0")
            except Exception:
                pass
            txt.see("end")
            txt.configure(state="disabled")
        except Exception:
            pass

    def _clear_server_console(self) -> None:
        try:
            self.server_console_text.configure(state="normal")
            self.server_console_text.delete("1.0", "end")
            self.server_console_text.configure(state="disabled")
        except Exception:
            pass

    def _on_server_open_dir(self) -> None:
        d = self._server_dir_path()
        try:
            d.mkdir(parents=True, exist_ok=True)
        except Exception:
            pass
        self._open_dir_path(str(d))

    def _send_server_command(self, cmd: str) -> None:
        srv = self.mc_server
        if srv is None or not srv.is_running():
            self._append_log("WARN", "服务端当前未启动，无法发送命令。")
            return
        ok = False
        try:
            ok = bool(srv.send_command(cmd))
        except Exception:
            ok = False
        if ok:
            self._append_log("INFO", "已向服务端发送命令：%s" % cmd)
            self._append_server_console("> " + cmd)
        else:
            self._append_log("WARN", "发送命令失败：服务端进程尚未就绪或已退出。")

    def _on_server_install(self, start_after: bool = False) -> None:
        if srvmgr is None:
            msg = "服务端模块 pymc_server_manager.py 加载失败，请确认源码文件完整。"
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showerror("联机服务端", msg, parent=self.root)
            return
        if self._server_installing:
            self._append_log("WARN", "服务端正在下载/安装中，请等待完成。")
            return
        kind = self._selected_server_kind()
        mc = self.server_version_var.get().strip()
        if not mc:
            msg = "请先选择 Minecraft 版本。"
            self._append_log("WARN", msg)
            if not self.no_popup:
                messagebox.showwarning("联机服务端", msg, parent=self.root)
            return
        dir_raw = self.server_dir_var.get().strip() or str(Path(DEFAULT_BASE_DIR) / "Server")
        self.server_dir_var.set(dir_raw)
        server_dir = Path(dir_raw).expanduser()
        required = self._estimate_server_java(mc)
        java_exe = ""
        if kind in ("fabric", "forge"):
            java_exe = self._selected_server_java()
            if not java_exe:
                try:
                    extra = [self.java_dir_var.get().strip()] if self.java_dir_var.get().strip() else []
                    info = select_java_for_version(required, self.home_dir_var.get().strip() or self.mc_dir_var.get().strip(), None, extra)
                    java_exe = info["path"]
                except Exception as e:
                    msg = ("安装 %s 需要 Java %s：%s" %
                           (self._server_kind_label(), required, friendly_error(e)))
                    self._append_log("ERROR", msg)
                    if not self.no_popup:
                        messagebox.showerror("需要 Java", msg, parent=self.root)
                    return
        self._server_installing = True
        self._server_install_for_start = bool(start_after)
        try:
            self.pb_server.configure(value=0)
            self.lbl_server_progress.configure(text="正在准备下载 %s · Minecraft %s…" % (self._server_kind_label(), mc), fg=C["muted"])
            self.btn_server_toggle.configure(text="正在下载/安装服务端…")
        except Exception:
            pass
        self._update_server_ui()
        self._append_log("STEP", "开始下载/安装 %s · Minecraft %s → %s" % (self._server_kind_label(), mc, server_dir))
        self._append_server_console("===== 开始下载/安装 %s · Minecraft %s =====" % (self._server_kind_label(), mc))

        def progress(pct: float, text: str) -> None:
            try:
                self.queue.put(("server_install_progress", {"pct": pct, "text": text}))
            except Exception:
                pass

        def log_line(line: str) -> None:
            try:
                self.queue.put(("server_console", {"line": line}))
            except Exception:
                pass

        def worker() -> None:
            try:
                meta = srvmgr.install_server(kind, mc, server_dir, java_exe=java_exe or None,
                                             progress_cb=progress, log_cb=log_line)
                self.queue.put(("server_install_done", {"ok": True, "meta": meta, "start_after": bool(start_after)}))
            except Exception as e:
                self.queue.put(("server_install_done", {"ok": False, "error": friendly_error(e),
                                                        "start_after": bool(start_after)}))

        threading.Thread(target=worker, name="pymc-server-install", daemon=True).start()

    def _handle_server_install_progress(self, evt: Dict[str, Any]) -> None:
        try:
            pct = float(evt.get("pct") or 0)
        except Exception:
            pct = 0.0
        text = str(evt.get("text") or "")
        try:
            self.pb_server.configure(value=max(0.0, min(100.0, pct)))
            self.lbl_server_progress.configure(text="%s（%.0f%%）" % (text, pct) if text else "%.0f%%" % pct, fg=C["muted"])
        except Exception:
            pass

    def _handle_server_install_done(self, evt: Dict[str, Any]) -> None:
        self._server_installing = False
        start_after = bool(evt.get("start_after"))
        if evt.get("ok"):
            meta = evt.get("meta") or {}
            label = meta.get("label") or self._server_kind_label()
            mc = meta.get("mc_version") or self.server_version_var.get().strip()
            try:
                self.pb_server.configure(value=100)
                self.lbl_server_progress.configure(text="安装完成：%s · Minecraft %s" % (label, mc), fg=C["green"])
            except Exception:
                pass
            self._append_log("OK", "服务端安装完成：%s · Minecraft %s（目录 %s）" % (label, mc, self._server_dir_path()))
            self._append_server_console("===== 安装完成：%s · Minecraft %s =====" % (label, mc))
            self._update_server_meta_hint()
            self._update_server_ui()
            if start_after:
                self.root.after(120, self._start_mc_server_process)
            else:
                if not self.no_popup:
                    messagebox.showinfo("服务端安装完成",
                                        "已安装 %s · Minecraft %s。\n\n点击「开启服务端（一键开服）」即可启动。" % (label, mc),
                                        parent=self.root)
        else:
            err = str(evt.get("error") or "未知错误")
            try:
                self.pb_server.configure(value=0)
                self.lbl_server_progress.configure(text="安装失败，请查看控制台/日志", fg=C["red"])
            except Exception:
                pass
            self._append_log("ERROR", "服务端安装失败：" + err)
            self._append_server_console("安装失败：" + err)
            self._update_server_meta_hint()
            self._update_server_ui()
            if not self.no_popup:
                messagebox.showerror("服务端安装失败", err, parent=self.root)

    # ------------------------------------------------------------------ 管理员权限 / 以服务器管理员启动游戏
    def _is_windows_admin(self) -> bool:
        if os.name != "nt":
            return True
        if srvmgr is not None and hasattr(srvmgr, "is_admin_windows"):
            try:
                return bool(srvmgr.is_admin_windows())
            except Exception:
                pass
        try:
            import ctypes
            return bool(ctypes.windll.shell32.IsUserAnAdmin())
        except Exception:
            return False

    def _update_lan_admin_state(self) -> None:
        if not hasattr(self, "lbl_lan_admin_state"):
            return
        try:
            if os.name != "nt":
                self.lbl_lan_admin_state.configure(text="当前系统不是 Windows：无需 Windows 管理员权限", fg=C["green"])
            elif self._is_windows_admin():
                self.lbl_lan_admin_state.configure(text="当前权限：管理员", fg=C["green"])
            else:
                self.lbl_lan_admin_state.configure(text="当前权限：普通用户（开启服务端时会自动请求管理员权限并重启启动器）", fg=C["yellow"])
        except Exception:
            pass

    def _effective_player_name(self) -> str:
        if (isinstance(self.account_profile, dict) and self.account_profile.get("access_token")
                and self.account_profile.get("name")):
            return str(self.account_profile.get("name"))
        return self.launch_player_var.get().strip() or "Player"

    def _relaunch_elevated(self, extra_args: List[str]) -> bool:
        """以管理员身份（UAC）重新启动启动器；成功返回 True 并自动关闭当前实例。"""
        if os.name != "nt":
            return False
        if getattr(self, "_restarting", False):
            return True
        try:
            exe = sys.executable
            if getattr(sys, "frozen", False):
                args = list(sys.argv[1:])
            else:
                args = [str(Path(__file__).resolve())] + list(sys.argv[1:])
            for a in extra_args:
                if a not in args:
                    args.append(a)
            params = subprocess.list2cmdline(args)
            try:
                import ctypes
                rc = int(ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, str(APP_HOME_DIR), 1))
            except Exception as e:
                self._append_log("ERROR", "请求管理员权限失败：" + friendly_error(e))
                return False
            if rc <= 32:
                self._append_log("WARN", "未获得管理员权限（UAC 被取消或系统拒绝，代码 %d）。请右键启动器选择「以管理员身份运行」后再开服。" % rc)
                if not self.no_popup:
                    messagebox.showwarning("需要管理员权限",
                                           "开服电脑必须以管理员身份运行启动器。\n\n刚刚没有获得管理员权限（可能取消了 UAC 提示）。\n请关闭本窗口，右键启动器选择「以管理员身份运行」。",
                                           parent=self.root)
                return False
            self._restarting = True
            try:
                self._save_config()
            except Exception:
                pass
            try:
                if self.lan_server is not None:
                    self.lan_server.stop()
                    self.lan_server = None
            except Exception:
                pass
            try:
                if self.mc_server is not None and self.mc_server.is_running():
                    self.mc_server.stop(timeout=5)
            except Exception:
                pass
            try:
                self._ms_login_cancel.set()
            except Exception:
                pass
            if v15 is not None:
                try:
                    v15.stop_random_music()
                except Exception:
                    pass

            def _close_old() -> None:
                try:
                    self.root.destroy()
                except Exception:
                    pass

            try:
                self.root.after(250, _close_old)
            except Exception:
                _close_old()
            return True
        except Exception as e:
            self._restarting = False
            self._append_log("ERROR", "以管理员身份重启失败：" + friendly_error(e))
            return False

    def _ensure_server_admin(self) -> bool:
        """开服前强制检查管理员权限：非管理员自动请求 UAC 重启并自动开服。"""
        if os.name != "nt":
            return True
        if self._is_windows_admin():
            return True
        if os.environ.get("PYMC_NO_ELEVATE") == "1":
            self._append_log("WARN", "当前不是管理员权限（PYMC_NO_ELEVATE 已禁止自动提权），无法开启服务端。")
            return False
        self._append_log("STEP", "启动服务端要求开服电脑为 Windows 管理员：正在请求管理员权限并自动重启启动器…")
        return False if self._relaunch_elevated(["--server-autostart"]) else False

    def _auto_start_server_after_elevation(self) -> None:
        try:
            self.root.deiconify()
            self.root.lift()
            self._select_tab("server")
            self._update_lan_admin_state()
        except Exception:
            pass
        if os.name == "nt" and not self._is_windows_admin():
            self._append_log("ERROR", "仍未获得管理员权限，无法自动开启服务端。请右键启动器「以管理员身份运行」。")
            return
        self._append_log("STEP", "已以管理员身份启动：正在自动开启联机服务端…")
        try:
            self.root.after(300, self._on_server_toggle)
        except Exception:
            self._on_server_toggle()

    def _on_lan_elevate_restart(self) -> None:
        if os.name != "nt":
            self._append_log("INFO", "当前系统不是 Windows，无需管理员提权。")
            return
        if self._is_windows_admin():
            self._append_log("INFO", "当前已经是管理员权限，无需重复提权。")
            self._update_lan_admin_state()
            if not self.no_popup:
                messagebox.showinfo("管理员权限", "当前启动器已经是管理员权限。", parent=self.root)
            return
        had_server = bool(self.mc_server is not None and self.mc_server.is_running())
        if had_server:
            if not self.no_popup:
                if not messagebox.askyesno("需要管理员权限",
                                           "重启启动器会先停止当前正在运行的联机服务端（保存世界），然后以管理员身份重启并自动开服，是否继续？",
                                           parent=self.root):
                    return
        self._append_log("STEP", "正在以管理员身份重启启动器…")
        self._relaunch_elevated(["--server-autostart"] if had_server else [])

    def _on_lan_admin_launch(self) -> None:
        """以服务器管理员（OP 4 级）身份启动游戏：写入 ops.json，服务端运行中立即 op，再启动 Minecraft。"""
        if srvmgr is None:
            self._append_log("ERROR", "服务端模块 pymc_server_manager.py 加载失败，无法设置服务器管理员。")
            return
        player = self._effective_player_name()
        try:
            server_dir = self._server_dir_path()
            online = bool(self.server_online_var.get())
            host_uuid = ""
            if online and isinstance(self.account_profile, dict):
                host_uuid = str(self.account_profile.get("uuid") or "")
            if online and not host_uuid:
                self._append_log("WARN", "当前开启了正版验证但没有登录正版账号：将使用离线 UUID 写入管理员，正版登录后请重新点击。")
            info = srvmgr.write_server_ops(server_dir, player, level=4, online_mode=online, profile_uuid=host_uuid)
            self._append_log("OK", "已将主机玩家「%s」设为服务器管理员（OP 4 级，%s）：%s" %
                             (player, "正版 UUID" if info.get("used_online_uuid") else "离线 UUID",
                              Path(str(info.get("path") or (Path(server_dir) / "ops.json")))))
            srv = getattr(self, "mc_server", None)
            if srv is not None and srv.is_running():
                try:
                    ok = srv.send_command("op %s" % player)
                    if ok:
                        self._append_log("OK", "联机服务端正在运行：已立即发送 op %s，进入游戏即为服务器管理员。" % player)
                    else:
                        self._append_log("WARN", "联机服务端正在运行，但 op 命令未能写入控制台；请重启服务端或进入游戏后输入 op %s。" % player)
                except Exception as e:
                    self._append_log("WARN", "向联机服务端发送 op 命令失败：%s" % friendly_error(e))
            else:
                self._append_log("INFO", "联机服务端当前未开启：管理员权限已写入 ops.json，开启服务端后生效。")
        except Exception as e:
            self._append_log("ERROR", "设置服务器管理员失败：" + friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("以服务器管理员启动游戏", "设置服务器管理员失败：\n" + friendly_error(e), parent=self.root)
            return
        self._append_log("STEP", "正在以服务器管理员「%s」身份启动游戏…" % player)
        try:
            self._select_tab("home")
        except Exception:
            pass
        try:
            self.root.after(120, self._on_home_launch)
        except Exception:
            self._on_home_launch()

    def _on_server_toggle(self) -> None:
        if srvmgr is None:
            msg = "服务端模块 pymc_server_manager.py 加载失败，请确认源码文件完整。"
            self._append_log("ERROR", msg)
            if not self.no_popup:
                messagebox.showerror("联机服务端", msg, parent=self.root)
            return
        if self._server_installing:
            self._append_log("WARN", "服务端正在下载/安装中，请等待完成后再操作。")
            return
        srv = self.mc_server
        if srv is not None and srv.is_running():
            self._append_log("STEP", "正在停止 Minecraft 服务端（保存世界）…")
            self._server_state = "stopping"
            self._update_server_ui()
            def stopper() -> None:
                try:
                    srv.stop(timeout=12)
                except Exception as e:
                    self.queue.put(("log", "ERROR", "停止服务端失败：" + friendly_error(e)))
                    self.queue.put(("server_state", {"state": "stopped"}))
            threading.Thread(target=stopper, name="pymc-mcserver-stop", daemon=True).start()
            return
        if not self._ensure_server_admin():
            return
        if not self._server_installed_matches():
            self._append_log("INFO", "未检测到匹配的服务端（%s · %s），将先自动下载/安装，然后立即开服…" % (self._server_kind_label(), self.server_version_var.get().strip() or "?"))
            self._on_server_install(start_after=True)
            return
        self._start_mc_server_process()

    def _start_mc_server_process(self) -> None:
        if srvmgr is None:
            return
        if self._server_installing:
            return
        if not self._ensure_server_admin():
            return
        try:
            server_dir = self._server_dir_path()
            kind = self._selected_server_kind()
            mc = self.server_version_var.get().strip()
            meta = srvmgr.read_server_meta(server_dir)
            if not meta or str(meta.get("kind") or "") != kind or str(meta.get("mc_version") or "") != mc:
                self._append_log("WARN", "服务端目录里的文件与当前选择的服务端类型/版本不一致，请先下载/更新服务端。")
                self._update_server_ui()
                return
            if not srvmgr.is_server_installed(server_dir, kind, mc):
                self._append_log("WARN", "服务端启动文件缺失，请重新点击「下载 / 更新服务端」。")
                self._update_server_meta_hint()
                return
            required = int(meta.get("required_java") or self._estimate_server_java(mc))
            explicit = self._selected_server_java()
            if explicit:
                if not Path(explicit).is_file():
                    raise srvmgr.ServerError("选择的 Java 不存在：%s" % explicit)
                java_path = explicit
                _jm = _java_major_from_path(Path(explicit))
                if _jm and required and _jm < required:
                    raise srvmgr.ServerError(
                        "该服务端（Minecraft %s）需要 Java %s，但当前固定选择的是 Java %s。\n"
                        "请把「服务端 Java」改为「自动匹配」，或选择 Java %s 后再开启服务端；也可以在「下载 → Java 下载」里下载对应版本。"
                        % (mc, required, _jm, required))
            else:
                extra = [self.java_dir_var.get().strip()] if self.java_dir_var.get().strip() else []
                info = select_java_for_version(required, self.home_dir_var.get().strip() or self.mc_dir_var.get().strip(), None, extra)
                java_path = info["path"]
                for w in info.get("warnings") or []:
                    self._append_log("WARN", str(w))
            port = self._server_int("server_port_var", 25565, 1, 65535)
            players = self._server_int("server_players_var", 8, 1, 200)
            mem = self._server_int("server_mem_var", 2048, 256, 65536)
            online = bool(self.server_online_var.get())
            motd = self.server_motd_var.get().strip() or "PythonMC LAN Server"
            self.server_port_var.set(str(port))
            self.server_players_var.set(str(players))
            self.server_mem_var.set(str(mem))
            self._save_config()
            host_player = self._effective_player_name()
            host_uuid = ""
            if online and isinstance(self.account_profile, dict):
                host_uuid = str(self.account_profile.get("uuid") or "")
            if online and not host_uuid:
                self._append_log("WARN", "已勾选正版验证，但当前没有登录正版账号：主机玩家「%s」的管理员（OP）可能无法匹配，请先在启动页登录正版账号，或取消正版验证。" % host_player)
            ops_info = srvmgr.write_server_ops(server_dir, host_player, level=4, online_mode=online,
                                               profile_uuid=host_uuid)
            srvmgr.write_server_config(server_dir, port=port, max_players=players,
                                       online_mode=online, motd=motd)
            self._append_log("INFO", "已将开服电脑的主机玩家「%s」设为服务器管理员（OP 4 级，%s）" %
                             (host_player, "正版 UUID" if ops_info.get("used_online_uuid") else "离线 UUID"))

            def write_runtime_config() -> None:
                srvmgr.write_server_ops(server_dir, host_player, level=4, online_mode=online,
                                        profile_uuid=host_uuid)
                srvmgr.write_server_config(server_dir, port=port, max_players=players,
                                           online_mode=online, motd=motd)

            proc = srvmgr.ServerProcess(
                server_dir, java_path, mem_mb=mem,
                log_cb=lambda line: self.queue.put(("server_console", {"line": line})),
                state_cb=lambda data: self.queue.put(("server_state", data)),
                config_cb=write_runtime_config)
            self.mc_server = proc
            self._server_state = "starting"
            self._append_log("STEP", "正在启动 %s · Minecraft %s（Java：%s）…" % (self._server_kind_label(), mc, java_path))
            self._append_server_console("===== 正在启动 %s · Minecraft %s =====" % (self._server_kind_label(), mc))
            self._update_server_ui()

            def starter() -> None:
                try:
                    fw_ok, fw_msg = srvmgr.ensure_server_firewall_rule(port)
                    self.queue.put(("log", "INFO" if fw_ok else "WARN", fw_msg))
                    proc.start()
                except Exception as e:
                    self.queue.put(("server_start_error", {"error": friendly_error(e)}))

            threading.Thread(target=starter, name="pymc-mcserver-start", daemon=True).start()
        except Exception as e:
            err = friendly_error(e)
            self._server_state = "failed"
            self._append_log("ERROR", "启动服务端失败：" + err)
            self._append_server_console("启动失败：" + err)
            self._update_server_ui()
            if not self.no_popup:
                messagebox.showerror("启动服务端失败", err, parent=self.root)

    def _handle_server_console(self, evt: Dict[str, Any]) -> None:
        line = str(evt.get("line") or "")
        if line:
            self._append_server_console(line)

    def _handle_server_start_error(self, evt: Dict[str, Any]) -> None:
        err = str(evt.get("error") or "启动服务端失败")
        self._server_state = "failed"
        self._append_log("ERROR", "启动服务端失败：" + err)
        self._append_server_console("启动失败：" + err)
        self._update_server_ui()
        if not self.no_popup:
            messagebox.showerror("启动服务端失败", err, parent=self.root)

    def _handle_server_state(self, evt: Dict[str, Any]) -> None:
        state = str(evt.get("state") or "")
        self._server_state = state
        mc = ""
        label = self._server_kind_label()
        try:
            meta = srvmgr.read_server_meta(self._server_dir_path()) if srvmgr is not None else {}
            mc = str(meta.get("mc_version") or "")
            label = str(meta.get("label") or label)
        except Exception:
            pass
        if state == "starting":
            self._append_log("DIM", "服务端进程已启动，正在等待初始化与生成世界（首次开服可能需要 10~60 秒）…")
        elif state == "running":
            addr = self._server_address()
            self._append_log("OK", "✔ Minecraft 服务端启动成功！朋友们在游戏「多人游戏 → 添加服务器」里填入：%s" % addr)
            self._append_server_console("===== 服务端已就绪，加入地址：%s =====" % addr)
        elif state == "stopped":
            self._append_log("INFO", "Minecraft 服务端已停止。")
            self._append_server_console("===== 服务端已停止 =====")
        elif state == "failed":
            reason = str(evt.get("reason") or evt.get("error") or "服务端进程提前退出")
            self._append_log("ERROR", "服务端启动失败（退出码 %s）：\n%s" % (evt.get("exit_code"), reason))
            self._append_server_console("===== 启动失败，原因与解决方法 =====\n" + reason)
            if not self.no_popup:
                messagebox.showerror("服务端启动失败",
                                     "Minecraft 服务端没有正常启动（其他玩家连不上）。\n\n原因分析与解决方法：\n" + reason,
                                     parent=self.root)
        self._update_server_ui()

    def _on_server_copy_link(self) -> None:
        addr = self._server_address()
        srv = self.mc_server
        running = bool(srv is not None and srv.is_running())
        try:
            self.root.clipboard_clear()
            self.root.clipboard_append(addr)
            self.root.update_idletasks()
            self._append_log("OK", "已复制服务器链接（Minecraft 加入地址）：%s" % addr)
        except Exception as e:
            self._append_log("ERROR", "复制到剪贴板失败：" + friendly_error(e))
            return
        if not running:
            msg = "已复制服务器地址 %s，但服务端当前未启动，其他玩家暂时连不上；请先点击「开启服务端（一键开服）」。"
            self._append_log("WARN", msg % addr)
            try:
                self.lbl_server_progress.configure(text="已复制 %s（注意：服务端还没启动，其他玩家连不上）" % addr, fg=C["yellow"])
            except Exception:
                pass
            if not self.no_popup:
                messagebox.showinfo("已复制服务器链接",
                                    "已复制服务器地址：\n%s\n\n注意：服务端当前没有启动，其他玩家暂时连不上。\n请点击「开启服务端（一键开服）」后再把地址发给朋友。" % addr,
                                    parent=self.root)
        else:
            try:
                self.lbl_server_progress.configure(text="已复制服务器地址：%s（服务端正在运行）" % addr, fg=C["green"])
            except Exception:
                pass

    def _on_server_diagnose(self) -> None:
        addr = self._server_address()
        ip = addr.rsplit(":", 1)[0]
        port = self._server_int("server_port_var", 25565, 1, 65535)
        srv = self.mc_server
        running = bool(srv is not None and srv.is_running())
        ready = bool(srv is not None and getattr(srv, "ready", False))
        lines: List[str] = []
        if self._server_installing:
            lines.append("服务端正在下载/安装中，还没有启动，请等待安装完成。")
        elif not running:
            if self._server_state == "failed":
                lines.append("服务端上次启动失败，进程已退出，其他玩家连不上。请查看控制台最后几行的原因（常见：Java 版本不对、端口被占用、内存不足）。")
            else:
                lines.append("服务端当前未启动，所以其他玩家连不上。请点击右上角「开启服务端（一键开服）」；如果还没下载服务端，它会自动下载安装。")
        elif not ready:
            lines.append("服务端进程正在启动但尚未就绪（首次开服生成世界需要 10~60 秒），请稍候再看状态。")
        elif srvmgr is not None:
            ok_local, err_local = srvmgr.test_join_address("127.0.0.1", port)
            ok_ip, err_ip = srvmgr.test_join_address(ip, port) if ip not in ("127.0.0.1", "") else (ok_local, err_local)
            if ok_local and ok_ip:
                lines.append("服务端已就绪，本机 127.0.0.1:%d 与 %s:%d 端口都在监听。" % (port, ip, port))
            elif ok_local:
                lines.append("本机 127.0.0.1:%d 可以连接，但对外地址 %s:%d 连不上：可能是「对外 IP」选错了网卡。请在「对外 IP」下拉框换一个正在联网的地址后重新复制服务器链接。" % (port, ip, port))
            else:
                lines.append("本机也连不上 127.0.0.1:%d（%s）：服务端可能还在启动或已卡死，请查看控制台日志，必要时停止后重新开启。" % (port, err_local))
            fw_ok, fw_msg = srvmgr.show_server_firewall_rule()
            lines.append("防火墙：" + fw_msg + ("" if fw_msg.endswith("。") else "。"))
            if not fw_ok:
                lines.append("朋友连不上时请右键启动器「以管理员身份运行」后再开服（会自动放行联机端口），或手动在 Windows 防火墙允许 Java。")
        lines.append("其他玩家加入步骤：Minecraft → 多人游戏 → 添加服务器 → 服务器地址填 %s → 加入；对方必须和开服电脑在同一个局域网 / 同一 Wi-Fi / 同一手机热点。" % addr)
        text = "\n".join("• " + x for x in lines)
        for x in lines:
            self._append_log("OK" if (running and ready and not self._server_installing) else "WARN", x)
        self._append_server_console("===== 服务端检测 =====\n" + text)
        try:
            self.lbl_server_progress.configure(text="检测完成：详见控制台和日志", fg=C["green"] if (running and ready) else C["yellow"])
        except Exception:
            pass
        if not self.no_popup:
            messagebox.showinfo("服务端检测", text, parent=self.root)

    def _update_server_ui(self) -> None:
        if not hasattr(self, "lbl_server_state"):
            return
        try:
            label = self._server_kind_label()
            mc = self.server_version_var.get().strip() if hasattr(self, "server_version_var") else ""
            address = self._server_address()
            srv = self.mc_server
            running = bool(srv is not None and srv.is_running())
            ready = bool(running and getattr(srv, "ready", False))
            st = getattr(self, "_server_state", "stopped")
            if self._server_installing:
                state_txt = "… 正在下载 / 安装服务端（尚未启动）"
                state_fg = C["yellow"]
                addr_txt = "服务器地址：%s（安装完成后自动启动）" % address
                sub_txt = "正在准备 %s · Minecraft %s；进度见下方进度条，首次下载约 50~100MB。" % (label, mc or "?")
                btn_txt = "正在下载/安装服务端…"
            elif running and ready:
                state_txt = "● 运行中 · 服务端已就绪（其他玩家可以连接）"
                state_fg = C["green"]
                addr_txt = "加入地址：%s" % address
                sub_txt = "%s · Minecraft %s · 端口 %d · 在 Minecraft「多人游戏 → 添加服务器」输入上面的地址即可加入。" % (
                    label, mc or "?", self._server_int("server_port_var", 25565, 1, 65535))
                btn_txt = "停止服务端"
            elif running:
                state_txt = "◐ 正在启动服务端…（首次开服生成世界需要 10~60 秒，请稍候）"
                state_fg = C["yellow"]
                addr_txt = "加入地址：%s" % address
                sub_txt = "%s · Minecraft %s · 正在等待日志出现 Done，出现后即可让朋友加入。" % (label, mc or "?")
                btn_txt = "停止服务端"
            elif st == "stopping":
                state_txt = "… 正在停止服务端并保存世界…"
                state_fg = C["yellow"]
                addr_txt = "服务器地址：%s" % address
                sub_txt = "保存世界需要几秒钟，请稍候。"
                btn_txt = "正在停止…"
            elif st == "failed":
                state_txt = "✘ 服务端启动失败（未运行，其他玩家现在连不上）"
                state_fg = C["red"]
                addr_txt = "服务器地址：%s（启动失败，暂不可用）" % address
                sub_txt = "原因和解决方法已显示在下方控制台和日志里；修正后点「开启服务端」重试。"
                btn_txt = "重新开启服务端"
            else:
                state_txt = "○ 未启动（其他玩家现在连不上）"
                state_fg = C["muted"]
                addr_txt = "服务器地址：%s（启动后可用）" % address
                sub_txt = "%s · Minecraft %s · 首次开启会自动下载服务端并写入 eula=true、server.properties。" % (label, mc or "?")
                btn_txt = "开启服务端（一键开服）"
            self.lbl_server_state.configure(text=state_txt, fg=state_fg)
            self.lbl_server_addr.configure(text=addr_txt)
            self.lbl_server_addr_sub.configure(text=sub_txt)
            self.btn_server_toggle.configure(text=btn_txt)
            try:
                self.lbl_server_install_state.configure(
                    text=("已安装匹配的服务端：%s · Minecraft %s（可直接开启）" if self._server_installed_matches() else
                          "尚未安装：%s · Minecraft %s（点击「开启服务端（一键开服）」会自动下载安装并启动）") % (label, mc or "未选择版本"),
                    fg=C["green"] if self._server_installed_matches() else C["yellow"])
            except Exception:
                pass
        except Exception:
            pass


    # ------------------------------------------------------------------ 服务器插件（v1.7.4.0）
    def _build_plugin_tab(self) -> None:
        tab = self.tab_plugins
        tab.grid_columnconfigure(0, weight=1)
        tab.grid_rowconfigure(2, weight=1)

        top = tk.Frame(tab, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        top.grid(row=0, column=0, sticky="ew", padx=14, pady=(10, 4))
        tin = tk.Frame(top, bg=C["panel"])
        tin.pack(fill="x", padx=14, pady=8)
        tleft = tk.Frame(tin, bg=C["panel"])
        tleft.pack(side="left", fill="x", expand=True)
        tk.Label(tleft, text="服务器插件 / MOD 管理", font=(FONT_FAMILY, 12, "bold"), fg=C["text"], bg=C["panel"]).pack(anchor="w")
        self.lbl_plugin_target = tk.Label(tleft, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                          anchor="w", justify="left", wraplength=900)
        self.lbl_plugin_target.pack(anchor="w", pady=(1, 0))
        self.lbl_plugin_kind_hint = tk.Label(tleft, text="", font=(FONT_FAMILY, 8, "bold"), fg=C["yellow"],
                                             bg=C["panel"], anchor="w", justify="left", wraplength=900)
        self.lbl_plugin_kind_hint.pack(anchor="w", pady=(1, 0))
        tbtns = tk.Frame(tin, bg=C["panel"])
        tbtns.pack(side="right", anchor="n")
        self.make_button(tbtns, "刷新列表", self._refresh_plugin_tab, font_size=9, padx=7, pady=4).pack(side="left", padx=(0, 5))
        self.make_button(tbtns, "打开插件目录", self._on_plugin_open_dir, font_size=9, padx=7, pady=4).pack(side="left", padx=(0, 5))
        self.make_button(tbtns, "打开 MOD 目录", self._on_smod_open_dir, font_size=9, padx=7, pady=4).pack(side="left", padx=(0, 5))
        self.btn_plugin_github_open = self.make_button(tbtns, "GitHub 插件仓库", self._on_plugin_github_open, font_size=9, padx=7, pady=4)
        self.btn_plugin_github_open.pack(side="left")
        self._register_action_btn(self.btn_plugin_github_open)

        self.lbl_plugin_conflicts = tk.Label(tab, text="", font=(FONT_FAMILY, 8), fg=C["yellow"], bg=C["bg"],
                                             anchor="w", justify="left", wraplength=1080)
        self.lbl_plugin_conflicts.grid(row=1, column=0, sticky="ew", padx=16, pady=(0, 3))

        body = tk.Frame(tab, bg=C["bg"])
        body.grid(row=2, column=0, sticky="nsew", padx=14, pady=(0, 10))
        body.grid_columnconfigure(0, weight=11, uniform="plugcol")
        body.grid_columnconfigure(1, weight=13, uniform="plugcol")
        body.grid_rowconfigure(0, weight=1)

        # ---- 左：已安装插件管理 ----
        lcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        lcard.grid(row=0, column=0, sticky="nsew", padx=(0, 10))
        lcard.grid_columnconfigure(0, weight=1)
        lcard.grid_rowconfigure(2, weight=1)
        lhead = tk.Frame(lcard, bg=C["panel"])
        lhead.grid(row=0, column=0, sticky="ew", padx=12, pady=(10, 5))
        tk.Label(lhead, text="已安装插件", font=(FONT_FAMILY, 11, "bold"), fg=C["text"], bg=C["panel"]).pack(side="left")
        self.lbl_plugin_count = tk.Label(lhead, text="", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"])
        self.lbl_plugin_count.pack(side="right")
        tk.Label(lcard, text="点击查看详情，双击启用 / 停用；修改后重启服务端生效。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left",
                 wraplength=520).grid(row=1, column=0, sticky="ew", padx=12, pady=(0, 3))

        lwrap = tk.Frame(lcard, bg=C["panel"])
        lwrap.grid(row=2, column=0, sticky="nsew", padx=(12, 2), pady=(0, 4))
        self.plugin_installed_tree = ttk.Treeview(lwrap, columns=("state", "name", "version", "type", "size"),
                                                  show="headings", style="Dark.Treeview",
                                                  selectmode="browse", height=9)
        self.plugin_installed_tree.heading("state", text="状态", anchor="w")
        self.plugin_installed_tree.column("state", width=56, minwidth=48, stretch=False, anchor="w")
        self.plugin_installed_tree.heading("name", text="插件名称", anchor="w")
        self.plugin_installed_tree.column("name", width=170, minwidth=110, stretch=True, anchor="w")
        self.plugin_installed_tree.heading("version", text="版本", anchor="w")
        self.plugin_installed_tree.column("version", width=62, minwidth=50, stretch=False, anchor="w")
        self.plugin_installed_tree.heading("type", text="来源", anchor="w")
        self.plugin_installed_tree.column("type", width=58, minwidth=48, stretch=False, anchor="w")
        self.plugin_installed_tree.heading("size", text="大小", anchor="e")
        self.plugin_installed_tree.column("size", width=62, minwidth=50, stretch=False, anchor="e")
        psb = ttk.Scrollbar(lwrap, orient="vertical", command=self.plugin_installed_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.plugin_installed_tree.configure(yscrollcommand=psb.set)
        self.plugin_installed_tree.pack(side="left", fill="both", expand=True)
        psb.pack(side="right", fill="y")

        self.lbl_plugin_detail = tk.Label(lcard, text="尚未选择插件。", font=(FONT_FAMILY, 8), fg=C["muted"],
                                          bg=C["panel"], anchor="w", justify="left", wraplength=480, height=4)
        self.lbl_plugin_detail.grid(row=3, column=0, sticky="ew", padx=12, pady=(0, 5))

        lbar = tk.Frame(lcard, bg=C["panel"])
        lbar.grid(row=4, column=0, sticky="ew", padx=12, pady=(0, 9))
        for col in range(4):
            lbar.grid_columnconfigure(col, weight=1, uniform="pbtn")
        self.btn_plugin_toggle = self.make_button(lbar, "启用 / 停用", self._on_plugin_toggle,
                                                  font_size=8, padx=5, pady=5)
        self.btn_plugin_toggle.grid(row=0, column=0, sticky="ew", padx=(0, 3))
        self.btn_plugin_delete = self.make_button(lbar, "删除选中", self._on_plugin_delete,
                                                  font_size=8, padx=5, pady=5)
        self.btn_plugin_delete.grid(row=0, column=1, sticky="ew", padx=3)
        self.btn_plugin_install_local = self.make_button(lbar, "安装本地 JAR", self._on_plugin_install_local,
                                                         font_size=8, padx=5, pady=5)
        self.btn_plugin_install_local.grid(row=0, column=2, sticky="ew", padx=3)
        self.btn_plugin_fill_all = self.make_button(lbar, "补齐内置插件", self._on_plugin_install_all_builtin,
                                                    font_size=8, padx=5, pady=5)
        self.btn_plugin_fill_all.grid(row=0, column=3, sticky="ew", padx=(3, 0))
        for _b in (self.btn_plugin_toggle, self.btn_plugin_delete, self.btn_plugin_install_local, self.btn_plugin_fill_all):
            self._register_action_btn(_b)

        # ---- 右：内置插件 / 在线下载 ----
        rcard = tk.Frame(body, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        rcard.grid(row=0, column=1, sticky="nsew")
        rcard.grid_columnconfigure(0, weight=1)
        rcard.grid_rowconfigure(0, weight=1)
        self.plugin_right_nb = ttk.Notebook(rcard)
        self.plugin_right_nb.grid(row=0, column=0, sticky="nsew", padx=8, pady=8)
        self.tab_plugin_builtin = tk.Frame(self.plugin_right_nb, bg=C["panel"], padx=10, pady=8)
        self.tab_plugin_online = tk.Frame(self.plugin_right_nb, bg=C["panel"], padx=10, pady=8)
        self.plugin_right_nb.add(self.tab_plugin_builtin, text="  内置插件  ")
        self.plugin_right_nb.add(self.tab_plugin_online, text="  在线下载  ")

        b = self.tab_plugin_builtin
        b.grid_columnconfigure(0, weight=1)
        b.grid_rowconfigure(2, weight=1)
        tk.Label(b, text="PythonMC 内置服务器插件", font=(FONT_FAMILY, 10, "bold"), fg=C["text"],
                 bg=C["panel"], anchor="w").grid(row=0, column=0, sticky="ew")
        tk.Label(b, text="交易 / PVP / 地形 / 管理员 / 管家 / 趣味 / 幸运方块 / 功能菜单 · 启动服务端自动从 GitHub 更新",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left",
                 wraplength=580).grid(row=1, column=0, sticky="ew", pady=(1, 4))

        bwrap = tk.Frame(b, bg=C["panel"])
        bwrap.grid(row=2, column=0, sticky="nsew")
        self.plugin_builtin_tree = ttk.Treeview(bwrap, columns=("state", "name", "category", "size"),
                                                show="headings", style="Dark.Treeview",
                                                selectmode="browse", height=7)
        self.plugin_builtin_tree.heading("state", text="状态", anchor="w")
        self.plugin_builtin_tree.column("state", width=72, minwidth=58, stretch=False, anchor="w")
        self.plugin_builtin_tree.heading("name", text="内置插件", anchor="w")
        self.plugin_builtin_tree.column("name", width=190, minwidth=120, stretch=True, anchor="w")
        self.plugin_builtin_tree.heading("category", text="分类", anchor="w")
        self.plugin_builtin_tree.column("category", width=58, minwidth=50, stretch=False, anchor="w")
        self.plugin_builtin_tree.heading("size", text="大小", anchor="e")
        self.plugin_builtin_tree.column("size", width=64, minwidth=54, stretch=False, anchor="e")
        bsb = ttk.Scrollbar(bwrap, orient="vertical", command=self.plugin_builtin_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.plugin_builtin_tree.configure(yscrollcommand=bsb.set)
        self.plugin_builtin_tree.pack(side="left", fill="both", expand=True)
        bsb.pack(side="right", fill="y")

        self.lbl_plugin_builtin_detail = tk.Label(b, text="选择一个内置插件查看功能介绍与指令。",
                                                  font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"],
                                                  anchor="w", justify="left", wraplength=580, height=4)
        self.lbl_plugin_builtin_detail.grid(row=3, column=0, sticky="ew", pady=(3, 4))

        bbar = tk.Frame(b, bg=C["panel"])
        bbar.grid(row=4, column=0, sticky="ew")
        for _col in range(3):
            bbar.grid_columnconfigure(_col, weight=1, uniform="bbtn")
        self.btn_plugin_builtin_install = self.make_button(bbar, "安装/更新选中", self._on_plugin_builtin_install,
                                                           kind="accent", font_size=8, padx=6, pady=5)
        self.btn_plugin_builtin_install.grid(row=0, column=0, sticky="ew", padx=(0, 3))
        self.btn_plugin_builtin_update_all = self.make_button(bbar, "本地更新全部", self._on_plugin_update_all_builtin,
                                                              font_size=8, padx=6, pady=5)
        self.btn_plugin_builtin_update_all.grid(row=0, column=1, sticky="ew", padx=3)
        self.btn_plugin_github_update = self.make_button(bbar, "GitHub 更新", self._on_plugin_github_update,
                                                         kind="accent", font_size=8, padx=6, pady=5)
        self.btn_plugin_github_update.grid(row=0, column=2, sticky="ew", padx=(3, 0))
        self._register_action_btn(self.btn_plugin_builtin_install)
        self._register_action_btn(self.btn_plugin_builtin_update_all)
        self._register_action_btn(self.btn_plugin_github_update)

        # 在线下载
        o = self.tab_plugin_online
        o.grid_columnconfigure(0, weight=1)
        o.grid_rowconfigure(3, weight=1)
        tk.Label(o, text="在线下载服务器插件（Modrinth · Paper / Spigot / Bukkit）", font=(FONT_FAMILY, 10, "bold"),
                 fg=C["text"], bg=C["panel"], anchor="w").grid(row=0, column=0, sticky="ew")
        sr = tk.Frame(o, bg=C["panel"])
        sr.grid(row=1, column=0, sticky="ew", pady=(5, 4))
        tk.Label(sr, text="关键词", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.plugin_query_entry = ui_entry(sr, self.plugin_query_var, width=12)
        self.plugin_query_entry.pack(side="left", padx=(4, 6), ipady=3)
        tk.Label(sr, text="版本", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.plugin_gv_cb = ui_combo(sr, self.plugin_gv_var, ["全部", "1.21.5", "1.21.4", "1.21.1", "1.20.6", "1.20.4",
                                                              "1.20.1", "1.19.4", "1.19.2", "1.18.2", "1.16.5", "1.12.2"],
                                    width=7, state="normal")
        self.plugin_gv_cb.pack(side="left", padx=(4, 6))
        tk.Label(sr, text="排序", font=(FONT_FAMILY, 8), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.plugin_sort_cb = ui_combo(sr, self.plugin_sort_var, ["下载量", "相关度", "最近更新"], width=7)
        self.plugin_sort_cb.pack(side="left", padx=(4, 6))
        self.btn_plugin_search = self.make_button(sr, "搜索插件", self._on_plugin_search, kind="accent",
                                                  font_size=9, padx=9, pady=4)
        self.btn_plugin_search.pack(side="right")
        self._register_action_btn(self.btn_plugin_search)

        tk.Label(o, text="搜索结果（点击查看可用版本）", font=(FONT_FAMILY, 8, "bold"), fg=C["muted"],
                 bg=C["panel"], anchor="w").grid(row=2, column=0, sticky="ew", pady=(3, 2))
        rwrap = tk.Frame(o, bg=C["panel"])
        rwrap.grid(row=3, column=0, sticky="nsew", pady=(0, 4))
        self.plugin_results_tree = ttk.Treeview(rwrap, columns=("downloads",), show="tree headings",
                                                style="Dark.Treeview", selectmode="browse", height=5)
        self.plugin_results_tree.heading("#0", text="插件名称", anchor="w")
        self.plugin_results_tree.column("#0", width=280, minwidth=160, stretch=True, anchor="w")
        self.plugin_results_tree.heading("downloads", text="下载量", anchor="e")
        self.plugin_results_tree.column("downloads", width=70, minwidth=56, stretch=False, anchor="e")
        rsb = ttk.Scrollbar(rwrap, orient="vertical", command=self.plugin_results_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.plugin_results_tree.configure(yscrollcommand=rsb.set)
        self.plugin_results_tree.pack(side="left", fill="both", expand=True)
        rsb.pack(side="right", fill="y")

        prow = tk.Frame(o, bg=C["panel"])
        prow.grid(row=4, column=0, sticky="ew", pady=(3, 2))
        tk.Label(prow, text="下载版本", font=(FONT_FAMILY, 8, "bold"), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.plugin_version_cb = ui_combo(prow, self.plugin_version_var, [], width=38, state="readonly")
        self.plugin_version_cb.pack(side="left", fill="x", expand=True, padx=(6, 0))

        self.lbl_plugin_ver_hint = tk.Label(o, text="搜索并选择插件后，在上方「下载版本」选择兼容 Paper / Spigot 的版本，再点右下角下载安装。",
                                            font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w",
                                            justify="left", wraplength=580, height=3)
        self.lbl_plugin_ver_hint.grid(row=5, column=0, sticky="ew", pady=(0, 4))
        obar = tk.Frame(o, bg=C["panel"])
        obar.grid(row=6, column=0, sticky="ew")
        tk.Label(obar, text="数据来源：Modrinth", font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).pack(side="left")
        self.btn_plugin_download = self.make_button(obar, "下载并安装选中版本", self._on_plugin_download,
                                                    kind="accent", font_size=9, padx=10, pady=5)
        self.btn_plugin_download.pack(side="right")
        self._register_action_btn(self.btn_plugin_download)

        # ---- 服务端 MOD（混合服 mods 目录） ----
        self.smod_tab = tk.Frame(self.plugin_right_nb, bg=C["panel"], padx=10, pady=8)
        self.plugin_right_nb.add(self.smod_tab, text="  服务端 MOD  ")
        self.smod_tab.grid_columnconfigure(0, weight=1)
        self.smod_tab.grid_rowconfigure(0, weight=1)
        self.smod_sub_nb = ttk.Notebook(self.smod_tab)
        self.smod_sub_nb.grid(row=0, column=0, sticky="nsew")
        self.tab_smod_installed = tk.Frame(self.smod_sub_nb, bg=C["panel"], padx=8, pady=8)
        self.tab_smod_online = tk.Frame(self.smod_sub_nb, bg=C["panel"], padx=8, pady=8)
        self.smod_sub_nb.add(self.tab_smod_installed, text="  已安装 MOD  ")
        self.smod_sub_nb.add(self.tab_smod_online, text="  在线下载 MOD  ")

        mi = self.tab_smod_installed
        mi.grid_columnconfigure(0, weight=1)
        mi.grid_rowconfigure(2, weight=1)
        tk.Label(mi, text="已安装服务端 MOD（server_dir/mods）", font=(FONT_FAMILY, 10, "bold"),
                 fg=C["text"], bg=C["panel"], anchor="w").grid(row=0, column=0, sticky="ew")
        tk.Label(mi, text="混合服同时读取 plugins/ 插件和 mods/ MOD；.disabled 文件不会加载，修改后重启服务端生效。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w", justify="left",
                 wraplength=560).grid(row=1, column=0, sticky="ew", pady=(1, 4))
        mwrap = tk.Frame(mi, bg=C["panel"])
        mwrap.grid(row=2, column=0, sticky="nsew", pady=(0, 4))
        self.smod_installed_tree = ttk.Treeview(mwrap, columns=("state", "name", "version", "loader", "size"),
                                               show="headings", style="Dark.Treeview",
                                               selectmode="browse", height=4)
        self.smod_installed_tree.heading("state", text="状态", anchor="w")
        self.smod_installed_tree.column("state", width=56, minwidth=48, stretch=False, anchor="w")
        self.smod_installed_tree.heading("name", text="MOD 名称", anchor="w")
        self.smod_installed_tree.column("name", width=190, minwidth=120, stretch=True, anchor="w")
        self.smod_installed_tree.heading("version", text="版本", anchor="w")
        self.smod_installed_tree.column("version", width=68, minwidth=52, stretch=False, anchor="w")
        self.smod_installed_tree.heading("loader", text="加载器", anchor="w")
        self.smod_installed_tree.column("loader", width=64, minwidth=52, stretch=False, anchor="w")
        self.smod_installed_tree.heading("size", text="大小", anchor="e")
        self.smod_installed_tree.column("size", width=62, minwidth=52, stretch=False, anchor="e")
        msb = ttk.Scrollbar(mwrap, orient="vertical", command=self.smod_installed_tree.yview,
                            style="Dark.Vertical.TScrollbar")
        self.smod_installed_tree.configure(yscrollcommand=msb.set)
        self.smod_installed_tree.pack(side="left", fill="both", expand=True)
        msb.pack(side="right", fill="y")
        self.smod_installed_tree.bind("<<TreeviewSelect>>", self._on_smod_select)
        self.smod_detail = tk.Label(mi, text="尚未选择 MOD。", font=(FONT_FAMILY, 8), fg=C["muted"],
                                       bg=C["panel"], anchor="w", justify="left", wraplength=540, height=2)
        self.smod_detail.grid(row=3, column=0, sticky="ew", pady=(0, 5))
        mbar = tk.Frame(mi, bg=C["panel"])
        mbar.grid(row=4, column=0, sticky="ew")
        for _col in range(4):
            mbar.grid_columnconfigure(_col, weight=1, uniform="mbtn")
        self.btn_smod_toggle = self.make_button(mbar, "启用 / 停用", self._on_smod_toggle, font_size=8, padx=5, pady=5)
        self.btn_smod_toggle.grid(row=0, column=0, sticky="ew", padx=(0, 3))
        self.btn_smod_delete = self.make_button(mbar, "删除选中", self._on_smod_delete, font_size=8, padx=5, pady=5)
        self.btn_smod_delete.grid(row=0, column=1, sticky="ew", padx=3)
        self.btn_smod_install_local = self.make_button(mbar, "安装本地 MOD", self._on_smod_install_local,
                                                      font_size=8, padx=5, pady=5)
        self.btn_smod_install_local.grid(row=0, column=2, sticky="ew", padx=3)
        self.btn_smod_refresh = self.make_button(mbar, "刷新 MOD 列表", self._refresh_plugin_tab,
                                                font_size=8, padx=5, pady=5)
        self.btn_smod_refresh.grid(row=0, column=3, sticky="ew", padx=(3, 0))
        for _b in (self.btn_smod_toggle, self.btn_smod_delete, self.btn_smod_install_local, self.btn_smod_refresh):
            self._register_action_btn(_b)

        mo = self.tab_smod_online
        mo.grid_columnconfigure(0, weight=1)
        mo.grid_rowconfigure(1, weight=1)
        msr = tk.Frame(mo, bg=C["panel"])
        msr.grid(row=0, column=0, sticky="ew", pady=(0, 4))
        msr.grid_columnconfigure(0, weight=1)
        self.smod_query_entry = ui_entry(msr, self.smod_query_var, width=12)
        self.smod_query_entry.grid(row=0, column=0, sticky="ew", padx=(0, 4), ipady=3)
        self.smod_loader_cb = ui_combo(msr, self.smod_loader_var, ["自动（Forge/NeoForge/Fabric）", "Forge", "NeoForge", "Fabric"],
                                      width=13, state="readonly")
        self.smod_loader_cb.grid(row=0, column=1, sticky="ew", padx=(0, 4))
        self.smod_gv_cb = ui_combo(msr, self.smod_gv_var, ["全部", "1.21.1", "1.20.6", "1.20.4", "1.20.2", "1.20.1", "1.19.4", "1.19.3", "1.19.2", "1.18.2", "1.16.5", "1.12.2"],
                                  width=6, state="normal")
        self.smod_gv_cb.grid(row=0, column=2, sticky="ew", padx=(0, 4))
        self.btn_smod_search = self.make_button(msr, "搜索 MOD", self._on_smod_search, kind="accent",
                                               font_size=9, padx=8, pady=4)
        self.btn_smod_search.grid(row=0, column=3, sticky="e")
        self._register_action_btn(self.btn_smod_search)

        mrw = tk.Frame(mo, bg=C["panel"])
        mrw.grid(row=1, column=0, sticky="nsew", pady=(0, 3))
        self.smod_results_tree = ttk.Treeview(mrw, columns=("downloads",), show="tree headings",
                                             style="Dark.Treeview", selectmode="browse", height=3)
        self.smod_results_tree.heading("#0", text="MOD 名称（Modrinth · Forge / NeoForge / Fabric）", anchor="w")
        self.smod_results_tree.column("#0", width=310, minwidth=160, stretch=True, anchor="w")
        self.smod_results_tree.heading("downloads", text="下载量", anchor="e")
        self.smod_results_tree.column("downloads", width=64, minwidth=52, stretch=False, anchor="e")
        mrsb = ttk.Scrollbar(mrw, orient="vertical", command=self.smod_results_tree.yview,
                             style="Dark.Vertical.TScrollbar")
        self.smod_results_tree.configure(yscrollcommand=mrsb.set)
        self.smod_results_tree.pack(side="left", fill="both", expand=True)
        mrsb.pack(side="right", fill="y")
        self.smod_results_tree.bind("<<TreeviewSelect>>", self._on_smod_result_select)

        self.smod_ver_hint = tk.Label(mo, text="输入关键词和版本后点「搜索 MOD」，再选择对应 Forge / NeoForge / Fabric 版本下载安装。",
                                         font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"], anchor="w",
                                         justify="left", wraplength=540, height=2)
        self.smod_ver_hint.grid(row=2, column=0, sticky="ew", pady=(0, 3))
        mobar = tk.Frame(mo, bg=C["panel"])
        mobar.grid(row=3, column=0, sticky="ew")
        tk.Label(mobar, text="下载版本", font=(FONT_FAMILY, 8, "bold"), fg=C["muted"], bg=C["panel"]).pack(side="left")
        self.smod_version_cb = ui_combo(mobar, self.smod_version_var, [], width=24, state="readonly")
        self.smod_version_cb.pack(side="left", fill="x", expand=True, padx=(5, 5))
        self.smod_version_cb.bind("<<ComboboxSelected>>", self._on_smod_version_combo_changed)
        self.btn_smod_download = self.make_button(mobar, "下载并安装 MOD", self._on_smod_download,
                                                 kind="accent", font_size=8, padx=8, pady=4)
        self.btn_smod_download.pack(side="right")
        self._register_action_btn(self.btn_smod_download)

    def _plugin_server_dir(self) -> Path:
        try:
            return self._server_dir_path()
        except Exception:
            return Path(self.server_dir_var.get().strip() or (Path(DEFAULT_BASE_DIR) / "Server")).expanduser()

    @staticmethod
    def _plugin_short_path(raw: Any, maxlen: int = 46) -> str:
        s = str(raw)
        if len(s) <= maxlen:
            return s
        half = max(10, (maxlen - 3) // 2)
        return s[:half] + "..." + s[-half:]

    def _plugin_require_backend(self) -> bool:
        if pluginmgr is not None:
            return True
        msg = "插件管理模块 pymc_plugin_manager.py 加载失败，请确认程序文件完整。"
        self._append_log("ERROR", msg)
        if not self.no_popup:
            messagebox.showerror("服务器插件", msg, parent=self.root)
        return False

    def _plugin_is_plugin_server(self) -> bool:
        try:
            kind = self._selected_server_kind()
        except Exception:
            kind = "vanilla"
        return kind in ("paper", "hybrid")

    def _plugin_selected_filename(self) -> str:
        try:
            sel = self.plugin_installed_tree.selection()
            return str(sel[0]) if sel else ""
        except Exception:
            return ""

    def _plugin_selected_builtin_id(self) -> str:
        try:
            sel = self.plugin_builtin_tree.selection()
            return str(sel[0]) if sel else ""
        except Exception:
            return ""

    def _on_plugin_open_dir(self) -> None:
        if not self._plugin_require_backend():
            return
        try:
            d = pluginmgr.plugins_dir(self._plugin_server_dir(), True)
        except Exception as e:
            self._append_log("ERROR", "无法创建插件目录：%s" % friendly_error(e))
            return
        self._open_dir_path(str(d))

    def _refresh_plugin_tab(self) -> None:
        if pluginmgr is None or not hasattr(self, "plugin_installed_tree"):
            return
        server_dir = self._plugin_server_dir()
        pdir = pluginmgr.plugins_dir(server_dir, create=False)
        mdir = pluginmgr.mods_dir(server_dir, create=False)
        kind_label = self._server_kind_label()
        try:
            self.lbl_plugin_target.configure(
                text="服务端目录：%s    插件目录：%s    MOD 目录：%s" % (
                    self._plugin_short_path(server_dir, 30),
                    self._plugin_short_path(pdir, 26),
                    self._plugin_short_path(mdir, 26)))
        except Exception:
            pass
        if self._plugin_is_plugin_server():
            try:
                if self._selected_server_kind() == "hybrid":
                    core = srvmgr.hybrid_core_info(self.server_version_var.get().strip()) if srvmgr is not None else None
                    core_txt = ("%s %s" % (core.get("core_name"), core.get("loader_name"))) if core else "Forge / NeoForge / Fabric"
                    txt = ("服务端类型：%s（%s 混合核心：Bukkit/Spigot/Paper 插件放 plugins/，MOD 放 mods/，两类同时加载）"
                           % (kind_label, core_txt))
                else:
                    txt = "服务端类型：%s（支持 Bukkit / Spigot / Paper 插件）" % kind_label
                self.lbl_plugin_kind_hint.configure(text=txt, fg=C["green"])
            except Exception:
                pass
        else:
            try:
                self.lbl_plugin_kind_hint.configure(
                    text="当前服务端类型为「%s」，不加载 Bukkit 系插件也不加载混合服 MOD；请到「联机服务端」切换为「混合服（插件 + MOD）」或 Paper。"
                         % kind_label, fg=C["yellow"])
            except Exception:
                pass
        # 已安装列表
        try:
            old_sel = self._plugin_selected_filename()
            self.plugin_installed_tree.delete(*self.plugin_installed_tree.get_children())
            self._plugin_rows = {}
            rows = pluginmgr.list_installed_plugins(server_dir)
            for r in rows:
                fn = r["filename"]
                self._plugin_rows[fn] = r
                state = "已启用" if r.get("enabled") else "已停用"
                if not r.get("valid"):
                    state = "无效"
                src = "内置" if r.get("builtin") else "在线"
                self.plugin_installed_tree.insert("", "end", iid=fn,
                                                  values=(state, r.get("name") or fn, r.get("version") or "-",
                                                          src, pluginmgr._fmt_size(r.get("size"))))
            enabled_n = sum(1 for r in rows if r.get("enabled"))
            self.lbl_plugin_count.configure(text="共 %d 个 · 启用 %d 个" % (len(rows), enabled_n))
            if rows:
                pick = old_sel if old_sel in self._plugin_rows else rows[0]["filename"]
                self.plugin_installed_tree.selection_set(pick)
                self._on_plugin_select()
            else:
                try:
                    self.btn_plugin_toggle.configure(text="启用 / 停用")
                    self.lbl_plugin_detail.configure(text="当前服务端还没有安装插件。可在右侧「内置插件」一键安装，或在「在线下载」搜索插件。")
                except Exception:
                    pass
            warns = pluginmgr.analyze_plugin_conflicts(server_dir) + pluginmgr.analyze_mod_conflicts(server_dir)
            if warns:
                self.lbl_plugin_conflicts.configure(text="检查：" + "；".join(warns), fg=C["yellow"])
            else:
                self.lbl_plugin_conflicts.configure(text="")
        except Exception as e:
            self._append_log("ERROR", "读取已安装插件失败：%s" % friendly_error(e))
        # 服务端 MOD 列表
        self._refresh_smod_installed(server_dir)
        # 内置插件列表
        try:
            old_b = self._plugin_selected_builtin_id()
            self.plugin_builtin_tree.delete(*self.plugin_builtin_tree.get_children())
            self._plugin_builtin_rows = {}
            items = pluginmgr.bundled_plugins_status(server_dir, app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR)
            self._plugin_builtin_items = items
            for it in items:
                pid = it["id"]
                self._plugin_builtin_rows[pid] = it
                if not it.get("available"):
                    state = "文件缺失"
                elif it.get("enabled"):
                    state = "已启用"
                elif it.get("installed"):
                    state = "已停用"
                else:
                    state = "未安装"
                self.plugin_builtin_tree.insert("", "end", iid=pid,
                                                values=(state, it.get("name") or pid, it.get("category") or "-",
                                                        pluginmgr._fmt_size(it.get("size"))))
            if items:
                pick = old_b if old_b in self._plugin_builtin_rows else items[0]["id"]
                self.plugin_builtin_tree.selection_set(pick)
                self._on_plugin_builtin_select()
        except Exception as e:
            self._append_log("ERROR", "读取内置插件失败：%s" % friendly_error(e))
        self._maybe_plugin_auto_github_update()

    def _maybe_plugin_auto_github_update(self) -> None:
        if getattr(self, "_plugin_github_auto_checked", True):
            return
        self._plugin_github_auto_checked = True
        if pluginmgr is None or not hasattr(pluginmgr, "auto_update_builtin_plugins_from_github"):
            return
        if os.environ.get("PYMC_NO_GITHUB_AUTOUPDATE"):
            return
        try:
            server_dir = self._plugin_server_dir()
            pdir = pluginmgr.plugins_dir(server_dir, False)
            if not pdir.is_dir():
                return
            has_any = False
            for info in getattr(pluginmgr, "BUILTIN_PLUGINS", []):
                jar = str(info.get("jar") or "")
                if jar and ((pdir / jar).is_file() or (pdir / (jar + ".disabled")).is_file()):
                    has_any = True
                    break
            if not has_any:
                return
        except Exception:
            return

        def worker() -> None:
            try:
                res = pluginmgr.auto_update_builtin_plugins_from_github(server_dir, timeout=6.0, total_timeout=15.0)
                self.queue.put(("plugin_github_auto", {"ok": True, "result": res, "auto": True}))
            except Exception as e:
                self.queue.put(("plugin_github_auto", {"ok": False, "error": friendly_error(e), "auto": True}))

        threading.Thread(target=worker, name="pymc-plugin-github-auto", daemon=True).start()

    def _on_plugin_github_update(self) -> None:
        if not self._plugin_require_backend():
            return
        if getattr(self, "_plugin_github_busy", False):
            return
        if pluginmgr is None or not hasattr(pluginmgr, "update_builtin_plugins_from_github"):
            self._append_log("ERROR", "当前插件管理模块不支持 GitHub 更新，请更新启动器文件。")
            return
        self._plugin_github_busy = True
        try:
            self.btn_plugin_github_update.configure(state="disabled")
        except Exception:
            pass
        server_dir = self._plugin_server_dir()
        self._append_log("STEP", "正在连接 GitHub 检查内置插件更新（按文件内容对比）…")

        def worker() -> None:
            try:
                res = pluginmgr.update_builtin_plugins_from_github(server_dir, install_missing=True,
                                                                   timeout=10.0, total_timeout=35.0)
                self.queue.put(("plugin_github_update", {"ok": True, "result": res, "auto": False}))
            except Exception as e:
                self.queue.put(("plugin_github_update", {"ok": False, "error": friendly_error(e), "auto": False}))

        threading.Thread(target=worker, name="pymc-plugin-github-update", daemon=True).start()

    def _on_plugin_github_open(self) -> None:
        url = "https://github.com/LL-8-netizen/PythonMC-Downloader/tree/main/assets/server_plugins"
        try:
            if pluginmgr is not None:
                url = getattr(pluginmgr, "GITHUB_PLUGINS_DIR_URL", url)
        except Exception:
            pass
        try:
            webbrowser.open(url)
            self._append_log("INFO", "已打开 GitHub 插件仓库：%s" % url)
        except Exception as e:
            self._append_log("ERROR", "无法打开浏览器：%s" % friendly_error(e))

    def _handle_plugin_github_result(self, evt: Dict[str, Any]) -> None:
        if not evt.get("auto"):
            self._plugin_github_busy = False
            try:
                self.btn_plugin_github_update.configure(state="normal")
            except Exception:
                pass
        if not evt.get("ok"):
            msg = "GitHub 插件更新失败：%s" % evt.get("error")
            self._append_log("ERROR", msg)
            if not evt.get("auto") and not self.no_popup:
                messagebox.showerror("GitHub 插件更新", msg, parent=self.root)
            return
        res = evt.get("result") or {}
        updated = list(res.get("updated") or [])
        installed = list(res.get("installed") or [])
        unchanged = list(res.get("unchanged") or [])
        errors = list(res.get("errors") or [])
        parts = []
        if updated:
            parts.append("更新 %d 个（%s）" % (len(updated), "、".join(updated)))
        if installed:
            parts.append("新装 %d 个（%s）" % (len(installed), "、".join(installed)))
        if unchanged and not updated and not installed:
            parts.append("已是最新（%d 个）" % len(unchanged))
        if errors:
            parts.append("提示：" + "；".join(errors[:2]))
        if res.get("offline") and not updated and not installed:
            msg = "暂时无法连接 GitHub，本地插件保持不变。"
        elif not parts:
            msg = "内置插件没有变化。"
        else:
            msg = "GitHub 插件更新：" + "，".join(parts)
        if updated or installed:
            self._append_log("OK", msg)
            self._refresh_plugin_tab()
        elif errors:
            self._append_log("WARN", msg)
        else:
            if not evt.get("auto"):
                self._append_log("INFO", msg)
        if not evt.get("auto") and not self.no_popup:
            if errors and not updated and not installed:
                messagebox.showwarning("GitHub 插件更新", msg, parent=self.root)
            else:
                messagebox.showinfo("GitHub 插件更新", msg, parent=self.root)

    def _on_plugin_select(self, _e=None) -> None:
        fn = self._plugin_selected_filename()
        row = self._plugin_rows.get(fn)
        if not row:
            return
        try:
            self.btn_plugin_toggle.configure(text="停用选中插件" if row.get("enabled") else "启用选中插件")
        except Exception:
            pass
        lines = []
        if not row.get("valid"):
            lines.append("无效插件：%s（%s）" % (row.get("name") or fn, row.get("error") or "无法识别"))
        else:
            lines.append("%s  v%s  ·  %s  ·  %s" % (row.get("name"), row.get("version") or "未知",
                                                  "内置" if row.get("builtin") else "在线",
                                                  "已启用" if row.get("enabled") else "已停用"))
        if row.get("commands"):
            lines.append("指令：" + "  ".join(row["commands"][:5]))
        desc = str(row.get("description") or "").strip()
        if desc:
            lines.append("介绍：" + (desc[:74] + "…" if len(desc) > 74 else desc))
        lines.append("文件：%s  作者：%s" % (row.get("filename"), row.get("author") or "未知"))
        try:
            self.lbl_plugin_detail.configure(text="\n".join(lines[:4]))
        except Exception:
            pass

    def _on_plugin_builtin_select(self, _e=None) -> None:
        pid = self._plugin_selected_builtin_id()
        it = self._plugin_builtin_rows.get(pid)
        if not it:
            return
        ver = ""
        try:
            if it.get("path"):
                ver = str(pluginmgr.read_plugin_metadata(it["path"]).get("version") or "")
        except Exception:
            pass
        state = "已启用" if it.get("enabled") else ("已停用（可在左侧启用）" if it.get("installed") else "未安装")
        desc = str(it.get("desc") or "")
        lines = [
            "%s  v%s  ·  %s  ·  %s" % (it.get("name"), ver or "1.7.4", it.get("category") or "", state),
            "指令：" + "  ".join((it.get("commands") or [])[:6]),
            desc[:78] + ("…" if len(desc) > 78 else ""),
            "文件：%s" % it.get("jar"),
        ]
        try:
            self.lbl_plugin_builtin_detail.configure(text="\n".join(lines[:4]))
        except Exception:
            pass

    def _plugin_after_change(self, msg: str, level: str = "OK") -> None:
        self._append_log(level, msg)
        self._refresh_plugin_tab()
        srv = getattr(self, "mc_server", None)
        if srv is not None and srv.is_running():
            self._append_log("INFO", "服务端正在运行：重启服务端后插件变更才会生效。")

    def _on_plugin_toggle(self) -> None:
        if not self._plugin_require_backend():
            return
        fn = self._plugin_selected_filename()
        if not fn:
            self._append_log("WARN", "请先在左侧列表选择一个插件。")
            return
        row = self._plugin_rows.get(fn) or {}
        try:
            if row.get("enabled"):
                new_name = pluginmgr.disable_plugin(self._plugin_server_dir(), fn)
                self._plugin_after_change("已停用插件：%s（文件重命名为 %s）" % (row.get("name") or fn, new_name))
            else:
                new_name = pluginmgr.enable_plugin(self._plugin_server_dir(), fn)
                self._plugin_after_change("已启用插件：%s（文件重命名为 %s）" % (row.get("name") or fn, new_name))
        except Exception as e:
            self._append_log("ERROR", "切换插件启用状态失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("插件管理", friendly_error(e), parent=self.root)

    def _on_plugin_delete(self) -> None:
        if not self._plugin_require_backend():
            return
        fn = self._plugin_selected_filename()
        if not fn:
            self._append_log("WARN", "请先在左侧列表选择一个插件。")
            return
        row = self._plugin_rows.get(fn) or {}
        if not self.no_popup:
            if not messagebox.askyesno("删除插件", "确定要从服务端删除插件「%s」吗？\n文件：%s\n删除后需要重启服务端生效。"
                                       % (row.get("name") or fn, fn), parent=self.root):
                return
        try:
            deleted = pluginmgr.delete_plugin(self._plugin_server_dir(), fn)
            self._plugin_after_change("已删除插件文件：%s" % deleted)
        except Exception as e:
            self._append_log("ERROR", "删除插件失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("插件管理", friendly_error(e), parent=self.root)

    def _on_plugin_install_local(self) -> None:
        if not self._plugin_require_backend():
            return
        cur = str(self._plugin_server_dir())
        try:
            Path(cur).mkdir(parents=True, exist_ok=True)
        except Exception:
            pass
        chosen = filedialog.askopenfilename(title="选择要安装的服务端插件 JAR",
                                            initialdir=cur if os.path.isdir(cur) else str(APP_HOME_DIR),
                                            parent=self.root,
                                            filetypes=[("Minecraft 服务端插件", "*.jar"), ("所有文件", "*.*")])
        if not chosen:
            return
        try:
            res = pluginmgr.install_plugin_jar(self._plugin_server_dir(), chosen, overwrite=True)
            extra = ("；已替换旧文件：" + "、".join(res["replaced"])) if res.get("replaced") else ""
            self._plugin_after_change("已安装本地插件：%s（%s）%s" % (res.get("name"), res.get("filename"), extra))
        except Exception as e:
            self._append_log("ERROR", "安装本地插件失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("安装本地插件失败", friendly_error(e), parent=self.root)

    def _on_plugin_install_all_builtin(self) -> None:
        if not self._plugin_require_backend():
            return
        try:
            done = pluginmgr.install_bundled_plugins(self._plugin_server_dir(), overwrite=False,
                                                     app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR)
            if done:
                self._plugin_after_change("已补齐 %d 个内置插件：%s" % (len(done), "、".join(done)))
            else:
                self._append_log("INFO", "内置插件都已存在于服务端插件目录，无需补齐。")
                self._refresh_plugin_tab()
        except Exception as e:
            self._append_log("ERROR", "安装内置插件失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("安装内置插件失败", friendly_error(e), parent=self.root)

    def _on_plugin_builtin_install(self) -> None:
        pid = self._plugin_selected_builtin_id()
        if not pid:
            self._append_log("WARN", "请先在「内置插件」列表选择一个插件。")
            return
        self._plugin_install_builtin_by_id(pid, overwrite=True)

    def _plugin_install_builtin_by_id(self, pid: str, overwrite: bool = True) -> None:
        if not self._plugin_require_backend():
            return
        it = self._plugin_builtin_rows.get(pid) or {}
        try:
            res = pluginmgr.install_bundled_plugin(self._plugin_server_dir(), pid, overwrite=overwrite,
                                                   app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR)
            if res.get("installed"):
                self._plugin_after_change("已安装 / 更新内置插件：%s（%s）" % (res.get("name") or pid, res.get("filename")))
            else:
                self._append_log("INFO", "内置插件已存在：%s" % (it.get("name") or pid))
                self._refresh_plugin_tab()
        except Exception as e:
            self._append_log("ERROR", "安装内置插件失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("安装内置插件失败", friendly_error(e), parent=self.root)

    def _on_plugin_update_all_builtin(self) -> None:
        if not self._plugin_require_backend():
            return
        try:
            done = pluginmgr.install_bundled_plugins(self._plugin_server_dir(), overwrite=True,
                                                     app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR)
            self._plugin_after_change("已更新 %d 个内置插件：%s" % (len(done), "、".join(done) if done else "无"))
        except Exception as e:
            self._append_log("ERROR", "更新内置插件失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("更新内置插件失败", friendly_error(e), parent=self.root)

    # ---- 在线下载（Modrinth）
    @staticmethod
    def _plugin_fmt_downloads(n: Any) -> str:
        try:
            v = int(n or 0)
        except Exception:
            v = 0
        if v >= 1000000:
            return "%.1fM" % (v / 1000000.0)
        if v >= 1000:
            return "%.1fk" % (v / 1000.0)
        return str(v)

    def _on_plugin_search(self, _e=None) -> None:
        if not self._plugin_require_backend():
            return
        q = self.plugin_query_var.get().strip()
        gv = self.plugin_gv_var.get().strip() or "全部"
        sort_map = {"下载量": "downloads", "相关度": "relevance", "最近更新": "updated"}
        index = sort_map.get(self.plugin_sort_var.get().strip(), "downloads")
        self.plugin_search_token += 1
        token = self.plugin_search_token
        self.plugin_versions_token += 1
        self.plugin_versions_list = []
        self.plugin_selected_version = None
        self.plugin_current_project = None
        try:
            self.plugin_results_tree.delete(*self.plugin_results_tree.get_children())
            self.plugin_version_cb["values"] = []
            self.plugin_version_var.set("")
            self.lbl_plugin_ver_hint.configure(text="正在搜索 Modrinth 插件…")
        except Exception:
            pass
        self._append_log("STEP", "搜索 Paper / Spigot 插件：%s（版本 %s，排序 %s）" % (q or "热门", gv, self.plugin_sort_var.get()))

        def worker() -> None:
            try:
                hits = pluginmgr.search_plugins(q, gv, 15, index)
                self.queue.put(("plugin_search", {"token": token, "ok": True, "hits": hits}))
            except Exception as e:
                self.queue.put(("plugin_search", {"token": token, "ok": False, "error": friendly_error(e), "hits": []}))

        threading.Thread(target=worker, name="pymc-plugin-search", daemon=True).start()

    def _handle_plugin_search(self, evt: Dict[str, Any]) -> None:
        if int(evt.get("token") or 0) != self.plugin_search_token:
            return
        if not evt.get("ok"):
            err = str(evt.get("error") or "搜索失败")
            self._append_log("ERROR", "搜索插件失败：%s" % err)
            try:
                self.lbl_plugin_ver_hint.configure(text="搜索失败：%s\n请检查网络后重试。" % err)
            except Exception:
                pass
            return
        hits = evt.get("hits") or []
        self.plugin_hits = {}
        try:
            self.plugin_version_cb["values"] = []
            self.plugin_version_var.set("")
            self.plugin_results_tree.delete(*self.plugin_results_tree.get_children())
            for h in hits:
                pid = str(h.get("project_id") or h.get("slug") or "")
                if not pid:
                    continue
                self.plugin_hits[pid] = h
                title = str(h.get("title") or h.get("slug") or pid)
                self.plugin_results_tree.insert("", "end", iid=pid,
                                                text=title,
                                                values=(self._plugin_fmt_downloads(h.get("downloads")),))
            if hits:
                first = next(iter(self.plugin_hits.keys()))
                self.plugin_results_tree.selection_set(first)
                self._on_plugin_result_select()
                self.lbl_plugin_ver_hint.configure(text="共找到 %d 个插件，点击插件后在上方选择下载版本；数据来源 Modrinth。" % len(hits))
            else:
                self.lbl_plugin_ver_hint.configure(text="没有搜索到插件，请换个关键词或把游戏版本改为「全部」再试。")
            self._append_log("OK" if hits else "WARN", "插件搜索完成：找到 %d 个结果" % len(hits))
        except Exception as e:
            self._append_log("ERROR", "显示插件搜索结果失败：%s" % friendly_error(e))

    def _on_plugin_result_select(self, _e=None) -> None:
        try:
            sel = self.plugin_results_tree.selection()
            pid = str(sel[0]) if sel else ""
        except Exception:
            pid = ""
        hit = self.plugin_hits.get(pid)
        if not hit:
            return
        self.plugin_current_project = hit
        self.plugin_versions_token += 1
        token = self.plugin_versions_token
        self.plugin_versions_list = []
        self.plugin_selected_version = None
        try:
            self.plugin_version_cb["values"] = []
            self.plugin_version_var.set("")
            self.lbl_plugin_ver_hint.configure(text="正在获取「%s」的可用版本…\n%s" % (
                hit.get("title") or "", hit.get("description") or ""))
        except Exception:
            pass
        gv = self.plugin_gv_var.get().strip() or "全部"
        project_id = str(hit.get("project_id") or hit.get("slug") or "")

        def worker() -> None:
            try:
                versions = pluginmgr.get_plugin_versions(project_id, gv)
                self.queue.put(("plugin_versions", {"token": token, "ok": True, "project_id": project_id,
                                                     "versions": versions}))
            except Exception as e:
                self.queue.put(("plugin_versions", {"token": token, "ok": False, "project_id": project_id,
                                                     "error": friendly_error(e), "versions": []}))

        threading.Thread(target=worker, name="pymc-plugin-versions", daemon=True).start()

    def _handle_plugin_versions(self, evt: Dict[str, Any]) -> None:
        if int(evt.get("token") or 0) != self.plugin_versions_token:
            return
        cur = self.plugin_current_project or {}
        if str(evt.get("project_id") or "") != str(cur.get("project_id") or cur.get("slug") or ""):
            return
        if not evt.get("ok"):
            err = str(evt.get("error") or "获取版本失败")
            try:
                self.lbl_plugin_ver_hint.configure(text="获取版本失败：%s\n%s" % (err, cur.get("description") or ""))
            except Exception:
                pass
            self._append_log("WARN", "获取插件版本失败：%s" % err)
            return
        self.plugin_versions_list = list(evt.get("versions") or [])[:40]
        self.plugin_selected_version = None
        try:
            labels = []
            for v in self.plugin_versions_list:
                dt = str(v.get("date_published") or "")[:10]
                loaders = "/".join([x for x in (v.get("loaders") or []) if x in pluginmgr.PLUGIN_LOADERS][:2])
                f = pluginmgr.pick_plugin_file(v)
                size = pluginmgr._fmt_size((f or {}).get("size"))
                label = str(v.get("version_number") or v.get("name") or "版本")
                labels.append("%s  ·  %s  ·  %s  ·  %s" % (label, loaders or "paper/spigot", size, dt))
            self.plugin_version_cb["values"] = labels
            if self.plugin_versions_list:
                self.plugin_version_cb.current(0)
                self._on_plugin_version_combo_changed()
            else:
                self.plugin_version_var.set("")
                self.lbl_plugin_ver_hint.configure(
                    text="当前筛选条件下没有兼容的插件版本。\n可以把游戏版本改为「全部」或换一个插件再试。")
        except Exception as e:
            self._append_log("ERROR", "显示插件版本失败：%s" % friendly_error(e))

    def _on_plugin_version_combo_changed(self, _e=None) -> None:
        try:
            idx = int(self.plugin_version_cb.current())
        except Exception:
            idx = -1
        if idx < 0 or idx >= len(self.plugin_versions_list):
            self.plugin_selected_version = None
            return
        v = self.plugin_versions_list[idx]
        self.plugin_selected_version = v
        f = pluginmgr.pick_plugin_file(v) or {}
        gvs = v.get("game_versions") or []
        gv_txt = "、".join(gvs[:5]) + ("…" if len(gvs) > 5 else "")
        lines = [
            "文件：%s（%s）  类型：%s" % (f.get("filename") or "-", pluginmgr._fmt_size(f.get("size")),
                                        v.get("version_type") or "-"),
            "兼容游戏：%s" % (gv_txt or "-"),
            str((self.plugin_current_project or {}).get("description") or "")[:120],
        ]
        try:
            self.lbl_plugin_ver_hint.configure(text="\n".join(lines))
        except Exception:
            pass

    def _on_plugin_download(self) -> None:
        if not self._plugin_require_backend():
            return
        hit = self.plugin_current_project
        v = self.plugin_selected_version
        if not hit or not v:
            self._append_log("WARN", "请先搜索插件，并在「下载版本」里选择一个版本。")
            if not self.no_popup:
                messagebox.showwarning("下载插件", "请先搜索插件，并在「下载版本」下拉框里选择一个要下载的版本。", parent=self.root)
            return
        f = pluginmgr.pick_plugin_file(v)
        if not f or not f.get("url"):
            self._append_log("WARN", "该版本没有可下载的插件 JAR 文件。")
            return
        server_dir = self._plugin_server_dir()
        url = str(f["url"])
        filename = str(f["filename"])
        sha512 = str(f.get("sha512") or "")
        size = int(f.get("size") or 0)
        title = str(hit.get("title") or hit.get("slug") or "插件")
        ver_txt = str(v.get("version_number") or v.get("name") or "")

        def task(ctx: TaskContext) -> TaskResult:
            ctx.set_totals(size, 1, "准备下载插件：%s" % filename)
            ctx.log("下载插件「%s」%s → %s" % (title, ver_txt, server_dir), "INFO")
            last = [0]

            def on_prog(pct: float, text: str) -> None:
                if size > 0:
                    target = int(size * max(0.0, min(100.0, float(pct))) / 100.0)
                    delta = target - last[0]
                    if delta > 0:
                        last[0] = target
                        ctx.add_bytes(delta)
                ctx.set_status(text)

            res = pluginmgr.download_plugin(server_dir, url, filename, sha512=sha512,
                                            version_label=ver_txt, progress_cb=on_prog,
                                            log_cb=lambda line: ctx.log(line, "INFO"))
            ctx.set_status("插件安装完成")
            try:
                self.queue.put(("plugin_refresh", {}))
            except Exception:
                pass
            return TaskResult("插件已安装：%s（%s）· 重启服务端后生效" % (res.get("name") or title, res.get("filename") or filename))

        self._start_task("下载插件：%s" % title, task)

    def _on_plugin_online_filter_changed(self) -> None:
        if getattr(self, "plugin_results_tree", None) is None:
            return
        if self.plugin_current_project:
            self._on_plugin_result_select()
        else:
            self._on_plugin_search()

    def _on_plugin_right_tab_changed(self, _e=None) -> None:
        try:
            if not hasattr(self, "plugin_right_nb") or not hasattr(self, "tab_plugin_online"):
                return
            if self.plugin_right_nb.select() != str(self.tab_plugin_online):
                return
            if not self._plugin_online_ready:
                self._plugin_online_ready = True
                self.root.after(120, self._on_plugin_search)
        except Exception:
            pass

    def _handle_plugin_refresh_event(self) -> None:
        self._refresh_plugin_tab()

    # ------------------------------------------------------------------ 服务端 MOD 管理
    def _smod_selected_filename(self) -> str:
        try:
            sel = self.smod_installed_tree.selection()
            return str(sel[0]) if sel else ""
        except Exception:
            return ""

    def _on_smod_open_dir(self) -> None:
        if not self._plugin_require_backend():
            return
        try:
            d = pluginmgr.mods_dir(self._plugin_server_dir(), True)
        except Exception as e:
            self._append_log("ERROR", "无法创建 MOD 目录：%s" % friendly_error(e))
            return
        self._open_dir_path(str(d))

    def _refresh_smod_installed(self, server_dir: Any = None) -> None:
        if pluginmgr is None or not hasattr(self, "smod_installed_tree"):
            return
        try:
            sd = server_dir if server_dir is not None else self._plugin_server_dir()
            old_sel = self._smod_selected_filename()
            self.smod_installed_tree.delete(*self.smod_installed_tree.get_children())
            self._smod_install_rows = {}
            rows = pluginmgr.list_installed_mods(sd)
            for r in rows:
                fn = r["filename"]
                self._smod_install_rows[fn] = r
                state = "已启用" if r.get("enabled") else "已停用"
                if not r.get("valid"):
                    state = "无效"
                self.smod_installed_tree.insert("", "end", iid=fn, values=(
                    state, r.get("name") or fn, r.get("version") or "-",
                    r.get("loader") or "-", pluginmgr._fmt_size(r.get("size"))))
            if rows:
                pick = old_sel if old_sel in self._smod_install_rows else rows[0]["filename"]
                self.smod_installed_tree.selection_set(pick)
                self._on_smod_select()
            else:
                self.smod_detail.configure(
                    text="mods 目录里还没有 MOD。混合服可以同时加载 plugins/ 里的插件和 mods/ 里的 Forge / NeoForge / Fabric MOD；可在右侧「在线下载 MOD」搜索安装，或点击下方「安装本地 MOD」。")
        except Exception as e:
            self._append_log("ERROR", "读取服务端 MOD 列表失败：%s" % friendly_error(e))

    def _on_smod_select(self, _e=None) -> None:
        fn = self._smod_selected_filename()
        row = self._smod_install_rows.get(fn)
        if not row:
            return
        state = "已启用" if row.get("enabled") else "已停用"
        if not row.get("valid"):
            state = "无效"
        lines = ["%s  v%s  ·  %s  ·  %s" % (
            row.get("name") or fn, row.get("version") or "未知", row.get("loader") or "未知加载器", state)]
        if row.get("author"):
            lines.append("作者：" + str(row.get("author"))[:60])
        desc = str(row.get("description") or "").strip()
        if desc:
            lines.append("介绍：" + (desc[:84] + "…" if len(desc) > 84 else desc))
        lines.append("文件：%s  ·  modId：%s" % (fn, row.get("mod_id") or "-"))
        try:
            self.smod_detail.configure(text="\n".join(lines[:4]))
        except Exception:
            pass

    def _smod_after_change(self, msg: str, level: str = "OK") -> None:
        self._append_log(level, msg)
        self._refresh_plugin_tab()
        srv = getattr(self, "mc_server", None)
        if srv is not None and srv.is_running():
            self._append_log("INFO", "服务端正在运行：重启服务端后 MOD 变更才会生效。")
        if self._selected_server_kind() != "hybrid":
            self._append_log("INFO", "当前服务端类型不是「混合服（插件 + MOD）」，mods 里的文件暂时不会被加载；切换为混合服后才会生效。")

    def _on_smod_toggle(self) -> None:
        if not self._plugin_require_backend():
            return
        fn = self._smod_selected_filename()
        if not fn:
            self._append_log("WARN", "请先在「已安装 MOD」列表选择一个 MOD。")
            return
        row = self._smod_install_rows.get(fn) or {}
        try:
            if row.get("enabled"):
                new_name = pluginmgr.disable_mod(self._plugin_server_dir(), fn)
                self._smod_after_change("已停用 MOD：%s（文件重命名为 %s）" % (row.get("name") or fn, new_name))
            else:
                new_name = pluginmgr.enable_mod(self._plugin_server_dir(), fn)
                self._smod_after_change("已启用 MOD：%s（文件重命名为 %s）" % (row.get("name") or fn, new_name))
        except Exception as e:
            self._append_log("ERROR", "切换 MOD 启用状态失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("MOD 管理", friendly_error(e), parent=self.root)

    def _on_smod_delete(self) -> None:
        if not self._plugin_require_backend():
            return
        fn = self._smod_selected_filename()
        if not fn:
            self._append_log("WARN", "请先在「已安装 MOD」列表选择一个 MOD。")
            return
        row = self._smod_install_rows.get(fn) or {}
        if not self.no_popup:
            if not messagebox.askyesno("删除 MOD", "确定要从服务端删除 MOD「%s」吗？\n文件：%s\n删除后需要重启服务端生效。"
                                       % (row.get("name") or fn, fn), parent=self.root):
                return
        try:
            deleted = pluginmgr.delete_mod(self._plugin_server_dir(), fn)
            self._smod_after_change("已删除 MOD 文件：%s" % deleted)
        except Exception as e:
            self._append_log("ERROR", "删除 MOD 失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("MOD 管理", friendly_error(e), parent=self.root)

    def _on_smod_install_local(self) -> None:
        if not self._plugin_require_backend():
            return
        cur = str(pluginmgr.mods_dir(self._plugin_server_dir(), True))
        chosen = filedialog.askopenfilename(
            title="选择要安装的服务端 MOD JAR（Forge / NeoForge / Fabric）",
            initialdir=cur if os.path.isdir(cur) else str(APP_HOME_DIR), parent=self.root,
            filetypes=[("Minecraft MOD", "*.jar"), ("所有文件", "*.*")])
        if not chosen:
            return
        try:
            res = pluginmgr.install_server_mod_jar(self._plugin_server_dir(), chosen, overwrite=True)
            extra = ""
            if res.get("replaced"):
                extra = "，已替换旧版本：" + "、".join(res["replaced"])
            self._smod_after_change("已安装本地 MOD：%s v%s（%s）%s" % (
                res.get("name"), res.get("version") or "?", res.get("loader") or "MOD", extra))
        except Exception as e:
            self._append_log("ERROR", "安装本地 MOD 失败：%s" % friendly_error(e))
            if not self.no_popup:
                messagebox.showerror("MOD 管理", friendly_error(e), parent=self.root)

    def _smod_loader_code(self) -> str:
        txt = self.smod_loader_var.get().strip()
        if txt == "Forge":
            return "forge"
        if txt == "NeoForge":
            return "neoforge"
        if txt == "Fabric":
            return "fabric"
        return ""

    def _on_smod_search(self, _e=None) -> None:
        if not self._plugin_require_backend():
            return
        self.smod_search_token += 1
        token = self.smod_search_token
        self.smod_versions_token += 1
        self.smod_versions_list = []
        self.smod_selected_version = None
        self.smod_current_project = None
        query = self.smod_query_var.get().strip()
        gv = self.smod_gv_var.get().strip() or "全部"
        ld = self._smod_loader_code()
        index = {"下载量": "downloads", "相关度": "relevance", "最近更新": "updated"}.get(
            self.smod_sort_var.get().strip(), "downloads")
        try:
            self.smod_results_tree.delete(*self.smod_results_tree.get_children())
            self.smod_hits = {}
            self.smod_version_cb["values"] = []
            self.smod_version_var.set("")
            self.smod_ver_hint.configure(text="正在搜索 Modrinth 的 Forge / NeoForge / Fabric 服务端 MOD…")
        except Exception:
            pass

        def worker() -> None:
            try:
                hits = pluginmgr.search_server_mods(query=query, mc_version=gv, loader=ld, limit=15, index=index)
                self.queue.put(("smod_search", {"token": token, "ok": True, "hits": hits, "gv": gv, "loader": ld}))
            except Exception as e:
                self.queue.put(("smod_search", {"token": token, "ok": False, "error": friendly_error(e),
                                               "hits": [], "gv": gv, "loader": ld}))

        threading.Thread(target=worker, name="pymc-mod-search", daemon=True).start()

    def _handle_smod_search(self, evt: Dict[str, Any]) -> None:
        if int(evt.get("token") or 0) != self.smod_search_token:
            return
        if not evt.get("ok"):
            err = str(evt.get("error") or "搜索 MOD 失败")
            self._append_log("WARN", "搜索服务端 MOD 失败：%s" % err)
            try:
                self.smod_ver_hint.configure(text="搜索 MOD 失败：%s\n请检查网络后重试；也可以切换到「已安装 MOD」使用本地安装。" % err)
            except Exception:
                pass
            return
        hits = list(evt.get("hits") or [])
        self.smod_hits = {}
        try:
            self.smod_results_tree.delete(*self.smod_results_tree.get_children())
            for h in hits:
                pid = str(h.get("project_id") or h.get("slug") or "")
                if not pid:
                    continue
                self.smod_hits[pid] = h
                title = str(h.get("title") or h.get("slug") or pid)
                author = str(h.get("author") or "").strip()
                label = title + (("  ·  " + author) if author else "")
                self.smod_results_tree.insert("", "end", iid=pid, text=label,
                                             values=("%.1f 万" % (h.get("downloads", 0) / 10000.0)
                                                     if h.get("downloads", 0) >= 10000 else str(h.get("downloads") or 0),))
            if hits and self.smod_hits:
                first = next(iter(self.smod_hits))
                self.smod_results_tree.selection_set(first)
                self._on_smod_result_select()
            else:
                gv = str(evt.get("gv") or "全部")
                self.smod_ver_hint.configure(
                    text="没有找到匹配的 MOD。可以换关键词、把游戏版本改为「全部」，或加载器改为「自动（Forge/NeoForge/Fabric）」再试；"
                         "当前筛选版本：%s。" % gv)
        except Exception as e:
            self._append_log("ERROR", "显示 MOD 搜索结果失败：%s" % friendly_error(e))

    def _on_smod_result_select(self, _e=None) -> None:
        if pluginmgr is None:
            return
        try:
            sel = self.smod_results_tree.selection()
            pid = str(sel[0]) if sel else ""
        except Exception:
            pid = ""
        hit = self.smod_hits.get(pid)
        if not hit:
            return
        self.smod_current_project = hit
        self.smod_versions_token += 1
        token = self.smod_versions_token
        self.smod_versions_list = []
        self.smod_selected_version = None
        self.smod_version_var.set("")
        gv = self.smod_gv_var.get().strip() or "全部"
        ld = self._smod_loader_code()
        title = str(hit.get("title") or pid)
        desc = str(hit.get("description") or "")
        try:
            self.smod_version_cb["values"] = []
            self.smod_ver_hint.configure(text=("正在获取「%s」的 Forge / NeoForge / Fabric 版本…\n" % title) + desc[:120])
        except Exception:
            pass

        def worker() -> None:
            try:
                versions = pluginmgr.get_server_mod_versions(pid, gv, ld)
                self.queue.put(("smod_versions", {"token": token, "ok": True, "project_id": pid,
                                                 "versions": versions, "gv": gv}))
            except Exception as e:
                self.queue.put(("smod_versions", {"token": token, "ok": False, "project_id": pid,
                                                 "error": friendly_error(e), "versions": [], "gv": gv}))

        threading.Thread(target=worker, name="pymc-mod-versions", daemon=True).start()

    def _handle_smod_versions(self, evt: Dict[str, Any]) -> None:
        if int(evt.get("token") or 0) != self.smod_versions_token:
            return
        cur = self.smod_current_project or {}
        if str(evt.get("project_id") or "") != str(cur.get("project_id") or cur.get("slug") or ""):
            return
        if not evt.get("ok"):
            err = str(evt.get("error") or "获取 MOD 版本失败")
            try:
                self.smod_ver_hint.configure(text="获取 MOD 版本失败：%s\n%s" % (err, cur.get("description") or ""))
            except Exception:
                pass
            self._append_log("WARN", "获取服务端 MOD 版本失败：%s" % err)
            return
        self.smod_versions_list = list(evt.get("versions") or [])[:40]
        self.smod_selected_version = None
        try:
            labels = []
            for v in self.smod_versions_list:
                dt = str(v.get("date_published") or "")[:10]
                loaders = "/".join([x for x in (v.get("loaders") or []) if x in pluginmgr.SERVER_MOD_LOADERS][:2])
                f = pluginmgr.pick_server_mod_file(v) or {}
                size = pluginmgr._fmt_size(f.get("size"))
                label = str(v.get("version_number") or v.get("name") or "版本")
                labels.append("%s  ·  %s  ·  %s  ·  %s" % (label, loaders or "forge/neoforge/fabric", size, dt))
            self.smod_version_cb["values"] = labels
            if self.smod_versions_list:
                self.smod_version_cb.current(0)
                self._on_smod_version_combo_changed()
            else:
                self.smod_version_var.set("")
                gv = str(evt.get("gv") or "全部")
                self.smod_ver_hint.configure(
                    text="当前筛选条件下没有匹配的 MOD 版本（版本筛选：%s）。\n"
                         "混合服 Forge 请选 1.20.4 / 1.20.2 / 1.20.1 / 1.19.4 / 1.19.3 / 1.19.2（1.18.2 及更早也支持），"
                         "NeoForge 请选 1.21.1，Fabric 请选 1.20.6（Cardboard 混合核心）；"
                         "或者把版本改为「全部」再查看可用文件。" % gv)
        except Exception as e:
            self._append_log("ERROR", "显示 MOD 版本失败：%s" % friendly_error(e))

    def _on_smod_version_combo_changed(self, _e=None) -> None:
        try:
            idx = int(self.smod_version_cb.current())
        except Exception:
            idx = -1
        if idx < 0 or idx >= len(self.smod_versions_list):
            self.smod_selected_version = None
            return
        v = self.smod_versions_list[idx]
        self.smod_selected_version = v
        f = pluginmgr.pick_server_mod_file(v) or {}
        gvs = v.get("game_versions") or []
        gv_txt = "、".join(gvs[:6]) + ("…" if len(gvs) > 6 else "")
        loaders = "/".join([x for x in (v.get("loaders") or []) if x in pluginmgr.SERVER_MOD_LOADERS]) or "-"
        lines = [
            "文件：%s（%s）  加载器：%s  类型：%s" % (
                f.get("filename") or "-", pluginmgr._fmt_size(f.get("size")), loaders,
                v.get("version_type") or "-"),
            "兼容游戏：%s" % (gv_txt or "-"),
            str((self.smod_current_project or {}).get("description") or "")[:130],
        ]
        try:
            self.smod_ver_hint.configure(text="\n".join(lines))
        except Exception:
            pass

    def _on_smod_download(self) -> None:
        if not self._plugin_require_backend():
            return
        hit = self.smod_current_project
        v = self.smod_selected_version
        if not hit or not v:
            self._append_log("WARN", "请先搜索服务端 MOD，并在「下载版本」里选择一个版本。")
            if not self.no_popup:
                messagebox.showwarning("下载 MOD", "请先搜索服务端 MOD，并在「下载版本」下拉框里选择一个要下载的版本。", parent=self.root)
            return
        f = pluginmgr.pick_server_mod_file(v)
        if not f or not f.get("url"):
            self._append_log("WARN", "该版本没有可下载的 MOD JAR 文件。")
            return
        server_dir = self._plugin_server_dir()
        url = str(f["url"])
        filename = str(f["filename"])
        sha512 = str(f.get("sha512") or "")
        size = int(f.get("size") or 0)
        title = str(hit.get("title") or hit.get("slug") or "MOD")
        ver_txt = str(v.get("version_number") or v.get("name") or "")
        kind_note = ("当前服务端类型不是「混合服（插件 + MOD）」，安装后需要把服务端切换为混合服才会加载 MOD。"
                     if self._selected_server_kind() != "hybrid" else "")

        def task(ctx: TaskContext) -> TaskResult:
            ctx.set_totals(size, 1, "准备下载服务端 MOD：%s" % filename)
            ctx.log("下载服务端 MOD「%s」%s → %s" % (title, ver_txt, server_dir), "INFO")
            if kind_note:
                ctx.log(kind_note, "WARN")
            last = [0]

            def on_prog(pct: float, text: str) -> None:
                if size > 0:
                    target = int(size * max(0.0, min(100.0, float(pct))) / 100.0)
                    delta = target - last[0]
                    if delta > 0:
                        last[0] = target
                        ctx.add_bytes(delta)
                ctx.set_status(text)

            res = pluginmgr.download_server_mod(server_dir, url, filename, sha512=sha512,
                                                version_label=ver_txt, progress_cb=on_prog,
                                                log_cb=lambda line: ctx.log(line, "INFO"))
            ctx.set_status("MOD 安装完成")
            try:
                self.queue.put(("plugin_refresh", {}))
            except Exception:
                pass
            return TaskResult("MOD 已安装：%s v%s（%s）· 重启服务端后生效" % (
                res.get("name") or title, res.get("version") or "", res.get("loader") or ""))

        self._start_task("下载服务端 MOD：%s" % title, task)

    # ------------------------------------------------------------------ 设置
    def _settings_section(self, parent: tk.Misc, title: str) -> tk.Frame:
        card = tk.Frame(parent, bg=C["panel"], highlightthickness=1, highlightbackground=C["border"])
        card.pack(fill="x", pady=(0, 8))
        tk.Label(card, text=title, font=(FONT_FAMILY, 10, "bold"), fg=C["text"],
                 bg=C["panel"]).pack(anchor="w", padx=12, pady=(8, 4))
        row = tk.Frame(card, bg=C["panel"])
        row.pack(fill="x", padx=12, pady=(0, 10))
        return row

    def _build_settings_tab(self) -> None:
        tab = self.tab_settings_general
        canvas = tk.Canvas(tab, bg=C["bg"], highlightthickness=0)
        sb = ttk.Scrollbar(tab, orient="vertical", command=canvas.yview, style="Dark.Vertical.TScrollbar")
        canvas.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        canvas.pack(side="left", fill="both", expand=True)
        inner = tk.Frame(canvas, bg=C["bg"])
        win = canvas.create_window((0, 0), window=inner, anchor="nw")
        inner.bind("<Configure>", lambda e: canvas.configure(scrollregion=canvas.bbox("all")))
        canvas.bind("<Configure>", lambda e: canvas.itemconfigure(win, width=e.width))

        # 网络 / 下载
        r = self._settings_section(inner, "下载与文件")
        tk.Label(r, text="MOD / 文件并发下载线程（1~16）", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=0, sticky="w", pady=3)
        ui_entry(r, self.download_workers_var, width=6).grid(row=0, column=1, sticky="w", padx=(8, 18), pady=3, ipady=3)
        tk.Label(r, text="MOD 统一库目录", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=2, sticky="w", pady=3)
        ui_entry(r, self.mod_dir_var, width=36).grid(row=0, column=3, sticky="ew", padx=(8, 6), pady=3, ipady=3)
        self.make_button(r, "浏览…", lambda: self._ask_dir(self.mod_dir_var, "选择 MOD 统一库目录"), font_size=8, padx=7, pady=3).grid(row=0, column=4)
        r.grid_columnconfigure(3, weight=1)
        if v15 is not None:
            tk.Label(inner, text=f"当前平台：{v15.platform_label()} {local_os_arch()}  ·  Java API：{v15.java_api_label()}  ·  对应 Java 包格式：{v15.jdk_format_label()}",
                     font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["bg"], anchor="w").pack(fill="x", padx=4, pady=(0, 4))

        # 启动
        r = self._settings_section(inner, "启动与游戏检测")
        ttk.Checkbutton(r, text="启动前自动补齐缺失文件（客户端 / 依赖库 / 资源）", variable=self.launch_auto_fill_var, style="Card.TCheckbutton").grid(row=0, column=0, sticky="w", pady=2)
        ttk.Checkbutton(r, text="启动失败时自动分析原因并给出解决方法", variable=self.launch_diag_var, style="Card.TCheckbutton").grid(row=0, column=1, sticky="w", padx=(18, 0), pady=2)
        ttk.Checkbutton(r, text="主窗口置顶显示", variable=self.window_topmost_var, style="Card.TCheckbutton").grid(row=0, column=2, sticky="w", padx=(18, 0), pady=2)
        tk.Label(r, text="等待 MC 窗口超时（秒，30~600）", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=1, column=0, sticky="w", pady=(8, 2))
        ui_entry(r, self.launch_wait_timeout_var, width=8).grid(row=1, column=1, sticky="w", padx=(18, 0), pady=(8, 2), ipady=3)
        tk.Label(r, text="启动游戏时 10% 概率播放「苏联国歌·破音开场」；打开启动器时 20% 概率播放「雨爱（司凤版）前奏（未到人声部分）」，概率可在下方修改。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).grid(row=2, column=0, columnspan=3, sticky="w", pady=(6, 0))

        # MOD
        r = self._settings_section(inner, "MOD 管理")
        ttk.Checkbutton(r, text="下载 MOD 时自动下载必需前置依赖", variable=self.mod_auto_deps_var, style="Card.TCheckbutton").grid(row=0, column=0, sticky="w", pady=2)
        ttk.Checkbutton(r, text="启动前 / MOD 管理自动检测冲突", variable=self.mod_auto_conflict_var, style="Card.TCheckbutton").grid(row=0, column=1, sticky="w", padx=(18, 0), pady=2)
        ttk.Checkbutton(r, text="内置翻译 MOD 名称与简介（英文 → 简体中文）", variable=self.mod_auto_translate_var, style="Card.TCheckbutton").grid(row=0, column=2, sticky="w", padx=(18, 0), pady=2)
        tk.Label(r, text="MOD 总库按加载器分文件夹保存，在「MOD 管理」里启用后自动同步到当前版本的 mods 文件夹，不需要每个版本重复下载。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).grid(row=1, column=0, columnspan=3, sticky="w", pady=(6, 0))

        # 音乐
        r = self._settings_section(inner, "随机音乐与音效")
        ttk.Checkbutton(r, text="启用启动器随机音乐", variable=self.music_enabled_var, style="Card.TCheckbutton").grid(row=0, column=0, sticky="w", pady=2)
        tk.Label(r, text="打开启动器播放前奏概率 %", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=1, column=0, sticky="w", pady=3)
        ui_entry(r, self.music_launcher_chance_var, width=6).grid(row=1, column=1, sticky="w", padx=(8, 16), pady=3, ipady=3)
        tk.Label(r, text="启动游戏播放破音开场概率 %", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=1, column=2, sticky="w", pady=3)
        ui_entry(r, self.music_game_chance_var, width=6).grid(row=1, column=3, sticky="w", padx=(8, 16), pady=3, ipady=3)
        tk.Label(r, text="音量 %", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=1, column=4, sticky="w", pady=3)
        ui_entry(r, self.music_volume_var, width=6).grid(row=1, column=5, sticky="w", padx=(8, 16), pady=3, ipady=3)
        self.make_button(r, "试听雨爱前奏", lambda: self._test_music("yuwai_intro"), font_size=8, padx=7, pady=3).grid(row=1, column=6, padx=(0, 4))
        self.make_button(r, "试听破音开场", lambda: self._test_music("ussr_stinger"), font_size=8, padx=7, pady=3).grid(row=1, column=7, padx=(0, 4))
        self.make_button(r, "试听完整破音版", lambda: self._test_music("ussr_distorted"), font_size=8, padx=7, pady=3).grid(row=1, column=8)
        tk.Label(r, text="苏联国歌已做破音 / 失真处理；雨爱只截取到 4.05 秒人声出现之前的前奏。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).grid(row=2, column=0, columnspan=9, sticky="w", pady=(4, 0))

        # 正版
        r = self._settings_section(inner, "正版登录（微软账号）")
        tk.Label(r, text="微软应用 Client ID", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=0, sticky="w")
        ui_entry(r, self.ms_client_id_var, width=44).grid(row=0, column=1, sticky="w", padx=(8, 8), pady=3, ipady=3)
        self.make_button(r, "打开微软应用注册页", self._open_ms_registration, font_size=8, padx=8, pady=3).grid(row=0, column=2, padx=(0, 6))
        self.make_button(r, "复制配置步骤", self._on_copy_ms_guide, font_size=8, padx=8, pady=3).grid(row=0, column=3)
        tk.Label(r, text="正版登录使用微软官方设备代码流程（OAuth 2.0），不需要也不保存微软密码。首次使用请免费注册一个 Azure 应用，将应用 ID 填到上面；详细步骤点击「复制配置步骤」。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).grid(row=1, column=0, columnspan=4, sticky="w", pady=(5, 0))

        # 皮肤与外观
        r = self._settings_section(inner, "皮肤与外观")
        ttk.Checkbutton(r, text="启动游戏时自动应用所选皮肤为大号资源包并设为简体中文", variable=self.skin_use_local_var, style="Card.TCheckbutton").grid(row=0, column=0, sticky="w", pady=2)
        self.make_button(r, "打开皮肤页", lambda: self._select_tab("skin"), font_size=8, padx=8, pady=3).grid(row=0, column=1, sticky="w", padx=(16, 0))
        tk.Label(r, text="界面主题", font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=2, sticky="e", padx=(24, 6), pady=2)
        ui_combo(r, self.ui_theme_var, [UI_THEME_LABELS["dark"], UI_THEME_LABELS["light"]], width=20).grid(row=0, column=3, sticky="w", pady=2)
        tk.Label(r, text="白色 UI 模式会同时把局域网下载网页的默认主题改为白色；切换后启动器会自动重启一次，右上角「白色 UI / 深色 UI」按钮也可以快速切换。",
                 font=(FONT_FAMILY, 8), fg=C["dim"], bg=C["panel"]).grid(row=1, column=0, columnspan=4, sticky="w", pady=(5, 0))

        # 关于 / 操作
        r = self._settings_section(inner, "关于与维护")
        ver_txt = f"版本：v{APP_VERSION}"
        if v15 is not None:
            ver_txt += f"  ·  平台：{v15.platform_label()} {local_os_arch()}  ·  Java API：{v15.java_api_label()}  ·  格式：{v15.jdk_format_label()}"
        tk.Label(r, text=ver_txt, font=(FONT_FAMILY, 9), fg=C["muted"], bg=C["panel"]).grid(row=0, column=0, columnspan=4, sticky="w", pady=(0, 6))
        self.make_button(r, "保存设置", self._on_settings_save, kind="accent", font_size=9, padx=12, pady=4).grid(row=1, column=0, sticky="w", padx=(0, 6))
        self.make_button(r, "恢复默认设置", self._on_settings_reset, font_size=9, padx=10, pady=4).grid(row=1, column=1, sticky="w", padx=(0, 6))
        self.make_button(r, "打开配置目录", self._on_open_config_dir, font_size=9, padx=10, pady=4).grid(row=1, column=2, sticky="w", padx=(0, 6))
        self.make_button(r, "检查 GitHub 更新", self._on_check_update, font_size=9, padx=10, pady=4).grid(row=1, column=3, sticky="w")

    def _restart_app(self) -> None:
        """保存配置并重新启动启动器（用于切换白色 / 深色 UI 主题）。"""
        if getattr(self, "_restarting", False):
            return
        self._restarting = True
        try:
            self._save_config()
        except Exception:
            pass
        try:
            if self.lan_server is not None:
                self.lan_server.stop()
                self.lan_server = None
        except Exception:
            pass
        try:
            if self.mc_server is not None and self.mc_server.is_running():
                self.mc_server.stop(timeout=5)
        except Exception:
            pass
        try:
            self._ms_login_cancel.set()
        except Exception:
            pass
        if v15 is not None:
            try:
                v15.stop_random_music()
            except Exception:
                pass
        try:
            if getattr(sys, "frozen", False):
                cmd = [sys.executable]
            else:
                cmd = [sys.executable, str(Path(__file__).resolve())]
            subprocess.Popen(cmd, cwd=str(APP_HOME_DIR), close_fds=True)
        except Exception as e:
            self._restarting = False
            self._append_log("ERROR", f"自动重启失败，请手动重新打开启动器：{friendly_error(e)}")
            return
        try:
            self.root.destroy()
        except Exception:
            pass

    def _restart_for_theme(self, target: str) -> None:
        target = theme_key_from_text(target)
        old = getattr(self, "ui_theme_key", "dark")
        if target == old:
            return
        if self.busy:
            self.ui_theme_var.set(UI_THEME_LABELS.get(old, UI_THEME_LABELS["dark"]))
            msg = "还有下载任务正在进行，请等待任务完成后再切换 UI 主题。"
            self._append_log("WARN", msg)
            if not self.no_popup:
                messagebox.showwarning("切换 UI 主题", msg, parent=self.root)
            return
        self.ui_theme_var.set(UI_THEME_LABELS.get(target, UI_THEME_LABELS["dark"]))
        self.ui_theme_key = target
        self._save_config()
        if os.environ.get("PYMC_NO_THEME_RESTART"):
            self._append_log("INFO", "UI 主题设置已保存；重启启动器后生效：" + UI_THEME_LABELS.get(target, target))
            return
        if not self.no_popup:
            messagebox.showinfo("切换 UI 主题",
                                "界面主题已切换，启动器将自动重启一次。\n重启后局域网网页也会默认使用同一套主题。",
                                parent=self.root)
        self._restart_app()

    def _on_toggle_theme_ui(self) -> None:
        target = "dark" if getattr(self, "ui_theme_key", "dark") == "light" else "light"
        self._restart_for_theme(target)

    def _on_settings_save(self) -> None:
        old_theme = getattr(self, "ui_theme_key", "dark")
        self.download_workers_var.set(str(self._download_workers()))
        self.launch_wait_timeout_var.set(str(self._settings_int("launch_wait_timeout_var", 180, 30, 600)))
        self.music_launcher_chance_var.set(str(self._settings_int("music_launcher_chance_var", 20, 0, 100)))
        self.music_game_chance_var.set(str(self._settings_int("music_game_chance_var", 10, 0, 100)))
        self.music_volume_var.set(str(self._settings_int("music_volume_var", 65, 0, 100)))
        self._apply_topmost()
        new_theme = self._selected_theme_key()
        if new_theme != old_theme:
            self._restart_for_theme(new_theme)
            return
        self._save_config()
        self._refresh_modlib()
        self._update_home_account_ui()
        self._append_log("OK", "设置已保存。")
        if not self.no_popup:
            messagebox.showinfo("设置", "设置已保存并立即生效。", parent=self.root)

    def _on_settings_reset(self) -> None:
        if not self.no_popup:
            if not messagebox.askyesno("恢复默认设置", "确定把设置恢复为默认值吗？（游戏目录、MOD 库目录、正版账号与自定义皮肤不会被删除）", parent=self.root):
                return
        old_theme = getattr(self, "ui_theme_key", "dark")
        self.download_workers_var.set(str(DEFAULT_FILE_WORKERS))
        self.launch_auto_fill_var.set(True)
        self.launch_wait_timeout_var.set("180")
        self.launch_diag_var.set(True)
        self.mod_auto_deps_var.set(True)
        self.mod_auto_conflict_var.set(True)
        self.mod_auto_translate_var.set(True)
        self.music_enabled_var.set(True)
        self.music_launcher_chance_var.set("20")
        self.music_game_chance_var.set("10")
        self.music_volume_var.set("65")
        self.window_topmost_var.set(False)
        self.skin_use_local_var.set(True)
        self.ui_theme_var.set(UI_THEME_LABELS["dark"])
        self._apply_topmost()
        if old_theme != "dark":
            self._restart_for_theme("dark")
            return
        self._save_config()
        self._refresh_modlib()
        self._append_log("INFO", "设置已恢复默认值。")

    def _on_open_config_dir(self) -> None:
        self._open_dir_path(str(config_path().parent))

    def _on_check_update(self) -> None:
        self._append_log("INFO", f"当前版本 v{APP_VERSION}，正在打开 GitHub Releases 页面…")
        try:
            webbrowser.open("https://github.com/LL-8-netizen/PythonMC-Downloader/releases")
        except Exception as e:
            self._append_log("ERROR", f"打开浏览器失败：{friendly_error(e)}")

    def _open_ms_registration(self) -> None:
        try:
            webbrowser.open("https://portal.azure.com/#blade/Microsoft_AAD_RegisteredApps/ApplicationsListBlade")
            self._append_log("INFO", "已打开微软 Azure 应用注册页面。")
        except Exception as e:
            self._append_log("ERROR", f"打开浏览器失败：{friendly_error(e)}")

    def _ms_guide_text(self) -> str:
        return ("微软正版登录配置步骤（只需做一次）：\n"
                "1. 打开 https://portal.azure.com/#blade/Microsoft_AAD_RegisteredApps/ApplicationsListBlade 并登录微软账号。\n"
                "2. 点击「新注册」，名称随便填（例如 PythonMC Launcher），账户类型选择「任何组织目录中的账户和个人 Microsoft 账户」，点击注册。\n"
                "3. 在应用「身份验证 / Authentication」里找到「允许公共客户端流 / Allow public client flows」，设为「是」并保存。\n"
                "4. 复制应用概览里的「应用程序(客户端) ID」，粘贴到启动器「设置 → 正版登录 → 微软应用 Client ID」，保存设置。\n"
                "5. 回到启动页点击「正版登录」，在浏览器打开提示的网址并输入设备代码，登录已购买 Minecraft Java 版的微软账号即可。\n\n"
                "正版说明：本启动器不保存微软密码，只保存登录令牌用于启动正版游戏与读取正版皮肤；离线模式仅用于本地单机测试。")

    def _on_copy_ms_guide(self) -> None:
        try:
            self.root.clipboard_clear()
            self.root.clipboard_append(self._ms_guide_text())
            self._append_log("OK", "微软正版登录配置步骤已复制到剪贴板。")
            if not self.no_popup:
                messagebox.showinfo("已复制", "配置步骤已复制到剪贴板，可粘贴到记事本查看。", parent=self.root)
        except Exception:
            pass

    # ------------------------------------------------------------------ 正版登录
    def _show_official_help(self) -> None:
        text = ("支持正版说明：\n\n"
                "• 本启动器提供微软账号正版登录（OAuth 2.0 设备代码流程 + Xbox Live + XSTS + Minecraft Services），可读取正版 UUID 与正版玩家皮肤用于启动。\n"
                "• 进行正版登录需要先在「设置 → 正版登录」填写你自己免费注册的微软 Azure 应用 Client ID（步骤可在设置里点击「复制配置步骤」查看）。\n"
                "• 正版账号必须已购买 Minecraft Java 版；离线模式仅供本地单人测试，请勿用于盗版服务器。\n"
                "• 正版皮肤和披风版权归 Mojang / Microsoft 所有；正版登录时游戏内会显示 Mojang 官方下发的皮肤，自定义本地皮肤仅通过资源包替换默认模型，适用于离线模式。\n"
                "• 启动器不会保存微软密码，只保存登录令牌用于刷新正版会话。")
        self._append_log("INFO", "已打开支持正版说明。")
        if not self.no_popup:
            messagebox.showinfo("支持正版说明", text, parent=self.root)

    def _update_home_account_ui(self) -> None:
        try:
            prof = self.account_profile
            if isinstance(prof, dict) and prof.get("access_token"):
                name = str(prof.get("name") or "Player")
                self.lbl_home_account.configure(text=f"当前模式：正版（微软）· {name}", fg=C["green"])
                self.btn_ms_login.configure(text="切换账号")
            else:
                self.lbl_home_account.configure(text=f"当前模式：离线模式 · {self.launch_player_var.get().strip() or 'Player'}", fg=C["text"])
                self.btn_ms_login.configure(text="正版登录")
        except Exception:
            pass
        self._redraw_all_skin_previews()

    def _on_ms_login(self) -> None:
        if v15 is None:
            return
        if self._ms_login_busy:
            self._append_log("WARN", "正版登录正在进行中，请先完成浏览器里的微软登录。")
            return
        cid = self.ms_client_id_var.get().strip()
        if not cid:
            msg = ("还没有填写微软应用 Client ID。\n\n请到「设置 → 正版登录（微软账号）」填写，"
                   "或点击设置里的「打开微软应用注册页」免费创建应用，再点击「复制配置步骤」查看详细步骤。")
            self._append_log("WARN", msg.replace("\n", " "))
            if not self.no_popup:
                messagebox.showinfo("正版登录", msg, parent=self.root)
            self._select_tab("settings")
            return
        self._ms_login_busy = True
        self._ms_login_cancel.clear()
        self._append_log("STEP", "正在向微软申请正版登录设备代码…")

        def worker() -> None:
            def on_code(info: Dict[str, Any]) -> None:
                self.queue.put(("ms_event", {"type": "code", "info": info}))
            def on_status(txt: str) -> None:
                self.queue.put(("ms_event", {"type": "status", "text": txt}))
            try:
                prof = v15.ms_login_device_code(cid, self._ms_login_cancel, on_code=on_code, on_status=on_status)
                self.queue.put(("ms_event", {"type": "ok", "profile": prof}))
            except Exception as e:
                self.queue.put(("ms_event", {"type": "error", "error": friendly_error(e)}))

        threading.Thread(target=worker, name="pymc-ms-login", daemon=True).start()

    def _apply_profile_skin(self, profile: Dict[str, Any]) -> None:
        if v15 is None:
            return
        name = str(profile.get("name") or "Player")
        skins = profile.get("skins") or []
        url = ""
        for sk in skins:
            if isinstance(sk, dict) and sk.get("url"):
                url = str(sk["url"])
                if str(sk.get("state") or "").upper() == "ACTIVE":
                    break
        if not url:
            return

        def worker() -> None:
            try:
                data = v15.download_url_bytes(url)
                if not data:
                    return
                safe = re.sub(r"[^A-Za-z0-9_\-]+", "_", name).strip("_") or "player"
                self.skin_store_dir.mkdir(parents=True, exist_ok=True)
                dest = self.skin_store_dir / ("official_" + safe + ".png")
                dest.write_bytes(data)
                self.queue.put(("skin_official_result", {"ok": True, "name": name, "path": str(dest),
                                                         "uuid": str(profile.get("uuid") or ""),
                                                         "from_login": True}))
            except Exception:
                pass

        threading.Thread(target=worker, daemon=True).start()

    def _handle_ms_event(self, evt: Dict[str, Any]) -> None:
        etype = evt.get("type")
        if etype == "code":
            info = evt.get("info") or {}
            code = str(info.get("user_code") or "")
            uri = str(info.get("verification_uri") or "https://microsoft.com/devicelogin")
            try:
                self.root.clipboard_clear()
                self.root.clipboard_append(code)
            except Exception:
                pass
            try:
                webbrowser.open(uri)
            except Exception:
                pass
            self._append_log("INFO", f"请在浏览器打开 {uri} 并输入设备代码：{code}（已复制到剪贴板）")
            if not self.no_popup:
                messagebox.showinfo("正版登录",
                                    f"请在弹出的浏览器页面中输入以下设备代码：\n\n{code}\n\n"
                                    f"如果浏览器没有自动打开，请手动访问：\n{uri}\n\n"
                                    "登录完成后回到本窗口，启动器会自动继续并提示成功。设备代码已复制到剪贴板。",
                                    parent=self.root)
        elif etype == "status":
            self._append_log("DIM", str(evt.get("text") or "正在等待微软登录…"))
        elif etype == "ok":
            self._ms_login_busy = False
            prof = evt.get("profile") or {}
            self.account_profile = prof
            if prof.get("name"):
                self.launch_player_var.set(str(prof.get("name")))
            self._save_config()
            self._update_home_account_ui()
            self._append_log("OK", f"正版登录成功：{prof.get('name')}（UUID {prof.get('uuid')}）")
            if not self.no_popup:
                messagebox.showinfo("正版登录成功",
                                    f"欢迎回来，{prof.get('name')}！\n\nUUID：{prof.get('uuid')}\n"
                                    "启动游戏时将使用正版账号与正版皮肤。正版皮肤正在后台获取…", parent=self.root)
            self._apply_profile_skin(prof)
        elif etype == "error":
            self._ms_login_busy = False
            msg = str(evt.get("error") or "正版登录失败")
            self._append_log("ERROR", f"正版登录失败：{msg}")
            if not self.no_popup:
                messagebox.showerror("正版登录失败", msg, parent=self.root)

    def _on_offline_mode(self) -> None:
        try:
            self._ms_login_cancel.set()
        except Exception:
            pass
        self._ms_login_busy = False
        self.account_profile = None
        self._save_config()
        self._update_home_account_ui()
        self._append_log("INFO", "已切换为离线模式。可在上方修改玩家名，离线模式仅用于本地单机测试。")
        if not self.no_popup:
            messagebox.showinfo("离线模式", "已切换为离线模式。\n离线模式仅用于本地单人测试，请支持正版 Minecraft。", parent=self.root)

    # ------------------------------------------------------------------ MOD 翻译
    def _start_mod_translations(self, token: int, rows: List[Tuple[str, str, str]]) -> None:
        if v15 is None or not rows:
            return
        rows_copy = list(rows)

        def worker() -> None:
            items = []
            try:
                for iid, title, desc in rows_copy:
                    try:
                        zt, zd = v15.translate_mod_info(title, desc, use_online=True)
                    except Exception:
                        zt, zd = title, desc
                    if zt or zd:
                        items.append({"iid": iid, "title": zt or title, "desc": zd or desc})
                self.queue.put(("mod_translation", {"token": token, "items": items}))
            except Exception:
                pass

        threading.Thread(target=worker, name="mod-translate", daemon=True).start()

    def _handle_mod_translation(self, evt: Dict[str, Any]) -> None:
        if evt.get("token") != self.mod_search_token:
            return
        items = evt.get("items") or []
        changed = 0
        for it in items:
            iid = it.get("iid")
            hit = self.mod_hits.get(iid)
            if not hit:
                continue
            title = str(it.get("title") or "").strip()
            desc = str(it.get("desc") or "").strip()
            orig_title = str(hit.get("title") or hit.get("slug") or "?")
            hit["_zh_title"] = title if title and title != orig_title else ""
            hit["_zh_desc"] = desc if desc and desc.lower() != str(hit.get("description") or "").strip().lower() else ""
            try:
                display_title = orig_title
                if hit["_zh_title"] and hit["_zh_title"] not in orig_title:
                    display_title = f"{orig_title}（{hit['_zh_title']}）"
                dshort = (hit["_zh_desc"] or str(hit.get("description") or "")).replace("\n", " ").strip()
                if len(dshort) > 46:
                    dshort = dshort[:45] + "…"
                self.mod_results_tree.item(iid, text=display_title, values=(dshort,
                                          self.mod_results_tree.set(iid, "downloads") if self.mod_results_tree.exists(iid) else "",
                                          self.mod_results_tree.set(iid, "loaders") if self.mod_results_tree.exists(iid) else ""))
                changed += 1
            except Exception:
                pass
        if changed:
            self._append_log("DIM", f"内置翻译完成：已翻译 {changed} 个 MOD 的名称/简介。")
            try:
                sel = self.mod_results_tree.selection()
                if sel and sel[0] in self.mod_hits:
                    hit = self.mod_hits[sel[0]]
                    if hit.get("_zh_desc"):
                        self.mod_desc_lbl.configure(text=hit["_zh_desc"])
                    if hit.get("_zh_title"):
                        self.mod_title_lbl.configure(text=f"{hit.get('title') or ''}（{hit.get('_zh_title')}）")
            except Exception:
                pass


    def _on_close(self) -> None:
        if self.busy:
            if not self.no_popup:
                if not messagebox.askyesno("退出确认", "下载任务仍在进行中，确定要退出吗？", parent=self.root):
                    return
            self.cancel_event.set()
        try:
            if self.lan_server is not None:
                self.lan_server.stop()
                self.lan_server = None
        except Exception:
            pass
        try:
            if self.mc_server is not None and self.mc_server.is_running():
                self._append_log("INFO", "正在停止 Minecraft 联机服务端（保存世界）…")
                self.mc_server.stop(timeout=8)
                self.mc_server = None
        except Exception:
            pass
        try:
            self._ms_login_cancel.set()
        except Exception:
            pass
        if v15 is not None:
            try:
                v15.stop_random_music()
            except Exception:
                pass
        self._save_config()
        try:
            self.root.destroy()
        except Exception:
            pass


# ===========================================================================
# 五、命令行自测与入口
# ===========================================================================
def run_selftest() -> int:
    print(f"[selftest] Python {sys.version.split()[0]} | 网络引擎: {NET_ENGINE} | requests 已安装: {HAS_REQUESTS}")
    ok = True
    import tempfile

    tmp = Path(tempfile.mkdtemp(prefix="pymc_selftest_"))
    emit = lambda ev: (print(f"      [{ev[1]}] {ev[2]}") if ev[0] == "log" else None)
    ctx = TaskContext(emit, threading.Event())
    try:
        print("[1/4] Minecraft：获取版本列表 / 1.8.9 客户端 + 依赖库 + 25 个资源文件 ...")
        manifest = fetch_mc_manifest("auto", ctx=ctx)
        versions = manifest.get("versions") or []
        latest_rel = (manifest.get("latest") or {}).get("release")
        print(f"      共 {len(versions)} 个版本，最新正式版 {latest_rel}")
        assert versions and latest_rel
        # 最新版本的规则/依赖解析（不下载全部）
        latest_entry = next(v for v in versions if v["id"] == latest_rel)
        latest_vj = fetch_json(mc_candidates(latest_entry["url"], "auto"), ctx=ctx)
        latest_detail = summarize_mc_version(latest_vj)
        print(f"      最新版 {latest_rel}: 需要 Java {latest_detail['java']} | 依赖库 {latest_detail['lib_count']} 个 | 资源约 {fmt_bytes(latest_detail['asset_total'])}")
        assert latest_detail["lib_count"] > 0
        assert len(build_mc_jobs(latest_vj, tmp / "latest", latest_rel, "auto")) > 0

        entry = next((v for v in versions if v["id"] == "1.8.9"), None)
        assert entry is not None, "manifest 中找不到 1.8.9"
        vj = fetch_json(mc_candidates(entry["url"], "auto"), ctx=ctx)
        detail = summarize_mc_version(vj)
        print(f"      1.8.9: 需要 Java {detail['java']} | 依赖库 {detail['lib_count']} 个 | 客户端 {fmt_bytes(detail['client_size'])} | 资源约 {fmt_bytes(detail['asset_total'])}")
        mc_dir = tmp / "mc"
        res = run_mc_task(ctx, "1.8.9", entry, "auto", mc_dir, want_client=True, want_libs=True,
                          want_assets=True, want_server=False, asset_limit=25)
        print("      " + res.summary)
        assert not res.warning, "MC 下载存在失败项"
        assert (mc_dir / "versions" / "1.8.9" / "1.8.9.jar").is_file()
        assert (mc_dir / "versions" / "1.8.9" / "1.8.9.json").is_file()
        assert any((mc_dir / "libraries").iterdir())
        asset_objects = list((mc_dir / "assets" / "objects").glob("*/*"))
        # 多个资源名可能指向同一个哈希（去重后落盘文件数 <= 25），因此只检查数量范围
        assert 10 <= len(asset_objects) <= 25, f"assets 数量异常: {len(asset_objects)}"
        print(f"      校验通过：client.jar + libraries + {len(asset_objects)} 个去重后的 assets 已落盘")

        print("[2/4] Java：Adoptium 版本列表 / 包信息 / 镜像可达性 ...")
        rel = fetch_adoptium_releases()
        lts = rel.get("available_lts_releases") or []
        most_lts = rel.get("most_recent_lts")
        print(f"      LTS: {lts} | 最新 LTS: {most_lts}")
        meta = fetch_java_package(int(most_lts), "x64", os_name=local_os_name())
        urls = java_download_urls(meta, "auto")
        print(f"      Java {meta['feature']}: {meta['name']}（{fmt_bytes(meta['size'])}）")
        print(f"      首选地址: {urls[0]}")
        assert meta["name"].endswith(".zip") and meta.get("checksum") and len(meta["checksum"]) == 64
        assert "tuna.tsinghua" in urls[0]
        probe = http_get_bytes(urls[0], timeout=20, headers={"User-Agent": APP_UA, "Range": "bytes=0-1023"})
        print(f"      清华镜像 Range 探测：返回 {len(probe)} 字节（HTTP 可达）")
        assert len(probe) > 0

        print("[3/4] MOD：Modrinth 搜索 / 版本列表 ...")
        res = modrinth_search("iris shaders", "1.21.4", "Fabric", "relevance", limit=5)
        hits = res.get("hits") or []
        print(f"      命中 {res.get('total_hits')} 个；首个：{hits[0]['title'] if hits else '无'}")
        iris_hit = next(h for h in hits if "iris" in str(h.get("title", "")).lower())
        versions = modrinth_versions(iris_hit["project_id"], "1.21.4", "Fabric")
        print(f"      Iris 兼容版本 {len(versions)} 个；最新：{versions[0]['version_number']}；依赖：{versions[0].get('dependencies')}")
        assert versions

        print("[4/4] MOD：下载本体 + 自动解析必需前置依赖 ...")
        mod_dir = tmp / "mods"
        res2 = run_mod_task(ctx, versions[0], "1.21.4", "Fabric", mod_dir, True, str(iris_hit["title"]))
        print("      " + res2.summary)
        assert not res2.warning, "MOD 下载存在失败项"
        files = sorted(p.name for p in mod_dir.glob("*.jar"))
        print("      落盘文件：" + "、".join(files))
        assert any("iris" in f.lower() for f in files), "未找到 Iris 本体"
        assert len(files) >= 2, "未自动下载必需前置依赖"
        print("[selftest] 全部通过 ✔")
    except Exception as e:
        ok = False
        print("[selftest] 失败：", friendly_error(e))
        traceback.print_exc()
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    return 0 if ok else 1


def main() -> None:
    if "--selftest" in sys.argv:
        sys.exit(run_selftest())
    if os.name == "nt":
        try:
            import ctypes
            ctypes.windll.shcore.SetProcessDpiAwareness(1)
        except Exception:
            pass
    root = tk.Tk()
    app = PythonMCApp(root)
    start_tab = os.environ.get("PYMC_START_TAB", "").strip().lower()
    if start_tab in ("home", "download", "mc", "loader", "mod", "modpack", "java", "modlib", "skin", "settings",
                     "lan", "server", "lan_settings", "lan_share"):
        root.after(120, lambda: app._select_tab(start_tab))
    if "--server-autostart" in sys.argv:
        root.after(1700, app._auto_start_server_after_elevation)
    root.mainloop()


if __name__ == "__main__":
    main()