# 行为分析链路一键启动：RabbitMQ 容器 + 本机 Flink 作业 + 后端开关配置。
# 用法：
#   .\scripts\start-analytics.ps1            # 启动 RabbitMQ、构建并后台运行 Flink 作业
#   .\scripts\start-analytics.ps1 -Rebuild   # 强制重新构建作业
#   .\scripts\start-analytics.ps1 -ResetConfig  # 覆盖生成 .local-data/analytics-local.properties
#   .\scripts\start-analytics.ps1 -Stop      # 停掉作业与容器
param(
    [switch]$Stop,
    [switch]$Rebuild,
    [switch]$ResetConfig,
    [string]$DockerExe = ''
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $projectRoot

$composeFile = Join-Path $projectRoot 'deploy\analytics-compose.yml'
$configFile = Join-Path $projectRoot '.local-data\analytics-local.properties'
$pidFile = Join-Path $projectRoot '.local-data\analytics-flink.pid'
$outLog = Join-Path $projectRoot '.local-data\analytics-flink.log'
$errLog = Join-Path $projectRoot '.local-data\analytics-flink.err.log'
$jobDir = Join-Path $projectRoot 'flink\behavior-profile-job'

function Resolve-Docker {
    if ($DockerExe -and (Test-Path -LiteralPath $DockerExe)) { return $DockerExe }
    $cmd = Get-Command docker -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $fallback = 'D:\Program Files\Docker\Docker\resources\bin\docker.exe'
    if (Test-Path -LiteralPath $fallback) { return $fallback }
    throw '未找到 docker 命令，请先启动 Docker Desktop。'
}

function Get-JavaExe {
    if (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-17\bin\java.exe') {
        return 'C:\Program Files\Java\jdk-17\bin\java.exe'
    }
    Write-Warning '未找到 JDK 17，回退到 PATH 中的 java；Flink 1.20 官方支持 17，21 可能出现兼容问题。'
    return 'java.exe'
}

$docker = Resolve-Docker
# docker 的凭据助手（docker-credential-desktop）和 CLI 在同一目录，必须一起进 PATH，
# 否则拉镜像时会报 “docker-credential-desktop: executable file not found”。
$dockerDir = Split-Path -Parent $docker
if ($dockerDir -and ($env:PATH -notlike "*$dockerDir*")) {
    $env:PATH = "$dockerDir;$env:PATH"
}

if ($Stop) {
    if (Test-Path -LiteralPath $pidFile) {
        $jobPid = Get-Content -LiteralPath $pidFile -Raw
        Stop-Process -Id ([int]$jobPid.Trim()) -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
        Write-Output '已停止本机 Flink 作业。'
    }
    & $docker compose -f $composeFile down
    Write-Output '已停止 RabbitMQ 容器。'
    return
}

# 1. 生成后端开关配置（只写一次，避免覆盖手工调整）
if ((Test-Path -LiteralPath $configFile) -and -not $ResetConfig) {
    Write-Output "沿用已有配置：$configFile"
} else {
    $content = @'
# 行为分析链路开关，由 scripts/start-analytics.ps1 生成。
# 打开消息队列后，事件先入队再落库；特征计算交给 Flink 作业，Spring 定时兜底自动停用。
app.analytics.collect.enabled=true
app.analytics.rabbit.enabled=true
app.analytics.feature.engine=flink
'@
    Set-Content -LiteralPath $configFile -Value $content -Encoding utf8
    Write-Output "已写入配置：$configFile"
}

# 2. 启动 RabbitMQ
Write-Output '启动 RabbitMQ...'
& $docker compose -f $composeFile up -d
if ($LASTEXITCODE -ne 0) { throw 'RabbitMQ 启动失败，请检查 Docker Desktop 是否在运行。' }

$deadline = (Get-Date).AddSeconds(90)
while ((Get-Date) -lt $deadline) {
    if (Test-NetConnection -ComputerName '127.0.0.1' -Port 5672 -InformationLevel Quiet -WarningAction SilentlyContinue) { break }
    Start-Sleep -Seconds 2
}
if (-not (Test-NetConnection -ComputerName '127.0.0.1' -Port 5672 -InformationLevel Quiet -WarningAction SilentlyContinue)) {
    throw '5672 端口未就绪，可用 docker logs kaoyan-rabbitmq 查看容器日志。'
}
Write-Output 'RabbitMQ 就绪：amqp://127.0.0.1:5672，管理台 http://127.0.0.1:15672（guest/guest）'

# 3. 构建作业（首次或 -Rebuild 时编译，并把 Flink 运行时依赖拉到 target/lib）
$mainClass = Join-Path $jobDir 'target\classes\com\kaoyan\ai\flink\BehaviorProfileJob.class'
if ($Rebuild -or -not (Test-Path -LiteralPath $mainClass)) {
    Write-Output '构建 Flink 作业...'
    & mvn.cmd -f (Join-Path $jobDir 'pom.xml') '-DskipTests' package
    if ($LASTEXITCODE -ne 0) { throw 'Flink 作业构建失败。' }
    # provided 与 runtime 两个作用域要分两次拷贝，一次只能取到其中一半。
    if (Test-Path -LiteralPath (Join-Path $jobDir 'target\lib')) {
        Remove-Item -LiteralPath (Join-Path $jobDir 'target\lib') -Recurse -Force
    }
    & mvn.cmd -f (Join-Path $jobDir 'pom.xml') dependency:copy-dependencies '-DincludeScope=provided' '-DoutputDirectory=target/lib'
    if ($LASTEXITCODE -ne 0) { throw 'Flink 运行时依赖拷贝失败（provided）。' }
    & mvn.cmd -f (Join-Path $jobDir 'pom.xml') dependency:copy-dependencies '-DincludeScope=runtime' '-DoutputDirectory=target/lib'
    if ($LASTEXITCODE -ne 0) { throw 'Flink 运行时依赖拷贝失败（runtime）。' }
}

# 4. 启动作业（本机 MiniCluster，日志落在 .local-data）
$java = Get-JavaExe
$cp = "$jobDir\target\classes;$jobDir\target\lib\*"

# 数据库与队列参数：优先取 .local-data/mysql-local.properties
$mysqlProps = Join-Path $projectRoot '.local-data\mysql-local.properties'
$mysqlHost = '127.0.0.1'
$mysqlPort = '3306'
$mysqlDb = 'kaoyan_ai'
$mysqlUser = 'dev01'
$mysqlPassword = '123456'
if (Test-Path -LiteralPath $mysqlProps) {
    Get-Content -LiteralPath $mysqlProps | ForEach-Object {
        if ($_ -match '^MYSQL_HOST=(.*)$') { $mysqlHost = $Matches[1].Trim() }
        if ($_ -match '^MYSQL_PORT=(.*)$') { $mysqlPort = $Matches[1].Trim() }
        if ($_ -match '^MYSQL_DB=(.*)$') { $mysqlDb = $Matches[1].Trim() }
        if ($_ -match '^MYSQL_USER=(.*)$') { $mysqlUser = $Matches[1].Trim() }
        if ($_ -match '^MYSQL_PASSWORD=(.*)$') { $mysqlPassword = $Matches[1].Trim() }
    }
}
$env:MYSQL_URL = "jdbc:mysql://${mysqlHost}:${mysqlPort}/${mysqlDb}?characterEncoding=UTF-8&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true"
$env:MYSQL_USER = $mysqlUser
$env:MYSQL_PASSWORD = $mysqlPassword
$env:RABBITMQ_HOST = '127.0.0.1'
$env:RABBITMQ_PORT = '5672'
$env:RABBITMQ_USERNAME = 'guest'
$env:RABBITMQ_PASSWORD = 'guest'
$env:RABBITMQ_EXCHANGE = 'kaoyan.behavior.exchange'
$env:RABBITMQ_ROUTING_KEY = 'behavior.event'

$running = $false
if (Test-Path -LiteralPath $pidFile) {
    $jobPid = Get-Content -LiteralPath $pidFile -Raw
    $proc = Get-Process -Id ([int]$jobPid.Trim()) -ErrorAction SilentlyContinue
    if ($proc) { $running = $true }
}
if ($running) {
    Write-Output 'Flink 作业已在运行，跳过启动；需要重启请先执行 -Stop。'
} else {
    Write-Output '启动 Flink 作业（本机 MiniCluster）...'
    $proc = Start-Process -FilePath $java `
        -ArgumentList @('-cp', $cp, 'com.kaoyan.ai.flink.BehaviorProfileJob') `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -WindowStyle Hidden -PassThru
    Set-Content -LiteralPath $pidFile -Value $proc.Id
    Start-Sleep -Seconds 6
    if ($proc.HasExited) {
        Write-Output '作业启动后立即退出，最近日志：'
        Get-Content -LiteralPath $errLog -Tail 25 -ErrorAction SilentlyContinue
        Get-Content -LiteralPath $outLog -Tail 25 -ErrorAction SilentlyContinue
        throw 'Flink 作业启动失败，请按上面的日志排查（常见原因：数据库连不上、RabbitMQ 未就绪）。'
    }
    Write-Output "Flink 作业已启动，PID=$($proc.Id)，日志：$outLog"
}

Write-Output ''
Write-Output '后续步骤：'
Write-Output '1) 用 mysql profile 启动后端（数据库必须是 MySQL，H2 本地库与作业不共享数据）：'
Write-Output '   mvn spring-boot:run -Dspring-boot.run.profiles=mysql'
Write-Output '   或在 IDEA 里把 Active profiles 设为 mysql 后启动。'
Write-Output '2) 前端照常上报；窗口步长 1 小时，第一个特征快照要等约 1 小时。'
Write-Output '3) 历史回灌：.\scripts\replay-behavior.ps1 -SinceDays 7'
Write-Output "4) 停止：.\scripts\start-analytics.ps1 -Stop"
