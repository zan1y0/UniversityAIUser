param(
    [switch]$SkipImageLoad,
    [switch]$NoBrowser,
    [ValidatePattern('^[a-z0-9][a-z0-9_-]+$')][string]$Project = 'university-ai-delivery',
    [ValidateRange(1024,65535)][int]$WebPort = 18088,
    [ValidateRange(1024,65535)][int]$MailPort = 18089
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$dataCompose = Join-Path $PSScriptRoot 'compose.data.yml'
$fullData = Test-Path -LiteralPath $dataCompose
if ($fullData -and !$PSBoundParameters.ContainsKey('Project')) {
    $Project = 'university-ai-data-delivery'
}

function Invoke-Docker {
    & docker @args
    if ($LASTEXITCODE -ne 0) { throw "Docker exited with code $LASTEXITCODE." }
}

function New-RandomBase64 {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [Convert]::ToBase64String($bytes)
}

function New-LocalPassword {
    return 'Aa9!' + (New-RandomBase64).TrimEnd('=').Replace('+','a').Replace('/','b')
}

if (!(Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Install and start Docker Desktop first.' }
Invoke-Docker info --format '{{.ServerVersion}} ({{.OSType}}/{{.Architecture}})'
if ($fullData) {
    $metadata = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'data/snapshot.json') -Raw | ConvertFrom-Json
    foreach ($file in @('mysql.sql.gz','private-files.tar.gz')) {
        $path = Join-Path (Join-Path $PSScriptRoot 'data') $file
        if (!(Test-Path -LiteralPath $path) -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $metadata.sha256.$file) {
            throw "Business snapshot checksum failed: $file"
        }
    }
}
$runtimeFile = Join-Path $PSScriptRoot ("runtime-$Project.env")
$existingMysqlVolume = (Invoke-Docker volume ls --format '{{.Name}}') -contains "${Project}_mysql-data"
if (!(Test-Path -LiteralPath $runtimeFile)) {
    if ($existingMysqlVolume) {
        throw "MySQL data volume already exists, but $runtimeFile is missing. Restore the original runtime file before deploying; the existing volume has been preserved."
    }
    if ($WebPort -eq $MailPort) { throw 'The web and mail ports must be different.' }
    @(
        "WEB_PORT=$WebPort"
        "MAIL_PORT=$MailPort"
        "MYSQL_ROOT_PASSWORD=$(New-LocalPassword)"
        "MYSQL_PASSWORD=$(New-LocalPassword)"
        "RABBITMQ_PASSWORD=$(New-LocalPassword)"
        "APP_JWT_SECRET=$(New-RandomBase64)"
        "APP_EMAIL_CODE_SECRET=$(New-RandomBase64)"
        "APP_SEARCH_CURSOR_SECRET=$(New-RandomBase64)"
        "APP_CRYPTO_DB_KEY=$(New-RandomBase64)"
        "DEMO_PASSWORD=$(New-LocalPassword)"
        "ADMIN_PASSWORD=$(New-LocalPassword)"
    ) | Set-Content -LiteralPath $runtimeFile -Encoding ASCII
}

$settings = Get-Content -LiteralPath $runtimeFile -Raw | ConvertFrom-StringData
$effectiveWebPort = if ($PSBoundParameters.ContainsKey('WebPort')) { $WebPort } else { [int]$settings.WEB_PORT }
$effectiveMailPort = if ($PSBoundParameters.ContainsKey('MailPort')) { $MailPort } else { [int]$settings.MAIL_PORT }
if ($effectiveWebPort -eq $effectiveMailPort) { throw 'The web and mail ports must be different.' }
if ($effectiveWebPort -ne [int]$settings.WEB_PORT -or $effectiveMailPort -ne [int]$settings.MAIL_PORT) {
    $runtimeLines = Get-Content -LiteralPath $runtimeFile
    $runtimeLines -replace '^WEB_PORT=.*$', "WEB_PORT=$effectiveWebPort" -replace '^MAIL_PORT=.*$', "MAIL_PORT=$effectiveMailPort" |
        Set-Content -LiteralPath $runtimeFile -Encoding ASCII
    $settings = Get-Content -LiteralPath $runtimeFile -Raw | ConvertFrom-StringData
}
$compose = @('compose','--project-name',$Project,'--env-file',$runtimeFile)
$smtpFile = Join-Path $PSScriptRoot '.env.smtp'
if (Test-Path -LiteralPath $smtpFile) {
    $compose += @('--env-file',$smtpFile)
}
$aiFile = Join-Path $PSScriptRoot '.env.ai'
if (Test-Path -LiteralPath $aiFile) {
    $compose += @('--env-file',$aiFile)
}
$compose += @('-f','compose.yml','-f','compose.learning.yml')
if ($fullData) { $compose += @('-f','compose.data.yml') }

# Read the effective settings without printing SMTP credentials.
$configJson = Invoke-Docker @compose config --format json
$config = $configJson | Out-String | ConvertFrom-Json
foreach ($key in @('MYSQL_PASSWORD','MYSQL_ROOT_PASSWORD')) {
    if (!$settings[$key] -or $config.services.mysql.environment.$key -cne $settings[$key]) {
        throw "$key differs from the runtime file in the effective Compose configuration. Remove any conflicting environment variable or optional env-file entry before deploying."
    }
}
foreach ($service in @('backend-a','backend-b')) {
    if ($config.services.$service.environment.MYSQL_PASSWORD -cne $settings.MYSQL_PASSWORD) {
        throw "$service MySQL password differs from the runtime file. Check the Compose configuration."
    }
}
# Another extracted copy may use the same Compose project name with different credentials.
$mysqlContainers = @(Invoke-Docker ps -a --filter "label=com.docker.compose.project=$Project" --filter 'label=com.docker.compose.service=mysql' --format '{{.ID}}')
foreach ($container in $mysqlContainers) {
    $existingConfig = Invoke-Docker inspect $container | Out-String | ConvertFrom-Json
    foreach ($key in @('MYSQL_PASSWORD','MYSQL_ROOT_PASSWORD')) {
        $existingValue = @($existingConfig[0].Config.Env | Where-Object { $_.StartsWith("$key=") })
        if ($existingValue.Count -ne 1 -or $existingValue[0] -cne "$key=$($settings[$key])") {
            throw "MySQL already belongs to Compose project '$Project' with different credentials. Use the original deployment directory and runtime file, or choose a different -Project and free ports."
        }
    }
}
$mailSettings = $config.services.'backend-a'.environment
$realMail = $mailSettings.APP_SMTP_HOST -ne 'mailpit'
$realAi = $mailSettings.AI_LLM_BASE_URL -and $mailSettings.AI_LLM_MODEL -and $mailSettings.AI_LLM_API_KEY
if ((Test-Path -LiteralPath $aiFile) -and (!$realAi -or $mailSettings.AI_LLM_API_KEY -eq 'replace-with-api-key' -or $mailSettings.AI_LLM_BASE_URL -match '^https?://api\.example\.com')) {
    throw 'Incomplete AI configuration. Fill .env.ai with the actual provider URL, model and API key.'
}
if (Test-Path -LiteralPath $smtpFile) {
    if (!$realMail -or $mailSettings.APP_SMTP_HOST -eq 'smtp.example.com' -or
        !$mailSettings.APP_SMTP_USERNAME -or !$mailSettings.APP_SMTP_PASSWORD -or
        $mailSettings.APP_SMTP_PASSWORD -eq 'replace-with-smtp-authorization-code' -or
        $mailSettings.APP_MAIL_FROM -match '@example\.(test|com)$' -or
        (!$fullData -and $mailSettings.BOOTSTRAP_ADMIN_EMAIL -match '@example\.(test|com)$') -or
        $mailSettings.APP_SMTP_AUTH -ne 'true' -or
        (($mailSettings.APP_SMTP_SSL -eq 'true') -eq ($mailSettings.APP_SMTP_STARTTLS -eq 'true'))) {
        throw 'Incomplete SMTP configuration. Edit .env.smtp with real sender, authorization code, admin email and exactly one TLS mode (SSL or STARTTLS).'
    }
}
if (!$SkipImageLoad) {
    $archive = Join-Path $PSScriptRoot 'images.tar.gz'
    $marker = Join-Path $PSScriptRoot ('.images-' + $Project)
    if (!(Test-Path -LiteralPath $archive)) { throw 'Missing images.tar.gz. Extract the whole delivery archive.' }
    $signature = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'images.sha256') -Raw
    $requiredImages = Invoke-Docker @compose config --images
    $needLoad = !(Test-Path -LiteralPath $marker) -or ((Get-Content -LiteralPath $marker -Raw).Trim() -ne $signature.Trim())
    if (!$needLoad) {
        & docker image inspect @requiredImages --format '{{.Id}}' 2>$null | Out-Null
        $needLoad = $LASTEXITCODE -ne 0
    }
    if ($needLoad) {
        if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $signature.Trim()) {
            throw 'The image archive failed SHA-256 verification.'
        }
        Invoke-Docker image load --input $archive
        $signature.Trim() | Set-Content -LiteralPath $marker -Encoding ASCII
    }
}

Invoke-Docker @compose config --quiet
$startupTimeout = if ($fullData) { 3600 } else { 900 }

# Check the actual database credentials before waiting for dependent services.
Invoke-Docker @compose up -d --pull never --no-build --no-deps mysql
$mysqlDeadline = [DateTime]::UtcNow.AddSeconds($startupTimeout)
$mysqlReady = $false
do {
    $mysqlResult = & docker @compose exec -T mysql sh -c 'MYSQL_PWD=$MYSQL_PASSWORD mysql --connect-timeout=3 -h 127.0.0.1 -u $MYSQL_USER $MYSQL_DATABASE -Nse SELECT/**/1 2>&1'
    if ($LASTEXITCODE -eq 0) {
        $mysqlReady = $true
        break
    }
    if (($mysqlResult | Out-String) -match 'ERROR 1045') {
        throw 'MySQL rejected the runtime database password (ERROR 1045). Restore the matching credentials for the existing data volume before deploying.'
    }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $mysqlDeadline)
if (!$mysqlReady) { throw 'MySQL did not become queryable. Check the mysql service logs.' }
$rootResult = & docker @compose exec -T mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -uroot -Nse SELECT/**/1 2>&1'
if ($LASTEXITCODE -ne 0) { throw 'MySQL root authentication failed. Verify MYSQL_ROOT_PASSWORD against the existing data volume.' }
Write-Host 'MySQL database and root credentials verified.'

Invoke-Docker @compose up -d --pull never --no-build --wait --wait-timeout $startupTimeout

$deadline = [DateTime]::UtcNow.AddMinutes(3)
do {
    $jobsJson = & docker @compose exec -T jobmanager curl -fsS http://127.0.0.1:8081/jobs/overview
    if ($LASTEXITCODE -eq 0) {
        $running = ($jobsJson | Out-String | ConvertFrom-Json).jobs |
            Where-Object { $_.name -eq 'learning-recommendation-job' -and $_.state -eq 'RUNNING' }
        if ($running) { break }
    }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $deadline)
if (!$running) { throw 'Flink job is not RUNNING. Check the job-submit and jobmanager logs.' }

$site = "http://127.0.0.1:$($settings.WEB_PORT)"
$mail = "http://127.0.0.1:$($settings.MAIL_PORT)"
$null = Invoke-WebRequest -UseBasicParsing -Uri "$site/api/v1/session/csrf" -TimeoutSec 10
Write-Host "Web: $site"
if ($realAi) { Write-Host 'AI: model service is configured.' } else { Write-Host 'AI: model service is not configured. Configure .env.ai to use model-dependent features.' }
if ($realMail) {
    Write-Host 'Mail: real SMTP. Check the actual recipient inbox (and spam folder).'
} else {
    Write-Host "Local mailbox: $mail"
}
if ($fullData) {
    Write-Host 'Business data snapshot restored. Sign in using your original registered email and password.'
} else {
    Write-Host "Student: student@example.test   Password: $($settings.DEMO_PASSWORD)"
    Write-Host "Teacher: teacher@example.test   Password: $($settings.DEMO_PASSWORD)"
    Write-Host "Administrator: $($mailSettings.BOOTSTRAP_ADMIN_EMAIL)   Password: $($settings.ADMIN_PASSWORD)"
    Write-Host 'Open the administrator invitation email to activate the administrator.'
}
if (!$NoBrowser) { Start-Process $site }
