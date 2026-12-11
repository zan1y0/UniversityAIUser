# Nginx 部署

配置来源为 `D:/STUDY/UniversityAIUser/frontend/deploy/nginx.conf`，为学生端与教师端统一入口配置 HTTPS、缓存、API 和 SSE 规则。

完整部署说明：`D:/STUDY/UniversityAIUser/docs/Nginx部署与CDN接入.md`。

Windows 推荐使用 PowerShell 7 从仓库根目录 `deploy/scripts` 生成实际配置，脚本会自动填写当前前端的绝对路径：

```powershell
pwsh -File D:/STUDY/UniversityAIUser/deploy/scripts/configure-nginx.ps1 `
  -NginxHome D:/tools/nginx -FrontendRoot D:/STUDY/UniversityAIUser/frontend `
  -Certificate D:/certs/fullchain.pem -PrivateKey D:/certs/privkey.pem -Build -Start
```

`-FrontendRoot` 省略时默认解析到仓库内 `frontend/`。后端默认 `127.0.0.1:8080`，可用 `-Backend` 修改。端口默认 80/443，可用 `-HttpPort`、`-HttpsPort` 修改。现有进程使用 `-Reload`。脚本先检查证书、构建产物和 Nginx 配置，检查失败不会启动或重载。

`nginx.windows.conf` 是按当前前端路径生成的完整默认示例，证书相对于 Nginx 安装目录放在 `conf/tls/` 中。Docker 模板则要求同网络的 `backend:8080`，不能直接拿来运行本机 Nginx。

同步上游配置时运行：

```powershell
pwsh -File D:/STUDY/UniversityAIUser/deploy/scripts/sync-nginx.ps1 -FrontendRoot D:/STUDY/UniversityAIUser/frontend
```
