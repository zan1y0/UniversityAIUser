<#
.SYNOPSIS
    给演示学生灌一批真实作答历史，让掌握度融合权重升到可展示水平。

.DESCRIPTION
    走真实接口（建会话 → 取题 → 提交作答），不直接改库。
    默认在数学科目的两个知识点之间交替作答，形成覆盖多个节点的历史序列，
    避免模型输出只覆盖单个知识点时后端标记 partial_model_output。

    正确率通过选项控制：默认 5 题里 4 题选 B（正确）、1 题选 A（错误），
    让掌握度呈现上升趋势，同时保留少量错题使曲线不呆板。

.EXAMPLE
    pwsh -File scripts/seed-demo-history.ps1
    pwsh -File scripts/seed-demo-history.ps1 -Count 60 -Email student@example.test
#>
[CmdletBinding()]
param(
    [int]$Count = 40,
    [string]$ApiBase = 'http://127.0.0.1:8081',
    [string]$Email = 'student@example.test',
    [string]$Password = 'Passw0rd!',
    [string]$SubjectId = '30000000-0000-4000-8000-000000000001',
    [string[]]$KnowledgeIds = @(
        '40000000-0000-4000-8000-000000000001',
        '40000000-0000-4000-8000-000000000005'
    ),
    # 正确答案为 B；每 5 题故意错 1 题
    [string]$CorrectOption = 'B',
    [string]$WrongOption = 'A'
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$csrf = (Invoke-RestMethod -Uri "$ApiBase/api/v1/session/csrf" -WebSession $session -TimeoutSec 10).data
$loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json
$null = Invoke-RestMethod -Uri "$ApiBase/api/v1/auth/login" -Method Post -Body $loginBody `
    -ContentType 'application/json' -Headers @{ $csrf.headerName = $csrf.token } `
    -WebSession $session -TimeoutSec 15
# 登录会重建会话，CSRF 必须重新取
$csrf = (Invoke-RestMethod -Uri "$ApiBase/api/v1/session/csrf" -WebSession $session -TimeoutSec 10).data
Write-Host "登录成功：$Email，准备灌入 $Count 条作答历史" -ForegroundColor Cyan

$ok = 0
$fail = 0
$correctCount = 0

for ($i = 1; $i -le $Count; $i++) {
    $kid = $KnowledgeIds[($i - 1) % $KnowledgeIds.Count]
    $option = if ($i % 5 -eq 0) { $WrongOption } else { $CorrectOption }
    try {
        $sessIdem = [guid]::NewGuid().ToString()
        $sessBody = @{ type = 'daily'; subjectId = $SubjectId; knowledgeId = $kid; difficulty = 'medium' } | ConvertTo-Json
        $practiceSession = Invoke-RestMethod -Uri "$ApiBase/api/v1/practice/sessions" -Method Post `
            -Body $sessBody -ContentType 'application/json' `
            -Headers (@{ $csrf.headerName = $csrf.token } + @{ 'Idempotency-Key' = $sessIdem }) `
            -WebSession $session -TimeoutSec 20

        $question = $practiceSession.data.questions[0]
        if (-not $question) { throw '会话未返回题目' }

        $attemptIdem = [guid]::NewGuid().ToString()
        $attemptBody = @{
            questionVersionId = $question.versionId
            answer            = @{ kind = 'singleChoice'; optionId = $option }
            requestId         = $attemptIdem
        } | ConvertTo-Json -Depth 4
        $attempt = Invoke-RestMethod -Uri "$ApiBase/api/v1/practice/sessions/$($practiceSession.data.id)/attempts" `
            -Method Post -Body $attemptBody -ContentType 'application/json' `
            -Headers (@{ $csrf.headerName = $csrf.token } + @{ 'Idempotency-Key' = $attemptIdem }) `
            -WebSession $session -TimeoutSec 25

        $ok++
        if ($attempt.data.correct) { $correctCount++ }
        if ($i % 10 -eq 0) {
            Write-Host ("  已提交 {0}/{1}，知识点 {2}，当前判定 {3}" -f $i, $Count, $kid.Substring($kid.Length - 4), $(if ($attempt.data.correct) { '正确' } else { '错误' })) -ForegroundColor DarkGray
        }
    } catch {
        $fail++
        Write-Host ("  第 {0} 条失败：{1}" -f $i, $_.Exception.Message) -ForegroundColor Yellow
    }
}

Write-Host ("完成：成功 {0} 条，失败 {1} 条，其中判对 {2} 条（正确率 {3:P0}）" -f `
    $ok, $fail, $correctCount, $(if ($ok -gt 0) { $correctCount / $ok } else { 0 })) -ForegroundColor Green
