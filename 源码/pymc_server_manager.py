# -*- coding: utf-8 -*-
"""PythonMC 全能下载器 v1.8.8.0 Minecraft 联机服务端管理。

支持在启动器里选择服务端类型与 Minecraft 版本，一键下载/安装/开服：
  * 原版 Vanilla   —— Mojang 官方 server.jar
  * Paper          —— PaperMC 高性能插件服务端（Fill API v3）
  * 混合服 Hybrid  —— 插件 + MOD 同服运行（Mohist / Arclight / Youer / Cardboard）
  * Fabric         —— Fabric 官方安装器 + fabric-server-launch.jar 模组服务端
  * Forge          —— Forge 官方安装器（--installServer）模组服务端

服务端在后台运行，输出写入 logs/pythonmc_server.log，并可通过回调送到启动器日志窗口。
首次开服会自动写入 eula.txt（eula=true）与 server.properties（端口、人数、正版验证、MOTD 等）。
"""

from __future__ import annotations

import collections
import hashlib
import json
import os
import platform
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path
from typing import Any, Callable, Deque, Dict, List, Optional, Tuple

UA = "PythonMC-Downloader/1.8.8.0 (local desktop app)"

try:  # 可选加速插件，与主程序保持一致
    import requests  # type: ignore
except Exception:  # pragma: no cover
    requests = None  # type: ignore

SERVER_KINDS: List[Dict[str, str]] = [
    {"key": "vanilla", "label": "原版 Vanilla", "desc": "Mojang 官方服务端 · 最稳定 · 适合原版生存与创造联机"},
    {"key": "paper", "label": "Paper 插件服务端", "desc": "高性能 · 支持 Bukkit / Spigot / Paper 插件 · 适合多人服务器"},
    {"key": "hybrid", "label": "混合服（插件 + MOD）", "desc": "同一个服务端同时加载插件和 MOD；1.20.6 使用 Cardboard（Fabric + Bukkit 插件桥），其余版本使用 Mohist / Arclight（Forge）、Youer（NeoForge）"},
    {"key": "fabric", "label": "Fabric 模组服务端", "desc": "Fabric 官方安装器 · 支持 Fabric 模组 · 可与朋友共用 MOD"},
    {"key": "forge", "label": "Forge 模组服务端", "desc": "Forge 官方安装器 · 适合大型模组整合包（首次安装较慢）"},
]
SERVER_KIND_BY_KEY: Dict[str, Dict[str, str]] = {x["key"]: x for x in SERVER_KINDS}
SERVER_KIND_BY_LABEL: Dict[str, Dict[str, str]] = {x["label"]: x for x in SERVER_KINDS}

OFFICIAL_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
MIRROR_MANIFEST = "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"
PAPER_VERSION_URL = "https://fill.papermc.io/v3/projects/paper/versions/{mc}"
PAPER_BUILD_URL = "https://fill.papermc.io/v3/projects/paper/versions/{mc}/builds/latest"
FABRIC_LOADER_URL = "https://meta.fabricmc.net/v2/versions/loader/{mc}"
FABRIC_INSTALLER_URL = "https://meta.fabricmc.net/v2/versions/installer"
FORGE_PROMO_URL = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"
FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/{mc}-{ver}/forge-{mc}-{ver}-installer.jar"
MOHIST_BUILDS_API = "https://api.mohistmc.com/project/{project}/{mc}/builds"
MOHIST_DOWNLOAD_URL = "https://api.mohistmc.com/project/{project}/{mc}/builds/{build}/download"
ARCLIGHT_RELEASES_API = "https://api.github.com/repos/IzzelAliz/Arclight/releases?per_page=100"
ARCLIGHT_FALLBACK_BY_VERSION: Dict[str, Dict[str, Any]] = {
    "1.19.3": {"tag": "GreatHorn", "version": "1.0.3", "filename": "arclight-forge-1.19.3-1.0.3.jar", "size": 5516637},
    "1.20.4": {"tag": "Whisper", "version": "1.0.4", "filename": "arclight-forge-1.20.4-1.0.4-80ec5df.jar", "size": 6284705},
}
# Minecraft 1.20.6 使用 Fabric 服务端 + Cardboard（Bukkit/Spigot/Paper 插件桥）+ iCommon + Fabric API。
# 版本固定为与 Cardboard 1.20.6-1 同日期发布、已实测通过的组合，文件均带 Modrinth SHA-512 校验。
CARD_1206_BUILD = "1.20.6-1"
CARD_1206_COMPONENTS: List[Dict[str, Any]] = [
    {
        "name": "Cardboard",
        "url": "https://cdn.modrinth.com/data/MLYQ9VGP/versions/xQx43YGK/Cardboard-1.20.6.jar",
        "filename": "Cardboard-1.20.6.jar",
        "size": 4797421,
        "sha512": "24de9276ba2f5cb08cc0f60111bdf3b2858a70914330156374ea7d582d894469a0ceffb279f12b9399acde730140550095948bad98a6a9d222b372cd9c5244f1",
        "label": "Cardboard 混合核心",
    },
    {
        "name": "iCommon",
        "url": "https://cdn.modrinth.com/data/SVKv1SZo/versions/QfjOYPl1/iCommon-Fabric-bundle.jar",
        "filename": "iCommon-Fabric-bundle.jar",
        "size": 631535,
        "sha512": "75a0941690630fb0d28b6bd2505026bae59e899615f721cdf04869769b6d136190278e10327d87e99d5d2e9235a2e5d9727a092bc5548c14bc30d369f8b29c73",
        "label": "iCommon 依赖库",
    },
    {
        "name": "Fabric API",
        "url": "https://cdn.modrinth.com/data/P7dR8mSH/versions/ocg4hG3t/fabric-api-0.100.8%2B1.20.6.jar",
        "filename": "fabric-api-0.100.8+1.20.6.jar",
        "size": 2249380,
        "sha512": "414f19f903a093c39006e1919a81bea43c3b6728b88e358dc2611ab44b8087e25abc504c66926f245342fa2a245c07462ed62897f15d6c84006b7acf6214ca46",
        "label": "Fabric API",
    },
]
CARD_1206_FIX_JAR = "pymc-cardboard-fix-1.20.6.jar"
HYBRID_CORE_BY_VERSION: Dict[str, Dict[str, str]] = {
    "1.21.1": {"provider": "mohistmc", "project": "youer", "loader": "neoforge", "core_name": "Youer", "loader_name": "NeoForge"},
    "1.20.6": {"provider": "cardboard", "project": "cardboard", "loader": "fabric", "core_name": "Cardboard", "loader_name": "Fabric"},
    "1.20.4": {"provider": "arclight", "project": "arclight", "loader": "forge", "core_name": "Arclight", "loader_name": "Forge"},
    "1.20.2": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.20.1": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.19.4": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.19.3": {"provider": "arclight", "project": "arclight", "loader": "forge", "core_name": "Arclight", "loader_name": "Forge"},
    "1.19.2": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.18.2": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.16.5": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
    "1.12.2": {"provider": "mohistmc", "project": "mohist", "loader": "forge", "core_name": "Mohist", "loader_name": "Forge"},
}
HYBRID_119_PLUS_DESC = "1.21.1（Youer · NeoForge）、1.20.6（Cardboard · Fabric）、1.20.4 / 1.19.3（Arclight · Forge）、1.20.2 / 1.20.1 / 1.19.4 / 1.19.2（Mohist · Forge）"
HYBRID_SUPPORTED_DESC = HYBRID_119_PLUS_DESC + "；旧版本：1.18.2 / 1.16.5 / 1.12.2（Mohist · Forge）"
META_FILENAME = "pymc_server.json"
DEFAULT_SERVER_PORT = 25565


class ServerError(Exception):
    """可直接展示给用户的服务端错误。"""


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


def _decode(data: bytes, fallback: str = "utf-8") -> str:
    if not data:
        return ""
    for enc in (fallback, "utf-8", "gbk", "cp936"):
        try:
            text = data.decode(enc)
            if enc == "utf-8" or fallback == "utf-8":
                return text
        except Exception:
            continue
    return data.decode("utf-8", errors="ignore")


def _http_get_bytes(url: str, timeout: int = 25, headers: Optional[Dict[str, str]] = None) -> bytes:
    hdrs = {"User-Agent": UA}
    if headers:
        hdrs.update(headers)
    if requests is not None:
        try:
            r = requests.get(url, headers=hdrs, timeout=timeout)
            if r.status_code >= 400:
                raise ServerError("服务器返回 HTTP %s：%s" % (r.status_code, url))
            return r.content
        except ServerError:
            raise
        except Exception as e:
            msg = str(e).upper()
            if not ("SSL" in msg or "CERTIFICATE" in msg or "TLS" in msg):
                raise ServerError("网络请求失败：%s（%s）" % (e, url))
    req = urllib.request.Request(url, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.read()
    except Exception as e:
        raise ServerError("网络请求失败：%s（%s）" % (e, url))


def _http_get_json(url: str, timeout: int = 25) -> Any:
    raw = _http_get_bytes(url, timeout=timeout)
    try:
        return json.loads(raw.decode("utf-8"))
    except Exception as e:
        raise ServerError("服务器返回的数据无法解析（%s）：%s" % (e, url))


def fetch_manifest_entries() -> List[Dict[str, Any]]:
    last_err: Optional[BaseException] = None
    for url in (OFFICIAL_MANIFEST, MIRROR_MANIFEST):
        try:
            data = _http_get_json(url)
            versions = data.get("versions") if isinstance(data, dict) else None
            if isinstance(versions, list):
                out = []
                for v in versions:
                    if isinstance(v, dict) and v.get("id") and v.get("url"):
                        out.append({"id": str(v["id"]), "type": str(v.get("type") or ""),
                                    "url": str(v["url"]), "time": str(v.get("releaseTime") or "")})
                if out:
                    return out
        except Exception as e:
            last_err = e
    raise ServerError("无法获取 Minecraft 版本列表：%s" % (last_err or "网络不可用"))


def fetch_version_json(mc_version: str) -> Dict[str, Any]:
    for v in fetch_manifest_entries():
        if v["id"] == str(mc_version):
            try:
                data = _http_get_json(v["url"], timeout=25)
                if isinstance(data, dict):
                    return data
            except Exception as e:
                raise ServerError("获取 Minecraft %s 版本信息失败：%s" % (mc_version, e))
    raise ServerError("Minecraft 版本列表里没有版本 %s" % mc_version)


def required_java_for_version(mc_version: str, version_json: Optional[Dict[str, Any]] = None) -> int:
    vj = version_json
    if vj is None:
        try:
            vj = fetch_version_json(mc_version)
        except Exception:
            vj = {}
    jv = vj.get("javaVersion") if isinstance(vj, dict) else None
    if isinstance(jv, dict) and jv.get("majorVersion"):
        try:
            return int(jv["majorVersion"])
        except Exception:
            pass
    # 按版本号粗略估计
    m = re.match(r"^1\.(\d+)(?:\.(\d+))?", str(mc_version))
    try:
        if m:
            minor = int(m.group(1))
            patch = int(m.group(2) or 0)
            if minor <= 16:
                return 8
            if minor <= 19:
                return 17
            if minor == 20 and patch <= 4:
                return 17
            return 21
        major = int(str(mc_version).split(".")[0])
        if major >= 26:
            return 21
    except Exception:
        pass
    return 8


def hybrid_core_info(mc_version: str) -> Optional[Dict[str, str]]:
    """返回混合服核心信息（Mohist / Youer / Arclight / Cardboard），该版本暂不支持时返回 None。"""
    key = str(mc_version or "").strip()
    info = HYBRID_CORE_BY_VERSION.get(key)
    return dict(info) if info else None


def hybrid_unsupported_message(mc_version: str) -> str:
    return ("混合服（插件 + MOD）目前没有 Minecraft %s 可用的混合核心。\n"
            "已支持的版本：%s。\n"
            "1.19 以上目前可用混合核心的版本：1.19.2 / 1.19.3 / 1.19.4 / 1.20.1 / 1.20.2 / 1.20.4 / 1.20.6 / 1.21.1"
            "（1.20.6 使用 Cardboard，加载 Fabric MOD + Bukkit 插件；1.19、1.19.1、1.20、1.20.3、1.20.5、1.21 及以上暂无稳定混合核心）。\n"
            "请把「Minecraft 版本」改成上面任一版本后重试；如果只想继续使用 Minecraft %s 的插件，请选择「Paper 插件服务端」。"
            % (mc_version or "?", HYBRID_SUPPORTED_DESC, mc_version or "?"))


def _resolve_arclight_release(mc_version: str, loader: str = "forge") -> Dict[str, Any]:
    """从 Arclight GitHub Releases 选取指定 Minecraft 版本的最新稳定构建（跳过 SNAPSHOT）。"""
    prefix = "arclight-%s-%s-" % (loader, mc_version)
    try:
        rels = _http_get_json(ARCLIGHT_RELEASES_API, timeout=25)
        if isinstance(rels, list):
            for rel in rels:
                if not isinstance(rel, dict):
                    continue
                tag = str(rel.get("tag_name") or "")
                candidates: List[Tuple[str, str, int]] = []
                for a in rel.get("assets") or []:
                    if not isinstance(a, dict):
                        continue
                    name = str(a.get("name") or "")
                    url = str(a.get("browser_download_url") or "")
                    if (url and name.startswith(prefix) and name.endswith(".jar")
                            and "SNAPSHOT" not in name.upper()):
                        try:
                            size = int(a.get("size") or 0)
                        except Exception:
                            size = 0
                        candidates.append((name, url, size))
                if candidates:
                    candidates.sort(key=lambda x: x[0])
                    name, url, size = candidates[-1]
                    raw_ver = name[len(prefix):-4]
                    return {"url": url, "filename": name, "version": raw_ver,
                            "tag": tag, "size": size, "core_version": raw_ver.split("-")[0]}
    except Exception:
        pass
    fb = ARCLIGHT_FALLBACK_BY_VERSION.get(str(mc_version))
    if fb:
        url = "https://github.com/IzzelAliz/Arclight/releases/download/%s/%s/%s" % (
            fb["tag"], fb["version"], fb["filename"])
        return {"url": url, "filename": fb["filename"], "version": fb["version"],
                "tag": fb["tag"], "size": int(fb.get("size") or 0), "core_version": fb["version"]}
    raise ServerError("无法获取 Arclight Minecraft %s 的下载地址，请检查网络后重试。" % mc_version)


def _resolve_hybrid_download_url(api_url: str) -> str:
    """解析 MohistMC 下载跳转地址，并优先改用可达的 www 主机，避免部分网络下裸域 TLS 握手失败。"""
    loc = ""
    try:
        if requests is not None:
            r = requests.head(api_url, headers={"User-Agent": UA}, timeout=20, allow_redirects=False)
            loc = str(r.headers.get("Location") or r.headers.get("location") or "")
        else:
            class _NoRedirect(urllib.request.HTTPRedirectHandler):
                def redirect_request(self, req, fp, code, msg, headers, newurl):
                    return None
            opener = urllib.request.build_opener(_NoRedirect)
            try:
                opener.open(urllib.request.Request(api_url, headers={"User-Agent": UA}), timeout=20)
            except urllib.error.HTTPError as he:
                loc = str(he.headers.get("Location") or "")
    except Exception:
        loc = ""
    if not loc:
        return api_url
    full = urllib.parse.urljoin(api_url, loc)
    if "://mohistmc.com/" in full:
        full = full.replace("://mohistmc.com/", "://www.mohistmc.com/", 1)
    return full


def _pick_hybrid_build(builds: Any) -> Optional[Dict[str, Any]]:
    if not isinstance(builds, list) or not builds:
        return None
    items = [b for b in builds if isinstance(b, dict) and b.get("id") is not None]
    if not items:
        return None
    def _key(b: Dict[str, Any]) -> Tuple[str, int]:
        try:
            bid = int(b.get("id") or 0)
        except Exception:
            bid = 0
        return (str(b.get("build_date") or ""), bid)
    items.sort(key=_key, reverse=True)
    return items[0]


def _hybrid_loader_version(build: Dict[str, Any], loader: str) -> str:
    ld = build.get("loader") if isinstance(build.get("loader"), dict) else {}
    if ld:
        for k in (loader, "%s_version" % loader, "forge_version", "neoforge_version"):
            v = ld.get(k)
            if v:
                return str(v)
    return ""


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(str(path), "rb") as f:
        while True:
            b = f.read(256 * 1024)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def _sha512_file(path: Path) -> str:
    h = hashlib.sha512()
    with open(str(path), "rb") as f:
        while True:
            b = f.read(256 * 1024)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def _find_cardboard_fix_jar() -> Optional[Path]:
    """定位随启动器/完整压缩包附带的 Cardboard 1.20.6 Adventure 兼容补丁 MOD。"""
    roots: List[Path] = []
    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        roots.append(Path(str(meipass)))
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
    for root in roots:
        for cand in (root / "assets" / "cardboard_fix" / CARD_1206_FIX_JAR,
                     root / "cardboard_fix" / CARD_1206_FIX_JAR):
            try:
                if cand.is_file():
                    return cand
            except Exception:
                continue
    return None


def _download_file(url: str, dest: Path, sha256: Optional[str] = None,
                   on_bytes: Optional[Callable[[int, int], Any]] = None,
                   timeout: int = 30, sha512: Optional[str] = None) -> int:
    """下载到 dest（先写 .part 再替换），支持 SHA-256 / SHA-512 校验，返回字节数。"""
    dest = Path(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    if (sha256 or sha512) and dest.is_file():
        try:
            ok = True
            if sha256 and _sha256_file(dest).lower() != str(sha256).lower():
                ok = False
            if sha512 and _sha512_file(dest).lower() != str(sha512).lower():
                ok = False
            if ok:
                if on_bytes:
                    on_bytes(dest.stat().st_size, dest.stat().st_size)
                return dest.stat().st_size
        except Exception:
            pass
    part = dest.with_name(dest.name + ".part")
    hdrs = {"User-Agent": UA}
    _raw_on_bytes = on_bytes
    _report_state = [0.0, -1.0]

    def _report(done_bytes: int, total_bytes: int) -> None:
        if _raw_on_bytes is None:
            return
        now = time.time()
        pct = (done_bytes * 100.0 / total_bytes) if total_bytes else 0.0
        if (done_bytes >= total_bytes and total_bytes > 0) or _report_state[1] < 0 \
                or pct - _report_state[1] >= 1.0 or now - _report_state[0] >= 0.25:
            _report_state[0] = now
            _report_state[1] = pct
            _raw_on_bytes(done_bytes, total_bytes)

    on_bytes = _report
    try:
        use_urllib = requests is None
        r = None
        if not use_urllib:
            try:
                r = requests.get(url, headers=hdrs, stream=True, timeout=(15, timeout))
            except Exception as req_err:
                msg = str(req_err).upper()
                if "SSL" in msg or "CERTIFICATE" in msg or "TLS" in msg:
                    use_urllib = True
                    r = None
                else:
                    raise
            if r is not None:
                if r.status_code >= 400:
                    raise ServerError("下载失败：HTTP %s（%s）" % (r.status_code, url))
                total = int(r.headers.get("Content-Length") or 0)
                done = 0
                with open(str(part), "wb") as f:
                    for chunk in r.iter_content(128 * 1024):
                        if not chunk:
                            continue
                        f.write(chunk)
                        done += len(chunk)
                        if on_bytes:
                            on_bytes(done, total)
                r.close()
        if use_urllib:
            req = urllib.request.Request(url, headers=hdrs)
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                total = int(resp.headers.get("Content-Length") or 0)
                done = 0
                with open(str(part), "wb") as f:
                    while True:
                        chunk = resp.read(128 * 1024)
                        if not chunk:
                            break
                        f.write(chunk)
                        done += len(chunk)
                        if on_bytes:
                            on_bytes(done, total)
    except ServerError:
        try:
            part.unlink()
        except Exception:
            pass
        raise
    except Exception as e:
        try:
            part.unlink()
        except Exception:
            pass
        raise ServerError("下载失败：%s（%s）" % (e, url))
    if sha256:
        got = _sha256_file(part).lower()
        if got != str(sha256).lower():
            try:
                part.unlink()
            except Exception:
                pass
            raise ServerError("下载文件校验失败（SHA-256 不匹配），请重试：%s" % url)
    if sha512:
        got = _sha512_file(part).lower()
        if got != str(sha512).lower():
            try:
                part.unlink()
            except Exception:
                pass
            raise ServerError("下载文件校验失败（SHA-512 不匹配），请重试：%s" % url)
    try:
        if dest.exists():
            dest.unlink()
    except Exception:
        pass
    os.replace(str(part), str(dest))
    return dest.stat().st_size


def _run_java(java_exe: str, args: List[str], cwd: Path, log_cb: Optional[Callable[[str], Any]] = None,
              timeout: Optional[int] = None) -> Tuple[int, str]:
    """运行 Java 安装器并实时转发输出，返回 (returncode, 尾部文本)。"""
    cmd = [str(java_exe)] + [str(a) for a in args]
    _log_cb(log_cb, "运行：" + " ".join(cmd))
    kwargs: Dict[str, Any] = {"cwd": str(cwd), "stdin": subprocess.DEVNULL,
                              "stdout": subprocess.PIPE, "stderr": subprocess.STDOUT}
    if os.name == "nt":
        kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    try:
        proc = subprocess.Popen(cmd, **kwargs)
    except Exception as e:
        raise ServerError("无法启动 Java 安装器：%s（%s）" % (e, java_exe))
    tail: Deque[str] = collections.deque(maxlen=40)

    def reader() -> None:
        try:
            out = proc.stdout
            if out is None:
                return
            while True:
                raw = out.readline()
                if not raw:
                    break
                line = _decode(raw).rstrip("\r\n")
                if not line:
                    continue
                tail.append(line)
                _log_cb(log_cb, line)
        except Exception:
            pass
        finally:
            try:
                if proc.stdout:
                    proc.stdout.close()
            except Exception:
                pass

    t = threading.Thread(target=reader, name="pymc-server-installer-reader", daemon=True)
    t.start()
    try:
        rc = proc.wait(timeout=timeout)
    except subprocess.TimeoutExpired:
        try:
            proc.kill()
        except Exception:
            pass
        t.join(timeout=2)
        raise ServerError("服务端安装器运行超时，请检查网络后重试。")
    t.join(timeout=3)
    return int(rc), "\n".join(tail)


def _choose_java(java_exe: Optional[str], required_major: int) -> str:
    if java_exe and Path(str(java_exe)).is_file():
        return str(java_exe)
    # 尝试从常见环境查找
    candidates: List[str] = []
    for env_name in ("JAVA_HOME",):
        jh = os.environ.get(env_name)
        if jh:
            candidates.append(str(Path(jh) / "bin" / ("java.exe" if os.name == "nt" else "java")))
    which = shutil.which("java.exe") or shutil.which("java")
    if which:
        candidates.append(which)
    for c in candidates:
        if c and Path(c).is_file():
            return c
    raise ServerError("需要 Java %s 才能安装该服务端，但启动器里没有选择可用的 Java。请先在「Java 下载」页下载 Java %s，或在上方选择 Java。" % (required_major, required_major))


def _write_meta(server_dir: Path, meta: Dict[str, Any]) -> None:
    try:
        (server_dir / META_FILENAME).write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
    except Exception:
        pass


def read_server_meta(server_dir: Any) -> Dict[str, Any]:
    try:
        p = Path(str(server_dir)) / META_FILENAME
        if p.is_file():
            data = json.loads(p.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
    except Exception:
        pass
    return {}


def _remove_old_install(server_dir: Path, kind: str, mc: str) -> None:
    """切换类型时移除旧的主启动文件，避免误启动旧服务端。"""
    for name in ("server.jar", "fabric-server-launch.jar", "fabric-server-launcher.properties",
                 "fabric-installer.jar", "forge-installer.jar", "run.bat", "run.sh",
                 "user_jvm_args.txt", "user_jvm_args.bat"):
        try:
            p = server_dir / name
            if p.is_file():
                p.unlink()
        except Exception:
            pass


def install_server(kind: str, mc_version: str, server_dir: Any, java_exe: Optional[str] = None,
                   progress_cb: Optional[Callable[[float, str], Any]] = None,
                   log_cb: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    """下载并安装所选服务端，返回元数据字典（含 required_java / launch）。"""
    kind = str(kind or "vanilla").lower()
    mc_version = str(mc_version or "").strip()
    if kind not in SERVER_KIND_BY_KEY:
        raise ServerError("不支持的服务端类型：%s" % kind)
    if not mc_version:
        raise ServerError("请选择 Minecraft 版本。")
    server_dir = Path(str(server_dir)).expanduser()
    server_dir.mkdir(parents=True, exist_ok=True)
    info = SERVER_KIND_BY_KEY[kind]
    label = info["label"]
    _log_cb(log_cb, "开始安装 %s · Minecraft %s" % (label, mc_version))
    _remove_old_install(server_dir, kind, mc_version)

    if kind == "vanilla":
        _progress_cb(progress_cb, 2, "正在获取 Minecraft 版本信息…")
        vj = fetch_version_json(mc_version)
        required_java = required_java_for_version(mc_version, vj)
        downloads = vj.get("downloads") if isinstance(vj, dict) else None
        srv = downloads.get("server") if isinstance(downloads, dict) else None
        if not isinstance(srv, dict) or not srv.get("url"):
            raise ServerError("Minecraft %s 没有官方服务端（该版本可能太旧或没有 server.jar），请换其他版本或选择 Paper / Fabric。" % mc_version)
        _log_cb(log_cb, "下载官方服务端 server.jar（约 %s）…" % _fmt_size(srv.get("size")))
        last = [0]

        def on_bytes(done: int, total: int) -> None:
            now = time.time()
            if now - last[0] < 0.15 and done != total:
                return
            last[0] = now
            tot = total or int(srv.get("size") or 0)
            pct = (done * 88.0 / tot + 5) if tot else 20.0
            _progress_cb(progress_cb, min(94.0, pct), "下载服务端 %s / %s" % (_fmt_size(done), _fmt_size(tot) if tot else "未知"))

        _download_file(str(srv["url"]), server_dir / "server.jar",
                       sha256=str(srv.get("sha256") or "") or None, on_bytes=on_bytes)
        meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                "launch": {"mode": "jar", "jar": "server.jar"}, "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
    elif kind == "paper":
        _progress_cb(progress_cb, 2, "正在查询 Paper 版本与构建号…")
        ver_info = _http_get_json(PAPER_VERSION_URL.format(mc=mc_version))
        required_java = 21
        try:
            required_java = int(ver_info.get("version", {}).get("java", {}).get("version", {}).get("minimum") or 21)
        except Exception:
            required_java = required_java_for_version(mc_version)
        try:
            build = _http_get_json(PAPER_BUILD_URL.format(mc=mc_version))
        except ServerError as e:
            raise ServerError("Paper 没有 Minecraft %s 的服务端，或查询失败：%s" % (mc_version, e))
        dl = (build.get("downloads") or {}).get("server:default") if isinstance(build, dict) else None
        if not isinstance(dl, dict) or not dl.get("url"):
            raise ServerError("Paper 返回的下载信息不完整，无法下载服务端。")
        _log_cb(log_cb, "Paper 构建 #%s：%s（约 %s）" % (build.get("id"), dl.get("name"), _fmt_size(dl.get("size"))))
        last = [0]

        def on_bytes(done: int, total: int) -> None:
            now = time.time()
            if now - last[0] < 0.15 and done != total:
                return
            last[0] = now
            tot = total or int(dl.get("size") or 0)
            pct = (done * 88.0 / tot + 5) if tot else 20.0
            _progress_cb(progress_cb, min(94.0, pct), "下载 Paper %s / %s" % (_fmt_size(done), _fmt_size(tot) if tot else "未知"))

        sha = ((dl.get("checksums") or {}).get("sha256")) if isinstance(dl.get("checksums"), dict) else None
        _download_file(str(dl["url"]), server_dir / "server.jar", sha256=sha, on_bytes=on_bytes)
        meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                "paper_build": build.get("id"), "launch": {"mode": "jar", "jar": "server.jar"},
                "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
    elif kind == "hybrid":
        core = hybrid_core_info(mc_version)
        if not core:
            raise ServerError(hybrid_unsupported_message(mc_version))
        _progress_cb(progress_cb, 2, "正在查询 %s 混合核心版本…" % core["core_name"])
        vj = None
        try:
            vj = fetch_version_json(mc_version)
        except Exception:
            vj = None
        required_java = required_java_for_version(mc_version, vj)
        last = [0]

        def on_bytes(done: int, total: int) -> None:
            now = time.time()
            if now - last[0] < 0.15 and done != total:
                return
            last[0] = now
            pct = (done * 88.0 / total + 5) if total else 20.0
            _progress_cb(progress_cb, min(94.0, pct),
                         "下载 %s 混合核心 %s / %s" % (
                             core["core_name"], _fmt_size(done),
                             _fmt_size(total) if total else "未知"))

        if core.get("provider") == "cardboard":
            # 1.20.6：先按 Fabric 官方方式安装服务端与依赖库，再把 Cardboard 插件桥、
            # iCommon、Fabric API 和 Adventure 兼容补丁放进 mods/。
            def fabric_progress(pct: float, text: str) -> None:
                try:
                    _progress_cb(progress_cb, 4.0 + float(pct) * 0.5, text)
                except Exception:
                    _progress_cb(progress_cb, pct, text)

            _progress_cb(progress_cb, 4, "正在安装 Fabric 1.20.6 基础服务端…")
            _log_cb(log_cb, "Minecraft 1.20.6 混合服将使用 Fabric + Cardboard（Bukkit 插件桥），先安装 Fabric 服务端基础环境…")
            base_meta = install_server("fabric", mc_version, server_dir, java_exe=java_exe,
                                       progress_cb=fabric_progress, log_cb=log_cb)
            required_java = int(base_meta.get("required_java") or required_java or 21)
            mods_dir = server_dir / "mods"
            mods_dir.mkdir(parents=True, exist_ok=True)
            (server_dir / "plugins").mkdir(parents=True, exist_ok=True)
            for idx, comp in enumerate(CARD_1206_COMPONENTS):
                comp_name = str(comp.get("label") or comp.get("name") or "组件")
                _progress_cb(progress_cb, 55 + idx * 10, "下载 %s…" % comp_name)
                _log_cb(log_cb, "下载 %s（%s）…" % (comp_name, _fmt_size(comp.get("size"))))
                base_pct = 55.0 + idx * 10.0

                def on_comp_bytes(done: int, total: int, _base: float = base_pct,
                                  _comp: Dict[str, Any] = comp) -> None:
                    tot = total or int(_comp.get("size") or 0)
                    pct = _base + (done * 9.0 / tot if tot else 4.0)
                    _progress_cb(progress_cb, min(88.0, pct),
                                 "下载 %s %s / %s" % (
                                     str(_comp.get("label") or "组件"),
                                     _fmt_size(done),
                                     _fmt_size(tot) if tot else "未知"))

                try:
                    _download_file(str(comp["url"]), mods_dir / str(comp["filename"]),
                                   sha512=str(comp.get("sha512") or "") or None,
                                   on_bytes=on_comp_bytes, timeout=120)
                except ServerError as e:
                    raise ServerError("下载 Cardboard 1.20.6 混合服组件「%s」失败：%s" % (comp_name, e))
            fix_src = _find_cardboard_fix_jar()
            if fix_src is None:
                raise ServerError("缺少 Cardboard 1.20.6 兼容补丁 MOD：assets/cardboard_fix/%s。"
                                  "请重新下载完整启动器或完整压缩包后再安装 1.20.6 混合服。" % CARD_1206_FIX_JAR)
            try:
                shutil.copy2(str(fix_src), str(mods_dir / CARD_1206_FIX_JAR))
            except Exception as e:
                raise ServerError("写入 Cardboard 兼容补丁 MOD 失败：%s" % e)
            _progress_cb(progress_cb, 90, "Cardboard 混合服组件下载完成，正在补齐内置插件…")
            meta = {
                "kind": kind, "label": label, "mc_version": mc_version,
                "required_java": required_java,
                "hybrid_core": "cardboard", "hybrid_core_name": core["core_name"],
                "hybrid_loader": core["loader"], "hybrid_loader_name": core["loader_name"],
                "hybrid_mod_loader": "fabric", "hybrid_plugin_bridge": "cardboard",
                "hybrid_build": CARD_1206_BUILD,
                "loader_version": str(base_meta.get("fabric_loader") or ""),
                "hybrid_forge_version": "", "hybrid_neoforge_version": "",
                "launch": base_meta.get("launch") or {"mode": "jar", "jar": "fabric-server-launch.jar"},
                "installed_at": time.strftime("%Y-%m-%d %H:%M:%S"),
            }
            _log_cb(log_cb, "Cardboard 1.20.6 混合核心已就绪：mods/ 放 Fabric MOD（Cardboard 插件桥、iCommon、Fabric API 和兼容补丁已自动安装），"
                            "plugins/ 放 Bukkit 插件；首次开服 Cardboard 会自动下载 Paper API 与依赖库（约 1~3 分钟），之后直接启动")
        elif core.get("provider") == "arclight":
            try:
                ar = _resolve_arclight_release(mc_version, core["loader"])
            except ServerError as e:
                raise ServerError("查询 Arclight Minecraft %s 混合核心失败：%s\n请检查网络，或换一个支持的版本：%s"
                                  % (mc_version, e, HYBRID_119_PLUS_DESC))
            loader_ver = str(ar.get("version") or ar.get("core_version") or "")
            _log_cb(log_cb, "Arclight %s · %s %s · 下载混合核心（约 %s）…"
                    % (loader_ver, core["loader_name"], ar.get("core_version") or "", _fmt_size(ar.get("size"))))
            _progress_cb(progress_cb, 5, "下载 Arclight 混合核心…")
            try:
                _download_file(str(ar["url"]), server_dir / "server.jar", on_bytes=on_bytes, timeout=120)
            except ServerError as e:
                raise ServerError("下载 Arclight 混合核心失败：%s" % e)
            build_id = str(ar.get("core_version") or loader_ver)
            try:
                (server_dir / "plugins").mkdir(parents=True, exist_ok=True)
                (server_dir / "mods").mkdir(parents=True, exist_ok=True)
            except Exception:
                pass
            meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                    "hybrid_core": "arclight", "hybrid_core_name": core["core_name"],
                    "hybrid_loader": core["loader"], "hybrid_loader_name": core["loader_name"],
                    "hybrid_build": build_id, "loader_version": loader_ver,
                    "hybrid_forge_version": "", "hybrid_neoforge_version": "",
                    "hybrid_bootstrap": True,
                    "launch": {"mode": "jar", "jar": "server.jar"},
                    "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
            _log_cb(log_cb, "Arclight 混合核心已就绪（%s %s）；首次开服会自动下载 Forge 与依赖库（约 1~3 分钟），之后直接启动"
                    % (core["loader_name"], loader_ver))
        else:
            api_url = MOHIST_BUILDS_API.format(project=core["project"], mc=mc_version)
            try:
                builds = _http_get_json(api_url)
            except ServerError as e:
                raise ServerError("查询 %s Minecraft %s 混合核心失败：%s\n请检查网络，或换一个支持的版本：%s"
                                  % (core["core_name"], mc_version, e, HYBRID_SUPPORTED_DESC))
            build = _pick_hybrid_build(builds)
            if not build:
                raise ServerError("%s 暂时没有 Minecraft %s 的可用构建，请换一个支持的版本：%s"
                                  % (core["core_name"], mc_version, HYBRID_SUPPORTED_DESC))
            build_id = build.get("id")
            loader_ver = _hybrid_loader_version(build, core["loader"])
            sha = str(build.get("file_sha256") or "").strip() or None
            dl_api_url = MOHIST_DOWNLOAD_URL.format(project=core["project"], mc=mc_version, build=build_id)
            dl_url = _resolve_hybrid_download_url(dl_api_url)
            _log_cb(log_cb, "%s 构建 #%s · %s %s · 下载混合核心…"
                    % (core["core_name"], build_id, core["loader_name"], loader_ver or "?"))
            try:
                _download_file(dl_url, server_dir / "server.jar", sha256=sha, on_bytes=on_bytes, timeout=60)
            except ServerError:
                if dl_url == dl_api_url:
                    raise
                _download_file(dl_api_url, server_dir / "server.jar", sha256=sha, on_bytes=on_bytes, timeout=60)
            try:
                (server_dir / "plugins").mkdir(parents=True, exist_ok=True)
                (server_dir / "mods").mkdir(parents=True, exist_ok=True)
            except Exception:
                pass
            meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                    "hybrid_core": core["project"], "hybrid_core_name": core["core_name"],
                    "hybrid_loader": core["loader"], "hybrid_loader_name": core["loader_name"],
                    "hybrid_build": build_id, "loader_version": loader_ver,
                    "hybrid_forge_version": str((build.get("loader") or {}).get("forge_version") or ""),
                    "hybrid_neoforge_version": str((build.get("loader") or {}).get("neoforge_version") or ""),
                    "launch": {"mode": "jar", "jar": "server.jar"},
                    "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
            _log_cb(log_cb, "混合核心已就绪：%s %s（%s）+ 内置插件；plugins/ 与 mods/ 会同时加载"
                    % (core["core_name"], loader_ver or "", core["loader_name"]))
    elif kind == "fabric":
        _progress_cb(progress_cb, 2, "正在查询 Fabric Loader 版本…")
        vj = None
        try:
            vj = fetch_version_json(mc_version)
        except Exception:
            pass
        required_java = required_java_for_version(mc_version, vj)
        java_path = _choose_java(java_exe, required_java)
        loaders = _http_get_json(FABRIC_LOADER_URL.format(mc=mc_version))
        if not isinstance(loaders, list) or not loaders:
            raise ServerError("Fabric 没有 Minecraft %s 的 Loader，请换其他版本或选择原版 / Paper。" % mc_version)
        loader_ver = ""
        for item in loaders:
            if isinstance(item, dict) and isinstance(item.get("loader"), dict) and item["loader"].get("stable"):
                loader_ver = str(item["loader"].get("version") or "")
                break
        if not loader_ver:
            try:
                loader_ver = str(loaders[0]["loader"]["version"])
            except Exception:
                raise ServerError("无法解析 Fabric Loader 版本信息。")
        installers = _http_get_json(FABRIC_INSTALLER_URL)
        installer_url = ""
        if isinstance(installers, list):
            for it in installers:
                if isinstance(it, dict) and it.get("stable") and it.get("url"):
                    installer_url = str(it["url"])
                    break
            if not installer_url and installers and isinstance(installers[0], dict):
                installer_url = str(installers[0].get("url") or "")
        if not installer_url:
            raise ServerError("无法获取 Fabric 安装器下载地址。")
        _log_cb(log_cb, "Fabric Loader %s · 下载安装器…" % loader_ver)
        installer = server_dir / "fabric-installer.jar"

        def on_bytes(done: int, total: int) -> None:
            _progress_cb(progress_cb, min(18.0, 4.0 + (done * 14.0 / total if total else 7.0)),
                         "下载 Fabric 安装器 %s" % _fmt_size(done))

        _download_file(installer_url, installer, on_bytes=on_bytes)
        # 先用启动器自己的多线程下载器下载 Minecraft 官方服务端（有进度条），
        # 再让 Fabric 安装器离线使用该 server.jar 生成启动文件，避免安装器下载时卡住且无进度。
        downloads = vj.get("downloads") if isinstance(vj, dict) else {}
        server_dl = downloads.get("server") if isinstance(downloads, dict) else {}
        server_url = str(server_dl.get("url") or "") if isinstance(server_dl, dict) else ""
        try:
            server_size = int(server_dl.get("size") or 0) if isinstance(server_dl, dict) else 0
        except Exception:
            server_size = 0
        server_jar = server_dir / "server.jar"
        need_server_jar = True
        if server_jar.is_file():
            try:
                cur_size = server_jar.stat().st_size
                if cur_size > 1024 * 1024 and (not server_size or cur_size == server_size):
                    need_server_jar = False
                    _log_cb(log_cb, "检测到已下载的 Minecraft 服务端 server.jar，跳过重复下载")
            except Exception:
                need_server_jar = True
        if server_url and need_server_jar:
            _progress_cb(progress_cb, 5, "下载 Minecraft 服务端…")
            _log_cb(log_cb, "正在下载 Minecraft 官方服务端 server.jar…")

            def on_server_bytes(done: int, total: int) -> None:
                tot = total or server_size or 0
                pct = 5.0 + (done * 15.0 / tot if tot else 7.0)
                _progress_cb(progress_cb, min(20.0, pct),
                             "下载 Minecraft 服务端 %s / %s" % (_fmt_size(done), _fmt_size(tot) if tot else "未知"))

            _download_file(server_url, server_jar, on_bytes=on_server_bytes)
        _progress_cb(progress_cb, 22, "运行 Fabric 安装器（生成服务端并下载依赖库）…")
        _log_cb(log_cb, "正在运行 Fabric 安装器，生成服务端并下载依赖库（约需 1~3 分钟，请耐心等待）…")
        args = ["-jar", str(installer), "server", "-dir", str(server_dir),
                "-mcversion", mc_version, "-loader", loader_ver]
        if not server_url:
            args.append("-downloadMinecraft")
        rc, tail = _run_java(java_path, args, server_dir, log_cb=log_cb)
        if rc != 0:
            if server_url and not need_server_jar:
                try:
                    server_jar.unlink()
                except Exception:
                    pass
            raise ServerError("Fabric 安装器执行失败（退出码 %s）。\n%s" % (rc, tail[-800:]))
        launch_jar = server_dir / "fabric-server-launch.jar"
        if not launch_jar.is_file():
            raise ServerError("Fabric 安装器已结束，但没有生成 fabric-server-launch.jar。\n%s" % tail[-600:])
        meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                "fabric_loader": loader_ver, "launch": {"mode": "jar", "jar": "fabric-server-launch.jar"},
                "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
    elif kind == "forge":
        _progress_cb(progress_cb, 2, "正在查询 Forge 版本…")
        vj = None
        try:
            vj = fetch_version_json(mc_version)
        except Exception:
            pass
        required_java = required_java_for_version(mc_version, vj)
        java_path = _choose_java(java_exe, required_java)
        promo = _http_get_json(FORGE_PROMO_URL)
        promos = promo.get("promos") if isinstance(promo, dict) else {}
        if not isinstance(promos, dict):
            promos = {}
        forge_ver = str(promos.get("%s-recommended" % mc_version) or promos.get("%s-latest" % mc_version) or "")
        if not forge_ver:
            raise ServerError("Forge 没有 Minecraft %s 的推荐版本（官方未提供或版本号过新）。请换版本，或选择原版 / Paper / Fabric。" % mc_version)
        url = FORGE_MAVEN.format(mc=mc_version, ver=forge_ver)
        _log_cb(log_cb, "Forge %s-%s · 下载安装器…" % (mc_version, forge_ver))
        installer = server_dir / "forge-installer.jar"

        def on_bytes(done: int, total: int) -> None:
            _progress_cb(progress_cb, min(18.0, 4.0 + (done * 14.0 / total if total else 7.0)),
                         "下载 Forge 安装器 %s" % _fmt_size(done))

        _download_file(url, installer, on_bytes=on_bytes)
        _progress_cb(progress_cb, 22, "运行 Forge 安装器（--installServer，首次安装较慢）…")
        _log_cb(log_cb, "正在运行 Forge 安装器，首次安装会下载较多依赖库，请耐心等待…")
        rc, tail = _run_java(java_path, ["-jar", str(installer), "--installServer"], server_dir, log_cb=log_cb)
        if rc != 0:
            raise ServerError("Forge 安装器执行失败（退出码 %s）。\n%s" % (rc, tail[-800:]))
        launch: Dict[str, Any] = {}
        if os.name == "nt" and (server_dir / "run.bat").is_file():
            launch = {"mode": "script", "script": "run.bat"}
        elif os.name != "nt" and (server_dir / "run.sh").is_file():
            launch = {"mode": "script", "script": "run.sh"}
        else:
            # 旧版 Forge 会生成 forge-<mc>-<ver>.jar；新版也可能有 server jar
            cands = sorted([p.name for p in server_dir.glob("forge-*.jar")
                            if "installer" not in p.name.lower() and "sources" not in p.name.lower()])
            if cands:
                launch = {"mode": "jar", "jar": cands[0]}
        if not launch:
            raise ServerError("Forge 安装器已结束，但没有找到 run.bat / run.sh 或 forge 服务端 jar。\n%s" % tail[-600:])
        meta = {"kind": kind, "label": label, "mc_version": mc_version, "required_java": required_java,
                "forge_version": forge_ver, "launch": launch,
                "installed_at": time.strftime("%Y-%m-%d %H:%M:%S")}
    else:  # pragma: no cover
        raise ServerError("不支持的服务端类型：%s" % kind)

    _write_meta(server_dir, meta)
    if kind in ("paper", "hybrid"):
        installed_plugins = ensure_bundled_plugins(server_dir, log_cb=log_cb)
        if installed_plugins:
            _log_cb(log_cb, "已安装内置服务器插件：%s" % "、".join(installed_plugins))
    _progress_cb(progress_cb, 100, "服务端安装完成")
    _log_cb(log_cb, "%s · Minecraft %s 安装完成，目录：%s" % (label, mc_version, server_dir))
    return meta


def ensure_bundled_plugins(server_dir: Any, log_cb: Optional[Callable[[str], Any]] = None) -> List[str]:
    """为 Paper / 混合服补齐内置插件（已安装的插件保持原启用状态，不覆盖更新）。"""
    try:
        import pymc_plugin_manager as pm  # type: ignore
    except Exception as e:
        _log_cb(log_cb, "插件管理模块加载失败：%s" % e)
        return []
    try:
        return pm.install_bundled_plugins(server_dir, overwrite=False,
                                          script_dir=Path(__file__).resolve().parent,
                                          log_cb=log_cb)
    except Exception as e:
        _log_cb(log_cb, "内置插件安装失败：%s" % e)
        return []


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


def is_server_installed(server_dir: Any, kind: Optional[str] = None, mc_version: Optional[str] = None) -> bool:
    meta = read_server_meta(server_dir)
    if not meta:
        return False
    if kind and str(meta.get("kind") or "").lower() != str(kind).lower():
        return False
    if mc_version and str(meta.get("mc_version") or "") != str(mc_version):
        return False
    launch = meta.get("launch") if isinstance(meta.get("launch"), dict) else {}
    d = Path(str(server_dir))
    if launch.get("mode") == "jar":
        return bool(launch.get("jar")) and (d / str(launch["jar"])).is_file()
    if launch.get("mode") == "script":
        return bool(launch.get("script")) and (d / str(launch["script"])).is_file()
    return False


def write_server_config(server_dir: Any, port: int = DEFAULT_SERVER_PORT, max_players: int = 8,
                        online_mode: bool = False, motd: str = "PythonMC LAN Server") -> Dict[str, Any]:
    """写入 eula.txt 和 server.properties（保留已有配置里其他键）。"""
    server_dir = Path(str(server_dir))
    server_dir.mkdir(parents=True, exist_ok=True)
    try:
        (server_dir / "eula.txt").write_text(
            "# 由 PythonMC 启动器写入：开启服务端即表示同意 Minecraft 最终用户许可协议（EULA）\n"
            "eula=true\n", encoding="utf-8")
    except Exception as e:
        raise ServerError("写入 eula.txt 失败：%s" % e)
    props_path = server_dir / "server.properties"
    props: Dict[str, str] = {}
    order: List[str] = []
    if props_path.is_file():
        try:
            for line in props_path.read_text(encoding="utf-8", errors="ignore").splitlines():
                s = line.strip()
                if not s or s.startswith("#") or "=" not in s:
                    continue
                k, v = s.split("=", 1)
                k = k.strip()
                if k not in props:
                    order.append(k)
                props[k] = v.strip()
        except Exception:
            props = {}
            order = []
    updates = {
        "server-ip": "",
        "server-port": str(int(port)),
        "max-players": str(max(1, min(200, int(max_players)))),
        "online-mode": "true" if online_mode else "false",
        "motd": str(motd or "PythonMC LAN Server").replace("\n", " ")[:120],
        "enable-command-block": "true",
        "allow-flight": "true",
        "spawn-protection": "0",
        "op-permission-level": "4",
        "view-distance": props.get("view-distance") or "8",
        "simulation-distance": props.get("simulation-distance") or "8",
    }
    for k, v in updates.items():
        if k not in props:
            order.append(k)
        props[k] = v
    lines = ["# Minecraft server properties（PythonMC 启动器会自动维护下列键）"]
    for k in order:
        lines.append("%s=%s" % (k, props.get(k, "")))
    try:
        props_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    except Exception as e:
        raise ServerError("写入 server.properties 失败：%s" % e)
    return {"eula": str(server_dir / "eula.txt"), "properties": str(props_path), "port": int(port)}


def offline_player_uuid(player_name: str) -> str:
    """计算 Minecraft 离线模式玩家（OfflinePlayer:<name>）的 UUID。"""
    name = str(player_name or "").strip() or "Player"
    raw = hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest()
    return str(uuid.UUID(bytes=raw, version=3))


def _normalize_uuid(value: Any) -> str:
    s = re.sub(r"[^0-9a-fA-F]", "", str(value or "")).lower()
    if len(s) != 32:
        return ""
    try:
        return str(uuid.UUID(hex=s))
    except Exception:
        return ""


def write_server_ops(server_dir: Any, player_name: str, level: int = 4, online_mode: bool = False,
                     profile_uuid: str = "") -> Dict[str, Any]:
    """把开服电脑的玩家写入 ops.json，设为服务器管理员（OP 4 级）。

    - 离线模式（online-mode=false）：使用 Minecraft 离线 UUID（OfflinePlayer:<name>）。
    - 正版验证模式（online-mode=true）：优先使用登录账号的正版 UUID。
    - 保留 ops.json 里已有的其他管理员，按玩家名 / UUID 去重并更新主机玩家条目。
    """
    server_dir = Path(str(server_dir))
    server_dir.mkdir(parents=True, exist_ok=True)
    name = str(player_name or "").strip() or "Player"
    try:
        lvl = max(1, min(4, int(level)))
    except Exception:
        lvl = 4
    offline_uuid = offline_player_uuid(name)
    online_uuid = _normalize_uuid(profile_uuid) if online_mode else ""
    entry_uuid = online_uuid or offline_uuid
    ops_path = server_dir / "ops.json"
    ops: List[Dict[str, Any]] = []
    if ops_path.is_file():
        try:
            raw = json.loads(ops_path.read_text(encoding="utf-8", errors="ignore"))
            if isinstance(raw, list):
                ops = [x for x in raw if isinstance(x, dict)]
        except Exception:
            ops = []
    lower_name = name.lower()
    match_uuids = {offline_uuid.lower(), entry_uuid.lower()}
    kept: List[Dict[str, Any]] = []
    for item in ops:
        item_name = str(item.get("name") or "").strip().lower()
        item_uuid = _normalize_uuid(item.get("uuid") or "").lower()
        # 同名或同 UUID 的旧条目会被更新；正版 UUID 下也清掉同名离线条目，避免重复
        if item_name == lower_name or (item_uuid and item_uuid in match_uuids):
            continue
        kept.append(item)
    kept.append({"uuid": entry_uuid, "name": name, "level": lvl, "bypassesPlayerLimit": True})
    try:
        ops_path.write_text(json.dumps(kept, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    except Exception as e:
        raise ServerError("写入 ops.json 失败：%s" % e)
    return {
        "ops": str(ops_path),
        "name": name,
        "uuid": entry_uuid,
        "level": lvl,
        "online_mode": bool(online_mode),
        "used_online_uuid": bool(online_uuid),
    }


_SERVER_FIREWALL_RULE_NAME = "PythonMC联机服务端"


def _is_admin_windows() -> bool:
    if os.name != "nt":
        return False
    try:
        import ctypes
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


def is_admin_windows() -> bool:
    """公开接口：当前进程是否具有 Windows 管理员权限。"""
    return _is_admin_windows()


def ensure_server_firewall_rule(port: int) -> Tuple[bool, str]:
    """管理员运行时为 Minecraft 联机服务端端口放行 Windows 防火墙（只允许本地子网）。"""
    if os.name != "nt":
        return True, "非 Windows 系统，无需配置 Windows 防火墙"
    if os.environ.get("PYMC_NO_FIREWALL"):
        return True, "已跳过防火墙配置（PYMC_NO_FIREWALL）"
    if not _is_admin_windows():
        return False, ("当前不是管理员权限，未能自动放行联机端口 %d；如果朋友连不上，"
                       "请右键启动器「以管理员身份运行」后再开服，或在 Windows 防火墙里允许 Java。"
                       % int(port))
    try:
        import subprocess
        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        try:
            subprocess.run(["netsh", "advfirewall", "firewall", "delete", "rule",
                            "name=" + _SERVER_FIREWALL_RULE_NAME],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=8,
                           creationflags=creationflags)
        except Exception:
            pass
        res = subprocess.run(
            ["netsh", "advfirewall", "firewall", "add", "rule", "name=" + _SERVER_FIREWALL_RULE_NAME,
             "dir=in", "action=allow", "protocol=TCP", "localport=%d" % int(port),
             "remoteip=localsubnet", "profile=any", "enable=yes"],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=8, creationflags=creationflags)
        if res.returncode == 0:
            return True, "已自动放行联机端口 %d 的 Windows 防火墙（仅允许本地局域网玩家连接）" % int(port)
        raw = (res.stderr or res.stdout or b"")
        try:
            err = raw.decode("gbk", "ignore").strip()
        except Exception:
            err = raw.decode("utf-8", "ignore").strip()
        return False, "自动放行联机端口失败：%s" % (err[:160] or ("netsh 退出码 %d" % res.returncode))
    except Exception as exc:
        return False, "自动放行联机端口失败：%s" % exc


def show_server_firewall_rule() -> Tuple[bool, str]:
    if os.name != "nt":
        return True, "非 Windows 系统"
    if os.environ.get("PYMC_NO_FIREWALL"):
        return True, "已跳过防火墙检查"
    try:
        import subprocess
        res = subprocess.run(["netsh", "advfirewall", "firewall", "show", "rule",
                              "name=" + _SERVER_FIREWALL_RULE_NAME],
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=6,
                             creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        raw = res.stdout or b""
        text = raw.decode("gbk", errors="ignore")
        if res.returncode == 0 and ("PythonMC" in text or "LocalPort" in text or "本地端口" in text):
            m = re.search(r"(?:LocalPort|本地端口)[^\n]*?(\d+)", text)
            return True, ("防火墙规则已存在（本地端口 %s）" % m.group(1)) if m else "防火墙规则已存在"
        return False, "未找到 PythonMC 联机服务端防火墙规则"
    except Exception as exc:
        return False, "检查防火墙规则失败：%s" % exc


def analyze_server_failure(text: str, java_major: Optional[int] = None,
                           required_java: Optional[int] = None, port: Optional[int] = None) -> str:
    """根据服务端输出给出中文原因与解决方法。"""
    t = str(text or "")
    low = t.lower()
    tips: List[str] = []
    if "unsupportedclassversionerror" in low or "class file version" in low or "compiled by a more recent version" in low:
        tips.append("Java 版本太旧：需要 Java %s，当前 Java %s。请在启动器「Java 下载」里下载对应的 Java，并在「服务端」页重新选择 Java。"
                    % (required_java or "?", java_major or "?"))
    if "failed to bind to port" in low or "address already in use" in low or "bind exception" in low:
        tips.append("端口被占用：端口 %s 已被其他程序（可能已开着一个服务端）占用。请把「端口」改成 25566 等空闲端口后重试。" % (port or "?"))
    if "you need to agree to the eula" in low or "eula=false" in low:
        tips.append("尚未同意 EULA：确认服务端目录下的 eula.txt 内容是 eula=true（启动器会自动写入），然后重新开启服务端。")
    if "outofmemoryerror" in low or "could not reserve enough space" in low:
        tips.append("内存不足：把「最大内存」调小（例如 1024 或 2048 MB），或关闭其他占用内存的程序。")
    if "permission denied" in low or "access denied" in low or "拒绝访问" in t:
        tips.append("文件被占用或没有写入权限：请关闭正在占用服务端目录的程序，或把服务端目录换到有写入权限的位置。")
    if "failed to download" in low or "unknownhostexception" in low or "connect timed out" in low or "network is unreachable" in low:
        tips.append("网络连接失败：下载依赖库或资源时连不上服务器，请检查网络后重试。")
    if "unsupported" in low and "version" in low and "minecraft" in low:
        tips.append("服务端与 Minecraft 版本不匹配：请在「服务端」页确认版本号，然后重新下载/更新服务端。")
    if any(x in low for x in ("modloadingexception", "mod loading has failed", "modloading has failed",
                              "incompatible mods", "missing or unsupported", "mod file", "duplicate mod",
                              "mod requires", "modresolutionexception", "failed to load mod")):
        tips.append("MOD 加载失败或冲突：打开服务端 logs/latest.log 搜索 ModLoadingException / Missing or unsupported，"
                    "找到报错里提到的 MOD 名称。确认 MOD 与混合核心的加载器一致（Mohist 用 Forge 1.20.1 等，Youer 用 NeoForge 1.21.1），"
                    "补齐缺失的前置 MOD，并一次移除一半 MOD 逐步排查；把不兼容的 MOD 在启动器「插件 / MOD → 服务端 MOD」里停用。")
    if any(x in low for x in ("unsupported api version", "error occurred while enabling", "invalid plugin",
                              "unknown dependency", "could not load 'plugins/")):
        tips.append("插件加载失败：日志指出了具体插件。混合核心对插件兼容性不如 Paper，请把报错插件在「插件 / MOD」里停用后重启；"
                    "只想要完整 Paper 插件体验时请改用 Paper 插件服务端。")
    if any(x in low for x in ("failed to download", "could not resolve", "library", "installer")) and any(
            x in low for x in ("network is unreachable", "unknownhostexception", "connect timed out", "download")):
        tips.append("混合核心首次启动需要下载 Forge/NeoForge 依赖库但网络失败：检查网络或代理后重试；"
                    "也可以换一个网络再启动，首次成功启动后依赖库会保存在服务端目录 libraries/ 中。")
    if not tips:
        tail = [ln for ln in t.splitlines() if ln.strip()][-6:]
        tips.append("服务端提前退出。可查看下方最后几行日志定位问题：" + (" | ".join(tail) if tail else "（没有更多输出）"))
    return "\n".join("• " + x for x in tips)


class ServerProcess:
    """后台运行的 Minecraft 服务端进程（非阻塞读取日志，自动检测 Done 表示启动成功）。"""

    def __init__(self, server_dir: Any, java_exe: str, mem_mb: int = 2048,
                 log_cb: Optional[Callable[[str], Any]] = None,
                 state_cb: Optional[Callable[[Dict[str, Any]], Any]] = None,
                 config_cb: Optional[Callable[[], None]] = None):
        self.server_dir = Path(str(server_dir))
        self.java_exe = str(java_exe)
        self.mem_mb = max(256, min(65536, int(mem_mb or 2048)))
        self.log_cb = log_cb
        self.state_cb = state_cb
        self.config_cb = config_cb
        self.meta: Dict[str, Any] = read_server_meta(self.server_dir)
        self.proc: Optional[subprocess.Popen] = None
        self.ready = False
        self.stopping = False
        self.started_at = 0.0
        self.ready_at = 0.0
        self.exit_code: Optional[int] = None
        self.lines: Deque[str] = collections.deque(maxlen=800)
        self._reader: Optional[threading.Thread] = None
        self._lock = threading.RLock()

    def is_running(self) -> bool:
        with self._lock:
            return self.proc is not None and self.proc.poll() is None

    def _emit_state(self, state: str, **extra: Any) -> None:
        data = {"state": state, "ready": self.ready, "running": self.is_running(),
                "exit_code": self.exit_code, "server_dir": str(self.server_dir)}
        data.update(extra)
        if self.state_cb is not None:
            try:
                self.state_cb(data)
            except Exception:
                pass

    def _emit_log(self, line: str) -> None:
        self.lines.append(line)
        if self.log_cb is not None:
            try:
                self.log_cb(line)
            except Exception:
                pass

    def _build_command(self) -> Tuple[List[str], Dict[str, str]]:
        meta = read_server_meta(self.server_dir)
        if not meta:
            raise ServerError("服务端目录还没有安装服务端，请先点击「开启服务端」自动下载，或点击「下载 / 更新服务端」。")
        self.meta = meta
        launch = meta.get("launch") if isinstance(meta.get("launch"), dict) else {}
        mode = str(launch.get("mode") or "jar")
        env = dict(os.environ)
        jdir = str(Path(self.java_exe).resolve().parent)
        env["PATH"] = jdir + os.pathsep + env.get("PATH", "")
        try:
            env["JAVA_HOME"] = str(Path(self.java_exe).resolve().parent.parent)
        except Exception:
            pass
        env["JAVA"] = self.java_exe
        jvm_mem = "-Xms%dM" % min(512, self.mem_mb)
        jvm_max = "-Xmx%dM" % self.mem_mb
        if mode == "jar":
            jar = self.server_dir / str(launch.get("jar") or "server.jar")
            if not jar.is_file():
                raise ServerError("找不到服务端启动文件：%s，请重新下载/安装服务端。" % jar)
            return [self.java_exe, jvm_mem, jvm_max, "-jar", str(jar), "nogui"], env
        if mode == "script":
            script = self.server_dir / str(launch.get("script") or ("run.bat" if os.name == "nt" else "run.sh"))
            if not script.is_file():
                raise ServerError("找不到服务端启动脚本：%s，请重新安装服务端。" % script)
            # 写入 user_jvm_args.txt 控制内存（Forge）
            try:
                (self.server_dir / "user_jvm_args.txt").write_text("# 由 PythonMC 启动器写入\n%s\n%s\n" % (jvm_mem, jvm_max), encoding="utf-8")
            except Exception:
                pass
            if os.name == "nt":
                # 新版 Forge 的 run.bat 末尾带 pause，且通过 cmd 包一层容易残留子进程；
                # 直接使用 Java 参数文件启动，进程退出即代表服务端退出，停止也能立刻完成。
                args_dir = self.server_dir / "libraries" / "net" / "minecraftforge" / "forge"
                arg_files = sorted(args_dir.glob("*/win_args.txt")) if args_dir.is_dir() else []
                if arg_files:
                    rel = arg_files[-1].relative_to(self.server_dir).as_posix()
                    return [self.java_exe, "@user_jvm_args.txt", "@" + rel, "nogui"], env
                return ["cmd", "/c", str(script), "nogui"], env
            args_dir = self.server_dir / "libraries" / "net" / "minecraftforge" / "forge"
            arg_files = sorted(args_dir.glob("*/unix_args.txt")) if args_dir.is_dir() else []
            if arg_files:
                rel = arg_files[-1].relative_to(self.server_dir).as_posix()
                return [self.java_exe, "@user_jvm_args.txt", "@" + rel, "nogui"], env
            return ["/bin/bash", str(script), "nogui"], env
        raise ServerError("未知的服务端启动方式：%s" % mode)

    def start(self) -> None:
        with self._lock:
            if self.is_running():
                return
            # 混合服：确保 plugins / mods 目录都存在
            try:
                if str((self.meta or {}).get("kind") or "").lower() == "hybrid":
                    (self.server_dir / "plugins").mkdir(parents=True, exist_ok=True)
                    (self.server_dir / "mods").mkdir(parents=True, exist_ok=True)
            except Exception:
                pass
            # 启动前自动从 GitHub 检查并更新已安装的 PythonMC 内置插件（不新增插件）
            try:
                skip_gh = str(os.environ.get("PYMC_NO_GITHUB_AUTOUPDATE") or "").strip().lower()
                pdir = self.server_dir / "plugins"
                if skip_gh not in ("1", "true", "yes", "on") and pdir.is_dir():
                    try:
                        import pymc_plugin_manager as pm  # type: ignore
                        gh_res = pm.auto_update_builtin_plugins_from_github(
                            self.server_dir, timeout=4.0, total_timeout=9.0, log_cb=self._emit_log)
                        changed = list(gh_res.get("updated") or [])
                        if changed:
                            self._emit_log("已自动从 GitHub 更新内置插件：%s" % "、".join(changed))
                        elif gh_res.get("offline"):
                            self._emit_log("暂时无法连接 GitHub，已跳过插件自动更新，继续使用本地插件启动。")
                        elif gh_res.get("errors"):
                            self._emit_log("插件自动更新提示：%s" % "；".join(gh_res.get("errors")[:3]))
                    except Exception as e:
                        self._emit_log("插件自动更新检查失败，继续使用本地插件：%s" % e)
            except Exception:
                pass
            self.config_cb and self.config_cb()
            cmd, env = self._build_command()
            self.ready = False
            self.stopping = False
            self.exit_code = None
            self.started_at = time.time()
            kwargs: Dict[str, Any] = {"cwd": str(self.server_dir), "env": env,
                                      "stdin": subprocess.PIPE, "stdout": subprocess.PIPE,
                                      "stderr": subprocess.STDOUT, "bufsize": 0}
            if os.name == "nt":
                kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            self._emit_log("> " + " ".join(cmd))
            try:
                self.proc = subprocess.Popen(cmd, **kwargs)
            except Exception as e:
                raise ServerError("无法启动服务端进程：%s" % e)
            self._emit_state("starting")
            self._reader = threading.Thread(target=self._read_loop, name="pymc-mcserver-reader", daemon=True)
            self._reader.start()

    def _read_loop(self) -> None:
        proc = self.proc
        if proc is None or proc.stdout is None:
            return
        log_dir = self.server_dir / "logs"
        log_path = log_dir / "pythonmc_server.log"
        fh = None
        try:
            log_dir.mkdir(parents=True, exist_ok=True)
            fh = open(str(log_path), "a", encoding="utf-8", errors="ignore")
            fh.write("\n===== %s 启动服务端 =====\n" % time.strftime("%Y-%m-%d %H:%M:%S"))
            fh.flush()
        except Exception:
            fh = None
        try:
            while True:
                raw = proc.stdout.readline()
                if not raw:
                    break
                line = _decode(raw).rstrip("\r\n")
                if not line:
                    continue
                self._emit_log(line)
                if fh is not None:
                    try:
                        fh.write(line + "\n")
                        fh.flush()
                    except Exception:
                        pass
                if not self.ready and ("Done (" in line and "For help" in line):
                    self.ready = True
                    self.ready_at = time.time()
                    self._emit_state("running")
        except Exception:
            pass
        finally:
            try:
                if proc.stdout:
                    proc.stdout.close()
            except Exception:
                pass
            if fh is not None:
                try:
                    fh.close()
                except Exception:
                    pass
        try:
            code = proc.wait(timeout=2)
        except Exception:
            code = None
        self.exit_code = code
        with self._lock:
            was_stopping = self.stopping
        if was_stopping:
            self._emit_state("stopped", exit_code=code)
        else:
            self.ready = False
            tail = "\n".join(list(self.lines)[-50:])
            msg = analyze_server_failure(tail, None, self.meta.get("required_java"), None)
            self._emit_log("服务端进程已退出（退出码 %s）。" % code)
            self._emit_state("failed", exit_code=code, reason=msg)

    def send_command(self, command: str) -> bool:
        with self._lock:
            proc = self.proc
            if proc is None or proc.poll() is not None or proc.stdin is None:
                return False
            try:
                proc.stdin.write((str(command).rstrip("\r\n") + "\n").encode("utf-8"))
                proc.stdin.flush()
                return True
            except Exception:
                return False

    def stop(self, timeout: float = 12.0) -> None:
        with self._lock:
            proc = self.proc
            if proc is None or proc.poll() is not None:
                self.proc = None
                self.ready = False
                return
            self.stopping = True
        self.send_command("stop")
        deadline = time.time() + max(1.0, timeout)
        while time.time() < deadline:
            if proc.poll() is not None:
                break
            time.sleep(0.15)
        if proc.poll() is None and os.name == "nt":
            # 兜底连同子进程一起结束（避免 cmd / run.bat 残留 Java 进程占用端口或世界锁）
            try:
                subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)],
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0), timeout=5)
            except Exception:
                pass
        if proc.poll() is None:
            try:
                proc.terminate()
            except Exception:
                pass
            try:
                proc.wait(timeout=4)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass
        with self._lock:
            self.proc = None
        self.ready = False
        self._emit_state("stopped", exit_code=proc.poll())

    def status_snapshot(self, ip: str = "", port: int = DEFAULT_SERVER_PORT) -> Dict[str, Any]:
        return {
            "running": self.is_running(),
            "ready": self.ready,
            "exit_code": self.exit_code,
            "kind": self.meta.get("kind"),
            "label": self.meta.get("label"),
            "mc_version": self.meta.get("mc_version"),
            "server_dir": str(self.server_dir),
            "address": ("%s:%d" % (ip, int(port))) if ip else ("<本机局域网IP>:%d" % int(port)),
            "port": int(port),
            "ip": ip,
        }


def test_join_address(ip: str, port: int, timeout: float = 1.5) -> Tuple[bool, str]:
    """检测某个地址:端口是否在监听（用于诊断服务器能否连接）。"""
    try:
        with socket.create_connection((str(ip), int(port)), timeout=timeout):
            return True, "可以连接"
    except Exception as e:
        return False, str(e)
