# -*- coding: utf-8 -*-
"""
PythonMC 全能下载器 · Windows 前置补丁助手
==========================================
用途：在 Windows 7 SP1 / Windows 8 / Windows 8.1 上自动检测并安装运行
Python 3.8 与本程序所需的系统前置补丁（UCRT、KB3063858、SHA-2 等）。

  * Windows 10 / 11：无需任何前置补丁，直接跳过。
  * Windows 7 SP1：KB3063858 / KB2999226 / KB4490628 / KB4474419(v3)
  * Windows 7 RTM（未装 SP1）：无法自动安装 SP1，会提示先安装 SP1。
  * Windows 8：KB3118401（来自微软官方 WindowsUCRT.zip）
  * Windows 8.1：KB3118401

参数：
  --check                只检测并打印结果（不下载不安装）
  --silent               静默模式（不输出，不暂停）
  --log PATH             指定日志文件
  --simulate OS          模拟系统做检测，例如 win7x64 / win7x86 / win81x64 / win8x64 / win10x64
  --reboot-notice        弹窗提示需要重启（由 RunOnce 调用）
  --test-download KB     仅下载指定 KB 的补丁到临时目录并校验大小（测试用）
  --msi PATH             指定安装完成后要自动打开的 MSI（默认查找同目录安装包）
  --no-open-msi          不自动打开 MSI（仅检查/测试时使用）
  --no-pause             结束时不等待按键

安装完成后（Win10/11 无需补丁时也会）自动打开同目录的
「PythonMC全能下载器_安装包.msi」；若补丁需要重启，则登记 RunOnce，
重启登录后自动打开安装程序。

说明：程序由 Python 3.8（32 位）打包，自带 UCRT 运行库，可在未打补丁的
Windows 7 SP1 上直接运行；补丁全部来自微软官方服务器。
"""
import ctypes
import glob
import os
import shutil
import ssl
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import winreg
import zipfile

APP_TITLE = "PythonMC 前置补丁助手"
VERSION = "1.1.0"
LOG_DIR_NAME = "PythonMC"
AUTO_OPENED_MSI = False
DEFAULT_MSI_NAME = "PythonMC全能下载器_安装包.msi"

# ---------------------------------------------------------------------------
# 微软官方补丁地址（全部 HTTPS）
# ---------------------------------------------------------------------------
URLS = {
    "KB3063858": {
        "x64": "https://download.microsoft.com/download/0/8/E/08E0386B-F6AF-4651-8D1B-C0A95D2731F0/Windows6.1-KB3063858-x64.msu",
        "x86": "https://download.microsoft.com/download/C/9/6/C96CD606-3E05-4E1C-B201-51211AE80B1E/Windows6.1-KB3063858-x86.msu",
    },
    "KB2999226": {
        "x64": "https://download.microsoft.com/download/1/1/5/11565a9a-ea09-4f0a-a57e-520d5d138140/Windows6.1-KB2999226-x64.msu",
        "x86": "https://download.microsoft.com/download/4/f/e/4fe73868-5edd-4b47-8b33-ce1bb7b2b16a/Windows6.1-KB2999226-x86.msu",
    },
    "KB4490628": {
        "x64": "https://catalog.s.download.windowsupdate.com/c/msdownload/update/software/secu/2019/03/windows6.1-kb4490628-x64_d3de52d6987f7c8bdc2c015dca69eac96047c76e.msu",
        "x86": "https://catalog.s.download.windowsupdate.com/c/msdownload/update/software/secu/2019/03/windows6.1-kb4490628-x86_3cdb3df55b9cd7ef7fcb24fc4e237ea287ad0992.msu",
    },
    "KB4474419": {
        "x64": "https://catalog.s.download.windowsupdate.com/c/msdownload/update/software/secu/2019/09/windows6.1-kb4474419-v3-x64_b5614c6cea5cb4e198717789633dca16308ef79c.msu",
        "x86": "https://catalog.s.download.windowsupdate.com/c/msdownload/update/software/secu/2019/09/windows6.1-kb4474419-v3-x86_0f687d50402790f340087c576886501b3223bec6.msu",
    },
    "KB3118401_81": {
        "x64": "https://download.microsoft.com/download/f/e/7/fe776f83-5c58-47f2-a8cf-9065fe6e2775/Windows8.1-KB3118401-x64.msu",
        "x86": "https://download.microsoft.com/download/5/e/8/5e888014-d156-44c8-a25b-ca30f0ccda9f/Windows8.1-KB3118401-x86.msu",
    },
    "UCRT_ZIP": "https://download.microsoft.com/download/3/1/1/311c06c1-f162-405c-b538-d9dc3a4007d1/WindowsUCRT.zip",
}
WIN8_ZIP_MEMBERS = {
    "x64": "Windows8-RT-KB3118401-x64.msu",
    "x86": "Windows8-RT-KB3118401-x86.msu",
}

WUSA_SUCCESS_CODES = {0, 3010, 1641, 2359302}
WUSA_REBOOT_CODES = {3010, 1641}
WUSA_CODE_TEXT = {
    0: "成功",
    3010: "成功（需要重启）",
    1641: "成功（已请求重启）",
    2359302: "补丁已安装，无需重复安装",
    5: "权限不足（需要管理员权限）",
    50: "系统不支持该补丁",
    87: "参数错误",
    2149842967: "该补丁不适用于当前系统",
    2149842976: "系统缺少先决更新",
    2148468767: "Windows 更新组件异常",
    2149842963: "补丁安装被阻止（可能已安装更高版本或需要先重启）",
    2149842944: "安装失败（0x800F0900，组件存储异常）",
}

# ---------------------------------------------------------------------------
# 全局状态
# ---------------------------------------------------------------------------
SILENT = False
CONSOLE_OK = True
LOG_PATH = None
LOG_FILE = None


def now_text():
    return time.strftime("%Y-%m-%d %H:%M:%S")


def default_log_path():
    base = os.environ.get("ProgramData") or os.environ.get("ALLUSERSPROFILE") or tempfile.gettempdir()
    folder = os.path.join(base, LOG_DIR_NAME)
    try:
        if not os.path.isdir(folder):
            os.makedirs(folder)
        return os.path.join(folder, "prereq.log")
    except Exception:
        return os.path.join(tempfile.gettempdir(), "PythonMC_prereq.log")


def init_log(path):
    global LOG_PATH, LOG_FILE
    LOG_PATH = path or default_log_path()
    try:
        folder = os.path.dirname(LOG_PATH)
        if folder and not os.path.isdir(folder):
            os.makedirs(folder)
        LOG_FILE = open(LOG_PATH, "a", encoding="gbk", errors="replace", newline="\r\n")
        LOG_FILE.write("\r\n===== %s %s (v%s) =====\r\n" % (APP_TITLE, now_text(), VERSION))
        LOG_FILE.flush()
    except Exception:
        LOG_FILE = None
        LOG_PATH = os.path.join(tempfile.gettempdir(), "PythonMC_prereq.log")


def log(msg):
    line = "[%s] %s" % (now_text(), msg)
    if LOG_FILE is not None:
        try:
            LOG_FILE.write(line + "\r\n")
            LOG_FILE.flush()
        except Exception:
            pass
    out(line)


def file_log(msg):
    """只写日志文件，不打断控制台进度条。"""
    line = "[%s] %s" % (now_text(), msg)
    if LOG_FILE is not None:
        try:
            LOG_FILE.write(line + "\r\n")
            LOG_FILE.flush()
        except Exception:
            pass


def out(msg, force=False):
    global CONSOLE_OK
    if SILENT and not force:
        return
    if not CONSOLE_OK or sys.stdout is None:
        return
    try:
        sys.stdout.write(msg + "\n")
        sys.stdout.flush()
    except Exception:
        CONSOLE_OK = False


def raw_out(text):
    global CONSOLE_OK
    if SILENT:
        return
    if not CONSOLE_OK or sys.stdout is None:
        return
    try:
        sys.stdout.write(text)
        sys.stdout.flush()
    except Exception:
        CONSOLE_OK = False


def write_status(status):
    """把本次检测/安装结果写到 ProgramData 下，方便安装器或用户查看。"""
    try:
        folder = os.path.dirname(LOG_PATH) if LOG_PATH else (os.environ.get("ProgramData") or tempfile.gettempdir())
        path = os.path.join(folder, "prereq_status.txt")
        with open(path, "w", encoding="gbk", errors="replace", newline="\r\n") as f:
            f.write(status + "\r\n")
            f.write("time=" + now_text() + "\r\n")
            f.write("log=" + (LOG_PATH or "") + "\r\n")
    except Exception:
        pass


# ---------------------------------------------------------------------------
# 系统信息
# ---------------------------------------------------------------------------
def detect_real_os():
    """返回 (family, arch, build, sp_major, desc)"""
    v = sys.getwindowsversion()
    major, minor, build = v.major, v.minor, v.build
    sp = getattr(v, "service_pack_major", 0)
    arch_env = (os.environ.get("PROCESSOR_ARCHITEW6432") or os.environ.get("PROCESSOR_ARCHITECTURE") or os.environ.get("PROCESSOR_ARCHITECTURE") or "")
    if not arch_env:
        import platform
        arch_env = platform.machine()
    arch = "x64" if arch_env.upper() in ("AMD64", "X86_64", "IA64", "ARM64") else "x86"
    if major == 6 and minor == 1:
        if build >= 7601:
            family = "win7"
            desc = "Windows 7 SP1"
        else:
            family = "win7_rtm"
            desc = "Windows 7 RTM（未安装 SP1）"
    elif major == 6 and minor == 2:
        family = "win8"
        desc = "Windows 8"
    elif major == 6 and minor == 3:
        family = "win81"
        desc = "Windows 8.1"
    elif major >= 10:
        family = "win10"
        desc = "Windows 10 / 11"
    else:
        family = "other"
        desc = "Windows %s.%s (build %s)" % (major, minor, build)
    return family, arch, build, sp, desc


def parse_simulate(text):
    t = (text or "").lower().replace(" ", "")
    arch = "x86" if "x86" in t or "32" in t else "x64"
    if t.startswith("win7rtm") or "win7_rtm" in t:
        return "win7_rtm", arch, 7600, 0, "Windows 7 RTM（模拟）"
    if t.startswith("win7"):
        return "win7", arch, 7601, 1, "Windows 7 SP1（模拟）"
    if t.startswith("win8.1") or t.startswith("win81"):
        return "win81", arch, 9600, 0, "Windows 8.1（模拟）"
    if t.startswith("win8"):
        return "win8", arch, 9200, 0, "Windows 8（模拟）"
    if t.startswith("win10") or t.startswith("win11"):
        return "win10", arch, 19045, 0, "Windows 10 / 11（模拟）"
    return "other", arch, 0, 0, "未知系统（模拟）"


# ---------------------------------------------------------------------------
# 检测已安装补丁
# ---------------------------------------------------------------------------
def has_set_default_dll_directories():
    """KB2533623 / KB3063858 带来的 kernel32 导出函数。"""
    try:
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        getattr(kernel32, "SetDefaultDllDirectories")
        return True
    except Exception:
        return False


def system_has_ucrt(os_arch):
    """检查系统目录中的 ucrtbase.dll（32 位和 64 位两侧都必须存在）。"""
    windir = os.environ.get("SystemRoot") or r"C:\Windows"
    candidates = []
    if os_arch == "x64":
        # 32 位 Python 进程看到的 System32 是 SysWOW64，64 位真实目录要用 Sysnative
        if os.environ.get("PROCESSOR_ARCHITEW6432"):
            real_sys32 = os.path.join(windir, "Sysnative")
        else:
            real_sys32 = os.path.join(windir, "System32")
        candidates.append(os.path.join(real_sys32, "ucrtbase.dll"))
        candidates.append(os.path.join(windir, "SysWOW64", "ucrtbase.dll"))
    else:
        candidates.append(os.path.join(windir, "System32", "ucrtbase.dll"))
    for p in candidates:
        if not os.path.isfile(p):
            return False
    return True


def cbs_package_exists(kb):
    """通过 CBS 注册表或 servicing 目录判断某个 KB 是否已安装。"""
    names = []
    try:
        access = winreg.KEY_READ | winreg.KEY_WOW64_64KEY
        try:
            key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,
                                 r"SOFTWARE\Microsoft\Windows\CurrentVersion\Component Based Servicing\Packages",
                                 0, access)
        except OSError:
            key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,
                                 r"SOFTWARE\Microsoft\Windows\CurrentVersion\Component Based Servicing\Packages",
                                 0, winreg.KEY_READ)
        with key:
            i = 0
            while True:
                try:
                    names.append(winreg.EnumKey(key, i))
                except OSError:
                    break
                i += 1
    except Exception:
        pass
    prefix = "package_for_" + kb.lower()
    for n in names:
        if n.lower().startswith(prefix):
            return True
    # 注册表读不到时退回到 servicing\Packages 文件检查
    try:
        windir = os.environ.get("SystemRoot") or r"C:\Windows"
        pattern = os.path.join(windir, "servicing", "Packages", "Package_for_%s*.mum" % kb)
        if glob.glob(pattern):
            return True
    except Exception:
        pass
    return False


def get_missing_patches(family, arch, simulate_missing=None, real_check=True):
    """返回需要安装的补丁列表。每项为 dict。"""
    sim_set = None
    if simulate_missing:
        sim_set = set(x.strip().upper() for x in simulate_missing.split(",") if x.strip())

    def missing(kb, real_missing):
        if sim_set is not None:
            return kb.upper() in sim_set
        return real_missing

    result = []
    if family == "win7":
        # 1. KB3063858（DLL 搜索路径更新，Python 3.8 必需）
        m = missing("KB3063858", real_check and not has_set_default_dll_directories())
        if m:
            result.append({
                "kb": "KB3063858", "desc": "DLL 搜索目录更新（Python 3.8 必需）",
                "url": URLS["KB3063858"][arch], "name": "Windows6.1-KB3063858-%s.msu" % arch,
                "reboot_always": False,
            })
        # 2. KB2999226（Universal C Runtime）
        m = missing("KB2999226", real_check and not system_has_ucrt(arch))
        if m:
            result.append({
                "kb": "KB2999226", "desc": "Universal C Runtime 通用运行库",
                "url": URLS["KB2999226"][arch], "name": "Windows6.1-KB2999226-%s.msu" % arch,
                "reboot_always": False,
            })
        # 3. KB4490628（SHA-2 服务堆栈更新）
        m = missing("KB4490628", real_check and not cbs_package_exists("KB4490628"))
        if m:
            result.append({
                "kb": "KB4490628", "desc": "服务堆栈更新（安装 SHA-2 补丁的前置）",
                "url": URLS["KB4490628"][arch], "name": "Windows6.1-KB4490628-%s.msu" % arch,
                "reboot_always": False,
            })
        # 4. KB4474419（SHA-2 代码签名支持）
        m = missing("KB4474419", real_check and not cbs_package_exists("KB4474419"))
        if m:
            result.append({
                "kb": "KB4474419", "desc": "SHA-2 代码签名支持（v3）",
                "url": URLS["KB4474419"][arch], "name": "Windows6.1-KB4474419-v3-%s.msu" % arch,
                "reboot_always": True,
            })
    elif family == "win81":
        m = missing("KB3118401", real_check and not system_has_ucrt(arch))
        if m:
            result.append({
                "kb": "KB3118401", "desc": "Universal C Runtime 通用运行库（Windows 8.1）",
                "url": URLS["KB3118401_81"][arch], "name": "Windows8.1-KB3118401-%s.msu" % arch,
                "reboot_always": False,
            })
    elif family == "win8":
        m = missing("KB3118401", real_check and not system_has_ucrt(arch))
        if m:
            result.append({
                "kb": "KB3118401", "desc": "Universal C Runtime 通用运行库（Windows 8）",
                "url": URLS["UCRT_ZIP"], "name": "WindowsUCRT.zip",
                "member": WIN8_ZIP_MEMBERS[arch], "reboot_always": False,
            })
    return result


# ---------------------------------------------------------------------------
# 下载与安装
# ---------------------------------------------------------------------------
def human_size(n):
    if n >= 1073741824:
        return "%.2f GB" % (n / 1073741824.0)
    if n >= 1048576:
        return "%.1f MB" % (n / 1048576.0)
    if n >= 1024:
        return "%.0f KB" % (n / 1024.0)
    return "%d B" % n


def make_ssl_context():
    try:
        ctx = ssl.create_default_context()
        return ctx
    except Exception:
        return None


def response_open(url, timeout=30):
    req = urllib.request.Request(url, headers={
        "User-Agent": "Mozilla/5.0 (Windows NT 6.1) PythonMC-Prereq/1.0",
        "Accept": "*/*",
    })
    ctx = make_ssl_context()
    try:
        if ctx is not None:
            return urllib.request.urlopen(req, timeout=timeout, context=ctx)
        return urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.URLError as e:
        # 老系统可能缺少根证书或 TLS 中间证书：微软官方固定地址，退化为不校验证书再试一次
        reason = str(getattr(e, "reason", e))
        if "SSL" in reason.upper() or "CERTIFICATE" in reason.upper() or "TLS" in reason.upper():
            log("HTTPS 证书校验失败（%s），改用兼容模式重试官方地址" % reason[:120])
            insecure = ssl._create_unverified_context()
            return urllib.request.urlopen(req, timeout=timeout, context=insecure)
        raise


def download_file(url, dest, label):
    log("开始下载 %s" % label)
    log("地址: %s" % url)
    last_err = None
    for attempt in (1, 2):
        try:
            resp = response_open(url)
            total = 0
            try:
                total = int(resp.headers.get("Content-Length") or 0)
            except Exception:
                total = 0
            done = 0
            last_pct = -1
            start = time.time()
            with open(dest, "wb") as f:
                while True:
                    chunk = resp.read(65536)
                    if not chunk:
                        break
                    f.write(chunk)
                    done += len(chunk)
                    if total > 0:
                        frac = min(1.0, done / float(total))
                        if not SILENT and CONSOLE_OK:
                            width = 28
                            filled = int(width * frac)
                            bar = "#" * filled + "-" * (width - filled)
                            raw_out("\r  [%s] %5.1f%%  %s / %s" % (bar, frac * 100.0, human_size(done), human_size(total)))
                        pct = int(frac * 100)
                        if pct >= last_pct + 25 or pct >= 100:
                            if pct >= last_pct + 25:
                                file_log("  下载进度 %d%% (%s / %s)" % (pct, human_size(done), human_size(total)))
                                last_pct = pct
                    else:
                        if not SILENT and CONSOLE_OK and done % (1024 * 1024) < 65536:
                            raw_out("\r  已下载 %s" % human_size(done))
            resp.close()
            if not SILENT and CONSOLE_OK:
                raw_out("\n")
            if done < 1024 or total and done != total:
                raise IOError("下载不完整：%s / %s" % (done, total))
            log("下载完成：%s（%s，用时 %.1f 秒）" % (label, human_size(done), time.time() - start))
            return True
        except Exception as e:
            last_err = e
            if not SILENT and CONSOLE_OK:
                raw_out("\n")
            log("第 %d 次下载失败：%s" % (attempt, e))
            time.sleep(2)
    log("下载失败：%s（%s）" % (label, last_err))
    return False


def wusa_path():
    windir = os.environ.get("SystemRoot") or r"C:\Windows"
    if os.environ.get("PROCESSOR_ARCHITEW6432"):
        p = os.path.join(windir, "Sysnative", "wusa.exe")
        if os.path.isfile(p):
            return p
    return os.path.join(windir, "System32", "wusa.exe")


def install_msu(path, kb):
    exe = wusa_path()
    log("开始安装 %s：%s /quiet /norestart" % (kb, path))
    if not os.path.isfile(exe):
        log("找不到 wusa.exe：%s" % exe)
        return None
    try:
        proc = subprocess.Popen([exe, path, "/quiet", "/norestart"],
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception as e:
        log("启动 wusa.exe 失败：%s" % e)
        return None
    try:
        rc = proc.wait()
    except KeyboardInterrupt:
        log("用户中断安装")
        try:
            proc.terminate()
        except Exception:
            pass
        return None
    desc = WUSA_CODE_TEXT.get(rc, "未知返回码")
    log("%s 安装结束：返回码 %s (0x%08X)，%s" % (kb, rc, rc & 0xFFFFFFFF, desc))
    return rc


def schedule_reboot_notice():
    """写 RunOnce：重启登录后弹窗提示（不自动重启电脑）。"""
    try:
        exe = os.path.abspath(sys.executable if getattr(sys, "frozen", False) else sys.argv[0])
        cmd = '"%s" --reboot-notice' % exe
        key_path = r"SOFTWARE\Microsoft\Windows\CurrentVersion\RunOnce"
        try:
            key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, key_path, 0,
                                 winreg.KEY_SET_VALUE | winreg.KEY_WOW64_64KEY)
        except OSError:
            key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, key_path, 0, winreg.KEY_SET_VALUE)
        with key:
            winreg.SetValueEx(key, "PythonMCPrereqNotice", 0, winreg.REG_SZ, cmd)
        log("已登记重启后提示：%s" % cmd)
    except Exception as e:
        log("登记重启提示失败：%s" % e)


def show_reboot_notice():
    text = ("Windows 前置补丁已安装完成。\n\n"
            "请重启电脑，让补丁完全生效；重启登录后会自动打开「PythonMC 全能下载器」安装程序。\n"
            "如果安装程序没有自动打开，请手动双击同目录的安装包 .msi 文件。")
    try:
        ctypes.windll.user32.MessageBoxW(0, text, "PythonMC 安装提示", 0x40 | 0x10000 | 0x40000)
    except Exception:
        try:
            import tkinter
            from tkinter import messagebox
            root = tkinter.Tk()
            root.withdraw()
            messagebox.showinfo("PythonMC 安装提示", text)
            root.destroy()
        except Exception:
            pass


def app_dir():
    """返回助手 exe（或脚本）所在目录。"""
    if getattr(sys, "frozen", False):
        return os.path.dirname(os.path.abspath(sys.executable))
    return os.path.dirname(os.path.abspath(__file__))


def resolve_msi_path(explicit=None):
    """查找要自动打开的 MSI：优先 --msi 参数，其次同目录默认文件名，再扫描同目录 *.msi。"""
    if explicit:
        p = os.path.abspath(os.path.expanduser(explicit))
        if os.path.isfile(p):
            return p
        log("指定的安装包不存在：%s" % p)
        return ""
    base = app_dir()
    candidates = [os.path.join(base, DEFAULT_MSI_NAME)]
    try:
        for fn in sorted(os.listdir(base)):
            if fn.lower().endswith(".msi"):
                candidates.append(os.path.join(base, fn))
    except Exception:
        pass
    seen = set()
    for c in candidates:
        key = os.path.normcase(os.path.abspath(c))
        if key in seen:
            continue
        seen.add(key)
        if os.path.isfile(c):
            return os.path.abspath(c)
    return ""


def launch_msi_installer(msi_path):
    """使用系统默认方式打开 MSI 安装向导；成功返回 True。"""
    global AUTO_OPENED_MSI
    if not msi_path or not os.path.isfile(msi_path):
        log("未找到安装包 MSI，无法自动打开。")
        out("  未找到安装包：请把本助手与「%s」放在同一文件夹后重新运行。" % DEFAULT_MSI_NAME)
        return False
    log("正在自动打开安装包：%s" % msi_path)
    out("")
    out("  前置检查完成，正在自动打开安装程序：")
    out("  %s" % msi_path)
    try:
        if os.name == "nt":
            os.startfile(msi_path)  # type: ignore[attr-defined]
        else:
            subprocess.Popen(["msiexec.exe", "/i", msi_path])
        AUTO_OPENED_MSI = True
        log("已打开安装包。")
        return True
    except Exception as e:
        log("os.startfile 打开失败：%s，尝试 msiexec" % e)
        try:
            subprocess.Popen(["msiexec.exe", "/i", msi_path])
            AUTO_OPENED_MSI = True
            log("已通过 msiexec 打开安装包。")
            return True
        except Exception as e2:
            log("自动打开安装包失败：%s" % e2)
            out("  自动打开安装程序失败，请手动双击：%s" % msi_path)
            return False


def schedule_msi_after_reboot(msi_path):
    """补丁需要重启时：登记 RunOnce，重启登录后自动打开 MSI 安装向导。"""
    if not msi_path or not os.path.isfile(msi_path):
        log("未找到安装包，无法登记重启后自动安装。")
        return False
    cmd = 'msiexec.exe /i "%s"' % msi_path
    key_path = r"SOFTWARE\Microsoft\Windows\CurrentVersion\RunOnce"
    written = False
    for root, flags in ((winreg.HKEY_LOCAL_MACHINE, winreg.KEY_SET_VALUE | winreg.KEY_WOW64_64KEY),
                        (winreg.HKEY_LOCAL_MACHINE, winreg.KEY_SET_VALUE),
                        (winreg.HKEY_CURRENT_USER, winreg.KEY_SET_VALUE)):
        try:
            key = winreg.OpenKey(root, key_path, 0, flags)
            with key:
                winreg.SetValueEx(key, "PythonMCInstallAfterReboot", 0, winreg.REG_SZ, cmd)
            written = True
            break
        except Exception:
            continue
    if written:
        log("已登记重启后自动打开安装包：%s" % cmd)
        out("  已登记：重启电脑并登录后，会自动打开安装程序。")
    else:
        log("登记重启后自动打开安装包失败。")
        out("  登记重启后自动打开失败，请重启后手动运行：%s" % msi_path)
    return written


def is_admin():
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return True


def relaunch_as_admin(argv):
    """以管理员身份重新启动本程序；返回是否成功发起。"""
    try:
        if getattr(sys, "frozen", False):
            exe = os.path.abspath(sys.executable)
            params = subprocess.list2cmdline(list(argv))
            workdir = app_dir()
        else:
            exe = sys.executable
            params = subprocess.list2cmdline([os.path.abspath(__file__)] + list(argv))
            workdir = app_dir()
        rc = ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, workdir, 1)
        return int(rc) > 32
    except Exception as e:
        log("请求管理员权限失败：%s" % e)
        return False


def cleanup_temp(folder):
    try:
        shutil.rmtree(folder, ignore_errors=True)
    except Exception:
        pass


def process_patches(missing, interactive=True):
    """下载并安装所有缺失补丁。返回 (status, exit_code)"""
    if not missing:
        return "OK", 0

    tmp = tempfile.mkdtemp(prefix="pymc_prereq_")
    log("临时目录：%s" % tmp)
    any_fail = False
    reboot_required = False
    installed_any = False

    try:
        for idx, item in enumerate(missing, 1):
            kb = item["kb"]
            out("")
            log("[%d/%d] 准备安装 %s：%s" % (idx, len(missing), kb, item["desc"]))
            dest = os.path.join(tmp, item["name"])
            if not download_file(item["url"], dest, "%s（%s）" % (kb, item["desc"])):
                any_fail = True
                continue

            msu_path = dest
            if item.get("member"):
                try:
                    with zipfile.ZipFile(dest) as zf:
                        member = item["member"]
                        extract_to = os.path.join(tmp, "extracted")
                        if not os.path.isdir(extract_to):
                            os.makedirs(extract_to)
                        zf.extract(member, extract_to)
                        msu_path = os.path.join(extract_to, member)
                    log("已从压缩包提取：%s" % item["member"])
                except Exception as e:
                    log("解压 %s 失败：%s" % (item["name"], e))
                    any_fail = True
                    continue

            rc = install_msu(msu_path, kb)
            if rc is None or rc not in WUSA_SUCCESS_CODES:
                log("%s 安装失败，返回码：%s" % (kb, rc))
                any_fail = True
            else:
                installed_any = True
                if rc in WUSA_REBOOT_CODES or item.get("reboot_always"):
                    reboot_required = True
            try:
                os.remove(dest)
            except Exception:
                pass
    finally:
        cleanup_temp(tmp)

    if any_fail:
        return "FAILED", 1
    if reboot_required:
        schedule_reboot_notice()
        return "REBOOT_REQUIRED", 3
    if installed_any:
        return "OK_INSTALLED", 0
    return "OK", 0


def main(argv=None):
    global SILENT
    argv = list(sys.argv[1:] if argv is None else argv)

    if "--reboot-notice" in argv:
        show_reboot_notice()
        return 0

    # 参数解析
    check_only = "--check" in argv
    silent = "--silent" in argv
    no_pause = "--no-pause" in argv
    simulate = None
    simulate_missing = None
    log_arg = None
    test_download = None
    msi_arg = None
    no_open_msi = "--no-open-msi" in argv
    i = 0
    while i < len(argv):
        a = argv[i]
        if a == "--simulate" and i + 1 < len(argv):
            simulate = argv[i + 1]; i += 2; continue
        if a == "--simulate-missing" and i + 1 < len(argv):
            simulate_missing = argv[i + 1]; i += 2; continue
        if a == "--log" and i + 1 < len(argv):
            log_arg = argv[i + 1]; i += 2; continue
        if a == "--test-download" and i + 1 < len(argv):
            test_download = argv[i + 1]; i += 2; continue
        if a == "--msi" and i + 1 < len(argv):
            msi_arg = argv[i + 1]; i += 2; continue
        i += 1

    def open_installer_after_prereq():
        if no_open_msi:
            return True
        msi = resolve_msi_path(msi_arg)
        return launch_msi_installer(msi)

    # MSI 自定义动作没有控制台：自动静默
    try:
        has_console = bool(ctypes.windll.kernel32.GetConsoleWindow())
    except Exception:
        has_console = True
    if not has_console and not (check_only or simulate or test_download):
        silent = True
    SILENT = silent

    init_log(log_arg)

    # 测试下载模式
    if test_download:
        fam, arch, build, sp, desc = detect_real_os() if not simulate else parse_simulate(simulate)
        key = test_download.upper()
        if key == "KB3118401":
            item = {"kb": "KB3118401", "desc": "test", "url": URLS["KB3118401_81"][arch],
                    "name": "Windows8.1-KB3118401-%s.msu" % arch}
        elif key in URLS:
            item = {"kb": key, "desc": "test", "url": URLS[key][arch], "name": "%s-%s.msu" % (key, arch)}
        else:
            log("未知的 KB：%s" % test_download)
            return 2
        tmp = tempfile.mkdtemp(prefix="pymc_test_")
        try:
            ok = download_file(item["url"], os.path.join(tmp, item["name"]), "%s 测试下载" % key)
            log("测试下载%s" % ("成功" if ok else "失败"))
            return 0 if ok else 1
        finally:
            cleanup_temp(tmp)

    if simulate:
        family, arch, build, sp, desc = parse_simulate(simulate)
        real_check = False
    else:
        family, arch, build, sp, desc = detect_real_os()
        real_check = True

    log("系统：%s，架构：%s，build：%s，Service Pack：%s" % (desc, arch, build, sp))
    out("")
    out("============================================================")
    out("  %s v%s" % (APP_TITLE, VERSION))
    out("============================================================")
    out("  当前系统：%s（%s）" % (desc, "64 位" if arch == "x64" else "32 位"))
    out("")

    if family == "win10":
        log("Windows 10 / 11 无需前置补丁，跳过。")
        out("  Windows 10 / 11 已内置所需组件，无需安装前置补丁。")
        write_status("OK")
        if check_only:
            return 0
        ok = open_installer_after_prereq()
        return 0 if ok else 1

    if family in ("win7_rtm", "other"):
        if family == "win7_rtm":
            msg = "检测到 Windows 7 但还没有安装 SP1（Service Pack 1）。请先安装 Windows 7 SP1，再运行本程序。"
        else:
            msg = "当前系统版本较旧或未知（已支持 Windows 7 SP1 / 8 / 8.1 / 10 / 11）。"
        log(msg)
        out("  " + msg)
        write_status("UNSUPPORTED")
        return 2

    missing = get_missing_patches(family, arch, simulate_missing, real_check)
    if simulate and simulate_missing is None:
        # 模拟模式下将所有补丁视为缺失，便于查看计划
        missing = get_missing_patches(family, arch, ",".join(["KB3063858", "KB2999226", "KB4490628", "KB4474419", "KB3118401"]).strip(","), False)

    if not missing:
        log("前置检查通过：所需补丁均已安装，无需操作。")
        out("  前置检查通过：所需补丁均已安装，无需操作。")
        write_status("OK")
        if check_only:
            return 0
        ok = open_installer_after_prereq()
        return 0 if ok else 1

    out("  需要安装以下前置补丁（共 %d 个）：" % len(missing))
    for j, item in enumerate(missing, 1):
        out("   [%d] %s  %s" % (j, item["kb"], item["desc"]))
        out("       来源: %s" % item["url"])
        if item.get("member"):
            out("       压缩包内文件: %s" % item["member"])
    out("")
    log("缺失补丁：%s" % ", ".join(x["kb"] for x in missing))
    log("缺失补丁数量：%d" % len(missing))

    if check_only:
        out("  （--check 仅检测，不下载不安装）")
        write_status("MISSING:" + ",".join(x["kb"] for x in missing))
        return 0

    if real_check and not is_admin():
        out("  安装前置补丁需要管理员权限，正在请求以管理员身份重新启动本助手…")
        log("当前不是管理员权限，尝试通过 UAC 提升权限并重新启动。")
        if relaunch_as_admin(argv):
            return 0
        out("  未能获取管理员权限，请右键点击本助手，选择「以管理员身份运行」。")
        write_status("FAILED")
        return 5

    status, code = process_patches(missing)
    log("处理结果：%s（退出码 %d）" % (status, code))
    out("")
    if status == "OK_INSTALLED":
        out("  所有前置补丁已安装完成。")
        write_status("OK")
        ok = open_installer_after_prereq()
        return 0 if ok else 1
    if status == "REBOOT_REQUIRED":
        out("  前置补丁已安装，需要重启电脑才能完全生效。")
        out("  不自动重启电脑，请自行保存工作后重启；重启登录后会自动打开安装程序。")
        write_status("REBOOT_REQUIRED")
        if not no_open_msi:
            msi = resolve_msi_path(msi_arg)
            if msi:
                schedule_msi_after_reboot(msi)
            else:
                log("未找到安装包 MSI，无法登记重启后自动打开。")
                out("  未找到安装包：请把本助手与「%s」放在同一文件夹后重新运行。" % DEFAULT_MSI_NAME)
        return 3
    if status == "FAILED":
        out("  有补丁下载或安装失败，请查看日志：%s" % LOG_PATH)
        out("  可尝试以管理员身份重新运行本助手，或先安装 Windows Update 后重试。")
        write_status("FAILED")
        return 1
    write_status("OK")
    ok = open_installer_after_prereq()
    return 0 if ok else 1


if __name__ == "__main__":
    try:
        rc = main()
    except Exception:
        import traceback
        try:
            log("发生未处理异常：\n" + traceback.format_exc())
        except Exception:
            pass
        rc = 1
    # 交互式双击运行时等待回车，方便查看结果
    try:
        interactive = (not SILENT) and (sys.stdin is not None) and bool(ctypes.windll.kernel32.GetConsoleWindow())
        if interactive and "--no-pause" not in sys.argv and "--check" not in sys.argv and not AUTO_OPENED_MSI and not any(x in sys.argv for x in ("--reboot-notice", "--test-download")):
            try:
                input("\n按回车键关闭...")
            except Exception:
                pass
    except Exception:
        pass
    try:
        if LOG_FILE is not None:
            LOG_FILE.close()
    except Exception:
        pass
    sys.exit(rc)