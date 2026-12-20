@echo off
setlocal
set "PATH=%SystemRoot%\System32;%SystemRoot%;%SystemRoot%\System32\Wbem;%PATH%"
chcp 936 >nul
setlocal EnableDelayedExpansion
title PythonMC 全能下载器 - 环境自动配置

set "SCRIPT_DIR=%~dp0"
set "APP_FILE=源码\PythonMC全能下载器.py"
set "APP_PATH=%SCRIPT_DIR%%APP_FILE%"
set "CLI_APP_FILE=源码\PythonMC全能下载器_命令行版.py"
set "CLI_APP_PATH=%SCRIPT_DIR%%CLI_APP_FILE%"
set "LAUNCH_MODE=gui"
if /i "%~1"=="cli" set "LAUNCH_MODE=cli"
set "MODE_LABEL=有窗口版（图形界面）"
cd /d "%SCRIPT_DIR%"

set "BAR_FULL=##############################"
set "BAR_EMPTY=------------------------------"
set "LA=%LOCALAPPDATA%"
set "PF=%ProgramFiles%"
set "PFX86=%ProgramFiles(x86)%"
set "AD=%APPDATA%"
set "PROBE_TMP=%TEMP%\pymc_probe_%RANDOM%%RANDOM%.txt"

set "PY_MODE=auto"
set "USE_PATH="
set "USE_VER="
set "MATCH_PATH="
set "MATCH_VER="
set "NEED_INSTALL=0"
set "BEXE="
set "BNAME="
set "FOUND="
set "EXIST_COUNT=0"
set "BEST_PATH="
set "BEST_VER="
set "BEST_TAG="
set "BEST_CODE=0"
set "BROWSER_COUNT=0"
set "DEFAULT_IS_IE=0"
set "DEFAULT_NAME=默认浏览器"
set "DEFAULT_PROGID="
set "HTTP_CMD="

set "ARCH=32"
if /i "%PROCESSOR_ARCHITECTURE%"=="AMD64" set "ARCH=64"
if /i "%PROCESSOR_ARCHITEW6432%"=="AMD64" set "ARCH=64"
if /i "%PROCESSOR_ARCHITECTURE%"=="ARM64" set "ARCH=64"

echo.
echo  ============================================================
echo   PythonMC 全能下载器 - 启动准备
echo  ============================================================
call :boot_bar 8 "正在初始化启动环境"
call :boot_bar 20 "正在检测 Windows 系统版本"
call :detect_os
if !OS_CLASS! LSS 0 goto :unsupported_os
call :boot_bar 45 "正在检测浏览器环境"
call :detect_browsers
call :detect_browser
call :boot_bar 68 "正在检测 Python 环境"
call :detect_pythons
call :boot_bar 84 "正在选择适合当前系统的 Python 版本"
call :recommend_for_os
call :apply_version
call :boot_bar 100 "检测完成，正在进入启动菜单"
goto :show_plan

rem ============================================================
rem  启动进度条（30 格）
rem ============================================================
:boot_bar
setlocal EnableDelayedExpansion
set "BP_PCT=%~1"
set "BP_TEXT=%~2"
set /a BP_FILL=BP_PCT * 30 / 100
set /a BP_LEFT=30 - BP_FILL
set "BP_F1=!BAR_FULL:~0,%BP_FILL%!"
set "BP_E1=!BAR_EMPTY:~0,%BP_LEFT%!"
echo   [!BP_F1!!BP_E1!] !BP_PCT!%%  !BP_TEXT!
endlocal & exit /b 0

rem ============================================================
rem  系统版本检测
rem ============================================================
:detect_os
set "WIN_MAJOR="
set "WIN_MINOR="
set "WIN_BUILD="
for /f "tokens=4,5,6 delims=. " %%a in ('ver') do (
    set "WIN_MAJOR=%%a"
    set "WIN_MINOR=%%b"
    set "WIN_BUILD=%%c"
)
set "OS_CLASS=-1"
set "OS_LABEL=未知系统"
set "WB=0"
set /a WB=WIN_BUILD 2>nul
if "%WIN_MAJOR%"=="10" set "OS_CLASS=3"
if "%WIN_MAJOR%"=="10" set "OS_LABEL=Windows 10 / 11"
if "%WIN_MAJOR%"=="10" if !WB! GEQ 22000 set "OS_LABEL=Windows 11"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="1" set "OS_CLASS=0"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="1" set "OS_LABEL=Windows 7"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="2" set "OS_CLASS=1"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="2" set "OS_LABEL=Windows 8"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="3" set "OS_CLASS=2"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="3" set "OS_LABEL=Windows 8.1"
if "%WIN_MAJOR%"=="6" if "%WIN_MINOR%"=="0" set "OS_LABEL=Windows Vista（系统过旧，不支持）"
if "%WIN_MAJOR%"=="5" set "OS_LABEL=Windows XP（系统过旧，不支持）"
exit /b 0

:recommend_for_os
set "PY_VER="
if "%OS_CLASS%"=="0" set "PY_VER=3.8.10"
if "%OS_CLASS%"=="1" set "PY_VER=3.8.10"
if "%OS_CLASS%"=="2" set "PY_VER=3.12.10"
if "%OS_CLASS%"=="3" set "PY_VER=3.11.9"
if not defined PY_VER set "PY_VER=3.8.10"
exit /b 0

:apply_version
set "PY_TAG="
set "PY_DIR="
set "PY_MIN_CLASS=0"
set "PY_REQ_TEXT=Windows 7"
set "PY_TOTAL64=0"
set "PY_TOTAL32=0"
if "%PY_VER%"=="3.8.10" (
    set "PY_TAG=3.8"
    set "PY_DIR=Python38"
    set "PY_MIN_CLASS=0"
    set "PY_TOTAL64=28296784"
    set "PY_TOTAL32=27204536"
)
if "%PY_VER%"=="3.9.13" (
    set "PY_TAG=3.9"
    set "PY_DIR=Python39"
    set "PY_MIN_CLASS=2"
    set "PY_TOTAL64=29235432"
    set "PY_TOTAL32=28096840"
)
if "%PY_VER%"=="3.10.11" (
    set "PY_TAG=3.10"
    set "PY_DIR=Python310"
    set "PY_MIN_CLASS=2"
    set "PY_TOTAL64=29037240"
    set "PY_TOTAL32=27865760"
)
if "%PY_VER%"=="3.11.9" (
    set "PY_TAG=3.11"
    set "PY_DIR=Python311"
    set "PY_MIN_CLASS=2"
    set "PY_TOTAL64=26216840"
    set "PY_TOTAL32=24933192"
)
if "%PY_VER%"=="3.12.10" (
    set "PY_TAG=3.12"
    set "PY_DIR=Python312"
    set "PY_MIN_CLASS=2"
    set "PY_TOTAL64=26964224"
    set "PY_TOTAL32=25648336"
)
if "%PY_VER%"=="3.13.16" (
    set "PY_TAG=3.13"
    set "PY_DIR=Python313"
    set "PY_MIN_CLASS=3"
    set "PY_TOTAL64=29935584"
    set "PY_TOTAL32=28541864"
)
if "%PY_VER%"=="3.14.11" (
    set "PY_TAG=3.14"
    set "PY_DIR=Python314"
    set "PY_MIN_CLASS=3"
    set "PY_TOTAL64=33396784"
    set "PY_TOTAL32=31828984"
)
if "%PY_VER%"=="3.15.3" (
    set "PY_TAG=3.15"
    set "PY_DIR=Python315"
    set "PY_MIN_CLASS=3"
    set "PY_TOTAL64=35859152"
    set "PY_TOTAL32=34082664"
)
if !PY_MIN_CLASS! GEQ 2 set "PY_REQ_TEXT=Windows 8.1"
if !PY_MIN_CLASS! GEQ 3 set "PY_REQ_TEXT=Windows 10"
if "!ARCH!"=="64" (
    set "PY_FILE=python-!PY_VER!-amd64.exe"
    set "PY_TOTAL=!PY_TOTAL64!"
) else (
    set "PY_FILE=python-!PY_VER!.exe"
    set "PY_TOTAL=!PY_TOTAL32!"
)
exit /b 0

rem ============================================================
rem  已安装 Python 检测
rem ============================================================
:detect_pythons
set "EXIST_COUNT=0"
set "BEST_PATH="
set "BEST_VER="
set "BEST_TAG="
set "BEST_CODE=0"
for %%R in ("HKCU\Software\Python\PythonCore" "HKLM\SOFTWARE\Python\PythonCore" "HKLM\SOFTWARE\WOW6432Node\Python\PythonCore") do (
    for /f "tokens=2,*" %%a in ('reg query %%R /s /v ExecutablePath 2^>nul ^| findstr /i "ExecutablePath"') do (
        call :consider_python "%%b"
    )
)
for %%V in (38 39 310 311 312 313 314 315) do (
    call :consider_python "!LA!\Programs\Python\Python%%V\python.exe"
    call :consider_python "C:\Python%%V\python.exe"
    call :consider_python "!PF!\Python%%V\python.exe"
    call :consider_python "!PFX86!\Python%%V\python.exe"
)
if !EXIST_COUNT! EQU 0 (
    where py >nul 2>&1
    if not errorlevel 1 (
        for /f "usebackq delims=" %%P in (`py -3 -c "import sys;print(sys.executable)" 2^>nul`) do call :consider_python "%%P"
    )
)
del "%PROBE_TMP%" >nul 2>&1
exit /b 0

:consider_python
set "CP=%~1"
if not defined CP exit /b 0
if not exist "%CP%" exit /b 0
if /i not "%CP%"=="%CP:WindowsApps=%" exit /b 0
if !EXIST_COUNT! GEQ 12 exit /b 0
for /l %%i in (1,1,!EXIST_COUNT!) do (
    if /i "!EXIST_PATH_%%i!"=="%CP%" exit /b 0
)
"%CP%" -c "import tkinter" >nul 2>&1
if errorlevel 1 exit /b 0
set "PVER="
"%CP%" -c "import sys;print(sys.version.split()[0])" > "%PROBE_TMP%" 2>nul
if errorlevel 1 exit /b 0
if not exist "%PROBE_TMP%" exit /b 0
set /p PVER=<"%PROBE_TMP%"
if not defined PVER exit /b 0
set "PVMAJ=0"
set "PVMIN=0"
for /f "tokens=1,2 delims=." %%x in ("!PVER!") do (
    set "PVMAJ=%%x"
    set "PVMIN=%%y"
)
set /a PVCODE=PVMAJ*100+PVMIN
if !PVCODE! LSS 308 exit /b 0
set "PTAG=!PVMAJ!.!PVMIN!"
set /a EXIST_COUNT+=1
set "EXIST_PATH_%EXIST_COUNT%=%CP%"
set "EXIST_VER_%EXIST_COUNT%=!PVER!"
set "EXIST_TAG_%EXIST_COUNT%=!PTAG!"
set "EXIST_CODE_%EXIST_COUNT%=!PVCODE!"
if !PVCODE! GTR !BEST_CODE! (
    set "BEST_CODE=!PVCODE!"
    set "BEST_PATH=%CP%"
    set "BEST_VER=!PVER!"
    set "BEST_TAG=!PTAG!"
)
exit /b 0

:probe_version_only
set "PVER="
if "%~1"=="" exit /b 0
"%~1" -c "import tkinter" >nul 2>&1
if errorlevel 1 exit /b 0
"%~1" -c "import sys;print(sys.version.split()[0])" > "%PROBE_TMP%" 2>nul
if errorlevel 1 exit /b 0
if not exist "%PROBE_TMP%" exit /b 0
set /p PVER=<"%PROBE_TMP%"
del "%PROBE_TMP%" >nul 2>&1
exit /b 0

:find_installed_after
set "FOUND="
set "FCAND=!LA!\Programs\Python\!PY_DIR!\python.exe"
if exist "!FCAND!" set "FOUND=!FCAND!"
if defined FOUND exit /b 0
call :reg_exec "HKCU\Software\Python\PythonCore\!PY_TAG!\InstallPath"
if defined FOUND exit /b 0
call :reg_exec "HKLM\SOFTWARE\Python\PythonCore\!PY_TAG!\InstallPath"
if defined FOUND exit /b 0
call :reg_exec "HKLM\SOFTWARE\WOW6432Node\Python\PythonCore\!PY_TAG!\InstallPath"
exit /b 0

:reg_exec
set "RE_KEY=%~1"
for /f "tokens=2,*" %%a in ('reg query "%RE_KEY%" /v ExecutablePath 2^>nul ^| findstr /i "ExecutablePath"') do if exist "%%b" set "FOUND=%%b"
exit /b 0

rem ============================================================
rem  浏览器检测（绝不调用 IE）
rem ============================================================
:detect_browser
set "DEFAULT_PROGID="
set "HTTP_CMD="
set "DEFAULT_IS_IE=0"
set "DEFAULT_NAME=默认浏览器"
set "GC_OUT="
for /f "tokens=2,*" %%a in ('reg query "HKCU\Software\Microsoft\Windows\Shell\Associations\UrlAssociations\http\UserChoice" /v ProgId 2^>nul ^| findstr /i "ProgId"') do set "DEFAULT_PROGID=%%b"
if defined DEFAULT_PROGID call :get_http_cmd "HKCR\!DEFAULT_PROGID!\shell\open\command"
if defined GC_OUT set "HTTP_CMD=!GC_OUT!"
if not defined HTTP_CMD call :get_http_cmd "HKCR\http\shell\open\command"
if defined GC_OUT set "HTTP_CMD=!GC_OUT!"
if not defined HTTP_CMD call :get_http_cmd "HKCU\Software\Classes\http\shell\open\command"
if defined GC_OUT set "HTTP_CMD=!GC_OUT!"
if defined DEFAULT_PROGID call :check_progid_ie "!DEFAULT_PROGID!"
if defined HTTP_CMD call :check_cmd_ie "!HTTP_CMD!"
if "!DEFAULT_IS_IE!"=="1" set "DEFAULT_NAME=Internet Explorer"
if "!DEFAULT_IS_IE!"=="0" call :name_default_browser
if not defined DEFAULT_NAME set "DEFAULT_NAME=默认浏览器"
if "!DEFAULT_NAME!"=="默认浏览器" if defined DEFAULT_PROGID set "DEFAULT_NAME=!DEFAULT_PROGID!"
exit /b 0

:get_http_cmd
set "GC_KEY=%~1"
set "GC_OUT="
for /f "tokens=2,*" %%a in ('reg query "%GC_KEY%" /ve 2^>nul ^| findstr /i "REG_SZ"') do set "GC_OUT=%%b"
exit /b 0

:check_progid_ie
echo %~1 | findstr /i "IE.HTTP IE.HTTPS IEXPLORE" >nul
if not errorlevel 1 set "DEFAULT_IS_IE=1"
exit /b 0

:check_cmd_ie
echo "%~1" | findstr /i "iexplore" >nul
if not errorlevel 1 set "DEFAULT_IS_IE=1"
exit /b 0

:name_default_browser
set "BEXE="
set "BNAME="
call :extract_exe "!HTTP_CMD!"
if not defined BEXE exit /b 0
call :browser_friendly "!BEXE!"
if defined BNAME set "DEFAULT_NAME=!BNAME!"
exit /b 0

:extract_exe
setlocal EnableDelayedExpansion
set "CMDSTR=%~1"
set "EXE="
for /f tokens^=1delims^=^" %%A in ("!CMDSTR!") do set "EXE=%%A"
if not defined EXE goto :ee_done
if exist "!EXE!" goto :ee_clean
if not "!EXE: =!"=="!EXE!" for /f "tokens=1" %%X in ("!EXE!") do set "EXE=%%X"
:ee_clean
set "EXE=!EXE:"=!"
:ee_done
endlocal & set "BEXE=%EXE%"
exit /b 0

:browser_friendly
set "BP=%~1"
set "BNAME="
call :bn_try "360ChromeX 360chrome 360se" "360 浏览器"
call :bn_try "msedge" "Microsoft Edge"
call :bn_try "firefox" "Mozilla Firefox"
call :bn_try "quark" "夸克浏览器"
call :bn_try "qqbrowser" "QQ 浏览器"
call :bn_try "sogou" "搜狗浏览器"
call :bn_try "2345" "2345 浏览器"
call :bn_try "doubao" "豆包浏览器"
call :bn_try "opera" "Opera"
call :bn_try "brave" "Brave"
call :bn_try "chrome" "Google Chrome"
if not defined BNAME for %%F in ("%BP%") do set "BNAME=%%~nxF"
exit /b 0

:bn_try
if defined BNAME exit /b 0
echo "%BP%" | findstr /i "%~1" >nul
if not errorlevel 1 set "BNAME=%~2"
exit /b 0

:detect_browsers
set "BROWSER_COUNT=0"
rem 360 浏览器优先检测：先查注册表 ProgId / App Paths，可覆盖自定义安装目录（如 D:\360ChromeX）
call :add_browser_progid "360ChromeXURL"
call :add_browser_progid "360ChromeURL"
call :add_browser_progid "360chromeURL"
call :add_browser_progid "360seURL"
call :add_browser_progid "360SEURL"
call :add_browser_apppath "360ChromeX.exe"
call :add_browser_apppath "360chrome.exe"
call :add_browser_apppath "360se.exe"
call :add_browser "!AD!\360se6\Application\360se.exe"
call :add_browser "!LA!\360ChromeX\Chrome\Application\360ChromeX.exe"
call :add_browser "!LA!\360Chrome\Chrome\Application\360chrome.exe"
call :add_browser "!PF!\360\360se6\Application\360se.exe"
call :add_browser "!PFX86!\360\360se6\Application\360se.exe"
call :add_browser "!PF!\360\360ChromeX\Chrome\Application\360ChromeX.exe"
call :add_browser "!PFX86!\360\360ChromeX\Chrome\Application\360ChromeX.exe"
call :add_browser "!PF!\360\360Chrome\Chrome\Application\360chrome.exe"
call :add_browser "!PFX86!\360\360Chrome\Chrome\Application\360chrome.exe"
rem 其他常见浏览器
call :add_browser "!PFX86!\Microsoft\Edge\Application\msedge.exe"
call :add_browser "!PF!\Microsoft\Edge\Application\msedge.exe"
call :add_browser "!LA!\Google\Chrome\Application\chrome.exe"
call :add_browser "!PF!\Google\Chrome\Application\chrome.exe"
call :add_browser "!PFX86!\Google\Chrome\Application\chrome.exe"
call :add_browser "!PF!\Mozilla Firefox\firefox.exe"
call :add_browser "!PFX86!\Mozilla Firefox\firefox.exe"
call :add_browser "!LA!\Quark\quark.exe"
call :enum_browsers "HKLM\SOFTWARE\Clients\StartMenuInternet"
call :enum_browsers "HKCU\Software\Clients\StartMenuInternet"
exit /b 0

:add_browser
set "AB=%~1"
if not defined AB exit /b 0
if not exist "%AB%" exit /b 0
echo "%AB%" | findstr /i "iexplore" >nul && exit /b 0
if !BROWSER_COUNT! GEQ 12 exit /b 0
for /l %%i in (1,1,!BROWSER_COUNT!) do (
    if /i "!BROWSER_EXE_%%i!"=="%AB%" exit /b 0
)
call :browser_friendly "%AB%"
set /a BROWSER_COUNT+=1
set "BROWSER_EXE_%BROWSER_COUNT%=%AB%"
set "BROWSER_NAME_%BROWSER_COUNT%=!BNAME!"
exit /b 0

:add_browser_progid
set "AP_ID=%~1"
set "AP_CMD="
for %%R in ("HKCR" "HKCU\Software\Classes") do (
    for /f "tokens=2,*" %%a in ('reg query "%%~R\!AP_ID!\shell\open\command" /ve 2^>nul ^| findstr /i "REG_SZ"') do set "AP_CMD=%%b"
)
if not defined AP_CMD exit /b 0
call :extract_exe "!AP_CMD!"
if defined BEXE call :add_browser "!BEXE!"
exit /b 0

:add_browser_apppath
set "AA_NAME=%~1"
set "AA_PATH="
for %%R in ("HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths" "HKLM\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\App Paths" "HKCU\SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths") do (
    for /f "tokens=2,*" %%a in ('reg query "%%~R\!AA_NAME!" /ve 2^>nul ^| findstr /i "REG_SZ"') do set "AA_PATH=%%b"
)
if not defined AA_PATH exit /b 0
set "AA_PATH=!AA_PATH:"=!"
call :add_browser "!AA_PATH!"
exit /b 0

:enum_browsers
for /f "tokens=*" %%K in ('reg query "%~1" 2^>nul ^| findstr /i /c:"StartMenuInternet"') do (
    call :enum_browser_one "%%K"
)
exit /b 0

:enum_browser_one
set "EKEY=%~1"
if /i "!EKEY!"=="!EKEY:*StartMenuInternet\=!" exit /b 0
set "BSUB=!EKEY:*StartMenuInternet\=!"
echo !BSUB! | findstr /i "IEXPLORE" >nul && exit /b 0
set "BCMD="
for /f "tokens=2,*" %%a in ('reg query "%EKEY%\shell\open\command" /ve 2^>nul ^| findstr /i "REG_SZ"') do set "BCMD=%%b"
if not defined BCMD exit /b 0
call :extract_exe "!BCMD!"
if defined BEXE call :add_browser "!BEXE!"
exit /b 0

rem ============================================================
rem  主界面：自动检测结果 + 菜单
rem ============================================================
:show_plan
call :apply_version
set "MATCH_PATH="
set "MATCH_VER="
if !EXIST_COUNT! GTR 0 (
    for /l %%i in (1,1,!EXIST_COUNT!) do (
        if /i "!EXIST_TAG_%%i!"=="!PY_TAG!" (
            if not defined MATCH_PATH (
                set "MATCH_PATH=!EXIST_PATH_%%i!"
                set "MATCH_VER=!EXIST_VER_%%i!"
            )
        )
    )
)
echo.
echo ============================================================
echo    PythonMC 全能下载器 · 启动前自动检测
echo ============================================================
echo   Windows 系统 : !OS_LABEL!（!ARCH! 位）
if /i "!LAUNCH_MODE!"=="cli" (
    echo   启动程序    : 命令行版（无窗口，低端电脑友好；不需要 requests / Pillow）
) else (
    echo   启动程序    : 有窗口版（图形界面）
)
if defined MATCH_PATH (
    echo   Python 方案  : 使用已安装的 Python !MATCH_VER!
    echo                  路径：!MATCH_PATH!
) else (
    if !EXIST_COUNT! GTR 0 (
        if "!PY_MODE!"=="manual" (
            echo   Python 方案  : 安装所选 Python !PY_VER!（!ARCH! 位）
            echo                  检测到已安装 Python !BEST_VER!，开始时可选直接使用
        ) else (
            echo   Python 方案  : 直接使用已安装的 Python !BEST_VER!
            echo                  路径：!BEST_PATH!
            echo                  已安装可用，无需下载（推荐版本：!PY_VER!）
        )
    ) else (
        echo   Python 方案  : 未检测到已安装的 Python
        echo                  将自动下载并安装 Python !PY_VER!（!ARCH! 位安装包）
    )
)
if "!DEFAULT_IS_IE!"=="1" (
    echo   默认浏览器  : Internet Explorer（IE 已过时，建议更换；本脚本不会调用 IE）
) else (
    echo   默认浏览器  : !DEFAULT_NAME!（非 IE，正常）
)
if !BROWSER_COUNT! GTR 0 echo   已装其他浏览器: !BROWSER_COUNT! 个
echo ------------------------------------------------------------
echo   [1] 按以上方案自动安排（8 秒后自动开始）
echo   [2] 重新选择 Windows 版本
echo   [3] 手动选择 Python 版本
if /i "!LAUNCH_MODE!"=="cli" (
    set "MODE_LABEL=命令行版（无窗口）"
) else (
    set "MODE_LABEL=有窗口版（图形界面）"
)
echo   [4] 浏览器检测 / 更换默认浏览器
echo   [5] 切换启动版本（当前：!MODE_LABEL!）
echo   [0] 退出
echo ------------------------------------------------------------
choice /c 123450 /n /t 8 /d 1 >nul
if errorlevel 6 goto :exit_script
if errorlevel 5 goto :choose_mode
if errorlevel 4 goto :browser_checkup
if errorlevel 3 goto :choose_python
if errorlevel 2 goto :choose_os
if errorlevel 1 goto :plan_accepted
goto :show_plan

:choose_mode
echo.
echo ============== 选择启动版本 ==============
echo   [1] 有窗口版（图形界面窗口，适合普通电脑）
echo   [2] 命令行版（无窗口纯文字，低端电脑友好，无需 requests / Pillow）
echo   [0] 返回（不修改）
echo.
set "MODESEL="
set /p "MODESEL=请输入 1 / 2 / 0: "
if "!MODESEL!"=="1" set "LAUNCH_MODE=gui"
if "!MODESEL!"=="2" set "LAUNCH_MODE=cli"
goto :show_plan

:choose_os
echo.
echo ============== 选择 Windows 版本 ==============
echo   [1] Windows 7
echo   [2] Windows 8
echo   [3] Windows 8.1
echo   [4] Windows 10 / 11
echo   [0] 返回（不改，保持：!OS_LABEL!）
echo.
set "OSSEL="
set /p "OSSEL=请输入 1-4 或 0: "
if "!OSSEL!"=="1" set "OS_CLASS=0"
if "!OSSEL!"=="1" set "OS_LABEL=Windows 7（手动选择）"
if "!OSSEL!"=="2" set "OS_CLASS=1"
if "!OSSEL!"=="2" set "OS_LABEL=Windows 8（手动选择）"
if "!OSSEL!"=="3" set "OS_CLASS=2"
if "!OSSEL!"=="3" set "OS_LABEL=Windows 8.1（手动选择）"
if "!OSSEL!"=="4" set "OS_CLASS=3"
if "!OSSEL!"=="4" set "OS_LABEL=Windows 10 / 11（手动选择）"
if "!OSSEL!"=="0" goto :show_plan
if not "!OSSEL!"=="1" if not "!OSSEL!"=="2" if not "!OSSEL!"=="3" if not "!OSSEL!"=="4" goto :choose_os_bad
set "PY_MODE=auto"
call :recommend_for_os
call :apply_version
goto :show_plan
:choose_os_bad
echo 输入无效，请输入 1-4 或 0。
goto :choose_os

:choose_python
echo.
echo ============== 选择 Python 版本 ==============
echo   [1] Python 3.8.10   Windows 7 最后支持版
echo   [2] Python 3.9.13   Windows 8.1+
echo   [3] Python 3.10.11  Windows 8.1+
echo   [4] Python 3.11.9   Windows 8.1+，稳定推荐
echo   [5] Python 3.12.10  Windows 8.1+ 最后支持版
echo   [6] Python 3.13.16  Windows 10+
echo   [7] Python 3.14.11  Windows 10+
echo   [8] Python 3.15.3   Windows 10+，最新版
echo   [0] 返回
echo.
set "PYSEL="
set /p "PYSEL=请输入 1-8 或 0: "
set "CANDVER="
if "!PYSEL!"=="1" set "CANDVER=3.8.10"
if "!PYSEL!"=="2" set "CANDVER=3.9.13"
if "!PYSEL!"=="3" set "CANDVER=3.10.11"
if "!PYSEL!"=="4" set "CANDVER=3.11.9"
if "!PYSEL!"=="5" set "CANDVER=3.12.10"
if "!PYSEL!"=="6" set "CANDVER=3.13.16"
if "!PYSEL!"=="7" set "CANDVER=3.14.11"
if "!PYSEL!"=="8" set "CANDVER=3.15.3"
if "!PYSEL!"=="0" goto :show_plan
if not defined CANDVER goto :choose_python_bad
set "PY_VER=!CANDVER!"
call :apply_version
if !PY_MIN_CLASS! GTR !OS_CLASS! (
    echo.
    echo [注意] Python !PY_VER! 官方要求 !PY_REQ_TEXT! 及以上系统；
    echo        当前选择/检测到的系统为：!OS_LABEL!，安装后可能无法运行。
    set "OKGO="
    set /p "OKGO=仍然选择这个版本吗？[Y/N]（默认 N）: "
    if /i not "!OKGO!"=="Y" goto :choose_python
)
set "PY_MODE=manual"
goto :show_plan
:choose_python_bad
echo 输入无效，请输入 1-8 或 0。
goto :choose_python

:browser_checkup
call :detect_browsers
call :detect_browser
echo.
echo ---------- 浏览器检测 ----------
if "!DEFAULT_IS_IE!"=="1" (
    echo  当前默认浏览器: Internet Explorer（IE 已过时，建议更换）
) else (
    echo  当前默认浏览器: !DEFAULT_NAME!（不是 IE，正常）
)
if !BROWSER_COUNT! GTR 0 (
    echo  已安装的非 IE 浏览器:
    for /l %%i in (1,1,!BROWSER_COUNT!) do echo    [%%i] !BROWSER_NAME_%%i! - !BROWSER_EXE_%%i!
) else (
    echo  未检测到 IE 以外的浏览器。
)
if "!DEFAULT_IS_IE!"=="0" (
    echo  当前默认浏览器不是 IE，无需更换。
    echo ----------------------------------
    echo 按任意键返回主界面...
    pause >nul
    goto :show_plan
)
echo.
echo  IE 已停止更新且不安全，建议把默认浏览器改成 Edge / Chrome / Firefox。
if !BROWSER_COUNT! GTR 0 goto :bchk_has
echo  当前没有安装其他浏览器，请先下载安装一个新浏览器：
echo    Chrome:  https://www.google.cn/chrome/
echo    Edge:    https://www.microsoft.com/zh-cn/edge
echo    Firefox: https://www.firefox.com.cn/
echo  本脚本不会调用 IE 打开这些网址，请手动复制到新浏览器中打开。
echo  安装好后重新运行本脚本，就会自动使用新浏览器。
echo.
echo 按任意键返回主界面...
pause >nul
goto :show_plan
:bchk_has
echo.
echo  [C] 打开系统“默认程序”设置，把默认浏览器改成上面已安装的浏览器
echo  [0] 返回，不修改
set "CHSEL="
set /p "CHSEL=请输入 C 或 0: "
if /i "!CHSEL!"=="C" call :open_default_browser_settings
echo 按任意键返回主界面...
pause >nul
goto :show_plan

:open_default_browser_settings
echo.
if "!OS_CLASS!"=="3" (
    echo 正在打开 Windows 设置 - 默认应用 ...
    start "" "ms-settings:defaultapps"
) else (
    echo 正在打开 控制面板 - 默认程序 ...
    start "" control.exe /name Microsoft.DefaultPrograms
)
echo 请在打开的窗口里，把“Web 浏览器 / 默认浏览器”改成 Edge、Chrome 或 Firefox。
echo 小提示：先手动打开一次新浏览器，它通常会提示“设为默认浏览器”，点确认也可以。
echo.
exit /b 0

rem ============================================================
rem  执行流程
rem ============================================================
:plan_accepted
call :resolve_python_plan
if "!NEED_INSTALL!"=="1" (
    call :install_python_flow
    if errorlevel 1 goto :exit_script
)
if not defined USE_PATH set "USE_PATH=!FOUND!"
if not defined USE_VER set "USE_VER=!PY_VER!"
if not defined USE_PATH goto :exit_script
set "PY_EXE=!USE_PATH!"
for %%F in ("!PY_EXE!") do set "PY_DIRPATH=%%~dpF"
set "PYW_EXE=!PY_DIRPATH!pythonw.exe"
if not exist "!PYW_EXE!" set "PYW_EXE="
set "PATH=!PY_DIRPATH!Scripts;!PY_DIRPATH!;%PATH%"
echo.
echo ------------------------------------------------------------
echo  已确认 Python：!PY_EXE!
if defined USE_VER echo  版本：!USE_VER!
echo ------------------------------------------------------------
if /i "!LAUNCH_MODE!"=="cli" goto :plan_cli_launch
call :ensure_pip_packages "!PY_EXE!"
call :launch_app
goto :exit_script
:plan_cli_launch
call :launch_cli
goto :exit_script

:resolve_python_plan
set "NEED_INSTALL=0"
set "USE_PATH="
set "USE_VER="
set "MATCH_PATH="
set "MATCH_VER="
if !EXIST_COUNT! LEQ 0 goto :rp_need
for /l %%i in (1,1,!EXIST_COUNT!) do (
    if /i "!EXIST_TAG_%%i!"=="!PY_TAG!" (
        if not defined MATCH_PATH (
            set "MATCH_PATH=!EXIST_PATH_%%i!"
            set "MATCH_VER=!EXIST_VER_%%i!"
        )
    )
)
if defined MATCH_PATH (
    set "USE_PATH=!MATCH_PATH!"
    set "USE_VER=!MATCH_VER!"
    goto :rp_done
)
if "!PY_MODE!"=="manual" (
    echo.
    echo 检测到已安装 Python !BEST_VER!：!BEST_PATH!
    echo 你要安装的是 Python !PY_VER!（当前未安装）。
    echo   [1] 直接使用已安装的 Python !BEST_VER!（推荐，免下载）
    echo   [2] 仍然下载并安装 Python !PY_VER!
    echo   [0] 退出
    set "RPSEL="
    set /p "RPSEL=请选择（直接回车=1）: "
    if "!RPSEL!"=="2" goto :rp_need
    if "!RPSEL!"=="0" goto :exit_script
    set "USE_PATH=!BEST_PATH!"
    set "USE_VER=!BEST_VER!"
    goto :rp_done
)
set "USE_PATH=!BEST_PATH!"
set "USE_VER=!BEST_VER!"
goto :rp_done
:rp_need
set "NEED_INSTALL=1"
:rp_done
exit /b 0

:install_python_flow
echo.
echo ============================================================
echo   未检测到可用的 Python，开始自动下载安装 Python !PY_VER!
echo ============================================================
set "SETUP_DIR=%TEMP%\PythonMC_Setup"
if not exist "!SETUP_DIR!" md "!SETUP_DIR!" >nul 2>&1
set "INSTALLER=!SETUP_DIR!\!PY_FILE!"
echo.
echo [1/3] 正在下载 Python !PY_VER! 安装包（!ARCH! 位，共 !PY_TOTAL! 字节）...
call :download_file "!PY_FILE!" "!INSTALLER!" "!PY_TOTAL!"
if errorlevel 1 goto :ipf_dl_failed
for %%F in ("!INSTALLER!") do set "FSIZE=%%~zF"
if not "!FSIZE!"=="!PY_TOTAL!" (
    echo [错误] 安装包大小校验失败：!FSIZE! / !PY_TOTAL! 字节
    goto :ipf_dl_failed
)
echo.
echo [2/3] 下载完成。即将打开 Python 安装窗口（被动模式 /passive，会显示进度，不是静默安装）...
echo       用户级安装，无需管理员权限；完成安装后脚本会自动继续。
ping -n 2 127.0.0.1 >nul
start "" /wait "!INSTALLER!" /passive InstallAllUsers=0 PrependPath=1 Include_test=0 Include_launcher=0 Include_doc=0
set "INST_RC=!errorlevel!"
echo 安装程序已结束（退出码 !INST_RC!），正在检查安装结果...
call :find_installed_after
if not defined FOUND goto :ipf_install_failed
set "USE_PATH=!FOUND!"
call :probe_version_only "!USE_PATH!"
if defined PVER set "USE_VER=!PVER!"
if not defined USE_VER set "USE_VER=!PY_VER!"
echo [3/3] Python !USE_VER! 安装成功：!USE_PATH!
del "!INSTALLER!" >nul 2>&1
exit /b 0

:ipf_dl_failed
echo.
echo [错误] 下载失败：已尝试华为云镜像、npmmirror 镜像、Python 官网，以及 bitsadmin / curl / certutil。
echo        请检查网络连接或防火墙是否拦截。
echo   [1] 用浏览器打开 Python 官网下载页（不会调用 IE）
echo   [2] 直接退出
set "FDLSEL="
set /p "FDLSEL=请选择（直接回车=2）: "
if "!FDLSEL!"=="1" call :open_url "https://www.python.org/downloads/"
echo 手动下载安装 Python !PY_VER! 后，重新双击本 bat 即可。
goto :exit_script

:ipf_install_failed
echo.
echo [错误] Python 安装未完成，或安装后未找到 python.exe。
echo 可能原因:
echo   - 在安装窗口中点了取消，或被安全软件拦截
echo   - Windows 7 未安装 SP1 或系统过旧（Win7 请选 Python 3.8.10）
if exist "!INSTALLER!" echo 安装包保留在：!INSTALLER!
echo 请处理后可重新运行本脚本。
goto :exit_script

rem ============================================================
rem  下载（带真实进度条：bitsadmin 轮询字节数；curl 备用；certutil 兜底）
rem ============================================================
:download_file
setlocal EnableDelayedExpansion
set "DF_FILE=%~1"
set "DF_DEST=%~2"
set "DF_TOT=%~3"
for %%F in ("!DF_DEST!") do set "DF_DIR=%%~dpF"
if not exist "!DF_DIR!" md "!DF_DIR!" >nul 2>&1
del /f /q "!DF_DEST!" >nul 2>&1
set "DF_U1=https://mirrors.huaweicloud.com/python/!PY_VER!/!DF_FILE!"
set "DF_U2=https://registry.npmmirror.com/-/binary/python/!PY_VER!/!DF_FILE!"
set "DF_U3=https://www.python.org/ftp/python/!PY_VER!/!DF_FILE!"
set "HAS_BITS=0"
where bitsadmin >nul 2>&1 && set "HAS_BITS=1"
if "!HAS_BITS!"=="0" goto :df_after_bits
call :dl_bits "!DF_U1!" "!DF_DEST!" "!DF_TOT!" "华为云镜像"
if not errorlevel 1 goto :df_success
call :dl_bits "!DF_U2!" "!DF_DEST!" "!DF_TOT!" "npmmirror 镜像"
if not errorlevel 1 goto :df_success
call :dl_bits "!DF_U3!" "!DF_DEST!" "!DF_TOT!" "Python 官网"
if not errorlevel 1 goto :df_success
:df_after_bits
set "HAS_CURL=0"
where curl >nul 2>&1 && set "HAS_CURL=1"
if "!HAS_CURL!"=="0" goto :df_after_curl
echo.
echo  改用系统 curl 下载（带进度条）...
call :dl_curl "!DF_U1!" "!DF_DEST!" "!DF_TOT!" "华为云镜像"
if not errorlevel 1 goto :df_success
call :dl_curl "!DF_U2!" "!DF_DEST!" "!DF_TOT!" "npmmirror 镜像"
if not errorlevel 1 goto :df_success
call :dl_curl "!DF_U3!" "!DF_DEST!" "!DF_TOT!" "Python 官网"
if not errorlevel 1 goto :df_success
:df_after_curl
echo.
echo  改用系统 certutil 备用下载（无进度条，请耐心等待）...
call :dl_certutil "!DF_U1!" "!DF_DEST!" "!DF_TOT!" "华为云镜像"
if not errorlevel 1 goto :df_success
call :dl_certutil "!DF_U2!" "!DF_DEST!" "!DF_TOT!" "npmmirror 镜像"
if not errorlevel 1 goto :df_success
call :dl_certutil "!DF_U3!" "!DF_DEST!" "!DF_TOT!" "Python 官网"
if not errorlevel 1 goto :df_success
echo.
echo [错误] 所有下载方式均失败：!DF_FILE!
endlocal & exit /b 1
:df_success
echo.
echo [完成] 下载成功：!DF_FILE!
endlocal & exit /b 0

:dl_bits
setlocal EnableDelayedExpansion
set "DB_URL=%~1"
set "DB_DEST=%~2"
set "DB_TOT=%~3"
set "DB_SRC=%~4"
set "DB_JOB=pymc_dl_%RANDOM%%RANDOM%"
bitsadmin /cancel %DB_JOB% >nul 2>&1
bitsadmin /create %DB_JOB% >nul 2>&1
if errorlevel 1 (
    echo   [失败] bitsadmin 无法创建下载任务（BITS 服务可能被禁用），尝试下一种方式...
    endlocal & exit /b 1
)
bitsadmin /addfile %DB_JOB% "%DB_URL%" "%DB_DEST%" >nul 2>&1
if errorlevel 1 goto :db_fail_early
bitsadmin /resume %DB_JOB% >nul 2>&1
if errorlevel 1 goto :db_fail_early
echo.
echo  下载来源：!DB_SRC!
echo  !DB_URL!
set /a DB_TOT10=DB_TOT * 10 / 1048576
set /a DB_TOTW=DB_TOT10 / 10
set /a DB_TOTF=DB_TOT10 %% 10
set "DB_LAST=-1"
set "DB_STALL=0"
set "DB_LOOPS=0"
set "DB_PCT=0"
set "DB_CUR=0"
set "DB_STATE="
:db_loop
set /a DB_LOOPS+=1
if !DB_LOOPS! GTR 1800 goto :db_timeout
set "DB_CUR="
for /f "tokens=1" %%N in ('bitsadmin /getbytestransferred %DB_JOB% 2^>nul ^| findstr /r "^ *[0-9][0-9]* *$"') do set "DB_CUR=%%N"
if not defined DB_CUR set "DB_CUR=0"
if !DB_CUR! GTR !DB_TOT! set "DB_CUR=!DB_TOT!"
set "DB_STATE="
for /f "tokens=*" %%S in ('bitsadmin /getstate %DB_JOB% 2^>nul') do set "DB_STATE=%%S"
echo %DB_STATE% | findstr /i /c:"ERROR" /c:"错误" >nul
if not errorlevel 1 goto :db_fail
if !DB_CUR! EQU !DB_LAST! goto :db_nochange
set /a DB_STALL=0
set /a DB_PCT=DB_CUR / (DB_TOT / 100)
if !DB_PCT! GTR 100 set "DB_PCT=100"
set /a DB_FILL=DB_PCT * 30 / 100
set /a DB_LEFT=30 - DB_FILL
set "DB_F1=!BAR_FULL:~0,%DB_FILL%!"
set "DB_E1=!BAR_EMPTY:~0,%DB_LEFT%!"
set "DB_BAR=%DB_F1%%DB_E1%"
set /a DB_CUR10=DB_CUR * 10 / 1048576
set /a DB_CURW=DB_CUR10 / 10
set /a DB_CURF=DB_CUR10 %% 10
echo   [!DB_BAR!] !DB_PCT!%%  !DB_CURW!.!DB_CURF! MB / !DB_TOTW!.!DB_TOTF! MB
set "DB_LAST=!DB_CUR!"
goto :db_poll
:db_nochange
set /a DB_STALL+=1
if !DB_STALL! GTR 45 goto :db_stall
:db_poll
if !DB_CUR! GEQ !DB_TOT! goto :db_complete_start
ping -n 2 127.0.0.1 >nul
goto :db_loop
:db_stall
echo   [超时] 下载长时间没有进度，放弃该来源...
goto :db_fail
:db_timeout
echo   [超时] 下载超过 30 分钟，放弃该来源...
goto :db_fail
:db_fail
bitsadmin /cancel %DB_JOB% >nul 2>&1
del /f /q "%DB_DEST%" >nul 2>&1
echo   [失败] !DB_SRC! 下载失败（状态：!DB_STATE!），尝试下一个下载来源...
endlocal & exit /b 1
:db_fail_early
bitsadmin /cancel %DB_JOB% >nul 2>&1
echo   [失败] bitsadmin 任务启动失败，尝试下一个下载方式...
endlocal & exit /b 1
:db_complete_start
set "DB_RETRY=0"
:db_complete
bitsadmin /complete %DB_JOB% >nul 2>&1
if exist "%DB_DEST%" goto :db_sizecheck
set /a DB_RETRY+=1
if !DB_RETRY! GTR 20 goto :db_timeout2
ping -n 2 127.0.0.1 >nul
goto :db_complete
:db_timeout2
echo   [超时] bitsadmin 无法完成下载任务，放弃该来源...
goto :db_fail
:db_sizecheck
for %%F in ("%DB_DEST%") do set "DB_SIZE=%%~zF"
if "%DB_SIZE%"=="%DB_TOT%" goto :db_done
echo   [校验失败] 文件大小 !DB_SIZE! 与预期 !DB_TOT! 不一致。
goto :db_fail
:db_done
echo   [完成] !DB_SRC! 下载完成，大小校验通过。
endlocal & exit /b 0

:dl_curl
setlocal EnableDelayedExpansion
set "DC_URL=%~1"
set "DC_DEST=%~2"
set "DC_TOT=%~3"
set "DC_SRC=%~4"
echo.
echo  [curl] 来源：!DC_SRC!
del /f /q "!DC_DEST!" >nul 2>&1
curl -L -f --connect-timeout 20 --progress-bar -o "!DC_DEST!" "!DC_URL!"
if errorlevel 1 goto :dc_fail
for %%F in ("!DC_DEST!") do set "DC_SIZE=%%~zF"
if not "!DC_SIZE!"=="!DC_TOT!" goto :dc_fail
endlocal & exit /b 0
:dc_fail
del /f /q "!DC_DEST!" >nul 2>&1
echo   [失败] curl 下载失败：!DC_SRC!
endlocal & exit /b 1

:dl_certutil
setlocal EnableDelayedExpansion
set "DT_URL=%~1"
set "DT_DEST=%~2"
set "DT_TOT=%~3"
set "DT_SRC=%~4"
echo  [certutil] 来源：!DT_SRC!
del /f /q "!DT_DEST!" >nul 2>&1
certutil -urlcache -split -f "!DT_URL!" "!DT_DEST!" >nul 2>&1
if errorlevel 1 goto :dt_fail
if not exist "!DT_DEST!" goto :dt_fail
for %%F in ("!DT_DEST!") do set "DT_SIZE=%%~zF"
if not "!DT_SIZE!"=="!DT_TOT!" goto :dt_fail
endlocal & exit /b 0
:dt_fail
del /f /q "!DT_DEST!" >nul 2>&1
echo   [失败] certutil 下载失败：!DT_SRC!
endlocal & exit /b 1

rem ============================================================
rem  依赖库、启动、浏览器打开
rem ============================================================
:ensure_pip_packages
setlocal EnableDelayedExpansion
set "PIP_PY=%~1"
"%PIP_PY%" -c "import requests, PIL" >nul 2>&1
if not errorlevel 1 goto :epp_ready
echo.
echo 正在检查/安装依赖库 requests、Pillow（首次运行需联网，请稍候）...
"%PIP_PY%" -m pip --version >nul 2>&1
if errorlevel 1 (
    echo pip 不可用，尝试使用 ensurepip 修复...
    "%PIP_PY%" -m ensurepip --upgrade >nul 2>&1
)
echo  [pip 1/3] 使用清华镜像安装...
"%PIP_PY%" -m pip install --disable-pip-version-check --no-warn-script-location -i https://pypi.tuna.tsinghua.edu.cn/simple requests pillow
if not errorlevel 1 goto :epp_check
echo  [pip 2/3] 使用华为云镜像安装...
"%PIP_PY%" -m pip install --disable-pip-version-check --no-warn-script-location -i https://mirrors.huaweicloud.com/repository/pypi/simple requests pillow
if not errorlevel 1 goto :epp_check
echo  [pip 3/3] 使用官方 PyPI 安装...
"%PIP_PY%" -m pip install --disable-pip-version-check --no-warn-script-location requests pillow
:epp_check
"%PIP_PY%" -c "import requests, PIL" >nul 2>&1
if errorlevel 1 goto :epp_warn
echo [OK] 依赖库 requests、Pillow 已就绪。
endlocal & exit /b 0
:epp_ready
echo [OK] 依赖库 requests、Pillow 已就绪。
endlocal & exit /b 0
:epp_warn
echo [警告] requests / Pillow 自动安装失败（可能是网络或镜像问题）。
echo        下载器仍会启动，但部分联网功能可能不可用。
endlocal & exit /b 1

:launch_cli
if not exist "!CLI_APP_PATH!" goto :lc_missing
call :boot_bar 15 "正在检查命令行版程序文件"
call :boot_bar 42 "正在准备命令行版运行环境"
echo.
echo 正在启动 PythonMC 全能下载器（命令行版）...
call :boot_bar 72 "正在加载命令行版主程序"
echo 提示：进入后按数字键选择功能，按 0 退出；下载中可按 Ctrl+C 取消任务。
cd /d "!SCRIPT_DIR!"
call :boot_bar 92 "启动完成，正在进入命令行版"
"%PY_EXE%" "!CLI_APP_PATH!"
exit /b 0
:lc_missing
echo [错误] 找不到命令行版程序文件：!CLI_APP_PATH!
echo 请确认 bat 和 PythonMC全能下载器_命令行版.py 放在同一个文件夹里。
exit /b 1

:launch_app
if not exist "!APP_PATH!" goto :la_missing
call :boot_bar 18 "正在检查 tkinter 界面库"
echo.
echo 正在检查 tkinter 界面库...
"%PY_EXE%" -c "import tkinter" >nul 2>&1
if errorlevel 1 goto :la_notk
call :boot_bar 48 "正在准备启动 PythonMC 全能下载器"
echo 正在启动 PythonMC 全能下载器 ...
if defined PYW_EXE goto :la_pyw
cd /d "!SCRIPT_DIR!"
call :boot_bar 78 "正在加载主界面，请稍候"
"%PY_EXE%" "!APP_PATH!"
exit /b 0
:la_pyw
call :boot_bar 65 "正在创建程序主窗口"
start "" /D "!SCRIPT_DIR!" "!PYW_EXE!" "!APP_PATH!"
call :boot_bar 82 "正在等待主窗口出现"
ping -n 2 127.0.0.1 >nul
call :boot_bar 100 "已启动，本窗口将自动关闭"
echo 已启动，窗口稍后出现。本窗口将自动关闭。
ping -n 2 127.0.0.1 >nul
exit /b 0
:la_missing
echo [错误] 找不到主程序文件：!APP_PATH!
echo 请确认 bat 和 PythonMC全能下载器.py 放在同一个文件夹里。
exit /b 1
:la_notk
echo [错误] 当前 Python 缺少 tkinter 界面库，无法显示窗口。
echo 请安装带 tcltk 的官方 Python，或在主菜单 [3] 手动选择其他 Python 版本。
exit /b 1

:open_url
set "OU_URL=%~1"
call :detect_browsers
call :detect_browser
if "!DEFAULT_IS_IE!"=="0" goto :ou_default_ok
if !BROWSER_COUNT! GTR 0 goto :ou_other
echo.
echo [提示] 当前默认浏览器是 Internet Explorer（IE 已过时、不安全）。
echo 本脚本不会调用 IE；也没有检测到其他浏览器。
echo 请先下载安装一个新浏览器，再把下面的网址打开：
echo    Chrome:    https://www.google.cn/chrome/
echo    Edge:      https://www.microsoft.com/zh-cn/edge
echo    Firefox:   https://www.firefox.com.cn/
echo    Python 官网: !OU_URL!
exit /b 0
:ou_default_ok
echo 正在用默认浏览器打开：!OU_URL!
start "" "!OU_URL!"
exit /b 0
:ou_other
echo.
echo [提示] 默认浏览器是 IE（已过时），本脚本不会调用 IE。
echo 检测到已安装的 !BROWSER_NAME_1!，已直接改用它打开网页（不修改系统默认设置）。
start "" "!BROWSER_EXE_1!" "!OU_URL!"
echo 如需把默认浏览器改成更好的浏览器：重新运行脚本，在主菜单选 [4] 浏览器检测 / 更换默认浏览器。
exit /b 0

:exit_script
echo.
echo 按任意键关闭窗口...
pause >nul
exit /b 0

:unsupported_os
echo.
echo ============================================================
echo  [不支持] 检测到系统：!OS_LABEL!
echo  本脚本需要的 Python 3.8+ 最低要求 Windows 7 SP1 及以上系统。
echo  当前系统过旧，建议升级系统或更换电脑。
echo ============================================================
echo.
pause
exit /b 1
