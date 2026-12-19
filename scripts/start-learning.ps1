<#
.SYNOPSIS
    启动并自愈 Kafka / ZooKeeper / Flink 学习推荐基础设施。

.DESCRIPTION
    先构建 Flink 学习推荐作业（除非传入 -SkipBuild），再执行 docker compose up -d。
    编排内的 restart 策略让容器随 Docker 重启恢复；Flink 通过 ZooKeeper HA 恢复作业，
    job-submit 在作业缺失时自动提交。脚本最后等待学习推荐作业进入运行状态。

    Kafka 未启动时后端仍可启动，作答会先进入 outbox；基础设施就绪后自动追赶。

.PARAMETER SkipBuild
    跳过 Flink 作业构建，直接使用 flink/learning-recommendation-job/target/ 下的现有 jar。

.PARAMETER SkipWait
    只启动容器，不等待 Flink 作业运行。

.PARAMETER TimeoutSeconds
    等待 Flink 作业运行的最长秒数，默认 180。

.EXAMPLE
    pwsh -File scripts/start-learning.ps1
    pwsh -File scripts/start-learning.ps1 -SkipBuild
#>
[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$SkipWait,
    [int]$TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $root 'docker-compose.learning.yml'
$jobPom = Join-Path $root 'flink\learning-recommendation-job\pom.xml'
$jobJar = Join-Path $root 'flink\learning-recommendation-job\target\learning-recommendation-job.jar'
$jobmanagerContainer = 'kaoyan-learning-jobmanager-1'

function Write-Step([string]$Text) { Write-Host "`n=== $Text ===" -ForegroundColor Cyan }
function Write-Ok([string]$Text) { Write-Host "  [OK]   $Text" -ForegroundColor Green }

if (-not (Test-Path -LiteralPath $composeFile)) {
    throw "找不到编排文件：$composeFile"
}

& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    throw 'Docker 未运行或不可用，请先启动 Docker Desktop。'
}

if (-not $SkipBuild) {
    if (Test-Path -LiteralPath 'C:\Program Files\Java\jdk-17') {
        $env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
        $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
    }
    $mvn = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if (-not $mvn) { throw '找不到 mvn，请把 Maven 的 bin 目录加入 PATH。' }
    Write-Step '构建 Flink 学习推荐作业'
    & $mvn.Source -f $jobPom package '-DskipTests'
    if ($LASTEXITCODE -ne 0) { throw 'Flink 学习推荐作业构建失败。' }
}

if (-not (Test-Path -LiteralPath $jobJar)) {
    throw "缺少 Flink 作业 jar：$jobJar，请先执行 mvn -f flink/learning-recommendation-job/pom.xml package。"
}

Write-Step '启动 Kafka / ZooKeeper / Flink'
& docker compose -f $composeFile up -d --remove-orphans
if ($LASTEXITCODE -ne 0) { throw '学习推荐基础设施启动失败。' }

if ($SkipWait) {
    Write-Ok '基础设施已启动（未等待 Flink 作业）。'
    return
}

Write-Step '等待 Flink 学习推荐作业恢复或提交'
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
while ((Get-Date) -lt $deadline) {
    try {
        $overview = Invoke-RestMethod -Uri 'http://127.0.0.1:18081/jobs/overview' -TimeoutSec 5 -ErrorAction Stop
        $runningJobs = @($overview.jobs | Where-Object {
            $_.name -eq 'learning-recommendation-job' -and $_.state -eq 'RUNNING'
        })
    } catch {
        $runningJobs = @()
    }
    if ($runningJobs.Count -gt 0) {
        Write-Ok '学习推荐作业运行中。'
        return
    }
    Start-Sleep -Seconds 3
}

'--- job-submit 最近日志 ---' | Out-Host
& docker compose -f $composeFile logs --tail 80 job-submit | Out-Host
throw "Flink 学习推荐作业未在 $TimeoutSeconds 秒内运行，请检查上方日志。"
