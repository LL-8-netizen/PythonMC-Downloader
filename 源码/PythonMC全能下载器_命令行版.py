# -*- coding: utf-8 -*-
"""
PythonMC 全能下载器（命令行无窗口轻量版）
==========================================
专为低端电脑 / 无图形环境准备的纯文字界面版本，不需要 tkinter、Pillow，
也无需额外安装 requests —— 仅靠 Python 标准库即可运行（有 requests 时自动加速）。
功能与图形版一致：

  1. Minecraft 下载 —— Mojang 官方 / BMCLAPI 镜像版本列表，多线程并发下载客户端、依赖库、资源文件、服务端。
  2. Java 下载      —— Adoptium Temurin JDK，清华 TUNA 镜像优先，SHA-256 校验 + 自动解压。
  3. MOD 下载       —— Modrinth 搜索 / 版本筛选 / 一次多选多个 MOD 并发下载 / 自动解析必需前置依赖。
  4. 启动游戏       —— 直接启动已下载的 Minecraft（离线模式，自动匹配 Java、解压 natives 原生库）。
  5. MOD 加载器     —— Fabric / Quilt / Forge / NeoForge 版本查询与下载安装（自动发现 Java 与游戏目录）。

启动方式：双击「启动_自动补齐Python插件.bat」（带 cli 参数）或 源码 文件夹中的本文件
自测：    python PythonMC全能下载器_命令行版.py --selftest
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

# v1.5.0.0 扩展后端（跨平台 Java 包解压、启动诊断、统一 MOD 库、翻译等）
try:
    import pymc_v15_backend as v15  # type: ignore
except Exception:
    v15 = None  # type: ignore

# v1.7.4.0 服务器插件管理
try:
    import pymc_plugin_manager as pluginmgr  # type: ignore
except Exception:
    pluginmgr = None  # type: ignore

APP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) PythonMC-Downloader/1.0"
MODRINTH_UA = "PythonMC-Downloader/1.0 (local desktop app; contact: local user)"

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


def fetch_java_package(feature: int, arch: str = "x64", ctx: Optional[TaskContext] = None) -> Dict[str, Any]:
    api_arch = JAVA_API_ARCH.get(arch, arch)
    os_key = v15.adoptium_os(local_os_name()) if v15 is not None else local_os_name()
    sys_label = v15.platform_label() if v15 is not None else local_os_name()
    url = (f"{ADOPTIUM_API}/assets/latest/{int(feature)}/hotspot?os={os_key}"
           f"&architecture={urllib.parse.quote(api_arch)}&image_type=jdk&vendor=eclipse")
    data = fetch_json(url, timeout=25, ctx=ctx)
    if not isinstance(data, list) or not data:
        raise DownloadError(f"Adoptium 暂未提供 Java {feature} 的 {sys_label} {arch} 构建，请更换架构或 Java 版本。")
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
    os_key = v15.adoptium_os(local_os_name()) if v15 is not None else local_os_name()
    tuna = f"{TUNA_ADOPTIUM}/{feature}/jdk/{JAVA_TUNA_ARCH.get(arch, arch)}/{os_key}/{urllib.parse.quote(name)}"
    official = meta["link"]
    order = [official, tuna] if source == "official" else [tuna, official]
    out: List[str] = []
    for u in order:
        if u and u not in out:
            out.append(u)
    return out


def extract_zip_safe(zip_path: Any, dest_dir: Any, ctx: Optional[TaskContext] = None) -> Path:
    """安全解压 ZIP（防目录穿越），返回包含 bin/java.exe 的目录。"""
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
            if ctx is not None:
                ctx.log(f"已存在解压结果，跳过解压：{target}", "INFO")
            return target
        files = [i for i in infos if not i.is_dir()]
        total = len(files)
        done = 0
        for info in files:
            if ctx is not None:
                ctx.check_cancel()
                ctx.set_status(f"解压中 {done}/{total}")
            zf.extract(info, dest_dir)
            done += 1
        if ctx is not None:
            ctx.set_status(f"解压中 {total}/{total}")
        if (target / "bin" / "java.exe").is_file():
            return target
        for info in files:
            if info.filename.replace("\\", "/").endswith("/bin/java.exe"):
                return dest_dir / info.filename.replace("\\", "/").rsplit("/bin/java.exe", 1)[0]
        return target


def run_java_task(ctx: TaskContext, feature: int, arch: str, source: str, dest_dir: Any,
                  auto_extract: bool = True) -> TaskResult:
    t0 = time.time()
    dest_dir = Path(str(dest_dir)).expanduser()
    if not str(dest_dir).strip():
        raise DownloadError("保存目录不能为空")
    ctx.log(f"开始任务：Java {feature}（{arch}）", "STEP")
    ctx.set_status("获取 Adoptium 包信息…")
    meta = fetch_java_package(feature, arch, ctx=ctx)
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
        if v15 is not None:
            java_home = v15.extract_jdk_archive(zip_path, dest_dir, os_name=local_os_name())
            java_exe = v15.jdk_java_executable(java_home, local_os_name())
        else:
            java_home = extract_zip_safe(zip_path, dest_dir, ctx=ctx)
            java_exe = java_home / "bin" / ("java.exe" if os.name == "nt" else "java")
        if java_exe.is_file():
            ctx.log(f"Java 解压完成：{java_home}", "OK")
            ctx.log(f"Java 可执行文件：{java_exe}", "OK")
        else:
            warn = True
            ctx.log(f"解压完成，但未找到 {java_exe}，请检查目录：{java_home}", "WARN")
        summary = f"Java {feature}（{arch}）下载并解压完成：{java_home}"
    else:
        summary = f"Java {feature}（{arch}）下载完成：{zip_path}"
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
                       workers: int = DEFAULT_FILE_WORKERS) -> TaskResult:
    """同时下载多个 MOD（每个 item 为 {'title': 项目名, 'version': version dict}）。

    可选自动解析每个 MOD 的必需前置依赖；所有文件通过线程池并发下载。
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
    total_bytes = 0
    bad_plan = 0
    for title, ver, is_dep in plan:
        try:
            f = primary_mod_file(ver)
        except Exception as e:
            bad_plan += 1
            ctx.log(f"跳过「{title}」：{friendly_error(e)}", "ERROR")
            continue
        filename = safe_filename(f.get("filename"))
        dest = dest_dir / filename
        hashes = f.get("hashes") or {}
        job = FileJob(
            urls=[f.get("url")], dest=dest, size=f.get("size"),
            sha1=hashes.get("sha1"), sha512=hashes.get("sha512"),
            label=filename,
        )
        jobs.append(job)
        job_titles.append(filename if not is_dep else f"{filename}（{title} 的前置）")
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
                 project_title: str = "") -> TaskResult:
    title = project_title or root_version.get("project_id") or "MOD"
    return run_mod_batch_task(ctx, [{"title": title, "version": root_version}],
                              game_version, loader, dest_dir, auto_deps)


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


def wait_for_minecraft_window(proc: Any, timeout: float = 180.0,
                              progress_cb: Optional[Callable[[int, str], Any]] = None) -> Tuple[bool, str]:
    """等待 Minecraft 游戏窗口真正弹出后再结束启动进度。"""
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
                        if (sub / "bin" / exe_name).is_file():
                            add(sub / "bin" / exe_name)
                            found = True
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
                           progress_cb: Optional[Callable[[int, str], Any]] = None) -> Dict[str, Any]:
    """检查已下载的版本文件并生成离线启动命令（不真正启动进程）。"""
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
    cp_str = os.pathsep.join(files["classpath"])
    repl: Dict[str, str] = {
        "auth_player_name": name,
        "version_name": version_id,
        "game_directory": str(game_dir),
        "assets_root": str(game_dir / "assets"),
        "game_assets": str(game_dir / "assets" / "virtual" / asset_id),
        "assets_index_name": asset_id,
        "auth_uuid": offline_uuid,
        "auth_access_token": "0",
        "auth_session": "0",
        "clientid": "0",
        "auth_xuid": "0",
        "user_type": "legacy",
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
# 五、命令行界面（无窗口轻量版，只依赖 Python 标准库；低端电脑友好）
# ===========================================================================
import unicodedata


def _disp_width(text: str) -> int:
    width = 0
    for ch in text:
        width += 2 if unicodedata.east_asian_width(ch) in ("W", "F") else 1
    return width


class CliUI:
    """把 TaskContext 的日志/进度事件输出为纯文字控制台界面。"""

    def __init__(self):
        self.lock = threading.Lock()
        self._line_width = 0
        self._in_line = False

    def _clear_line_locked(self) -> None:
        if self._in_line:
            try:
                sys.stdout.write("\r" + " " * self._line_width + "\r")
                sys.stdout.flush()
            except Exception:
                pass
            self._in_line = False
            self._line_width = 0

    def emit(self, evt) -> None:
        if not evt:
            return
        kind = evt[0]
        if kind == "log":
            level = evt[1] if len(evt) > 2 else "INFO"
            msg = evt[2] if len(evt) > 2 else ""
            self.log(msg, level)
        elif kind == "progress":
            snap = evt[1] if len(evt) > 1 else {}
            self.progress(snap)

    def log(self, msg, level: str = "INFO") -> None:
        with self.lock:
            self._clear_line_locked()
            prefix = {
                "STEP": "[任务] ",
                "OK": "[完成] ",
                "WARN": "[警告] ",
                "ERROR": "[错误] ",
            }.get(level, "       ")
            try:
                print(prefix + str(msg))
                sys.stdout.flush()
            except Exception:
                pass

    def progress(self, snap) -> None:
        with self.lock:
            try:
                done = int(snap.get("done") or 0)
                total = int(snap.get("total") or 0)
                files_done = int(snap.get("files_done") or 0)
                files_total = int(snap.get("files_total") or 0)
                status = str(snap.get("status") or "")
            except Exception:
                return
            width = 24
            if total > 0:
                pct = max(0.0, min(100.0, done * 100.0 / total))
                fill = int(pct * width / 100.0)
                bar = "#" * fill + "-" * (width - fill)
                size_text = f" {fmt_bytes(done)} / {fmt_bytes(total)}"
            else:
                pct = 0.0
                bar = "-" * width
                size_text = ""
            files_text = f" 文件 {files_done}/{files_total}" if files_total else ""
            line = f"[{bar}] {pct:5.1f}%{size_text}{files_text} {status}"
            cur_w = _disp_width(line)
            pad = max(0, self._line_width - cur_w)
            self._line_width = cur_w
            self._in_line = True
            try:
                sys.stdout.write("\r" + line + " " * pad)
                sys.stdout.flush()
            except Exception:
                pass

    def end_line(self) -> None:
        with self.lock:
            if self._in_line:
                try:
                    sys.stdout.write("\n")
                    sys.stdout.flush()
                except Exception:
                    pass
                self._in_line = False
                self._line_width = 0


def run_cli_task(ui: CliUI, fn) -> Any:
    """在后台线程运行任务，支持 Ctrl+C 取消；返回任务结果或 None（已取消）。"""
    cancel_event = threading.Event()
    ctx = TaskContext(ui.emit, cancel_event)
    box: Dict[str, Any] = {}

    def target() -> None:
        try:
            box["result"] = fn(ctx)
        except BaseException as e:  # noqa: BLE001
            box["error"] = e

    th = threading.Thread(target=target, daemon=True)
    th.start()
    try:
        while th.is_alive():
            th.join(0.1)
    except KeyboardInterrupt:
        cancel_event.set()
        with ui.lock:
            ui._clear_line_locked()
            try:
                print("\n[取消] 已收到 Ctrl+C，正在取消任务，请稍候…")
                sys.stdout.flush()
            except Exception:
                pass
        th.join(timeout=20)
    ui.end_line()
    if "error" in box:
        err = box["error"]
        if isinstance(err, TaskCancelled):
            print("[取消] 任务已取消。")
            return None
        raise err
    return box.get("result")


def ask(prompt: str, default: Optional[str] = None) -> str:
    if default is not None and str(default) != "":
        text = input(f"{prompt} [{default}]: ").strip()
        return text if text else str(default)
    return input(f"{prompt}: ").strip()


def ask_yes(prompt: str, default: bool = False) -> bool:
    tip = "Y/n" if default else "y/N"
    text = ask(f"{prompt} ({tip})", "").strip().lower()
    if not text:
        return default
    return text in ("y", "yes", "1", "是", "好")


def cli_load_base() -> Path:
    try:
        cfg = config_path()
        if cfg.is_file():
            data = json.loads(cfg.read_text(encoding="utf-8"))
            if isinstance(data, dict) and data.get("cli_base_dir"):
                return Path(str(data["cli_base_dir"]))
    except Exception:
        pass
    return DEFAULT_BASE_DIR


def cli_save_base(base: Path) -> None:
    try:
        cfg = config_path()
        cfg.parent.mkdir(parents=True, exist_ok=True)
        data: Dict[str, Any] = {}
        if cfg.is_file():
            try:
                loaded = json.loads(cfg.read_text(encoding="utf-8"))
                if isinstance(loaded, dict):
                    data = loaded
            except Exception:
                data = {}
        data["cli_base_dir"] = str(base)
        cfg.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    except Exception:
        pass


def cli_banner() -> None:
    print("=" * 62)
    print(f"  {APP_NAME} · 命令行轻量版 v{APP_VERSION}")
    if v15 is not None:
        print(f"  平台：{v15.platform_label()} {local_os_arch()}  ·  Java API：{v15.java_api_label()}  ·  JDK 格式：{v15.jdk_format_label()}")
    print("  无窗口 · 纯文字界面 · 只需要 Python 标准库 · 低端电脑友好")
    print(f"  网络引擎：{NET_ENGINE}（无需安装 requests / Pillow / tkinter）")
    print("  支持：多个文件并发下载 / 一次下载多个 MOD / 整合包下载 / 删除 MC 版本 / 启动已下载的 Minecraft")
    print("=" * 62)


def parse_multi_selection(text: str, max_n: int) -> List[int]:
    """解析「1,3,5-7」这类多选输入，返回去重后的 1 起始序号列表。"""
    chosen: List[int] = []
    for part in re.split(r"[,，、;\s]+", str(text or "").strip()):
        if not part:
            continue
        if "-" in part and part.count("-") == 1:
            a, b = part.split("-", 1)
            if a.isdigit() and b.isdigit():
                lo, hi = int(a), int(b)
                if lo > hi:
                    lo, hi = hi, lo
                for n in range(max(1, lo), min(max_n, hi) + 1):
                    if n not in chosen:
                        chosen.append(n)
                continue
        if part.isdigit():
            n = int(part)
            if 1 <= n <= max_n and n not in chosen:
                chosen.append(n)
    return chosen


def cli_pick_mc_version(versions: List[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    releases = [v for v in versions if isinstance(v, dict) and v.get("type") == "release"]
    if releases:
        latest_ids = ", ".join(str(v.get("id")) for v in releases[:12])
        print(f"最近正式版：{latest_ids}")
    while True:
        q = ask("输入完整版本号或关键词（如 1.20 / 1.21.4），直接回车=最新正式版", "").strip()
        if not q:
            if releases:
                return releases[0]
            print("版本列表中没有正式版，请输入版本号。")
            continue
        ql = q.lower()
        exact = None
        for v in versions:
            if isinstance(v, dict) and str(v.get("id") or "").lower() == ql:
                exact = v
                break
        if exact is not None:
            return exact
        matches = [v for v in versions if isinstance(v, dict) and ql in str(v.get("id") or "").lower()]
        if not matches:
            print("没有匹配的版本，请换一个关键词。")
            continue
        show = matches[:15]
        for idx, v in enumerate(show, 1):
            vtype = MC_TYPE_CN.get(str(v.get("type")), str(v.get("type") or ""))
            print(f"  [{idx:2d}] {v.get('id')}  ({vtype})")
        if len(matches) > len(show):
            print(f"  共 {len(matches)} 个匹配，仅显示前 15 个，可输入更精确的关键词。")
        sel = ask("输入序号选择（直接回车重新输入关键词）", "").strip()
        if not sel:
            continue
        if sel.isdigit() and 1 <= int(sel) <= len(show):
            return show[int(sel) - 1]
        print("序号无效。")


def cli_launch_bar(pct: int, text: str) -> None:
    """命令行版启动 Minecraft 时的文字进度条（Win7 控制台同样可用）。"""
    try:
        pct = max(0, min(100, int(pct)))
    except Exception:
        pct = 0
    fill = int(round(pct * 30 / 100.0))
    bar = "[" + "#" * fill + "-" * (30 - fill) + "]"
    line = f"  启动进度 {bar} {pct:3d}%  {text}"
    try:
        sys.stdout.write("\r" + line + "    ")
        sys.stdout.flush()
        if pct >= 100:
            sys.stdout.write("\n")
            sys.stdout.flush()
    except Exception:
        pass


def cli_launch_version(mc_dir: Path, java_dir: Optional[Path], version_id: str) -> bool:
    """启动指定已下载版本的 Minecraft（离线模式）。"""
    print(f"\n---------- 启动 Minecraft {version_id}（离线模式）----------")
    player = ask("玩家名", "Player") or "Player"
    installs = discover_java_installations(mc_dir, [java_dir] if java_dir else None)
    if installs:
        print("自动检测到的 Java：")
        for inst in installs[:8]:
            print(f"  - Java {inst.get('major') or '?'}：{inst['path']}")
    else:
        print("未自动检测到 Java（可先返回主菜单 [2] 下载 Java，或输入 java.exe 完整路径）。")
    java_in = ask("java.exe 路径（直接回车=自动按版本匹配最佳 Java）", "").strip().strip('"')
    mem_in = ask("最大内存 MB", "2048")
    try:
        mem = int(mem_in)
    except (TypeError, ValueError):
        mem = 2048
    plan: Optional[Dict[str, Any]] = None
    try:
        cli_launch_bar(3, "正在准备启动环境…")
        # 同步 GUI 统一 MOD 库（如存在）
        lib_root = mc_dir.parent.parent / "ModLibrary"
        if v15 is not None and lib_root.is_dir():
            try:
                loc_info = detect_installed_version_info(mc_dir, version_id)
                loc_loader = str(loc_info.get("loader") or "原版") if isinstance(loc_info, dict) else "原版"
                stats = v15.sync_mod_library_to_game(lib_root, mc_dir, version_id, loc_loader if loc_loader != "原版" else "common")
                if stats.get("enabled"):
                    print(f"已从统一 MOD 库同步 {stats.get('enabled')} 个 MOD。")
            except Exception as e:
                print(f"[警告] MOD 库同步失败（继续启动）：{friendly_error(e)}")
        if v15 is not None:
            try:
                loc_info = detect_installed_version_info(mc_dir, version_id)
                loc_loader = str(loc_info.get("loader") or "原版") if isinstance(loc_info, dict) else "原版"
                issues = v15.scan_mods_folder_for_conflicts(mc_dir / "mods", version_id, loc_loader)
                if issues:
                    print(f"[警告] MOD 冲突检测发现 {len(issues)} 个问题：")
                    for it in issues[:6]:
                        print(f"  - [{it.get('title')}] {it.get('detail')} → {it.get('solution')}")
            except Exception:
                pass
        filled = auto_complete_mc_files(mc_dir, version_id, source="auto", progress_cb=cli_launch_bar)
        # 启动前修改 MC 配置：语言简体中文 + 自动装载大号皮肤资源包
        if v15 is not None:
            try:
                skin_for_pack = None
                existing_rp = mc_dir / "resourcepacks" / v15.SKIN_PACK_NAME
                if not existing_rp.is_file():
                    try:
                        cand = v15.asset_path("skins/zi_min.png", APP_HOME_DIR, SCRIPT_DIR)
                        if cand is not None and cand.is_file():
                            skin_for_pack = cand
                    except Exception:
                        skin_for_pack = None
                cfg_info = v15.configure_mc_launch_config(mc_dir, skin_for_pack, language="zh_cn", enable_skin_pack=True)
                if cfg_info.get("skin_pack_enabled"):
                    print("启动前已设置游戏语言为简体中文（lang:zh_cn），并自动装载皮肤资源包。")
                else:
                    print("启动前已设置游戏语言为简体中文（lang:zh_cn）。")
            except Exception as e:
                print(f"[警告] 修改 MC 启动配置失败（继续启动）：{friendly_error(e)}")

        def cli_build_progress(pct: int, text: str) -> None:
            try:
                mapped = 74.0 + (max(8.0, min(86.0, float(pct))) - 8.0) * (94.0 - 74.0) / 78.0
            except Exception:
                mapped = 80.0
            cli_launch_bar(int(mapped), text)

        plan = build_minecraft_launch(mc_dir, version_id, player_name=player,
                                      java_exe=java_in or None, max_mem_mb=mem,
                                      java_dirs=[java_dir] if java_dir else None,
                                      progress_cb=cli_build_progress)
        sys.stdout.write("\n")
        sys.stdout.flush()
        if filled:
            print(f"启动前已自动补齐 {filled} 个缺失文件。")
        for w in plan.get("warnings") or []:
            print("[警告] " + str(w))
        print(f"Java：{plan['java']}（Java {plan.get('java_major') or '?'}，版本推荐 Java {plan.get('required_java')}）")
        print(f"依赖库：{plan['classpath_count']} 个  ·  natives 原生库解压 {plan['natives_extracted']} 个文件")
        cli_launch_bar(95, "正在启动游戏进程…")
        proc = start_minecraft_game(plan, no_window=False)
        win_ok, win_err = wait_for_minecraft_window(proc, timeout=180.0, progress_cb=cli_launch_bar)
        if not win_ok:
            raise DownloadError(win_err)
        cli_launch_bar(100, "Minecraft 窗口已出现，启动成功！")
        print(f"[完成] Minecraft {version_id} 已启动（PID {proc.pid}）。游戏窗口已出现。")
        print(f"       启动日志：{mc_dir / 'logs' / 'pythonmc_launch.log'}")
        return True
    except Exception as e:
        sys.stdout.write("\n")
        sys.stdout.flush()
        print(f"[失败] {friendly_error(e)}")
        if v15 is not None:
            try:
                diag = v15.diagnose_launch_failure(mc_dir, version_id, error_text=str(e), plan=plan)
                print("")
                print(v15.format_diagnosis(diag))
            except Exception:
                pass
        return False


def cli_launch_menu(base: Path) -> None:
    mc_dir = base / "Minecraft" / ".minecraft"
    java_dir = base / "Java"
    print("\n---------- 启动已下载的 Minecraft 游戏 ----------")
    versions = list_installed_mc_versions(mc_dir)
    if not versions:
        print(f"[提示] 在 {mc_dir} 中没有找到已下载的 Minecraft 版本。")
        print("       请先使用主菜单 [1] 下载 Minecraft（客户端 + 依赖库 + 资源文件），或到主菜单 [5] 修改保存目录。")
        return
    print(f"已下载的版本（共 {len(versions)} 个）：")
    show = versions[:20]
    for idx, vid in enumerate(show, 1):
        print(f"  [{idx:2d}] {vid}")
    if len(versions) > len(show):
        print(f"  …… 仅显示前 20 个")
    sel = ask("选择要启动的版本序号", "1")
    vid = show[0]
    if sel.isdigit() and 1 <= int(sel) <= len(show):
        vid = show[int(sel) - 1]
    cli_launch_version(mc_dir, java_dir, vid)


def cli_mc(ui: CliUI, mc_dir: Path, java_dir: Optional[Path] = None) -> None:
    print("\n---------- Minecraft 下载 ----------")
    print("说明：客户端、依赖库、资源文件由多线程同时并发下载（不再一个文件一个文件排队）。")
    print("正在获取 Minecraft 版本列表…")
    try:
        manifest = fetch_mc_manifest("auto")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")
        return
    versions = manifest.get("versions") or []
    if not versions:
        print("[失败] 版本列表为空。")
        return
    entry = cli_pick_mc_version(versions)
    if not entry:
        return
    version_id = str(entry.get("id"))

    print("\n下载源：")
    print("  [1] 自动（官方优先，失败切 BMCLAPI 镜像）")
    print("  [2] 官方源（Mojang）")
    print("  [3] BMCLAPI 国内镜像")
    src_sel = ask("选择下载源", "1")
    source = {"2": "official", "3": "bmclapi"}.get(src_sel, "auto")
    want_server = ask_yes("同时下载服务端 server.jar 吗？", False)

    print(f"\n版本：{version_id}    下载源：{MC_SOURCE_CN.get(source, source)}")
    print(f"保存目录：{mc_dir}")
    print("将下载：客户端 + 依赖库 + 资源文件" + (" + 服务端" if want_server else ""))
    print("提示：下载中可按 Ctrl+C 取消。\n")
    try:
        res = run_cli_task(
            ui,
            lambda ctx: run_mc_task(ctx, version_id, entry, source, mc_dir,
                                    want_client=True, want_libs=True, want_assets=True,
                                    want_server=want_server),
        )
        if res is not None:
            print(f"[总结] {res.summary}")
            if not res.warning:
                if ask_yes("是否立即启动这个 Minecraft？", False):
                    cli_launch_version(mc_dir, java_dir, version_id)
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")


def cli_java(ui: CliUI, java_dir: Path) -> None:
    print("\n---------- Java 下载（Eclipse Temurin JDK）----------")
    print("常用对照：旧版整合包 -> Java 8 ｜ MC 1.17~1.20.4 -> Java 17 ｜ MC 1.20.5+ -> Java 21/25")
    print("正在获取可用 Java 版本…")
    features: List[Tuple[int, str]] = []
    try:
        rel = fetch_adoptium_releases()
        lts_raw = rel.get("available_lts_releases") or []
        lts: List[int] = []
        for x in lts_raw:
            try:
                lts.append(int(x))
            except (TypeError, ValueError):
                pass
        lts = sorted(set(lts), reverse=True)
        if not lts:
            lts = [25, 21, 17, 11, 8]
        try:
            most_lts = int(rel.get("most_recent_lts") or lts[0])
        except (TypeError, ValueError):
            most_lts = lts[0]
        most_feat = rel.get("most_recent_feature_release")
        if most_feat is not None:
            try:
                mf = int(most_feat)
                if mf not in lts:
                    features.append((mf, "最新功能版"))
            except (TypeError, ValueError):
                pass
        for f in lts:
            features.append((f, "LTS · 最新 LTS" if f == most_lts else "LTS"))
    except Exception as e:
        print(f"[警告] 获取 Adoptium 版本列表失败：{friendly_error(e)}，使用内置常用版本。")
        features = [(25, "LTS"), (21, "LTS"), (17, "LTS"), (11, "LTS"), (8, "LTS")]
    if not features:
        features = [(25, "LTS"), (21, "LTS"), (17, "LTS"), (11, "LTS"), (8, "LTS")]

    print("\n可选 Java 版本：")
    for idx, (feat, tag) in enumerate(features, 1):
        print(f"  [{idx}] Java {feat}（{tag}）")
    sel = ask("选择序号，或直接输入 Java 大版本号（如 21）", "1")
    feature: Optional[int] = None
    if sel.isdigit():
        num = int(sel)
        if 1 <= num <= len(features):
            feature = features[num - 1][0]
        else:
            feature = num
    if not feature:
        feature = features[0][0]
    if feature < 8:
        print("[失败] Java 版本过旧，请输入 8 及以上的版本号。")
        return

    local_arch = local_os_arch()
    arch_default = "x86" if local_arch == "x86" else ("arm64" if local_arch == "arm64" else "x64")
    arch_tip = {"x64": "1", "x86": "2", "arm64": "3"}[arch_default]
    print("\n系统架构： [1] x64（64 位 · 推荐） [2] x86（32 位） [3] arm64（ARM 64 位）")
    arch_sel = ask("选择架构", arch_tip)
    arch = {"1": "x64", "2": "x86", "3": "arm64"}.get(arch_sel, arch_default)

    print("\n下载源： [1] 自动（优先清华 TUNA 镜像） [2] 清华 TUNA 镜像 [3] Adoptium 官方（GitHub）")
    src_sel = ask("选择下载源", "1")
    source = {"2": "tuna", "3": "official"}.get(src_sel, "auto")

    dest_text = ask("保存目录", str(java_dir))
    dest = Path(dest_text).expanduser() if dest_text else java_dir
    auto_extract = ask_yes("下载后自动解压 ZIP 并定位 java.exe？", True)
    print("\n提示：下载中可按 Ctrl+C 取消。\n")
    try:
        res = run_cli_task(
            ui,
            lambda ctx: run_java_task(ctx, feature, arch, source, dest, auto_extract),
        )
        if res is not None:
            print(f"[总结] {res.summary}")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")


def cli_mod(ui: CliUI, mod_dir: Path) -> None:
    print("\n---------- MOD 下载（Modrinth）----------")
    print("说明：支持一次选择多个 MOD 同时下载（每个 MOD 的所有文件与前置依赖会并发下载）。")
    query = ask("输入 MOD 关键词（英文更准确，留空=浏览热门）", "")
    gv_in = ask("游戏版本（如 1.21.4 / 1.20.1，留空或“全部”=不限）", "")
    game_version = "" if gv_in.strip().lower() in ("", "全部", "all", "*") else gv_in.strip()
    print("\n加载器： [1] 全部 [2] Fabric [3] Forge [4] NeoForge [5] Quilt")
    loader_sel = ask("选择加载器", "1")
    loader = {"2": "Fabric", "3": "Forge", "4": "NeoForge", "5": "Quilt"}.get(loader_sel, "全部")
    print("排序： [1] 相关度 [2] 下载量 [3] 最近更新 [4] 最新发布")
    sort_sel = ask("选择排序", "1")
    sort = {"2": "downloads", "3": "updated", "4": "newest"}.get(sort_sel, "relevance")

    print("\n正在搜索 Modrinth…")
    try:
        res = modrinth_search(query, game_version, loader, sort, limit=20)
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")
        return
    hits = [h for h in (res.get("hits") or []) if isinstance(h, dict)]
    if not hits:
        print("没有搜索到结果，请换个关键词或放宽筛选条件。")
        return
    print(f"共 {res.get('total_hits', len(hits))} 个结果，显示前 {len(hits)} 个：")
    for idx, h in enumerate(hits, 1):
        title = str(h.get("title") or h.get("slug") or "?")
        desc = str(h.get("description") or "").replace("\n", " ").strip()
        if len(desc) > 46:
            desc = desc[:44] + "…"
        print(f"  [{idx:2d}] {title}  | 下载 {fmt_count(h.get('downloads'))}  | {desc}")
    sel = ask("输入序号选择 MOD（可多选，如 1,3,5 或 1-3；输入 0 返回主菜单）", "")
    if not sel or sel == "0":
        return
    indices = parse_multi_selection(sel, len(hits))
    if not indices:
        print("序号无效。")
        return
    selected_hits = [hits[i - 1] for i in indices]

    if len(selected_hits) == 1:
        hit = selected_hits[0]
        project_id = str(hit.get("project_id") or hit.get("slug") or "")
        title = str(hit.get("title") or project_id)
        print(f"\n已选择：{title}，正在获取可用版本…")
        try:
            versions = modrinth_versions(project_id, game_version, loader if loader != "全部" else "")
        except Exception as e:
            print(f"[失败] {friendly_error(e)}")
            return
        versions = [v for v in versions if isinstance(v, dict)]
        if not versions:
            print("当前筛选条件下没有可用版本，可重新搜索并放宽版本/加载器筛选项。")
            return
        show = versions[:15]
        print("可用版本：")
        for idx, v in enumerate(show, 1):
            vn = str(v.get("version_number") or v.get("name") or "?")
            vtype_raw = v.get("version_type") or v.get("type") or ""
            vtype = MOD_TYPE_CN.get(str(vtype_raw), str(vtype_raw) or "—")
            loaders = ", ".join(str(x) for x in (v.get("loaders") or []))
            gvs = ", ".join(str(x) for x in (v.get("game_versions") or [])[-4:])
            print(f"  [{idx:2d}] {vn}  ({vtype})  [{loaders}]  MC {gvs}")
        sel_v = ask("选择版本序号", "1")
        if not sel_v.isdigit() or not (1 <= int(sel_v) <= len(show)):
            sel_v = "1"
        version = show[int(sel_v) - 1]
        auto_deps = ask_yes("自动解析并下载必需的前置依赖？", True)
        print(f"\n保存目录：{mod_dir}")
        print("提示：下载中可按 Ctrl+C 取消。\n")
        try:
            res_task = run_cli_task(
                ui,
                lambda ctx: run_mod_task(ctx, version, game_version, loader, mod_dir,
                                         auto_deps, title),
            )
            if res_task is not None:
                print(f"[总结] {res_task.summary}")
        except Exception as e:
            print(f"[失败] {friendly_error(e)}")
        return

    # ---- 一次选择多个 MOD：各自取最新兼容版本，所有文件并发下载 ----
    print("\n已选择多个 MOD：")
    for idx, h in enumerate(selected_hits, 1):
        print(f"  [{idx}] {h.get('title') or h.get('slug') or '?'}")
    auto_deps = ask_yes("自动解析并下载各 MOD 的必需前置依赖？", True)
    print(f"\n保存目录：{mod_dir}")
    print("提示：将同时并发下载所有 MOD 文件与前置依赖，下载中可按 Ctrl+C 取消。\n")
    q_gv = "" if game_version in ("", "全部") else game_version
    q_ld = "" if loader in ("", "全部") else loader

    def batch_task(ctx: TaskContext) -> TaskResult:
        picked: List[Dict[str, Any]] = []
        skipped: List[str] = []
        total = len(selected_hits)
        for idx, h in enumerate(selected_hits, 1):
            if ctx.cancelled():
                raise TaskCancelled()
            pid = str(h.get("project_id") or h.get("slug") or "")
            title = str(h.get("title") or pid or "MOD")
            ctx.log(f"[{idx}/{total}] 查询「{title}」的最新兼容版本…", "INFO")
            ctx.set_status(f"查询版本 {idx}/{total}：{title}")
            try:
                vers = modrinth_versions(pid, q_gv, q_ld, ctx=ctx)
                if not vers and q_ld:
                    vers = modrinth_versions(pid, q_gv, "", ctx=ctx)
                    if vers:
                        ctx.log(f"「{title}」没有 {q_ld} 加载器版本，改用其它加载器的最新版本。", "WARN")
            except TaskCancelled:
                raise
            except Exception as e:
                ctx.log(f"「{title}」版本查询失败：{friendly_error(e)}", "WARN")
                skipped.append(title)
                continue
            vers = [v for v in (vers or []) if isinstance(v, dict)]
            if not vers:
                ctx.log(f"「{title}」在当前筛选条件下没有可用版本，已跳过。", "WARN")
                skipped.append(title)
                continue
            picked.append({"title": title, "version": vers[0]})
        if not picked:
            raise DownloadError("选中的 MOD 都没有找到可用版本，请放宽游戏版本/加载器筛选后重试。")
        out = run_mod_batch_task(ctx, picked, game_version, loader, mod_dir, auto_deps)
        if skipped:
            return TaskResult(out.summary, warning=True)
        return out

    try:
        res_task = run_cli_task(ui, batch_task)
        if res_task is not None:
            print(f"[总结] {res_task.summary}")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")


def cli_set_base(base: Path) -> Path:
    print(f"\n当前保存根目录：{base}")
    print("  MC 目录   ：", base / "Minecraft" / ".minecraft")
    print("  Java 目录 ：", base / "Java")
    print("  MOD 目录  ：", base / "Mods")
    new_text = ask("输入新的根目录（直接回车保持不变）", "").strip().strip('"')
    if not new_text:
        return base
    new_base = Path(new_text).expanduser()
    try:
        new_base.mkdir(parents=True, exist_ok=True)
    except Exception as e:
        print(f"[失败] 无法创建目录：{friendly_error(e)}")
        return base
    cli_save_base(new_base)
    print(f"[完成] 保存根目录已改为：{new_base}")
    return new_base


def cli_selftest() -> int:
    print(f"{APP_NAME} 命令行版自检（{NET_ENGINE} 引擎）")
    checks = []
    checks.append(("fmt_bytes", fmt_bytes(2048) == "2.0 KB"))
    checks.append(("safe_filename", safe_filename("a/b:c?.jar") == "b_c_.jar"))
    path, fn = maven_path_from_name("net.fabricmc:fabric-loader:0.15.11")
    checks.append(("maven_path", path == "net/fabricmc/fabric-loader/0.15.11/fabric-loader-0.15.11.jar"))
    checks.append(("rules_allow", rules_allow(None) is True))
    checks.append(("multi_select_parse", parse_multi_selection("1,3,5-6", 8) == [1, 3, 5, 6]))
    # 本地构造假游戏目录，验证启动命令生成（不真正启动 Java）
    import tempfile as _tempfile
    try:
        with _tempfile.TemporaryDirectory(prefix="pymc_cli_launch_") as td:
            gd = Path(td) / ".minecraft"
            vdir = gd / "versions" / "1.20.1"
            vdir.mkdir(parents=True)
            (vdir / "1.20.1.jar").write_bytes(b"fake")
            (gd / "assets" / "indexes").mkdir(parents=True)
            (gd / "assets" / "indexes" / "5.json").write_text("{}", encoding="utf-8")
            vj = {
                "id": "1.20.1", "type": "release", "mainClass": "net.minecraft.client.main.Main",
                "assetIndex": {"id": "5"}, "javaVersion": {"majorVersion": 17},
                "arguments": {
                    "jvm": ["-Djava.library.path=${natives_directory}", "-cp", "${classpath}"],
                    "game": ["--username", "${auth_player_name}", "--version", "${version_name}",
                             "--accessToken", "${auth_access_token}"],
                },
                "libraries": [],
            }
            (vdir / "1.20.1.json").write_text(json.dumps(vj), encoding="utf-8")
            fake_java = Path(td) / "jdk" / "bin" / "java.exe"
            fake_java.parent.mkdir(parents=True)
            fake_java.write_bytes(b"")
            plan = build_minecraft_launch(gd, "1.20.1", player_name="Tester",
                                          java_exe=str(fake_java), max_mem_mb=1024)
            argv = plan["argv"]
            checks.append(("launch_mainclass", "net.minecraft.client.main.Main" in argv))
            checks.append(("launch_classpath", "-cp" in argv and any(a.endswith("1.20.1.jar") for a in argv)))
            checks.append(("launch_offline_args",
                           "--username" in argv and "Tester" in argv and "--accessToken" in argv and "0" in argv))
    except Exception as e:
        print(f"  [FAIL] launch_plan_exception: {friendly_error(e)}")
        checks.append(("launch_plan", False))
    if pluginmgr is not None:
        checks.append(("plugin_version_normalize", pluginmgr.normalize_version("1.5.15.0") == "1.6.5.0"))
        checks.append(("plugin_version_bump", pluginmgr.bump_feature_version("1.6.5.0", 9) == "1.7.4.0"))
    else:
        checks.append(("plugin_manager_import", False))
    failed = [name for name, ok in checks if not ok]
    for name, ok in checks:
        print(f"  [{'OK' if ok else 'FAIL'}] {name}")
    print("SELFTEST", "OK" if not failed else "FAILED")
    return 0 if not failed else 1


def cli_modpack(ui: CliUI, dest_dir: Path) -> None:
    print("\n---------- 整合包下载（Modrinth .mrpack）----------")
    print("说明：下载整合包文件后，可在 PCL2 / HMCL / Prism 等支持 .mrpack 的启动器中导入。")
    query = ask("输入整合包关键词（英文更准确，留空=浏览热门）", "")
    gv_in = ask("游戏版本（如 1.21.4 / 1.20.1，留空或“全部”=不限）", "")
    game_version = "" if gv_in.strip().lower() in ("", "全部", "all", "*") else gv_in.strip()
    print("\n加载器： [1] 全部 [2] Fabric [3] Forge [4] NeoForge [5] Quilt")
    loader_sel = ask("选择加载器", "1")
    loader = {"2": "Fabric", "3": "Forge", "4": "NeoForge", "5": "Quilt"}.get(loader_sel, "全部")
    print("排序： [1] 相关度 [2] 下载量 [3] 最近更新 [4] 最新发布")
    sort_sel = ask("选择排序", "2")
    sort = {"1": "relevance", "2": "downloads", "3": "updated", "4": "newest"}.get(sort_sel, "downloads")
    print("\n正在搜索 Modrinth 整合包…")
    try:
        res = modrinth_search(query, game_version, loader, sort, limit=20, project_type="modpack")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")
        return
    hits = [h for h in (res.get("hits") or []) if isinstance(h, dict)]
    if not hits:
        print("没有搜索到整合包，请换个关键词或放宽筛选条件。")
        return
    print(f"共 {res.get('total_hits', len(hits))} 个结果，显示前 {len(hits)} 个：")
    for idx, h in enumerate(hits, 1):
        title = str(h.get("title") or h.get("slug") or "?")
        desc = str(h.get("description") or "").replace("\n", " ").strip()
        if len(desc) > 46:
            desc = desc[:44] + "…"
        print(f"  [{idx:2d}] {title}  | 下载 {fmt_count(h.get('downloads'))}  | {desc}")
    sel = ask("输入序号选择整合包（输入 0 返回主菜单）", "")
    if not sel or sel == "0" or not sel.isdigit() or not (1 <= int(sel) <= len(hits)):
        return
    hit = hits[int(sel) - 1]
    project_id = str(hit.get("project_id") or hit.get("slug") or "")
    title = str(hit.get("title") or project_id)
    print(f"\n已选择：{title}，正在获取可用版本…")
    try:
        versions = modrinth_versions(project_id, game_version, loader if loader != "全部" else "")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")
        return
    versions = [v for v in versions if isinstance(v, dict)]
    if not versions:
        print("当前筛选条件下没有可用版本，可重新搜索并放宽版本/加载器筛选项。")
        return
    show = versions[:15]
    print("可用整合包版本：")
    for idx, v in enumerate(show, 1):
        vn = str(v.get("version_number") or v.get("name") or "?")
        vtype = MOD_TYPE_CN.get(str(v.get("version_type") or ""), str(v.get("version_type") or "—"))
        loaders = ", ".join(str(x) for x in (v.get("loaders") or [])) or "—"
        try:
            f = primary_mod_file(v)
            fname = str(f.get("filename") or "?")
            fsize = fmt_bytes(f.get("size"))
        except Exception:
            fname, fsize = "?", "—"
        print(f"  [{idx:2d}] {vn}  ({vtype})  [{loaders}]  {fname}（{fsize}）")
    sel_v = ask("选择版本序号", "1")
    if not sel_v.isdigit() or not (1 <= int(sel_v) <= len(show)):
        sel_v = "1"
    version = show[int(sel_v) - 1]
    try:
        f = primary_mod_file(version)
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")
        return
    urls = f.get("url")
    if not urls:
        print("[失败] 该整合包版本没有可下载的文件地址。")
        return
    fname = str(f.get("filename") or (project_id + ".mrpack"))
    try:
        size = int(f.get("size") or 0)
    except Exception:
        size = 0
    hashes = f.get("hashes") or {}
    sha1 = hashes.get("sha1") if isinstance(hashes, dict) else None
    sha512 = hashes.get("sha512") if isinstance(hashes, dict) else None
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest_path = dest_dir / fname
    print(f"\n保存文件：{dest_path}")
    print("提示：下载中可按 Ctrl+C 取消。\n")

    def task(ctx: TaskContext) -> TaskResult:
        ctx.set_totals(size, 1, "准备下载整合包：" + fname)
        status = download_file(urls if isinstance(urls, list) else [str(urls)], dest_path, ctx=ctx,
                               size=size or None, sha1=sha1, sha512=sha512, label=fname,
                               allow_skip=True, verify_existing=True, verbose=True)
        if status == "skipped":
            ctx.log("文件已存在且校验通过，跳过下载：" + str(dest_path), "INFO")
        return TaskResult("整合包已保存：%s（%s）· 可用支持 .mrpack 的启动器导入"
                          % (dest_path, fmt_bytes(size if size else dest_path.stat().st_size)))

    try:
        res_task = run_cli_task(ui, task)
        if res_task is not None:
            print(f"[总结] {res_task.summary}")
    except Exception as e:
        print(f"[失败] {friendly_error(e)}")


def cli_delete_version(base: Path) -> None:
    mc_dir = base / "Minecraft" / ".minecraft"
    print("\n---------- 删除已安装的 Minecraft 版本 ----------")
    versions = list_installed_mc_versions(mc_dir)
    if not versions:
        print(f"[提示] 在 {mc_dir} 中没有找到已安装的 Minecraft 版本。")
        return
    show = versions[:30]
    print(f"已安装版本（共 {len(versions)} 个）：")
    for idx, vid in enumerate(show, 1):
        print(f"  [{idx:2d}] {vid}")
    sel = ask("输入要删除的版本序号（输入 0 返回主菜单）", "")
    if not sel or sel == "0" or not sel.isdigit() or not (1 <= int(sel) <= len(show)):
        return
    vid = show[int(sel) - 1]
    try:
        versions_dir = (mc_dir / "versions").resolve()
        vdir = (versions_dir / vid).resolve()
        vdir.relative_to(versions_dir)
    except Exception:
        print("[失败] 版本名称不合法，已取消。")
        return
    if not vdir.is_dir():
        print(f"[提示] 找不到版本目录：{vdir}")
        return
    print(f"\n将删除目录：{vdir}")
    print("只会删除这个版本的文件夹，不会影响其他版本、共享依赖库和存档；删除后无法恢复。")
    if not ask_yes(f"确定删除版本 {vid} 吗？", False):
        print("已取消。")
        return
    try:
        shutil.rmtree(str(vdir))
        print(f"[完成] 已删除 Minecraft 版本：{vid}")
    except Exception as e:
        print(f"[失败] 删除失败：{friendly_error(e)}")


def cli_plugins(base: Path) -> None:
    """命令行版服务器插件管理：查看、启停、删除、本地安装、内置插件与 Modrinth 在线下载。"""
    print("\n---------- 服务器插件管理（Paper / Spigot / Bukkit）----------")
    if pluginmgr is None:
        print("[失败] 插件管理模块 pymc_plugin_manager.py 加载失败，请确认源码文件完整。")
        return
    default_dir = str(base / "Server")
    raw = ask("服务端目录（其下包含 plugins 文件夹）", default_dir).strip().strip('"').strip("'")
    server_dir = Path(raw or default_dir).expanduser()

    def show_rows(rows: List[Dict[str, Any]]) -> None:
        if not rows:
            print("  （当前没有已安装插件）")
            return
        for i, r in enumerate(rows, 1):
            state = "已启用" if r.get("enabled") else "已停用"
            if not r.get("valid"):
                state = "无效"
            print("  [%d] [%s] %s  v%s  %s  (%s)" % (
                i, state, r.get("name") or r.get("filename"), r.get("version") or "-",
                "内置" if r.get("builtin") else "在线", pluginmgr._fmt_size(r.get("size"))))
            if r.get("commands"):
                print("       指令：" + "  ".join(r.get("commands") or []))
            if r.get("description"):
                print("       介绍：" + str(r.get("description"))[:110])

    def pick_installed(prompt: str) -> Optional[Dict[str, Any]]:
        rows = pluginmgr.list_installed_plugins(server_dir)
        print("\n已安装插件（%s/plugins）：" % server_dir)
        show_rows(rows)
        if not rows:
            return None
        s = ask(prompt, "0").strip()
        if not s or s == "0":
            return None
        for r in rows:
            if s.lower() in (str(r.get("filename")).lower(), str(r.get("base_name")).lower()):
                return r
        try:
            idx = int(s)
            if 1 <= idx <= len(rows):
                return rows[idx - 1]
        except Exception:
            pass
        print("未找到对应插件。")
        return None

    while True:
        print("\n服务器插件管理 —— 目录：%s" % server_dir)
        print("  [1] 查看已安装插件与冲突检查")
        print("  [2] 启用 / 停用插件")
        print("  [3] 删除插件")
        print("  [4] 安装本地插件 JAR")
        print("  [5] 安装内置插件（交易 / PVP / 地形 / 管理员 / 趣味）")
        print("  [6] 在线搜索并下载插件（Modrinth）")
        print("  [7] 从 GitHub 更新全部内置插件（自动对比文件，保留启停状态）")
        print("  [0] 返回主菜单")
        sel = ask("请输入序号 [0-7]", "0").strip()
        if sel == "0":
            return
        if sel == "1":
            rows = pluginmgr.list_installed_plugins(server_dir)
            print("\n已安装插件（%s/plugins）：" % server_dir)
            show_rows(rows)
            warns = pluginmgr.analyze_plugin_conflicts(server_dir)
            if warns:
                print("\n插件检查发现：")
                for w in warns:
                    print("  ! " + w)
            else:
                print("\n插件检查：未发现重名 / 命令重复 / 损坏 JAR 等明显冲突。")
        elif sel == "2":
            row = pick_installed("输入要启用 / 停用的插件序号或文件名（0 返回）")
            if not row:
                continue
            try:
                if row.get("enabled"):
                    new_name = pluginmgr.disable_plugin(server_dir, row["filename"])
                    print("[完成] 已停用：%s（%s）" % (row.get("name"), new_name))
                else:
                    new_name = pluginmgr.enable_plugin(server_dir, row["filename"])
                    print("[完成] 已启用：%s（%s）" % (row.get("name"), new_name))
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "3":
            row = pick_installed("输入要删除的插件序号或文件名（0 返回）")
            if not row:
                continue
            if not ask_yes("确定删除插件「%s」（%s）？" % (row.get("name"), row.get("filename")), False):
                print("已取消。")
                continue
            try:
                deleted = pluginmgr.delete_plugin(server_dir, row["filename"])
                print("[完成] 已删除插件文件：%s" % deleted)
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "4":
            p = ask("输入本地插件 JAR 路径（可直接把文件拖进窗口）", "").strip().strip('"').strip("'")
            if not p:
                continue
            try:
                res = pluginmgr.install_plugin_jar(server_dir, p, overwrite=True)
                print("[完成] 已安装插件：%s（%s）" % (res.get("name"), res.get("filename")))
                if res.get("replaced"):
                    print("       已替换旧版本文件：" + "、".join(res["replaced"]))
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "5":
            items = pluginmgr.bundled_plugins_status(server_dir, app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR)
            print("\n内置插件：")
            for i, it in enumerate(items, 1):
                state = "已启用" if it.get("enabled") else ("已停用" if it.get("installed") else "未安装")
                if not it.get("available"):
                    state = "文件缺失"
                print("  [%d] [%s] %s  [%s]  %s" % (i, state, it.get("name"), it.get("category"), it.get("jar")))
                print("       指令：" + "  ".join(it.get("commands") or []))
                print("       介绍：" + str(it.get("desc") or ""))
            s = ask("输入序号安装 / 更新，输入 all 补齐全部缺失内置插件，0 返回", "0").strip()
            if not s or s == "0":
                continue
            try:
                if s.lower() in ("all", "a", "全部"):
                    done = pluginmgr.install_bundled_plugins(server_dir, overwrite=False,
                                                             app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR,
                                                             log_cb=lambda line: print("  " + line))
                    if done:
                        print("[完成] 已补齐内置插件：" + "、".join(done))
                    else:
                        print("内置插件都已安装，无需补齐。")
                else:
                    try:
                        idx = int(s)
                    except Exception:
                        idx = 0
                    if not (1 <= idx <= len(items)):
                        print("序号无效。")
                        continue
                    it = items[idx - 1]
                    res = pluginmgr.install_bundled_plugin(server_dir, it["id"], overwrite=True,
                                                           app_home=APP_HOME_DIR, script_dir=SCRIPT_DIR,
                                                           log_cb=lambda line: print("  " + line))
                    if res.get("installed"):
                        print("[完成] 已安装 / 更新内置插件：%s（%s）" % (res.get("name"), res.get("filename")))
                    else:
                        print("该内置插件已存在。")
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "6":
            query = ask("插件关键词（英文更准确，留空=浏览热门）", "").strip()
            gv_in = ask("游戏版本（如 1.21.4 / 1.20.4，留空或 全部=不限）", "").strip()
            gv = "" if gv_in.lower() in ("", "全部", "all", "*") else gv_in
            print("排序： [1] 相关度 [2] 下载量 [3] 最近更新")
            sort_sel = ask("选择排序", "2").strip()
            index = {"1": "relevance", "2": "downloads", "3": "updated"}.get(sort_sel, "downloads")
            print("\n正在搜索 Modrinth 插件…")
            try:
                hits = pluginmgr.search_plugins(query, gv, 15, index)
            except Exception as e:
                print("[失败] " + friendly_error(e))
                continue
            if not hits:
                print("没有搜索到插件，请换个关键词或把游戏版本改为「全部」。")
                continue
            for i, h in enumerate(hits, 1):
                print("  [%d] %s  ·  下载量 %s  ·  /%s" % (
                    i, h.get("title"), pluginmgr._fmt_downloads(h.get("downloads")), h.get("slug")))
                if h.get("description"):
                    print("       " + str(h.get("description"))[:120])
            ps = ask("输入序号选择插件（0 返回）", "0").strip()
            try:
                pidx = int(ps)
            except Exception:
                pidx = 0
            if not (1 <= pidx <= len(hits)):
                continue
            hit = hits[pidx - 1]
            print("\n正在获取「%s」的可用版本…" % hit.get("title"))
            try:
                versions = pluginmgr.get_plugin_versions(str(hit.get("project_id") or hit.get("slug") or ""), gv)
            except Exception as e:
                print("[失败] " + friendly_error(e))
                continue
            if not versions:
                print("当前筛选条件下没有兼容 Paper / Spigot 的版本，可把游戏版本改为「全部」再试。")
                continue
            for i, v in enumerate(versions[:25], 1):
                f = pluginmgr.pick_plugin_file(v) or {}
                print("  [%d] %s  ·  %s  ·  %s  ·  %s  ·  %s" % (
                    i, v.get("version_number") or v.get("name"), v.get("version_type") or "-",
                    "/".join(v.get("loaders") or []), pluginmgr._fmt_size(f.get("size")),
                    str(v.get("date_published") or "")[:10]))
                print("       文件：%s" % (f.get("filename") or "-"))
            vs = ask("输入序号选择要下载的版本（0 返回）", "0").strip()
            try:
                vidx = int(vs)
            except Exception:
                vidx = 0
            if not (1 <= vidx <= len(versions[:25])):
                continue
            v = versions[vidx - 1]
            f = pluginmgr.pick_plugin_file(v)
            if not f or not f.get("url"):
                print("该版本没有可下载的 JAR 文件。")
                continue
            print("\n即将下载：%s  →  %s/plugins" % (f.get("filename"), server_dir))
            if not ask_yes("确认下载并安装该插件？", True):
                print("已取消。")
                continue
            last_pct = [-1]

            def on_prog(pct: float, text: str) -> None:
                ipct = int(max(0.0, min(100.0, float(pct))))
                if ipct != last_pct[0]:
                    last_pct[0] = ipct
                    print("\r下载进度：%3d%%  %s" % (ipct, str(text)[:60]), end="", flush=True)

            try:
                res = pluginmgr.download_plugin(
                    server_dir, str(f["url"]), str(f.get("filename") or "plugin.jar"),
                    sha512=str(f.get("sha512") or ""),
                    version_label=str(v.get("version_number") or v.get("name") or ""),
                    progress_cb=on_prog,
                    log_cb=lambda line: None)
                print()
                print("[完成] 已安装插件：%s（%s）· 重启服务端后生效" % (res.get("name"), res.get("filename")))
            except Exception as e:
                print()
                print("[失败] " + friendly_error(e))
        elif sel == "7":
            print("\n正在连接 GitHub 检查内置插件更新（按文件内容对比，不依赖版本号）…")
            try:
                res = pluginmgr.update_builtin_plugins_from_github(
                    server_dir, install_missing=True, timeout=10.0, total_timeout=35.0,
                    log_cb=lambda line: print("  " + line))
                updated = list(res.get("updated") or [])
                installed = list(res.get("installed") or [])
                unchanged = list(res.get("unchanged") or [])
                errors = list(res.get("errors") or [])
                if res.get("offline") and not updated and not installed:
                    print("[提示] 暂时无法连接 GitHub，本地插件保持不变。")
                else:
                    print("[完成] GitHub 插件更新：更新 %d 个，新装 %d 个，已是最新 %d 个。" % (
                        len(updated), len(installed), len(unchanged)))
                    if updated:
                        print("       已更新：" + "、".join(updated))
                    if installed:
                        print("       已新装：" + "、".join(installed))
                if errors:
                    print("[提示] " + "；".join(errors[:4]))
            except Exception as e:
                print("[失败] " + friendly_error(e))


def cli_server_mods(server_dir: Path) -> None:
    """服务端 MOD 管理（混合服 mods 目录：Forge / NeoForge / Fabric）。"""
    if pluginmgr is None:
        print("[失败] 插件管理模块加载失败。")
        return
    mdir = pluginmgr.mods_dir(server_dir, True)

    def show_mods() -> List[Dict[str, Any]]:
        rows = pluginmgr.list_installed_mods(server_dir)
        if not rows:
            print("  （mods 目录里还没有 MOD）")
            return rows
        for i, r in enumerate(rows, 1):
            state = "已启用" if r.get("enabled") else "已停用"
            if not r.get("valid"):
                state = "无效"
            print("  [%d] [%s] %s  v%s  %s  %s  (%s)" % (
                i, state, r.get("name") or r.get("filename"), r.get("version") or "-",
                r.get("loader") or "-", r.get("mod_id") or "-", pluginmgr._fmt_size(r.get("size"))))
            if r.get("description"):
                print("       介绍：" + str(r.get("description"))[:110])
        return rows

    def pick_mod(prompt: str) -> Optional[Dict[str, Any]]:
        rows = show_mods()
        if not rows:
            return None
        s = ask(prompt, "0").strip()
        if not s or s == "0":
            return None
        for r in rows:
            if s.lower() in (str(r.get("filename")).lower(), str(r.get("base_name")).lower()):
                return r
        try:
            idx = int(s)
            if 1 <= idx <= len(rows):
                return rows[idx - 1]
        except Exception:
            pass
        print("未找到对应 MOD。")
        return None

    while True:
        print("\n服务端 MOD 管理（混合服 Forge / NeoForge / Fabric）—— 目录：%s" % mdir)
        print("  [1] 查看已安装 MOD 与冲突检查")
        print("  [2] 启用 / 停用 MOD")
        print("  [3] 删除 MOD")
        print("  [4] 安装本地 MOD JAR")
        print("  [5] 在线搜索并下载服务端 MOD（Modrinth）")
        print("  [0] 返回主菜单")
        sel = ask("请输入序号 [0-5]", "0").strip()
        if sel == "0":
            return
        if sel == "1":
            print("\n已安装服务端 MOD（%s）：" % mdir)
            show_mods()
            warns = pluginmgr.analyze_mod_conflicts(server_dir)
            if warns:
                print("\nMOD 检查发现：")
                for w in warns:
                    print("  ! " + w)
            else:
                print("\nMOD 检查：未发现重名 / 缺失前置 / 损坏 JAR 等明显问题。")
        elif sel == "2":
            row = pick_mod("输入要启用 / 停用的 MOD 序号或文件名（0 返回）")
            if not row:
                continue
            try:
                if row.get("enabled"):
                    nm = pluginmgr.disable_mod(server_dir, row["filename"])
                    print("[完成] 已停用：%s（%s）" % (row.get("name"), nm))
                else:
                    nm = pluginmgr.enable_mod(server_dir, row["filename"])
                    print("[完成] 已启用：%s（%s）" % (row.get("name"), nm))
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "3":
            row = pick_mod("输入要删除的 MOD 序号或文件名（0 返回）")
            if not row:
                continue
            if not ask_yes("确定删除 MOD「%s」（%s）？" % (row.get("name"), row.get("filename")), False):
                print("已取消。")
                continue
            try:
                print("[完成] 已删除 MOD 文件：%s" % pluginmgr.delete_mod(server_dir, row["filename"]))
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "4":
            p = ask("输入本地 MOD JAR 路径（可直接把文件拖进窗口）", "").strip().strip('"').strip("'")
            if not p:
                continue
            try:
                res = pluginmgr.install_server_mod_jar(server_dir, p, overwrite=True)
                print("[完成] 已安装 MOD：%s v%s（%s → %s）" % (
                    res.get("name"), res.get("version") or "?", res.get("loader") or "MOD", res.get("filename")))
                if res.get("replaced"):
                    print("       已替换旧版本文件：" + "、".join(res["replaced"]))
            except Exception as e:
                print("[失败] " + friendly_error(e))
        elif sel == "5":
            query = ask("MOD 关键词（英文更准确，留空=浏览热门）", "").strip()
            print("混合服加载器： [1] 自动（Forge / NeoForge / Fabric） [2] Forge [3] NeoForge [4] Fabric")
            print("  1.19+ 可用版本：1.19.2 / 1.19.4 / 1.20.1 / 1.20.2（Mohist Forge）、1.19.3 / 1.20.4（Arclight Forge）、1.20.6（Cardboard Fabric）、1.21.1（Youer NeoForge）")
            lsel = ask("选择加载器", "1").strip()
            loader = {"2": "forge", "3": "neoforge", "4": "fabric"}.get(lsel, "")
            gv_in = ask("游戏版本（如 1.21.1 / 1.20.6 / 1.20.4 / 1.20.2 / 1.20.1 / 1.19.4 / 1.19.3 / 1.19.2，留空或 全部=不限）", "").strip()
            gv = "" if gv_in.lower() in ("", "全部", "all", "*") else gv_in
            print("排序： [1] 相关度 [2] 下载量 [3] 最近更新")
            sort_sel = ask("选择排序", "2").strip()
            index = {"1": "relevance", "2": "downloads", "3": "updated"}.get(sort_sel, "downloads")
            print("\n正在搜索 Modrinth 服务端 MOD…")
            try:
                hits = pluginmgr.search_server_mods(query, gv, loader, 15, index)
            except Exception as e:
                print("[失败] " + friendly_error(e))
                continue
            if not hits:
                print("没有搜索到 MOD，请换关键词或把游戏版本改为「全部」。")
                continue
            for i, h in enumerate(hits, 1):
                print("  [%d] %s  ·  下载量 %s  ·  /%s" % (
                    i, h.get("title"), pluginmgr._fmt_downloads(h.get("downloads")), h.get("slug")))
                if h.get("description"):
                    print("       " + str(h.get("description"))[:120])
            ps = ask("输入序号选择 MOD（0 返回）", "0").strip()
            try:
                pidx = int(ps)
            except Exception:
                pidx = 0
            if not (1 <= pidx <= len(hits)):
                continue
            hit = hits[pidx - 1]
            print("\n正在获取「%s」的可用版本…" % hit.get("title"))
            try:
                versions = pluginmgr.get_server_mod_versions(str(hit.get("project_id") or hit.get("slug") or ""), gv, loader)
            except Exception as e:
                print("[失败] " + friendly_error(e))
                continue
            if not versions:
                print("当前筛选条件下没有兼容的 Forge / NeoForge / Fabric 版本，可把游戏版本改为「全部」再试。")
                continue
            for i, v in enumerate(versions[:25], 1):
                f = pluginmgr.pick_server_mod_file(v) or {}
                print("  [%d] %s  ·  %s  ·  %s  ·  %s  ·  %s" % (
                    i, v.get("version_number") or v.get("name"), v.get("version_type") or "-",
                    "/".join([x for x in (v.get("loaders") or []) if x in pluginmgr.SERVER_MOD_LOADERS]) or "-",
                    pluginmgr._fmt_size(f.get("size")), str(v.get("date_published") or "")[:10]))
                print("       文件：%s" % (f.get("filename") or "-"))
            vs = ask("输入序号选择要下载的版本（0 返回）", "0").strip()
            try:
                vidx = int(vs)
            except Exception:
                vidx = 0
            if not (1 <= vidx <= len(versions[:25])):
                continue
            v = versions[vidx - 1]
            f = pluginmgr.pick_server_mod_file(v)
            if not f or not f.get("url"):
                print("该版本没有可下载的 MOD JAR 文件。")
                continue
            print("\n即将下载：%s  →  %s" % (f.get("filename"), mdir))
            if not ask_yes("确认下载并安装该 MOD？", True):
                print("已取消。")
                continue
            last_pct = [-1]

            def on_prog(pct: float, text: str) -> None:
                ipct = int(max(0.0, min(100.0, float(pct))))
                if ipct != last_pct[0]:
                    last_pct[0] = ipct
                    print("\r下载进度：%3d%%  %s" % (ipct, str(text)[:60]), end="", flush=True)

            try:
                res = pluginmgr.download_server_mod(
                    server_dir, str(f["url"]), str(f.get("filename") or "mod.jar"),
                    sha512=str(f.get("sha512") or ""),
                    version_label=str(v.get("version_number") or v.get("name") or ""),
                    progress_cb=on_prog, log_cb=lambda line: None)
                print()
                print("[完成] 已安装 MOD：%s v%s（%s）· 重启服务端后生效" % (
                    res.get("name"), res.get("version") or "", res.get("loader") or ""))
            except Exception as e:
                print()
                print("[失败] " + friendly_error(e))


def cli_main() -> int:
    args = [a.lower() for a in sys.argv[1:]]
    if "--selftest" in args:
        return cli_selftest()
    if "-h" in args or "--help" in args:
        print("用法：python PythonMC全能下载器_命令行版.py")
        print("      python PythonMC全能下载器_命令行版.py --selftest")
        print("说明：支持并发下载多个文件、一次下载多个 MOD、启动已下载的 Minecraft。")
        return 0
    try:
        sys.stdout.reconfigure(line_buffering=True)  # type: ignore[attr-defined]
    except Exception:
        pass
    ui = CliUI()
    base = cli_load_base()
    cli_banner()
    print(f"保存根目录：{base}")
    try:
        while True:
            print("\n主菜单：")
            print("  [1] 下载 Minecraft（多线程并发下载客户端 / 依赖库 / 资源 / 服务端）")
            print("  [2] 下载 Java（Eclipse Temurin JDK，自动解压）")
            print("  [3] 下载 MOD（Modrinth，支持一次多选并发下载 + 自动前置）")
            print("  [4] 启动已下载的 Minecraft 游戏（离线模式）")
            print("  [5] 修改保存目录")
            print("  [6] 下载整合包（Modrinth .mrpack）")
            print("  [7] 删除已安装的 Minecraft 版本")
            print("  [8] 服务器插件管理（内置插件 / 启停 / 删除 / 在线下载）")
            print("  [9] 服务端 MOD 管理（混合服 Mohist / Arclight / Youer / Cardboard · 启停 / 删除 / 在线下载）")
            print("  [0] 退出")
            try:
                sel = input("请输入序号 [0-9]: ").strip()
            except EOFError:
                print()
                break
            if sel == "1":
                cli_mc(ui, base / "Minecraft" / ".minecraft", base / "Java")
            elif sel == "2":
                cli_java(ui, base / "Java")
            elif sel == "3":
                cli_mod(ui, base / "Mods")
            elif sel == "4":
                cli_launch_menu(base)
            elif sel == "5":
                base = cli_set_base(base)
            elif sel == "6":
                cli_modpack(ui, base / "整合包")
            elif sel == "7":
                cli_delete_version(base)
            elif sel == "8":
                cli_plugins(base)
            elif sel == "9":
                cli_server_mods(base)
            elif sel == "0":
                break
            else:
                print("输入无效，请输入 0-9。")
    except KeyboardInterrupt:
        print("\n已中断，退出。")
    except EOFError:
        print("\n输入结束，退出。")
    print("再见。")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(cli_main())
    except KeyboardInterrupt:
        print("\n已取消。")
        sys.exit(130)