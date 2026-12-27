@echo off
setlocal
chcp 65001 >nul
pushd "%~dp0.." || exit /b 1
set "output=hardware-%RANDOM%-%RANDOM%.json"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "tools\hardware\collect.ps1" -OutputFile "%output%"
set "result=%errorlevel%"
if "%result%"=="0" (
    echo 硬件配置已保存到 "%CD%\%output%"
    echo 在后台的「参数配置」中点「导入硬件配置」，选择这个文件。
) else (
    echo 采集失败，请检查上面的错误信息。
)
popd
pause
exit /b %result%
