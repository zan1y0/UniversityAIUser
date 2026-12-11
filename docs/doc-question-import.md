# 桌面考研资料题目导入与 Flink 推荐验证

> 本文记录的是首批 34 道桌面资料题（2024 真题/模块测）的导入，导入后全库 194 题。后续用户提供的 621 道 2027 练习题集已另行导入，全库现为 815 题；请以 [2027 练习题集导入与推荐验证](practice-2027-import.md) 为准。

本文记录把 `C:\Users\jack\Desktop\考研（四川大学-软件工程专业）` 中的题目导入 MySQL `kaoyan_ai` 的可复现步骤、字段约定、统计口径和回滚方式。所有题目均绑定 `knowledge_trees` 中真实存在的**叶子知识点 ID**，没有新建或编造知识点。

## 1. 题目来源与取舍

| 来源 | 题量 | 处理方式 | 未全部导入的原因 |
|---|---:|---|---|
| 数学/高数基础模块测试题（6）无穷级数 | 10 | 6 道解答题转 `text`，4 道选择转 `singleChoice`；答案人工推导并核对 | 公式型 PDF 文本层错位，逐题按页面图像校对 |
| 英语/【28考研】语法基础测评-试题 | 6 | 6 道无歧义单选 | 填空/翻译无标准答案；Q6/Q7/Q8/Q10 存在歧义，未导入 |
| 408/第2讲 真题样卷解读 | 1 | 双向链表插入题（答案 B） | 其余页是课件，部分题无答案；三元组表题无对应叶子 |
| 政治/一本真题闯天下（2024 单选 1–17） | 17 | 16 道单选 + 1 道多选；答案以解析页“正确答案为 X”为准 | 其余年份为扫描页，未做整本 OCR，避免低置信度批量写入 |
| **合计** | **34** | `singleChoice` 27、`multipleChoice` 1、`text` 6 | |

政治 2024 的题目页为 `p130–p133`，答案/解析页为 `p245–p248`；选择题答案序列为
`A C D D A A B C B B A C B C D D`，第 17 题为多选 `CD`。

## 2. 知识点映射

只使用叶子节点（没有子节点的 `knowledge_trees.nodes[].id`），映射规则如下：

| 科目 | 题号/内容 | 叶子知识点 ID |
|---|---|---|
| 数学 | 无穷级数 Q1–Q10（4 单选 + 6 解答） | `40000000-0000-4000-8000-000000000115`（无穷级数） |
| 英语 | Q1–Q4（时态/主谓一致） | `...224`（主谓一致和时态） |
| 英语 | Q5（非谓语） | `...222`（非谓语动词） |
| 英语 | Q9（从句） | `...223`（从句） |
| 408 | 双向链表插入 | `...412`（链表） |
| 政治 | Q2/Q3/Q17（唯物辩证法） | `...311` |
| 政治 | Q4（政治经济学） | `...313` |
| 政治 | Q5（社会主义改造） | `...321` |
| 政治 | Q1/Q6/Q7/Q8/Q9/Q14/Q15/Q16（新时代） | `...322` |
| 政治 | Q10/Q11（旧民主主义革命） | `...331` |
| 政治 | Q12/Q13（新民主主义革命） | `...332` |

校验规则：题目 `subjectId` 必须等于叶子节点所属 `subjectId`；叶子必须真实存在；不满足时整批回滚，不写入半批数据。

## 3. 数据文件与字段

- 数据：`database/import/doc-questions.json`（`documents` + `questions`）
- 脚本：`tools/import_doc_questions.py`
- 目标表：MySQL `kaoyan_ai.questions`

每条题目写入 `questions.payload`，结构示例：

```json
{
  "question": {
    "id": "稳定 UUID",
    "versionId": "稳定 UUID",
    "subjectId": "40000000-0000-4000-8000-000000000002",
    "knowledgeId": "40000000-0000-4000-8000-000000000115",
    "knowledgeVersion": 1,
    "kind": "singleChoice",
    "stem": "题干",
    "options": [{"id": "A", "text": "选项"}],
    "difficulty": "easy",
    "maxScore": 1,
    "sources": [{"title": "来源 PDF", "page": 1}]
  },
  "correctAnswer": {"kind": "singleChoice", "optionId": "B"},
  "explanation": {
    "kind": "explanation",
    "title": "解析",
    "summary": "结论",
    "steps": ["步骤"],
    "hints": [],
    "method": "推导方法",
    "sources": [],
    "modelVersion": "human-reviewed"
  },
  "year": 2026,
  "origin": "doc-extract"
}
```

题型约定：

- 单选：`kind=singleChoice`，`correctAnswer={kind,optionId}`；答案必须恰好一个选项。
- 多选：`kind=multipleChoice`，`correctAnswer={kind,optionIds:[...]}`；至少两个选项。
- 解答/主观：`kind=text`，`correctAnswer={kind:"text",content:"参考答案"}`。
- 不使用 `numeric` 保存解答题；数值填空必须有唯一数值答案时才使用。

ID 由 `uuid5(固定命名空间, "doc:{文档}:{题号}:question|version")` 生成，重复执行不会新增题目，只会覆盖同一题的 payload。

## 4. 执行命令（Windows PowerShell）

在项目根目录 `D:\STUDY\UniversityAIUser` 执行：

```powershell
# 1) 只校验，不写库
python tools\import_doc_questions.py --dry-run

# 2) 正式写入（幂等）
python tools\import_doc_questions.py
```

数据库连接读取环境变量 `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB`、`MYSQL_USER`、`MYSQL_PASSWORD`，也支持 `.local-data/mysql-local.properties`。

验证：

```powershell
mysql --host=127.0.0.1 --port=3306 --user=root --password=你的密码 `
  --database=kaoyan_ai --default-character-set=utf8mb4 `
  --execute="SELECT COUNT(*) FROM questions; SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question.kind')) kind, COUNT(*) FROM questions GROUP BY kind;"
```

本次执行结果：`questions` 从 160 条增至 **194 条**，其中文档导入 34 条；再次执行仍为 194 条。导入题分布在 **11 个叶子知识点**，覆盖数学、英语、政治、408。完整性校验（叶子存在、科目一致、答案与题型匹配）结果为 `issue_count=0`。

## 5. MySQL 迁移

MySQL 已有 `V24`（教学通知附件），不能再使用同版本号。实时推荐相关表由
`backend/src/main/resources/db/migration/mysql/V25__learning_recommendation.sql` 创建：

- `recommendation_state`：Flink 按“学生 + 科目 + 叶子 + 题型”输出的最新推荐依据。
- `recommendation_batches`：每次推荐投放及曝光/点击/作答追踪。
- `learning_outbox`：与答题同一事务写入、后台补发 Kafka 的事件箱。

已有库升级时，如果本地库缺少仓库中的旧版本脚本，可临时关闭校验（仅本地开发）：

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=mysql" `
  "-Dspring-boot.run.arguments=--server.port=8081 --spring.flyway.validate-on-migrate=false --spring.flyway.ignore-migration-patterns=*:missing"
```

生产环境不应长期关闭 Flyway 校验，应按实际库补齐历史迁移后再开启。

## 6. Flink 推荐验证

前提：Kafka 使用 `docker-compose.learning.yml`（19092），Flink 作业已提交，后端以 `mysql` profile 启动并显式指定：

```powershell
$env:APP_LEARNING_KAFKA_ENABLED='true'
$env:APP_LEARNING_KAFKA_BOOTSTRAP='127.0.0.1:19092'
$env:SPRING_KAFKA_BOOTSTRAP_SERVERS='127.0.0.1:19092'
```

`application-mysql.yml` 已将这两个地址默认设为 `127.0.0.1:19092`。生产者和消费者必须指向同一集群；本次联调中发现，若消费者仍使用默认 `localhost:9092`，事件会写入 19092 的 Kafka，而消费者从 9092 的另一套 Kafka 读取，表现为“答题已保存、推荐一直 pending”。

导入题参与推荐的实测记录（2026-12-06）：

- 学生 `debug.login@example.com` 在英语叶子 `...224` 创建 easy 练习；
- 提交题目 `9099a717-b499-5532-96ef-563f48fc0234`，`attemptId=335e27ac-24c9-4f81-bdd9-d7edcf0657c0`，判定错误；
- Flink 处理后的状态：`level=1`、`targetDifficulty=easy`、理由“刚才这道基础题答错，先看解析再练一道同类基础题”；
- 下一次推荐返回 3 道 easy 题，其中包含导入题（如 `Being unemployed makes one uneasy.` 的谓语动词题），且不包含刚做的原题。

这说明“答题事件 → Kafka → Flink → recommendation_state → 后端从真实题库选题”已经在 MySQL 数据上闭环。

## 7. 回滚

只回滚本次文档导入，不影响原有 160 题：

```sql
DELETE FROM questions
WHERE JSON_UNQUOTE(JSON_EXTRACT(payload, '$.origin')) = 'doc-extract';
```

或按数据文件中的题号/稳定 ID 精确删除。回滚后建议清理仅由这些题产生的练习/推荐记录（开发库可执行）：

```sql
DELETE FROM recommendation_state WHERE owner_id = '9b6f1d2c-3a4e-4f5a-9c7d-1e2f3a4b5c6d';
DELETE FROM recommendation_batches WHERE owner_id = '9b6f1d2c-3a4e-4f5a-9c7d-1e2f3a4b5c6d';
```

`V25` 表结构回滚（确认无业务数据后）：

```sql
DROP TABLE IF EXISTS learning_outbox;
DROP TABLE IF EXISTS recommendation_batches;
DROP TABLE IF EXISTS recommendation_state;
DELETE FROM flyway_schema_history WHERE version = '25';
```

## 8. 未纳入与限制

- 408 课件是“真题样卷解读”，多数页只有题目截图、没有答案；只导入了可核对答案的双向链表题。三元组表题因无“稀疏矩阵”叶子未导入。
- 政治其余年份、数学模块测 5/7、英语词汇讲义为扫描件或题解不完整，未做低置信度批量导入。
- 英语 Q6 为多选但选项边界存在歧义，Q7/Q8/Q10 的句法成分存在多种合理答案，均未导入。
- 导入答案来自人工推导/解析页核对，未调用外部大模型生成；解析字段明确标记 `modelVersion: human-reviewed`。
- 当前只验证了 MySQL 上的单选/多选/解答三种题型与叶子映射；`numeric` 未使用。
