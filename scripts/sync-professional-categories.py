"""同步前端专业分类；后端大纲是唯一维护源。用 --check 校验两端一致。"""
import argparse
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--check', action='store_true')
args = parser.parse_args()
source = json.loads((root / 'backend/src/main/resources/catalog/professional-categories.json').read_text(encoding='utf-8'))
contract = json.loads((root / 'contracts/openapi.json').read_text(encoding='utf-8'))
allowed = set(contract['components']['schemas']['Subject']['properties']['discipline']['enum'])
assert {category['key'] for category in source['categories']} == allowed, '专业类别需与接口枚举保持一致'
metadata = {'version': source['version'], 'categories': [
    {key: category[key] for key in ['key', 'label', 'keywords', 'codePrefixes']}
    for category in source['categories']
], 'majorNameRules': source.get('majorNameRules', [])}
content = json.dumps(metadata, ensure_ascii=False, indent=2) + '\n'
destination = root / 'frontend/src/data/professional-categories.json'
if args.check:
    assert json.loads(destination.read_text(encoding='utf-8')) == metadata, '专业类别前后端配置不同步'
else:
    destination.write_text(content, encoding='utf-8')
print('专业类别配置同步通过')
