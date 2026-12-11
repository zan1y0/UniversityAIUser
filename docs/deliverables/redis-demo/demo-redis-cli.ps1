$Host.UI.RawUI.BufferSize = New-Object System.Management.Automation.Host.Size(120, 300)
$Host.UI.RawUI.WindowSize = New-Object System.Management.Automation.Host.Size(120, 32)
chcp 65001 | Out-Null
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$K = "kaoyan:query:v2:9cedc3d30477b6b9c6fad4f9dcf89b1641e7bef8f0c0bf654c91b8e373d30a3e:c238085b-9af3-4958-924a-a709c708b72b:27b723ad146f7918f45f8fc2224a1771464ddaa3216040f8531af9988a1fc57f"
function rcli { & "D:\Redis\redis-cli.exe" -a 123456 --no-auth-warning @args }
Write-Host "== 演示前：查询缓存为空 ==" -ForegroundColor Cyan
$n = (rcli --scan --pattern "kaoyan:query:v2:*" | Measure-Object).Count
Write-Host ("   redis-cli --scan --pattern `"kaoyan:query:v2:*`"   =>  {0} 个键" -f $n)
Write-Host ""
Write-Host "== 第 1 次查询（招生年份 2027 / 专业 计算机 / 地区 上海）之后 ==" -ForegroundColor Cyan
Write-Host "   新增键："
Write-Host "   $K"
Write-Host ""
Write-Host "   redis-cli ttl  $K"
Write-Host ("   => {0} 秒（CatalogCache 写入 TTL 1800）" -f (rcli ttl $K))
Write-Host ""
Write-Host "   redis-cli get  $K   # 值里含 2027 与 上海交通大学" -ForegroundColor Cyan
$v = rcli get $K
Write-Host ("   {0}" -f $v.Substring(0, [Math]::Min(400, $v.Length)))
Write-Host ""
Write-Host "== 第 2 次查询：同一个键命中，无需再查 MySQL ==" -ForegroundColor Cyan
Write-Host ("   redis-cli ttl  $K  =>  {0} 秒（写入后递减，不重新计时）" -f (rcli ttl $K))
