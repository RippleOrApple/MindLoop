@echo off
chcp 65001 >nul
setlocal
pushd "%~dp0" || exit /b 1

where java.exe >nul 2>&1 || (
    echo 未找到 Java。请安装 Java 17 或更高版本并加入 PATH。
    goto failed
)
where npm.cmd >nul 2>&1 || (
    echo 未找到 npm。请安装 Node.js 22.12 或更高版本并加入 PATH。
    goto failed
)

rem 避免重复启动，或误打开占用端口的其他程序。
powershell -NoProfile -Command "if (Get-NetTCPConnection -LocalPort 8080,5173 -State Listen -ErrorAction SilentlyContinue) { exit 1 }; exit 0"
if errorlevel 1 (
    echo 8080 或 5173 端口已被占用。请先关闭之前的启动窗口或释放端口。
    goto failed
)

if not exist "backend\target\prep-0.1.0.jar" (
    call :build_backend
    if errorlevel 1 goto failed
)

if not exist "frontend\node_modules\.bin\vite.cmd" (
    echo 正在安装前端依赖……
    call npm.cmd --prefix frontend ci
    if errorlevel 1 goto failed
)

echo 正在启动后端……
pushd backend || goto failed
start "MindLoop 后端" cmd.exe /k "java -jar target\prep-0.1.0.jar --server.address=127.0.0.1 --server.port=8080"
set "launchStatus=%errorlevel%"
popd
if not "%launchStatus%"=="0" goto failed

rem 等后端能够响应后再启动网页，避免首次打开时请求失败。
powershell -NoProfile -Command "$end = (Get-Date).AddSeconds(45); do { try { $r = Invoke-RestMethod 'http://127.0.0.1:8080/api/v1/questions?page=1&size=1' -TimeoutSec 2; if ($null -ne $r.code -and $r.code -eq 0) { exit 0 } } catch {}; Start-Sleep -Seconds 1 } while ((Get-Date) -lt $end); exit 1"
if errorlevel 1 (
    echo 后端未能就绪，请查看“MindLoop 后端”窗口中的错误。
    goto failed
)

echo 正在启动前端。浏览器将打开 http://127.0.0.1:5173/
set "MINDLOOP_BACKEND=http://127.0.0.1:8080"
pushd frontend || goto failed
start "MindLoop 前端" cmd.exe /k "npm.cmd run dev -- --host 127.0.0.1 --port 5173 --strictPort --open"
set "launchStatus=%errorlevel%"
popd
if not "%launchStatus%"=="0" goto failed
popd
exit /b 0

:build_backend
rem 缺少可运行包时用 Maven 构建后端。
where mvn.cmd >nul 2>&1 || (
    echo 未找到 Maven。首次构建需要安装 Maven，并将它加入 PATH。
    exit /b 1
)
echo 正在构建后端……
if exist ".maven-cache\" (
    call mvn.cmd -f backend\pom.xml "-Dmaven.repo.local=%~dp0.maven-cache" -DskipTests package
) else (
    call mvn.cmd -f backend\pom.xml -DskipTests package
)
exit /b %errorlevel%

:failed
echo 启动未完成。请检查上方提示。
popd
pause
exit /b 1
