param(
    [switch]$SkipImageLoad,
    [switch]$NoBrowser,
    [ValidatePattern('^[a-z0-9][a-z0-9_-]+$')][string]$Project = 'university-ai-delivery',
    [ValidateRange(1024,65535)][int]$WebPort = 18088,
    [ValidateRange(1024,65535)][int]$MailPort = 18089
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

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
if ($WebPort -eq $MailPort) { throw 'The web and mail ports must be different.' }

$runtimeFile = Join-Path $PSScriptRoot ("runtime-$Project.env")
if (!(Test-Path -LiteralPath $runtimeFile)) {
    @(
        "WEB_PORT=$WebPort"
        "MAIL_PORT=$MailPort"
        "MYSQL_ROOT_PASSWORD=$(New-LocalPassword)"
        "MYSQL_PASSWORD=$(New-LocalPassword)"
        "RABBITMQ_PASSWORD=$(New-LocalPassword)"
        "APP_JWT_SECRET=$(New-RandomBase64)"
        "APP_EMAIL_CODE_SECRET=$(New-RandomBase64)"
        "APP_SEARCH_CURSOR_SECRET=$(New-RandomBase64)"
        "DEMO_PASSWORD=$(New-LocalPassword)"
        "ADMIN_PASSWORD=$(New-LocalPassword)"
    ) | Set-Content -LiteralPath $runtimeFile -Encoding ASCII
}

$settings = Get-Content -LiteralPath $runtimeFile -Raw | ConvertFrom-StringData
$compose = @('compose','--project-name',$Project,'--env-file',$runtimeFile)
$smtpFile = Join-Path $PSScriptRoot '.env.smtp'
if (Test-Path -LiteralPath $smtpFile) {
    $compose += @('--env-file',$smtpFile)
}
$compose += @('-f','compose.yml','-f','compose.learning.yml')

# Read the effective settings without printing SMTP credentials.
$configJson = Invoke-Docker @compose config --format json
$mailSettings = ($configJson | Out-String | ConvertFrom-Json).services.'backend-a'.environment
$realMail = $mailSettings.APP_SMTP_HOST -ne 'mailpit'
if (Test-Path -LiteralPath $smtpFile) {
    if (!$realMail -or $mailSettings.APP_SMTP_HOST -eq 'smtp.example.com' -or
        !$mailSettings.APP_SMTP_USERNAME -or !$mailSettings.APP_SMTP_PASSWORD -or
        $mailSettings.APP_SMTP_PASSWORD -eq 'replace-with-smtp-authorization-code' -or
        $mailSettings.APP_MAIL_FROM -match '@example\.(test|com)$' -or
        $mailSettings.BOOTSTRAP_ADMIN_EMAIL -match '@example\.(test|com)$' -or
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
Invoke-Docker @compose up -d --pull never --no-build --wait --wait-timeout 900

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
if ($realMail) {
    Write-Host 'Mail: real SMTP. Check the actual recipient inbox (and spam folder).'
} else {
    Write-Host "Local mailbox: $mail"
}
Write-Host "Student: student@example.test   Password: $($settings.DEMO_PASSWORD)"
Write-Host "Administrator: $($mailSettings.BOOTSTRAP_ADMIN_EMAIL)   Password: $($settings.ADMIN_PASSWORD)"
Write-Host 'Open the administrator invitation email to activate the administrator.'
if (!$NoBrowser) { Start-Process $site }
