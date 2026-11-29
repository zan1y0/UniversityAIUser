# 文件说明：读取前端 OpenAPI JSON 契约，生成 TypeScript 接口类型及运行时 Schema 数据。
from pathlib import Path
import json,re
root=Path(__file__).resolve().parents[1]
spec=json.loads((root/'contracts/openapi.json').read_text(encoding='utf-8'))
schemas=spec['components']['schemas']
def ts(s):
 """将一个 OpenAPI Schema 递归转换为 TypeScript 类型表达式，保留引用、联合类型与必填字段。"""
 if '$ref' in s:return s['$ref'].split('/')[-1]
 if 'const' in s:return json.dumps(s['const'],ensure_ascii=False)
 if 'enum' in s:return ' | '.join(json.dumps(v,ensure_ascii=False) for v in s['enum'])
 if 'oneOf' in s:return ' | '.join('('+ts(x)+')' for x in s['oneOf'])
 if 'anyOf' in s and s.get('type')!='object':return ' | '.join('('+ts(x)+')' for x in s['anyOf'])
 t=s.get('type')
 if isinstance(t,list):return ' | '.join(ts({**s,'type':x}) for x in t)
 if t=='object':
  return '{ '+ '; '.join(json.dumps(k)+('' if k in s.get('required',[]) else '?')+': '+ts(v) for k,v in s.get('properties',{}).items())+' }'
 if t=='array':return '('+ts(s['items'])+')[]'
 return {'string':'string','integer':'number','number':'number','boolean':'boolean','null':'null'}.get(t,'unknown')

def schema_comment(name, schema):
 """从契约说明、模型字段和必填集合生成类型注释，确保重新生成不会丢失模型解释。"""
 text = schema.get('description', '').replace('*/', '* /').replace('\n', ' ')
 if not text:
  text = ('接口统一响应封装，包含状态、提示、追踪标识和业务数据。' if 'data' in schema.get('properties', {})
          else '接口错误响应，包含客户端识别失败所需的状态与说明。' if name.startswith('Error')
          else 'OpenAPI 业务模型，供前端接口请求、响应和状态处理使用。')
 result = ['/**', ' * '+name+'：'+text]
 fields = schema.get('properties', {})
 if fields: result.append(' * 字段：'+'、'.join(fields)+'。')
 required = schema.get('required', [])
 if required: result.append(' * 必填：'+'、'.join(required)+'；其余字段按契约可选，具体可空性见类型。')
 if schema.get('enum'): result.append(' * 可选值：'+'、'.join(str(v) for v in schema['enum'])+'。')
 result.append(' */')
 return result

lines=['/**',' * 文件说明：OpenAPI 自动生成的接口类型及操作定义，供前端请求和响应提供类型约束；由生成脚本维护。',' */','// 从 contracts/openapi.json 生成；禁止手工修改。','export const CONTRACT_VERSION = '+json.dumps(spec['info']['version'])+';']
for n,s in schemas.items():
 lines.extend(schema_comment(n,s))
 lines.append('export type '+n+' = '+ts(s)+';')
ops={}; defs=[]
for path,methods in spec['paths'].items():
 for method,o in methods.items():
  ps=o.get('parameters',[]); pb=o.get('requestBody',{}).get('content',{})
  response=next((r for code,r in o['responses'].items() if code.startswith('2')), {})
  media=response.get('content',{}).get('application/json',{})
  out='undefined'
  if media:
   resp=schemas[media['schema']['$ref'].split('/')[-1]]
   out=ts(resp['properties']['data'])
  elif path.endswith('/events'):out='EventPayload'
  elif any(m.get('schema',{}).get('format')=='binary' for m in response.get('content',{}).values()):out='Blob'
  prop={}
  for where in ['path','query']:
   pars=[p for p in ps if p['in']==where]
   if pars:prop[where]=ts({'type':'object','properties':{p['name']:p['schema'] for p in pars},'required':[p['name'] for p in pars if p['required']]})
  if pb:prop['body']=ts(next(iter(pb.values()))['schema']) if 'multipart/form-data' not in pb else 'FormData'
  inp='{ '+ '; '.join(k+('' if k=='path' or k=='body' or any(p['in']=='query' and p['required'] for p in ps) else '?')+': '+v for k,v in prop.items())+' }'
  defs.append('  /** '+o['summary'].replace('*/','* /')+'；'+method.upper()+' '+path+'。input 为路径、查询及正文参数，output 为解包后的业务数据。 */')
  defs.append(f'  {o["operationId"]}: {{ input: {inp}; output: {out} }};')
  ops[o['operationId']]={'path':path,'method':method.upper(),'title':o['summary'],'tag':o['tags'][0],'description':o['description'],'parameters':ps,'body':next(iter(pb.values()))['schema'] if pb else None,'multipart':'multipart/form-data' in pb,'response':media.get('schema'),'status':int(next(c for c in o['responses'] if c.startswith('2'))),'idempotent':any(p['name']=='Idempotency-Key' for p in ps)}
lines+=['/** 接口操作类型映射：以 operationId 索引请求 input 与响应 output，由统一执行器提供编译期约束。 */','export interface Operations {',*defs,'}']
(root/'src/api/generated.ts').write_text('\n'.join(lines)+'\n',encoding='utf-8')
(root/'src/api/contract-data.json').write_text(json.dumps({'version':spec['info']['version'],'schemas':schemas,'operations':ops},ensure_ascii=False,separators=(',',':')),encoding='utf-8')
print('Generated',len(ops),'typed operations and',len(schemas),'schemas')
