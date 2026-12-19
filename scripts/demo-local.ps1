[CmdletBinding()]
param(
    [ValidateSet('Setup', 'Start', 'Check')][string]$Mode = 'Start',
    [switch]$NoBrowser
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$local = Join-Path $root '.local-data/demo-local'
$backend = Join-Path $root 'backend'
$frontend = Join-Path $root 'frontend'
$apiPort = 8082
$webPort = 5175
$api = "http://127.0.0.1:$apiPort"
$web = "http://127.0.0.1:$webPort"

function Step([string]$message) { Write-Host "`n[演示] $message" -ForegroundColor Cyan }
function Native([scriptblock]$command) {
    & $command
    if ($LASTEXITCODE -ne 0) { throw "外部命令失败（退出码 $LASTEXITCODE），请查看上方输出。" }
}
function Read-Settings([string]$path) {
    if (!(Test-Path -LiteralPath $path)) { throw "缺少已有本机配置：$path" }
    $settings = @{}
    Get-Content -LiteralPath $path | ForEach-Object {
        if ($_ -match '^\s*([^#!=]+)=(.*)$') { $settings[$matches[1].Trim()] = $matches[2].Trim() }
    }
    return $settings
}
function Tcp([string]$server, [int]$port) {
    $client = [Net.Sockets.TcpClient]::new()
    try { return $client.ConnectAsync($server, $port).Wait(1500) -and $client.Connected }
    catch { return $false } finally { $client.Dispose() }
}
function Http([string]$url) {
    try { return (Invoke-WebRequest $url -TimeoutSec 3 -UseBasicParsing).StatusCode -eq 200 }
    catch { return $false }
}
function Wait-Http([string]$url, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    do {
        if (Http $url) { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw "服务未就绪：$url；日志目录：$local"
}
function Ensure-DatabaseService([string]$label, [hashtable]$settings, [string]$prefix, [int]$defaultPort) {
    $server = $settings["${prefix}_HOST"]
    if (!$server) { $server = '127.0.0.1' }
    $port = $defaultPort
    if ($settings["${prefix}_PORT"]) { $port = [int]$settings["${prefix}_PORT"] }
    if (Tcp $server $port) { Write-Host "$label 连接端口可达"; return }
    if ($Mode -ne 'Check' -and $server -in @('127.0.0.1', 'localhost')) {
        $services = @(Get-Service -ErrorAction SilentlyContinue | Where-Object { $_.Name -match "^$prefix" })
        if ($services.Count -eq 1) {
            Start-Service -Name $services[0].Name
            for ($i = 0; $i -lt 20; $i++) {
                if (Tcp $server $port) { return }
                Start-Sleep -Seconds 1
            }
        }
    }
    throw "$label 不可达；请启动已有服务。若为 Windows 服务，可使用管理员权限重试。不会创建空数据库替代现有数据。"
}
function Ensure-Process([string]$name, [int]$port, [string]$exe, [string[]]$arguments, [string]$directory, [string]$marker) {
    $stateFile = Join-Path $local "$name.pid"
    $listener = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        $savedId = if (Test-Path $stateFile) { [int](Get-Content $stateFile -Raw) } else { 0 }
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
        if ($savedId -ne $listener.OwningProcess -or $process.CommandLine -notlike "*$marker*") {
            throw "端口 $port 被未登记进程占用；请检查后重试。未结束任何进程。"
        }
        Write-Host "$name 已启动，复用现有进程"
        return
    }
    $process = Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $directory -WindowStyle Hidden -RedirectStandardOutput (Join-Path $local "$name.out.log") -RedirectStandardError (Join-Path $local "$name.err.log") -PassThru
    $process.Id | Set-Content -LiteralPath $stateFile
}

Step '检查工具和已有配置'
foreach ($tool in @('docker.exe', 'mvn.cmd', 'node.exe', 'npm.cmd', 'java.exe')) {
    if (!(Get-Command $tool -ErrorAction SilentlyContinue)) { throw "未安装或 PATH 中找不到：$tool" }
}
if (Test-Path 'C:/Program Files/Java/jdk-17/bin/java.exe') {
    $env:JAVA_HOME = 'C:/Program Files/Java/jdk-17'
    $env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
}
$mysql = Read-Settings (Join-Path $backend '.local-data/mysql-local.properties')
$redis = Read-Settings (Join-Path $backend '.local-data/redis-local.properties')
$search = Read-Settings (Join-Path $backend '.local-data/es-local.properties')
foreach ($flag in @('APP_ELASTICSEARCH_ENABLED', 'APP_GLOBAL_SEARCH_ENABLED', 'APP_GLOBAL_SEARCH_SYNC_ENABLED')) {
    if ($search[$flag] -ne 'true') { throw "已有搜索配置未开启 $flag；请先完成搜索初始化。" }
}
$elasticEnv = Join-Path $root '.local-data/docker-elastic/stack.env'
if (!(Test-Path $elasticEnv)) { throw "缺少 Elastic Stack 配置：$elasticEnv" }
if ($Mode -eq 'Check') {
    Native { docker info --format '{{.ServerVersion}}' }
    Ensure-DatabaseService 'MySQL' $mysql 'MYSQL' 3306
    Ensure-DatabaseService 'Redis' $redis 'REDIS' 6379
    Write-Host '静态前置检查通过。此检查不启动进程、不构建，也不代表完整演示验收。'
    return
}
New-Item -ItemType Directory -Path $local -Force | Out-Null
Step '等待 Docker Desktop'
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    $desktop = Join-Path $env:ProgramFiles 'Docker/Docker/Docker Desktop.exe'
    if (!(Test-Path $desktop)) { throw '找不到 Docker Desktop，请先安装。' }
    Start-Process -FilePath $desktop -WindowStyle Hidden
    $deadline = (Get-Date).AddSeconds(120)
    do {
        Start-Sleep -Seconds 3
        & docker info *> $null
    } while ($LASTEXITCODE -ne 0 -and (Get-Date) -lt $deadline)
    if ($LASTEXITCODE -ne 0) { throw 'Docker 引擎未就绪。' }
}
Ensure-DatabaseService 'MySQL' $mysql 'MYSQL' 3306
Ensure-DatabaseService 'Redis' $redis 'REDIS' 6379

if ($Mode -eq 'Setup') {
    Step '安装前端依赖、构建后端和 Flink 作业（首次需要网络）'
    Push-Location $frontend
    try {
        # 已有 Vite 正在运行时 npm ci 会删除被占用的 esbuild.exe。
        # 使用 install 修复/补齐依赖，保持锁文件不变。
        Native { npm.cmd install --no-save --package-lock=false }
    } finally { Pop-Location }
    # 正在运行的旧后端可能锁住 backend/target 的 JAR，独立构建演示副本。
    $build = Join-Path $local ('build-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
    New-Item -ItemType Directory -Path $build -Force | Out-Null
    Copy-Item (Join-Path $backend 'pom.xml') $build
    Copy-Item (Join-Path $backend 'src') $build -Recurse
    Native { mvn.cmd -f (Join-Path $build 'pom.xml') package '-Dmaven.test.skip=true' }
    (Join-Path $build 'target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar') | Set-Content (Join-Path $local 'jar.path')
    Native { mvn.cmd -f (Join-Path $root 'flink/learning-recommendation-job/pom.xml') package '-DskipTests' }
}
$jar = if (Test-Path (Join-Path $local 'jar.path')) { (Get-Content (Join-Path $local 'jar.path') -Raw).Trim() } else { '' }
if (!$jar) { throw '请先双击 配置演示.cmd，生成独立演示 JAR。' }
foreach ($file in @($jar, (Join-Path $frontend 'node_modules/vite/bin/vite.js'), (Join-Path $root 'flink/learning-recommendation-job/target/learning-recommendation-job.jar'))) {
    if (!(Test-Path $file)) { throw "缺少构建产物：$file；请先双击 配置演示.cmd。" }
}
Step '启动 Elasticsearch / Kibana'
Native { docker compose -f (Join-Path $root 'deploy/elastic-stack/docker-compose.yml') --env-file $elasticEnv up -d --wait --wait-timeout 180 }
Step '启动 Kafka / ZooKeeper / Flink 并检查作业'
& (Join-Path $PSScriptRoot 'start-learning.ps1') -SkipBuild
Step '启动已有 RabbitMQ 容器'
Native { docker start rabbitmq }
if ($Mode -eq 'Setup') {
    Set-Content -LiteralPath (Join-Path $local 'configured.txt') -Value (Get-Date -Format o)
    Write-Host '演示配置完成。以后双击 启动演示.cmd，无需重新构建。' -ForegroundColor Green
    return
}
Step "启动后端 $apiPort 和前端 $webPort"
Ensure-Process 'backend' $apiPort (Get-Command java.exe).Source @('-Dfile.encoding=UTF-8', '-jar', ('"' + $jar + '"'), '--spring.profiles.active=mysql', "--server.port=$apiPort", '--server.address=127.0.0.1', "--app.cors.allowed-origins=$web") $backend 'kaoyan-ai-server-0.0.1-SNAPSHOT.jar'
Wait-Http "$api/api/v1/session/csrf" 180
$env:API_PROXY_TARGET = $api
$env:VITE_APP_MODE = 'live'
Ensure-Process 'frontend' $webPort (Get-Command node.exe).Source @('node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--port', "$webPort", '--strictPort') $frontend 'vite/bin/vite.js'
Wait-Http $web 60
$csrf = Invoke-RestMethod "$web/api/v1/session/csrf" -TimeoutSec 10
if ($csrf.code -ne 'OK' -or !$csrf.data.token) { throw '前端到后端的 API 代理检查失败。' }
Write-Host "演示入口已就绪：$web；日志：$local" -ForegroundColor Green
if (!$NoBrowser) { Start-Process $web }
