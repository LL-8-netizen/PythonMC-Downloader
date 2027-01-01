#!/usr/bin/env bash
# macOS / Linux 打包脚本（在对应系统上运行；Windows 请使用 PyInstaller 直接打包）
set -e
cd "$(dirname "$0")"

OS="$(uname -s)"
DATA_SEP=":"
ICON_ARGS=()
if [[ "$OS" == "Darwin" ]]; then
  WINDOWED="--windowed"
  # macOS 如需图标可自行准备 assets/grass_block.icns 后取消下一行注释
  # ICON_ARGS=(--icon assets/grass_block.icns)
else
  WINDOWED="--windowed"
fi

python3 -m PyInstaller --noconfirm --clean --onefile "$WINDOWED" \
  "${ICON_ARGS[@]}" \
  --add-data "assets/audio${DATA_SEP}assets/audio" \
  --add-data "assets/skins${DATA_SEP}assets/skins" \
  --add-data "assets/grass_block.png${DATA_SEP}assets" \
  --add-data "assets/grass_block.ico${DATA_SEP}assets" \
  --add-data "assets/server_plugins${DATA_SEP}assets/server_plugins" \
  --hidden-import pymc_v15_backend \
  --hidden-import pymc_lan_server \
  --hidden-import pymc_server_manager \
  --hidden-import pymc_plugin_manager \
  --name "PythonMC全能下载器" \
  "源码/PythonMC全能下载器.py"

python3 -m PyInstaller --noconfirm --clean --onefile --console \
  --add-data "assets/audio${DATA_SEP}assets/audio" \
  --add-data "assets/skins${DATA_SEP}assets/skins" \
  --add-data "assets/grass_block.png${DATA_SEP}assets" \
  --add-data "assets/grass_block.ico${DATA_SEP}assets" \
  --add-data "assets/server_plugins${DATA_SEP}assets/server_plugins" \
  --hidden-import pymc_server_manager \
  --hidden-import pymc_plugin_manager \
  --name "PythonMC全能下载器_命令行版" \
  "源码/PythonMC全能下载器_命令行版.py"

echo "打包完成：dist/ 目录"