# -*- coding: utf-8 -*-
"""把 docx 转成 PDF（WPS COM），再把每页渲染成 PNG，并输出每页图片块统计。"""
import os
import shutil
import sys

import pymupdf

DOCX = r'D:\STUDY\UniversityAIUser\deliverables\查询业务Redis调用流程说明（带代码路径与演示截图）.docx'
PDF = r'D:\STUDY\UniversityAIUser\deliverables\preview.pdf'
PNG = r'D:\STUDY\UniversityAIUser\deliverables\preview'


def convert():
    import win32com.client  # noqa: F401  (pywin32 may be absent; fallback below)


if __name__ == '__main__':
    if os.path.isdir(PNG):
        shutil.rmtree(PNG)
    os.makedirs(PNG, exist_ok=True)
    d = pymupdf.open(PDF)
    for i in range(d.page_count):
        page = d[i]
        page.get_pixmap(dpi=90).save(os.path.join(PNG, 'p%02d.png' % (i + 1)))
        imgs = [b for b in page.get_image_info()]
        print('page %2d  images=%d  ' % (i + 1, len(imgs)) + '; '.join('y=%.0f-%.0f' % (b['bbox'][1], b['bbox'][3]) for b in imgs))
    print('pages', d.page_count)
