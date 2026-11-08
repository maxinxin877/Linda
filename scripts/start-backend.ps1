#!/usr/bin/env pwsh
<#
.SYNOPSIS
    启动 minicoze-server，自动加载 .env.local 并配置出站代理。

.DESCRIPTION
    解决两个反复踩到的坑：

    1) 环境变量只在启动时读一次
       Spring 通过 spring.config.import 加载仓库根的 .env.local，但那是「配置文件」通道；
       若在外部 set 了同名变量，会覆盖文件里的值。本机历史上有过手动多设一把错的
       MODEL_API_KEY_AES_KEY、导致所有模型 Key 解不开（50001）的事故。
       这里统一从 .env.local 一次性灌入进程环境，不再手写任何密钥。

    2) Java 不读 Windows 系统代理
       Google OAuth 端点（oauth2.googleapis.com）国内直连超时（实测 22s 才失败）。
       必须在启动命令里带 -Dhttps.proxyHost 等参数。
       但又不能全局走代理：siliconflow / deepseek / 阿里云 OSS 都是国内直连更快更稳，
       所以用 nonProxyHosts 把国内域名排除掉。

.PARAMETER Port
    服务端口，默认 8080。WorkBuddy 宿主会注入 SERVER__PORT 顶掉默认值，这里显式覆盖。

.PARAMETER Jar
    jar 路径，默认 target/minicoze-server-0.1.0-SNAPSHOT.jar。

.PARAMETER Rebuild
    先执行 mvnw package -DskipTests 再启动。

.PARAMETER Foreground
    前台运行（默认后台，日志写 tmp/backend-start.log）。

.EXAMPLE
    ./scripts/start-backend.ps1
    ./scripts/start-backend.ps1 -Rebuild
    ./scripts/start-backend.ps1 -Port 8081 -Foreground
#>
param(
    [int]$Port = 8080,
    [string]$Jar = "target/minicoze-server-0.1.0-SNAPSHOT.jar",
    [switch]$Rebuild,
    [switch]$Foreground
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$serverDir = Join-Path $repoRoot 'minicoze-server'
Set-Location $serverDir

# ---------------------------------------------------------------------------
# Java 环境
# ---------------------------------------------------------------------------
if (-not $env:JAVA_HOME) {
    $candidate = 'C:\Users\zhuta\.jdks\ms-17.0.20.1'
    if (Test-Path $candidate) {
        $env:JAVA_HOME = $candidate
    } else {
        throw "未设置 JAVA_HOME，且默认路径 $candidate 不存在"
    }
}
Write-Host "[start] JAVA_HOME = $env:JAVA_HOME" -ForegroundColor DarkGray

# ---------------------------------------------------------------------------
# 端口占用检查：占着就明确报错，不要出现「启动后连的是老进程」这种迷惑现象
# ---------------------------------------------------------------------------
$existing = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($existing) {
    $owner = Get-Process -Id $existing.OwningProcess -ErrorAction SilentlyContinue
    throw "端口 $Port 已被占用（PID $($existing.OwningProcess) $($owner.ProcessName)）。先停止它，或用 -Port 指定其他端口。"
}

# ---------------------------------------------------------------------------
# 从 .env.local 灌入环境变量
# 两个候选路径：从 minicoze-server 启动用 ..\.env.local，从仓库根启动用 .env.local
# ---------------------------------------------------------------------------
$envFile = $null
foreach ($p in @((Join-Path $repoRoot '.env.local'), (Join-Path $serverDir '.env.local'))) {
    if (Test-Path $p) { $envFile = $p; break }
}
if (-not $envFile) {
    throw "找不到 .env.local（应在仓库根目录）。缺少密钥文件时服务起不来。"
}

$loaded = 0
Get-Content $envFile -Encoding UTF8 | ForEach-Object {
    $line = $_.Trim()
    if (-not $line -or $line.StartsWith('#')) { return }
    if ($line -notmatch '^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$') { return }
    $name = $Matches[1]
    $value = $Matches[2].Trim()
    Set-Item -Path "env:$name" -Value $value
    $script:loaded++
}
Write-Host "[start] 已从 .env.local 加载 $loaded 个变量" -ForegroundColor DarkGray

# 这几个缺失会直接导致启动失败或功能异常，提前拦一道
foreach ($required in @('MODEL_API_KEY_AES_KEY', 'AGENT_INTERNAL_TOKEN', 'ALIYUN_OSS_ACCESS_KEY_ID')) {
    if (-not (Get-Item "env:$required" -ErrorAction SilentlyContinue)) {
        throw ".env.local 缺少必填项：$required"
    }
}

# 端口以参数为准，覆盖可能存在的 SERVER__PORT（WorkBuddy 宿主会注入）
$env:SERVER_PORT = "$Port"

# ---------------------------------------------------------------------------
# 出站代理
# Google / GitHub 需要代理；国内服务排除，直连更快也更稳。
# 代理端口若与你的客户端不同，改这里或设 MINICOZE_PROXY_PORT 覆盖。
# ---------------------------------------------------------------------------
$proxyPort = if ($env:MINICOZE_PROXY_PORT) { $env:MINICOZE_PROXY_PORT } else { '7897' }
$proxyHost = if ($env:MINICOZE_PROXY_HOST) { $env:MINICOZE_PROXY_HOST } else { '127.0.0.1' }

# 通了才配代理，否则会把本来能直连的请求也拖进超时
$proxyAlive = $null -ne (Get-NetTCPConnection -LocalPort $proxyPort -State Listen -ErrorAction SilentlyContinue)
if ($proxyAlive) {
    Write-Host "[start] 检测到代理 $proxyHost`:$proxyPort，Google/GitHub 走代理" -ForegroundColor DarkGray
} else {
    Write-Warning "代理端口 $proxyPort 没有监听。Google / GitHub 登录会因直连超时而失败（其他功能不受影响）。"
}

$nonProxyHosts = @(
    'localhost', '127.0.0.1',
    '*.aliyuncs.com',        # 阿里云 OSS / DashScope
    '*.siliconflow.cn',      # 硅基流动
    '*.deepseek.com',
    '*.moonshot.cn',         # Kimi
    '*.minimaxi.com',
    '*.tencentcloudapi.com',
    '*.volces.com'           # 火山方舟
) -join '|'

$javaArgs = @()
if ($proxyAlive) {
    $javaArgs += @(
        "-Dhttps.proxyHost=$proxyHost",
        "-Dhttps.proxyPort=$proxyPort",
        "-Dhttp.proxyHost=$proxyHost",
        "-Dhttp.proxyPort=$proxyPort",
        "-Dhttp.nonProxyHosts=$nonProxyHosts"
    )
}

# ---------------------------------------------------------------------------
# 构建与启动
# ---------------------------------------------------------------------------
if ($Rebuild) {
    Write-Host "[start] 打包中（跳过测试）..." -ForegroundColor Yellow
    & (Join-Path $serverDir 'mvnw.cmd') -o package -DskipTests -q
    if ($LASTEXITCODE -ne 0) { throw "打包失败" }
}

if (-not (Test-Path $Jar)) {
    throw "找不到 $Jar。先执行 ./scripts/start-backend.ps1 -Rebuild"
}

$jarFull = (Resolve-Path $Jar).Path
Write-Host "[start] 启动 $jarFull（端口 $Port）" -ForegroundColor Green

if ($Foreground) {
    & "$env:JAVA_HOME\bin\java.exe" @javaArgs -jar $jarFull
} else {
    $logFile = Join-Path $repoRoot 'tmp\backend-start.log'
    New-Item -ItemType Directory -Path (Split-Path $logFile) -Force | Out-Null
    Start-Process -FilePath "$env:JAVA_HOME\bin\java.exe" `
        -ArgumentList (@($javaArgs) + @('-jar', $jarFull)) `
        -RedirectStandardOutput $logFile `
        -RedirectStandardError "$logFile.err" `
        -WindowStyle Hidden
    Write-Host "[start] 后台启动中，日志：$logFile" -ForegroundColor Green

    # 等端口起来，给出明确结论，而不是让用户自己去猜
    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 2
        if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
            try {
                $health = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/health" -TimeoutSec 5
                if ($health.data.status -eq 'up') {
                    Write-Host "[start] 就绪：http://127.0.0.1:$Port/api  (health=up)" -ForegroundColor Green
                    return
                }
            } catch {
                # 端口在监听但健康检查还没通，继续等
            }
        }
    }

    Write-Warning "90 秒内未就绪，请查看日志：$logFile"
    exit 1
}
