<#
.SYNOPSIS
对指定数据库做一致性全量备份，并记录对应的 binlog 起点。
.DESCRIPTION
调用 mysqldump --single-transaction --source-data=2:
1. 生成 full.sql（不包含 CREATE DATABASE/USE，便于恢复到任意临时库）；
2. 从备份文件头解析 SOURCE_LOG_FILE / SOURCE_LOG_POS 写入 meta.json；
3. 记录 SHA256、表数量和库字符集，供恢复脚本校验。
凭据与备份产物都在 .local-data/ 下，已被 .gitignore 忽略，不会进入版本库。
#>
[CmdletBinding()]
param(
    [string]$Database = '',
    [string]$BackupDirectory = '',
    [int]$Retention = 0
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'mysql-common.ps1')

$config = Get-DbBackupConfig
if (-not $Database) { $Database = $config.SourceDatabase }
if ($Database -notmatch '^[A-Za-z0-9_]+$') { throw "数据库名不合法：$Database" }
if ($Retention -le 0) { $Retention = $config.Retention }

$charsetRows = Invoke-DbMySqlQuery -Config $config -Sql "SELECT DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$Database';"
if ($charsetRows.Count -eq 0) { throw "数据库不存在：$Database" }
$charsetCols = $charsetRows[0] -split "`t"
$charset = $charsetCols[0]
$collation = $charsetCols[1]
$tableCount = Get-DbTableCount -Config $config -Database $Database

$customDirectory = [bool]$BackupDirectory
$timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
if (-not $BackupDirectory) {
    $BackupDirectory = Join-Path (Join-Path $config.BackupRoot $Database) $timestamp
}
New-Item -ItemType Directory -Path $BackupDirectory -Force | Out-Null
$BackupDirectory = (Resolve-Path -LiteralPath $BackupDirectory).Path

$dumpFile = Join-Path $BackupDirectory 'full.sql'
$errFile = Join-Path $BackupDirectory 'mysqldump.err.log'
$metaFile = Join-Path $BackupDirectory 'meta.json'

Write-Host "[1/4] 开始备份数据库 $Database（表数量：$tableCount）..."
$arguments = @(
    '--no-defaults', '--protocol=TCP',
    '-h', $config.Host, '-P', [string]$config.Port, '-u', $config.User,
    '--default-character-set=utf8mb4',
    '--single-transaction', '--quick',
    '--source-data=2',
    '--set-gtid-purged=OFF',
    '--no-tablespaces',
    '--hex-blob',
    '--triggers', '--events', '--routines',
    $Database
)
$process = Invoke-WithMySqlPassword -Password $config.Password -Action {
    Invoke-DbBackupProcess -FilePath $config.Mysqldump -ArgumentList $arguments -OutputFile $dumpFile -ErrorFile $errFile
}
if ($process.ExitCode -ne 0) {
    $errTail = ''
    if (Test-Path -LiteralPath $errFile) { $errTail = (Get-Content -LiteralPath $errFile -Tail 20 -Encoding utf8) -join [Environment]::NewLine }
    throw "mysqldump 失败（exit=$($process.ExitCode)）：$errTail"
}
if (-not (Test-Path -LiteralPath $dumpFile) -or (Get-Item -LiteralPath $dumpFile).Length -lt 1024) {
    throw "备份文件异常或为空：$dumpFile"
}

Write-Host '[2/4] 解析备份对应的 binlog 起点...'
$headerLines = Get-Content -LiteralPath $dumpFile -TotalCount 80 -Encoding utf8
$headerText = $headerLines -join "`n"
$match = [regex]::Match($headerText, "(?:SOURCE_LOG_FILE|MASTER_LOG_FILE)\s*=\s*'([^']+)'[^\r\n]*?(?:SOURCE_LOG_POS|MASTER_LOG_POS)\s*=\s*(\d+)")
if (-not $match.Success) {
    throw "备份文件头未找到 binlog 起点（SOURCE_LOG_FILE/SOURCE_LOG_POS）：$dumpFile"
}
$binlogFile = $match.Groups[1].Value
$binlogPosition = [long]$match.Groups[2].Value

Write-Host '[3/4] 计算备份摘要并写入 meta.json...'
$fileInfo = Get-Item -LiteralPath $dumpFile
$sha256 = (Get-FileHash -LiteralPath $dumpFile -Algorithm SHA256).Hash.ToLowerInvariant()
$meta = [ordered]@{
    sourceDatabase = $Database
    createdAt      = (Get-Date).ToString('yyyy-MM-ddTHH:mm:sszzz')
    backupFile     = 'full.sql'
    backupBytes    = [long]$fileInfo.Length
    sha256         = $sha256
    binlogFile     = $binlogFile
    binlogPosition = [long]$binlogPosition
    tableCount     = [int]$tableCount
    charset        = $charset
    collation      = $collation
    serverHost     = $config.Host
    serverPort     = $config.Port
}
$meta | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $metaFile -Encoding utf8

if (-not $customDirectory) {
    Write-Host "[4/4] 清理超过保留份数（$Retention 份）的旧备份..."
    $dbBackupRoot = Join-Path $config.BackupRoot $Database
    $oldBackups = Get-ChildItem -LiteralPath $dbBackupRoot -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -Skip $Retention
    foreach ($old in $oldBackups) {
        if ($old.FullName -ne $BackupDirectory) {
            Remove-Item -LiteralPath $old.FullName -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

Write-Host ''
Write-Host '备份完成：'
Write-Host "  数据库      : $Database"
Write-Host "  备份目录    : $BackupDirectory"
Write-Host "  备份文件    : full.sql（$([math]::Round($fileInfo.Length / 1MB, 2)) MB）"
Write-Host "  binlog 起点 : $binlogFile @ $binlogPosition"
Write-Host "  SHA256      : $sha256"
Write-Host "  备份时间    : $($meta.createdAt)"