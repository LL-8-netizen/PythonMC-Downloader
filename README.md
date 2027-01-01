# PythonMC 全能下载器

<img src="assets/grass_block.png" width="80" alt="草方块图标">

一个用 Python 写的 Minecraft 启动与下载工具，图形界面版基于 tkinter，带命令行轻量版，Windows 下提供独立 EXE 和 MSI 安装包。

**下载地址：[GitHub Releases](https://github.com/LL-8-netizen/PythonMC-Downloader/releases)**

当前版本：**v1.8.2.0**　|　[更新日志 CHANGELOG.md](CHANGELOG.md)

## 能做什么

- **启动页**：选择 `.minecraft` 目录、自动找出已安装版本和 Java、记住并切换 Java 版本，一键离线或正版启动；选中已安装版本后可点「删除选中版本」删除该版本文件夹（带确认，不影响其他版本、共享依赖库和存档）。
- **下载栏目**：把 Minecraft、MOD 加载器（Fabric / Quilt / Forge / NeoForge）、MOD、整合包（Modrinth `.mrpack`，支持按游戏版本 / 加载器筛选并选择版本下载）、Java 统一收进「下载」，内部用子栏目分开。
- **正版登录与皮肤**：启动页带微软正版登录入口、离线模式和正版说明；支持正版玩家皮肤与本地自定义皮肤，内置 20 款热门 MC 主播主题皮肤（籽岷、大橙子、Dream、Technoblade、Grian、迪哥闯世界、小本解说、奇怪君、炎黄、五歌、阿神、羽毛、明月庄主、GeorgeNotFound、Sapnap、Wilbur Soot、TommyInnit、Philza、Ranboo、Mumbo Jumbo）。
- **大号皮肤资源包**：启动游戏时自动生成并装载 `PythonMC自定义皮肤.zip`，内含所选皮肤和全部 20 款内置皮肤；同时把 `options.txt` 的 `lang:` 设为 `zh_cn`（简体中文），离线 / 正版启动都生效。在皮肤设置里切换皮肤（内置 / 正版 / 本地 PNG）后会立即同步到所有已知 MC 配置目录——启动页选过的每个 MC 根目录、`launcher_profiles.json` 自定义游戏目录、`versions/<版本>/` 下每个已安装版本的独立配置目录都会生成并启用皮肤资源包并写入简体中文，保留原有的按键、画质和其他资源包；启动页新添加 MC 文件夹时也会自动同步当前皮肤。
- **局域网共享**：「局域网设置」栏目下的「局域网共享」子页面，一键开启内置 HTTP 服务器（默认端口 1000，被占用时自动检测并改用下一个空闲端口，网址同步更新）。可以选择本机对外 IP（多网卡 / 有线 / Wi-Fi 可切换）、设置启动器打开时自动开启、一键「复制服务器链接」和「检测服务端」（自动检查本机与所选 IP 端口监听、防火墙规则并给出连接不上的排查方法）。点「复制服务器链接」或「打开页面」时如果服务还没开，会自动先开启。同一局域网的电脑用浏览器打开 `http://<本机局域网IP>:<实际端口>/`，就能下载指定 Minecraft 版本的完整包（版本文件 + 依赖库 + 资源 + MOD + 匹配的 Java + 启动脚本，解压后双击 `启动Minecraft.bat`，首次启动自动在桌面创建草方块图标快捷方式）、单独下载 Java、皮肤资源包、启动脚本文件夹或启动器本体（GUI EXE / MSI / 命令行 EXE）。局域网网页支持深色 / 白色主题切换，并与启动器当前 UI 主题保持一致；以管理员身份运行时会自动放行 Windows 防火墙的当前端口（仅允许本地子网访问）。
- **Minecraft 联机服务端（已与局域网合并为「局域网设置」栏目）**：在「局域网设置」的「联机服务端」子页面，可选择 **原版 Vanilla / Paper 插件服务端 / Fabric 模组服务端 / Forge 模组服务端** 以及 Minecraft 版本，一键下载、安装并开启真正的 Minecraft 联机服务器（自动写入 `eula=true` 和 `server.properties`，自动匹配所需 Java 版本）。**启动服务端的电脑必须是 Windows 管理员**：普通用户点击开服时会自动弹出 UAC 请求管理员权限、重启启动器并自动开服；顶部还会显示当前权限并提供「以管理员身份重启启动器」。开服电脑上的玩家（启动页当前玩家名 / 正版账号名）会自动写入 `ops.json` 为服务器 4 级管理员（OP），离线用离线 UUID、正版验证用正版 UUID，不会覆盖已有其他管理员；顶部「以服务器管理员启动游戏」会把主机玩家写入管理员（服务端运行中会立即发送 `op` 命令）并启动游戏。开服后页面直接显示并支持复制 `IP:端口` 服务器链接；内置服务端控制台（`stop` / `save-all`）、启动失败分析、「检测服务器」诊断和 Windows 防火墙自动放行。
- **统一功能菜单（v1.8.2.0 新增）**：按 `/b`（或右键 / Q / F 使用「功能菜单」物品）打开，四个入口——交易系统（普通玩家：系统商店买卖、拍卖行玩家寄售、系统珍品附魔书 / 附魔物品 / 特殊道具）、有趣功能（普通玩家：16 种好玩玩法）、管理员面板（管理员与服主：管理员神装、治疗飞行无敌等）、服主面板（仅服主：添加 / 移除管理员、维护模式、智能诊断、清理与保存）。
- **服务器插件（v1.8.2.0 更新）**：「局域网设置 → 服务器插件」子页面内置 8 个可直接使用的 Bukkit / Spigot / Paper 插件 JAR——PythonMC 交易系统（`/money` `/pay` `/shop` `/sell` `/ah` `/eco`）、PythonMC PVP 系统（`/pvp`）、PythonMC 快速地形（`/terrain`）、PythonMC 管理员工具箱（`/staff`，含 `/staff kit` 管理员神装）、PythonMC 服务器管家（`/serverguard`，含 `/sg menu` 服主面板、`/sg admin` 管理员管理、`/sg smart` 智能诊断与自动清理 / 自动保存）、PythonMC 趣味玩法盒（`/fun`，16 项玩法）、PythonMC 幸运方块（`/luckyblock`）、PythonMC 功能菜单（`/b`）；安装 Paper 服务端后自动补齐到 `plugins` 目录。插件管理支持查看、启用 / 停用、删除、安装本地 JAR、一键补齐或更新内置插件、冲突检查（损坏 JAR / 重名 / 命令重复）；「在线下载」接入 Modrinth，可按关键词、游戏版本筛选和选择版本下载安装，带进度条与 SHA-512 校验。命令行版在 `[8] 服务器插件管理` 里提供同样功能。
- **白色 UI 模式（v1.5.8.0 新增）**：启动器右上角一键切换「白色 UI / 深色 UI」（也可在「设置 → 界面主题」更改），重启启动器后生效；局域网下载网页同时支持白色 / 深色主题，顶部可随时切换并复制服务器链接。
- **统一 MOD 库**：下载的 MOD 按加载器分类放在一起，在「MOD 管理」里启用后自动同步到当前版本的 mods 文件夹，不用每个版本重复下载；带冲突检测和 MOD 名称 / 简介内置翻译。
- **启动检测**：会等 Minecraft 窗口真正出现才算成功；启动失败时自动分析原因并给出对应解决方法。
- **三系统支持**：同一份源码可在 Windows、macOS、Linux 上运行，Java 下载按当前系统请求 Adoptium 对应的 Java API，Windows 用 ZIP，macOS / Linux 用 tar.gz。
- **随机音乐**：打开启动器有 20% 概率播放《雨爱（司凤版）》人声前的前奏；启动游戏有 10% 概率播放苏联国歌的破音开场；苏联国歌全曲做了破音处理。
- **设置（已与皮肤合并）**：「设置」栏目下分「常规设置」和「皮肤设置」两个子页面——常规设置含下载线程数、自动补齐、启动检测、超时时间、MOD 冲突检测与翻译、正版 Client ID、音乐概率与音量、窗口置顶等；皮肤设置在同一个栏目里直接切换。
- **老系统**：Windows 7 / 8 / 8.1 提供一个前置补丁助手，补丁装好后会自动打开同目录的 MSI；MSI 安装包里不放源码。

## 目录结构

```text
PythonMC全能下载器/
├── 源码/
│   ├── PythonMC全能下载器.py            # 图形界面主程序
│   ├── PythonMC全能下载器_命令行版.py    # 命令行 / 无窗口版
│   ├── pymc_v15_backend.py              # 后端：MOD 库 / 正版登录 / 皮肤资源包 / 诊断 / 音乐
│   ├── pymc_lan_server.py               # 局域网共享服务器与便携启动包打包
│   ├── pymc_server_manager.py           # Minecraft 联机服务端下载 / 安装 / 启动 / 诊断
│   ├── pymc_plugin_manager.py           # 服务器插件管理 / 内置插件 / Modrinth 插件下载
│   ├── server_plugins/                  # 8 个内置服务器插件源码
│   └── prereq_helper.py                 # Win7/8/8.1 前置补丁助手源码
├── assets/
│   ├── grass_block.ico / .png           # 草方块图标
│   ├── audio/                           # 内置音乐片段
│   ├── skins/                           # 内置 20 款主播皮肤
│   └── server_plugins/                  # 8 个已编译的内置服务器插件 JAR
├── 启动_自动补齐Python插件.bat          # 自动检测 Python 并启动
├── build_unix.sh                        # macOS / Linux 打包脚本
├── CHANGELOG.md                         # 版本更新日志
├── README.md
├── LICENSE
└── .gitignore
```

## 从源码运行

```powershell
python 源码\PythonMC全能下载器.py
python 源码\PythonMC全能下载器_命令行版.py
```

图形版需要 Python 3.7+ 与 tkinter；`requests` 和 `Pillow` 是可选依赖，没有时会用标准库或纯文字预览。

macOS / Linux 上可直接运行源码，也可以用 `bash build_unix.sh` 调 PyInstaller 打包对应系统的可执行文件（Windows 上无法交叉编译）。

## 说明

- 正版登录使用微软官方 OAuth 2.0 设备代码流程，首次使用需要自己免费注册一个 Microsoft Azure 应用并把 Client ID 填进「设置 → 正版登录」，启动器不保存微软密码。
- 正版皮肤和披风版权归 Mojang / Microsoft 所有；内置的主播皮肤是主题配色皮肤，不是主播官方原皮；本地自定义皮肤通过资源包替换默认玩家纹理。
- 局域网共享时，另一台电脑需要和本机连接同一个路由器 / Wi-Fi / 手机热点；端口被占用会自动换到下一个空闲端口，以管理员身份运行会自动添加一条仅允许本地子网访问的 Windows 防火墙规则。下载完整版本包期间请保持启动器开着。
- 「局域网设置」栏目里的「联机服务端」是真正的 Minecraft 联机服务器，和同栏目的「局域网共享」网页文件下载服务相互独立：开服后把页面显示的 `IP:端口` 发给同一局域网的玩家，对方在游戏「多人游戏 → 添加服务器」里填写即可。默认关闭正版验证（离线 / 正版都能进），勾选后只允许正版账号；默认端口 25565，被占用时改端口后重新开启。Fabric / Forge 服务端需要对应的 Java 版本（可在「下载 → Java 下载」里安装），关闭启动器时会自动停止服务端并保存世界。开服需要 Windows 管理员权限，普通权限启动时会自动请求提权重启并自动开服。
- 版本号规则：第 1 位是大版本；第 2 位累计满 100 向第 1 位进 1；第 3 位表示新增功能数量，每新增几个功能就加几，大于 10 时向第 2 位进 1 并把第 4 位归零；第 4 位是问题修复次数。每次更新内容记在 [CHANGELOG.md](CHANGELOG.md)。
- 本项目与 Mojang、Microsoft、Modrinth、Fabric、Quilt、Forge、NeoForge 均无关联。

## 附赠

- [PCL2-Installer](https://github.com/LL-8-netizen/PCL2-Installer)：PCL2 独立 MSI 安装包。
- PCL 老版本：https://pan.baidu.com/s/1HRTir62eAIWBOORLO0WBdg?pwd=yswh （提取码 yswh）

本项目使用 [MIT License](LICENSE) 开源。