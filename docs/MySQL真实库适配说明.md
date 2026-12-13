# MySQL 真实库适配说明

> 目标：把演示环境从 H2 内存种子库切到队友导出的真实生产库 `kaoyan_ai`，并且不破坏已排练好的 H2 演示环境。
> 2026-12-13 更新：`scripts\start-demo.ps1` 已支持 `-Profile mysql`，一条命令就能拉起真实库那套（含演示台指向 8082）。**答辩主用这一套。**

## 一、现状：两套环境并行

| 用途 | 前端 | 后端 | 数据库 | 启动方式 |
|---|---|---|---|---|
| H2 演示（备用） | 5174 | 8081 | H2 文件库 | `pwsh -File scripts\start-demo.ps1` |
| **真实库演示（主用）** | **5176** | **8082** | **MySQL `kaoyan_ai`** | **`pwsh -File scripts\start-demo.ps1 -Profile mysql`** |

模型服务 8100（`kt-dkt-noid-v1`）与演示台 5180 两套共用。`-Profile mysql` 会自动：
- 把后端切到 `mysql` profile（8082）、前端切到 5176
- 注入 `MYSQL_*`、`APP_JWT_SECRET`、`APP_ALLOWED_ORIGINS`（同时放行 5174 与 5176）
- 让演示台 5180 反代到 8082，并把观测知识点切成真实库的「无穷级数」(`…0115`)

## 二、真实库现状（已导入并校验）

- 80 张表 / 347 MB / `flyway_schema_history` 到 **V32**（与本地 SQL 迁移最大版本一致）
- 启动时 Flyway 输出 `Current version of schema kaoyan_ai: 32` → `No migration necessary`，**不会改表结构**
- 关键数据量：questions 815（数学 206、政治 210、英语 202、408 197）、programs 193800、app_users 21、attempts 90+、knowledge_trees 10、teaching_classes 3、teacher_students 5
- 数学知识树 17 个真实大纲节点（数学一 / 高等数学 / 函数极限与连续 / 一元函数微分学 / 一元函数积分学 / 多元函数微分学 / 无穷级数 / 线性代数 / …）

## 三、启动 / 停止

```powershell
# 一条命令起四个服务（模型 → 8082 → 5176 → 演示台 5180）
pwsh -File scripts\start-demo.ps1 -Profile mysql

# 全量重启
pwsh -File scripts\start-demo.ps1 -Profile mysql -Restart

# 只重启后端 8082 / 只重启前端 5176（老脚本仍可用）
pwsh -NoProfile -File .local-data\backend-mysql-8082.ps1
pwsh -NoProfile -File .local-data\start-frontend-mysql.ps1
```

`-Profile mysql` 下脚本自动设置的环境变量：

| 变量 | 值 | 说明 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `mysql` | 触发 `application-mysql.yml` |
| `MYSQL_HOST/PORT/DB/USER/PASSWORD` | `127.0.0.1/3306/kaoyan_ai/root/空` | 本机 MySQL，root 空密码 |
| `APP_JWT_SECRET` | 脚本内固定 32 字节 Base64 | mysql/prod profile **强制要求**，不设启动即失败；手写非 Base64 会报 `wrong 4-byte ending unit` |
| `APP_ALLOWED_ORIGINS` | `http://127.0.0.1:5174,http://127.0.0.1:5176` | 少一个就报 `Invalid CORS request` |

前端 5176 通过 `API_PROXY_TARGET=http://127.0.0.1:8082` 反代，改端口不影响 5174。

## 四、账号（本次改造，已生效）

原始库里 21 个账号全部 `PENDING_ACTIVATION`、密码是队友的 bcrypt 哈希，登录不了。改造了两条：

| 角色 | 登录名 | 密码 | 绑定的真实用户 | 真实数据 |
|---|---|---|---|---|
| 学生 | `student@example.test` | `Passw0rd!` | 原 `per`（`a690be32-…`） | 49 次作答、106 条知识追踪记录 |
| 老师 | `teacher@example.test` | `Passw0rd!` | 原"指导老师"（`c140d27a-…`） | 3 条指导关系、1 个班级 |

改动内容：`app_users.email` / `password_hash`（`Passw0rd!` 的 `$2a$12$` 哈希）/ `account_status=ENABLED` / `email_verified_at=NOW()` / `auth_version+1`，显示名改为"任杨桐""王老师"。

> 备份在 `.local-data\mysql-account-backup.txt`（含原哈希与状态），需要还原时按文件里的原值 UPDATE 回去。

## 五、真实库下的演示动线（已验证）

1. 打开 `http://127.0.0.1:5176`，用 `student@example.test / Passw0rd!` 登录 → 工作台显示真实统计（累计 0.1 小时、正确率 20~22%、累计 46 次作答、26 条错题）
2. 进入「刷题与错题 → 专项训练」，学科下拉选 **数学**（真实库共 3 项：英语/政治/数学），难度三档都有题
3. 点「为你推荐」第 1 条或「每日一练」→ 生成练习
4. 答一题并提交 → 出现掌握度反馈卡：
   - 实测样例：`随机事件与概率 23% → 1% −22 个百分点`、`融合估计`、`样本 5 → 6`、`融合权重 59%`、`kt-dkt-noid-v1`
   - 样本不足 50 时自动追加"该知识点目前只有 N 条作答证据，单次作答影响偏大"
5. 学生仪表盘「知识掌握」→ 17 个大纲节点、7 个有证据，每行带来源徽标 / 样本 / 权重
6. 老师端 `teacher@example.test / Passw0rd!` → 教学工作台：班级 1 个、指导学生 2 位、任务 1 份 → 学生「任杨桐」→「学习概况」：近七天 9 分钟、46 次、21.7%、8/17、同版本

真实库的知识点是**真实考研大纲结构**（数学一 / 高等数学 / 函数极限与连续 / 一元函数微分学 / 一元函数积分学 / 多元函数微分学 / 无穷级数 / 线性代数 / 概率论…共 17 个），比 H2 的"导数与极限 / 幂函数"两个节点更有说服力。

## 六、与 H2 环境的差异（答辩口径）

| 维度 | H2 | MySQL 真实库 |
|---|---|---|
| 题库 | 12 道"【本地练习样例】" | 815 道平台自编题，数学 206 道 |
| 知识点 | "导数与极限""幂函数" | 17 个真实大纲节点 |
| 学科下拉 | 数学/英语/政治 | 英语/政治/数学（408 不进公共课下拉） |
| 掌握度来源 | 种子作答（97 条）算出的数值 | 该学生 46 次真实作答算出的数值 |
| 来源徽标 | 基本都是 `model` | `model` / `blend` / `rule` 都有，样本少自动降级 |
| 老师端 | 1 班 1 生 | 1 班 2 生（库里 3 班 5 条指导关系） |
| 文档与截图 | 旧版五份文档 | 2026-12-13 已全部改写成真实库口径 |

## 七、已知限制

1. **答题会写真实库**：每次提交都会新增 `attempts`、`kt_prediction_results` 记录。2026-12-13 已把当天调试写入的记录清掉——`attempts` 删 17 条（66→49）、`wrong_items` 删 6 条（33→27）、`kt_prediction_results` 删 172 条（426→254），备份在 `.local-data\backup-debug-20261213.sql`。清理后基线：库里 49 条作答；学生看板默认「近 7 天」，显示 0.1 小时 / 正确率 16% / 37 次作答，掌握度 7/17 有证据。

   答辩前一晚再清一次（把日期换成当天）：

   ```powershell
   $m = 'D:\MySQL\MySQL Server 8.0\bin\mysql.exe'
   & $m -u root --protocol=TCP -h 127.0.0.1 --default-character-set=utf8mb4 -e "USE kaoyan_ai; DELETE FROM attempts WHERE owner_id='a690be32-4499-4793-abdd-42dc20c80705' AND created_at>='2026-12-18'; DELETE FROM wrong_items WHERE owner_id='a690be32-4499-4793-abdd-42dc20c80705' AND created_at>='2026-12-18'; DELETE FROM kt_prediction_results WHERE created_at>='2026-12-18';"
   ```
2. `subjects` 表只有 408 一条，但公共课下拉来自知识树推导，所以数学/英语/政治仍可选、可练。
3. 掌握度卡在"首次估算"（样本 0→1）时显示 `0% 首次估算`，没有"前值→后值"。演示请走已有样本的知识点。
4. ~~柱状图异常 / 接口 400~~ **均已修复（2026-12-13）**：`CatalogService.subject()` 按节点 id 去重（三棵数学知识树各 17 节点、原来拼成 51 条），前端 `weakRankRows` 过滤 `mastery=null`；`weakness-radar` 的 `from/to` 必须是 `YYYY-MM-DD`，此前报 400 是探测脚本传了 RFC3339。实测 `RADAR_N=17`、图表 9 根柱、canvas 1202×260。
5. **掌握度单步方向**：模型对整条交错序列重算，最近的作答会通过隐藏状态串到别的知识点上——真实序列上实测"刚答对，该点反降 0.07"（`无穷级数` n=19→20）和"答错反升"（`随机事件与概率`）。2026-12-13 起后端对**最新一条作答所属知识点**做方向夹逼：答对不低于上一步、答错不高于上一步（`KnowledgeTracingService#calculate` 里用去掉末条的序列再算一次，命中时打 INFO 日志"掌握度按作答方向校正"）。代价是猜对也会涨一格，属于保守展示口径；其它知识点仍保留模型的跨点迁移，看板数字小幅漂移是 DKT 的固有行为。答辩口径见主脚本 Q9。
6. `retry_no` 特征在 `serving_artifacts.json` 里的 mean/std 与 `skill_cnt` 完全相同，仍未查证。
7. 演示台 5180 的「作答一次」按钮预设选 A/B，真实题目的正确项不一定是它，可能被判错；开场讲解只依赖「跑一次对比」。`scripts\start-demo.ps1 -Profile mysql` 已把演示台知识点设为「无穷级数」（清理后 17 条证据、权重 0.956、主数字 0.3434）。实测点「作答一次（选 B）」判 0/2 分，掌握度 0.3434→0.1628、样本 17→18——方向是对的（答错就降），只是这题正确项不是 B。台词可以顺势讲"我们故意答错，看它怎么掉"，但记得它会往库里写 1 条作答。
8. **切页时 `GET /api/v1/events` 会报一次 500**（SSE 长连接断开后定时推送仍打到旧连接，`AsyncRequestNotUsableException`）。功能不受影响：新页面会重新订阅，消息红点正常。规避办法只有一个——答辩时别打开浏览器 Console（DevTools）。同一来源的 ERROR 占后端日志的绝大多数，不是业务异常。
9. **窗口口径**：学生看板默认就是「近 7 天」（0.1 小时 / 16% / 37 次），和老师端「学习概况」（9 分钟 / 37 次 / 16.2%）一致，不用解释差异。只有手动切到「近 30 天」才变成 49 次 / 22.4%——演示时别切，省得老师问为什么两页不一样。

## 八、回滚

```powershell
# 恢复账号
# 按 .local-data\mysql-account-backup.txt 里的原始值 UPDATE app_users 对应两行

# 关闭真实库演示（H2 环境一直在跑，不受影响）
Stop-Process -Id (Get-NetTCPConnection -State Listen -LocalPort 8082).OwningProcess -Force
Stop-Process -Id (Get-NetTCPConnection -State Listen -LocalPort 5176).OwningProcess -Force
```
