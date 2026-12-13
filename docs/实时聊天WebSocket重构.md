# 实时聊天重构：SSE + REST → WebSocket + STOMP

> 更新：2026-12-12（第五轮修复，含 RabbitMQ 中断恢复对账）。范围仅限站内消息（`/api/v1/messages`）的实时链路；任务事件 SSE（`/api/v1/events`）、AI 流式输出、RabbitMQ 任务广播等共享基础设施保持原样。本轮在既有实现上增量修复阻断问题，完成单实例双账号与双实例 + 真实 MQ 中断端到端验收，未新增会话表，未修改数据库迁移与业务数据。

## 1. 改造前后对照

| 维度 | 改造前 | 改造后 |
| --- | --- | --- |
| 发送 | `POST /messages/chats/{peerId}` 提交数据库 | STOMP `SEND /app/chat.send`；REST 发送继续保留，二者共用 `MessagingService.sendOutcome()` |
| 接收 | SSE `/messages/events` 只推 `changed`，前端再全量查询 | STOMP `SUBSCRIBE /user/queue/messages` 直接推送完整消息正文 + 发送者展示信息 |
| 确认 | 无业务确认；HTTP 200 即认为已发送 | `/user/queue/acks`：成功 `ack`、失败 `nak`（含错误码/是否可重试） |
| 事件 | SSE `changed` 一个通道覆盖聊天/好友/通知/已读 | `/user/queue/events` 结构化事件：`sync`/`read`/`friend`/`notice`；`/user/queue/presence` 在线状态 |
| 认证 | Cookie/Session + JWT，SSE 每 2 秒复核 | 握手读取现有 Cookie 建立 Principal；CONNECT 校验 CSRF；每次 SEND/SUBSCRIBE 复核令牌、账号、角色与权限版本，30 秒定时复核兜底 |
| 在线状态 | 无 | Redis ZSET 按「用户+连接」维护（单用户最多 5 条），TTL、续期、仅好友可见，Redis 故障降级进程内 |
| 降级 | 15 秒概览轮询 | 连接成功后仅做一次同步补拉；页面不可见超过 30 秒或重连时恢复 |

## 2. 本轮问题根因与修复

| # | 问题 | 根因 | 修复文件 | 最终行为 |
| --- | --- | --- | --- | --- |
| 1 | 正文被丢弃 | 后端推送 `{type:'message',message:{...}}`，前端 `chat.ts` 直接 `const message = body as ChatMessage`，类型断言掩盖了协议不匹配 | `backend/.../realtime/ChatRealtimeGateway.java`（帧内补 `person`）、`frontend/src/realtime/protocol.ts`（新增运行时解析） | 帧格式统一为 `{type:'message',message,person}`；前端 `parseInbound()` 逐字段校验，非法帧计数丢弃并警告，接收方与发送方其他设备直接以正文更新会话与聊天区 |
| 2 | 断线不重连 | `reconnectDelay: 0` 关闭了 stompjs 自动重连，手工退避后又调用 `activate()`，客户端处于 ACTIVE 时该调用被忽略 | `frontend/src/realtime/chat.ts` | 使用当前 `@stomp/stompjs` 7.x 能力：`reconnectDelay` + `ReconnectionTimeMode.EXPONENTIAL` + `maxReconnectDelay`；4401/4403 先 `deactivate()` 再走 `/auth/me` 续期/判定角色后 `activate()`；CONNECT/CSRF 类失败用令牌重新退避（上限 30 秒）并清空 CSRF 缓存 |
| 3 | 失败 ACK 被当成功 | 后端失败返回 `{type:'ack', error:{...}}`，前端只认 `nak`，`settle()` 把该帧当成功并删除待发消息 | `ChatRealtimeGateway`/`ChatMessagingController`/`ChatInboundInterceptor`（改推 `nak`）、`stores/messages.ts` | 失败只走 `{type:'nak',clientId,code,message,retryable}`；可重试错误（5xx/网络抖动）保留待发并保留原 `clientId`，业务拒绝展示原因且不自动重试；`ack` 缺 `message` 时不再静默删队列 |
| 4 | 撤销后仍可操作 | SEND/SUBSCRIBE 只检查连接登记与 Token 到期时间，撤销与角色变化依赖 30 秒定时复核；Session 连接只保存握手快照 | `ChatInboundInterceptor`、`ChatSessions`（`Connection.alive()`/`authMode`） | 每次受保护帧重新 `jwt.verify()`（含数据库令牌会话、到期）、`permissions.validate`（账号状态/activeRole/authVersion）；会话认证连接额外校验原 HttpSession 仍 open（退出登录即失效），失效回 STOMP `ERROR` 并关闭连接；定时复核仅兜底 |
| 5 | 消息合并/摘要/未读错乱 | 重复消息累加未读、旧消息覆盖新摘要、首发消息不建会话、read 事件方向歧义、REST 结果覆盖实时数据 | `stores/messages.ts`、`MessagesView.vue`、`ChatRealtimeGateway`（read 带 `readerId`）、`realtime/chat-state.ts`（新增） | 按数据库 ID 去重排序；摘要只接受 `id` 更大的消息；未读改为「收到即计 1，只有本人阅读游标能清除」；首次消息建会话时只接受 `person.id === 会话对方` 的资料；REST 与实时按会话版本合并 |
| 6 | 教学通知不实时 | `MessagingService.notifyTask()` 只写库，未在事务内发布信号 | `service/messaging/MessagingService.java` | 事务内发布 `NoticeChanged(ownerId, noticeId, kind)`，提交后由网关推 `{type:'notice',id,kind}`；回滚不推；MQ 关闭时单实例仍然实时 |
| 7a | 「发送中」永不更新 | `send()` 推入数组后拿原始对象改 `state`，Vue 响应式代理收不到变更，失败状态不刷新 | `stores/messages.ts`（`deliver` 改为通过响应式代理改状态） | 失败/超时/重试状态立即反映到界面，发送失败可见并可重试 |
| 7 | 待发队列恢复/串号 | 刷新后 `sending` 永久卡住；异步回调不区分账号；文档写 localStorage 而实现是 sessionStorage | `stores/messages.ts` | 刷新恢复时 `sending → failed` 并沿用原 `clientId` 可重试；生命周期拆分：刷新保留、主动退出/认证失效删除、切角色保留、换账号隔离；旧账号结果被 `self/generation` 丢弃 |
| 8 | 在线状态 | 多连接、异常断线与 Redis 故障未收敛；「最多 5 条」只删在线成员，没有关闭连接 | `ChatPresence`、`ChatSessions`、`ChatRealtimeScheduler` | 单用户连接上限由连接注册层在用户锁内原子执行：第 6 条按建立时间淘汰最旧连接并以 **4429** 关闭；在线 ZSET 只反映真实登记过的连接，续期不会复活被移除成员；TTL 90 秒、20 秒续期、Lua 原子；Redis 故障降级进程内 |

### 2.1 第二轮修复（2026-12-12，七项一致性问题）

| # | 现象 | 根因 | 修复 | 最终行为与证据 |
| --- | --- | --- | --- | --- |
| 1 | 当前会话新消息不推进已读 | 旧 Store 把「当前会话且页面可见」的消息计 0 未读；`readDisplayed()` 又以 `conversation.unread > 0` 作为提交条件 | `chat-state.ts`、`stores/messages.ts`（`markRead`/`applyOwnCursor`）、`MessagesView.vue` | 收到即计未读；视图在 `nextTick` + 贴底 + 页面可见后才调用 `markRead`，按会话游标单调提交并合并并发请求，不以未读数决定是否推进。e2e「已读只在真正展示时推进」：贴底→服务端 unread=0 且对端显示「已读」；向上翻阅→unread>0 且仍显示「已发送」；回到底部→变为「已读」 |
| 2 | REST 与实时交错后未读回退 | `mergeFetched()` 无条件用服务端 `unread` 覆盖；概览请求也没有版本护栏 | `stores/messages.ts`（`mutationSeq`/`peerMutation`/`overviewSeq`）、`chat-state.mergeFetched` | 查询发起时记录版本，返回时按会话判定 stale：stale 会话保留本地可证明增量并 800ms 后对账；摘要仍按 `lastId` 单调；概览丢弃过期响应；`unreadChats` 由会话列表推导。证据：`chat-store`「查询期间收到新消息」「概览过期响应」 |
| 3 | 本人其他设备已读会清空新消息 | `applyOwnRead()` 直接清零，没有使用 `lastReadId` | `chat-state.advanceCursor/clearUnread`、store `ownCursor`/`unreadIds` | 按会话维护本人游标，只清除 `id <= 游标` 的未读；乱序/重复事件不回退。证据：`chat-store`「ID 11 先到、读到 10 时 11 仍未读」 |
| 4 | 退出后旧消息会自动补发 | `stop()` 保留 sessionStorage，退出登录没有清理 | store `teardown()`/`resetAccount()`/`logout()`/`expire()`、`App.vue` | 刷新保留队列（`sending→failed`）；主动退出与认证失效删除 `kaoyan-chat-queue:<id>`；同账号切角色保留；换账号隔离；`persist()` 在 `self` 为空时拒绝写入，旧回调无法回写。证据：`chat-store` 生命周期 5 个用例 |
| 5 | 5 连接上限不关闭旧连接 | `ChatPresence` 只删 Redis/内存成员，未关闭 WebSocket；定时续期又会把被挤掉的成员加回来 | `ChatSessions`（用户锁 + 溢出淘汰 + `CloseStatus(4429)`）、`ChatPresence`（移除上限、TOUCH 只续期已存在成员）、`chat.ts`（4429 停止重连） | 第 6 条连接建立时原子淘汰最旧连接并清理注册表/在线状态；前端收到 4429 置 `idle` 且不再重连，避免页面互挤。证据：`ChatSocketIntegrationTests` 顺序六条、并发六条、在线状态保持；`chat-connection`「4429 不再重连」 |
| 6 | 首次发送的会话名显示为本人 | 后端正文帧的 `person` 固定是发送者，发送方首次建会话时需要接收者资料 | `ChatRealtimeGateway.onMessageSent`、`protocol.ts`、`chat-state.peerPerson` | `person` 语义改为「该帧接收方视角的对方资料」：接收方得到发送者，发送方（含第二设备）得到接收者；解析校验 `person.id` 为双方之一，合并只用等于会话对方的资料补名。证据：后端帧断言 `person.id === recipientId`、`chat-protocol` 发送方视角样例、`chat-state` 不匹配不命名；种子库已有历史，浏览器冷启动命名未覆盖（见 7.4） |
| 7 | 静态样例不能证明与真实输出一致 | fixture 手写、主动 `socket.close()` 未覆盖真实断网与服务重启 | 后端 `capturedFramesMatchFrontendParserContract` 捕获真实帧写入 `backend/target/chat-frames-captured.json`；前端 `chat-protocol-captured.test.ts` 用实际解析器逐帧校验；e2e 新增断网恢复、跨页补拉、多设备已读 | `npm run test:protocol`（先跑后端捕获用例）与 `npm run e2e:chat` 作为固定复跑入口，见 7.5 |

### 2.2 第三轮修复（2026-12-12，未读基数与查询乱序）

| # | 现象 | 根因 | 修复 | 最终行为与证据 |
| --- | --- | --- | --- | --- |
| 1 | REST 加载的 8 条未读读到最后一条后仍不清零 | `unreadIds` 只记录实时收到的消息 ID，服务端未读只有条数、没有可对应的 ID，`clearUnread` 无从删除 | `chat-state.ts` 新增 `UnreadLedger`（服务端基数 + 基数游标 + 本地覆盖增量）；store `ledgerSnapshot`/`ledgerClear`/`syncUnread` | 基数与本地增量分开记账：游标覆盖基数时直接清零；只读到基数中间时保留计数并触发受版本保护的对账，不猜测剩余条数。证据：`chat-state`「加载 8 条未读读到 ID 8 归零」「只读到 5 保留待对账」；e2e「历史未读按服务端基数加载，读到最新一条后归零」 |
| 2 | 「本人已读到 ID 10」事件先到，迟到的 ID 10 正文又被计为未读 | `receive()` 对每条新消息无条件 `unread+1`，没有参考本人已读游标 | `ledgerReceive(ledger, peer, messageId, ownReadId)` | 只有 `id > 本人已读游标` 才计未读；重复消息、已被基数覆盖的消息、乱序旧消息都不重复计数。证据：`chat-state`「已读游标先到」「重复实时消息」「多会话隔离」 |
| 3 | 多个 REST 会话查询乱序返回，旧响应覆盖新计数 | 只有本地变更版本（`mutationSeq`），没有查询之间的先后序号 | store 新增 `conversationSeq`/`appliedConversations`；响应内逐会话用 `peerMutation > start` 判定 stale | 会话查询序号单调，旧响应整体丢弃；同一响应内只有本地未变化的会话接受服务端基数，变化过的保留本地增量并 800ms 后对账；概览沿用 `overviewSeq`；不使用 `Math.max(unread)`（合法阅读会减少未读）。证据：`chat-store`「REST 旧响应不覆盖新计数」 |
| 4 | 视图按 `clientId` 去重、历史覆盖实时已读游标，规则与 Store 不一致 | `visiblePending` 只看 `clientId`；`loadChat` 直接 `peerReadId = result.peerReadId` | `chat-state.unconfirmedQueued`/`laterCursor`、`MessagesView.vue` | 待发去重改为「发送者 + clientId」，不同发送者相同 `clientId` 不再互相屏蔽；对方已读游标只增不减，晚到的历史值不会回退实时推进的「已读」；账号切换时旧响应仍被 `generation` 丢弃。证据：`chat-state`「待发去重按发送者+clientId」「历史查询不回退实时游标」 |

### 2.3 第四轮修复（2026-12-12，正文列表去重）

| # | 现象 | 根因 | 修复 | 最终行为与证据 |
| --- | --- | --- | --- | --- |
| 1 | 页面正文区偶发少一条：A、B 两条不同数据库 ID 的合法消息只显示一条 | `MessagesView.vue` 的 `stopMessageHook` 用 `m.id === message.id \|\| m.clientId === message.clientId` 去重，但数据库幂等约束是 `(sender_id, client_id)`，不同发送者可以复用同一 `clientId`；上一轮只把待发区域改成「发送者 + clientId」，正文列表没改 | `chat-state.ts` 新增共享函数 `sameChatMessage`/`insertChatMessage`/`mergeChatHistory`；`MessagesView.vue` 实时正文改用 `insertChatMessage(history.value, message)`，历史分页合并改用 `mergeChatHistory(history.value, result.items)` | 正文优先按数据库 ID 去重，`clientId` 仅在发送者相同时作为重试回显的辅助判断；历史与实时原地合并、按 ID 升序，查询期间到达的实时正文不会被旧响应覆盖。证据：`tests/unit/chat-history-merge.test.ts` 7 项（不同发送者同 `clientId` 全部保留、同 ID 只留一条、同发送者重试不重复、实时与历史交错不丢不重、乱序按 ID 排序，另有页面接线与「不再裸用 clientId」的源码断言） |

### 2.4 第五轮修复（2026-12-12，RabbitMQ 中断后的恢复对账）

| # | 现象 | 根因 | 修复 | 最终行为与证据 |
| --- | --- | --- | --- | --- |
| 1 | RabbitMQ 中断期间消息已入库，恢复后双方浏览器与 WebSocket 一直在线，却始终看不到故障期间的消息（只有刷新、重连、再次发送才补齐） | 跨实例只有“`BusinessDataChanged` → `EventBroadcast("*")` → 各实例 `sync`”一条路径：`MqPublisher` 捕获发送异常只记日志，广播丢失后没有任何补偿；`MqStartupProbe` 只在启动与每 60 秒调 `registry.start()`，不判断“消费者与绑定已恢复”，也没有“恢复后通知本实例在线用户”的动作 | 新增 `MqRecoveryState`（去重的恢复纪元）+ `MqRecoveryWatcher`（连接监听 + 有界退避探测）：检测到 broker 可达且本实例 `mqEventQueue` 的 `consumerCount > 0` 后，向**本实例**在线的聊天用户发一次 `{"type":"sync","reason":"mq-recovered"}`；`ChatRealtimeGateway.broadcastRecovery()` 负责投递。前端 `sync` 改走 250ms 合并窗口 + 最多 3 次退避重试的单飞补拉；失败仍触发 `syncHooks`，由页面分页兜底 | 单实例恢复判定，不依赖另一条 MQ 广播；每次中断只通知一次（陈旧探测被 `markReady(epoch)` 拒绝），重复回调幂等。证据：`MqRecoveryStateTests` 5 项、`MqRecoveryWatcherTests` 2 项、`chat-sync.test.ts` 4 项、双实例 MQ 中断浏览器验收（见 7.6） |

| 2 | 恢复探测只在第一次失败后停止，broker 恢复后仍然收不到同步信号（浏览器验收复现：MQ 重启后 120 秒无补拉） | 检查任务本身就是一个待执行的 `pending` 计划；任务运行期间 `ScheduledFuture.isDone()` 仍为 false，`check()` 失败分支调用的 `scheduleCheck()` 被“合并重复调度”判断直接丢弃，退避链只跑一跳就断掉 | `MqRecoveryWatcher.check()` 进入时先清空 `pending` 再调度；新增 `MqRecoveryWatcherTests.failedProbeKeepsRetryingUntilConsumersRecover`（consumer 前两次不可用、第三次可用）验证会持续重试且最终只广播一次——移除该行赋值时该用例失败（已实测） | 每次失败按 500ms→1s→2s→4s→8s 继续探测，恢复后补发一次；`MqRecoveryWatcherTests` 2 项全过 |
| 3 | 日志出现紧邻的「广播消费者已就绪（epoch=1）」与「连接中断（epoch=2）」，存在重复广播与永不就绪两种风险 | 旧实现用 `connectionFactory.createConnection()` 探活；探测连接关闭会回调同一个 `ConnectionListener.onClose`，把自身刚建立的就绪状态又推进成一次“新中断” | 去掉额外探测连接，只以 `AmqpAdmin.getQueueInfo(mqEventQueue).consumerCount > 0` 判定（读取队列信息本身就会访问 broker）；`onClose` 仅在 `state.ready()` 为真时推进纪元，未就绪期间的连接关闭不推进 | 健康期间不再出现自激的 `epoch` 递增；两个实例启动日志均为 `已就绪（epoch=0）`，中断时各自只出现一次 `连接中断（epoch=1）` |

## 3. 协议

### 3.1 端点

- 服务端端点：`/api/v1/ws`（与 AUTH_TOKEN Cookie 的 `Path=/api/v1` 对齐），原生 WebSocket，STOMP 1.2。
- 开发环境：Vite 代理 `/api/v1` 且 `ws: true`；生产：Nginx `location = /api/v1/ws` 转发 Upgrade，WSS 由 TLS 终结。
- 客户端不读取 HttpOnly JWT，也不把 Token 放进 URL；握手沿用浏览器 Cookie。

### 3.2 目的地

| 方向 | 目的地 | 载荷 | 说明 |
| --- | --- | --- | --- |
| C→S | `/app/chat.send` | `{peerId, clientId, content}` | 发送者只取 Principal；`clientId` 为 UUID，重试复用 |
| C→S | `/app/chat.ready` | `{}` | 四个个人队列订阅完成后调用；下发好友在线快照与 `sync` |
| S→接收方与发送方其他连接 | `/user/queue/messages` | `{type:'message', message:ChatMessage, person:{id,displayName}}` | `person` 是**该帧接收方视角的对方资料**：接收方拿到发送者，发送方（含第二设备）拿到接收者；前端只接受 `person.id` 为双方之一且等于会话对方时用它补展示名 |
| S→发送方 | `/user/queue/acks` | 成功 `{type:'ack', clientId, messageId, message?}`；失败 `{type:'nak', clientId, code, message, retryable}` | 成功 ACK 只代表数据库已提交；`retryable=false` 为业务拒绝 |
| S→本人 | `/user/queue/events` | `sync` / `read` / `friend` / `notice` | 见下表 |
| S→本人 | `/user/queue/presence` | `presence` / `presence-snapshot` / `connection` | 好友在线与本人连接数 |

`events`：

| type | 字段 | 触发 |
| --- | --- | --- |
| `sync` | `reason?: string` | 重连补拉、数据库变更需重新对齐，或本实例 MQ 恢复（`reason: 'mq-recovered'`） |
| `read` | `peerId, lastReadId, readerId` | 有人推进已读位置；`readerId === 本人` 表示本人其他设备阅读 |
| `friend` | `peerId, action: request\|accepted\|rejected\|removed` | 好友申请/接受/拒绝/删除 |
| `notice` | `id, kind` | 教学通知新增（任务发布/提交/批改/完成/取消） |

### 3.3 订阅与发送白名单

- 只允许 `SUBSCRIBE` 四个 `/user/queue/{messages,acks,events,presence}`；订阅他人队列、`/queue/**`、`/topic/**`、`/app/**` 一律拒绝。
- 只允许 `SEND` 到 `/app/chat.send` 与 `/app/chat.ready`；禁止直接向 Broker 队列发送。
- 允许 `CONNECT`、`DISCONNECT`；其余帧返回 STOMP `ERROR`。

### 3.4 关闭码

| 码 | 含义 | 客户端处理 |
| --- | --- | --- |
| 4401 | 令牌过期/会话撤销/账号状态失效 | `deactivate()` 后 `GET /auth/me` 走统一续期；失败回登录页 |
| 4403 | 角色不再允许聊天 | 清理连接与本地状态，提示角色已变更 |
| 4429 | 本连接被单用户连接上限淘汰（更旧的连接被新连接挤出） | 置 `idle` 并**停止自动重连**（避免多个页面互相挤掉）；不视为登录失效 |

### 3.5 业务语义

- **已发送**：服务端 ACK（消息已在数据库提交）；**已送达**：接收端实际收到帧（本次未实现回执，不伪造）；**已读**：`POST /messages/chats/{peerId}/read` 推进 `message_read_positions`。
- STOMP RECEIPT、连接成功、服务端调用推送都不作为送达证明。
- 数据库是最终事实来源：提交后推送失败由重连同步补拉恢复；ACK 丢失沿用原 `clientId` 重试，服务端返回原消息；同一 `clientId` 换正文或接收者返回幂等冲突（`retryable=false`）。
- **跨实例与 MQ 中断**：单实例 SimpleBroker 只投本实例；跨实例靠 RabbitMQ 广播一条 `sync` 信号，客户端再按库补拉正文、摘要、未读与已读。MQ 中断期间广播丢失不影响入库，恢复后由本实例的 `MqRecoveryWatcher` 补发一次 `sync(reason=mq-recovered)`，因此在线的 WebSocket 无需刷新即可自动对账；通知本身可能重复，客户端按 250ms 合并、按 ID 去重与游标单调收敛。
- 正文可能先于 ACK 到达：前端按 ID 去重，ACK 只做状态收敛，不重复插入。

## 4. 认证与授权

- **握手**：`ChatHandshakeInterceptor` 读取 `AUTH_TOKEN` Cookie 或 Bearer（兼容旧 `jwt.token`），验签、校验账号状态与角色后写入 `userId/role/authVersion/token/httpSession/authMode`；心跳帧（SockJS 场景）直接放行；无效拒绝升级。
- **CONNECT**：`ChatInboundInterceptor` 复核令牌（DB 令牌会话 + 到期）、账号状态、`activeRole`、`authVersion`，建立 `Principal`（因此 `/user` 目的地解析到本人）。浏览器 Cookie 连接必须携带与会话属性 `csrf` 一致的 `X-CSRF-Token`；纯 Bearer 客户端没有 HttpSession，跳过 CSRF 但记为 `authMode=bearer`，每次操作都重新验签。
- **SEND/SUBSCRIBE**：每次都重新执行上述校验；会话认证连接额外检查原 HttpSession 仍有效（`stop()` 关闭、退出登录后即拒绝）。校验失败返回 STOMP `ERROR` 并关闭连接，30 秒定时复核只作为兜底。
- **越权**：发送者来自 Principal，客户端 `senderId` 被忽略；`peerId` 由 `MessagingService` 校验存在性、双方角色与好友关系，非好友/自我/伪造一律拒绝。

## 5. 服务端实现

`com.kaoyan.ai.infrastructure.realtime`：

| 类 | 职责 |
| --- | --- |
| `WebSocketConfig` | `/api/v1/ws`、SimpleBroker `/queue`、`/user`、`/app` 前缀、心跳、Origin 白名单、会话装饰器 |
| `ChatHandshakeInterceptor` | Cookie/Bearer 认证、写入握手属性、记录认证方式与 HttpSession |
| `ChatInboundInterceptor` | CONNECT 建 Principal 与 CSRF 校验；SEND/SUBSCRIBE 逐操作复核；白名单 |
| `ChatMessagingController` | `chat.send`（`sendOutcome` + 成功 `ack`/失败 `nak`，错误码与可重试分类）、`chat.ready` |
| `ChatRealtimeGateway` | `@TransactionalEventListener(AFTER_COMMIT)` 推送正文/ACK/已读/好友/通知/在线；正文帧补 `person`；`nak` 编码 |
| `ChatSessions` / `ChatSocketTracker` | 连接登记、会话存活判断（`alive()`）、单用户最多 5 条（用户锁内原子淘汰最旧并 `CloseStatus(4429)`）、强制关闭 |
| `ChatRealtimeScheduler` | 30 秒复核令牌/账号/角色/版本；20 秒续期在线状态并清理异常断线 |
| `ChatPresence` | Redis ZSET（`kaoyan-ai:chat:presence:{userId}`，TTL 90 秒），Lua 原子加入/续期/移除；只反映真实连接（上限由注册层执行），续期不复活已移除成员，故障降级进程内 Map |

跨实例与恢复（`com.kaoyan.ai.infrastructure.mq`）：`MqPublisher` 把 `BusinessDataChanged` 转成 `EventBroadcast("*")` 发到 fanout 交换机，各实例的匿名队列各自收到后执行 `sync`（任务事件与聊天会话都靠客户端按库补拉）。新增 `MqRecoveryState`（`ready/epoch/markReady/connectionLost`，并发安全）与 `MqRecoveryWatcher`：注册 `ConnectionListener`，`onClose` 只在“原本已就绪”时推进纪元（探测/空闲连接的关闭不会自激出假中断），`onCreate` 触发探测；`ApplicationReadyEvent` 启动首次判定；有界退避（500ms→8s）以 `AmqpAdmin.getQueueInfo(mqEventQueue).consumerCount > 0` 作为唯一就绪判据（读取队列信息本身就会访问 broker，不可达时抛异常即为未就绪，因此不再额外创建探测连接），满足后退避复位、经 `markReady(epoch)` 只通知一次，调用 `ChatRealtimeGateway.broadcastRecovery()` 向本实例在线用户补发 `sync`。探测只在未就绪时进行，不会常驻轮询。

业务层：`MessagingService.sendOutcome()` 在事务内复用原校验、幂等、行锁并发布 `MessagingSignals`；`send()` 委托它，REST 与 WebSocket 共用。`notifyTask()` 事务内发布 `NoticeChanged`，提交后推送通知事件。`MessagingController` 保留全部 REST 接口，已删除 `/messages/events` 与 `MessagingEvents`。

配置（`application.yml`）：

```yaml
app:
  realtime:
    heartbeat-ms: 10000
    presence-ttl-ms: 90000
    presence-refresh-ms: 20000
    revalidate-ms: 30000
    max-connections: 5
```

MQ 恢复探测：`app.mq.enabled=true` 时生效，`app.mq.readiness-check-millis`（默认 15000，环境变量 `APP_MQ_READINESS_CHECK_MILLIS`）控制单次探测的最大退避间隔。

## 6. 前端实现

| 文件 | 改动 |
| --- | --- |
| `frontend/src/realtime/protocol.ts`（新增） | 入站帧运行时校验：`message/ack/nak/read/sync/friend/notice/presence*`；`person` 只接受等于正文双方之一（“接收方视角的对方资料”）；非法帧返回 null；拒绝旧式 `{type:'ack',error}` |
| `frontend/src/realtime/chat-state.ts`（新增） | 纯函数：`mergeMessage`（按 ID 去重、摘要单调、非本人消息计未读）、`peerPerson`（只接受等于会话对方的资料）、`advanceCursor`/`clearUnread`（本人阅读游标只清覆盖范围）、`mergeFetched`（版本化合并 REST 结果）、`restoreQueued`、`findQueued`、`isRetryableCode` |
| `frontend/src/realtime/chat.ts` | stompjs 连接管理：端点推导、CSRF 头（每次连接前清理失效缓存）、心跳 10 秒、`reconnectDelay` + 指数退避 + `maxReconnectDelay`；订阅四队列后发 `chat.ready` 再回调 `onConnected`；4401/4403 先 `deactivate` 再续期/判定角色；**4429 淘汰置 idle 且停止重连**；CONNECT 失败退避重连；`send()/close()` |
| `frontend/src/stores/messages.ts` | 统一生命周期（`start/stop` + `generation` 隔离）；`unreadChats` 由会话列表推导；`markRead` 按会话游标单调提交并合并并发；`mergeFetched` 以查询发起版本判定 stale（保留本地未读 + 800ms 对账）；概览请求丢弃过期响应；`teardown/resetAccount/logout/expire` 区分刷新/退出/切角色/换账号；`sessionStorage` 待发队列（`kaoyan-chat-queue:<userId>`）；ACK 超时重试沿用 `clientId`；`onMessage/onRead/onSync` 钩子 |
| `frontend/src/views/MessagesView.vue` | 待发消息取自 store；`readDisplayed()` = `nextTick` + 页面可见 + 当前会话 + 已贴底后调用 `inbox.markRead`（与未读数无关）；对方已读只按对方 `readerId` 更新；连接状态提示、失败原因展示与重试按钮、好友在线点、角色变更提示 |
| `frontend/src/App.vue` | 退出登录时在 `backend.logout()` 之后、清会话之前调用 `messages.logout()`，删除该账号持久化待发队列 |
| `frontend/src/api/messages.ts` | 删除 `subscribeMessages`；REST 方法与类型保留 |
| `frontend/vite.config.ts` | `/api/v1` 代理 `ws: true`；忽略 `test-results/`、`playwright-report/` 避免测试产物触发 HMR 整页刷新 |
| `frontend/deploy/nginx.conf` / `nginx.windows.conf` | `location = /api/v1/ws`：Upgrade/Connection、1 小时读写超时、关闭缓冲 |
| `frontend/tests/unit/chat-protocol.test.ts`、`chat-protocol-captured.test.ts`、`chat-state.test.ts`、`chat-store.test.ts`、`chat-connection.test.ts`、`chat-history-merge.test.ts`、`fixtures/chat-frames.json`、`scripts/copy-chat-frames.mjs` | 手写样例 + **后端真实帧**（解析器一致性）、合并/游标/版本化、Store 生命周期、连接与 4429、**正文按数据库 ID 合并** |
| `frontend/tests/e2e/chat-realtime.spec.ts` | 双账号 Cookie/CSRF 收发、多设备同步、断线自动重连、退出撤销、**已读与滚动位置、多设备已读、断网恢复与跨页补拉、不同发送者同 clientId 正文去重** |

连接生命周期：`App.vue` 在登录恢复/角色切换时调用 `messages.start()`，退出或非学生教师时 `messages.stop()`；`messages.logout()` 额外删除持久化队列。`stop()` 保留 `sessionStorage`（刷新可恢复），`logout()`/`expire()` 才删除；旧账号异步回调因 `self`/`generation` 不匹配被丢弃。

## 7. 测试证据（2026-12-12 本轮）

### 7.1 自动测试（后端，`backend` 目录 `mvn -o test`，local profile + H2）

- `ChatSocketIntegrationTests`：**13 项全部通过**——双向正文直投与发送方多设备同步、ACK 带 `messageId`、幂等重试返回原消息、幂等冲突 `nak(retryable=false)`、伪造 `senderId` 拒绝、非好友拒绝、越权订阅断连、在线/已读方向（`readerId`）、离线重连补拉、退出登录撤销令牌后既有连接被关闭、教学通知、真实帧捕获、握手无凭证/角色撤销拒绝。
- 新增连接上限用例：顺序建立第 6 条连接 → 最旧连接被服务端关闭、其余保持、在线状态不误判离线；6 线程并发建立 → 最终恰好 5 条有效连接。
- 新增实时撤权用例：连接建立后 `roles.revoke(student,"STUDENT")`，下一次 SEND 被拒绝并关闭连接，被拒消息不落库。
- 全量：Tests run: **200**, Failures: 0, Errors: 0, Skipped: 34，BUILD SUCCESS。实际执行 166 项；跳过项为 MySQL/RabbitMQ/外部依赖条件用例。
- 全量运行必须让测试不连宿主 broker：`backend/.local-data/mq-local.properties` 里的 `app.mq.enabled=true` 会被 `spring.config.import` 带进测试上下文，本机 Docker RabbitMQ 又在运行时，多个被缓存的 Spring 上下文会竞争同一个 `kaoyan.job.queue`——别的上下文的 `JobQueueListener` 抢走任务后在该上下文的测试库里找不到行（日志 `ApiException: 资源不存在或不属于当前用户`），任务一直 `queued`，`BackendContractTests`/`BackendModelFlowTests` 因此超时。这是本机开发环境耦合（CI 无该文件与 broker），不是业务回归；固定入口用 `APP_MQ_ENABLED=false`（环境变量优先级高于导入的配置文件）即可让全量 200/0/0/34 通过。
- 第三轮（未读基数/查询乱序）未改后端业务代码，回归运行聊天相关三个套件：`MessagingIntegrationTests` 5 + `ChatSocketIntegrationTests` 13 + `RabbitDeliveryIntegrationTests` 5（全部跳过，RabbitMQ 未启用） = Tests run **23**, Failures 0, Errors 0, Skipped 5, BUILD SUCCESS。

### 7.2 自动测试（前端）

- `npm run typecheck` 通过。
- `npx vitest run`：**17 个文件、154/154 通过**；`chat-state`（17 项：去重/摘要/展示名、未读账本 7 项、游标单调、`laterCursor`、REST 交错合并、待发去重、恢复队列、错误可重试判定）、`chat-history-merge`（7 项：正文按数据库 ID 去重、不同发送者同 `clientId` 保留、重试回显、实时与历史交错排序、页面接线断言）、`chat-store`（30 项：新增「REST 基数读完归零」「已读先到迟到正文」「REST 旧响应不覆盖」「部分基数对账」）、`chat-sync`（4 项：恢复信号合并窗口、失败退避重试、单飞不重复查询、重连/数据库变更不误触发重试）、`chat-connection`（含 4429 不再重连）、`chat-protocol`（发送方视角、非法 `person`）、`chat-protocol-captured`（后端真实帧逐帧解析）。
- `npm run build` 通过（本机需把 `TEMP/TMP` 指向工作区内 `.tmp`，否则 esbuild 清理临时目录被拒绝）。
- 协议一致性固定入口：`npm run test:protocol`（先运行后端捕获用例，再复制真实帧并逐帧解析）。

### 7.3 真实浏览器验证（Playwright 8 项 + 环境）

`frontend/tests/e2e/chat-realtime.spec.ts`（desktop 项目，msedge，127.0.0.1:5173 + 后端 local profile 8080），**8/8 通过（28.9 秒）**：

1. 双账号通过浏览器 Cookie + HttpOnly `AUTH_TOKEN` + `X-CSRF-Token` 登录；A 发送正文后 B 与 A 的第二浏览器上下文（同账号多设备）不刷新即收到；B 回复后 A/A2 同时收到，会话摘要同步更新。
2. 已读只在真正展示时推进：B 贴底收到消息 → 服务端未读 0 且 A 的正文显示「已读」；B 向上翻阅后收到新消息 → 未读 >0 且仍显示「已发送」；滚回底部 → 变为「已读」。
3. 多设备阅读：A 的两个上下文都出现未读，第二设备打开会话读完 → 服务端阅读位置推进，第一台设备的未读与角标实时清除。
4. 历史未读按服务端基数加载：A 预置 8 条未读（B 未打开会话），B 打开会话贴底读取后服务端未读归零、角标消失，A 侧 8 条全部显示「已读」（断言以「进入用例前的未读基线 + 8」为基准，不依赖用例顺序）。
5. 正文去重：A、B 使用同一 `clientId` 各发一条（数据库幂等键是 `(sender_id, client_id)`），页面两条正文都展示；同一发送者用原 `clientId` 重试后仍只展示一次。
6. 断网恢复与跨页补拉：B 真实 `setOffline(true)` + 关闭已建套接字 → 状态离开「消息实时更新中」；离线期间 A 写入 40 条（超过一页）；B 恢复网络后自动重连并补拉多页，最早与最新正文都出现在聊天区，并断言未读归零。
7. 传输层断线自动重连：关闭真实 `/api/v1/ws` 实例后断言客户端**新建**了 WebSocket 且正文继续直达。
8. 退出登录撤销令牌后连接被关闭并回到 `/login`。

同一环境回归既有 `tests/e2e/messages.spec.ts`（模拟 API 的发送失败/重试/分页/通知/响应式）：desktop + mobile **2/2 通过**。

验收环境规避：登录限流为同一来源 60 秒 10 次，而每个测试都要登录两个账号；spec 用 `storageState` 让每个账号只登录一次，避免测试顺序导致 429。

### 7.4 未验证

- **首次会话命名未在浏览器覆盖**：种子库已存在聊天历史，无法在不新增测试账号的前提下构造「完全没有历史」的会话；该行为由后端真实帧断言（发送方帧 `person.id === recipientId`）与 `chat-protocol`/`chat-state`/`chat-store` 用例覆盖。
- 4429 淘汰的浏览器端到端场景：后端集成测试覆盖服务端淘汰与关闭，前端单测覆盖「收到 4429 停止重连」；e2e 未同时打开 6 个页面。
- 「只读到历史基数中间」（部分覆盖 → 对账）路径由 `chat-state`/`chat-store` 单测覆盖；浏览器只验证读到最后一条后归零。
- 跨实例在线状态不是实时一致：presence 事件只推本实例好友（跨实例聊天正文改走信号 + REST 补拉，已在 7.6 验收）。
- 真实 MySQL/Redis/RabbitMQ 环境联调；Redis 故障降级仅在单测与本地降级模式覆盖。
- 移动端（手机视口）双上下文聊天验收；真实浏览器手工长时压测。
- 「已送达」回执（明确不实现，避免伪造送达）。

### 7.5 固定复跑入口

```powershell
# 后端全量（local profile + 内存 H2，不触碰本地库）
# 本机若起了 Docker RabbitMQ 且存在 .local-data/mq-local.properties，必须关掉 MQ，
# 否则多个测试上下文会竞争同一个 job 队列导致任务用例超时（见 7.1 说明）。
cd D:\STUDY\UniversityAIUser\backend
$env:APP_MQ_ENABLED='false'
mvn -o test

# 后端捕获真实帧（供前端解析器一致性验证）
mvn -o test -Dtest=ChatSocketIntegrationTests#capturedFramesMatchFrontendParserContract

# 前端：类型检查、单元测试、生产构建
cd ..\frontend
npm run typecheck
npx vitest run
$env:TEMP='D:\STUDY\UniversityAIUser\.tmp'; $env:TMP=$env:TEMP; npm run build

# 前后端协议一致性（复制真实帧 + 逐帧解析）
npm run test:protocol

# 真实浏览器（需先启动后端 local profile 与 Vite dev）
$env:PLAYWRIGHT_EXTERNAL_SERVER='1'
$env:PLAYWRIGHT_BASE_URL='http://127.0.0.1:5173'
npm run e2e:chat

# 双实例 + 真实 RabbitMQ 中断恢复（需先起 H2 TCP、两个后端 8080/8081、两个 Vite 5173/5174、Docker rabbitmq）
cd D:\STUDY\UniversityAIUser\frontend
npm run e2e:mq-recovery   # 结果落盘 .tmp/mq-recovery-result.json（等价于 node mq-recovery-verify.mjs）
```

真实浏览器验收环境：后端 `SPRING_PROFILES_ACTIVE=local`、`LOCAL_STUDENT_PASSWORD=Local-Password-123456`、`SPRING_DATASOURCE_URL=jdbc:h2:file:./.local-data/kaoyan;MODE=MySQL;DATABASE_TO_LOWER=TRUE`、`APP_MQ_ENABLED=false`、`APP_LEARNING_KAFKA_ENABLED=false`、`APP_REDIS_CACHE_ENABLED=false`（8080）；Vite `npm run dev -- --port 5173 --strictPort`（代理 `ws: true`）；Playwright `channel=msedge`、`workers=1`、desktop 项目；账号 `student@example.test` / `student2@example.test`（H2 文件库已播种，密码取自环境变量）。不使用 `npm run preview`（没有 `/api` 代理）。

### 7.6 双实例 + 真实 RabbitMQ 中断恢复（`frontend/mq-recovery-verify.mjs`）

环境：两个后端 8080/8081 共用同一个 H2 TCP 库（`jdbc:h2:tcp://127.0.0.1:9092/D:/STUDY/UniversityAIUser/backend/.local-data/kaoyan;MODE=MySQL;DATABASE_TO_LOWER=TRUE`）、`APP_MQ_ENABLED=true`、`APP_ALLOWED_ORIGINS` 同时包含两个 Vite 源；RabbitMQ 为 Docker 容器 `rabbitmq`（脚本开始记录原始状态，结束前恢复为运行态）；Vite dev 5173→8080、5174→8081；两个 msedge 上下文分别登录 `student@example.test`(A) 与 `student2@example.test`(B)，WebSocket 全程不手动刷新、不重新登录。

结果：**6 个场景全部通过（1 次运行，约 2 分 30 秒）**：

1. 基线：MQ 正常时 A→B、B→A 跨实例正文实时到达。
2. 单次中断：`docker stop rabbitmq` 后双向各发 3 条（REST 确认已入库、正文未推送）；`docker start` 后双方在不刷新、不重登、不再发送的情况下自动补齐，**恢复耗时 11.9 秒**（broker 启动 ~5 秒 + watcher 退避 ~5 秒 + 客户端 250ms 合并），会话摘要与未读同步正确、6 条正文无重复。
3. 超过一页：故障期间 35 条，恢复后自动分页补齐，正文按数据库 ID 升序、无缺失。
4. 恢复期间并发发送：恢复瞬间再发 3 条，全部到达且不重复。
5. 连续两次中断：各自恢复补齐。
6. 首次补拉失败重试：注入首次 `/messages/conversations` 503，客户端自动重试后最终一致。

说明：恢复只补“同步信号”，正文、摘要、未读与已读仍由客户端按库补拉；ACK 语义不变（仍表示已入库）。测试期间 Docker 容器与卷未删除，队列数据保留。

## 8. 部署与回退

部署：

1. 后端 `mvn -o package` 产出 JAR 重启；无需新增迁移（本轮未改表结构）。
2. 前端 `npm run build`（`TEMP/TMP` 指向可写目录），发布 `dist`；Nginx 重新加载 `frontend/deploy/nginx.conf`（容器）或重新生成 `nginx.windows.conf`。
3. 反向代理必须为 `/api/v1/ws` 转发 `Upgrade`/`Connection`，读写超时 ≥ 1 小时；生产 WSS 由 Nginx 443 终结，浏览器使用同源 `wss://`。
4. 多实例：SimpleBroker 只在单实例内路由；跨实例聊天靠 `MqPublisher` 广播 `sync` 信号 + 客户端按库补拉（双实例真实浏览器验收见 7.6），MQ 中断后由本实例 `MqRecoveryWatcher` 补发一次恢复信号。Redis 在线状态仍只表示“本实例可见的在线”，跨实例在线状态不是实时一致的（未实现跨实例 presence 推送）。

本地联调注意：`local` profile 首次初始化 H2 演示账号必须设置 `LOCAL_STUDENT_PASSWORD`（或 `app.local-student-password`），否则启动即失败；演示账号 `student@example.test` / `student2@example.test`（展示名「本地联调同学」「第二位本地联调同学」）。

回退：前后端需成对回滚到上一版本产物（旧前端依赖 `/messages/events`，单独回退后端会 404 重连循环）。数据库无破坏性变更；回退后重启恢复原 SSE + 轮询链路。

## 9. 剩余限制与待办文档

- `docs/API接口契约与协作规范.md` 中 SSE 章节描述任务事件 SSE（保留，正确）；消息模块契约已删除 `/messages/events`（172 个操作）。
- `docs/我的消息模块设计与接口.md` 已补充 ACK/NAK、会话认证、队列生命周期与已读游标说明。
- 第 2.1 节记录第二轮七项一致性问题的根因、修改文件与最终行为；第 2.2 节记录第三轮「未读基数 / 查询乱序 / 去重与游标」四项问题；第 2.3 节记录第四轮正文列表去重（`clientId` 跨发送者冲突）。
- 第四轮后端业务代码未改动（仅前端正文合并函数与页面接线），接口与契约不变（172 个操作），无需重新生成契约。
- 多实例跨实例正文依赖「MQ 广播 sync + 客户端 REST 补拉」，不是服务端直投；双实例与 MQ 中断恢复已验收（7.6），「已送达」回执仍未实现；跨实例在线状态非实时（见 7.4）。
- 首次会话命名的浏览器冷启动场景受种子数据限制未覆盖，见 7.4。
- 换账号后迟到 REST 响应的隔离由 `chat-store`「切换账号后旧响应被 generation 丢弃」覆盖，未做浏览器端双账号切换的实时交错复现。
- 正文去重的浏览器验证未覆盖「两个不同账号在同一时刻使用同一 `clientId` 互相发送」的极端交错；该场景由 `chat-history-merge` 的共享函数用例（含页面源码接线断言）覆盖。
- 本机全量后端测试需 `APP_MQ_ENABLED=false`：`.local-data/mq-local.properties`（`app.mq.enabled=true`）会被测试上下文导入，配合运行中的 Docker RabbitMQ 会让多个缓存上下文竞争同一个 `kaoyan.job.queue`，导致任务用例一直 `queued` 超时（详见 7.1）。CI 无该文件与 broker，不受影响；本问题是既有开发环境耦合，不是聊天/MQ 恢复改动引入。
- `MqRecoveryWatcher` 仅在 `app.mq.enabled=true` 时装配，因此上述 MQ 关闭的全量测试不会启动它；其行为由 `MqRecoveryWatcherTests`（Mockito 构造，不连 broker）与 7.6 的双实例真实中断验收覆盖。
