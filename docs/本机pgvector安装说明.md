# 本机 pgvector 安装说明

安装日期：2026-12-01。

## 已完成的安装

- PostgreSQL：18.7，安装目录 `D:\PostgreSQL\18`。
- 现有服务：`postgresql-x64-18`，安装后仍为 Running。
- pgvector：0.8.7，从官方仓库 `v0.8.7` 标签编译。
- 源码提交：`f37c13f68b57d2c3472b2214fbcff699d6d34876`。
- 源码和本机编译产物：项目 `.tools/pgvector-0.8.7/`，该目录已被 Git 忽略。

官方说明：https://github.com/pgvector/pgvector#installation

为现有 Visual Studio Community 2026 补充了以下组件：

- `Microsoft.VisualStudio.Component.VC.Tools.x86.x64`
- `Microsoft.VisualStudio.Component.Windows11SDK.26100`

安装程序最终返回 3010，表示成功但建议重启 Windows。本次 DLL 加载和 SQL 验证已经通过，可在方便时重启系统。

## 编译和安装方法

在 x64 Visual Studio 编译环境中，将 `PGROOT` 指向本机 PostgreSQL 18，执行官方 Makefile：

```cmd
set "PGROOT=D:\PostgreSQL\18"
nmake /F Makefile.win
nmake /F Makefile.win install
```

安装步骤使用 Windows 管理员权限，主要文件为：

- `D:\PostgreSQL\18\lib\vector.dll`
- `D:\PostgreSQL\18\share\extension\vector.control`
- `D:\PostgreSQL\18\share\extension\vector--0.8.7.sql`
- 同目录下官方提供的历史升级 SQL，以及 `include\server\extension\vector` 中的头文件。

已安装 DLL 与本次编译 DLL 的 SHA256 一致：

```text
6C887EACBE251ED61041F300820D109FEBA72FBE2617BC4FB75CE83B5F313ED3
```

## 验证结果

为避免修改现有数据库认证，在项目 `.tools/pgvector-probe-data/` 初始化了一个临时 PostgreSQL 实例，仅监听 `127.0.0.1:55438`。验证结束后已关闭，不注册为 Windows 服务。

该实例仅用于本机临时测试，使用 trust 认证；不要将其作为应用或生产数据库启动。

运行 `database/postgresql/enable-and-verify.sql`，验证通过：

1. `CREATE EXTENSION vector` 成功，版本为 0.8.7。
2. 创建 `vector(3)` 临时列并写入三条向量成功。
3. HNSW 余弦距离索引创建成功。
4. 查询 `[1,0,0]` 的最近邻顺序为 1、3、2，余弦距离分别为 0、约 0.00611625、1。
5. SQL 中的最近邻断言通过。
6. 测试事务回滚，测试表剩余数量为 0。

这是安装功能验证，不代表大规模检索性能或索引召回率验收。

## 在应用目标数据库中启用

扩展文件已经安装到服务端，但扩展需要在每个使用它的数据库中分别启用。本次没有现有 5432 实例的数据库密码，因此尚未在该实例的应用数据库中执行启用操作，也没有创建应用账号或修改认证规则。

在 pgAdmin 中连接现有实例，选择未来用于向量存储的目标数据库，以有权限的账号执行：

```sql
CREATE EXTENSION IF NOT EXISTS vector;

SELECT extname, extversion
FROM pg_extension
WHERE extname = 'vector';
```

也可以在目标数据库直接执行仓库中的 `database/postgresql/enable-and-verify.sql`，同时完成启用和最小验证。脚本会保留扩展，回滚临时测试表和索引。建议用 pgAdmin 自动提交模式或通过 psql 执行，避免工具额外包裹整个文件事务。

后续接入 Java 时，再单独配置 PostgreSQL JDBC 驱动、向量数据源、独立迁移和 Embedding 模型。本次未修改现有 MySQL/H2 数据源与后端依赖。
