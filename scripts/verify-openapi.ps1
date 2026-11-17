# 核心 D 对外 API 验收脚本（真实上游）
#
# 用法：
#   $env:MINICOZE_API_KEY='sk-xxxx'    # 不传则自动建一把
#   powershell -ExecutionPolicy Bypass -File scripts\verify-openapi.ps1 -AgentId 2117296136080928770
#
# 判定标准（与 docs/40 第 11 节一致）：
#   1) /run code=0 且 references 非空
#   2) /run toolCalls 含目标插件
#   3) /stream 有 start、无 error、reference >= 1
#   4) usage 有 token 用量
param(
    [string]$BaseUrl = 'http://localhost:8080/api',
    [string]$AgentId = '',
    [string]$ApiKey = $env:MINICOZE_API_KEY,
    [string]$ToolCode = 'get_weather',
    [int]$TimeoutSec = 120
)

$ErrorActionPreference = 'Stop'
$script:Results = New-Object System.Collections.ArrayList

function Section($t) {
    Write-Host ''
    Write-Host ('=== ' + $t + ' ===') -ForegroundColor Cyan
}

function Check($name, $ok, $detail) {
    $script:Results.Add([pscustomobject]@{
        Item   = $name
        Result = $(if ($ok) { 'PASS' } else { 'FAIL' })
        Detail = $detail
    }) | Out-Null
    $mark = $(if ($ok) { '[PASS]' } else { '[FAIL]' })
    $color = $(if ($ok) { 'Green' } else { 'Red' })
    Write-Host ($mark + ' ' + $name + ' -- ' + $detail) -ForegroundColor $color
}

function Api($method, $path, $body, $headers) {
    $h = @{ 'Content-Type' = 'application/json' }
    if ($headers) { foreach ($k in $headers.Keys) { $h[$k] = $headers[$k] } }
    if ($ApiKey) { $h['Authorization'] = 'Bearer ' + $ApiKey }
    $p = @{ Method = $method; Uri = $BaseUrl + $path; Headers = $h; TimeoutSec = $TimeoutSec }
    if ($null -ne $body) { $p['Body'] = ($body | ConvertTo-Json -Depth 10 -Compress) }
    try {
        return Invoke-RestMethod @p
    } catch {
        $d = ''
        try { $d = $_.ErrorDetails.Message } catch { }
        throw ('HTTP failed ' + $method + ' ' + $path + '; ' + $_.Exception.Message + ' ' + $d)
    }
}

Section '准备'
if ([string]::IsNullOrWhiteSpace($AgentId)) {
    Write-Host '缺少 -AgentId' -ForegroundColor Red
    exit 2
}
Write-Host ('BaseUrl = ' + $BaseUrl)
Write-Host ('AgentId = ' + $AgentId)

if ([string]::IsNullOrWhiteSpace($ApiKey)) {
    $idem = 'verify-' + [guid]::NewGuid().ToString('N').Substring(0, 16)
    # 绑定 agentId：这把 Key 就能同时验「带 ID 的旧地址」与「不带 ID 的新地址」
    $c = Api 'POST' '/v1/api-keys' @{ name = 'verify-openapi'; qpsLimit = 10; dailyLimit = 1000; agentId = [long]$AgentId } @{ 'Idempotency-Key' = $idem }
    if ($c.code -ne 0) {
        Write-Host ('建 Key 失败: ' + $c.message) -ForegroundColor Red
        exit 2
    }
    $ApiKey = $c.data.secret
    Write-Host ('已建 Key: ' + $c.data.keyPrefix + '****  绑定智能体: ' + $c.data.agentId)
} else {
    Write-Host '使用 MINICOZE_API_KEY'
}

Section '场景1 同步 /run（真实上游，地址带 agentId 的旧写法）'
$run = $null
try {
    $run = Api 'POST' ('/v1/agents/' + $AgentId + '/run') @{ messages = @(@{ role = 'user'; content = '你们的退货政策是什么？' }) }
} catch {
    Check '/run 请求可达' $false $_.Exception.Message
}

if ($null -ne $run) {
    Check '/run 返回 code=0' ($run.code -eq 0) ('code=' + $run.code + ' message=' + $run.message)

    $refs = @($run.data.references)
    $scores = ($refs | ForEach-Object { $_.score }) -join ','
    Check 'references 非空' ($refs.Count -gt 0) ($refs.Count.ToString() + ' 条；score=' + $scores)

    $tools = @($run.data.toolCalls)
    $names = ($tools | ForEach-Object { $_.toolName }) -join ','
    $states = ($tools | ForEach-Object { $_.status }) -join ','
    $hit = $tools | Where-Object { $_.toolName -like ('*' + $ToolCode + '*') }
    Check ('toolCalls 含 ' + $ToolCode) ($null -ne $hit) ('工具 ' + $names + '；状态 ' + $states)

    $u = $run.data.usage
    $hasUsage = ($null -ne $u) -and ($u.totalTokens -gt 0)
    Check 'usage 有 token' $hasUsage ('total=' + $u.totalTokens + ' ttft=' + $u.ttftMs + 'ms duration=' + $u.durationMs + 'ms')

    if ($run.data.content) {
        $flat = ($run.data.content -replace '\s+', ' ')
        $n = [Math]::Min(140, $flat.Length)
        Write-Host ('回答: ' + $flat.Substring(0, $n)) -ForegroundColor DarkGray
    }
}

Section '场景1b 同步 /run（地址不带 agentId，智能体由 Key 绑定决定）'
$run2 = $null
try {
    $run2 = Api 'POST' '/v1/agents/run' @{ messages = @(@{ role = 'user'; content = '你们的退货政策是什么？' }) }
} catch {
    Check '/v1/agents/run 请求可达' $false $_.Exception.Message
}

if ($null -ne $run2) {
    Check '新地址 /v1/agents/run 返回 code=0' ($run2.code -eq 0) ('code=' + $run2.code + ' message=' + $run2.message)
    $refs2 = @($run2.data.references)
    Check '新地址 references 非空' ($refs2.Count -gt 0) ($refs2.Count.ToString() + ' 条')
    Check '新地址返回内容' ([bool]$run2.data.content) (([string]$run2.data.content).Substring(0, [Math]::Min(60, ([string]$run2.data.content).Length)))
}

Section '场景2 流式 /stream（真实上游）'
$tmp = Join-Path $env:TEMP ('vs-' + [guid]::NewGuid().ToString('N'))
$bf = $tmp + '.json'
$of = $tmp + '.txt'
@{ messages = @(@{ role = 'user'; content = '退货政策是什么？' }) } |
    ConvertTo-Json -Depth 10 -Compress | Set-Content -Path $bf -Encoding UTF8

& curl.exe -s -N -o $of -X POST ($BaseUrl + '/v1/agents/' + $AgentId + '/stream') `
    -H ('Authorization: Bearer ' + $ApiKey) `
    -H 'Content-Type: application/json' `
    -H 'Accept: text/event-stream' `
    --data-binary ('@' + $bf) | Out-Null

$raw = ''
if (Test-Path $of) { $raw = Get-Content $of -Raw -ErrorAction SilentlyContinue }
Remove-Item $bf, $of -Force -ErrorAction SilentlyContinue

if ([string]::IsNullOrWhiteSpace($raw)) {
    Check '/stream 有响应' $false '没有任何输出（检查服务是否在跑、Key 是否有效）'
} else {
    $events = @([regex]::Matches($raw, '(?m)^event:(.+)$') | ForEach-Object { $_.Groups[1].Value.Trim() })
    $counts = @($events | Group-Object | ForEach-Object { $_.Name + ':' + $_.Count })
    Write-Host ('帧统计: ' + ($counts -join ' ')) -ForegroundColor DarkGray
    Check '/stream 收到 start' ($events -contains 'start') ($counts -join ' ')
    $errCount = @($events | Where-Object { $_ -eq 'error' }).Count
    Check '/stream 无 error 帧' ($errCount -eq 0) ('error 帧 ' + $errCount + ' 个')
    $refCount = @($events | Where-Object { $_ -eq 'reference' }).Count
    Check '/stream 有 reference 帧' ($refCount -gt 0) ('reference 帧 ' + $refCount + ' 个')
    Check '/stream 以 done 结束' ($events -contains 'done') ('最后一帧 ' + ($events | Select-Object -Last 1))
}

Section '汇总'
$script:Results | Format-Table -AutoSize | Out-String -Width 160 | Write-Host
$failed = @($script:Results | Where-Object { $_.Result -eq 'FAIL' }).Count
if ($failed -gt 0) {
    Write-Host ('FAIL ' + $failed + ' 项') -ForegroundColor Red
    exit 1
}
Write-Host ('全部通过（' + $script:Results.Count + ' 项）') -ForegroundColor Green
