#requires -Version 5.1
<#
.SYNOPSIS
    MiniCoze · RAG 联调一键引导：把「拉下来的仓库」跑到「检索能命中」。

.DESCRIPTION
    依次完成：
      1. 起 pgvector 容器（docker compose up -d postgres）
      2. 准备 .env.local（没有就从 .env.local.example 复制，并自动生成两把必需密钥）
      3. 构建后端 jar（没有就 mvn package）
      4. 起后端（MOCK_MODEL_SERVICE_ENABLED=true，指向本机库）
      5. 等健康检查通过（此时 Flyway 已把表建出来，含 model_config）
      6. 注册联调用户 testuser@example.com
      7. 灌入联调测试数据（scripts/rag-review-testdata.sql，自动 seed 模型）
      8. 跑一次检索自检并打印命中数与分数

.PARAMETER DbName
    本机直跑使用的库名（按需新建）。必须与后端连的库一致。

.PARAMETER Port
    后端端口（默认 8080）。端口已被占用时沿用已在跑的实例，不重复启动。

.PARAMETER SkipBackend
    只做数据准备，不起后端（后端已在自己窗口跑着时用）。

.PARAMETER AllowOutOfOrder
    默认关闭。存量库（已经跑过 V1.9 模型管理表）上，核心 A 的绑定表迁移 V1.6.4
    版本号低于当前最大版本，属于 out-of-order，Flyway 默认直接拒绝启动。
    打开这个开关 = 本地接受「乱序补跑迁移」，DDL 仍然是核心 A 自己的脚本。
    不开：只支持「全新空库」按序迁移（全新库本来就该按序跑，不需要这个开关）。

.EXAMPLE
    powershell -NoProfile -File scripts/rag-review-bootstrap.ps1

.EXAMPLE
    powershell -NoProfile -File scripts/rag-review-bootstrap.ps1 -DbName minicoze_review -AllowOutOfOrder

.NOTES
    🔴 本脚本只用于本地联调：它把 mock 模型服务打开（MOCK_MODEL_SERVICE_ENABLED=true），
       凭据与向量都走本进程 mock 端点，不碰任何真实 API Key。
    🔴 不改 .env.local 里的 SPRING_DATASOURCE_URL：启动时用进程环境变量覆盖
       （操作系统环境变量优先级高于 spring.config.import 进来的 .env.local）。
#>

param(
    [string]$DbName = 'minicoze',
    [string]$DbUser = 'minicoze',
    [string]$DbPass = 'minicoze',
    [int]$Port = 8080,
    [string]$Email = 'testuser@example.com',
    [string]$Password = 'Test123456',
    [switch]$SkipBackend,
    [switch]$AllowOutOfOrder
)

$ErrorActionPreference = 'Stop'
# 控制台输出用 UTF8（否则中文在 GBK 控制台里是乱码）
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Step($m) { Write-Host "`n=== $m" -ForegroundColor Cyan }
function Ok($m)   { Write-Host "  [ok] $m" -ForegroundColor Green }
function Info($m) { Write-Host "  $m" }
function Die($m)  { Write-Host "  [!!] $m" -ForegroundColor Red; exit 1 }

# 后端进程：必须「不继承调用方的 stdout 管道」，否则子进程一直握着管道，
# 调用方（CI / 脚本 / 管道）会等不到 EOF 而挂住。
# 用 Win32_Process.Create 起一个 cmd 包装（不继承句柄），日志重定向进文件。
# 🔴 Win32_Process.Create 不会继承当前进程的环境变量（WMI 服务自己的 env），
#    所以环境变量必须显式写进命令行（set "K=V" && ...）。
function Start-Backend($jarPath, $workDir, $logPath, $envVars) {
    $setters = ''
    if ($envVars) {
        foreach ($k in $envVars.Keys) { $setters += "set `"$k=$($envVars[$k])`" && " }
    }
    $cmdLine = "cmd /c $setters java -jar `"$jarPath`" > `"$logPath`" 2>&1"
    $r = Invoke-CimMethod -ClassName Win32_Process -MethodName Create `
        -Arguments @{ CommandLine = $cmdLine; CurrentDirectory = $workDir }
    if ($r.ReturnValue -ne 0) { Die "启动后端失败：$($r.ReturnValue)" }
    return $r.ProcessId
}
function Stop-BackendTree([int]$processId, [int]$port) {
    # 本函数内不要让 taskkill 的 stderr 变成终止性错误（进程可能已经自己退出了）
    $ErrorActionPreference = 'Continue'
    if ($processId -gt 0) { cmd /c "taskkill /PID $processId /T /F > nul 2>&1" }
    # 兜底：干掉还占着端口的进程（java 可能已被 cmd 包了一层）
    try {
        $conns = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
        foreach ($c in $conns) { Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue }
    } catch { }
    Start-Sleep -Seconds 2
}

# ---------------------------------------------------------------- 1. Docker
Step "1/8 Docker 与 pgvector 容器"
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Die "找不到 docker，请先安装并启动 Docker Desktop" }
$container = docker ps --filter "name=^minicoze-postgres$" --format "{{.Names}}"
if (-not $container) {
    Info "启动 postgres 容器（首次会拉 pgvector 镜像，较慢）..."
    docker compose up -d postgres
}
$healthy = $false
for ($i = 0; $i -lt 40; $i++) {
    $state = docker inspect -f '{{.State.Health.Status}}' minicoze-postgres 2>$null
    if ($state -eq 'healthy') { $healthy = $true; break }
    Start-Sleep -Seconds 3
}
if (-not $healthy) { Die "postgres 容器没有变 healthy（docker logs minicoze-postgres 看原因）" }
Ok "postgres healthy"

$exists = docker exec minicoze-postgres psql -U $DbUser -tAc "SELECT 1 FROM pg_database WHERE datname='$DbName'" 2>$null
if ($exists -ne '1') {
    Info "创建数据库 $DbName ..."
    docker exec minicoze-postgres createdb -U $DbUser $DbName
}
Ok "数据库 $DbName 就绪"

# ------------------------------------------------------- 2. .env.local 准备
Step "2/8 .env.local（本地密钥与地址）"
$envLocal = Join-Path $root '.env.local'
if (-not (Test-Path $envLocal)) {
    Copy-Item (Join-Path $root '.env.local.example') $envLocal
    Ok "已从 .env.local.example 复制出 .env.local"
}
function Ensure-Var([string]$name, [scriptblock]$generator) {
    # 🔴 显式 -Encoding UTF8：Windows PowerShell 5.1 默认按 GBK 读，
    #    注释里的中文会把后面的 ASCII 首字母吞掉（'M' 被当成汉字的次字节），
    #    于是 "MODEL_API_KEY_AES_KEY=..." 这行匹配不上 → 重复追加密钥。
    $text = Get-Content $envLocal -Raw -Encoding UTF8
    if ($text -match "(?m)^$name\s*=\s*\S") { return }
    $value = & $generator
    Add-Content -Path $envLocal -Value ("$name=$value") -Encoding UTF8
    Info "已生成 $name"
}
Ensure-Var 'MODEL_API_KEY_AES_KEY' { openssl rand -base64 32 }
Ensure-Var 'AGENT_INTERNAL_TOKEN'  { openssl rand -hex 32 }
Ok ".env.local 就绪（数据库地址由本脚本用环境变量覆盖为 $DbName）"

# ------------------------------------------------------------- 3. 构建 jar
Step "3/8 后端 jar"
$jar = Join-Path $root 'minicoze-server\target\minicoze-server-0.1.0-SNAPSHOT.jar'
if (-not (Test-Path $jar)) {
    Info "构建中（首次较慢）..."
    Push-Location $root
    try { mvn -q -pl minicoze-server -am package -DskipTests } finally { Pop-Location }
}
if (-not (Test-Path $jar)) { Die "jar 没构建出来：$jar" }
Ok "jar 就绪"

# -------------------------------------------------------------- 4. 起后端
Step "4/8 启动后端"
# 🔴 存量库兼容（默认关闭，只在显式 -AllowOutOfOrder 时生效）：
#    核心 A 的迁移是 V1.6.4，而 V1.9（模型管理表）已上线 → 对已经跑过 V1.9 的库，
#    V1.6.4 属于 out-of-order，Flyway 默认直接校验失败、应用起不来。
#    打开开关 = 本地接受乱序补跑（DDL 仍是核心 A 自己的脚本）；正式修法是核心 A
#    把版本号改成 > V1.9。
#
# 另外两个变量必须进到子进程的环境里（.env.local 里的 SPRING_DATASOURCE_URL 指向的是别的库）
$backendEnv = @{
    SPRING_DATASOURCE_URL                        = "jdbc:postgresql://localhost:5432/$DbName"
    MOCK_MODEL_SERVICE_ENABLED                   = 'true'
    KNOWLEDGE_FILE_FETCH_ALLOW_PRIVATE_ADDRESSES = 'true'
}
if ($AllowOutOfOrder) {
    $backendEnv['SPRING_FLYWAY_OUT_OF_ORDER'] = 'true'
    Info "已开启 -AllowOutOfOrder：存量库上允许乱序补跑核心 A 的 V1.6.4"
}

# 🔴 核心 A 的迁移写的是 ADD COLUMN（不幂等）：如果这个库里已经有人手工补过
#    created_by（早期按《知识库绑定表契约》文档手工补过），迁移会直接失败。
#    这里在起后端前把空列删掉，交给核心 A 的迁移自己重建（列里没有数据，不丢信息）。
$hasTable = (docker exec minicoze-postgres psql -U $DbUser -d $DbName -tAc `
    "select count(*) from information_schema.tables where table_name='flyway_schema_history' and table_schema='public';" 2>$null | Select-Object -Last 1)
$hasCol = (docker exec minicoze-postgres psql -U $DbUser -d $DbName -tAc `
    "select count(*) from information_schema.columns where table_name='agent_kb_binding' and column_name='created_by';" 2>$null | Select-Object -Last 1)
$hasMig = '0'
$legacy = ''
if ("$hasTable".Trim() -eq '1') {
    $hasMig = (docker exec minicoze-postgres psql -U $DbUser -d $DbName -tAc `
        "select count(*) from flyway_schema_history where version='1.6.4' and success;" 2>$null | Select-Object -Last 1)
    # 早期版本遗留的库：迁移历史里有当前代码已经不存在的版本（例如 1.4），这类库起不来
    $legacy = (docker exec minicoze-postgres psql -U $DbUser -d $DbName -tAc `
        "select coalesce(string_agg(version, ','),'') from flyway_schema_history where version in ('1.4','1.5');" 2>$null | Select-Object -Last 1)
}
if ("$legacy".Trim() -ne '') {
    Die "库 $DbName 是早期版本遗留的库（迁移历史里还有 $legacy，当前代码已无这些迁移），Flyway 校验必失败。请换一个库名重跑（例如 -DbName minicoze_review），或先 DROP DATABASE $DbName。"
}
if ($AllowOutOfOrder -and "$hasCol".Trim() -eq '1' -and "$hasMig".Trim() -eq '0') {
    Info "库里已有手工补的 created_by 列、而 V1.6.4 还没应用 → 先删空列，交给核心 A 的迁移重建"
    docker exec minicoze-postgres psql -U $DbUser -d $DbName -c `
        "ALTER TABLE IF EXISTS agent_kb_binding DROP COLUMN IF EXISTS created_by; ALTER TABLE IF EXISTS agent_plugin_binding DROP COLUMN IF EXISTS created_by; ALTER TABLE IF EXISTS agent_workflow_binding DROP COLUMN IF EXISTS created_by;" | Out-Null
}
if (-not $SkipBackend) {
    $busy = $null
    try { $busy = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction Stop } catch { $busy = $null }
    if ($busy) {
        Info "端口 $Port 已被占用（PID $($busy[0].OwningProcess)）：沿用已在跑的实例"
        $SkipBackend = $true
    } else {
        $log = Join-Path $root 'server-run.log'
        $procId = Start-Backend $jar $root $log $backendEnv
        Info "后端已后台启动（PID $procId），日志：$log"
    }
}

# ------------------------------------------------------------ 5. 健康检查
Step "5/8 健康检查（Flyway 迁移也在这一步完成）"
$base = "http://localhost:$Port/api"

function Wait-Healthy([int]$attempts, $logPath) {
    for ($i = 0; $i -lt $attempts; $i++) {
        try {
            $r = Invoke-RestMethod -Uri "$base/health" -Method Get -TimeoutSec 2
            if ($r.code -eq 0) { return $true }
        } catch { }
        # 启动期校验失败会直接让进程退出：早点发现，别干等满超时
        if ($logPath -and (Test-Path $logPath)) {
            try {
                $t = Get-Content $logPath -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
                if ($t -and $t -match '契约校验失败') { return $false }
            } catch { }
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

$alive = Wait-Healthy 60 $log
if (-not $alive -and $procId) {
    # 🔴 兜底：若后端因 agent_kb_binding 缺 created_by 而启动失败（迁移没跑到），
    #    本地补列后重启。正常情况下这一步用不到（迁移会自己加列）。
    $logText = ''
    if (Test-Path $log) { $logText = Get-Content $log -Raw -Encoding UTF8 }
    if ($logText -match '绑定表契约校验失败' -and $logText -match 'created_by') {
        Info "命中已知拦路虎：agent_kb_binding 缺 created_by（迁移 V1.6.4 未生效）"
        Info "→ 本地兜底补列"
        docker exec minicoze-postgres psql -U $DbUser -d $DbName -c `
            "ALTER TABLE agent_kb_binding ADD COLUMN IF NOT EXISTS created_by BIGINT;" | Out-Null
        Stop-BackendTree $procId $Port
        $procId = Start-Backend $jar $root $log $backendEnv
        Info "已重启后端（PID $procId）"
        $alive = Wait-Healthy 60 $log
    }
}
if (-not $alive) {
    $logText = ''
    if (Test-Path $log) { $logText = Get-Content $log -Raw -Encoding UTF8 }
    Write-Host "  后端没就绪，常见原因：" -ForegroundColor Red
    if ($logText -match 'Migration checksum mismatch for migration version ([0-9.]+)') {
        $ver = $Matches[1]
        Write-Host "   · 迁移 $ver 的 checksum 与当前文件不一致（该库跑过旧版本的文件）"
        Write-Host "     修复：UPDATE flyway_schema_history SET checksum = <当前文件的值> WHERE version = '$ver';"
    }
    if ($logText -match 'Detected applied migration not resolved locally: ([0-9.]+)') {
        $ver = $Matches[1]
        Write-Host "   · 该库迁移历史里有当前代码已不存在的迁移 $ver（早期版本遗留）"
        Write-Host "     处理：换一个库名重跑（例如 -DbName minicoze_review），或先 DROP DATABASE $DbName"
    }
    if ($logText -match 'Detected resolved migration not applied to database: ([0-9.]+)') {
        $ver = $Matches[1]
        Write-Host "   · 迁移 $ver 待应用但版本号低于当前最大版本（out-of-order）"
        Write-Host "     存量库：重跑时加 -AllowOutOfOrder；根治要核心 A 把版本号改成 > V1.9"
    }
    if ($logText -match 'column .* created_by .* already exists') {
        Write-Host "   · 库里已有手工补的 created_by 列，与核心 A 的 ADD COLUMN 撞了（脚本已尝试先删空列）"
    }
    Write-Host "   · 日志：$log"
    exit 1
}
Ok "后端就绪 $base"

# ------------------------------------------------------------ 6. 注册用户
Step "6/8 联调用户"
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$regBody = @{ email = $Email; password = $Password; confirmPassword = $Password } | ConvertTo-Json
# 🔴 注册接口对「邮箱已存在」可能返回 HTTP 200 + 业务 code != 0（不抛异常），
#    所以不能只看有没有抛异常，必须看返回里的 code，否则会拿着没有令牌的会话去做检索。
$regOk = $false
try {
    $regRes = Invoke-RestMethod -Uri "$base/auth/register" -Method Post -WebSession $session `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($regBody))
    if ("$($regRes.code)".Trim() -eq '0') { $regOk = $true }
} catch { }
if ($regOk) {
    Ok "注册成功：$Email"
} else {
    Info "注册未成功（可能已存在），改用登录"
    $loginBody = @{ username = $Email; password = $Password } | ConvertTo-Json
    $loginRes = Invoke-RestMethod -Uri "$base/auth/login" -Method Post -WebSession $session `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($loginBody))
    if ("$($loginRes.code)".Trim() -ne '0') {
        Die "登录失败：code=$($loginRes.code) message=$($loginRes.message)"
    }
    Ok "登录成功：$Email"
}

# -------------------------------------------------------- 7. 灌测试数据
Step "7/8 联调测试数据"
# 用 cmd 重定向喂 stdin：PowerShell 管道会按系统编码重编码，SQL 里的中文会坏
$sqlFile = Join-Path $root 'scripts\rag-review-testdata.sql'
cmd /c "docker exec -i minicoze-postgres psql -U $DbUser -d $DbName < `"$sqlFile`" 2>&1" | ForEach-Object { Write-Host "  $_" }
Ok "测试数据已灌入 $DbName"

# ------------------------------------------------------------ 8. 检索自检
Step "8/8 检索自检"
$q = @{ query = '退货政策'; topK = 5; minScore = 0.1 } | ConvertTo-Json
# 用原始字节 + 显式 UTF-8 解码：响应头没有 charset 时，PS 5.1 会按 ANSI 解码导致中文乱码
$raw = Invoke-WebRequest -Uri "$base/knowledge-bases/2115835313262862337/retrieve-test" -Method Post `
    -WebSession $session -ContentType 'application/json; charset=utf-8' `
    -Body ([System.Text.Encoding]::UTF8.GetBytes($q))
$res = [System.Text.Encoding]::UTF8.GetString($raw.RawContentStream.ToArray()) | ConvertFrom-Json
if ($res.code -ne 0) {
    Write-Host "  检索失败：code=$($res.code) message=$($res.message)" -ForegroundColor Red
    Write-Host "  常见原因："
    Write-Host "   · MOCK_MODEL_SERVICE_ENABLED 没开，或后端不是本脚本起的"
    Write-Host "   · 灌数据的库与后端连的库不是同一个（看 .env.local 的 SPRING_DATASOURCE_URL）"
    exit 1
}
$hit = $res.data.hits | Select-Object -First 1
Write-Host "  命中数：$($res.data.returnedCount)  top1Score：$($res.data.top1Score)" -ForegroundColor Green
if ($hit) { Write-Host ("  首条内容：" + $hit.content.Substring(0, [Math]::Min(40, $hit.content.Length)) + "...") }
Write-Host "`n完成。检索自检地址：$base/knowledge-bases/2115835313262862337/retrieve-test" -ForegroundColor Cyan
