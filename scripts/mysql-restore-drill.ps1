<#
.SYNOPSIS
隔离环境下的 MySQL 日志恢复演练：备份 -> 写入标记 -> 误删 -> 恢复到删除前。
.DESCRIPTION
演示“全量备份 + binlog 时间点恢复”完整闭环，不读写项目真实库 kaoyan_ai：
1. 新建隔离源库 kaoyan_ai_drill_src_* 和一张标记表；
2. 调用 mysql-backup.ps1 做全量备份（记录 binlog 起点）；
3. 插入一条标记数据，记录当前 binlog 位点，然后删除它模拟误删；
4. 调用 mysql-restore.ps1 恢复到临时库，验证被删的标记数据找回；
5. 默认清理演练库和临时备份，传 -KeepArtifacts 可保留现场。
#>
[CmdletBinding()]
param(
    [switch]$KeepArtifacts
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'mysql-common.ps1')

$config = Get-DbBackupConfig
$stamp = Get-Date -Format 'yyyyMMddHHmmss'
$drillSrc = "kaoyan_ai_drill_src_$stamp"
$restoreDb = "kaoyan_ai_restore_drill_$stamp"
$drillBackupDir = Join-Path $config.BackupRoot ("_drill\" + $stamp)
$backupScript = Join-Path $PSScriptRoot 'mysql-backup.ps1'
$restoreScript = Join-Path $PSScriptRoot 'mysql-restore.ps1'

$sourceCreated = $false
$restoreCreated = $false
try {
    Write-Host "[1/6] 创建隔离演练源库 $drillSrc 和标记表..."
    Invoke-DbMySqlQuery -Config $config -Sql @"
CREATE DATABASE $drillSrc CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE TABLE $drillSrc.drill_marker (id INT PRIMARY KEY, note VARCHAR(100) NOT NULL) ENGINE=InnoDB;
INSERT INTO $drillSrc.drill_marker (id, note) VALUES (1, 'baseline-before-backup');
"@ | Out-Null
    $sourceCreated = $true

    Write-Host "[2/6] 对 $drillSrc 做全量备份..."
    & $backupScript -Database $drillSrc -BackupDirectory $drillBackupDir

    Write-Host "[3/6] 插入标记数据 id=2，并记录删除前的 binlog 位点..."
    Invoke-DbMySqlQuery -Config $config -Sql "INSERT INTO $drillSrc.drill_marker (id, note) VALUES (2, 'recover-me-before-delete');" | Out-Null
    $stopPoint = Get-DbMasterStatus -Config $config
    Write-Host "      删除前位点：$($stopPoint.File) @ $($stopPoint.Position)"

    Write-Host '[4/6] 模拟误删：删除 id=2 的标记数据...'
    Invoke-DbMySqlQuery -Config $config -Sql "DELETE FROM $drillSrc.drill_marker WHERE id=2;" | Out-Null
    $leftRows = Invoke-DbMySqlQuery -Config $config -Sql "SELECT COUNT(*) FROM $drillSrc.drill_marker WHERE id=2;"
    $leftCount = [int](($leftRows | Where-Object { $_ -match '^\d+$' } | Select-Object -First 1))
    if ($leftCount -ne 0) { throw '演练源库中的标记数据没有被删除，无法继续。' }
    Write-Host '      当前源库中 id=2 记录数：0（已误删）'

    Write-Host '[5/6] 使用全量备份 + binlog 恢复到删除前一刻的临时库...'
    & $restoreScript -BackupDir $drillBackupDir -TargetDb $restoreDb -StopLogFile $stopPoint.File -StopPosition $stopPoint.Position
    $restoreCreated = $true

    Write-Host '[6/6] 验证恢复结果...'
    $recoveredRows = Invoke-DbMySqlQuery -Config $config -Sql "SELECT id, note FROM $restoreDb.drill_marker ORDER BY id;"
    $recovered = @($recoveredRows | ForEach-Object { "$_" })
    $hasBaseline = ($recovered | Where-Object { $_ -eq "1`tbaseline-before-backup" }).Count -gt 0
    $hasMarker = ($recovered | Where-Object { $_ -eq "2`trecover-me-before-delete" }).Count -gt 0
    if (-not $hasBaseline -or -not $hasMarker) {
        throw "恢复验证失败：期望 id=1 和 id=2 都存在，实际结果：$($recovered -join ' | ')"
    }
    Write-Host '      恢复后的临时库数据：'
    $recovered | ForEach-Object { Write-Host "        $_" }
    Write-Host ''
    Write-Host '演练通过：全量备份 + binlog 重放成功找回了被删除的数据（id=2），且源库 kaoyan_ai 未被改动。'
    Write-Host "  演练源库：$drillSrc"
    Write-Host "  恢复临时库：$restoreDb"
    Write-Host "  演练备份：$drillBackupDir"
}
finally {
    if (-not $KeepArtifacts) {
        if ($restoreCreated) {
            try { Invoke-DbMySqlQuery -Config $config -Sql "DROP DATABASE IF EXISTS $restoreDb;" | Out-Null } catch { }
        }
        if ($sourceCreated) {
            try { Invoke-DbMySqlQuery -Config $config -Sql "DROP DATABASE IF EXISTS $drillSrc;" | Out-Null } catch { }
        }
        if (Test-Path -LiteralPath $drillBackupDir) {
            Remove-Item -LiteralPath $drillBackupDir -Recurse -Force -ErrorAction SilentlyContinue
        }
        $workRoot = Split-Path -Parent $drillBackupDir
        if (Test-Path -LiteralPath $workRoot) {
            $remaining = @(Get-ChildItem -LiteralPath $workRoot -Force -ErrorAction SilentlyContinue)
            if ($remaining.Count -eq 0) { Remove-Item -LiteralPath $workRoot -Force -ErrorAction SilentlyContinue }
        }
    }
    elseif ($restoreCreated -or $sourceCreated) {
        Write-Host "已保留现场：$drillSrc / $restoreDb / $drillBackupDir（验证完请手动清理）。"
    }
}