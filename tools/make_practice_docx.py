# -*- coding: utf-8 -*-
"""由 questions.json 生成交付用 Word：2027 考研练习题集（含答案与解析）。"""
import json
import sys
from collections import Counter, OrderedDict
from pathlib import Path

import pymysql
from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_ALIGN_VERTICAL, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_LINE_SPACING
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "database" / "import" / "practice-2027" / "questions.json"
OUT = ROOT / "2027考研练习题集（含答案解析）.docx"
PROPS = ROOT / "backend" / ".local-data" / "mysql-local.properties"

SUBJECT_TITLES = OrderedDict([
    ("30000000-0000-4000-8000-000000000001", ("第一部分", "数学一")),
    ("30000000-0000-4000-8000-000000000002", ("第二部分", "英语一")),
    ("30000000-0000-4000-8000-000000000003", ("第三部分", "思想政治理论")),
    ("30000000-0000-4000-8000-000000000004", ("第四部分", "计算机学科专业基础（408）")),
])
TREE_IDS = ["math:math1:2027", "english:english:2027", "politics:politics:2027",
            "30000000-0000-4000-8000-000000000004"]
DIFF_CN = {"easy": "易", "medium": "中", "hard": "难"}


def read_props():
    conf = {}
    for line in PROPS.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            conf[k.strip()] = v.strip()
    return conf


def leaf_order(conf):
    """按知识树实际顺序返回 [(knowledgeId, name)]。"""
    conn = pymysql.connect(host=conf["MYSQL_HOST"], port=int(conf["MYSQL_PORT"]),
                           user=conf["MYSQL_USER"], password=conf["MYSQL_PASSWORD"],
                           database=conf["MYSQL_DB"], charset="utf8mb4")
    out = []
    try:
        with conn.cursor() as cur:
            cur.execute("SELECT id, payload FROM knowledge_trees WHERE id IN (%s)"
                        % ",".join(["%s"] * len(TREE_IDS)), TREE_IDS)
            rows = dict(cur.fetchall())
        for tid in TREE_IDS:
            data = json.loads(rows[tid])
            stack = list(reversed(data["nodes"]))
            while stack:
                node = stack.pop()
                if node.get("children"):
                    stack.extend(reversed(node["children"]))
                else:
                    out.append((node["id"], node["name"]))
    finally:
        conn.close()
    return out


def set_run_font(run, size, bold=False, ea="宋体", ascii_font="Times New Roman"):
    run.font.size = Pt(size)
    run.font.bold = bold
    run.font.name = ascii_font
    run.font.color.rgb = RGBColor(0, 0, 0)
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.append(rfonts)
    rfonts.set(qn("w:ascii"), ascii_font)
    rfonts.set(qn("w:hAnsi"), ascii_font)
    rfonts.set(qn("w:eastAsia"), ea)


def style_font(style, size, bold=False, ea="宋体", ascii_font="Times New Roman"):
    style.font.size = Pt(size)
    style.font.bold = bold
    style.font.name = ascii_font
    style.font.color.rgb = RGBColor(0, 0, 0)
    rpr = style.element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.append(rfonts)
    rfonts.set(qn("w:ascii"), ascii_font)
    rfonts.set(qn("w:hAnsi"), ascii_font)
    rfonts.set(qn("w:eastAsia"), ea)


def add_field(paragraph, instr, size=10.5):
    run = paragraph.add_run()
    set_run_font(run, size)
    fld_begin = OxmlElement("w:fldChar")
    fld_begin.set(qn("w:fldCharType"), "begin")
    instr_el = OxmlElement("w:instrText")
    instr_el.set(qn("xml:space"), "preserve")
    instr_el.text = instr
    fld_sep = OxmlElement("w:fldChar")
    fld_sep.set(qn("w:fldCharType"), "separate")
    text_el = OxmlElement("w:t")
    text_el.text = "1"
    fld_end = OxmlElement("w:fldChar")
    fld_end.set(qn("w:fldCharType"), "end")
    for el in (fld_begin, instr_el, fld_sep, text_el, fld_end):
        run._element.append(el)


def set_cell_margins(cell, left=0.19, right=0.19, top=0.08, bottom=0.08):
    tcPr = cell._tc.get_or_add_tcPr()
    mar = OxmlElement("w:tcMar")
    for tag, val in (("top", top), ("left", left), ("bottom", bottom), ("right", right)):
        node = OxmlElement(f"w:{tag}")
        node.set(qn("w:w"), str(int(val * 567)))
        node.set(qn("w:type"), "dxa")
        mar.append(node)
    tcPr.append(mar)


def shade_cell(cell, color):
    tcPr = cell._tc.get_or_add_tcPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), color)
    tcPr.append(shd)


def build():
    doc = Document()
    # 页面：A4，四边 2.5cm
    sec = doc.sections[0]
    sec.page_width, sec.page_height = Cm(21), Cm(29.7)
    for attr in ("top_margin", "bottom_margin", "left_margin", "right_margin"):
        setattr(sec, attr, Cm(2.5))

    # 样式
    normal = doc.styles["Normal"]
    style_font(normal, 12)
    pf = normal.paragraph_format
    pf.line_spacing_rule = WD_LINE_SPACING.ONE_POINT_FIVE
    pf.space_before = Pt(0)
    pf.space_after = Pt(4)
    pf.first_line_indent = Pt(24)
    pf.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY

    title_style = doc.styles["Title"]
    style_font(title_style, 18, bold=True, ea="黑体")
    title_style.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.CENTER
    title_style.paragraph_format.space_after = Pt(12)
    title_style.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE
    title_style.paragraph_format.first_line_indent = Pt(0)

    h1 = doc.styles["Heading 1"]
    style_font(h1, 14, bold=True, ea="黑体")
    h1.paragraph_format.space_before = Pt(10)
    h1.paragraph_format.space_after = Pt(5)
    h1.paragraph_format.first_line_indent = Pt(0)
    h1.paragraph_format.keep_with_next = True
    h1.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE

    h2 = doc.styles["Heading 2"]
    style_font(h2, 12, bold=True, ea="黑体")
    h2.paragraph_format.space_before = Pt(8)
    h2.paragraph_format.space_after = Pt(4)
    h2.paragraph_format.first_line_indent = Pt(0)
    h2.paragraph_format.keep_with_next = True
    h2.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE

    # 页脚页码
    footer_p = sec.footer.paragraphs[0]
    footer_p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    footer_p.paragraph_format.first_line_indent = Pt(0)
    add_field(footer_p, " PAGE ", 10.5)

    data = json.loads(DATA.read_text(encoding="utf-8"))
    questions = data["questions"]
    leaves = leaf_order(read_props())
    leaf_name = dict(leaves)
    order = {kid: i for i, (kid, _) in enumerate(leaves)}

    grouped = OrderedDict()
    for sid in SUBJECT_TITLES:
        sub = [q for q in questions if q["subjectId"] == sid]
        sub.sort(key=lambda q: (order[q["knowledgeId"]], int(q["number"])))
        grouped[sid] = sub
    total = sum(len(v) for v in grouped.values())

    # 标题
    p = doc.add_paragraph("2027 考研练习题集", style="Title")
    sub = doc.add_paragraph()
    sub.alignment = WD_ALIGN_PARAGRAPH.CENTER
    sub.paragraph_format.first_line_indent = Pt(0)
    sub.paragraph_format.space_after = Pt(8)
    set_run_font(sub.add_run(f"数学一 · 英语一 · 思想政治理论 · 408　共 {total} 题（含参考答案与解析）"), 10.5)

    # 编写说明
    doc.add_heading("编写说明", level=1)
    paras = [
        "本练习集为“考研 AI 导学系统”题库的补充材料，覆盖数学一、英语一、思想政治理论、计算机学科专业基础（408）四个科目，"
        f"共 {total} 题，每科均在 150 题以上。全部题目按现有题库的知识点结构挂载，题干、选项、参考答案、解析与难度标注齐全，"
        "可直接作为练习与组卷素材。",
        "题目均为平台自编，非历年真题，与题库中已有的 2024 年真题记录相互独立，入库时应以 2027 年、平台自编来源标记，避免与真题混淆。",
    ]
    for text in paras:
        doc.add_paragraph(text)

    # 分布表
    cap = doc.add_paragraph()
    cap.alignment = WD_ALIGN_PARAGRAPH.LEFT
    cap.paragraph_format.first_line_indent = Pt(0)
    cap.paragraph_format.space_before = Pt(4)
    cap.paragraph_format.space_after = Pt(4)
    cap.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE
    set_run_font(cap.add_run("表 1　各科目题量与难度分布"), 10.5)

    headers = ["科目", "题量", "选择题", "主观题", "易", "中", "难"]
    table = doc.add_table(rows=1, cols=len(headers))
    table.style = "Table Grid"
    table.alignment = WD_TABLE_ALIGNMENT.CENTER
    table.autofit = False
    widths = [Cm(4.2), Cm(2.0), Cm(2.4), Cm(2.2), Cm(1.7), Cm(1.7), Cm(1.7)]

    def fill(cell, text, bold=False, align=WD_ALIGN_PARAGRAPH.CENTER):
        cell.vertical_alignment = WD_ALIGN_VERTICAL.CENTER
        set_cell_margins(cell)
        para = cell.paragraphs[0]
        para.alignment = align
        para.paragraph_format.first_line_indent = Pt(0)
        para.paragraph_format.left_indent = Pt(0)
        para.paragraph_format.right_indent = Pt(0)
        para.paragraph_format.space_after = Pt(3)
        para.paragraph_format.line_spacing_rule = WD_LINE_SPACING.SINGLE
        set_run_font(para.add_run(text), 10.5, bold=bold)

    hdr = table.rows[0]
    trPr = hdr._tr.get_or_add_trPr()
    th = OxmlElement("w:tblHeader")
    trPr.append(th)
    for i, h in enumerate(headers):
        fill(hdr.cells[i], h, bold=True)
        shade_cell(hdr.cells[i], "F2F2F2")

    for sid, label in SUBJECT_TITLES.items():
        sub_qs = grouped[sid]
        kinds = Counter(q["kind"] for q in sub_qs)
        diffs = Counter(q["difficulty"] for q in sub_qs)
        row = table.add_row()
        vals = [label[1], str(len(sub_qs)),
                str(kinds.get("singleChoice", 0) + kinds.get("multipleChoice", 0)),
                str(kinds.get("text", 0) + kinds.get("numeric", 0)),
                str(diffs.get("easy", 0)), str(diffs.get("medium", 0)), str(diffs.get("hard", 0))]
        for i, v in enumerate(vals):
            fill(row.cells[i], v, align=WD_ALIGN_PARAGRAPH.LEFT if i == 0 else WD_ALIGN_PARAGRAPH.CENTER)
    for row in table.rows:
        trPr = row._tr.get_or_add_trPr()
        cant = OxmlElement("w:cantSplit")
        trPr.append(cant)
    for row in table.rows:
        for i, cell in enumerate(row.cells):
            cell.width = widths[i]
    # 表头行与表体同页
    table.rows[0].cells[0].paragraphs[0].paragraph_format.keep_with_next = True

    notes = [
        ("难度口径", "易指单一概念识记或一步判断即可作答；中指需要一次推理、一步计算或对两个概念作辨析；"
                     "难指多知识点联结、需要完整推导，或选项间差异细微、容易误判。难度按题计，不按分值折算。"),
        ("每题结构", "题号后括注难度，其下为题干与四个选项（选择题）或写作要求（主观题），再给出参考答案与解析。"
                     "选择题答案以选项字母给出，主观题给出可参考的范文或要点。"),
        ("知识点挂载", "四科分别对应现有知识树的二级叶子知识点：数学一 13 个、英语一 12 个、思想政治理论 9 个、408 共 12 个，"
                       "各叶子题量均衡，便于按知识点抽取练习或组卷。"),
        ("答案位置", "选择题的正确选项已按题目内容重新排列，答案分布于 A、B、C、D 四个位置，避免集中在一个字母上形成作答规律。"),
    ]
    for label, text in notes:
        para = doc.add_paragraph()
        para.paragraph_format.first_line_indent = Pt(0)
        set_run_font(para.add_run(f"{label}："), 12, bold=True)
        set_run_font(para.add_run(text), 12)

    # 各科目正文
    for sid, (part, name) in SUBJECT_TITLES.items():
        sub_qs = grouped[sid]
        h = doc.add_heading(f"{part}　{name}（{len(sub_qs)} 题）", level=1)
        h.paragraph_format.page_break_before = True

        by_leaf = OrderedDict()
        for q in sub_qs:
            by_leaf.setdefault(q["knowledgeId"], []).append(q)
        for kid, qs in by_leaf.items():
            doc.add_heading(f"{leaf_name.get(kid, kid)}（{len(qs)} 题）", level=2)
            for idx, q in enumerate(qs, 1):
                stem_p = doc.add_paragraph()
                stem_p.alignment = WD_ALIGN_PARAGRAPH.LEFT
                stem_p.paragraph_format.first_line_indent = Pt(0)
                stem_p.paragraph_format.keep_with_next = True
                stem_p.paragraph_format.space_before = Pt(4)
                set_run_font(stem_p.add_run(f"{idx}.（{DIFF_CN[q['difficulty']]}）"), 12, bold=True)
                set_run_font(stem_p.add_run(q["stem"]), 12)

                if q["options"]:
                    opt_p = doc.add_paragraph()
                    opt_p.alignment = WD_ALIGN_PARAGRAPH.LEFT
                    opt_p.paragraph_format.first_line_indent = Pt(0)
                    opt_p.paragraph_format.keep_with_next = True
                    opt_p.paragraph_format.space_after = Pt(2)
                    text = "　　".join(f"{o['id']}. {o['text']}" for o in q["options"])
                    set_run_font(opt_p.add_run(text), 12)

                ans_p = doc.add_paragraph()
                ans_p.alignment = WD_ALIGN_PARAGRAPH.LEFT
                ans_p.paragraph_format.first_line_indent = Pt(0)
                ans_p.paragraph_format.space_after = Pt(10)
                answer = q["answer"]
                if isinstance(answer, list):
                    answer = "、".join(answer)
                set_run_font(ans_p.add_run("答案："), 12, bold=True)
                set_run_font(ans_p.add_run(str(answer)), 12)
                set_run_font(ans_p.add_run("　解析："), 12, bold=True)
                set_run_font(ans_p.add_run(q["explanation"]), 12)

    # 附录
    h = doc.add_heading("附录 A　数据字段与入库说明", level=1)
    h.paragraph_format.page_break_before = True
    doc.add_paragraph(
        "本练习集的机读版本存放于 database/import/practice-2027/questions.json，字段与 database/import/doc-questions.json 一致，"
        "可直接套用 tools/import_doc_questions.py 的 payload 构造逻辑。每题包含 doc、number、subjectId、knowledgeId、kind、stem、"
        "options、answer、difficulty、maxScore、explanation 十一个字段。")
    doc.add_paragraph(
        "字段对应关系如下：kind 取 singleChoice 或 text，与 payload.question.kind 同值；difficulty 取 easy、medium、hard，"
        "与题库现有取值一致；maxScore 选择题为 2 分，应用文写作 10 分，短文写作 15 分。入库时 answer 转为 "
        "payload.correctAnswer，选择题写 optionId，主观题写 content。")
    doc.add_paragraph(
        "需要注意，现有导入脚本将 year 固定为 2024、answerSource 固定为 document-verified、method 固定为“文档题目核对”，"
        "这些取值只适用于真题；本批题目应改为 year 为 2027、origin 为 platform-authored、answerSource 为空或 platform-authored，"
        "method 改为“平台自编练习题”，否则会与 2024 年真题混在同一来源口径下。")
    doc.add_paragraph(
        "题目 ID 由题目内容经 UUID5 稳定生成，同一题目重复导入不会产生副本；导入前的校验应保留知识点存在性检查，"
        "确保 knowledgeId 仍指向对应知识树的二级叶子。")

    doc.save(OUT)
    print("saved", OUT, "total", total)


if __name__ == "__main__":
    build()
