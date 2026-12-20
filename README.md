#
 PythonMC 全能下载器

<img src="assets/grass_block.png" width="80" alt="草方块图标">

用 Python + tkinter 编写的 Minecraft / Java / MOD 一站式下载工具，包含图形界面版、命令行轻量版、Win7 前置补丁助手和 MSI 安装包。

> 本项目为第三方工具，与 Mojang、Microsoft、Modrinth、Fabric、Quilt、Forge、NeoForge 均无关联。

附赠项目：[PCL2-Installer](https://github.com/LL-8-netizen/PCL2-Installer)（PCL2 独立 MSI 安装包）。

## 功能

- **启动页（类 PCL 布局）**：添加 / 选择 `.minecraft` 目录，自动扫描已安装版本与 Java，便捷切换 Java 版本并离线启动游戏。
- **Minecraft 下载**：通过 Mojang 官方接口与 BMCLAPI 镜像获取版本列表，按标准 `.minecraft` 结构下载客户端、`libraries`、`assets` 与 `server.jar`。
- **MOD 加载器**：支持 Fabric / Quilt 直接安装；Forge / NeoForge 获取官方安装器并引导安装。
- **Java 下载**：使用 Adoptium Temurin JDK，优先清华 TUNA 镜像，支持 SHA-256 校验并自动解压。
- **MOD 下载**：通过 Modrinth 公开接口搜索 MOD，按游戏版本 / 加载器筛选，支持图标预览、多文件并发下载与必需前置依赖自动解析。
- **多任务并发**：图形版可同时执行多个下载任务。
- **命令行版**：面向低端电脑 / 无图形环境，仅依赖 Python 标准库。
- **Windows 7 / 8 / 8.1 支持**：独立前置补丁助手负责检测并安装 UCRT、KB3063858、KB2999226、KB4490628、KB4474419 等微软官方补丁，补丁处理完成后自动打开同目录 MSI 安装包。
- **发布用 MSI 不包含源码**：安装包只安装运行文件，源码统一托管在本仓库。

## 目录结构

```text
PythonMC全能下载器/
├── 源码/
│   ├── PythonMC全能下载器.py            # 图形界面主程序
│   ├── PythonMC全能下载器_命令行版.py    # 命令行 / 无窗口版
│   └── prereq_helper.py                # Win7/8/8.1 前置补丁助手源码
├── 启动_自动补齐Python插件.bat          # 自动检测 Python 环境、补齐 requests 并启动
├── assets/
│   ├── grass_block.ico                 # 程序图标（Minecraft 草方块）
│   └── grass_block.png                 # README 图标预览
├── README.md
├── LICENSE
└── .gitignore
```

## 从源码运行

环境要求：

- Windows 7 SP1 及以上
- Python 3.7+（图形版需要 tkinter，Windows 官方 Python 安装包自带）
- `requests` 为可选依赖；未安装时自动回退到 Python 内置 `urllib`，功能不受影响

运行图形版：

```powershell
python 源码\PythonMC全能下载器.py
```

运行命令行版（仅依赖标准库）：

```powershell
python 源码\PythonMC全能下载器_命令行版.py
```

也可以双击 `启动_自动补齐Python插件.bat`：脚本会检测系统与已安装的 Python，自动选择合适版本并补齐 `requests` 插件。






```

## 打包为独立 EXE

图形版（无控制台窗口）：

```powershell
pyinstaller --noconfirm --clean --onefile --windowed --icon assets\grass_block.ico --name PythonMC全能下载器 源码\PythonMC全能下载器.py
```

命令行版（控制台窗口）：

```powershell
pyinstaller --noconfirm --clean --onefile --console --icon assets\grass_block.ico --name PythonMC全能下载器_命令行版 源码\PythonMC全能下载器_命令行版.py
```

前置补丁助手（建议使用 Python 3.8 32 位打包，以兼容 Windows 7）：

```powershell
pyinstaller --noconfirm --clean --onefile --console --name PythonMC前置补丁助手 源码\prereq_helper.py
```

MSI 由 WiX Toolset 5 生成，只包含主程序 EXE、命令行版 EXE 和启动脚本，不打包 `源码` 目录。

│   └── grass_block.png                 # README 图标预览 Windows 7 / 8 / 8.1 说明

1. 先运行 `PythonMC前置补丁助手.exe`，按提示检测并安装缺失的系统补丁。
2. 补丁安装完成（或需要重启后由 RunOnce 自动继续）后，助手会自动打开同目录的 `PythonMC全能下载器_安装包.msi`。
3. 补丁全部来自微软官方服务器；Windows 10 / 11 无需补丁，直接进入安装包。

└── .gitignore```

（以上内容由AI生成）

##其实补齐Python的.bat文件可以下Python，exe已经自带Python3.7.5了，也带了一些补丁，不是精简版一般来说不用补齐补丁##

它带有类似 PCL 的启动页，会自动寻找游戏目录和 Java，也能安装 Fabric、Quilt、Forge、NeoForge 加载器。另外还有一个供低配电脑使用的命令行版

我还有PCL的老版本链接：https://pan.baidu.com/s/1HRTir62eAIWBOORLO0WBdg?pwd=yswh 提取码: yswh（百度网盘的，不用单独输提前码）

## 附赠

- [PCL2-Installer](https://github.com/LL-8-netizen/PCL2-Installer)：Plain Craft Launcher 2（PCL2）独立 MSI 安装包。

本项目使用 [MIT License](LICENSE) 开源。
