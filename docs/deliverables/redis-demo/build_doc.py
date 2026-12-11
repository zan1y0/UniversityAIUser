# -*- coding: utf-8 -*-
"""在原文基础上插入代码截图与演示截图，生成新的说明文档。"""
import copy
import docx
from docx.shared import Cm, Pt, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH

SRC = r'C:\Users\jack\Desktop\查询业务Redis调用流程说明.docx'
OUT = r'D:\STUDY\UniversityAIUser\deliverables\查询业务Redis调用流程说明（带代码路径与演示截图）.docx'
BASE = r'D:\STUDY\UniversityAIUser\deliverables\redis-demo'
CODE = BASE + r'\code'
UI = BASE + r'\ui'

doc = docx.Document(SRC)
paras = doc.paragraphs


def insert_after(anchor, kind, **kw):
    """在 anchor 段落之后插入一个段落；kind='text' 或 'image'。返回新段落。"""
    p = doc.add_paragraph()
    anchor._p.addnext(p._p)
    if kind == 'text':
        run = p.add_run(kw['text'])
        run.font.size = Pt(kw.get('size', 9))
        if kw.get('bold'):
            run.bold = True
        if kw.get('color'):
            run.font.color.rgb = kw['color']
        p.paragraph_format.space_before = Pt(kw.get('before', 2))
        p.paragraph_format.space_after = Pt(kw.get('after', 2))
    else:
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
        cap = kw.get('caption')
        if cap:
            cr = p.add_run(cap)
            cr.font.size = Pt(kw.get('size', 9.5))
            cr.bold = True
            cr.font.color.rgb = RGBColor(0x1F, 0x3A, 0x5F)
            cr.add_break()
        p.add_run().add_picture(kw['path'], width=Cm(kw.get('width', 16.2)))
        p.paragraph_format.space_before = Pt(6)
        p.paragraph_format.space_after = Pt(2)
    return p


def add_code(anchor, card, caption, path_note):
    block = insert_after(anchor, 'image', path=CODE + '\\code-' + card + '.png', width=16.0,
                         caption=caption, size=9.5)
    return insert_after(block, 'text', text=path_note, size=8, color=RGBColor(0x60, 0x6B, 0x7A))


def add_ui(anchor, name, caption, note, width=16.2):
    block = insert_after(anchor, 'image', path=UI + '\\' + name, width=width,
                         caption=caption, size=9.5)
    insert_after(block, 'text', text=note, size=8, color=RGBColor(0x60, 0x6B, 0x7A))
    return block


# ---- 1 用户点击“查询” ----
a = paras[7]
a = insert_after(a, 'text', text='代码截图（黄色高亮为关键行）：', size=10)
a = add_code(a, '01-form', '图 1  表单提交位置 SchoolProgramSearch.vue L60–L100，高亮 L70',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\components\SchoolProgramSearch.vue')
a = add_code(a, '02-submit', '图 2  submit() → query()：SchoolProgramSearch.vue L18–L50，高亮 L27、L36、L44',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\components\SchoolProgramSearch.vue')

# ---- 2 前端发送请求 ----
a = paras[10]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '03-client', '图 3  请求入口 request()：client.ts L70–L105，高亮 L83',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\api\client.ts')
a = add_code(a, '04-attempt', '图 4  fetch 执行处 attempt()：client.ts L165–L200，高亮 L178',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\api\client.ts')
a = add_code(a, '06-contract', '图 5  契约类型入口 execute()：contract.ts L1–L45，高亮 L21',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\api\contract.ts')

# ---- 3 后端接口接收 ----
a = paras[16]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '07-controller', '图 6  SchoolController.op019()：L55–L95，高亮 L70、L71、L75',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\api\controller\SchoolController.java')

# ---- 4 后端检查参数并分发 ----
a = paras[19]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '08-executor', '图 7  ApiExecutor.execute()：L55–L95，高亮 L69',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\api\contract\ApiExecutor.java')
a = add_code(a, '09-dispatch', '图 8  DomainDispatcher.execute()：L105–L140，高亮 L120、L133',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\service\dispatch\DomainDispatcher.java')
a = add_code(a, '10-catalog', '图 9  CatalogService.execute() 的 op019 分支：L300–L325，高亮 L312、L316',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\service\catalog\CatalogService.java')

# ---- 5 选择查询路径 ----
a = paras[24]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '11-search', '图 10  ProgramSearchService.search()：L42–L70，高亮 L50–L52',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\service\program\ProgramSearchService.java')

# ---- 6 准备总数和当前页 ----
a = paras[27]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '12-repo', '图 11  ProgramQueryRepository.search()：L42–L78，高亮 L50、L58、L69、L70',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\persistence\repository\ProgramQueryRepository.java')
a = add_code(a, '16-mapper', '图 12  ProgramQueryMapper.count()/page()：L60–L100，高亮 L75、L91',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\persistence\mapper\ProgramQueryMapper.java')
a = add_code(a, '17-xml', '图 13  ProgramQueryMapper.xml 的 count/page SQL：L95–L112，高亮 L97、L102、L103、L107',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\resources\mapper\ProgramQueryMapper.xml')

# ---- 7 拦截器先查缓存 ----
a = paras[33]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '13-interceptor', '图 14  QueryCacheInterceptor.intercept()：L67–L101，高亮 L92、L95、L96',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\persistence\mybatis\QueryCacheInterceptor.java')
a = add_code(a, '15-catalog-cache', '图 15  CatalogCache.read()/write()：L195–L238，高亮 L212、L215、L228、L231',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\infrastructure\cache\CatalogCache.java')

# ---- 8 没有缓存时查库 ----
a = paras[39]
a = insert_after(a, 'text', text='未命中时继续执行原 SQL 的关键位置（同一方法的 L67 起，见图 14；下图为写入 Redis 的部分）：', size=10)
a = add_code(a, '18-cache-write', '图 16  CatalogCache.write()：L220–L238，高亮 L228、L231',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\infrastructure\cache\CatalogCache.java（SET 时带 TTL 1800 秒）')

# ---- 9 前端显示表格 ----
a = paras[45]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '05-unwrap', '图 17  unwrapResult()：client.ts L20–L50，高亮 L32',
         r'绝对路径：C:\Users\jack\Desktop\UniversityAIUserPage-main\src\api\client.ts')

# ---- 数据更新后的失效 ----
a = paras[49]
a = insert_after(a, 'text', text='代码截图：', size=10)
a = add_code(a, '14-keys', '图 18  afterCommit() → changed() → invalidateQueries()：L195–L232，高亮 L206、L223',
         r'绝对路径：D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\persistence\mybatis\QueryCacheInterceptor.java；'
         r'D:\STUDY\UniversityAIUser\src\main\java\com\kaoyan\ai\infrastructure\cache\CatalogCache.java（L200 invalidateQueries）')

# ---- 更新最后的核对范围说明 ----
last = paras[55]
for r in list(last.runs):
    r._element.getparent().remove(r._element)
last.add_run(
    '核对范围\n本文依据实际代码解释调用流程，并在 2026 年 12 月 10 日重新运行了 Redis 命中测试（见文末“演示过程”）。'
    'Word 逐页渲染仍受本机缺少 LibreOffice 限制。'
)

# ---- 演示过程 ----
def append_heading(text, level=1):
    p = doc.add_paragraph(style='Heading %d' % level)
    p.add_run(text)
    return p


def append_text(text, size=10.5, bold=False, color=None, before=4, after=4):
    p = doc.add_paragraph()
    run = p.add_run(text)
    run.font.size = Pt(size)
    run.bold = bold
    if color:
        run.font.color.rgb = color
    p.paragraph_format.space_before = Pt(before)
    p.paragraph_format.space_after = Pt(after)
    return p


append_heading('演示过程：真实运行查询并观察 Redis', 1)
append_text(
    '演示环境：后端 D:\\STUDY\\UniversityAIUser 的 kaoyan-ai-server-0.0.1-SNAPSHOT.jar（SPRING_PROFILES_ACTIVE=mysql，端口 8080）；'
    'MySQL 库 kaoyan_ai；Redis 127.0.0.1:6379 DB0；前端 C:\\Users\\jack\\Desktop\\UniversityAIUserPage-main 以 Vite 启动于 5173。'
    '演示账号 debug.login@example.com（STUDENT）。截图顺序即操作顺序。'
)
append_text('演示数据的特别说明：2023–2026 年每年有 5 万多条院校专业记录，2027 年只有 8 条。')
append_text(
    '为了让“第一次查库、第二次命中”的过程看得清楚，演示前先清空 Redis 中 kaoyan:query:v2:* 查询缓存键。'
    '清理只删除可重建的查询缓存，不影响用户、事务等数据。'
)

append_heading('步骤 1 登录系统', 2)
add_ui(doc.paragraphs[-1], '01-login.png', '截图 1  登录页', '地址：http://127.0.0.1:5173/login；账号 debug.login@example.com')
append_heading('步骤 2 进入学习与提升工作台', 2)
add_ui(doc.paragraphs[-1], '02-dashboard.png', '截图 2  登录后的工作台', '登录态由 Cookie + CSRF 维持，后续请求均由前端 client.ts 携带凭证')

append_heading('步骤 3 打开“查询院校专业”页面并填写条件', 2)
p = append_text(
    '在地址后加 ?contract=1 直接进入契约工作区（默认操作即“分页查询院校专业 op019”）。'
    '截图中已填入：招生年份 2027、专业名称 计算机、地区 上海、关键词留空。'
)
add_ui(doc.paragraphs[-1], '03-query-page.png', '截图 3  查询表单（未填写）', '页面模块：智能择校 / 分页查询院校专业 op019')
add_ui(doc.paragraphs[-1], '04-fill-form.png', '截图 4  填写查询条件', '关键词留空 → 后端走“结构化查询”分支（见第 5 节）')

append_heading('步骤 4 第一次点击“查询”：Redis 未命中，查 MySQL 并回填', 2)
append_text(
    '点击“查询”后，浏览器发出的请求是：'
    'GET /api/v1/schools/programs?major=计算机&region=上海&year=2027&page=1（中文参数做了 URL 编码）。'
    '此时 Redis 中没有对应缓存键，后端执行 count + page 两条 SQL，再把结果写进 Redis。'
)
add_ui(doc.paragraphs[-1], '05-result-miss.png', '截图 5  第一次查询结果（来自 MySQL）',
       '结果：上海交通大学 · 计算机科学与技术（2027，招生计划 4 人），数据来源为学校官方招生计划表')

append_heading('步骤 5 在 Redis 中查看刚写入的缓存键', 2)
append_text(
    '在 PowerShell 中直接查看这个命名空间：查询前后键数量从 0 变为 11 个（除本次查询的键外，工作区初始化还会写入筛选选项等键），'
    '本次查询对应的键 TTL 为 1800 秒，值里含 2027、上海交通大学、计算机科学与技术。'
)
add_ui(doc.paragraphs[-1], '07-redis-cli.png', '截图 6  真实终端中的 redis-cli 输出（Python 客户端旁证见下表）',
       '命令：redis-cli --scan --pattern "kaoyan:query:v2:*" / ttl <key> / get <key>；Redis 地址 127.0.0.1:6379，DB0')

append_heading('步骤 6 第二次点击“查询”：Redis 命中，不再查 MySQL', 2)
append_text(
    '条件不变再次点击“查询”。同一个缓存键已存在且未过期，拦截器直接把 JSON 还原成结果返回，DATABASE 的 count/page 不再执行。'
)
add_ui(doc.paragraphs[-1], '06-result-hit.png', '截图 7  第二次查询结果（来自 Redis，内容与截图 5 一致）',
       '页面表现相同，区别只在后端：一次回源数据库，一次读缓存')

append_heading('步骤 7 用时间与键的变化核对缓存行为', 2)
append_text(
    '下面数据来自同一次演示的浏览器计时（performance timing）与 Redis 扫描结果。'
    '注意：本地 MySQL 很快，第二次查询的响应时间只比第一次略短；判断是否命中缓存，键是否存在、TTL 是否递减比耗时更可靠。'
)
tbl = doc.add_table(rows=1, cols=3)
tbl.style = 'Table Grid'
hdr = tbl.rows[0].cells
for i, t in enumerate(['观察项', '第一次查询（未命中）', '第二次查询（命中）']):
    hdr[i].text = t
for row in [
    ('/schools/programs 响应结束耗时', '45.6 ms', '38.5 ms'),
    ('点击到页面出现“查询结果”', '660 ms', '656 ms'),
    ('Redis kaoyan:query:v2:* 键数量', '0 → 11', '仍为 11（键未变）'),
    ('本次查询键的 TTL', '写入 1800 s', '1758 s（递减，未重置）'),
]:
    cells = tbl.add_row().cells
    for i, t in enumerate(row):
        cells[i].text = t

append_text('关于“数据更新后不会一直读到旧结果”：拦截器在事务提交后调用 invalidateQueries 更换 revision，旧键随即失效，见第 8 节末尾的图 18。', size=9.5)
append_text('截图与脚本留档：C:\\Users\\jack\\Desktop\\UniversityAIUserPage-main\\demo-2027-shots.mjs（演示截图）、'
            'C:\\Users\\jack\\Desktop\\UniversityAIUserPage-main\\code-shots.mjs（代码截图）、'
            'D:\\STUDY\\UniversityAIUser\\deliverables\\redis-demo\\demo-log.json（耗时与键数据）。', size=9)

doc.save(OUT)
print('saved', OUT)
print('paragraphs', len(doc.paragraphs), 'images', len(doc.inline_shapes), 'tables', len(doc.tables))
