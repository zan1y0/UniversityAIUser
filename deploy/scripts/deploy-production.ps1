param(
  [string]$EnvFile = (Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) '.env.production'),
  [switch]$CheckOnly
)
$ErrorActionPreference = 'Stop'
$project = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$envPath = (Resolve-Path -LiteralPath $EnvFile).Path
$previousEnvFile = $env:DEPLOY_ENV_FILE
try {
$env:DEPLOY_ENV_FILE = $envPath
$compose = Join-Path $project 'compose.production.yml'
# 先进行变量及 Compose 模型检查，--quiet 防止把展开后的密码输出到终端。
& docker compose --env-file $envPath -f $compose config --quiet
if ($LASTEXITCODE -ne 0) { throw '生产 Compose 配置检查失败' }
$modelText = & docker compose --env-file $envPath -f $compose config --format json
if ($LASTEXITCODE -ne 0) { throw '无法读取 Compose 模型' }
$model = $modelText | ConvertFrom-Json
if ($model.services.frontend.environment.APP_DOMAIN -notmatch '^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$') { throw 'APP_DOMAIN 必须是域名，不含协议、路径、端口或配置字符' }
$httpsPort = [int]$model.services.frontend.environment.APP_HTTPS_PORT
$expectedOrigin = 'https://' + $model.services.frontend.environment.APP_DOMAIN
if ($httpsPort -ne 443) { $expectedOrigin += ":$httpsPort" }
if (@($model.services.backend.environment.APP_ALLOWED_ORIGINS.Split(',').Trim()) -notcontains $expectedOrigin) { throw "APP_ALLOWED_ORIGINS 必须包含外部入口 $expectedOrigin" }
if ($model.services.backend.environment.APP_PUBLIC_URL.TrimEnd('/') -ne $expectedOrigin) { throw "APP_PUBLIC_URL 必须与外部入口一致：$expectedOrigin" }
$tlsPath = ($model.services.frontend.volumes | Where-Object target -eq '/etc/nginx/tls').source
foreach ($name in @('fullchain.pem', 'privkey.pem')) {
  if (!(Test-Path -LiteralPath (Join-Path $tlsPath $name) -PathType Leaf)) { throw "证书文件缺失：$name" }
}
if ($model.services.mysql.environment.MYSQL_USER -eq 'root') { throw 'MYSQL_USER 必须为普通应用账号' }
try { $jwtBytes = [Convert]::FromBase64String($model.services.backend.environment.APP_JWT_SECRET) }
catch { throw 'APP_JWT_SECRET 必须为 Base64 编码' }
if ($jwtBytes.Length -lt 32) { throw 'APP_JWT_SECRET 解码后不得少于32字节' }
if ([Text.Encoding]::UTF8.GetByteCount($model.services.backend.environment.APP_EMAIL_CODE_SECRET) -lt 32) { throw 'APP_EMAIL_CODE_SECRET 不得少于32字节' }
if ($CheckOnly) { Write-Output '生产配置、域名、证书文件和 JWT 密钥格式检查通过'; return }
& docker info --format '{{.ServerVersion}}'
if ($LASTEXITCODE -ne 0) { throw 'Docker 引擎不可用，请先启动 Docker Desktop' }
& docker compose --env-file $envPath -f $compose build
if ($LASTEXITCODE -ne 0) { throw '生产镜像构建失败' }
& docker compose --env-file $envPath -f $compose up -d --wait --wait-timeout 240 mysql backend
if ($LASTEXITCODE -ne 0) { throw '数据库或后端启动失败' }
# 在启动入口之前验证证书、模板渲染和 Nginx 语法。
& docker compose --env-file $envPath -f $compose run --rm --no-deps frontend nginx -t
if ($LASTEXITCODE -ne 0) { throw 'Nginx 检查失败，未启动入口；请检查证书和 backend 状态' }
& docker compose --env-file $envPath -f $compose up -d frontend
if ($LASTEXITCODE -ne 0) { throw 'Nginx 启动失败，请检查80/443端口是否占用' }
} finally { $env:DEPLOY_ENV_FILE = $previousEnvFile }
