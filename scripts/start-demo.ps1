<#
.SYNOPSIS
    一键拉起演示环境：模型 8100 → 后端 8081 → 前端 5174 → 演示台 5180，逐段健康校验。

.DESCRIPTION
    答辩现场用。按依赖顺序启动四个服务，每个服务启动后都做真实健康检查，
    而不是只等端口出现——今天踩过的坑正是"端口在听但模型内部坏了"，
    所以模型这一段会额外发一次真实的 /v1/mastery 请求并校验返回结构。

    已健康的服务默认跳过；加 -Restart 会先停掉本项目占用这些端口的进程再重启。
    只处理 8100 / 8081 / 5174 / 5180 四个端口，绝不动 8080（hospita 后端）和 5173。

.PARAMETER Restart
    先停掉本项目四个端口上的进程，再全量重启。

.PARAMETER Profile
    后端数据源：local = 本地 H2（默认，:8081 / 前端 :5174）；
    mysql = 真实 MySQL 生产库（自动改用 :8082 / 前端 :5176）。

.PARAMETER SkipFrontend
    跳过前端（只演示模型与后端链路时用，省内存）。

.EXAMPLE
    pwsh -File scripts/start-demo.ps1
    pwsh -File scripts/start-demo.ps1 -Restart
    pwsh -File scripts/start-demo.ps1 -Profile mysql
    pwsh -File scripts/start-demo.ps1 -Restart -SkipFrontend
#>
[CmdletBinding()]
param(
    [switch]$Restart,
    [switch]$SkipFrontend,
    [ValidateSet('local', 'mysql')]
    [string]$Profile = 'local',
    [string]$PythonExe = 'D:\AI Programming Practice\envs\dl-env\python.exe',
    [string]$ModelPort = 8100,
    [string]$ApiPort = 8081,
    [string]$WebPort = 5174,
    [string]$ConsolePort = 5180,
    [string]$MySqlHost = '127.0.0.1',
    [string]$MySqlPort = '3306',
    [string]$MySqlDb = 'kaoyan_ai',
    [string]$MySqlUser = 'root',
    [string]$MySqlPassword = '',
    # mysql 档下演示台观测的知识点（真实库 0115 = 无穷级数：19 条作答证据 + 17 道中等题，单题波动小）
    [string]$ConsoleKnowledgeId = '40000000-0000-4000-8000-000000000115',
    # 演示专用固定密钥（32 字节 Base64）。生产环境必须换成自己的随机值。
    [string]$JwtSecret = 'ZSzyXEx7R3FfxHAzchwTkno6jCxBlTEv++JH1FVmmt4=',
    # 后端调模型的读超时。默认 800ms 太短：真实库上单次推理实测 838~1799ms，
    # 会被判超时并静默降级成规则口径，前端全显示「规则兜底」。演示统一放大到 3000ms。
    [string]$KtTimeoutMs = '3000'
)

# mysql 档默认换端口：8082 后端 / 5176 前端，与 H2 那套并存互不冲突
if ($Profile -eq 'mysql') {
    if (-not $PSBoundParameters.ContainsKey('ApiPort')) { $ApiPort = '8082' }
    if (-not $PSBoundParameters.ContainsKey('WebPort')) { $WebPort = '5176' }
}

$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
# 让重定向到日志文件的中文不出现乱码
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }
chcp 65001 > $null

$root = Split-Path -Parent $PSScriptRoot
$logDir = Join-Path $root '.local-data'
if (-not (Test-Path $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }

function Write-Step([string]$Text) { Write-Host "`n=== $Text ===" -ForegroundColor Cyan }
function Write-Ok([string]$Text) { Write-Host "  [OK]   $Text" -ForegroundColor Green }
function Write-Bad([string]$Text) { Write-Host "  [FAIL] $Text" -ForegroundColor Red }

function Get-PortOwner([int]$Port) {
    $c = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
    if ($c) { return $c.OwningProcess | Select-Object -First 1 }
    return $null
}

function Stop-Port([int]$Port, [string]$Name) {
    $owner = Get-PortOwner $Port
    if ($owner) {
        Write-Host ("  停止占用 {0} 的进程 {1}（{2}）" -f $Port, $owner, $Name) -ForegroundColor DarkGray
        Stop-Process -Id $owner -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
}

function Wait-Http([string]$Url, [int]$TimeoutSec, [string]$Name) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -Uri $Url -TimeoutSec 3 -UseBasicParsing
            if ($r.StatusCode -eq 200) { return $true }
        } catch { }
        Start-Sleep -Seconds 2
    }
    Write-Bad ("$Name 在 $TimeoutSec 秒内未就绪：$Url")
    return $false
}

# ---------------------------------------------------------------- 模型服务
Write-Step "1/4 模型服务（:$ModelPort）"
$modelUrl = "http://127.0.0.1:$ModelPort"
$modelReady = $false
if (-not $Restart) {
    try {
        $h = Invoke-RestMethod -Uri "$modelUrl/health" -TimeoutSec 3
        if ($h.status -eq 'ok' -and $h.modelLoaded) { $modelReady = $true }
    } catch { }
}
if ($Restart) { Stop-Port $ModelPort '模型' }

if ($modelReady) {
    Write-Ok "模型已在运行（$($h.modelVersion) / $($h.device)）"
} else {
    if (-not (Test-Path $PythonExe)) { Write-Bad "找不到 Python 解释器：$PythonExe"; exit 1 }
    Start-Process -FilePath $PythonExe `
        -ArgumentList '-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', "$ModelPort" `
        -WorkingDirectory (Join-Path $root 'model-serving') `
        -RedirectStandardOutput (Join-Path $logDir "model-$ModelPort.log") `
        -RedirectStandardError (Join-Path $logDir "model-$ModelPort.err") `
        -WindowStyle Hidden
    if (-not (Wait-Http "$modelUrl/health" 120 '模型服务')) { exit 1 }
    $h = Invoke-RestMethod -Uri "$modelUrl/health" -TimeoutSec 5
    Write-Ok "模型已启动：$($h.modelVersion) / $($h.device) / 词表 $((Invoke-RestMethod -Uri "$modelUrl/v1/model/info" -TimeoutSec 8).knowledgeVocabSize) 个"
}

# 真实推理冒烟：端口活着不代表模型能用，必须打一次 /v1/mastery
try {
    $sample = Join-Path $root 'model-serving\samples\sample_request_b_te1.json'
    $body = Get-Content $sample -Raw -Encoding utf8
    $resp = Invoke-RestMethod -Uri "$modelUrl/v1/mastery" -Method Post `
        -Body ([Text.Encoding]::UTF8.GetBytes($body)) -ContentType 'application/json' -TimeoutSec 30
    if (@($resp.knowledgeMastery).Count -gt 0) {
        Write-Ok "推理冒烟通过：掌握度 $(@($resp.knowledgeMastery).Count) 条，推荐 $(@($resp.recommendedQuestions).Count) 条"
    } else {
        Write-Bad '推理返回空掌握度，模型实例可能异常，请查看 .local-data\model-*.err'
        exit 1
    }
} catch {
    Write-Bad ("推理冒烟失败：" + $_.Exception.Message)
    exit 1
}

# ---------------------------------------------------------------- 后端
Write-Step "2/4 后端（:$ApiPort）"
$apiUrl = "http://127.0.0.1:$ApiPort"
$apiReady = $false
try { if ((Invoke-WebRequest "$apiUrl/api/v1/session/csrf" -TimeoutSec 3 -UseBasicParsing).StatusCode -eq 200) { $apiReady = $true } } catch { }
if ($Restart) { Stop-Port $ApiPort '后端' }

if ($apiReady -and -not $Restart) {
    Write-Ok '后端已在运行'
} else {
    $env:SERVER_PORT = "$ApiPort"
    $env:SPRING_PROFILES_ACTIVE = $Profile
    $env:AI_KT_ENABLED = 'true'
    $env:AI_KT_BASE_URL = $modelUrl
    $env:AI_KT_MODEL_VERSION = 'kt-dkt-noid-v1'
    $env:AI_KT_TIMEOUT_MS = $KtTimeoutMs
    $env:LOCAL_STUDENT_PASSWORD = 'Passw0rd!'
    # 演示台 5180 会直接用浏览器会话调后端（登录是 POST），Origin 必须在白名单里，
    # 只放前端端口会让演示台初始化拿到 403 CSRF_REJECTED。
    $env:APP_ALLOWED_ORIGINS = "http://127.0.0.1:$WebPort,http://127.0.0.1:$ConsolePort"
    if ($Profile -eq 'mysql') {
        # 生产档：连真实库，JWT 密钥必填（Base64、至少 32 字节），缺了后端直接拒绝启动
        $env:MYSQL_HOST = $MySqlHost
        $env:MYSQL_PORT = $MySqlPort
        $env:MYSQL_DB = $MySqlDb
        $env:MYSQL_USER = $MySqlUser
        $env:MYSQL_PASSWORD = $MySqlPassword
        $env:APP_JWT_SECRET = $JwtSecret
        Write-Host "  数据源：MySQL $MySqlUser@$MySqlHost`:$MySqlPort/$MySqlDb（Flyway 只校验版本，不改表结构）" -ForegroundColor DarkGray
    } else {
        Write-Host '  数据源：本地 H2（演示种子数据）' -ForegroundColor DarkGray
    }
    $mvn = 'D:\apache-maven-3.9.16\bin\mvn.cmd'
    Start-Process -FilePath $mvn -ArgumentList '-f', 'backend\pom.xml', 'spring-boot:run', '-q' `
        -WorkingDirectory $root `
        -RedirectStandardOutput (Join-Path $logDir "backend-$ApiPort.log") `
        -RedirectStandardError (Join-Path $logDir "backend-$ApiPort.err") `
        -WindowStyle Hidden
    if (-not (Wait-Http "$apiUrl/api/v1/session/csrf" 180 '后端')) { exit 1 }
    Write-Ok "后端已启动：$apiUrl"
}

# ---------------------------------------------------------------- 前端
Write-Step "3/4 前端（:$WebPort）"
$webUrl = "http://127.0.0.1:$WebPort"
if ($SkipFrontend) {
    Write-Host '  已按参数跳过前端' -ForegroundColor DarkGray
} else {
    $webReady = $false
    try { if ((Invoke-WebRequest $webUrl -TimeoutSec 3 -UseBasicParsing).StatusCode -eq 200) { $webReady = $true } } catch { }
    if ($Restart) { Stop-Port $WebPort '前端' }
    if ($webReady -and -not $Restart) {
        Write-Ok '前端已在运行'
    } else {
        $env:API_PROXY_TARGET = $apiUrl
        Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', "npm run dev -- --port $WebPort" `
            -WorkingDirectory (Join-Path $root 'frontend') `
            -RedirectStandardOutput (Join-Path $logDir "frontend-$WebPort.log") `
            -RedirectStandardError (Join-Path $logDir "frontend-$WebPort.err") `
            -WindowStyle Hidden
        if (-not (Wait-Http $webUrl 180 '前端')) { exit 1 }
        Write-Ok "前端已启动：$webUrl"
    }
}

# ---------------------------------------------------------------- 演示台
Write-Step "4/4 演示台（:$ConsolePort）"
$consoleUrl = "http://127.0.0.1:$ConsolePort"
$consoleReady = $false
try { if ((Invoke-WebRequest $consoleUrl -TimeoutSec 3 -UseBasicParsing).StatusCode -eq 200) { $consoleReady = $true } } catch { }
if ($Restart) { Stop-Port $ConsolePort '演示台' }
if ($consoleReady -and -not $Restart) {
    Write-Ok '演示台已在运行'
} else {
    $env:MODEL_PORT = "$ModelPort"
    $env:API_PORT = "$ApiPort"
    if ($Profile -eq 'mysql') {
        # 真实库里 40000000-…-0115 是「无穷级数」，有真题也有作答证据
        $env:CONSOLE_KNOWLEDGE_ID = $ConsoleKnowledgeId
    } else {
        $env:CONSOLE_KNOWLEDGE_ID = $null
    }
    Start-Process -FilePath 'node.exe' -ArgumentList 'scripts/model-demo-console/server.mjs' `
        -WorkingDirectory $root `
        -RedirectStandardOutput (Join-Path $logDir "console-$ConsolePort.log") `
        -RedirectStandardError (Join-Path $logDir "console-$ConsolePort.err") `
        -WindowStyle Hidden
    if (-not (Wait-Http $consoleUrl 60 '演示台')) { exit 1 }
    Write-Ok "演示台已启动：$consoleUrl"
}

Write-Step '演示环境就绪'
Write-Host "  前端      http://127.0.0.1:$WebPort" -ForegroundColor White
Write-Host "  演示台    http://127.0.0.1:$ConsolePort" -ForegroundColor White
Write-Host "  后端 API  $apiUrl/api/v1" -ForegroundColor White
Write-Host "  模型服务  $modelUrl/health  $modelUrl/docs" -ForegroundColor White
Write-Host "  学生账号  student@example.test / Passw0rd!" -ForegroundColor White
Write-Host "  老师账号  teacher@example.test / Passw0rd!" -ForegroundColor White
if ($Profile -eq 'mysql') {
    Write-Host "`n  下一步：pwsh -File scripts/demo-model-effect.ps1 -Mode fast -ApiBase $apiUrl -WebBase $webUrl" -ForegroundColor DarkGray
    Write-Host "  （真实库的知识点 ID 与 H2 不同，第 3 段要加 -KnowledgeId 40000000-0000-4000-8000-000000000112）" -ForegroundColor DarkGray
} else {
    Write-Host "`n  下一步：pwsh -File scripts/demo-model-effect.ps1 -Mode fast -ModelBase $modelUrl" -ForegroundColor DarkGray
}
