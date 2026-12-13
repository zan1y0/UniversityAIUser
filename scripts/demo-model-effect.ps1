<#
.SYNOPSIS
    模型效果演示自检脚本：一次性确认「服务活着 + 模型能区分对错 + 真实链路实时更新 + 离线指标可引用」。

.DESCRIPTION
    面向答辩现场。分四段输出，任意一段失败都不会中断后续段落（除登录失败会跳过第 3 段）。

    第 1 段 环境自检：模型 8100 / 后端 8081 / 前端 5174 是否在线
    第 2 段 模型元信息：版本号、设备、词表大小、丢弃 ID 比例
    第 3 段 真实链路：登录 → 读掌握度 → 答一题 → 再读掌握度（证明实时更新）
    第 4 段 离线指标：各模型测试集 AUC、校准误差、融合比例

.PARAMETER Mode
    fast  只跑前 3 段（约 10 秒，演示前快速自检）
    full  四段全跑（默认）

.EXAMPLE
    pwsh -File scripts/demo-model-effect.ps1
    pwsh -File scripts/demo-model-effect.ps1 -Mode fast
    pwsh -File scripts/demo-model-effect.ps1 -AnswerOption C   # 演示答错的情况
#>
[CmdletBinding()]
param(
    [ValidateSet('fast', 'full')]
    [string]$Mode = 'full',
    [string]$ModelBase = 'http://127.0.0.1:8100',
    [string]$ApiBase = 'http://127.0.0.1:8081',
    [string]$WebBase = 'http://127.0.0.1:5174',
    [string]$Email = 'student@example.test',
    [string]$Password = 'Passw0rd!',
    # 数学科目、导数这个知识点的 UUID（种子数据固定值）
    [string]$SubjectId = '30000000-0000-4000-8000-000000000001',
    [string]$KnowledgeId = '40000000-0000-4000-8000-000000000001',
    # 正确答案是 B；传 A/C/D 即可演示答错
    [string]$AnswerOption = 'B'
)

$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'

function Write-Section([string]$Title) {
    Write-Host ''
    Write-Host ('=' * 68) -ForegroundColor DarkCyan
    Write-Host "  $Title" -ForegroundColor Cyan
    Write-Host ('=' * 68) -ForegroundColor DarkCyan
}

function Write-Ok([string]$Text) { Write-Host "  [OK]   $Text" -ForegroundColor Green }
function Write-Bad([string]$Text) { Write-Host "  [FAIL] $Text" -ForegroundColor Red }
function Write-Note([string]$Text) { Write-Host "         $Text" -ForegroundColor DarkGray }

function Test-Endpoint([string]$Name, [string]$Url) {
    try {
        $null = Invoke-WebRequest -Uri $Url -TimeoutSec 8 -UseBasicParsing -SkipHttpErrorCheck
        Write-Ok "$Name 在线  $Url"
        return $true
    } catch {
        Write-Bad "$Name 不可达  $Url"
        Write-Note $_.Exception.Message
        return $false
    }
}

# ---------------------------------------------------------------- 第 1 段
Write-Section '第 1 段  环境自检'
$modelUp = Test-Endpoint '模型服务' "$ModelBase/health"
$apiUp = Test-Endpoint '后端服务' "$ApiBase/api/v1/session/csrf"
$webUp = Test-Endpoint '前端页面' "$WebBase/"
if (-not ($modelUp -and $apiUp)) {
    Write-Host ''
    Write-Bad '模型或后端未启动，后续段落跳过。请先按《模型演示主脚本》第 0 步拉起四个服务。'
    exit 1
}

# ---------------------------------------------------------------- 第 2 段
Write-Section '第 2 段  模型元信息（证明加载的是训练出来的权重）'
try {
    $health = Invoke-RestMethod -Uri "$ModelBase/health" -TimeoutSec 8
    $info = Invoke-RestMethod -Uri "$ModelBase/v1/model/info" -TimeoutSec 8
    Write-Host ("  服务版本      : {0}" -f $health.modelVersion)
    Write-Host ("  推理设备      : {0}" -f $health.device)
    Write-Host ("  模型已加载    : {0}" -f $health.modelLoaded)
    Write-Host ("  知识点词表    : {0} 个" -f $info.n_items)
    Write-Host ("  丢弃 ID 比例  : {0}" -f $info.drop_id_p)
    Write-Host ("  权重文件      : {0}" -f (Split-Path $info.ckpt -Leaf))
    Write-Ok '模型元信息读取完成'
} catch {
    Write-Bad ("模型元信息读取失败: " + $_.Exception.Message)
}

# ---------------------------------------------------------------- 第 3 段
Write-Section '第 3 段  真实链路：一次作答前后，掌握度实时变化'
$session = $null
try {
    $session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $csrf = (Invoke-RestMethod -Uri "$ApiBase/api/v1/session/csrf" -WebSession $session -TimeoutSec 10).data
    $loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json
    $null = Invoke-RestMethod -Uri "$ApiBase/api/v1/auth/login" -Method Post -Body $loginBody `
        -ContentType 'application/json' -Headers @{ $csrf.headerName = $csrf.token } `
        -WebSession $session -TimeoutSec 15
    # 登录会重建会话，CSRF 必须重新取
    $csrf = (Invoke-RestMethod -Uri "$ApiBase/api/v1/session/csrf" -WebSession $session -TimeoutSec 10).data
    Write-Ok "登录成功：$Email"
} catch {
    Write-Bad ("登录失败，跳过实时链路演示: " + $_.Exception.Message)
    $session = $null
}

if ($session) {
    $csrfHeaders = @{ $csrf.headerName = $csrf.token }
    $masteryUri = "$ApiBase/api/v1/analytics/mastery-estimates?subjectId=$SubjectId"

    try {
        $before = (Invoke-RestMethod -Uri $masteryUri -WebSession $session -TimeoutSec 20).data.items |
            Where-Object { $_.knowledgeId -eq $KnowledgeId }
        Write-Host ("  答题前：样本 {0} 个，掌握度 {1}，权重 {2}，来源 {3}" -f `
            $before.sampleCount, $before.mastery, $before.weight, $before.source)

        $sessionIdem = [guid]::NewGuid().ToString()
        # 必须建「专题」会话并锁定知识点：每日一练会随机抽到别的知识点，
        # 那样作答加的是另一个知识点的样本，这里读的样本数就不会 +1。
        $sessBody = @{ type = 'special'; subjectId = $SubjectId; knowledgeId = $KnowledgeId; difficulty = 'medium' } | ConvertTo-Json
        $practiceSession = Invoke-RestMethod -Uri "$ApiBase/api/v1/practice/sessions" -Method Post `
            -Body $sessBody -ContentType 'application/json' `
            -Headers ($csrfHeaders + @{ 'Idempotency-Key' = $sessionIdem }) `
            -WebSession $session -TimeoutSec 20
        $question = $practiceSession.data.questions[0]
        Write-Host ("  抽到题目：{0}" -f $question.stem)

        $attemptIdem = [guid]::NewGuid().ToString()
        $attemptBody = @{
            questionVersionId = $question.versionId
            answer            = @{ kind = 'singleChoice'; optionId = $AnswerOption }
            requestId         = $attemptIdem
        } | ConvertTo-Json -Depth 4
        $attempt = Invoke-RestMethod -Uri "$ApiBase/api/v1/practice/sessions/$($practiceSession.data.id)/attempts" `
            -Method Post -Body $attemptBody -ContentType 'application/json' `
            -Headers ($csrfHeaders + @{ 'Idempotency-Key' = $attemptIdem }) `
            -WebSession $session -TimeoutSec 25
        Write-Host ("  作答结果：选择 {0}，判定 {1}，得分 {2}/{3}" -f `
            $AnswerOption, ($(if ($attempt.data.correct) { '正确' } else { '错误' })), $attempt.data.score, $attempt.data.maxScore)

        $after = (Invoke-RestMethod -Uri $masteryUri -WebSession $session -TimeoutSec 20).data.items |
            Where-Object { $_.knowledgeId -eq $KnowledgeId }
        Write-Host ("  答题后：样本 {0} 个，掌握度 {1}，权重 {2}，来源 {3}" -f `
            $after.sampleCount, $after.mastery, $after.weight, $after.source)
        $delta = [double]$after.mastery - [double]$before.mastery
        Write-Host ("  掌握度变化：{0:+0.0000;-0.0000}" -f $delta) -ForegroundColor Yellow
        Write-Note '样本数必须 +1，来源应为 model，说明这次作答已经进入模型推理输入。'
        Write-Note '掌握度是「答完这题之后，再答一题能对的概率」：答对上升、答错下降，方向与本题一致；样本越多单题移动越小。'
    } catch {
        Write-Bad ("实时链路演示失败: " + $_.Exception.Message)
    }
}

if ($Mode -eq 'fast') {
    Write-Host ''
    Write-Host '  已选 fast 模式，跳过区分能力与离线指标。' -ForegroundColor DarkGray
    exit 0
}

# ---------------------------------------------------------------- 第 4 段
Write-Section '第 4 段  模型的区分能力（同一知识点，只改答题对错）'
try {
    $demoUser = '10000000-0000-4000-8000-000000000001'

    function Invoke-MasteryProbe([int]$Count, [int]$Correct) {
        $history = @()
        for ($i = 0; $i -lt $Count; $i++) {
            $history += @{
                knowledgeId = $KnowledgeId
                correct     = $Correct
                questionId  = $KnowledgeId
                durationMs  = 30000
                attemptNo   = ($i + 1)
            }
        }
        $probeBody = @{
            userId     = $demoUser
            subjectId  = $SubjectId
            mode       = 'practice'
            history    = $history
            candidates = @($KnowledgeId)
            topK       = 1
        } | ConvertTo-Json -Depth 5
        return Invoke-RestMethod -Uri "$ModelBase/v1/mastery" -Method Post `
            -Body $probeBody -ContentType 'application/json' -TimeoutSec 20
    }

    foreach ($n in 3, 10) {
        $okRes = Invoke-MasteryProbe -Count $n -Correct 1
        $noRes = Invoke-MasteryProbe -Count $n -Correct 0
        $okItem = $okRes.knowledgeMastery[0]
        $noItem = $noRes.knowledgeMastery[0]
        Write-Host ("  {0,2} 次全对 → 掌握度 {1:N4}  来源 {2,-5} 延迟 {3,5} ms" -f $n, $okItem.mastery, $okItem.source, $okRes.latencyMs)
        Write-Host ("  {0,2} 次全错 → 掌握度 {1:N4}  来源 {2,-5} 延迟 {3,5} ms" -f $n, $noItem.mastery, $noItem.source, $noRes.latencyMs)
    }
    Write-Note '同一知识点、同样作答次数，只有对错不同，掌握度应明显分开。'
    Write-Note '样本少于 10 时融合权重不足，来源为 rule（规则兜底）；样本够多才切到 model。'
} catch {
    Write-Bad ("区分能力演示失败: " + $_.Exception.Message)
}

# ---------------------------------------------------------------- 第 5 段
Write-Section '第 5 段  离线指标（训练效果的量化证据）'
$metricsDir = Join-Path $PSScriptRoot '..\model-training\outputs\metrics'
if (-not (Test-Path $metricsDir)) {
    Write-Bad "找不到指标目录：$metricsDir"
    Write-Note '该目录被 .gitignore 排除，只存在于训练机上。'
    exit 0
}

function Get-Auc([string]$File) {
    $path = Join-Path $metricsDir $File
    if (-not (Test-Path $path)) { return $null }
    $j = Get-Content $path -Raw | ConvertFrom-Json
    # 基线模型：test.overall.auc；校准文件：test.auc_after；神经网络：5 个随机种子的 mean_auc
    if ($j.test.overall.auc) { return [double]$j.test.overall.auc }
    if ($j.test.auc_after) { return [double]$j.test.auc_after }
    if ($j.test.auc) { return [double]$j.test.auc }
    if ($j.mean_auc) { return [double]$j.mean_auc }
    return $null
}

$rows = @(
    @{ Name = 'B0 规则基线（历史正确率）'; File = 'b0_b.json' },
    @{ Name = 'B1 逻辑回归（8 维特征）'; File = 'b1_b.json' },
    @{ Name = 'DKT 深度知识追踪'; File = 'dkt_b.json' },
    @{ Name = 'GKT 图知识追踪'; File = 'gkt_b.json' },
    @{ Name = 'SAKT 自注意力知识追踪'; File = 'sakt_b.json' },
    @{ Name = 'AKT 注意力知识追踪'; File = 'akt_b.json' },
    @{ Name = 'DKT 无 ID 版（当前上线）'; File = 'dkt_noid100_b.json' }
)

Write-Host '  模型                                 测试集 AUC' -ForegroundColor DarkGray
Write-Host '  ------------------------------------ ---------' -ForegroundColor DarkGray
foreach ($row in $rows) {
    $auc = Get-Auc $row.File
    if ($null -ne $auc) {
        Write-Host ("  {0,-36} {1:N4}" -f $row.Name, $auc)
    } else {
        Write-Host ("  {0,-36} 缺失" -f $row.Name) -ForegroundColor DarkYellow
    }
}

$calibPath = Join-Path $metricsDir 'calib_dkt_b_noid100.json'
if (Test-Path $calibPath) {
    $calib = Get-Content $calibPath -Raw | ConvertFrom-Json
    Write-Host ''
    Write-Host ("  校准温度 T               : {0}" -f $calib.temperature)
    Write-Host ("  校准后 ECE              : {0}" -f $calib.test.ece_after)
    Write-Host ("  校准后 Brier            : {0}" -f $calib.test.brier_after)
    Write-Host ("  融合后 AUC              : {0}" -f $calib.fusion.auc_fused)
    Write-Host ("  融合来源分布（model/blend/rule/null）: {0} / {1} / {2} / {3}" -f `
        $calib.fusion.sources.model, $calib.fusion.sources.blend, `
        $calib.fusion.sources.rule, $calib.fusion.sources.null)
    Write-Host ("  高置信 50% 覆盖率 AUC   : {0}" -f $calib.selective.'50%'.auc)
}

$recoPath = Join-Path $metricsDir 'reco_b.json'
if (Test-Path $recoPath) {
    $reco = Get-Content $recoPath -Raw | ConvertFrom-Json
    Write-Host ''
    Write-Host '  推荐策略对比（4 万步模拟，mean_gain 越大越好）' -ForegroundColor DarkGray
    Write-Host ("  随机      : {0}" -f $reco.policies.random.mean_gain)
    Write-Host ("  贪心      : {0}" -f $reco.policies.greedy.mean_gain)
    Write-Host ("  LinUCB    : {0}（alpha=0.3 时 {1}）" -f $reco.policies.linucb.mean_gain, $reco.policies.'linucb_a0.3'.mean_gain)
}

Write-Host ''
Write-Ok '自检结束。各段都正常即可上台演示。'
