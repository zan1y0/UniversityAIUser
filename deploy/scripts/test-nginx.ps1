param(
  [string]$BaseUrl = 'https://localhost',
  [string]$HttpUrl = 'http://localhost',
  [switch]$AllowUntrustedCertificate,
  [string]$Email,
  [string]$PasswordFile,
  [string]$ReportPath = (Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) '.local-data/nginx-verification.json')
)
$ErrorActionPreference = 'Stop'
if ([bool]$Email -xor [bool]$PasswordFile) { throw 'Email 与 PasswordFile 必须一起提供' }
$BaseUrl = $BaseUrl.TrimEnd('/')
$HttpUrl = $HttpUrl.TrimEnd('/')
Add-Type -AssemblyName System.Net.Http
$handler = [Net.Http.HttpClientHandler]::new()
$handler.AllowAutoRedirect = $false
$handler.UseCookies = $false
if ($AllowUntrustedCertificate) {
  # 仅显式本机验收使用，不修改操作系统信任库。
  $handler.ServerCertificateCustomValidationCallback = [Net.Http.HttpClientHandler]::DangerousAcceptAnyServerCertificateValidator
}
$client = [Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(20)
$checks = [Collections.Generic.List[object]]::new()
$success = $false
function Check([string]$Name, [bool]$Passed) {
  $checks.Add([pscustomobject]@{ name = $Name; passed = $Passed })
  if (!$Passed) { throw "验收失败：$Name" }
  Write-Output "PASS $Name"
}
function Get-Response([string]$Url) { $client.GetAsync($Url).GetAwaiter().GetResult() }
try {
  $redirect = Get-Response "$($HttpUrl.TrimEnd('/'))/dashboard?cdn_probe=1"
  Check 'HTTP 保留路径及参数跳转 HTTPS' ([int]$redirect.StatusCode -eq 308 -and $redirect.Headers.Location.AbsoluteUri -eq "$($BaseUrl.TrimEnd('/'))/dashboard?cdn_probe=1")
  $page = Get-Response "$BaseUrl/"
  Check 'HTTPS 首页正常' ([int]$page.StatusCode -eq 200)
  Check 'HTML 要求重新验证' ($page.Headers.CacheControl.NoCache)
  Check 'HTTPS 安全响应头' ($page.Headers.Contains('Strict-Transport-Security') -and $page.Headers.Contains('X-Content-Type-Options'))
  $html = $page.Content.ReadAsStringAsync().GetAwaiter().GetResult()
  $asset = [regex]::Match($html, '(?:src|href)="(/assets/[^" ]+\.(?:js|css))"').Groups[1].Value
  Check '首页引用哈希资源' (![string]::IsNullOrWhiteSpace($asset))
  $resource = Get-Response "$BaseUrl$asset"
  $cache = $resource.Headers.GetValues('Cache-Control') -join ','
  Check '资源缓存一年且 immutable' ([int]$resource.StatusCode -eq 200 -and $cache -match 'max-age=31536000' -and $cache -match 'immutable' -and $cache -match 'public')
  $missing = Get-Response "$BaseUrl/assets/cdn-probe-missing.js"
  Check '缺失资源返回 404 且禁止缓存' ([int]$missing.StatusCode -eq 404 -and $missing.Headers.CacheControl.NoStore)
  $route = Get-Response "$BaseUrl/dashboard"
  Check '前端深层路由刷新回退 HTML' ([int]$route.StatusCode -eq 200 -and $route.Headers.CacheControl.NoCache -and $route.Content.Headers.ContentType.MediaType -eq 'text/html')
  $csrf = Get-Response "$BaseUrl/api/v1/session/csrf"
  Check 'API 原路径回源且无 HTTPS 跳转循环' ([int]$csrf.StatusCode -eq 200 -and $csrf.Content.Headers.ContentType.MediaType -eq 'application/json')
  Check 'API 禁止缓存' ($csrf.Headers.CacheControl.NoStore)
  $cookies = $csrf.Headers.GetValues('Set-Cookie') -join ';'
  Check '会话 Cookie 为 Secure 和 HttpOnly' ($cookies -match '(?i)Secure' -and $cookies -match '(?i)HttpOnly')
  $privateFile = Get-Response "$BaseUrl/api/v1/files/11111111-1111-4111-8111-111111111111"
  Check '私有文件拒绝匿名访问且禁止缓存' ([int]$privateFile.StatusCode -eq 401 -and $privateFile.Headers.CacheControl.NoStore)
  if ($Email -and $PasswordFile) {
    $authHandler = [Net.Http.HttpClientHandler]::new()
    $authHandler.AllowAutoRedirect = $false
    if ($AllowUntrustedCertificate) { $authHandler.ServerCertificateCustomValidationCallback = [Net.Http.HttpClientHandler]::DangerousAcceptAnyServerCertificateValidator }
    $authClient = [Net.Http.HttpClient]::new($authHandler)
    $authClient.Timeout = [TimeSpan]::FromSeconds(25)
    try {
      $tokenResponse = $authClient.GetStringAsync("$BaseUrl/api/v1/session/csrf").GetAwaiter().GetResult() | ConvertFrom-Json
      $loginRequest = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Post, "$BaseUrl/api/v1/auth/login")
      $loginRequest.Headers.Add('X-CSRF-Token', $tokenResponse.data.token)
      $loginRequest.Headers.Add('Origin', $BaseUrl)
      $body = @{ email = $Email; password = (Get-Content -LiteralPath $PasswordFile -Raw).Trim() } | ConvertTo-Json
      $loginRequest.Content = [Net.Http.StringContent]::new($body, [Text.Encoding]::UTF8, 'application/json')
      $login = $authClient.SendAsync($loginRequest).GetAwaiter().GetResult()
      Check '通过 Nginx 登录成功' ([int]$login.StatusCode -eq 200)
      $authCookies = $login.Headers.GetValues('Set-Cookie') -join ';'
      Check '访问和刷新 Cookie 均启用 Secure' ($authCookies -match 'AUTH_TOKEN=' -and $authCookies -match 'REFRESH_TOKEN=' -and @($login.Headers.GetValues('Set-Cookie') | Where-Object { $_ -match '(?:^AUTH_TOKEN|^REFRESH_TOKEN)' -and $_ -match '(?i)Secure' -and $_ -match '(?i)HttpOnly' }).Count -eq 2)
      $tokenResponse = $authClient.GetStringAsync("$BaseUrl/api/v1/session/csrf").GetAwaiter().GetResult() | ConvertFrom-Json
      $png = [Convert]::FromBase64String('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aWQAAAABJRU5ErkJggg==')
      $multipart = [Net.Http.MultipartFormDataContent]::new()
      $fileContent = [Net.Http.ByteArrayContent]::new($png)
      $fileContent.Headers.ContentType = [Net.Http.Headers.MediaTypeHeaderValue]::new('image/png')
      $multipart.Add($fileContent, 'file', 'nginx-probe.png')
      $multipart.Add([Net.Http.StringContent]::new('qaImage'), 'purpose')
      $uploadRequest = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Post, "$BaseUrl/api/v1/files")
      $uploadRequest.Headers.Add('X-CSRF-Token', $tokenResponse.data.token)
      $uploadRequest.Headers.Add('Origin', $BaseUrl)
      $uploadRequest.Content = $multipart
      $upload = $authClient.SendAsync($uploadRequest).GetAwaiter().GetResult()
      Check '图片经代理上传成功' ([int]$upload.StatusCode -eq 201)
      $uploaded = $upload.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
      $download = $authClient.GetAsync("$BaseUrl/api/v1/files/$($uploaded.data.id)").GetAwaiter().GetResult()
      $downloaded = $download.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
      Check '私有文件经鉴权下载且字节一致' ([int]$download.StatusCode -eq 200 -and [Convert]::ToBase64String($downloaded) -eq [Convert]::ToBase64String($png) -and $download.Headers.CacheControl.NoStore)
      $streamRequest = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Get, "$BaseUrl/api/v1/events")
      $stream = $authClient.SendAsync($streamRequest, [Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
      try {
        Check 'SSE 响应类型正确且禁止缓存' ([int]$stream.StatusCode -eq 200 -and $stream.Content.Headers.ContentType.MediaType -eq 'text/event-stream' -and $stream.Headers.CacheControl.NoStore)
        $reader = [IO.StreamReader]::new($stream.Content.ReadAsStream())
        $firstLine = $reader.ReadLineAsync().WaitAsync([TimeSpan]::FromSeconds(5)).GetAwaiter().GetResult()
        Check 'SSE 首帧即时到达' ($firstLine -match 'connected')
        $heartbeat = $false
        $deadline = [DateTime]::UtcNow.AddSeconds(22)
        while ([DateTime]::UtcNow -lt $deadline -and !$heartbeat) {
          $line = $reader.ReadLineAsync().WaitAsync([TimeSpan]::FromSeconds(22)).GetAwaiter().GetResult()
          $heartbeat = $line -match 'heartbeat|ping'
        }
        Check 'SSE 心跳持续到达' $heartbeat
      } finally { $stream.Dispose() }
      $refresh = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Post, "$BaseUrl/api/v1/auth/refresh")
      $refresh.Headers.Add('X-CSRF-Token', $tokenResponse.data.token)
      $refresh.Headers.Add('Origin', $BaseUrl)
      $renewed = $authClient.SendAsync($refresh).GetAwaiter().GetResult()
      Check '刷新凭证经代理正常轮换' ([int]$renewed.StatusCode -eq 204 -and $renewed.Headers.CacheControl.NoStore)
      $delete = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Delete, "$BaseUrl/api/v1/files/$($uploaded.data.id)")
      $delete.Headers.Add('X-CSRF-Token', $tokenResponse.data.token)
      $delete.Headers.Add('Origin', $BaseUrl)
      $deleted = $authClient.SendAsync($delete).GetAwaiter().GetResult()
      Check '清理本次上传文件成功' ([int]$deleted.StatusCode -eq 204)
    } finally { $authClient.Dispose(); $authHandler.Dispose() }
  }
  $success = $true
} finally {
  $client.Dispose(); $handler.Dispose()
  $reportDir = Split-Path $ReportPath -Parent
  if ($reportDir) { New-Item -ItemType Directory -Force -Path $reportDir | Out-Null }
  [pscustomobject]@{ checkedAt = [DateTimeOffset]::UtcNow.ToString('o'); baseUrl = $BaseUrl; success = $success; untrustedCertificateAllowed = [bool]$AllowUntrustedCertificate; checks = $checks } | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $ReportPath -Encoding utf8
}
