param(
    # 账号与目标都做成参数：本机库里 demo@example.com 的口令不一定是 Password1，
    # 而 embeddingModelId 也随库而变（写死一个停用模型，脚本必挂在建库那一步）。
    [string]$Username = "demo@example.com",
    [string]$Password = "Password1",
    [string]$EmbeddingModelId = "1900000000000000001",
    [string]$FileId = "30",
    [string]$FileUrl = "http://localhost:8099/sample.txt",
    [string]$ReportPath = ""
)

# 文档登记用的是本机 file server（http://localhost:8099/...）：
# RAG 的 SSRF 加固默认拒绝私网/回环地址，本地联调需在启动服务时带上
#   $env:KNOWLEDGE_FILE_FETCH_ALLOW_PRIVATE_ADDRESSES = "true"
# 生产环境必须保持 false。

$base = "http://localhost:8080/api"
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$script:session = $session
$report = New-Object System.Collections.Generic.List[string]

# 内部通道令牌必须与服务进程用的是同一个值，否则 /internal/** 全被 InternalAuthFilter 挡成 401。
# 从仓库根的 .env.local 读（与服务本地启动时的来源一致），读不到再退回环境变量。
$envLocal = Join-Path (Split-Path $PSScriptRoot -Parent) ".env.local"
$script:InternalToken = ${env:AGENT_INTERNAL_TOKEN}
if (-not $script:InternalToken -and (Test-Path $envLocal)) {
    $line = Select-String -Path $envLocal -Pattern '^AGENT_INTERNAL_TOKEN=' | Select-Object -First 1
    if ($line) { $script:InternalToken = ($line.Line -split '=', 2)[1].Trim() }
}
if (-not $script:InternalToken) { throw "AGENT_INTERNAL_TOKEN 未找到（.env.local 或环境变量）" }

function Add-Report($title, $obj) {
    $report.Add("### $title")
    $report.Add('```json')
    $report.Add(($obj | ConvertTo-Json -Depth 10))
    $report.Add('```')
    $report.Add('')
}

function Invoke-Api($method, $path, $body = $null, $headers = @{}, $useSession = $true) {
    $uri = "$base$path"
    try {
        $params = @{ Uri = $uri; Method = $method; ContentType = "application/json; charset=utf-8"; Headers = $headers }
        if ($useSession) { $params.WebSession = $script:session }
        if ($body -ne $null) { $params.Body = [System.Text.Encoding]::UTF8.GetBytes($body) }
        $resp = Invoke-RestMethod @params
        return $resp
    } catch {
        $ex = $_.Exception
        $status = $null
        $content = $null
        if ($ex.Response) {
            $status = [int]$ex.Response.StatusCode
            $stream = $ex.Response.GetResponseStream()
            $reader = New-Object System.IO.StreamReader($stream)
            $content = $reader.ReadToEnd()
            $reader.Close()
        }
        return [pscustomobject]@{ __error = $true; status = $status; content = $content; message = $ex.Message }
    }
}

# 0. login
$loginBody = '{"username":"' + $Username + '","password":"' + $Password + '"}'
$login = Invoke-Api -method Post -path "/auth/login" -body $loginBody -useSession $true
Add-Report "POST /auth/login" $login

# 1. embeddings probe
$probe = Invoke-Api -method Get -path "/embeddings/models"
Add-Report "GET /embeddings/models" $probe

# 2. create KB
$kbBody = '{"name":"Full Test KB ' + (Get-Date -Format 'yyyyMMddHHmmss') + '","description":"full api test","embeddingModelId":"' + $EmbeddingModelId + '"}'
$kb = Invoke-Api -method Post -path "/knowledge-bases" -body $kbBody
Add-Report "POST /knowledge-bases" $kb
$kbId = $kb.data.kbId

# 3. list KB
$listKb = Invoke-Api -method Get -path "/knowledge-bases?page=1&pageSize=10&keyword=Full"
Add-Report "GET /knowledge-bases" $listKb

# 4. get KB
$getKb = Invoke-Api -method Get -path "/knowledge-bases/$kbId"
Add-Report "GET /knowledge-bases/{kbId}" $getKb

# 5. update KB
$updBody = '{"name":"Full Test KB Updated","description":"updated"}'
$updKb = Invoke-Api -method Put -path "/knowledge-bases/$kbId" -body $updBody
Add-Report "PUT /knowledge-bases/{kbId}" $updKb

# 6. get KB after update
$getKb2 = Invoke-Api -method Get -path "/knowledge-bases/$kbId"
Add-Report "GET /knowledge-bases/{kbId} (updated)" $getKb2

# 7. register doc
$docBody = '{"fileId":"' + $FileId + '","fileName":"sample.txt","fileUrl":"' + $FileUrl + '","chunkConfig":{"strategy":"default","chunkSize":500,"overlap":50}}'
$doc = Invoke-Api -method Post -path "/knowledge-bases/$kbId/documents" -body $docBody
Add-Report "POST /knowledge-bases/{kbId}/documents" $doc
$docId = $doc.data.docId

# 8. list docs
$listDoc = Invoke-Api -method Get -path "/knowledge-bases/$kbId/documents?page=1&pageSize=10"
Add-Report "GET /knowledge-bases/{kbId}/documents" $listDoc

# 9. poll status
Start-Sleep -Seconds 2
$status = Invoke-Api -method Get -path "/documents/$docId/index-status"
Add-Report "GET /documents/{docId}/index-status" $status

# 10. chunks
$chunks = Invoke-Api -method Get -path "/documents/$docId/chunks?page=1&pageSize=10"
Add-Report "GET /documents/{docId}/chunks" $chunks

# 11. reparse on READY -> expect 44002
$reparse = Invoke-Api -method Post -path "/documents/$docId/reparse"
Add-Report "POST /documents/{docId}/reparse (READY, expect 44002)" $reparse

# 12. retrieve-test
$rtBody = '{"query":"\u9000\u8D27\u653F\u7B56","topK":5,"minScore":0.1}'
$rt = Invoke-Api -method Post -path "/knowledge-bases/$kbId/retrieve-test" -body $rtBody
Add-Report "POST /knowledge-bases/{kbId}/retrieve-test" $rt

# 13. internal retrieve
$irBody = "{`"query`":`"\u9000\u8D27\u653F\u7B56`",`"kbIds`":[`"$kbId`"],`"topK`":5,`"minScore`":0.1,`"agentId`":null,`"conversationId`":12345}"
$ir = Invoke-Api -method Post -path "/internal/knowledge/retrieve" -body $irBody -headers @{ "X-Service-Token" = $script:InternalToken }
Add-Report "POST /internal/knowledge/retrieve" $ir
# prevent X-Service-Token from leaking into subsequent user-channel requests
$script:session.Headers.Remove("X-Service-Token") | Out-Null
Write-Host "DEBUG after internal retrieve: cookies=$($script:session.Cookies.Count)"
$script:session.Cookies.GetCookies("http://localhost:8080") | ForEach-Object { Write-Host "COOKIE $($_.Name) expires=$($_.Expires) valueLen=$($_.Value.Length)" }
$me2 = Invoke-RestMethod -Uri "$base/auth/me" -Method Get -WebSession $script:session -ErrorAction SilentlyContinue
Write-Host "DEBUG after internal retrieve /auth/me code=$($me2.code)"

# 14. 绑定链路：agent_kb_binding 归 Agent 模块（核心 A）所有，写接口走核心 A，
#     RAG 只在检索时读这张表。这里跑通「核心 A 写 → RAG 按 agentId 读」这一跳。
$agentCreate = Invoke-Api -method Post -path "/agents" -body '{"name":"E2E Agent","description":"rag e2e"}'
Add-Report "POST /agents" $agentCreate
$agentId = $agentCreate.data.id

$bindBody = "{`"items`":[{`"knowledgeBaseId`":`"$kbId`",`"enabled`":true,`"topK`":5,`"scoreThreshold`":0.1}]}"
$bindPut = Invoke-Api -method Put -path "/agents/$agentId/knowledge-bases" -body $bindBody
Add-Report "PUT /agents/{agentId}/knowledge-bases (核心 A 写绑定)" $bindPut

$bindGet = Invoke-Api -method Get -path "/agents/$agentId/knowledge-bases"
Add-Report "GET /agents/{agentId}/knowledge-bases (核心 A 读绑定)" $bindGet

# 14b. RAG 按 agentId 检索：kbIds 留空，走绑定表解析出目标库
$byAgentBody = "{`"query`":`"退货政策`",`"kbIds`":[],`"topK`":5,`"minScore`":0.1,`"agentId`":`"$agentId`",`"conversationId`":12345}"
$byAgent = Invoke-Api -method Post -path "/internal/knowledge/retrieve" -body $byAgentBody -headers @{ "X-Service-Token" = $script:InternalToken }
Add-Report "POST /internal/knowledge/retrieve (按 agentId 走绑定表)" $byAgent
$script:session.Headers.Remove("X-Service-Token") | Out-Null

# 15. delete doc
$delDoc = Invoke-Api -method Delete -path "/documents/$docId"
Add-Report "DELETE /documents/{docId}" $delDoc

# 16. delete KB (direct)
$null = Invoke-RestMethod -Uri "$base/auth/login" -Method Post -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($loginBody)) -WebSession $script:session
try {
    $delKb = Invoke-RestMethod -Uri "$base/knowledge-bases/$kbId" -Method Delete -WebSession $script:session
} catch {
    $delKb = [pscustomobject]@{ __error = $true; status = [int]$_.Exception.Response.StatusCode; message = $_.Exception.Message }
}
Add-Report "DELETE /knowledge-bases/{kbId}" $delKb

# 17. get deleted KB -> expect 44001
$getDeleted = Invoke-Api -method Get -path "/knowledge-bases/$kbId"
Add-Report "GET /knowledge-bases/{kbId} (deleted, expect 44001)" $getDeleted

# 18. list KB after delete
$listKb2 = Invoke-Api -method Get -path "/knowledge-bases?page=1&pageSize=5&keyword=Full"
Add-Report "GET /knowledge-bases (after delete)" $listKb2

# write report
$md = @()
$md += "# RAG knowledge base full API test report"
$md += ""
$md += "Executed: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
$md += "Base URL: $base"
$md += ""
$md += "All RAG endpoints were called against the running service. Success and expected business errors are included."
$md += ""
$md += $report
if (-not $ReportPath) {
    $ReportPath = Join-Path (Split-Path $PSScriptRoot -Parent) "docs\rag-full-api-test-report.md"
}
$path = $ReportPath
[System.IO.File]::WriteAllText($path, ($md -join "`r`n"), [System.Text.Encoding]::UTF8)
Write-Host "REPORT_WRITTEN=$path"