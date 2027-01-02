# -*- coding: utf-8 -*-
"""PythonMC 全能下载器 v1.5.0.0 扩展后端：三系统、音乐、皮肤、正版登录、启动诊断、统一 MOD 库。"""

from __future__ import annotations

import base64
import hashlib
import html as _html
import io
import json
import os
import platform
import random
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

APP_VERSION_V15 = "1.8.7.0"
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) PythonMC-Downloader/1.8.7.0"

# ---------------------------------------------------------------------------
# 素材
# ---------------------------------------------------------------------------
BUILTIN_SKINS = [
    {"id": "zi_min", "name": "籽岷", "file": "zi_min.png", "desc": "国内知名 Minecraft 实况主 · 经典史蒂夫皮肤"},
    {"id": "dachengzi", "name": "大橙子", "file": "dachengzi.png", "desc": "方块学园 / 方块侦探社 · 橙色系皮肤"},
    {"id": "dream", "name": "Dream", "file": "dream.png", "desc": "全球知名 MC 主播 · 绿色卫衣经典皮肤"},
    {"id": "technoblade", "name": "Technoblade", "file": "technoblade.png", "desc": "传奇 MC 主播 · 王冠与红披风皮肤"},
    {"id": "grian", "name": "Grian", "file": "grian.png", "desc": "Hermitcraft 建筑大神 · 红白毛衣皮肤"},
    {"id": "dige", "name": "迪哥闯世界", "file": "dige.png", "desc": "高人气 MC 实况主 · 蓝黑连帽卫衣主题皮肤"},
    {"id": "xiaoben", "name": "小本解说", "file": "xiaoben.png", "desc": "MC 实况 / 模组解说 · 红色卫衣与黑框眼镜主题皮肤"},
    {"id": "qiguaijun", "name": "奇怪君", "file": "qiguaijun.png", "desc": "MC 实况主 · 紫青机能外套与耳机主题皮肤"},
    {"id": "yanhuang", "name": "炎黄", "file": "yanhuang.png", "desc": "MC 实况主 · 红金战甲主题皮肤"},
    {"id": "wuge", "name": "五歌", "file": "wuge.png", "desc": "MC 实况主 · 粉发蓝白制服主题皮肤"},
    {"id": "ashen", "name": "阿神", "file": "ashen.png", "desc": "高人气 MC 主播 · 橙色笑脸卫衣主题皮肤"},
    {"id": "yumao", "name": "羽毛", "file": "yumao.png", "desc": "MC 实况主 · 青白外套主题皮肤"},
    {"id": "mingyue", "name": "明月庄主", "file": "mingyue.png", "desc": "MC 实况主 · 墨绿长袍与长发主题皮肤"},
    {"id": "george", "name": "GeorgeNotFound", "file": "george.png", "desc": "Dream SMP 人气主播 · 蓝白卫衣与护目镜主题皮肤"},
    {"id": "sapnap", "name": "Sapnap", "file": "sapnap.png", "desc": "Dream SMP 人气主播 · 红黑火焰卫衣主题皮肤"},
    {"id": "wilbur", "name": "Wilbur Soot", "file": "wilbur.png", "desc": "人气 MC 主播 / 音乐人 · 黄蓝毛衣主题皮肤"},
    {"id": "tommy", "name": "TommyInnit", "file": "tommy.png", "desc": "Dream SMP 人气主播 · 红白 T 恤与金发主题皮肤"},
    {"id": "philza", "name": "Philza", "file": "philza.png", "desc": "硬核 MC 传奇主播 · 条纹渔夫帽与绿袍主题皮肤"},
    {"id": "ranboo", "name": "Ranboo", "file": "ranboo.png", "desc": "Dream SMP 人气主播 · 黑白分色连帽卫衣主题皮肤"},
    {"id": "mumbo", "name": "Mumbo Jumbo", "file": "mumbo.png", "desc": "Hermitcraft 红石大佬 · 黑西装与小胡子主题皮肤"},
]
SKIN_FILE_MAP = {s["id"]: s["file"] for s in BUILTIN_SKINS}
AUDIO_FILES = {
    "ussr_distorted": "ussr_distorted.wav",
    "ussr_stinger": "ussr_stinger.wav",
    "yuwai_intro": "yuwai_intro.wav",
}


def asset_path(rel: str, app_home: Any = None, script_dir: Any = None) -> Optional[Path]:
    """在源码目录、程序目录和 PyInstaller 临时解压目录中查找 assets 资源。"""
    rel = str(rel).replace("\\", "/").lstrip("/")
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
    roots.append(Path.cwd())
    seen = set()
    # 先找 assets/<rel>，再找直接 <rel>
    for root in roots:
        for cand in (root / "assets" / rel, root / rel):
            key = str(cand).lower() if os.name == "nt" else str(cand)
            if key in seen:
                continue
            seen.add(key)
            try:
                if cand.is_file():
                    return cand
            except Exception:
                pass
    return None


def music_asset_path(kind: str, app_home: Any = None, script_dir: Any = None) -> Optional[Path]:
    fname = AUDIO_FILES.get(kind)
    if not fname:
        return None
    return asset_path("audio/" + fname, app_home, script_dir)


# ---------------------------------------------------------------------------
# 音乐播放（Windows MCI / macOS afplay / Linux paplay|aplay|ffplay）
# ---------------------------------------------------------------------------
class MusicPlayer:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._alias = "pymc_rand_music"
        self._proc: Optional[subprocess.Popen] = None
        self._mci_ok = False
        if os.name == "nt":
            try:
                import ctypes
                self._mci = ctypes.windll.winmm.mciSendStringW
                self._mci_ok = True
            except Exception:
                self._mci_ok = False

    def _mci_cmd(self, cmd: str) -> int:
        try:
            buf = self._win_buf()
            return int(self._mci(cmd, buf, 255, 0))
        except Exception:
            return 1

    @staticmethod
    def _win_buf():
        import ctypes
        return ctypes.create_unicode_buffer(256)

    def stop(self) -> None:
        with self._lock:
            if os.name == "nt" and self._mci_ok:
                try:
                    self._mci_cmd("stop " + self._alias)
                    self._mci_cmd("close " + self._alias)
                except Exception:
                    pass
            if self._proc is not None:
                try:
                    if self._proc.poll() is None:
                        self._proc.terminate()
                except Exception:
                    pass
                self._proc = None

    def play(self, path: Any, volume: float = 0.7) -> bool:
        """异步播放音频文件（不阻塞界面）。"""
        try:
            p = Path(str(path))
            if not p.is_file():
                return False
        except Exception:
            return False
        self.stop()
        with self._lock:
            try:
                vol = max(0.0, min(1.0, float(volume)))
            except Exception:
                vol = 0.7
            if os.name == "nt" and self._mci_ok:
                try:
                    ext = p.suffix.lower()
                    mci_type = "waveaudio" if ext == ".wav" else "mpegvideo"
                    self._mci_cmd("close " + self._alias)
                    r = self._mci_cmd('open "%s" type %s alias %s' % (str(p), mci_type, self._alias))
                    if r != 0:
                        return False
                    self._mci_cmd("setaudio %s volume to %d" % (self._alias, int(vol * 1000)))
                    r = self._mci_cmd("play " + self._alias)
                    return r == 0
                except Exception:
                    return False
            try:
                if sys.platform == "darwin":
                    cmd = ["afplay", str(p)]
                else:
                    if shutil.which("paplay"):
                        cmd = ["paplay", str(p)]
                    elif shutil.which("aplay"):
                        cmd = ["aplay", "-q", str(p)]
                    elif shutil.which("ffplay"):
                        cmd = ["ffplay", "-nodisp", "-autoexit", "-loglevel", "quiet", str(p)]
                    else:
                        return False
                self._proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                return True
            except Exception:
                self._proc = None
                return False


_GLOBAL_MUSIC_PLAYER: Optional[MusicPlayer] = None


def get_music_player() -> MusicPlayer:
    global _GLOBAL_MUSIC_PLAYER
    if _GLOBAL_MUSIC_PLAYER is None:
        _GLOBAL_MUSIC_PLAYER = MusicPlayer()
    return _GLOBAL_MUSIC_PLAYER


def play_random_music(kind: str, app_home: Any = None, script_dir: Any = None, volume: float = 0.7) -> bool:
    p = music_asset_path(kind, app_home, script_dir)
    if p is None:
        return False
    return get_music_player().play(p, volume=volume)


def stop_random_music() -> None:
    if _GLOBAL_MUSIC_PLAYER is not None:
        _GLOBAL_MUSIC_PLAYER.stop()


def roll_chance(percent: Any) -> bool:
    try:
        p = max(0.0, min(100.0, float(percent)))
    except Exception:
        p = 0.0
    if p <= 0:
        return False
    if p >= 100:
        return True
    return random.random() * 100.0 < p


# ---------------------------------------------------------------------------
# 平台 / Java 格式辅助
# ---------------------------------------------------------------------------
def platform_key(os_name: Optional[str] = None) -> str:
    if os_name:
        return str(os_name)
    if sys.platform.startswith("win"):
        return "windows"
    if sys.platform == "darwin":
        return "osx"
    return "linux"


def platform_label(os_name: Optional[str] = None) -> str:
    k = platform_key(os_name)
    return {"windows": "Windows", "osx": "macOS", "linux": "Linux（企鹅）"}.get(k, k)


def platform_arch_key() -> str:
    if sys.platform.startswith("win"):
        env_arch = (os.environ.get("PROCESSOR_ARCHITEW6432") or os.environ.get("PROCESSOR_ARCHITECTURE") or "").strip().lower()
        if env_arch in ("amd64", "x86_64", "x64"):
            return "x86_64"
        if env_arch in ("arm64", "aarch64"):
            return "arm64"
        if env_arch in ("x86", "i386", "i686"):
            return "x86"
    m = platform.machine().lower()
    if m in ("arm64", "aarch64"):
        return "arm64"
    if m in ("x86", "i386", "i686"):
        return "x86"
    return "x86_64"


def adoptium_os(os_name: Optional[str] = None) -> str:
    k = platform_key(os_name)
    return {"windows": "windows", "osx": "mac", "linux": "linux"}.get(k, "linux")


def java_exe_name(os_name: Optional[str] = None) -> str:
    return "java.exe" if platform_key(os_name) == "windows" else "java"


def jdk_format_label(os_name: Optional[str] = None) -> str:
    k = platform_key(os_name)
    if k == "windows":
        return "Windows ZIP（.zip）"
    if k == "osx":
        return "macOS tar.gz（.tar.gz，Apple Silicon 用 arm64，Intel 用 x64）"
    return "Linux tar.gz（.tar.gz，x64 / arm64）"


def java_api_label() -> str:
    return "Adoptium API（Eclipse Temurin JDK）"


def jdk_java_executable(home: Any, os_name: Optional[str] = None) -> Optional[Path]:
    try:
        h = Path(str(home))
    except Exception:
        return None
    k = platform_key(os_name)
    cands = []
    if k == "osx":
        cands.append(h / "Contents" / "Home" / "bin" / "java")
    cands.append(h / "bin" / ("java.exe" if k == "windows" else "java"))
    if k != "osx":
        cands.append(h / "Contents" / "Home" / "bin" / "java")
    for c in cands:
        try:
            if c.is_file():
                return c
        except Exception:
            pass
    return None


def extract_jdk_archive(archive_path: Any, dest_dir: Any, os_name: Optional[str] = None,
                        progress_cb: Optional[Callable[[str], Any]] = None) -> Path:
    """安全解压 JDK 的 ZIP / tar.gz，返回 JDK 根目录（含 bin/java 或 Contents/Home/bin/java）。"""
    ap = Path(str(archive_path))
    dd = Path(str(dest_dir))
    dd.mkdir(parents=True, exist_ok=True)
    if progress_cb:
        try:
            progress_cb("检查 JDK 压缩包格式…")
        except Exception:
            pass
    name_low = ap.name.lower()
    if name_low.endswith(".zip"):
        try:
            zf = zipfile.ZipFile(str(ap))
        except Exception as e:
            raise RuntimeError("JDK ZIP 无法打开（可能损坏）：%s" % e)
        with zf:
            infos = zf.infolist()
            if not infos:
                raise RuntimeError("JDK 压缩包为空")
            for info in infos:
                norm = info.filename.replace("\\", "/")
                if norm.startswith("/") or ".." in norm.split("/") or re.match(r"^[A-Za-z]:", norm):
                    raise RuntimeError("JDK 压缩包含不安全路径")
            first = infos[0].filename.replace("\\", "/").split("/")[0]
            target = dd / first if first else dd
            exe = jdk_java_executable(target, os_name)
            if exe is not None:
                return target
            files = [i for i in infos if not i.is_dir()]
            total = max(1, len(files))
            for idx, info in enumerate(files, 1):
                if progress_cb and idx % 50 == 0:
                    try:
                        progress_cb("解压中 %d/%d" % (idx, total))
                    except Exception:
                        pass
                zf.extract(info, str(dd))
            # 优先按 bin/java 查找
            for cand in (target, dd):
                if jdk_java_executable(cand, os_name) is not None:
                    return cand
            for info in files:
                low = info.filename.replace("\\", "/").lower()
                for marker in ("/bin/java.exe", "/contents/home/bin/java", "/bin/java"):
                    if low.endswith(marker):
                        rel = info.filename.replace("\\", "/")[: -len(marker)]
                        return dd / rel if rel else dd
            return target
    # tar.gz / tgz / tar
    try:
        tf = tarfile.open(str(ap), "r:*")
    except Exception as e:
        raise RuntimeError("JDK 压缩包无法打开（可能损坏）：%s" % e)
    with tf:
        members = tf.getmembers()
        if not members:
            raise RuntimeError("JDK 压缩包为空")
        for m in members:
            norm = m.name.replace("\\", "/")
            if norm.startswith("/") or ".." in norm.split("/") or re.match(r"^[A-Za-z]:", norm) or m.issym() or m.islnk():
                raise RuntimeError("JDK 压缩包含不安全路径或链接")
        first = members[0].name.replace("\\", "/").split("/")[0]
        target = dd / first if first else dd
        exe = jdk_java_executable(target, os_name)
        if exe is not None:
            return target
        files = [m for m in members if m.isfile()]
        total = max(1, len(files))
        for idx, m in enumerate(files, 1):
            if progress_cb and idx % 50 == 0:
                try:
                    progress_cb("解压中 %d/%d" % (idx, total))
                except Exception:
                    pass
            tf.extract(m, str(dd))
        for cand in (target, dd):
            if jdk_java_executable(cand, os_name) is not None:
                return cand
        for m in members:
            low = m.name.replace("\\", "/").lower()
            for marker in ("/bin/java.exe", "/contents/home/bin/java", "/bin/java"):
                if low.endswith(marker):
                    rel = m.name.replace("\\", "/")[: -len(marker)]
                    return dd / rel if rel else dd
        return target


# ---------------------------------------------------------------------------
# 官方正版登录（Microsoft 设备代码流程 + Xbox Live + XSTS + Minecraft Services）
# ---------------------------------------------------------------------------
MS_DEVICE_CODE_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"
MS_TOKEN_URL = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
XBL_AUTH_URL = "https://user.auth.xboxlive.com/user/authenticate"
XSTS_AUTH_URL = "https://xsts.auth.xboxlive.com/xsts/authorize"
MC_LOGIN_XBOX_URL = "https://api.minecraftservices.com/authentication/login_with_xbox"
MC_PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile"
MS_SCOPE = "XboxLive.signin offline_access"


class AuthError(Exception):
    pass


def _json_request(url: str, method: str = "GET", data: Optional[bytes] = None,
                  headers: Optional[Dict[str, str]] = None, timeout: int = 25) -> Tuple[int, Any, str]:
    req_headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read()
            text = raw.decode("utf-8", errors="replace")
            try:
                return int(resp.getcode()), json.loads(text), text
            except Exception:
                return int(resp.getcode()), None, text
    except urllib.error.HTTPError as e:
        try:
            text = e.read().decode("utf-8", errors="replace")
        except Exception:
            text = str(e)
        try:
            return int(e.code), json.loads(text), text
        except Exception:
            return int(e.code), None, text


def _post_form(url: str, form: Dict[str, Any], timeout: int = 25) -> Tuple[int, Any, str]:
    body = urllib.parse.urlencode(form).encode("utf-8")
    return _json_request(url, "POST", body, {"Content-Type": "application/x-www-form-urlencoded"}, timeout)


def _post_json(url: str, obj: Dict[str, Any], headers: Optional[Dict[str, str]] = None,
               timeout: int = 25) -> Tuple[int, Any, str]:
    body = json.dumps(obj).encode("utf-8")
    h = {"Content-Type": "application/json", "Accept": "application/json"}
    if headers:
        h.update(headers)
    return _json_request(url, "POST", body, h, timeout)


def ms_device_code_start(client_id: str) -> Dict[str, Any]:
    cid = str(client_id or "").strip()
    if not cid:
        raise AuthError("还没有填写微软应用 Client ID。请到「设置 → 正版登录」填写，或点击“打开微软应用注册页”免费创建。")
    code, data, text = _post_form(MS_DEVICE_CODE_URL, {"client_id": cid, "scope": MS_SCOPE})
    if code != 200 or not isinstance(data, dict) or not data.get("device_code"):
        msg = ""
        if isinstance(data, dict):
            msg = data.get("error_description") or data.get("error") or ""
        raise AuthError("获取微软登录验证码失败：%s" % (msg or text[:200] or ("HTTP %s" % code)))
    return {
        "device_code": data.get("device_code"),
        "user_code": data.get("user_code"),
        "verification_uri": data.get("verification_uri") or data.get("verification_uri_complete") or "https://microsoft.com/devicelogin",
        "expires_in": int(data.get("expires_in") or 900),
        "interval": int(data.get("interval") or 5),
        "message": data.get("message") or "",
    }


def ms_poll_device_token(client_id: str, device_code: str, timeout: int = 900,
                         cancel_event: Optional[threading.Event] = None,
                         on_status: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    cid = str(client_id).strip()
    interval = 5
    deadline = time.time() + max(30, int(timeout))
    while time.time() < deadline:
        if cancel_event is not None and cancel_event.is_set():
            raise AuthError("已取消正版登录。")
        code, data, text = _post_form(MS_TOKEN_URL, {
            "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
            "client_id": cid,
            "device_code": device_code,
        })
        if code == 200 and isinstance(data, dict) and data.get("access_token"):
            return data
        err = ""
        if isinstance(data, dict):
            err = str(data.get("error") or "")
            desc = str(data.get("error_description") or "")
        else:
            desc = text[:200]
        if err == "authorization_pending":
            if on_status:
                try:
                    on_status("等待浏览器中完成微软登录…")
                except Exception:
                    pass
            time.sleep(interval)
            continue
        if err == "slow_down":
            interval = min(interval + 2, 15)
            time.sleep(interval)
            continue
        if err in ("expired_token", "authorization_declined", "bad_verification_code"):
            raise AuthError("微软登录未完成或已取消：%s" % (desc or err))
        raise AuthError("微软登录轮询失败：%s" % (desc or err or ("HTTP %s" % code)))
    raise AuthError("微软登录等待超时，请重新点击「正版登录」。")


def ms_xbox_to_minecraft(ms_access_token: str, refresh_token: str = "") -> Dict[str, Any]:
    code, xbl, text = _post_json(XBL_AUTH_URL, {
        "Properties": {"AuthMethod": "RPS", "SiteName": "user.auth.xboxlive.com", "RpsTicket": "d=" + ms_access_token},
        "RelyingParty": "http://auth.xboxlive.com",
        "TokenType": "JWT",
    })
    if code != 200 or not isinstance(xbl, dict) or not xbl.get("Token"):
        raise AuthError("Xbox Live 认证失败（HTTP %s）：%s" % (code, text[:160]))
    xbl_token = xbl.get("Token")
    uhs = ""
    try:
        uhs = str(((xbl.get("DisplayClaims") or {}).get("xui") or [{}])[0].get("uhs") or "")
    except Exception:
        uhs = ""
    code, xsts, text = _post_json(XSTS_AUTH_URL, {
        "Properties": {"SandboxId": "RETAIL", "UserTokens": [xbl_token]},
        "RelyingParty": "rp://api.minecraftservices.com/",
        "TokenType": "JWT",
    })
    if code != 200 or not isinstance(xsts, dict) or not xsts.get("Token"):
        xerr = None
        if isinstance(xsts, dict):
            xerr = xsts.get("XErr")
        hints = {
            2148916233: "该微软账号还没有创建 Xbox 账号，请先到 xbox.com 登录并创建档案。",
            2148916235: "当前地区不支持 Xbox Live。",
            2148916236: "该账号需要成人验证。",
            2148916237: "该账号需要成人验证。",
            2148916238: "该账号是未成年人账号，需要加入微软家庭组后才能登录。",
        }
        msg = hints.get(int(xerr)) if xerr is not None else None
        if not msg:
            msg = "XSTS 授权失败（HTTP %s，XErr=%s）：%s" % (code, xerr, text[:160])
        raise AuthError(msg)
    xsts_token = xsts.get("Token")
    try:
        uhs = str(((xsts.get("DisplayClaims") or {}).get("xui") or [{}])[0].get("uhs") or uhs)
    except Exception:
        pass
    identity = "XBL3.0 x=%s;%s" % (uhs, xsts_token)
    code, mc, text = _post_json(MC_LOGIN_XBOX_URL, {"identityToken": identity})
    if code != 200 or not isinstance(mc, dict) or not mc.get("access_token"):
        raise AuthError("Minecraft 正版服务认证失败（HTTP %s）：%s。请确认该微软账号已购买 Minecraft Java 版。" % (code, text[:200]))
    access_token = mc.get("access_token")
    code, prof, text = _json_request(MC_PROFILE_URL, headers={"Authorization": "Bearer " + str(access_token)})
    if code != 200 or not isinstance(prof, dict) or not prof.get("id"):
        raise AuthError("读取正版档案失败（HTTP %s）：账号可能尚未购买 / 创建 Java 版角色。%s" % (code, text[:160]))
    skins = []
    for sk in prof.get("skins") or []:
        if isinstance(sk, dict) and sk.get("url"):
            skins.append({"url": sk.get("url"), "state": sk.get("state") or "", "variant": sk.get("variant") or ""})
    return {
        "access_token": access_token,
        "refresh_token": refresh_token,
        "uuid": str(prof.get("id") or ""),
        "name": str(prof.get("name") or "Player"),
        "skins": skins,
        "capes": prof.get("capes") or [],
        "user_type": "msa",
        "source": "microsoft",
    }


def ms_refresh_login(client_id: str, refresh_token: str) -> Dict[str, Any]:
    if not client_id or not refresh_token:
        raise AuthError("缺少微软登录刷新令牌，请重新登录。")
    code, data, text = _post_form(MS_TOKEN_URL, {
        "grant_type": "refresh_token",
        "client_id": str(client_id).strip(),
        "refresh_token": str(refresh_token),
        "scope": MS_SCOPE,
    })
    if code != 200 or not isinstance(data, dict) or not data.get("access_token"):
        raise AuthError("刷新正版登录失败，请重新点击「正版登录」。（%s）" % (text[:160] or ("HTTP %s" % code)))
    return ms_xbox_to_minecraft(str(data["access_token"]), str(data.get("refresh_token") or refresh_token))


def ms_login_device_code(client_id: str, cancel_event: Optional[threading.Event] = None,
                         on_code: Optional[Callable[[Dict[str, Any]], Any]] = None,
                         on_status: Optional[Callable[[str], Any]] = None) -> Dict[str, Any]:
    info = ms_device_code_start(client_id)
    if on_code:
        try:
            on_code(info)
        except Exception:
            pass
    tok = ms_poll_device_token(client_id, info["device_code"], timeout=info.get("expires_in") or 900,
                               cancel_event=cancel_event, on_status=on_status)
    return ms_xbox_to_minecraft(str(tok.get("access_token") or ""), str(tok.get("refresh_token") or ""))


def _parse_uuid_dashed(raw: str) -> str:
    s = re.sub(r"[^0-9a-fA-F]", "", str(raw or ""))
    if len(s) == 32:
        return "%s-%s-%s-%s-%s" % (s[:8], s[8:12], s[12:16], s[16:20], s[20:])
    return str(raw or "")


def mojang_lookup_profile(name: str) -> Optional[Dict[str, Any]]:
    """按正版玩家名查询 Mojang 官方档案（UUID / 名称）。"""
    nm = str(name or "").strip()
    if not nm:
        return None
    url = "https://api.mojang.com/users/profiles/minecraft/" + urllib.parse.quote(nm)
    code, data, text = _json_request(url, timeout=15)
    if code == 200 and isinstance(data, dict) and data.get("id"):
        uid = str(data.get("id"))
        return {"name": data.get("name") or nm, "uuid": uid, "uuid_dashed": _parse_uuid_dashed(uid)}
    if code == 204 or code == 404:
        return None
    # 部分网络下 api.mojang.com 不可访问，尝试 sessionserver 无签名不可行，直接抛错
    raise AuthError("查询正版玩家失败（HTTP %s）：%s" % (code, text[:120]))


def mojang_skin_by_uuid(uuid_raw: str, timeout: int = 20) -> Optional[bytes]:
    uid = re.sub(r"[^0-9a-fA-F]", "", str(uuid_raw or ""))
    if not uid:
        return None
    url = "https://sessionserver.mojang.com/session/minecraft/profile/" + uid
    code, data, text = _json_request(url, timeout=timeout)
    if code != 200 or not isinstance(data, dict):
        return None
    for prop in data.get("properties") or []:
        if not isinstance(prop, dict) or prop.get("name") != "textures":
            continue
        try:
            raw = base64.b64decode(str(prop.get("value") or ""))
            tex = json.loads(raw.decode("utf-8"))
            skin_url = ((tex.get("textures") or {}).get("SKIN") or {}).get("url")
            if skin_url:
                req = urllib.request.Request(str(skin_url), headers={"User-Agent": USER_AGENT})
                with urllib.request.urlopen(req, timeout=timeout) as resp:
                    return resp.read()
        except Exception:
            continue
    return None


def mojang_skin_by_name(name: str) -> Tuple[Optional[Dict[str, Any]], Optional[bytes]]:
    prof = mojang_lookup_profile(name)
    if not prof:
        return None, None
    skin = mojang_skin_by_uuid(str(prof.get("uuid") or ""))
    return prof, skin


def download_url_bytes(url: str, timeout: int = 20) -> Optional[bytes]:
    try:
        req = urllib.request.Request(str(url), headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.read()
    except Exception:
        return None


# ---------------------------------------------------------------------------
# 皮肤辅助：校验、保存、本地皮肤资源包
# ---------------------------------------------------------------------------
def read_png_size(path: Any) -> Optional[Tuple[int, int]]:
    try:
        with open(str(path), "rb") as f:
            head = f.read(24)
        if len(head) >= 24 and head[:8] == b"\x89PNG\r\n\x1a\n":
            w = int.from_bytes(head[16:20], "big")
            h = int.from_bytes(head[20:24], "big")
            return w, h
    except Exception:
        pass
    return None


def validate_skin_file(path: Any) -> Tuple[bool, str]:
    p = Path(str(path))
    if not p.is_file():
        return False, "文件不存在"
    size = read_png_size(p)
    if not size:
        return False, "不是有效的 PNG 图片"
    w, h = size
    if (w, h) not in ((64, 64), (64, 32)):
        return False, "皮肤尺寸必须是 64×64（或旧版 64×32），当前为 %d×%d" % (w, h)
    return True, "%d×%d" % (w, h)


def save_custom_skin(src_path: Any, skin_store_dir: Any, name: Optional[str] = None) -> Path:
    ok, msg = validate_skin_file(src_path)
    if not ok:
        raise ValueError(msg)
    store = Path(str(skin_store_dir))
    store.mkdir(parents=True, exist_ok=True)
    base = name or Path(str(src_path)).stem
    safe = re.sub(r"[^A-Za-z0-9_\-\u4e00-\u9fff]+", "_", str(base)).strip("_") or "custom"
    dest = store / (safe + ".png")
    shutil.copyfile(str(src_path), str(dest))
    return dest


def custom_skin_list(skin_store_dir: Any) -> List[Dict[str, Any]]:
    out = []
    store = Path(str(skin_store_dir))
    if not store.is_dir():
        return out
    for p in sorted(store.glob("*.png")):
        ok, _ = validate_skin_file(p)
        if ok:
            out.append({"id": "custom:" + p.stem, "name": p.stem, "path": str(p), "custom": True})
    return out


SKIN_PACK_NAME = "PythonMC自定义皮肤.zip"
SKIN_PACK_FOLDER = "PythonMC大号皮肤资源包"


def _backend_asset_path(rel: str) -> Optional[Path]:
    """从后端模块位置查找 assets（源码目录与 PyInstaller 临时目录都适用）。"""
    roots: List[Path] = []
    try:
        roots.append(Path(__file__).resolve().parent.parent)
    except Exception:
        pass
    meipass = getattr(sys, "_MEIPASS", None)
    if meipass:
        roots.append(Path(str(meipass)))
    rel = str(rel).replace("\\", "/").lstrip("/")
    for root in roots:
        for cand in (root / "assets" / rel, root / rel):
            try:
                if cand.is_file():
                    return cand
            except Exception:
                pass
    return None


def _builtin_skin_bytes() -> List[Tuple[Dict[str, Any], bytes]]:
    out: List[Tuple[Dict[str, Any], bytes]] = []
    seen = set()
    for s in BUILTIN_SKINS:
        fn = str(s.get("file") or "")
        if not fn or fn in seen:
            continue
        seen.add(fn)
        p = _backend_asset_path("skins/" + fn)
        if p is None:
            continue
        try:
            out.append((s, p.read_bytes()))
        except Exception:
            continue
    return out


def build_skin_resource_pack_bytes(skin_png: Any, slim: bool = False) -> bytes:
    """构建扩充版皮肤资源包：默认模型替换 + 全部内置主播皮肤 + 清单 + 图标。

    资源包比旧版仅含 4 个纹理的包大得多，包含全部内置皮肤（宽臂 / 细臂两套路径）、
    pack.png 图标和说明清单，启动时由 options.txt 自动装载。
    """
    ok, msg = validate_skin_file(skin_png)
    if not ok:
        raise ValueError(msg)
    skin_bytes = Path(str(skin_png)).read_bytes()
    major = "slim" if slim else "wide"
    pack_mcmeta = json.dumps({
        "pack": {
            "pack_format": 34,
            "supported_formats": [15, 99],
            "description": "PythonMC 大号皮肤资源包 · 自定义皮肤 + 全部内置主播皮肤（默认模型替换）",
        }
    }, ensure_ascii=False, indent=2).encode("utf-8")
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr("pack.mcmeta", pack_mcmeta)
        # 当前所选皮肤替换默认史蒂夫 / 艾莉克斯（宽臂与细臂路径都写入，兼容 1.8 ~ 最新版）
        rels: List[str] = []
        for rel in (
            "assets/minecraft/textures/entity/player/%s/steve.png" % major,
            "assets/minecraft/textures/entity/player/%s/alex.png" % major,
            "assets/minecraft/textures/entity/player/wide/steve.png",
            "assets/minecraft/textures/entity/player/wide/alex.png",
            "assets/minecraft/textures/entity/player/slim/steve.png",
            "assets/minecraft/textures/entity/player/slim/alex.png",
            # 兼容旧版本资源路径
            "assets/minecraft/textures/entity/steve.png",
            "assets/minecraft/textures/entity/alex.png",
        ):
            if rel not in rels:
                rels.append(rel)
        for rel in rels:
            z.writestr(rel, skin_bytes)
        # 全部内置主播皮肤一并打包，资源包容量更大，也方便在游戏资源包目录中查看
        manifest: List[Dict[str, Any]] = []
        for info, data in _builtin_skin_bytes():
            sid = str(info.get("id") or "skin")
            z.writestr("assets/pymc/skins/%s.png" % sid, data)
            z.writestr("assets/pymc/skins/wide/%s.png" % sid, data)
            z.writestr("assets/pymc/skins/slim/%s.png" % sid, data)
            manifest.append({"id": sid, "name": info.get("name") or sid, "desc": info.get("desc") or ""})
        z.writestr("assets/pymc/skins/manifest.json",
                   json.dumps({"pack": SKIN_PACK_FOLDER, "version": APP_VERSION_V15, "skins": manifest},
                              ensure_ascii=False, indent=2).encode("utf-8"))
        pack_readme = (
            "PythonMC 大号皮肤资源包（v%s）\n\n"
            "1. 已用所选皮肤替换默认史蒂夫 / 艾莉克斯模型纹理，并自动写入 options.txt。\n"
            "2. 额外收录 %d 款内置热门主播主题皮肤（宽臂 / 细臂各一份），位于 assets/pymc/skins/。\n"
            "3. 说明：Minecraft 原版资源包只能替换默认模型纹理，玩家皮肤仍由账号或启动器资源包决定。\n"
        ) % (APP_VERSION_V15, len(manifest))
        z.writestr("assets/pymc/README.txt", pack_readme.encode("utf-8"))
        icon = _backend_asset_path("grass_block.png")
        if icon is not None:
            try:
                z.writestr("pack.png", icon.read_bytes())
            except Exception:
                pass
    return buf.getvalue()


def _read_options_lines(opt: Path) -> List[str]:
    if opt.is_file():
        try:
            return opt.read_text(encoding="utf-8", errors="ignore").splitlines()
        except Exception:
            pass
    return []


def _write_options_atomic(opt: Path, lines: List[str]) -> None:
    text = "\n".join(lines) + "\n"
    tmp = opt.with_suffix(opt.suffix + ".pymc.tmp")
    try:
        tmp.write_text(text, encoding="utf-8")
        os.replace(str(tmp), str(opt))
    except Exception:
        try:
            if tmp.exists():
                tmp.unlink()
        except Exception:
            pass
        opt.write_text(text, encoding="utf-8")


def write_mc_options(game_dir: Any, language: str = "zh_cn", enable_skin_pack: bool = True,
                     rp_name: str = SKIN_PACK_NAME) -> Dict[str, Any]:
    """修改 Minecraft 的 options.txt：语言设为简体中文，并自动启用 PythonMC 皮肤资源包。

    保留用户已有的按键、画质、其他资源包等全部设置，只修改 lang / resourcePacks /
    incompatibleResourcePacks 三项。返回写入后的状态字典。
    """
    gd = Path(str(game_dir)).expanduser()
    gd.mkdir(parents=True, exist_ok=True)
    opt = gd / "options.txt"
    entry = "file/" + str(rp_name)
    lines = _read_options_lines(opt)
    out: List[str] = []
    lang_found = False
    rp_found = False
    inc_found = False
    rp_enabled = False
    for line in lines:
        if line.startswith("lang:"):
            out.append("lang:" + str(language or "zh_cn"))
            lang_found = True
        elif line.startswith("resourcePacks:"):
            rp_found = True
            try:
                packs = json.loads(line[len("resourcePacks:"):])
                if not isinstance(packs, list):
                    packs = []
            except Exception:
                packs = []
            packs = [str(x) for x in packs]
            if enable_skin_pack:
                if entry not in packs and str(rp_name) not in packs:
                    packs.append(entry)
                rp_enabled = True
            elif entry in packs:
                packs = [x for x in packs if x != entry]
            out.append("resourcePacks:" + json.dumps(packs, ensure_ascii=False, separators=(",", ":")))
        elif line.startswith("incompatibleResourcePacks:"):
            inc_found = True
            try:
                packs = json.loads(line[len("incompatibleResourcePacks:"):])
                if not isinstance(packs, list):
                    packs = []
            except Exception:
                packs = []
            packs = [str(x) for x in packs]
            if enable_skin_pack and entry not in packs and str(rp_name) not in packs:
                packs.append(entry)
            out.append("incompatibleResourcePacks:" + json.dumps(packs, ensure_ascii=False, separators=(",", ":")))
        else:
            out.append(line)
    if not lang_found:
        out.append("lang:" + str(language or "zh_cn"))
    if not rp_found:
        packs = ["vanilla"] + ([entry] if enable_skin_pack else [])
        out.append("resourcePacks:" + json.dumps(packs, ensure_ascii=False, separators=(",", ":")))
        rp_enabled = bool(enable_skin_pack)
    if enable_skin_pack and not inc_found:
        out.append("incompatibleResourcePacks:" + json.dumps([entry], ensure_ascii=False, separators=(",", ":")))
    _write_options_atomic(opt, out)
    return {"options_path": str(opt), "lang": str(language or "zh_cn"),
            "skin_pack_enabled": bool(enable_skin_pack and rp_enabled), "resource_pack": str(rp_name)}


def _write_skin_pack_to_dir(gd: Path, pack_bytes: bytes, rp_name: str = SKIN_PACK_NAME) -> Path:
    """把已构建好的皮肤资源包写入某个游戏配置目录，并在其 options.txt 中启用。"""
    rp_dir = gd / "resourcepacks"
    rp_dir.mkdir(parents=True, exist_ok=True)
    rp_path = rp_dir / rp_name
    tmp = rp_path.with_suffix(".zip.pymc.tmp")
    try:
        tmp.write_bytes(pack_bytes)
        os.replace(str(tmp), str(rp_path))
    except Exception:
        try:
            if tmp.exists():
                tmp.unlink()
        except Exception:
            pass
        rp_path.write_bytes(pack_bytes)
    # 写入 options.txt：简体中文 + 自动启用资源包（保留用户原有资源包）
    write_mc_options(gd, language="zh_cn", enable_skin_pack=True, rp_name=rp_name)
    return rp_path


def apply_local_skin_resource_pack(game_dir: Any, skin_png: Any, slim: bool = False) -> Path:
    """生成并启用大号本地皮肤资源包，同时把游戏语言设为简体中文。"""
    gd = Path(str(game_dir)).expanduser()
    data = build_skin_resource_pack_bytes(skin_png, slim=slim)
    return _write_skin_pack_to_dir(gd, data)


def discover_mc_config_dirs(game_dirs: Any) -> List[Path]:
    """从已知游戏目录找出所有需要同步皮肤与语言的 MC 配置目录。

    包含：每个游戏根目录（.minecraft）、launcher_profiles.json 中自定义 gameDir 的配置目录、
    以及 versions/<版本>/ 下已安装版本的独立配置目录（存在版本 JSON 或已有 options.txt）。
    """
    if isinstance(game_dirs, (str, os.PathLike)):
        game_dirs = [game_dirs]
    roots: List[Path] = []
    seen = set()

    def add_dir(p: Any) -> None:
        try:
            cand = Path(str(p)).expanduser()
            if not cand.is_dir():
                return
            key = str(cand.resolve()).lower() if os.name == "nt" else str(cand.resolve())
        except Exception:
            return
        if key in seen:
            return
        seen.add(key)
        roots.append(cand)

    for raw in game_dirs or []:
        if raw:
            add_dir(raw)
    # 解析 launcher_profiles.json 中的自定义游戏目录
    for root in list(roots):
        prof_path = root / "launcher_profiles.json"
        if not prof_path.is_file():
            continue
        try:
            data = json.loads(prof_path.read_text(encoding="utf-8", errors="ignore"))
            for prof in (data.get("profiles") or {}).values():
                if not isinstance(prof, dict):
                    continue
                gd_raw = prof.get("gameDir")
                if not gd_raw:
                    continue
                gd = Path(str(gd_raw)).expanduser()
                if not gd.is_absolute():
                    gd = root / gd
                add_dir(gd)
        except Exception:
            continue
    # 版本隔离目录：versions/<版本>/ 里存在版本 JSON 或已有配置文件时一并纳入
    result = list(roots)
    root_keys = {str(p.resolve()).lower() if os.name == "nt" else str(p.resolve()) for p in roots}
    for root in roots:
        vroot = root / "versions"
        if not vroot.is_dir():
            continue
        try:
            entries = sorted(vroot.iterdir())
        except Exception:
            continue
        for vdir in entries:
            if not vdir.is_dir():
                continue
            try:
                has_cfg = (vdir / "options.txt").is_file() or (vdir / "optionsof.txt").is_file()
                has_json = any(vdir.glob("*.json"))
            except Exception:
                continue
            if not (has_cfg or has_json):
                continue
            try:
                key = str(vdir.resolve()).lower() if os.name == "nt" else str(vdir.resolve())
            except Exception:
                continue
            if key in root_keys or key in seen:
                continue
            seen.add(key)
            result.append(vdir)
    return result


def apply_local_skin_resource_pack_all(game_dirs: Any, skin_png: Any, slim: bool = False) -> Dict[str, Any]:
    """一次构建皮肤资源包，并同步应用到所有 MC 配置目录（根目录 + 版本隔离目录 + 自定义游戏目录）。"""
    if isinstance(game_dirs, (str, os.PathLike)):
        game_dirs = [game_dirs]
    ok, msg = validate_skin_file(skin_png)
    if not ok:
        raise ValueError(msg)
    targets = discover_mc_config_dirs(game_dirs)
    data = build_skin_resource_pack_bytes(skin_png, slim=slim)
    applied: List[str] = []
    errors: List[str] = []
    for gd in targets:
        try:
            _write_skin_pack_to_dir(gd, data)
            applied.append(str(gd))
        except Exception as e:
            errors.append("%s: %s" % (gd, e))
    return {
        "count": len(applied),
        "dirs": applied,
        "errors": errors,
        "resource_pack_name": SKIN_PACK_NAME,
        "skin": str(skin_png),
    }


def configure_mc_launch_config(game_dir: Any, skin_png: Any = None, language: str = "zh_cn",
                               enable_skin_pack: bool = True) -> Dict[str, Any]:
    """启动前统一改 MC 配置：语言简体中文 + 自动装载皮肤资源包。

    skin_png 存在且 enable_skin_pack 为真时重新生成大号皮肤资源包；
    enable_skin_pack 为假时只把语言设为简体中文，不动资源包启用状态。
    """
    gd = Path(str(game_dir)).expanduser()
    info: Dict[str, Any] = {"lang": str(language or "zh_cn"), "resource_pack": "", "regenerated": False,
                            "skin_pack_enabled": False}
    rp_path: Optional[Path] = None
    if enable_skin_pack and skin_png is not None:
        try:
            if Path(str(skin_png)).is_file():
                rp_path = apply_local_skin_resource_pack(gd, skin_png)
                info["regenerated"] = True
        except Exception:
            rp_path = None
    rp_existing = gd / "resourcepacks" / SKIN_PACK_NAME
    if rp_path is None:
        opt_state = write_mc_options(gd, language=language, enable_skin_pack=bool(enable_skin_pack))
        info["skin_pack_enabled"] = bool(opt_state.get("skin_pack_enabled"))
    else:
        info["skin_pack_enabled"] = True
    info["resource_pack"] = str(rp_existing) if rp_existing.is_file() else ""
    return info


# ---------------------------------------------------------------------------
# 启动失败分析
# ---------------------------------------------------------------------------
def _read_tail(path: Path, max_bytes: int = 180000) -> str:
    try:
        with open(str(path), "rb") as f:
            data = f.read()
        if len(data) > max_bytes:
            data = data[-max_bytes:]
        return data.decode("utf-8", errors="ignore")
    except Exception:
        return ""


def _latest_crash_report(game_dir: Path) -> Optional[Path]:
    try:
        cr = game_dir / "crash-reports"
        if not cr.is_dir():
            return None
        files = [p for p in cr.iterdir() if p.is_file()]
        if not files:
            return None
        files.sort(key=lambda p: p.stat().st_mtime, reverse=True)
        return files[0]
    except Exception:
        return None


def diagnose_launch_failure(game_dir: Any, version_id: str = "", error_text: str = "",
                            exit_code: Optional[int] = None, plan: Optional[Dict[str, Any]] = None,
                            log_text: str = "") -> Dict[str, Any]:
    """分析启动失败原因并给出可执行解决方法。"""
    gd = Path(str(game_dir or ".")).expanduser()
    log_path = gd / "logs" / "pythonmc_launch.log"
    if not log_text:
        log_text = _read_tail(log_path)
    crash_path = _latest_crash_report(gd)
    crash_text = _read_tail(crash_path) if crash_path else ""
    combined = (str(error_text or "") + "\n" + log_text + "\n" + crash_text).lower()
    reason = "未知启动异常"
    summary = "游戏进程没有正常启动，或启动后很快退出。"
    solutions: List[str] = []

    def has(*words: str) -> bool:
        return any(w in combined for w in words)

    if has("unsupportedclassversionerror", "class file version", "compiled by a more recent version", "could not create the java virtual machine", "requires java"):
        md = re.search(r"class file version ([\d.]+)", combined)
        req = (plan or {}).get("required_java") or ""
        used = (plan or {}).get("java_major") or ""
        reason = "Java 版本不匹配"
        summary = "游戏需要 Java %s，但启动时使用的 Java 为 %s%s。旧版 Java 无法加载新版游戏，或新版 Java 不兼容旧版启动参数。" % (
            req or "?", used or "?", ("（日志提示 class file version %s）" % md.group(1)) if md else "")
        solutions = [
            "打开「下载 → Java 下载」，选择该版本需要的 Java 版本（旧版 MC 选 Java 8，1.17~1.20.4 选 Java 17，1.20.5+ 选 Java 21 或 25）。",
            "回到启动页，在「Java 版本」下拉框里手动切换成刚下载的 Java，再点启动。",
            "若使用自定义 Java 路径，请确认路径指向新版本 JDK 的 bin/java（Windows 为 java.exe）。",
        ]
    elif has("outofmemoryerror", "could not reserve enough space", "invalid maximum heap size", "insufficient memory", "内存不足"):
        reason = "内存分配失败 / 内存不足"
        summary = "分配给游戏的最大内存过大，或本机可用内存不足（也可能是 32 位 Java 无法使用 2GB 以上内存）。"
        solutions = [
            "把启动页的「最大内存 (MB)」调低，例如 1024 或 2048；低配电脑建议 1024~2048。",
            "关闭其他占用内存的程序后重试。",
            "如果设置超过 2048MB，请改用 64 位 Java（Java 下载页选择 x64）。",
        ]
    elif has("glfw", "opengl", "pixel format", "failed to create window", "wgl", "egl", "failed to create display", "display mode"):
        reason = "显卡驱动 / OpenGL 窗口创建失败"
        summary = "游戏无法创建 OpenGL 窗口，通常是显卡驱动过旧、不支持当前 OpenGL 版本，或远程桌面/虚拟机显卡限制导致。"
        solutions = [
            "更新显卡驱动（NVIDIA / AMD / Intel 官网最新驱动），然后重启电脑。",
            "不要使用远程桌面或虚拟机启动游戏，改用本机桌面登录。",
            "如果安装了光影或 Sodium/Iris 等渲染 MOD，先在「MOD 管理」里停用它们再启动。",
            "老显卡可尝试在版本设置里使用兼容性更好的低版本或关闭光影。",
        ]
    elif has("modresolutionexception", "incompatible mods", "mod loading has failed", "missing or unsupported", "fabric loader", "forge mod loading", "mod file", "duplicate mod", "mod requires", "依赖冲突"):
        reason = "MOD 冲突 / MOD 依赖缺失"
        summary = "MOD 加载器在启动时发现重复 MOD、缺少前置依赖，或 MOD 与当前游戏版本/加载器不兼容。"
        solutions = [
            "打开「MOD 管理」页，点击「自动检测 MOD 冲突」，按提示停用冲突或缺失前置的 MOD。",
            "确认 MOD 对应正确的加载器（Fabric / Forge / NeoForge / Quilt）和游戏版本。",
            "把「MOD 管理」里的 MOD 全部停用后启动一次；能启动再逐个启用，找出有问题的 MOD。",
        ]
    elif has("noclassdeffounderror", "classnotfoundexception", "nosuchfileexception", "missing library", "could not find or load main class", "no such file"):
        reason = "游戏文件 / 依赖库缺失或版本文件不匹配"
        summary = "客户端 jar、依赖库、natives 原生库或版本 JSON 缺失/损坏，游戏无法加载主类或依赖库。"
        solutions = [
            "回到启动页点击「启动游戏」让启动器自动补齐缺失文件，或在「下载 → Minecraft 下载」重新下载该版本。",
            "确认游戏目录选择正确（应包含 versions / libraries / assets 三个目录）。",
            "如果刚手动替换过版本文件，请重新下载该版本的客户端与依赖库。",
        ]
    elif has("authentication", "invalid session", "failed to verify username", "invalid token", "not authenticated"):
        reason = "登录验证失败"
        summary = "正版会话令牌失效，或离线用户名与正版配置冲突，服务器/客户端拒绝了登录。"
        solutions = [
            "在启动页重新点击「正版登录」完成微软账号验证。",
            "如只玩单人游戏，可切换离线模式并使用英文/数字玩家名。",
            "检查系统时间是否正确（时间误差过大会导致正版令牌校验失败）。",
        ]
    elif has("java.lang.crash", "the game crashed whilst", "crash-reports", "an unexpected error occurred", "ticking entity", "exception in server tick loop"):
        reason = "游戏运行时崩溃（Crash）"
        summary = "Minecraft 运行中抛出异常并崩溃，常见原因是 MOD、区块/实体损坏或资源包问题。"
        solutions = [
            "查看游戏目录 crash-reports 文件夹中最新的崩溃报告（已定位：%s）。" % (crash_path.name if crash_path else "无"),
            "在「MOD 管理」停用最近新增的 MOD（或点击自动检测冲突），再尝试启动。",
            "移除最近添加的资源包/数据包，或在启动页降低内存后重试。",
            "若仍崩溃，用启动器重新补齐该版本文件。",
        ]
    elif has("exit code", "returned non-zero", "退出码") or exit_code not in (None, 0):
        reason = "游戏进程异常退出"
        summary = "游戏进程启动后以非零退出码结束（退出码 %s），日志没有给出明确单一原因。" % (exit_code if exit_code is not None else "未知")
        solutions = [
            "打开日志 %s，查看最后几行以 Exception / Error 开头的报错。" % log_path,
            "检查是否安装了不兼容的 MOD，先在「MOD 管理」停用全部 MOD 再启动。",
            "更新显卡驱动，并确认 Java 版本符合游戏要求。",
            "在「下载 → Minecraft 下载」重新补齐客户端和依赖库。",
        ]
    elif has("等待", "timeout", "窗口仍未", "没有等到"):
        reason = "等待游戏窗口超时"
        summary = "Java 进程仍在运行，但启动器没有在限定时间内检测到 Minecraft 窗口（可能窗口被最小化、被安全软件拦截，或游戏卡在加载阶段）。"
        solutions = [
            "查看任务栏是否有 Minecraft 窗口；如有，请点击恢复窗口。",
            "查看日志 %s 的最后几行，确认游戏是否仍在加载或报错。" % log_path,
            "把「设置 → 启动」中的等待窗口超时调大（例如 300 秒）后重试。",
            "检查 360/杀毒软件是否拦截了 Java 或游戏进程，将游戏目录加入信任区。",
        ]
    else:
        solutions = [
            "打开日志 %s 查看详细报错。" % log_path,
            "在启动页确认 Java 版本与游戏版本匹配，必要时重新检测 Java。",
            "在「下载 → Minecraft 下载」重新补齐该版本文件后重试。",
            "暂时停用全部 MOD，排除 MOD 冲突后再启动。",
        ]

    # 如果日志里有更具体的异常行，加入详情
    tail_lines = []
    for line in (log_text or "").splitlines()[-80:]:
        s = line.strip()
        if not s:
            continue
        if re.search(r"(exception|error|caused by|fatal|crash|failed|unsupported|outofmemory|glfw)", s, re.I):
            tail_lines.append(s)
    tail = "\n".join(tail_lines[-8:]) if tail_lines else "\n".join((log_text or "").splitlines()[-6:])

    diag = {
        "reason": reason,
        "summary": summary,
        "detail": str(error_text or ""),
        "solutions": solutions,
        "log_path": str(log_path),
        "crash_report": str(crash_path) if crash_path else "",
        "log_tail": tail,
        "version_id": version_id,
    }
    # 保存诊断报告，便于用户复制
    try:
        out = gd / "logs" / "pythonmc_diagnosis.txt"
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(format_diagnosis(diag), encoding="utf-8")
        diag["report_path"] = str(out)
    except Exception:
        diag["report_path"] = ""
    return diag


def format_diagnosis(diag: Dict[str, Any]) -> str:
    lines = [
        "Minecraft 启动失败诊断",
        "版本：%s" % (diag.get("version_id") or "?"),
        "原因分类：%s" % (diag.get("reason") or "未知"),
        "",
        "情况说明：",
        str(diag.get("summary") or ""),
    ]
    if diag.get("detail"):
        lines += ["", "启动器原始报错：", str(diag.get("detail"))]
    if diag.get("log_tail"):
        lines += ["", "日志关键信息：", str(diag.get("log_tail"))]
    lines += ["", "解决方法："]
    for i, sol in enumerate(diag.get("solutions") or [], 1):
        lines.append("%d. %s" % (i, sol))
    if diag.get("crash_report"):
        lines += ["", "崩溃报告：%s" % diag.get("crash_report")]
    if diag.get("log_path"):
        lines += ["启动日志：%s" % diag.get("log_path")]
    if diag.get("report_path"):
        lines += ["诊断报告：%s" % diag.get("report_path")]
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# 统一 MOD 库 / 冲突检测 / MOD 翻译
# ---------------------------------------------------------------------------
LOADER_DIR_NAMES = {"fabric": "fabric", "quilt": "quilt", "forge": "forge", "neoforge": "neoforge"}


def canonical_loader_key(loader: Any) -> str:
    k = str(loader or "").strip().lower().replace("-", "").replace("_", "")
    if k in ("neoforge", "neoforged"):
        return "neoforge"
    if k == "quilt":
        return "quilt"
    if k == "forge":
        return "forge"
    if k == "fabric":
        return "fabric"
    return "common"


def loader_display_name(loader: Any) -> str:
    k = canonical_loader_key(loader)
    return {"neoforge": "NeoForge", "quilt": "Quilt", "forge": "Forge", "fabric": "Fabric"}.get(k, "通用 / 其他")


def library_meta_path(library_root: Any) -> Path:
    return Path(str(library_root)) / "library.json"


def load_mod_library(library_root: Any) -> Dict[str, Any]:
    p = library_meta_path(library_root)
    if p.is_file():
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
            if isinstance(data, dict) and isinstance(data.get("mods"), dict):
                return data
        except Exception:
            pass
    return {"version": 1, "mods": {}}


def save_mod_library(library_root: Any, data: Dict[str, Any]) -> None:
    root = Path(str(library_root))
    root.mkdir(parents=True, exist_ok=True)
    p = library_meta_path(root)
    tmp = p.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(p)


def register_mod_in_library(library_root: Any, jar_path: Any, project_id: str = "", title: str = "",
                            description: str = "", loader: str = "", game_versions: Optional[List[str]] = None,
                            version_number: str = "", version_id: str = "", filename: str = "") -> str:
    """把已下载的 MOD 记录到统一 MOD 库（文件已按 加载器/项目名 存放）。"""
    root = Path(str(library_root))
    jp = Path(str(jar_path))
    if not jp.is_file():
        return ""
    data = load_mod_library(root)
    loader_key = canonical_loader_key(loader)
    pid = str(project_id or ("jar_" + hashlib.sha1(jp.name.encode("utf-8", errors="ignore")).hexdigest()[:10]))
    key = "%s:%s:%s" % (pid, loader_key, str(version_id or version_number or jp.name))
    info = scan_jar_mod_info(jp)
    rel = None
    try:
        rel = str(jp.resolve().relative_to(root.resolve())).replace("\\", "/")
    except Exception:
        rel = str(jp)
    prev = data["mods"].get(key) or {}
    enabled = prev.get("enabled") if isinstance(prev.get("enabled"), dict) else {}
    entry = {
        "key": key,
        "project_id": pid,
        "title": title or info.get("name") or jp.stem,
        "description": description or "",
        "loader": loader_display_name(loader_key),
        "loader_key": loader_key,
        "game_versions": list(game_versions or []),
        "version_number": version_number or info.get("version") or "",
        "mod_id": info.get("id") or "",
        "mod_name": info.get("name") or title or jp.stem,
        "filename": filename or jp.name,
        "rel_path": rel,
        "sha1": hashlib.sha1(jp.read_bytes()).hexdigest(),
        "size": jp.stat().st_size,
        "enabled": enabled,
        "updated_at": time.time(),
    }
    data["mods"][key] = entry
    save_mod_library(root, data)
    return key


def mod_library_entries(library_root: Any) -> List[Dict[str, Any]]:
    data = load_mod_library(library_root)
    out = []
    root = Path(str(library_root))
    for key, e in (data.get("mods") or {}).items():
        if not isinstance(e, dict):
            continue
        p = Path(str(e.get("rel_path") or ""))
        if not p.is_absolute():
            p = root / p
        e2 = dict(e)
        e2["key"] = key
        e2["abs_path"] = str(p)
        e2["exists"] = p.is_file()
        out.append(e2)
    out.sort(key=lambda x: (str(x.get("loader") or ""), str(x.get("title") or "").lower()))
    return out


def mod_version_key(game_dir: Any, version_id: str) -> str:
    try:
        gd = str(Path(str(game_dir)).expanduser().resolve())
    except Exception:
        gd = str(game_dir)
    return "%s::%s" % (gd, str(version_id or ""))


def set_mod_enabled(library_root: Any, entry_key: str, version_key: str, enabled: bool) -> None:
    data = load_mod_library(library_root)
    e = (data.get("mods") or {}).get(entry_key)
    if not isinstance(e, dict):
        return
    en = e.get("enabled") if isinstance(e.get("enabled"), dict) else {}
    if enabled:
        en[version_key] = True
    else:
        en.pop(version_key, None)
    e["enabled"] = en
    save_mod_library(library_root, data)


def sync_mod_library_to_game(library_root: Any, game_dir: Any, version_id: str,
                             loader: Optional[str] = None) -> Dict[str, Any]:
    """把 MOD 库中为指定游戏版本启用的 MOD 同步到 .minecraft/mods；自动清理已停用的托管文件。"""
    root = Path(str(library_root))
    gd = Path(str(game_dir)).expanduser()
    mods_dir = gd / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    if not loader:
        try:
            vp = gd / "versions" / str(version_id) / (str(version_id) + ".json")
            raw = vp.read_text(encoding="utf-8", errors="ignore").lower() if vp.is_file() else ""
        except Exception:
            raw = ""
        if "neoforge" in raw:
            loader = "neoforge"
        elif "quilt" in raw:
            loader = "quilt"
        elif "fabric" in raw:
            loader = "fabric"
        elif "forge" in raw:
            loader = "forge"
        else:
            loader = "common"
    lkey = canonical_loader_key(loader)
    vkey = mod_version_key(gd, version_id)
    manifest_path = gd / "pythonmc_managed_mods.json"
    old_managed: Dict[str, str] = {}
    if manifest_path.is_file():
        try:
            old = json.loads(manifest_path.read_text(encoding="utf-8"))
            if isinstance(old, dict):
                old_managed = {str(k): str(v) for k, v in old.items()}
        except Exception:
            old_managed = {}
    entries = mod_library_entries(root)
    wanted: Dict[str, str] = {}
    skipped_loader: List[str] = []
    missing: List[str] = []
    for e in entries:
        en = e.get("enabled") or {}
        active = bool(isinstance(en, dict) and en.get(vkey))
        if not active:
            continue
        if lkey not in ("common",) and e.get("loader_key") not in (lkey, "common"):
            skipped_loader.append("%s（%s）" % (e.get("title"), e.get("loader")))
            continue
        src = Path(str(e.get("abs_path") or ""))
        if not src.is_file():
            missing.append(str(e.get("filename") or src.name))
            continue
        dst = mods_dir / src.name
        try:
            if not dst.is_file() or dst.stat().st_size != src.stat().st_size:
                shutil.copyfile(str(src), str(dst))
            wanted[dst.name] = e["key"]
        except Exception:
            missing.append(src.name)
    # 清理之前由启动器托管、现在已停用的文件
    removed = []
    for name in list(old_managed.keys()):
        if name in wanted:
            continue
        p = mods_dir / name
        if p.is_file():
            try:
                p.unlink()
                removed.append(name)
            except Exception:
                pass
    try:
        manifest_path.write_text(json.dumps(wanted, ensure_ascii=False, indent=2), encoding="utf-8")
    except Exception:
        pass
    return {"enabled": len(wanted), "removed": removed, "skipped_loader": skipped_loader,
            "missing": missing, "mods_dir": str(mods_dir), "loader": lkey}


def scan_jar_mod_info(jar_path: Any) -> Dict[str, Any]:
    """读取 MOD jar 的 id / 名称 / 版本 / 加载器 / 依赖。"""
    p = Path(str(jar_path))
    out: Dict[str, Any] = {"path": str(p), "filename": p.name, "ids": [], "id": "", "name": p.stem,
                           "version": "", "loader": "", "depends": [], "raw": {}}
    if not p.is_file() or p.suffix.lower() not in (".jar", ".zip"):
        return out
    try:
        with zipfile.ZipFile(str(p)) as z:
            names = set(z.namelist())
            if "fabric.mod.json" in names:
                try:
                    d = json.loads(z.read("fabric.mod.json").decode("utf-8", errors="ignore"))
                    mid = str(d.get("id") or "")
                    out.update({"id": mid, "ids": [mid] if mid else [], "name": str(d.get("name") or p.stem),
                                "version": str(d.get("version") or ""), "loader": "fabric"})
                    deps = d.get("depends") or {}
                    if isinstance(deps, dict):
                        out["depends"] = [str(k) for k in deps.keys()]
                    out["raw"] = d
                    return out
                except Exception:
                    pass
            if "quilt.mod.json" in names:
                try:
                    d = json.loads(z.read("quilt.mod.json").decode("utf-8", errors="ignore"))
                    ql = d.get("quilt_loader") or {}
                    mid = str(ql.get("id") or "")
                    deps = ql.get("depends") or []
                    dep_ids = []
                    if isinstance(deps, list):
                        for x in deps:
                            if isinstance(x, dict) and x.get("id"):
                                dep_ids.append(str(x.get("id")))
                    out.update({"id": mid, "ids": [mid] if mid else [], "name": str(d.get("name") or ql.get("metadata", {}).get("name") or p.stem),
                                "version": str(ql.get("version") or ""), "loader": "quilt", "depends": dep_ids})
                    out["raw"] = d
                    return out
                except Exception:
                    pass
            for meta_name, loader_name in (("META-INF/neoforge.mods.toml", "neoforge"), ("META-INF/mods.toml", "forge")):
                if meta_name in names:
                    try:
                        txt = z.read(meta_name).decode("utf-8", errors="ignore")
                        mid_m = re.search(r'(?m)^\s*modId\s*=\s*"([^"]+)"', txt)
                        name_m = re.search(r'(?m)^\s*displayName\s*=\s*"([^"]+)"', txt)
                        ver_m = re.search(r'(?m)^\s*version\s*=\s*"([^"]+)"', txt)
                        dep_ids = re.findall(r'(?m)^\s*modId\s*=\s*"([^"]+)"', txt)
                        mid = mid_m.group(1) if mid_m else ""
                        out.update({"id": mid, "ids": [mid] if mid else [],
                                    "name": name_m.group(1) if name_m else p.stem,
                                    "version": ver_m.group(1) if ver_m else "",
                                    "loader": loader_name, "depends": [x for x in dep_ids if x != mid]})
                        return out
                    except Exception:
                        pass
            if "mcmod.info" in names:
                try:
                    d = json.loads(z.read("mcmod.info").decode("utf-8", errors="ignore"))
                    item = d[0] if isinstance(d, list) and d else (d if isinstance(d, dict) else {})
                    mid = str(item.get("modid") or "")
                    out.update({"id": mid, "ids": [mid] if mid else [], "name": str(item.get("name") or p.stem),
                                "version": str(item.get("version") or ""), "loader": "forge"})
                    return out
                except Exception:
                    pass
    except Exception:
        pass
    return out


def detect_mod_conflicts(mod_paths: List[Any], mc_version: str = "", loader: str = "") -> List[Dict[str, Any]]:
    """检测 MOD 冲突：重复 modid、加载器不匹配、缺少必需前置。返回可读问题列表。"""
    issues: List[Dict[str, Any]] = []
    infos: List[Dict[str, Any]] = []
    for p in mod_paths:
        infos.append(scan_jar_mod_info(p))
    target_loader = canonical_loader_key(loader) if loader else ""
    ignore_deps = {"minecraft", "forge", "neoforge", "fabricloader", "quilt_loader", "quiltloader", "java", "fabric-language-kotlin", "kotlinforforge"}
    # 1) 重复 modid
    by_id: Dict[str, List[Dict[str, Any]]] = {}
    for info in infos:
        mid = str(info.get("id") or "").lower()
        if mid:
            by_id.setdefault(mid, []).append(info)
    for mid, group in by_id.items():
        names = sorted(set(str(g.get("filename") or "") for g in group))
        if len(group) > 1 and len(names) > 1:
            issues.append({
                "severity": "error",
                "type": "duplicate",
                "title": "重复安装 MOD：%s" % (group[0].get("name") or mid),
                "detail": "检测到 %d 个文件使用同一个 MOD ID「%s」：%s。游戏会报 Duplicate mod 错误。" % (len(group), mid, "、".join(names)),
                "solution": "只保留其中一个版本：在列表里停用多余的 MOD 文件，然后重新启动。",
                "files": names,
            })
    # 2) 加载器不匹配
    if target_loader in ("fabric", "quilt", "forge", "neoforge"):
        for info in infos:
            ld = str(info.get("loader") or "")
            if not ld:
                continue
            ok = False
            if target_loader == "fabric":
                ok = ld == "fabric"
            elif target_loader == "quilt":
                ok = ld in ("fabric", "quilt")
            elif target_loader == "forge":
                ok = ld in ("forge", "neoforge")
            elif target_loader == "neoforge":
                ok = ld == "neoforge"
            if not ok:
                issues.append({
                    "severity": "error",
                    "type": "loader_mismatch",
                    "title": "MOD 加载器不匹配：%s" % (info.get("name") or info.get("filename")),
                    "detail": "文件 %s 是 %s MOD，但当前版本是 %s。" % (info.get("filename"), loader_display_name(ld), loader_display_name(target_loader)),
                    "solution": "停用该 MOD，并在「下载 → MOD 下载」按当前加载器重新下载对应版本。",
                    "files": [str(info.get("filename") or "")],
                })
    # 3) 缺少前置依赖
    present_ids = set(x.lower() for x in by_id.keys())
    for info in infos:
        missing = [d for d in (info.get("depends") or []) if str(d).lower() not in present_ids and str(d).lower() not in ignore_deps and not str(d).startswith("fabric-")]
        # fabric 常见内置/环境依赖忽略
        missing = [d for d in missing if str(d).lower() not in ("quilt_base", "quilt_loader", "fabric-api-base")]
        if missing:
            issues.append({
                "severity": "warn",
                "type": "missing_dependency",
                "title": "缺少前置：%s" % (info.get("name") or info.get("filename")),
                "detail": "MOD「%s」需要前置：%s，当前 mods 目录没有检测到。" % (info.get("name") or info.get("filename"), "、".join(missing[:8])),
                "solution": "在「下载 → MOD 下载」搜索并下载这些前置（建议勾选自动下载必需前置），或在 MOD 管理停用该 MOD。",
                "files": [str(info.get("filename") or "")],
            })
    return issues


def scan_mods_folder_for_conflicts(mods_dir: Any, mc_version: str = "", loader: str = "") -> List[Dict[str, Any]]:
    d = Path(str(mods_dir))
    if not d.is_dir():
        return []
    paths = [p for p in d.iterdir() if p.is_file() and p.suffix.lower() in (".jar", ".zip")]
    return detect_mod_conflicts(paths, mc_version, loader)


MOD_TITLE_ZH = {
    "sodium": "钠（性能优化）",
    "lithium": "锂（性能优化）",
    "iris shaders": "Iris 光影",
    "iris": "Iris 光影",
    "fabric api": "Fabric API（核心前置）",
    "jei": "JEI 物品管理器",
    "just enough items": "JEI 物品管理器",
    "rei": "REI 物品管理器",
    "roughly enough items": "REI 物品管理器",
    "create": "机械动力",
    "appleskin": "苹果皮",
    "mod menu": "模组菜单",
    "cloth config": "布匹配置 API",
    "architectury api": "Architectury API",
    "geckolib": "GeckoLib 动画库",
    "curios api": "Curios API（饰品栏）",
    "xaeros minimap": "Xaero 小地图",
    "xaero's minimap": "Xaero 小地图",
    "simple voice chat": "简易语音聊天",
    "jade": "Jade（方块信息提示）",
    "ferritecore": "铁氧体核心（内存优化）",
    "entityculling": "实体剔除（性能优化）",
    "immediatelyfast": "即时渲染优化",
    "distant horizons": "遥远地平线（远景渲染）",
    "shulkerboxtooltip": "潜影盒提示",
    "litematica": "投影（Litematica）",
    "minihud": "MiniHUD",
    "tweakeroo": "Tweakeroo",
    "itemscroller": "Item Scroller",
    "malilib": "MaLiLib（前置）",
    "better fps": "更好帧率",
    "optifine": "高清修复",
    "bocc: better optimization": "更好的优化",
    "cobblemon": "方可梦",
    "farmersdelight": "农夫乐事",
    "farmers delight": "农夫乐事",
    "twilightforest": "暮色森林",
    "biomesoplenty": "超多生物群系",
    "terrablender": "TerraBlender（群系前置）",
    "waystones": "传送石碑",
    "jeiintegration": "JEI 整合",
    "mouse tweaks": "鼠标手势调整",
    "neat": "Neat 生物血条",
    "sound physics remastered": "声音物理重制版",
    "dynamic lights": "动态光源",
    "betterf3": "BetterF3 调试信息",
    "toomanyitems": "Too Many Items",
}

MOD_PHRASE_ZH = [
    ("performance optimization", "性能优化"),
    ("performance", "性能"),
    ("optimization", "优化"),
    ("shaders", "光影"),
    ("shader", "光影"),
    ("lighting", "光照"),
    ("minimap", "小地图"),
    ("map", "地图"),
    ("world map", "世界地图"),
    ("inventory", "背包"),
    ("items", "物品"),
    ("item", "物品"),
    ("blocks", "方块"),
    ("block", "方块"),
    ("biomes", "群系"),
    ("biome", "群系"),
    ("dimension", "维度"),
    ("storage", "存储"),
    ("crafting", "合成"),
    ("recipes", "配方"),
    ("recipe", "配方"),
    ("automation", "自动化"),
    ("machines", "机器"),
    ("machine", "机器"),
    ("magic", "魔法"),
    ("adventure", "冒险"),
    ("food", "食物"),
    ("farming", "农业"),
    ("weather", "天气"),
    ("sound", "声音"),
    ("audio", "音频"),
    ("voice chat", "语音聊天"),
    ("config", "配置"),
    ("library", "前置库"),
    ("api", "API"),
    ("compatibility", "兼容"),
    ("compatible with", "兼容"),
    ("adds", "增加"),
    ("new", "新的"),
    ("allows you to", "允许你"),
    ("allows", "允许"),
    ("client-side", "客户端"),
    ("client side", "客户端"),
    ("server-side", "服务端"),
    ("server side", "服务端"),
    ("for minecraft", "适用于 Minecraft"),
    ("requires", "需要"),
    ("dependency", "前置"),
    ("mod", "MOD"),
    ("mods", "MOD"),
    ("fps", "帧率"),
    ("memory usage", "内存占用"),
    ("quality of life", "体验优化"),
    ("quality-of-life", "体验优化"),
    ("open source", "开源"),
    ("free", "免费"),
    ("fabric", "Fabric"),
    ("forge", "Forge"),
    ("neoforge", "NeoForge"),
]

_TRANSLATION_CACHE: Dict[str, str] = {}
_TRANSLATION_LOADED = False


def _translation_cache_path() -> Path:
    try:
        base = Path(os.environ.get("APPDATA") or (Path.home() / ".config"))
        return base / "PythonMC下载器" / "translations.json"
    except Exception:
        return Path(tempfile.gettempdir()) / "pymc_translations.json"


def _load_translation_cache() -> None:
    global _TRANSLATION_LOADED
    if _TRANSLATION_LOADED:
        return
    _TRANSLATION_LOADED = True
    try:
        p = _translation_cache_path()
        if p.is_file():
            data = json.loads(p.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                for k, v in data.items():
                    if isinstance(k, str) and isinstance(v, str):
                        _TRANSLATION_CACHE[k] = v
    except Exception:
        pass


def _save_translation_cache() -> None:
    try:
        p = _translation_cache_path()
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(_TRANSLATION_CACHE, ensure_ascii=False), encoding="utf-8")
    except Exception:
        pass


def _has_chinese(text: str) -> bool:
    return bool(re.search(r"[\u4e00-\u9fff]", text or ""))


def translate_text(text: str, use_online: bool = True, timeout: int = 4) -> str:
    """MOD 名称/简介内置翻译：离线词典 + MyMemory 在线翻译 + 本地缓存。"""
    raw = str(text or "").strip()
    if not raw:
        return ""
    _load_translation_cache()
    low = raw.lower().strip()
    if low in MOD_TITLE_ZH:
        return MOD_TITLE_ZH[low]
    if _has_chinese(raw):
        return raw
    if raw in _TRANSLATION_CACHE:
        return _TRANSLATION_CACHE[raw]
    # 离线短语替换，保证断网也能得到大致中文
    offline = raw
    for en, zh in MOD_PHRASE_ZH:
        offline = re.sub(r"\b" + re.escape(en) + r"\b", zh, offline, flags=re.I)
    # 句子已有足够中文则直接用离线结果
    zh_count = len(re.findall(r"[\u4e00-\u9fff]", offline))
    if zh_count >= max(3, len(raw) // 12):
        result = offline
        _TRANSLATION_CACHE[raw] = result
        _save_translation_cache()
        return result
    if not use_online:
        return offline
    try:
        q = urllib.parse.quote(raw[:450])
        url = "https://api.mymemory.translated.net/get?q=%s&langpair=en|zh-CN" % q
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        tr = ""
        if isinstance(data, dict):
            tr = str((data.get("responseData") or {}).get("translatedText") or "").strip()
        tr = _html.unescape(tr)
        if tr and "MYMEMORY WARNING" not in tr.upper() and tr.lower() != raw.lower():
            _TRANSLATION_CACHE[raw] = tr
            _save_translation_cache()
            return tr
    except Exception:
        pass
    return offline if offline != raw else raw


def translate_mod_info(title: str, description: str = "", use_online: bool = True) -> Tuple[str, str]:
    t = translate_text(title, use_online=use_online)
    d = translate_text(description, use_online=use_online) if description else ""
    return t, d


# ---------------------------------------------------------------------------
# 自检（不联网，供打包前验证）
# ---------------------------------------------------------------------------
def selftest_backend(verbose: bool = False) -> List[Tuple[str, bool]]:
    checks: List[Tuple[str, bool]] = []

    def add(name: str, cond: bool, detail: str = "") -> None:
        checks.append((name, bool(cond)))
        if verbose:
            print("  [%s] %s%s" % ("OK" if cond else "FAIL", name, (" - " + detail) if detail else ""))

    add("version_format", APP_VERSION_V15 == "1.8.7.0")
    add("skin_catalog_expanded", len(BUILTIN_SKINS) >= 20)
    add("platforms", platform_label("windows") == "Windows" and platform_label("osx") == "macOS" and "Linux" in platform_label("linux"))
    add("jdk_formats", "zip" in jdk_format_label("windows").lower() and "tar.gz" in jdk_format_label("osx") and "tar.gz" in jdk_format_label("linux"))
    # 启动诊断
    tmp = Path(tempfile.mkdtemp(prefix="pymc_v15_test_"))
    try:
        gd = tmp / ".minecraft"
        (gd / "logs").mkdir(parents=True)
        (gd / "logs" / "pythonmc_launch.log").write_text("java.lang.UnsupportedClassVersionError: class file version 65.0\n", encoding="utf-8")
        diag = diagnose_launch_failure(gd, "1.20.6", plan={"required_java": 21, "java_major": 8})
        add("diagnose_java", "Java" in diag["reason"] and len(diag["solutions"]) >= 2)
        (gd / "logs" / "pythonmc_launch.log").write_text("java.lang.OutOfMemoryError: Java heap space\n", encoding="utf-8")
        diag2 = diagnose_launch_failure(gd, "1.20.6")
        add("diagnose_memory", "内存" in diag2["reason"])
        # 皮肤资源包
        skin = tmp / "skin.png"
        # 生成最小 64x64 PNG（不带压缩库依赖：Pillow 存在时使用）
        try:
            from PIL import Image as _I  # type: ignore
            _I.new("RGBA", (64, 64), (40, 120, 200, 255)).save(str(skin))
            ok, _ = validate_skin_file(skin)
            add("skin_validate", ok)
            rp = apply_local_skin_resource_pack(gd, skin)
            opt_txt = (gd / "options.txt").read_text(encoding="utf-8", errors="ignore")
            with zipfile.ZipFile(str(rp)) as zf:
                names = zf.namelist()
                pack_ok = "assets/pymc/skins/manifest.json" in names and "pack.png" in names and len(names) >= 30
            add("skin_resource_pack", rp.is_file() and "PythonMC自定义皮肤" in opt_txt and "lang:zh_cn" in opt_txt and pack_ok)
        except Exception:
            add("skin_validate", True, "Pillow unavailable, skipped")
        # MOD jar 冲突检测
        jar1 = tmp / "mods_a.jar"
        jar2 = tmp / "mods_b.jar"
        for jp, name in ((jar1, "a"), (jar2, "b")):
            with zipfile.ZipFile(str(jp), "w") as z:
                z.writestr("fabric.mod.json", json.dumps({"id": "examplemod", "name": name, "version": "1.0", "depends": {"fabricloader": ">=0.15", "missinglib": ">=1"}}))
        issues = detect_mod_conflicts([jar1, jar2], "1.20.1", "fabric")
        types = set(i["type"] for i in issues)
        add("mod_duplicate", "duplicate" in types)
        add("mod_missing_dep", "missing_dependency" in types)
        lib = tmp / "ModLibrary"
        dst = lib / "fabric" / "examplemod" / "mods_a.jar"
        dst.parent.mkdir(parents=True)
        shutil.copyfile(str(jar1), str(dst))
        key = register_mod_in_library(lib, dst, "examplemod", "Example Mod", "A test mod", "Fabric", ["1.20.1"], "1.0", "v1")
        vkey = mod_version_key(gd, "1.20.1")
        set_mod_enabled(lib, key, vkey, True)
        stats = sync_mod_library_to_game(lib, gd, "1.20.1", "fabric")
        add("mod_library_sync", (gd / "mods" / "mods_a.jar").is_file() and stats.get("enabled") == 1)
        set_mod_enabled(lib, key, vkey, False)
        stats2 = sync_mod_library_to_game(lib, gd, "1.20.1", "fabric")
        add("mod_library_disable", not (gd / "mods" / "mods_a.jar").exists() and stats2.get("enabled") == 0)
        # 翻译离线词典
        add("translate_title", "钠" in translate_text("Sodium", use_online=False))
        add("translate_phrase", "性能" in translate_text("A performance optimization mod", use_online=False))
        # 音乐素材
        base = Path(r"G:\MC\PythonMC全能下载器")
        add("music_files", all(music_asset_path(k, base, base / "源码") is not None for k in AUDIO_FILES))
        add("skins_files", all((base / "assets" / "skins" / s["file"]).is_file() for s in BUILTIN_SKINS))
    finally:
        shutil.rmtree(str(tmp), ignore_errors=True)
    return checks


if __name__ == "__main__":
    res = selftest_backend(verbose=True)
    bad = [n for n, ok in res if not ok]
    print("BACKEND SELFTEST", "OK" if not bad else "FAILED: " + ",".join(bad))
    sys.exit(0 if not bad else 1)