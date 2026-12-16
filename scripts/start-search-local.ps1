<#
.SYNOPSIS
启动已完成首次导入的本机全局搜索环境，保留现有索引和业务数据库。
.DESCRIPTION
要求先配置 backend/.local-data/es-local.properties 并完成受控首次导入。
不会导入、重建或删除索引，不会停止其他进程。已有本脚本登记的进程可复用。
#>
[CmdletBinding()]
param([switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$searchRoot = Split-Path -Parent $PSScriptRoot
$searchLocal = Join-Path $searchRoot '.local-data'
$searchStatePath = Join-Path $searchLocal 'search-live-processes.json'
$searchSettings = Join-Path $searchRoot 'backend/.local-data/es-local.properties'
if (!(Test-Path -LiteralPath $searchSettings)) { throw '缺少本机 ES 配置，请先按部署说明配置并导入数据。' }
$searchConfig = @{}
Get-Content -LiteralPath $searchSettings | ForEach-Object {
    if ($_ -match '^\s*([^#=]+)=(.*)$') { $searchConfig[$matches[1].Trim()] = $matches[2].Trim() }
}
foreach ($searchFlag in @('APP_ELASTICSEARCH_ENABLED', 'APP_GLOBAL_SEARCH_ENABLED', 'APP_GLOBAL_SEARCH_SYNC_ENABLED')) {
    if ($searchConfig[$searchFlag] -ne 'true') { throw "本机配置未启用 $searchFlag，请先完成搜索初始化。" }
}
if ([string]::IsNullOrWhiteSpace($searchConfig['APP_SEARCH_CURSOR_SECRET'])) { throw '缺少持久化游标密钥。' }

$searchState = @{backend=0; frontend=0}
if (Test-Path -LiteralPath $searchStatePath) {
    $searchSaved = Get-Content -LiteralPath $searchStatePath -Raw | ConvertFrom-Json
    $searchState.backend = [int]$searchSaved.backend
    $searchState.frontend = [int]$searchSaved.frontend
}
function Test-SearchPort([int]$Port, [int]$Expected, [string]$CommandMarker) {
    $searchListener = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue | Select-Object -First 1
    if (!$searchListener) { return $false }
    $searchProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$($searchListener.OwningProcess)"
    if ($searchListener.OwningProcess -ne $Expected -or $searchProcess.CommandLine -notlike "*$CommandMarker*") {
        throw "端口 $Port 被其他进程占用；未停止该进程，请检查现有启动实例。"
    }
    return $true
}
$searchBackendReady = Test-SearchPort 8080 $searchState.backend 'kaoyan-ai-server-0.0.1-SNAPSHOT.jar'
$searchFrontendReady = Test-SearchPort 5173 $searchState.frontend 'vite/bin/vite.js'

& docker info --format '{{.ServerVersion}}' 2>$null | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Docker 引擎未启动，请先启动 Docker Desktop。' }
& docker compose -f (Join-Path $searchRoot 'deploy/elastic-stack/docker-compose.yml') --env-file (Join-Path $searchLocal 'docker-elastic/stack.env') up -d
if ($LASTEXITCODE -ne 0) { throw 'Elastic Stack 启动失败。' }

if (!$searchBackendReady) {
    if (!$SkipBuild) {
        Push-Location (Join-Path $searchRoot 'backend')
        try {
            & mvn.cmd package -DskipTests
            if ($LASTEXITCODE -ne 0) { throw '后端构建失败。' }
        } finally { Pop-Location }
    }
    $searchJava = (Get-Command java.exe).Source
    if (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-17\bin\java.exe') {
        $searchJava = 'C:\Program Files\Java\jdk-17\bin\java.exe'
    }
    $searchBackendProcess = Start-Process -FilePath $searchJava -ArgumentList '-Xmx1g','-Dfile.encoding=UTF-8','-jar','target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar','--spring.profiles.active=mysql','--server.port=8080','--server.address=127.0.0.1' -WorkingDirectory (Join-Path $searchRoot 'backend') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $searchLocal 'search-live-backend.out.log') -RedirectStandardError (Join-Path $searchLocal 'search-live-backend.err.log') -PassThru
    $searchState.backend = $searchBackendProcess.Id
    $searchState | ConvertTo-Json | Set-Content -LiteralPath $searchStatePath
}
if (!$searchFrontendReady) {
    $searchFrontendProcess = Start-Process -FilePath (Get-Command node.exe).Source -ArgumentList 'node_modules/vite/bin/vite.js','--host','127.0.0.1','--port','5173','--strictPort' -WorkingDirectory (Join-Path $searchRoot 'frontend') -WindowStyle Hidden -RedirectStandardOutput (Join-Path $searchLocal 'search-live-frontend.out.log') -RedirectStandardError (Join-Path $searchLocal 'search-live-frontend.err.log') -PassThru
    $searchState.frontend = $searchFrontendProcess.Id
    $searchState | ConvertTo-Json | Set-Content -LiteralPath $searchStatePath
}
$searchDeadline = (Get-Date).AddSeconds(60)
$searchHealthy = $false
while ((Get-Date) -lt $searchDeadline) {
    try {
        $searchHealth = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v1/session/csrf' -TimeoutSec 3
        if ($searchHealth.code -eq 'OK' -and $searchHealth.data.token) { $searchHealthy = $true; break }
    } catch { }
    Start-Sleep -Seconds 2
}
if (!$searchHealthy) { throw '后端未就绪，请检查 .local-data/search-live-backend.*.log。' }
Write-Output '环境已启动：http://127.0.0.1:5173/search（需要学生账号登录）。本次未重建任何索引。'
