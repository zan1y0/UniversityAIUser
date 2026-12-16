<#
.SYNOPSIS
根据全量备份和 MySQL binlog 将数据按时间点/位点恢复到新的临时库。
.DESCRIPTION
流程：校验备份 SHA256 -> 新建临时库 -> 导入 full.sql -> 通过
mysqlbinlog --read-from-remote-server 读取备份起点之后的 binlog ->
使用 --rewrite-db 将源库的行级变更改写到临时库并重放 -> 输出表数量。
注意：脚本只恢复到新的临时库，不会改动源库；若备份之后源库发生过 DDL
（建表/改表等），请改在独立 MySQL 实例按原库名恢复（见 README）。
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$BackupDir,
    [Parameter(Mandatory = $true)][string]$TargetDb,
    [string]$StopTime = '',
    [string]$StopLogFile = '',
    [long]$StopPosition = -1,
    [switch]$SkipChecksum,
    [switch]$KeepTargetOnFailure
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'mysql-common.ps1')

$config = Get-DbBackupConfig
if (-not (Test-Path -LiteralPath $BackupDir)) { throw "备份目录不存在：$BackupDir" }
$BackupDir = (Resolve-Path -LiteralPath $BackupDir).Path
$metaPath = Join-Path $BackupDir 'meta.json'
if (-not (Test-Path -LiteralPath $metaPath)) { throw "备份目录缺少 meta.json：$BackupDir" }
$meta = Get-Content -LiteralPath $metaPath -Raw -Encoding utf8 | ConvertFrom-Json
$sourceDb = [string]$meta.sourceDatabase
$dumpFile = Join-Path $BackupDir ([string]$meta.backupFile)
if (-not (Test-Path -LiteralPath $dumpFile)) { throw "备份文件不存在：$dumpFile" }

$hasStopTime = -not [string]::IsNullOrWhiteSpace($StopTime)
$hasStopPosition = $PSBoundParameters.ContainsKey('StopPosition')
if ($hasStopTime -and $hasStopPosition) { throw 'StopTime 和 StopPosition 只能指定一个。' }
if (-not $hasStopTime -and -not $hasStopPosition) { throw '必须指定 -StopTime 或 -StopPosition 作为恢复截止点。' }

if ($TargetDb -notmatch '^[A-Za-z0-9_]{1,64}$') { throw "目标库名不合法：$TargetDb" }
$reserved = @('mysql', 'information_schema', 'performance_schema', 'sys', $sourceDb)
if ($reserved -contains $TargetDb.ToLowerInvariant()) { throw "目标库不能是系统库或源库：$TargetDb" }
if ($TargetDb -ieq $sourceDb) { throw '目标库不能和源库同名，恢复只写入临时库。' }

if (-not $SkipChecksum) {
    Write-Host '[1/4] 校验备份文件 SHA256...'
    $actualHash = (Get-FileHash -LiteralPath $dumpFile -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -ne [string]$meta.sha256) { throw "备份文件 SHA256 不匹配：期望 $($meta.sha256)，实际 $actualHash" }
}

$existing = Invoke-DbMySqlQuery -Config $config -Sql "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$TargetDb';"
$existingCount = [int](($existing | Where-Object { $_ -match '^\d+$' } | Select-Object -First 1))
if ($existingCount -gt 0) { throw "目标临时库已存在：$TargetDb，请先删除或换一个名字。" }

$charset = if ($meta.charset) { [string]$meta.charset } else { 'utf8mb4' }
$collation = if ($meta.collation) { [string]$meta.collation } else { 'utf8mb4_0900_ai_ci' }
if ($charset -notmatch '^[A-Za-z0-9_]+$' -or $collation -notmatch '^[A-Za-z0-9_]+$') { throw 'meta.json 中的字符集信息不合法。' }

$workDir = Join-Path ([System.IO.Path]::GetTempPath()) ("kaoyan-restore-" + [guid]::NewGuid().ToString('N').Substring(0, 10))
New-Item -ItemType Directory -Path $workDir -Force | Out-Null
$created = $false
try {
    Write-Host "[2/4] 创建临时库 $TargetDb 并导入全量备份..."
    Invoke-DbMySqlQuery -Config $config -Sql "CREATE DATABASE ``$TargetDb`` CHARACTER SET $charset COLLATE $collation;" | Out-Null
    $created = $true
    $importErr = Join-Path $workDir 'import.err.log'
    $importOut = Join-Path $workDir 'import.out.log'
    Invoke-DbMySqlFileImport -Config $config -InputFile $dumpFile -Database $TargetDb -ErrorFile $importErr -OutputFile $importOut

    Write-Host '[3/4] 读取 binlog 并重放到临时库...'
    $allLogs = @(Get-DbBinaryLogFiles -Config $config)
    $startIndex = -1
    for ($i = 0; $i -lt $allLogs.Count; $i++) {
        if ($allLogs[$i] -ieq [string]$meta.binlogFile) { $startIndex = $i; break }
    }
    if ($startIndex -lt 0) { throw "binlog 文件不存在或已被清理：$($meta.binlogFile)（当前可用：$($allLogs -join ', ')）" }

    $endFile = ''
    if ($hasStopPosition) {
        if (-not $StopLogFile) { $StopLogFile = [string]$meta.binlogFile }
        $endFile = $StopLogFile
    }
    else {
        $endFile = $allLogs[$allLogs.Count - 1]
    }
    $endIndex = -1
    for ($i = 0; $i -lt $allLogs.Count; $i++) {
        if ($allLogs[$i] -ieq $endFile) { $endIndex = $i; break }
    }
    if ($endIndex -lt 0) { throw "截止 binlog 文件不存在：$endFile" }
    if ($endIndex -lt $startIndex) { throw "截止 binlog 文件早于备份起点：$endFile < $($meta.binlogFile)" }
    $filesToRead = @($allLogs[$startIndex..$endIndex])

    $replayFile = Join-Path $workDir 'replay.sql'
    $binlogErr = Join-Path $workDir 'mysqlbinlog.err.log'
    $binlogArgs = @(
        '--no-defaults', '--protocol=TCP',
        '-h', $config.Host, '-P', [string]$config.Port, '-u', $config.User,
        '--read-from-remote-server',
        '--skip-gtids',
        "--start-position=$($meta.binlogPosition)",
        "--database=$TargetDb",
        "--rewrite-db=$sourceDb->$TargetDb"
    )
    if ($hasStopPosition) {
        $binlogArgs += "--stop-position=$StopPosition"
    }
    else {
        $binlogArgs += "--stop-datetime=$StopTime"
    }
    $binlogArgs += $filesToRead

    $binlogProcess = Invoke-WithMySqlPassword -Password $config.Password -Action {
        Invoke-DbBackupProcess -FilePath $config.Mysqlbinlog -ArgumentList $binlogArgs -OutputFile $replayFile -ErrorFile $binlogErr
    }
    if ($binlogProcess.ExitCode -ne 0) {
        $errTail = ''
        if (Test-Path -LiteralPath $binlogErr) { $errTail = (Get-Content -LiteralPath $binlogErr -Tail 20 -Encoding utf8) -join [Environment]::NewLine }
        throw "mysqlbinlog 读取失败（exit=$($binlogProcess.ExitCode)）：$errTail"
    }
    if (-not (Test-Path -LiteralPath $replayFile) -or (Get-Item -LiteralPath $replayFile).Length -lt 1) {
        throw 'mysqlbinlog 没有输出任何重放内容。'
    }

    $badLine = Get-Content -LiteralPath $replayFile -Encoding utf8 |
        Where-Object { $_ -notmatch '^\s*(#|/\*|$)' -and $_ -match "(?i)^\s*(use|drop\s+database|create\s+database|alter\s+database)\s+``?$([regex]::Escape($sourceDb))``?(\s|;|$)" } |
        Select-Object -First 1
    if ($badLine) { throw "重放脚本包含指向源库 $sourceDb 的语句，已中止执行：$badLine" }

    $replayErr = Join-Path $workDir 'replay.err.log'
    $replayOut = Join-Path $workDir 'replay.out.log'
    Invoke-DbMySqlFileImport -Config $config -InputFile $replayFile -Database $TargetDb -ErrorFile $replayErr -OutputFile $replayOut

    $restoredTables = Get-DbTableCount -Config $config -Database $TargetDb
    Write-Host '[4/4] 恢复完成：'
    Write-Host "  临时库      : $TargetDb"
    Write-Host "  恢复起点    : $($meta.binlogFile) @ $($meta.binlogPosition)（备份时间 $($meta.createdAt)）"
    if ($hasStopPosition) {
        Write-Host "  截止位点    : $StopLogFile @ $StopPosition"
    }
    else {
        Write-Host "  截止时间    : $StopTime"
    }
    Write-Host "  表数量      : $restoredTables（备份时 $($meta.tableCount)）"
    Write-Host '  说明        : 仅写入临时库，源库未被修改。'
}
catch {
    if ($created -and -not $KeepTargetOnFailure) {
        try { Invoke-DbMySqlQuery -Config $config -Sql "DROP DATABASE IF EXISTS ``$TargetDb``;" | Out-Null } catch { }
    }
    throw
}
finally {
    Remove-Item -LiteralPath $workDir -Recurse -Force -ErrorAction SilentlyContinue
}