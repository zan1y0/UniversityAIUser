"""向主契约补充我的消息接口；随后运行 sync-contract.py 同步所有契约副本。"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
path = ROOT / 'contracts/openapi.json'
spec = json.loads(path.read_text(encoding='utf-8'))
schemas = spec['components']['schemas']
ref = lambda name: {'$ref': '#/components/schemas/' + name}
string = lambda **kwargs: {'type': 'string', **kwargs}
integer = {'type': 'integer', 'minimum': 0}
uuid = string(format='uuid')
boolean = {'type': 'boolean'}
def obj(properties, required=None):
    return {'type': 'object', 'properties': properties, 'required': list(properties) if required is None else required, 'additionalProperties': False}
def array(name): return {'type': 'array', 'items': ref(name)}
def items(name): return obj({'items': array(name)})

schemas.update({
    'MsgPerson': obj({'id': uuid, 'displayName': string()}),
    'MsgSearchPerson': obj({'id': uuid, 'displayName': string(), 'friend': boolean}),
    'MsgFriendRequest': obj({'id': uuid, 'senderId': uuid, 'recipientId': uuid, 'displayName': string(), 'greeting': string(maxLength=200), 'status': string(enum=['pending', 'accepted', 'rejected']), 'updatedAt': string(format='date-time')}),
    'MsgChat': obj({'id': integer, 'senderId': uuid, 'recipientId': uuid, 'clientId': uuid, 'content': string(maxLength=2000), 'createdAt': string(format='date-time')}),
    'MsgConversation': obj({'id': uuid, 'displayName': string(), 'content': string(), 'createdAt': string(format='date-time'), 'lastId': integer, 'unread': integer}),
    'MsgNotice': obj({'id': integer, 'actorId': uuid, 'actorName': string(), 'taskId': uuid, 'kind': string(enum=['task.assigned', 'task.submitted', 'task.graded', 'task.completed', 'task.cancelled']), 'title': string(), 'content': string(), 'createdAt': string(format='date-time'), 'read': boolean}),
    'MsgOverview': obj({'unreadChats': integer, 'unreadNotices': integer, 'pendingRequests': integer, 'revision': string()}),
    'MsgHistory': obj({'items': array('MsgChat'), 'hasMore': boolean, 'friend': boolean, 'peerReadId': integer}),
    'MsgNoticePage': obj({'items': array('MsgNotice'), 'hasMore': boolean}),
    'MsgApplyInput': obj({'userId': uuid, 'greeting': string(maxLength=200)}, ['userId']),
    'MsgRespondInput': obj({'accept': boolean}),
    'MsgSendInput': obj({'clientId': uuid, 'content': string(minLength=1, maxLength=2000)}),
    'MsgReadInput': obj({'lastReadId': {'type': 'integer', 'minimum': 1, 'maximum': 9007199254740991}}),
})
page = [
    {'name': 'before', 'in': 'query', 'required': False, 'schema': {'type': 'integer', 'minimum': 1, 'maximum': 9007199254740991}},
    {'name': 'limit', 'in': 'query', 'required': False, 'schema': {'type': 'integer', 'minimum': 1, 'maximum': 100, 'default': 30}},
]
operations = [
    ('msg001', 'get', '/overview', '未读数与消息状态摘要', ref('MsgOverview'), None, []),
    ('msg002', 'get', '/users', '按完整邮箱或用户 ID 查找好友', items('MsgSearchPerson'), None, [{'name': 'q', 'in': 'query', 'required': True, 'schema': string(minLength=3, maxLength=254)}]),
    ('msg003', 'get', '/friends', '查看通讯录', items('MsgPerson'), None, []),
    ('msg004', 'delete', '/friends/{id}', '删除好友并清空聊天记录', obj({'id': uuid}), None, []),
    ('msg005', 'get', '/requests', '查看收发好友申请', items('MsgFriendRequest'), None, []),
    ('msg006', 'post', '/requests', '发送好友验证申请', obj({'id': uuid}), ref('MsgApplyInput'), []),
    ('msg007', 'post', '/requests/{id}/respond', '接受或拒绝好友申请', obj({'id': uuid}), ref('MsgRespondInput'), []),
    ('msg008', 'get', '/conversations', '查看最近会话及未读数', items('MsgConversation'), None, []),
    ('msg009', 'get', '/chats/{id}', '分页读取私聊历史', ref('MsgHistory'), None, page),
    ('msg010', 'post', '/chats/{id}', '向好友发送文字消息', ref('MsgChat'), ref('MsgSendInput'), []),
    ('msg011', 'post', '/chats/{id}/read', '更新会话阅读位置', obj({'lastReadId': integer}), ref('MsgReadInput'), []),
    ('msg012', 'get', '/notices', '分页查看教学通知', ref('MsgNoticePage'), None, page),
    ('msg013', 'post', '/notices/{id}/read', '阅读本人的教学通知', obj({'id': integer}), None, []),
    ('msg014', 'post', '/notices/read-all', '标记本人教学通知全部已读', obj({'read': boolean}), None, []),
    ('msg015', 'get', '/events', '订阅消息状态变更 SSE', None, None, []),
]
if not any(t['name'] == 'C01 我的消息' for t in spec['tags']):
    spec['tags'].append({'name': 'C01 我的消息', 'description': '师生好友、私聊与教学通知'})
for opid, method, suffix, summary, output, body, query in operations:
    params = list(query)
    if '{id}' in suffix:
        params.append({'name': 'id', 'in': 'path', 'required': True, 'schema': string(pattern='^[1-9][0-9]{0,18}$') if '/notices/' in suffix else uuid})
    if method != 'get': params.append({'name': 'X-CSRF-Token', 'in': 'header', 'required': True, 'schema': string(minLength=1)})
    if output:
        response_name = 'Response_' + opid
        schemas[response_name] = obj({'code': string(const='OK'), 'message': string(), 'data': output, 'traceId': string()})
        response = {'description': '操作成功', 'content': {'application/json': {'schema': ref(response_name)}}}
    else: response = {'description': 'changed 事件仅提示状态变化；重连后重新读取数据库记录，不携带消息正文。', 'content': {'text/event-stream': {'schema': string()}}}
    op = {'operationId': opid, 'tags': ['C01 我的消息'], 'summary': summary, 'description': summary + '。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。', 'parameters': params, 'responses': {'200': response}}
    if body: op['requestBody'] = {'required': True, 'content': {'application/json': {'schema': body}}}
    spec['paths'].setdefault('/api/v1/messages' + suffix, {})[method] = op
spec['info']['version'] = '1.7.0'
path.write_text(json.dumps(spec, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print('Added 15 messaging operations')
