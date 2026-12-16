"""幂等补充全局搜索及真实详情契约；不连接数据库或 Elasticsearch。"""
import copy
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
path=ROOT/'contracts/openapi.json'
spec=json.loads(path.read_text(encoding='utf-8'))
schemas=spec['components']['schemas']
ref=lambda name:{'$ref':'#/components/schemas/'+name}
string=lambda **kw:{'type':'string',**kw}
obj=lambda props,required=None:{'type':'object','properties':props,'required':list(props) if required is None else required,'additionalProperties':False}
array=lambda item:{'type':'array','items':item}
nullable={'type':['string','null']}
biz=string(enum=['QUESTION','COURSE','ARTICLE','SCHOOL','MAJOR'])
schemas['GlobalSearchInput']=obj({'keyword':string(minLength=1,maxLength=100),'types':array(biz),'pageSize':{'type':'integer','minimum':1,'maximum':100},'cursor':nullable},['keyword'])
schemas['SearchItemDTO']=obj({'id':string(),'bizType':biz,'bizId':string(),'parentId':nullable,'sourceTable':string(enum=['questions','subjects','knowledge_trees','notices','schools','programs']),
    'title':string(),'summary':string(),'tags':array(string()),'highlight':{'type':'object','additionalProperties':array(string())}})
schemas['GlobalSearchPage']=obj({'items':array(ref('SearchItemDTO')),'total':{'type':'integer','minimum':0},'hasMore':{'type':'boolean'},'nextCursor':nullable})
schemas['SearchResourceDetail']=obj({'bizType':biz,'bizId':string(),'parentId':nullable,'data':{'type':'object','additionalProperties':True}})
schemas['SearchRebuildInput']=obj({'confirmation':string(enum=['CREATE_NEW_GLOBAL_INDEX_AND_SWITCH']),'backupReference':string(minLength=1,maxLength=512)})
schemas['ProgramPage']['properties'].update({'hasMore':{'type':'boolean'},'nextCursor':nullable})
program=spec['paths']['/api/v1/schools/programs']['get']
program['parameters']=[p for p in program['parameters'] if p['name']!='cursor']+[{'name':'cursor','in':'query','required':False,'schema':string(minLength=1,maxLength=32768),'description':'PIT + search_after 签名游标；页码参数保留兼容。'}]
csrf={'name':'X-CSRF-Token','in':'header','required':True,'schema':string(minLength=1,maxLength=512)}
def parameter(name,where='path',schema=None,required=True):
    return {'name':name,'in':where,'required':required,'schema':schema or string(minLength=1,maxLength=160)}
def add(opid,method,url,title,data,body=None,parameters=None,admin=False):
    name='Response_'+opid
    schemas[name]=obj({'code':string(const='OK'),'message':string(),'data':data,'traceId':string()})
    op={'operationId':opid,'tags':['S01 全局搜索'],'summary':title,'description':title+'。'+('仅管理员，受 CSRF 和现有角色认证保护。' if admin else '沿用学生学习权限，服务端重新校验公开与发布状态；详情读取真实数据库。'),
        'security':copy.deepcopy(program['security']),'parameters':list(parameters or []),'responses':{'200':{'description':'成功','content':{'application/json':{'schema':ref(name)}}}}}
    if method!='get':op['parameters'].append(copy.deepcopy(csrf))
    if body is not None:op['requestBody']={'required':True,'content':{'application/json':{'schema':body}}}
    spec['paths'].setdefault(url,{})[method]=op
add('globalSearch','post','/api/v1/global-search','全局全文搜索',ref('GlobalSearchPage'),ref('GlobalSearchInput'))
add('globalSearchClose','post','/api/v1/global-search/close','关闭搜索快照',obj({'closed':{'type':'boolean'}}),ref('GlobalSearchInput'))
add('searchQuestionDetail','get','/api/v1/practice/questions/{id}','查看题目详情',ref('SearchResourceDetail'),parameters=[parameter('id')])
add('searchCourseDetail','get','/api/v1/catalog/courses/{source}/{id}','查看课程详情',ref('SearchResourceDetail'),parameters=[parameter('source',schema=string(enum=['subjects','knowledge_trees'])),parameter('id')])
add('searchArticleDetail','get','/api/v1/news/notices/{id}','查看文章详情',ref('SearchResourceDetail'),parameters=[parameter('id')])
add('searchSchoolDetail','get','/api/v1/schools/{id}','查看学校目录详情',ref('SearchResourceDetail'),parameters=[parameter('id'),parameter('page','query',{'type':'integer','minimum':1,'maximum':10000},False)])
add('searchMajorDetail','get','/api/v1/schools/programs/{id}','查看专业详情',ref('SearchResourceDetail'),parameters=[parameter('id'),parameter('parentId','query',string(format='uuid'),False)])
loose={'type':'object','additionalProperties':True}
add('searchAdminStatus','get','/api/v1/admin/search/status','查看索引同步状态',loose,admin=True)
add('searchAdminReplay','post','/api/v1/admin/search/replay/{pipeline}/{id}','重放失败同步事件',obj({'replayed':{'type':'integer'}}),parameters=[parameter('pipeline',schema=string(enum=['global','program'])),parameter('id',schema={'type':'integer','minimum':1})],admin=True)
add('searchAdminReconcile','post','/api/v1/admin/search/reconcile','执行搜索对账',obj({'enqueued':{'type':'integer'}}),admin=True)
add('searchAdminRebuild','post','/api/v1/admin/search/rebuild','创建新全局索引并验证切换',loose,ref('SearchRebuildInput'),admin=True)
if not any(t['name']=='S01 全局搜索' for t in spec['tags']):spec['tags'].append({'name':'S01 全局搜索','description':'独立全局索引、真实详情及运维验收'})
path.write_text(json.dumps(spec,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print('Added global search, five detail APIs, administration and program cursor contract')
