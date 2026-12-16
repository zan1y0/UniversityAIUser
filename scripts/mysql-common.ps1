<#
.SYNOPSIS
MySQL 备份/恢复脚本的公共配置读取与命令封装。
.DESCRIPTION
读取 .local-data/db-backup-local.properties（被 Git 忽略）中的本机配置,
统一通过 MYSQL_PWD 环境变量传递密码, 不把密码放到命令行参数里。
#>

$ErrorActionPreference = 'Stop'

function Get-DbBackupRepoRoot {
    return Split-Path -Parent $PSScriptRoot
}

function Read-DbBackupPropertiesFile {
    param([Parameter(Mandatory = $true)][string]$Path)
    $map = @{}
    Get-Content -LiteralPath $Path -Encoding utf8 | ForEach-Object {
        if ($_ -match '^\s*([^#=\s][^=]*)=(.*)$') {
            $map[$matches[1].Trim()] = $matches[2].Trim()
        }
    }
    return $map
}

function Get-DbBackupConfig {
    $repoRoot = Get-DbBackupRepoRoot
    $configPath = Join-Path $repoRoot '.local-data\db-backup-local.properties'
    if (-not (Test-Path -LiteralPath $configPath)) {
        throw "缺少数据库备份配置：$configPath。请按文档先创建 kaoyan_backup 账号并写入配置。"
    }
    $raw = Read-DbBackupPropertiesFile $configPath
    $binDir = if ($raw.ContainsKey('MYSQL_BIN_DIR') -and $raw['MYSQL_BIN_DIR']) { $raw['MYSQL_BIN_DIR'] } else { 'D:\Dev\mysql\bin' }
    $backupRoot = if ($raw.ContainsKey('BACKUP_ROOT') -and $raw['BACKUP_ROOT']) { $raw['BACKUP_ROOT'] } else { Join-Path $repoRoot '.local-data\db-backups' }
    $retention = 5
    if ($raw.ContainsKey('BACKUP_RETENTION') -and $raw['BACKUP_RETENTION']) { $retention = [int]$raw['BACKUP_RETENTION'] }
    $required = @('MYSQL_HOST', 'MYSQL_PORT', 'MYSQL_DB', 'BACKUP_USER', 'BACKUP_PASSWORD')
    foreach ($key in $required) {
        if (-not $raw.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($raw[$key])) {
            throw "数据库备份配置缺少 $key：$configPath"
        }
    }
    $config = [pscustomobject]@{
        Host            = $raw['MYSQL_HOST']
        Port            = [int]$raw['MYSQL_PORT']
        SourceDatabase  = $raw['MYSQL_DB']
        User            = $raw['BACKUP_USER']
        Password        = $raw['BACKUP_PASSWORD']
        BinDir          = $binDir
        BackupRoot      = $backupRoot
        Retention       = $retention
        Mysql           = Join-Path $binDir 'mysql.exe'
        Mysqldump       = Join-Path $binDir 'mysqldump.exe'
        Mysqlbinlog     = Join-Path $binDir 'mysqlbinlog.exe'
    }
    foreach ($tool in @($config.Mysql, $config.Mysqldump, $config.Mysqlbinlog)) {
        if (-not (Test-Path -LiteralPath $tool)) { throw "找不到 MySQL 客户端工具：$tool" }
    }
    return $config
}

function Invoke-WithMySqlPassword {
    param(
        [Parameter(Mandatory = $true)][string]$Password,
        [Parameter(Mandatory = $true)][scriptblock]$Action
    )
    $previous = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
    [Environment]::SetEnvironmentVariable('MYSQL_PWD', $Password, 'Process')
    try {
        & $Action
    }
    finally {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $previous, 'Process')
    }
}

function ConvertTo-ProcessArgument {
    param([string]$Value)
    if ($Value -match '[\s"]') {
        return '"' + ($Value -replace '"', '\"') + '"'
    }
    return $Value
}

function Invoke-DbBackupProcess {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(Mandatory = $true)][string[]]$ArgumentList,
        [string]$InputFile,
        [string]$OutputFile,
        [string]$ErrorFile
    )
    if (-not $ErrorFile) { throw '必须提供 ErrorFile 以捕获 stderr。' }
    $quotedArgs = @($ArgumentList | ForEach-Object { ConvertTo-ProcessArgument $_ })
    $startParams = @{
        FilePath               = $FilePath
        ArgumentList           = $quotedArgs
        RedirectStandardError  = $ErrorFile
        NoNewWindow            = $true
        PassThru               = $true
        Wait                   = $true
    }
    if ($InputFile) { $startParams['RedirectStandardInput'] = $InputFile }
    if ($OutputFile) { $startParams['RedirectStandardOutput'] = $OutputFile }
    $process = Start-Process @startParams
    return $process
}

function Invoke-DbMySqlQuery {
    param(
        [Parameter(Mandatory = $true)]$Config,
        [Parameter(Mandatory = $true)][string]$Sql,
        [string]$Database
    )
    $arguments = @(
        '--no-defaults', '--protocol=TCP',
        '-h', $Config.Host, '-P', [string]$Config.Port, '-u', $Config.User,
        '--default-character-set=utf8mb4', '-N', '-B'
    )
    if ($Database) { $arguments += @('-D', $Database) }
    $arguments += @('-e', $Sql)
    $output = Invoke-WithMySqlPassword -Password $Config.Password -Action {
        & $Config.Mysql @arguments 2>&1
    }
    $exitCode = $LASTEXITCODE
    $text = @($output | ForEach-Object { "$_" })
    if ($exitCode -ne 0) {
        throw "MySQL 查询失败（exit=$exitCode）：$($text -join [Environment]::NewLine)"
    }
    return ,$text
}

function Invoke-DbMySqlFileImport {
    param(
        [Parameter(Mandatory = $true)]$Config,
        [Parameter(Mandatory = $true)][string]$InputFile,
        [Parameter(Mandatory = $true)][string]$Database,
        [Parameter(Mandatory = $true)][string]$ErrorFile,
        [string]$OutputFile = ''
    )
    $arguments = @(
        '--no-defaults', '--protocol=TCP',
        '-h', $Config.Host, '-P', [string]$Config.Port, '-u', $Config.User,
        '--default-character-set=utf8mb4'
    )
    if (-not $OutputFile) { $OutputFile = [System.IO.Path]::GetTempFileName() }
    $process = Invoke-WithMySqlPassword -Password $Config.Password -Action {
        Invoke-DbBackupProcess -FilePath $Config.Mysql -ArgumentList ($arguments + @($Database)) -InputFile $InputFile -OutputFile $OutputFile -ErrorFile $ErrorFile
    }
    if ($process.ExitCode -ne 0) {
        $errTail = ''
        if (Test-Path -LiteralPath $ErrorFile) { $errTail = (Get-Content -LiteralPath $ErrorFile -Tail 20 -Encoding utf8) -join [Environment]::NewLine }
        throw "导入 SQL 失败（exit=$($process.ExitCode)）：$errTail"
    }
}

function Get-DbTableCount {
    param($Config, [string]$Database)
    $rows = Invoke-DbMySqlQuery -Config $Config -Sql "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$Database';"
    $value = ($rows | Where-Object { $_ -match '^\d+$' } | Select-Object -First 1)
    if (-not $value) { return 0 }
    return [int]$value
}

function Get-DbMasterStatus {
    param($Config)
    $rows = Invoke-DbMySqlQuery -Config $Config -Sql 'SHOW MASTER STATUS;'
    if ($rows.Count -eq 0) { throw 'SHOW MASTER STATUS 没有返回结果，请确认 binlog 已开启。' }
    $cols = $rows[0] -split "`t"
    return [pscustomobject]@{ File = $cols[0]; Position = [long]$cols[1] }
}

function Get-DbBinaryLogFiles {
    param($Config)
    $rows = Invoke-DbMySqlQuery -Config $Config -Sql 'SHOW BINARY LOGS;'
    $files = @()
    foreach ($row in $rows) {
        if ([string]::IsNullOrWhiteSpace($row)) { continue }
        $cols = $row -split "`t"
        if ($cols[0]) { $files += $cols[0] }
    }
    return $files
}