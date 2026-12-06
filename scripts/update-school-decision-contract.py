"""在现有契约上增加可解释择校能力；不修改其他业务模块。"""
from pathlib import Path
import copy
import json

ROOT = Path(__file__).resolve().parents[1]


def update(spec):
    schemas = spec['components']['schemas']
    def ref(name): return {'$ref': '#/components/schemas/' + name}
    def text(maximum=4000): return {'type': 'string', 'minLength': 1, 'maxLength': maximum}
    def number(low, high): return {'type': 'number', 'minimum': low, 'maximum': high}
    def nullable(schema): return {'anyOf': [schema, {'type': 'null'}]}
    def obj(properties, required=None): return {'type': 'object', 'properties': properties, 'required': list(properties) if required is None else required, 'additionalProperties': False}
    def array(items, maximum=10000): return {'type': 'array', 'items': items, 'maxItems': maximum}
    year = {'type': 'integer', 'minimum': 2000, 'maximum': 2100}
    integer = {'type': 'integer', 'minimum': 0, 'maximum': 1000000}
    optional = {
        'studyMode': {'type': 'string', 'enum': ['全日制', '非全日制']},
        'mathExam': {'type': 'string', 'enum': ['any', 'math1', 'math2', 'math3']},
        'scoreScale': {'type': 'integer', 'enum': [300, 500]},
        'page': {'type': 'integer', 'minimum': 1, 'maximum': 10000},
        'pageSize': {'type': 'integer', 'minimum': 1, 'maximum': 100},
    }
    schemas['RecommendationInput']['properties'].update(optional)
    schemas['RecommendationInput']['properties']['targetMajor'] = text(100)
    schemas['RecommendationInput']['properties']['targetMajor']['description'] = '可选完整招生专业名称或4/6位专业代码；明确指定时允许跨专业推荐，并提示核实报考资格。'
    schemas['ComparisonInput']['properties'].update({k: copy.deepcopy(schemas['RecommendationInput']['properties'][k]) for k in ['undergraduateMajor', 'estimatedScore', 'difficulty', 'scoreScale']})
    schemas['RecommendationFactor'] = obj({'name': text(100), 'score': nullable(number(0, 100)), 'weight': number(0, 100)})
    schemas['ProgramRecommendation']['properties'].update({
        'examSubjects': nullable(text()), 'degreeType': nullable(text(100)),
        'scoreScale': nullable({'type': 'integer', 'enum': [300, 500]}),
        'scoreVolatility': nullable(number(0, 500)), 'scoreChange': nullable(number(-500, 500)),
        'enrollmentChange': nullable({'type': 'integer', 'minimum': -100000, 'maximum': 100000}),
        'enrollmentBasis': nullable(text()),
        'dataQuality': {'type': 'string', 'enum': ['sufficient', 'limited']},
        'factors': array(ref('RecommendationFactor'), 4), 'missingFields': array(text(100), 20),
    })
    schemas['ProgramRecommendation']['properties']['matchScore']['description'] = '可解释的规则排序分，不是录取概率。专业30%、分差偏好40%、历史完整度20%、波动稳定度10%；缺少稳定度时按可用权重归一，缺预估分/参考线则为null。'
    schemas['ProgramRecommendations']['properties'].update({
        'page': optional['page'], 'pageSize': optional['pageSize'], 'total': integer, 'year': year,
        'message': text(), 'tierCounts': obj({key: integer for key in ['reach', 'match', 'safety', 'highRisk', 'pending']}),
    })
    schemas['ProgramFacts']['properties']['analysis'] = ref('ProgramRecommendation')
    schemas['SchoolOptions'] = obj({'years': array(year, 101), 'selectedYear': nullable(year),
        'regions': array(text(100)), 'majors': array(text(100)), 'total': integer})
    schemas['ResponseSchoolOptions'] = copy.deepcopy(schemas['Response020'])
    schemas['ResponseSchoolOptions']['properties']['data'] = ref('SchoolOptions')
    operation = copy.deepcopy(spec['paths']['/api/v1/schools/programs']['get'])
    operation.update(operationId='schoolOptions', summary='获取可用择校年份和筛选项', description='从当前公开院校库读取真实可选年份、地区和专业；未指定年份时返回最新已收录年份。')
    operation['parameters'] = [{'name': 'year', 'in': 'query', 'required': False, 'schema': year}]
    operation['responses']['200']['content']['application/json'] = {'schema': ref('ResponseSchoolOptions'), 'example': {
        'code': 'OK', 'message': '查询成功', 'data': {'years': [2026], 'selectedYear': 2026, 'regions': ['江苏'], 'majors': ['计算机技术'], 'total': 1}, 'traceId': 'example'}}
    spec['paths']['/api/v1/schools/options'] = {'get': operation}
    spec['paths']['/api/v1/schools/recommendations']['post']['description'] = '专业和地区匹配，支持学习方式、数学科目及总分制筛选；按可比复试线分档，再按专业匹配、分差偏好、历史完整度及波动排序，分页返回解释、风险、缺项和来源，不输出录取概率。'
    spec['paths']['/api/v1/schools/comparisons']['post']['description'] = '对比同一招生年份的2至4个专业，返回目录指标与同口径历史分析。可选本科专业、预估分和梯度偏好用于解释分差；不生成录取概率。'
    spec['info']['version'] = '1.8.0-school-decisions'
    return spec


if __name__ == '__main__':
    path = ROOT / 'contracts/openapi.json'
    path.write_text(json.dumps(update(json.loads(path.read_text(encoding='utf-8'))), ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
