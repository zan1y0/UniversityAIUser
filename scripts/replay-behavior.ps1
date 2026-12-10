# 行为事件回灌：把 behavior_events 明细重新投递到交换机，触发 Flink 重算历史窗口。
# 用法：
#   .\scripts\replay-behavior.ps1 -SinceDays 7
#   .\scripts\replay-behavior.ps1 -Owner 11111111-1111-4111-8111-111111111111 -Limit 500
#   .\scripts\replay-behavior.ps1 -DryRun            # 只统计可回灌条数
param(
    [string]$Owner = '',
    [string]$Since = '',
    [int]$SinceDays = 0,
    [int]$Limit = 0,
    [int]$Rate = 200,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $projectRoot

$jobDir = Join-Path $projectRoot 'flink\behavior-profile-job'
if (-not (Test-Path -LiteralPath (Join-Path $jobDir 'target\lib'))) {
    throw '缺少作业依赖，请先执行 .\scripts\start-analytics.ps1 完成构建。'
}

$java = 'java.exe'
if (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-17\bin\java.exe') {
    $java = 'C:\Program Files\Java\jdk-17\bin\java.exe'
}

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

$argsList = @('-cp', "$jobDir\target\classes;$jobDir\target\lib\*", 'com.kaoyan.ai.flink.BehaviorReplayJob')
if ($Owner) { $argsList += "--owner=$Owner" }
if ($Since) { $argsList += "--since=$Since" }
if ($SinceDays -gt 0) { $argsList += "--since-days=$SinceDays" }
if ($Limit -gt 0) { $argsList += "--limit=$Limit" }
if ($Rate -gt 0) { $argsList += "--rate=$Rate" }
if ($DryRun) { $argsList += '--dry-run' }

& $java @argsList
if ($LASTEXITCODE -ne 0) { throw "回灌失败，退出码 $LASTEXITCODE。" }
