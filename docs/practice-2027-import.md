# 2027 练习题集导入与推荐验证

本文记录把 `database/import/practice-2027/questions.json` 的 621 道题写入 MySQL `kaoyan_ai.questions`，并验证这些题可以进入 Flink 实时推荐链路的实际步骤与结果。

## 1. 数据来源与题量

| 项目 | 数量 |
|---|---:|
| 题目总数 | 621 |
| 数学一 | 156 |
| 英语一 | 156 |
| 思想政治理论 | 153 |
| 408 计算机学科专业基础 | 156 |
| `singleChoice` | 608 |
| `text`（材料分析/计算/证明） | 13 |
| 难度 easy / medium / hard | 214 / 361 / 46 |
| 覆盖叶子知识点 | 46 |
| 空解析 / 非法答案 / 非四选一 | 0 / 0 / 0 |

题目与答案来自 `C:\Users\jack\Desktop\2027考研练习题集（含答案解析）.docx`。导入前已用 python-docx 将文档中的 621 道题与 JSON 逐题比对：题干缺失 0、额外题 0、难度差异 0、答案差异 0。

题号会在不同章节内重置，因此**不能**用 `(文档, 题号)` 作为唯一键。脚本使用每道题的稳定 `_qid` 生成 `question.id`、`question.versionId` 和聚合记录 ID；重复执行是幂等的。

## 2. 写入的字段

每题写入 `questions.payload`：

```json
{
  "question": {
    "id": "稳定 UUID",
    "versionId": "稳定 UUID",
    "subjectId": "30000000-0000-4000-8000-000000000003",
    "knowledgeId": "40000000-0000-4000-8000-000000000311",
    "knowledgeVersion": 1,
    "kind": "singleChoice",
    "stem": "题干",
    "options": [{"id": "A", "text": "选项"}],
    "difficulty": "medium",
    "maxScore": 2,
    "sources": [{"title": "政治 · 2027 练习题集（平台自编）"}]
  },
  "correctAnswer": {"kind": "singleChoice", "optionId": "C"},
  "explanation": {
    "kind": "explanation",
    "title": "政治 · 2027 练习题集（平台自编）：解析",
    "summary": "解析结论",
    "steps": [],
    "hints": [],
    "method": "2027 练习题集配套解析"
  },
  "year": 2027,
  "origin": "platform-authored",
  "batch": "practice-2027",
  "sourceDoc": {"title": "2027考研练习题集（含答案解析）.docx", "number": "32"},
  "answerSource": "platform-authored"
}
```

题型规则：

- 单选：`kind=singleChoice`，`correctAnswer={kind,optionId}`，四个选项。
- 多选：`kind=multipleChoice`，`correctAnswer={kind,optionIds}`；本批 621 题没有多选，不能把单选误标成多选。
- 主观/计算/材料：`kind=text`，`correctAnswer={kind:"text",content}`；本批 13 道。
- 叶子知识点必须存在于 `knowledge_trees`，且 `subjectId` 与叶子所属科目一致；任一不满足，整批不写入。

## 3. 执行导入

在项目根目录 `D:\STUDY\UniversityAIUser`：

```powershell
# 只校验，不写库
python -X utf8 tools\import_practice_2027.py --dry-run

# 正式写入（幂等）
python -X utf8 tools\import_practice_2027.py
```

数据库连接读取环境变量 `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB`、`MYSQL_USER`、`MYSQL_PASSWORD`，也支持 `.local-data/mysql-local.properties`。

本次实际执行结果：

```text
MySQL 127.0.0.1:3306/kaoyan_ai
题目记录：815 -> 815，本次处理 621 条
本次科目/题型：数学 156、英语 143+13 text、政治 153、408 156
覆盖叶子：46
全库题型：singleChoice=795, text=19, multipleChoice=1
```

再次执行仍为 `815 -> 815`，证明重复执行不会新增题目。

## 4. 数据库校验

```powershell
mysql --host=127.0.0.1 --port=3306 --user=root --password=你的密码 `
  --database=kaoyan_ai --default-character-set=utf8mb4 `
  --execute="
    SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'\$.batch')) batch, COUNT(*) total
    FROM questions GROUP BY batch;
    SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'\$.question.kind')) kind, COUNT(*) c
    FROM questions WHERE JSON_UNQUOTE(JSON_EXTRACT(payload,'\$.batch'))='practice-2027'
    GROUP BY kind;
    SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'\$.question.difficulty')) diff, COUNT(*) c
    FROM questions WHERE JSON_UNQUOTE(JSON_EXTRACT(payload,'\$.batch'))='practice-2027'
    GROUP BY diff;
  "
```

实测 `practice-2027` 恰为 621；全库 815 条 = 原有 194 条 + 本次 621 条。原有 194 条中包含 34 条 2024 真题和 160 条旧平台题，均未删除。

## 5. 推荐链路验证

推荐服务按 `subjectId + knowledgeId + kind` 查询，同一叶子、同一题型最多返回 3 道，按题干去重，并排除已做原题。验证脚本：

```powershell
python -X utf8 .local-data\verify_all_leaves.py
```

实测覆盖 46 个叶子形成的 **48 个“叶子 + 题型”分组**（46 个单选分组、2 个 text 分组），每组都返回 3 道题，题干不重复，且没有跨叶子混入；JSON 结果 `failures=[]`。

另用 `.local-data\verify-2027.mjs` 完成一次闭环：

1. 登录 `debug.login@example.com`；
2. 查政治叶子 `...311` 推荐，返回 3 道；
3. `POST /practice/recommendations/{id}/start` 创建会话；
4. `POST /practice/sessions/{id}/attempts` 提交答案，返回 201、判分正确；
5. 推荐组状态由 `ISSUED` 更新为 `ANSWERED`，`answeredQuestionVersionId` 与作答记录一致。

## 6. 本次修复

联调时发现推荐组被作答后提交返回 `409 VERSION_CONFLICT`。原因是 `markRecommendationAnswered` 使用内存中可能过期的 `batch.version` 做乐观锁。已改为从数据库读取当前版本：

```java
int version = db.version("recommendation_batches", recommendationId, user);
```

重新构建后提交返回 201，推荐组状态正常更新。

## 7. 回滚

只回滚本批 621 题，不影响原有 194 题：

```sql
DELETE FROM questions
WHERE JSON_UNQUOTE(JSON_EXTRACT(payload, '$.batch')) = 'practice-2027';
```

回滚前请确认没有需要保留的作答历史。`attempts` 通过 `payload.questionVersionId` 引用题目快照，删除题目后历史记录仍保留题干/答案快照，但无法再从题库重新打开该题；开发库如需彻底清理，可按测试用户删除相关 `attempts`、`wrong_items`、`recommendation_batches`、`recommendation_state`。

本批没有新增表结构；实时推荐表由已存在的 `V25__learning_recommendation.sql` 创建，不需要为本次导入再写迁移。

## 8. 说明

- 这批题是用户提供的“2027 练习题集（含答案解析）”，`origin=platform-authored`，不是 2024 考场原题；2024 真题仍保留 `origin=doc-extract`。
- 新 621 题与旧 160 条平台题有 20 条题干重复，答案/选项可能不同。两条旧题已有作答记录，因此没有覆盖或删除旧题；推荐层按题干去重，保证同一组最多展示一次。
- 408 的四份 PDF 是课件/样卷解读，不是完整题库；本次 621 题以用户提供的 `questions.json` 为准。
