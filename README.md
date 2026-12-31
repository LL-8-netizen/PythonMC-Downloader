# PythonMC 全能下载器

<img src="assets/grass_block.png" width="80" alt="草方块图标">

一个用 Python 写的 Minecraft 启动与下载工具，图形界面版基于 tkinter，带命令行轻量版，Windows 下提供独立 EXE 和 MSI 安装包。

**下载地址：[GitHub Releases](https://github.com/LL-8-netizen/PythonMC-Downloader/releases)**

当前版本：**v1.5.5.0**

## 能做什么

- **启动页**：选择 `.minecraft` 目录、自动找出已安装版本和 Java、记住并切换 Java 版本，一键离线或正版启动。
- **下载栏目**：把 Minecraft、MOD 加载器（Fabric / Quilt / Forge / NeoForge）、MOD、Java 统一收进「下载」，内部用子栏目分开。
- **正版登录与皮肤**：启动页带微软正版登录入口、离线模式和正版说明；支持正版玩家皮肤与本地自定义皮肤，内置 20 款热门 MC 主播主题皮肤（籽岷、大橙子、Dream、Technoblade、Grian、迪哥闯世界、小本解说、奇怪君、炎黄、五歌、阿神、羽毛、明月庄主、GeorgeNotFound、Sapnap、Wilbur Soot、TommyInnit、Philza、Ranboo、Mumbo Jumbo）。
- **大号皮肤资源包**：启动游戏时自动生成并装载 `PythonMC自定义皮肤.zip`，内含所选皮肤和全部 20 款内置皮肤；同时把 `options.txt` 的 `lang:` 设为 `zh_cn`（简体中文），离线 / 正版启动都生效。
- **局域网共享**：在「局域网」页一键开启内置 HTTP 服务器（默认端口 1000，被占用时自动检测并改用下一个空闲端口，网址同步更新），同一局域网的电脑用浏览器打开 `http://<本机局域网IP>:<实际端口>/`，就能下载指定 Minecraft 版本的完整包（版本文件 + 依赖库 + 资源 + MOD + 匹配的 Java + 启动脚本，解压后双击 `启动Minecraft.bat`，首次启动自动在桌面创建草方块图标快捷方式）、单独下载 Java、皮肤资源包或启动器本体（GUI EXE / MSI / 命令行 EXE）。以管理员身份运行时会自动放行 Windows 防火墙的当前端口（仅允许本地子网访问）。
- **统一 MOD 库**：下载的 MOD 按加载器分类放在一起，在「MOD 管理」里启用后自动同步到当前版本的 mods 文件夹，不用每个版本重复下载；带冲突检测和 MOD 名称 / 简介内置翻译。
- **启动检测**：会等 Minecraft 窗口真正出现才算成功；启动失败时自动分析原因并给出对应解决方法。
- **三系统支持**：同一份源码可在 Windows、macOS、Linux 上运行，Java 下载按当前系统请求 Adoptium 对应的 Java API，Windows 用 ZIP，macOS / Linux 用 tar.gz。
- **随机音乐**：打开启动器有 20% 概率播放《雨爱（司凤版）》人声前的前奏；启动游戏有 10% 概率播放苏联国歌的破音开场；苏联国歌全曲做了破音处理。
- **设置**：下载线程数、自动补齐、启动检测、超时时间、MOD 冲突检测与翻译、正版 Client ID、音乐概率与音量、窗口置顶等。
- **老系统**：Windows 7 / 8 / 8.1 提供一个前置补丁助手，补丁装好后会自动打开同目录的 MSI；MSI 安装包里不放源码。

## 目录结构

```text
PythonMC全能下载器/
├── 源码/
│   ├── PythonMC全能下载器.py            # 图形界面主程序
│   ├── PythonMC全能下载器_命令行版.py    # 命令行 / 无窗口版
│   ├── pymc_v15_backend.py              # 后端：MOD 库 / 正版登录 / 皮肤资源包 / 诊断 / 音乐
│   ├── pymc_lan_server.py               # 局域网共享服务器与便携启动包打包
│   └── prereq_helper.py                 # Win7/8/8.1 前置补丁助手源码
├── assets/
│   ├── grass_block.ico / .png           # 草方块图标
│   ├── audio/                           # 内置音乐片段
│   └── skins/                           # 内置 20 款主播皮肤
├── 启动_自动补齐Python插件.bat          # 自动检测 Python 并启动
├── build_unix.sh                        # macOS / Linux 打包脚本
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
- 版本号规则：第二位是大版本，第三位表示新增功能数量，第四位是问题修复次数；以后每新增几个功能，第三位加几、第四位归零。
- 本项目与 Mojang、Microsoft、Modrinth、Fabric、Quilt、Forge、NeoForge 均无关联。

## 附赠

- [PCL2-Installer](https://github.com/LL-8-netizen/PCL2-Installer)：PCL2 独立 MSI 安装包。
- PCL 老版本：https://pan.baidu.com/s/1HRTir62eAIWBOORLO0WBdg?pwd=yswh （提取码 yswh）

本项目使用 [MIT License](LICENSE) 开源。