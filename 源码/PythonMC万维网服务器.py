# -*- coding: utf-8 -*-
"""PythonMC 万维网服务器（独立 EXE）
一个专门用来把文件夹共享到万维网 / 局域网浏览器下载的轻量 HTTP 服务器。
支持：图形界面、端口占用自动切换、目录浏览、文件下载、局域网与外网访问链接复制、
管理员运行时自动放行 Windows 防火墙、深色 / 白色网页主题。
"""
from __future__ import annotations

import ctypes
import errno
import html
import io
import os
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

APP_NAME = "PythonMC 万维网服务器"
APP_VERSION = "1.0.0"


def human_size(n: Any) -> str:
    try:
        v = float(n or 0)
    except Exception:
        return "未知"
    if v < 1024:
        return "%d B" % int(v)
    for unit, div in (("KB", 1024.0), ("MB", 1024.0 ** 2), ("GB", 1024.0 ** 3), ("TB", 1024.0 ** 4)):
        v2 = v / div
        if v2 < 1024.0 or unit == "TB":
            return "%.1f %s" % (v2, unit)
    return "%.1f TB" % v


def local_ipv4_addresses() -> List[str]:
    ips: List[str] = []
    try:
        host = socket.gethostname()
        for item in socket.getaddrinfo(host, None, socket.AF_INET):
            ip = item[4][0]
            if ip and not ip.startswith("127.") and ip not in ips:
                ips.append(ip)
    except Exception:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(("223.5.5.5", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127.") and ip not in ips:
                ips.insert(0, ip)
        finally:
            s.close()
    except Exception:
        pass
    return ips


def is_admin() -> bool:
    try:
        if os.name == "nt":
            return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        pass
    return False


def add_firewall_rule(port: int) -> Tuple[bool, str]:
    if os.name != "nt":
        return False, "非 Windows 系统，请自行放行 TCP 端口 %d" % port
    if not is_admin():
        return False, "当前不是管理员，无法自动放行防火墙；请右键以管理员身份运行本程序。"
    try:
        name = "PythonMC Web Server %d" % port
        for action in ("delete", "add"):
            cmd = ["netsh", "advfirewall", "firewall", action, "rule", "name=" + name]
            if action == "add":
                cmd += ["dir=in", "action=allow", "protocol=TCP", "localport=%d" % port,
                        "profile=any", "remoteip=any", "enable=yes"]
            subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                           creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0), timeout=12)
        return True, "已在 Windows 防火墙放行 TCP %d 端口（任何网络配置文件）" % port
    except Exception as e:
        return False, "防火墙放行失败：%s" % e


class _ReusableThreadingHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def make_handler(root_getter: Any):
    class Handler(BaseHTTPRequestHandler):
        server_version = "PythonMCWeb/%s" % APP_VERSION
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: Any) -> None:  # noqa: A003
            try:
                root_getter.log("[HTTP] " + (fmt % args))
            except Exception:
                pass

        def _send(self, status: int, ctype: str, body: bytes, extra: Optional[Dict[str, str]] = None) -> None:
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-cache")
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                try:
                    self.wfile.write(body)
                except Exception:
                    pass

        def _send_file(self, path: Path, download: bool) -> None:
            try:
                st = path.stat()
                self.send_response(200)
                ctype = "application/octet-stream"
                if path.suffix.lower() in (".html", ".htm"):
                    ctype = "text/html; charset=utf-8"
                elif path.suffix.lower() in (".txt", ".md", ".json", ".yml", ".yaml", ".py", ".log", ".properties"):
                    ctype = "text/plain; charset=utf-8"
                elif path.suffix.lower() in (".png", ".jpg", ".jpeg", ".gif", ".webp"):
                    ctype = "image/" + ("jpeg" if path.suffix.lower() in (".jpg", ".jpeg") else path.suffix.lower()[1:])
                elif path.suffix.lower() in (".zip", ".jar", ".msi", ".exe", ".7z", ".rar"):
                    ctype = "application/octet-stream"
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(st.st_size))
                self.send_header("Last-Modified", self.date_time_string(st.st_mtime))
                if download:
                    name = urllib.parse.quote(path.name)
                    self.send_header("Content-Disposition", "attachment; filename*=UTF-8''" + name)
                self.send_header("Accept-Ranges", "bytes")
                self.end_headers()
                if self.command == "HEAD":
                    return
                with path.open("rb") as f:
                    while True:
                        chunk = f.read(1024 * 64)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError):
                pass
            except Exception as e:
                self._send(500, "text/plain; charset=utf-8", ("读取文件失败：%s" % e).encode("utf-8"))

        def _handle(self) -> None:
            try:
                parsed = urllib.parse.urlsplit(self.path)
                path_part = urllib.parse.unquote(parsed.path or "/")
                query = urllib.parse.parse_qs(parsed.query)
                theme = "light" if (query.get("theme", [""])[0] == "light") else "dark"
                root = Path(root_getter()).resolve()
                rel = path_part.lstrip("/\\")
                target = (root / rel).resolve()
                try:
                    target.relative_to(root)
                except Exception:
                    self._send(403, "text/html; charset=utf-8",
                               ("<h1>403 禁止访问</h1><p>路径超出共享目录范围。</p>").encode("utf-8"))
                    return
                if target.is_dir():
                    if not path_part.endswith("/"):
                        loc = urllib.parse.quote(path_part + "/")
                        if parsed.query:
                            loc += "?" + parsed.query
                        self.send_response(301)
                        self.send_header("Location", loc)
                        self.send_header("Content-Length", "0")
                        self.end_headers()
                        return
                    self._send(200, "text/html; charset=utf-8", self._render_listing(root, target, theme).encode("utf-8"))
                elif target.is_file():
                    download = query.get("dl", ["0"])[0] in ("1", "true", "yes")
                    self._send_file(target, download)
                else:
                    self._send(404, "text/html; charset=utf-8",
                               ("<!doctype html><meta charset='utf-8'><h1>404 页面不存在</h1>"
                                "<p>未找到：%s</p><p><a href='/'>返回首页</a></p>" % html.escape(path_part)).encode("utf-8"))
            except Exception as e:
                try:
                    self._send(500, "text/plain; charset=utf-8", ("服务器内部错误：%s" % e).encode("utf-8"))
                except Exception:
                    pass

        def do_GET(self) -> None:  # noqa: N802
            self._handle()

        def do_HEAD(self) -> None:  # noqa: N802
            self._handle()

        def _render_listing(self, root: Path, cur: Path, theme: str) -> str:
            if theme == "light":
                bg, card, text, sub, accent, border, hover = "#f5f7fb", "#ffffff", "#172033", "#5b6475", "#1565c0", "#dfe5ef", "#eef4ff"
            else:
                bg, card, text, sub, accent, border, hover = "#0f1420", "#171e2e", "#eef3ff", "#93a4c3", "#5ac8fa", "#26334d", "#202b40"
            rel = cur.relative_to(root)
            parts = [] if str(rel) == "." else list(rel.parts)
            crumbs = [("<a href='/?theme=%s'>%s</a>" % (theme, html.escape(root.name or "/")))]
            acc = ""
            for p in parts:
                acc += "/" + urllib.parse.quote(p)
                crumbs.append("<a href='%s/?theme=%s'>%s</a>" % (acc, theme, html.escape(p)))
            rows: List[Tuple[str, str, str, str]] = []
            if parts:
                parent = "/" + "/".join(urllib.parse.quote(x) for x in parts[:-1]) + "/"
                rows.append(("..", "返回上一级", "文件夹", "../"))
            try:
                entries = list(cur.iterdir())
                entries.sort(key=lambda p: (not p.is_dir(), p.name.lower()))
            except Exception:
                entries = []
            for p in entries:
                try:
                    is_dir = p.is_dir()
                    name = p.name + ("/" if is_dir else "")
                    href = urllib.parse.quote(p.name) + ("/" if is_dir else "")
                    if is_dir:
                        size = "文件夹"
                        rows.append((name, p.name, size, href))
                    else:
                        size = human_size(p.stat().st_size)
                        rows.append((name, p.name, size, href))
                except Exception:
                    continue
            trs = []
            for name, title, size, href in rows:
                trs.append(
                    "<tr><td><a class='name' href='%s?theme=%s'>%s</a></td><td class='size'>%s</td>"
                    "<td class='act'><a class='btn' href='%s?dl=1&theme=%s'>下载</a></td></tr>"
                    % (href, theme, html.escape(name), html.escape(size), href, theme))
            if not trs:
                trs.append("<tr><td colspan='3' class='empty'>这个文件夹是空的</td></tr>")
            other = "light" if theme == "dark" else "dark"
            theme_url = urllib.parse.quote("/" + str(rel).replace(".", "")) if str(rel) != "." else "/"
            return """<!doctype html><html lang='zh-CN'><head><meta charset='utf-8'>
<meta name='viewport' content='width=device-width,initial-scale=1'>
<title>%s · PythonMC 万维网服务器</title>
<style>
*{box-sizing:border-box}body{margin:0;font-family:'Segoe UI','Microsoft YaHei',sans-serif;background:%s;color:%s}
.wrap{max-width:1040px;margin:0 auto;padding:26px 16px 48px}
.hero{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:16px}
h1{font-size:22px;margin:0}.sub{color:%s;font-size:13px;margin-top:5px}
.tag{display:inline-block;padding:4px 10px;border-radius:999px;background:%s;color:%s;font-size:12px;margin-left:8px}
.card{background:%s;border:1px solid %s;border-radius:16px;overflow:hidden;box-shadow:0 10px 30px rgba(0,0,0,.12)}
.crumbs{padding:14px 18px;border-bottom:1px solid %s;font-size:14px;color:%s}
.crumbs a{color:%s;text-decoration:none}.crumbs a:hover{text-decoration:underline}
table{width:100%%;border-collapse:collapse}td{padding:13px 16px;border-bottom:1px solid %s;font-size:14px}
tr:hover td{background:%s}td.size{color:%s;white-space:nowrap;width:110px}
td.act{text-align:right;width:90px}.name{color:%s;text-decoration:none;font-weight:600}
.name:hover{color:%s;text-decoration:underline}.btn{display:inline-block;padding:5px 11px;border-radius:8px;border:1px solid %s;
color:%s;text-decoration:none;font-size:12px}.btn:hover{background:%s}
.empty{text-align:center;color:%s;padding:36px 0}.foot{margin-top:16px;color:%s;font-size:12px;text-align:center}
a.theme{color:%s;text-decoration:none;border:1px solid %s;padding:6px 12px;border-radius:9px;font-size:13px;background:%s}
</style></head><body><div class='wrap'>
<div class='hero'><div><h1>%s <span class='tag'>HTTP 文件共享</span></h1><div class='sub'>点击文件或文件夹即可浏览，点「下载」保存到本地</div></div>
<a class='theme' href='%s?theme=%s'>切换%s主题</a></div>
<div class='card'><div class='crumbs'>%s</div><table>%s</table></div>
<div class='foot'>PythonMC 万维网服务器 v%s · 仅共享所选目录内的文件</div>
</div></body></html>""" % (
                html.escape(root.name or "PythonMC"),
                bg, text, sub, card, accent, card, border, border, sub, accent, border,
                hover, sub, text, accent, border, accent, hover, sub, sub, accent, border, card,
                html.escape(root.name or "PythonMC 万维网服务器"), theme_url, other, "白色" if theme == "dark" else "深色",
                " / ".join(crumbs), "".join(trs), APP_VERSION)

    return Handler


class WebShare:
    def __init__(self) -> None:
        self.root: Optional[Path] = None
        self.port: int = 8080
        self.httpd: Optional[ThreadingHTTPServer] = None
        self.thread: Optional[threading.Thread] = None
        self.log_cb: Any = None

    def log(self, msg: str) -> None:
        if self.log_cb:
            try:
                self.log_cb(msg)
            except Exception:
                pass

    def _root(self) -> str:
        return str(self.root or Path.cwd())

    def start(self, root: Path, port: int, auto_shift: bool = True) -> Tuple[bool, int, str]:
        if self.httpd is not None:
            return False, self.port, "服务器已经在运行中"
        if not root.is_dir():
            return False, port, "共享目录不存在：%s" % root
        handler = make_handler(self._root)
        last_err = ""
        tries = 25 if auto_shift else 1
        srv = None
        used_port = port
        for i in range(tries):
            p = int(port) + i
            if p < 1 or p > 65535:
                break
            try:
                srv = _ReusableThreadingHTTPServer(("0.0.0.0", p), handler)
                used_port = p
                last_err = ""
                break
            except OSError as e:
                last_err = str(e)
                if e.errno not in (errno.EADDRINUSE, errno.EACCES, 10048, 10013):
                    time.sleep(0.05)
        if srv is None:
            return False, port, "端口 %d 无法监听：%s" % (port, last_err or "端口被占用")
        self.root = root
        self.port = used_port
        self.httpd = srv
        self.thread = threading.Thread(target=srv.serve_forever, name="pymc-web", daemon=True)
        self.thread.start()
        self.log("服务器已启动：目录=%s 端口=%d" % (root, used_port))
        return True, used_port, ""

    def stop(self) -> None:
        if self.httpd is not None:
            try:
                self.httpd.shutdown()
                self.httpd.server_close()
            except Exception:
                pass
        self.httpd = None
        self.thread = None

    def urls(self) -> List[str]:
        if self.httpd is None:
            return []
        out = ["http://127.0.0.1:%d/" % self.port]
        for ip in local_ipv4_addresses():
            out.append("http://%s:%d/" % (ip, self.port))
        return out


def run_gui() -> int:
    import tkinter as tk
    from tkinter import filedialog, messagebox, ttk

    BG = "#0d1320"
    CARD = "#151d2e"
    CARD2 = "#1b2538"
    FG = "#eef3ff"
    SUB = "#93a4c3"
    ACCENT = "#54d6a0"
    BLUE = "#5ac8fa"
    WARN = "#ffb74d"
    ERR = "#ff6b6b"
    BORDER = "#27344d"
    FONT = "Microsoft YaHei UI"

    root = tk.Tk()
    root.title("%s v%s" % (APP_NAME, APP_VERSION))
    root.geometry("920x680")
    root.minsize(820, 600)
    root.configure(bg=BG)

    share = WebShare()
    ui_queue: List[Any] = []
    ui_lock = threading.Lock()

    def style_entry(w: tk.Entry) -> None:
        w.configure(bg=CARD2, fg=FG, insertbackground=FG, relief="flat", bd=0,
                    highlightthickness=1, highlightbackground=BORDER, highlightcolor=ACCENT,
                    font=(FONT, 10))

    def style_btn(w: tk.Button, bg: str = ACCENT, fg: str = "#07130e") -> None:
        w.configure(bg=bg, fg=fg, activebackground=bg, activeforeground=fg, relief="flat", bd=0,
                    font=(FONT, 10, "bold"), cursor="hand2", padx=14, pady=8)

    header = tk.Frame(root, bg=BG)
    header.pack(fill="x", padx=22, pady=(18, 8))
    tk.Label(header, text="🌐  " + APP_NAME, font=(FONT, 20, "bold"), bg=BG, fg=FG).pack(anchor="w")
    tk.Label(header, text="专门用来把文件夹共享到万维网 / 局域网的独立 HTTP 文件服务器，浏览器打开链接即可浏览和下载",
             font=(FONT, 10), bg=BG, fg=SUB).pack(anchor="w", pady=(4, 0))

    card = tk.Frame(root, bg=CARD, highlightthickness=1, highlightbackground=BORDER)
    card.pack(fill="x", padx=22, pady=10)
    inner = tk.Frame(card, bg=CARD)
    inner.pack(fill="x", padx=16, pady=14)

    tk.Label(inner, text="共享目录", font=(FONT, 10, "bold"), bg=CARD, fg=FG).grid(row=0, column=0, sticky="w")
    dir_var = tk.StringVar(value=str(Path(sys.executable).resolve().parent if getattr(sys, "frozen", False) else Path.cwd()))
    dir_entry = tk.Entry(inner, textvariable=dir_var)
    style_entry(dir_entry)
    dir_entry.grid(row=0, column=1, sticky="ew", padx=10, pady=5)
    btn_browse = tk.Button(inner, text="浏览文件夹")
    style_btn(btn_browse, CARD2, FG)

    def on_browse() -> None:
        p = filedialog.askdirectory(initialdir=dir_var.get() or str(Path.cwd()), title="选择要共享的文件夹")
        if p:
            dir_var.set(p)

    btn_browse.configure(command=on_browse)
    btn_browse.grid(row=0, column=2, sticky="ew", pady=5)

    tk.Label(inner, text="监听端口", font=(FONT, 10, "bold"), bg=CARD, fg=FG).grid(row=1, column=0, sticky="w", pady=(8, 0))
    port_var = tk.StringVar(value="8080")
    port_entry = tk.Entry(inner, textvariable=port_var, width=10)
    style_entry(port_entry)
    port_entry.grid(row=1, column=1, sticky="w", padx=10, pady=(8, 0))

    auto_browser_var = tk.BooleanVar(value=True)
    auto_firewall_var = tk.BooleanVar(value=True)
    opts = tk.Frame(inner, bg=CARD)
    opts.grid(row=1, column=1, columnspan=2, sticky="e", pady=(8, 0))
    tk.Checkbutton(opts, text="启动后自动打开浏览器", variable=auto_browser_var, bg=CARD, fg=SUB,
                   activebackground=CARD, activeforeground=FG, selectcolor=CARD2, font=(FONT, 9)).pack(side="left", padx=6)
    tk.Checkbutton(opts, text="管理员运行时自动放行防火墙", variable=auto_firewall_var, bg=CARD, fg=SUB,
                   activebackground=CARD, activeforeground=FG, selectcolor=CARD2, font=(FONT, 9)).pack(side="left", padx=6)
    inner.columnconfigure(1, weight=1)

    btns = tk.Frame(root, bg=BG)
    btns.pack(fill="x", padx=22, pady=(6, 4))
    btn_start = tk.Button(btns, text="▶ 启动万维网服务器")
    style_btn(btn_start, ACCENT, "#07130e")
    btn_start.pack(side="left")
    btn_stop = tk.Button(btns, text="■ 停止", state="disabled")
    style_btn(btn_stop, "#3a4a63", FG)
    btn_stop.pack(side="left", padx=8)
    btn_copy = tk.Button(btns, text="复制访问链接", state="disabled")
    style_btn(btn_copy, BLUE, "#08202b")
    btn_copy.pack(side="left")
    btn_open = tk.Button(btns, text="浏览器打开", state="disabled")
    style_btn(btn_open, CARD2, FG)
    btn_open.pack(side="left", padx=8)

    status_var = tk.StringVar(value="尚未启动")
    status_lbl = tk.Label(root, textvariable=status_var, font=(FONT, 10, "bold"), bg=BG, fg=SUB, anchor="w")
    status_lbl.pack(fill="x", padx=22, pady=(8, 0))

    url_card = tk.Frame(root, bg=CARD, highlightthickness=1, highlightbackground=BORDER)
    url_card.pack(fill="x", padx=22, pady=8)
    tk.Label(url_card, text="访问链接（同一局域网 / 已放行端口的设备可直接打开）", font=(FONT, 10, "bold"),
             bg=CARD, fg=FG, anchor="w").pack(fill="x", padx=16, pady=(12, 4))
    url_text = tk.Text(url_card, height=4, bg=CARD2, fg=BLUE, relief="flat", bd=0, font=("Consolas", 11),
                       insertbackground=FG, highlightthickness=1, highlightbackground=BORDER)
    url_text.pack(fill="x", padx=16, pady=(0, 12))
    url_text.configure(state="disabled")

    log_card = tk.Frame(root, bg=CARD, highlightthickness=1, highlightbackground=BORDER)
    log_card.pack(fill="both", expand=True, padx=22, pady=(2, 16))
    tk.Label(log_card, text="运行日志", font=(FONT, 10, "bold"), bg=CARD, fg=FG, anchor="w").pack(fill="x", padx=16, pady=(10, 4))
    log_frame = tk.Frame(log_card, bg=CARD)
    log_frame.pack(fill="both", expand=True, padx=16, pady=(0, 12))
    log_text = tk.Text(log_frame, bg="#0a101a", fg="#c7d6ee", relief="flat", bd=0, font=("Consolas", 9),
                       insertbackground=FG, wrap="word")
    sb = tk.Scrollbar(log_frame, command=log_text.yview)
    log_text.configure(yscrollcommand=sb.set)
    log_text.pack(side="left", fill="both", expand=True)
    sb.pack(side="right", fill="y")

    state = {"urls": []}

    def append_log(msg: str) -> None:
        with ui_lock:
            ui_queue.append(msg)

    share.log_cb = append_log

    def pump_logs() -> None:
        with ui_lock:
            items = ui_queue[:]
            ui_queue.clear()
        for msg in items:
            stamp = time.strftime("%H:%M:%S")
            log_text.insert("end", "[%s] %s\n" % (stamp, msg))
            log_text.see("end")
        root.after(120, pump_logs)

    def refresh_urls() -> None:
        urls = state["urls"]
        url_text.configure(state="normal")
        url_text.delete("1.0", "end")
        if urls:
            url_text.insert("1.0", "\n".join(urls))
        url_text.configure(state="disabled")
        has = bool(urls)
        for b in (btn_copy, btn_open):
            b.configure(state="normal" if has else "disabled")

    def on_start() -> None:
        d = dir_var.get().strip()
        try:
            p = int(port_var.get().strip())
        except Exception:
            messagebox.showerror(APP_NAME, "端口必须是 1 ~ 65535 的整数")
            return
        if p < 1 or p > 65535:
            messagebox.showerror(APP_NAME, "端口必须是 1 ~ 65535 的整数")
            return
        if not Path(d).is_dir():
            messagebox.showerror(APP_NAME, "共享目录不存在，请重新选择。")
            return
        ok, used_port, err = share.start(Path(d), p, auto_shift=True)
        if not ok:
            append_log("启动失败：" + err)
            status_var.set("启动失败：" + err)
            status_lbl.configure(fg=ERR)
            return
        if used_port != p:
            append_log("检测到端口 %d 被占用，已自动改用空闲端口 %d" % (p, used_port))
            port_var.set(str(used_port))
        state["urls"] = share.urls()
        refresh_urls()
        status_var.set("● 服务器运行中 · 端口 %d · 共享目录：%s" % (used_port, d))
        status_lbl.configure(fg=ACCENT)
        btn_start.configure(state="disabled")
        btn_stop.configure(state="normal")
        dir_entry.configure(state="disabled")
        port_entry.configure(state="disabled")
        btn_browse.configure(state="disabled")
        if auto_firewall_var.get():
            def fw() -> None:
                okf, msg = add_firewall_rule(used_port)
                append_log(msg)
            threading.Thread(target=fw, daemon=True).start()
        if auto_browser_var.get() and state["urls"]:
            try:
                os.startfile(state["urls"][0])  # type: ignore[attr-defined]
            except Exception:
                try:
                    import webbrowser
                    webbrowser.open(state["urls"][0])
                except Exception:
                    pass

    def on_stop() -> None:
        share.stop()
        state["urls"] = []
        refresh_urls()
        status_var.set("已停止，等待下次启动")
        status_lbl.configure(fg=SUB)
        btn_start.configure(state="normal")
        btn_stop.configure(state="disabled")
        dir_entry.configure(state="normal")
        port_entry.configure(state="normal")
        btn_browse.configure(state="normal")
        append_log("服务器已停止。")

    def on_copy() -> None:
        if not state["urls"]:
            return
        text = "\n".join(state["urls"])
        try:
            root.clipboard_clear()
            root.clipboard_append(text)
            root.update()
            append_log("已复制访问链接：" + text.replace("\n", "  |  "))
        except Exception as e:
            append_log("复制失败：" + str(e))

    def on_open() -> None:
        if state["urls"]:
            try:
                os.startfile(state["urls"][0])  # type: ignore[attr-defined]
            except Exception:
                try:
                    import webbrowser
                    webbrowser.open(state["urls"][0])
                except Exception:
                    pass

    btn_start.configure(command=on_start)
    btn_stop.configure(command=on_stop)
    btn_copy.configure(command=on_copy)
    btn_open.configure(command=on_open)

    def on_close() -> None:
        try:
            share.stop()
        except Exception:
            pass
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", on_close)
    append_log("%s v%s 已启动" % (APP_NAME, APP_VERSION))
    append_log("选择要共享的文件夹，点击「启动万维网服务器」，然后把访问链接发给其他设备即可。")
    if not is_admin():
        append_log("提示：当前不是管理员，防火墙不会自动放行；如其他设备打不开，请右键以管理员身份运行本程序。")
    port_entry.bind("<Return>", lambda _e: on_start())
    dir_entry.bind("<Return>", lambda _e: on_start())
    pump_logs()
    root.mainloop()
    return 0


if __name__ == "__main__":
    if "--selftest" in sys.argv:
        print(APP_NAME, APP_VERSION, "selftest ok", human_size(123456))
        sys.exit(0)
    sys.exit(run_gui())
