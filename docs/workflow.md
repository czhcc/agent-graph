# 工作流契约 v1

## 登录与接口调用

访问工作流、运行和对话接口前需登录。客户端应在同一 Cookie 会话下完成以下操作。

1. `GET /api/session` 返回 `username` 和 `csrf`。未登录时用户名为空。
2. 使用表单编码向 `POST /api/login` 提交 `username`、`password`，并将上一步的 `csrf` 放入 `X-CSRF-TOKEN` 请求头。登录成功返回 204，密码错误返回 401。
3. 登录后再次请求 `GET /api/session` 取得新的 CSRF 值，后续所有 POST 都携带该请求头。未认证的读取返回 401，CSRF 校验失败返回 403。
4. `POST /api/logout` 使会话失效并返回 204。服务重启后也需重新登录。

## 试运行

请求体和响应均使用 JSON。通过前端开发服务器或直接访问后端均可。

| 请求 | 输入 | 正常结果 |
| --- | --- | --- |
| `GET /api/runtime` | 无 | 模型模式 `mode` |
| `POST /api/workflows/validate` | 工作流对象 | 校验结构并编译，返回 `{"valid":true}`，不调用模型 |
| `POST /api/runs` | `{"workflow": 工作流对象, "input": "设备停机"}` | `runId`、`mode`、`output`、`elapsedMs`、`steps` |

试运行请求可额外携带 `workflowId`，用于标识画布关联的已保存工作流。服务端校验 ID 是否存在，执行内容仍以请求中的 `workflow` 为准。无关联的草稿省略该字段。

每一步包含节点 ID、名称、输出、命中的分支以及耗时。结果一次性返回。结构错误返回 HTTP 400，执行异常返回 HTTP 502，错误正文提供 `message`。已登录工作台中，点击「校验」即可编译当前画布。

## 智能体与工作流对话

| 请求 | 输入 | 正常结果 |
| --- | --- | --- |
| `POST /api/chats` | `agentId`、`input` | 202，直接调用已启用的智能体，不创建工作流 |
| `POST /api/chats` | `workflowId`、`revision`、`input` | 202，创建指定工作流版本的会话并提交首轮 |
| `GET /api/chats` | 可选 `page=0` | 当前账号的会话，按更新时间倒序，每页 30 条 |
| `GET /api/chats/{id}` | 可选 `before`，不含该轮 | `chat`、按时间顺序排列的最近 30 轮 `messages`、`hasEarlier` |
| `POST /api/chats/{id}/delete` | `expectedTurn`，取列表中的 `turnCount` | 200，返回 `{"deleted":true}`，永久删除本账号的该会话、全部轮次、调试记录和等待状态。会话不存在或不属于当前账号返回 404，轮数变化或仍在执行返回 409 |
| `POST /api/chats/{id}/turns` | `expectedTurn`、`input` | 202，提交下一轮 |
| `GET /api/chats/{id}/turns/{turnId}` | 无 | 本轮 `message` 和有序的节点 `steps` |
| `GET /api/chats/{id}/turns/{turnId}/events` | 当前会话的登录 Cookie | SSE，事件名 `turn`，返回本轮进度及最终结果 |

首轮请求二选一。传入 `agentId` 时不能同时传入工作流 ID 或版本号。续聊只能使用当前会话的对象。会话摘要通过 `kind` 区分来源。

- `AGENT` 返回 `agentId` 和最近一次使用的 `agentName`。每轮按 ID 解析当前智能体及授权配置，直接调用 AgentScope。调试详情含一个 `type=AGENT` 的步骤，记录该轮的智能体名称和版本、模型、工具调用、Skill 加载、状态、耗时与输入输出。
- `WORKFLOW` 返回 `workflowId`、`workflowName` 和 `revision`。调试详情包含各执行节点。原有客户端创建工作流会话的请求格式不变。

迁移 V8（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V8__agent_chat.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V8__agent_chat.sql)）为 `ag_chat` 增加智能体 ID 和名称。数据库约束保证每条会话只对应一种来源，保留原工作流版本外键。直接会话保留智能体 ID 和名称快照，删除或停用智能体不会删除历史，也不会回退到默认模型继续发送。

创建、续聊和恢复执行的 202 响应包含 `chat` 和 `message`。前端使用 `chat.id` 和 `message.id` 订阅该轮的 `/events`。服务端校验会话归属和轮次。SSE 数据为 JSON。

- 运行帧包含 `steps`，`message` 为空。首帧给出当前节点快照，随后仅传变化的节点。按 `step.id` 替换并保持首次出现的顺序。运行中 `output` 是本次模型调用已生成的累计文本，前端不重复拼接。快速更新可以合并。
- 结束帧包含完整的 `message` 和 `steps`。状态为 `SUCCEEDED`、`FAILED` 或 `WAITING` 时以持久化结果为准。订阅已结束的轮次会直接返回结束帧。
- 断线后查询轮次详情，仍在运行就重新订阅。订阅只读，不触发重新执行。临时分片只留在执行实例内存中，节点开始、结束和整轮结束时更新数据库。若没有活动流但数据库仍为 `RUNNING`，接口先返回现有详情再关闭，客户端稍后重连。多实例部署需将请求路由到执行该轮的实例才能看到实时分片。反向代理请关闭该路径的响应缓冲（例如 Nginx 的 `proxy_buffering off`）。
- 智能体与工作流模型调用请求 `stream=true`。仅转发公开的文本块，模型推理块和系统提示词不作为调试事件发送。兼容忽略流式参数而返回单个 JSON 的接口。工作流中的 `AGENT` 和 `LLM` 在消息区显示生成过程，其他节点可在调试面板检查。对话和历史按 Markdown 渲染，禁用原始 HTML 和远程图片加载，链接仅允许 HTTP(S)。

`steps[].events` 按调用开始顺序记录 `kind`、`name`、`status`、`elapsedMs`。模型事件（`MODEL`）有用量时附带 `inputTokens` 和 `outputTokens`。工具事件（`MCP`）包含参数 `arguments` 和结果 `result` 的显示文本。加载事件（`SKILL`）标出名称、版本与路径。历史记录没有此字段时仍可读取 `toolCalls` 和 `skillLoads`。沿用现有轨迹 JSON，无新增数据库迁移。

续聊时传入最近一次读取的 `chat.turnCount` 作为 `expectedTurn`。轮次过期或上一轮正在运行时返回 409。工作流会话绑定一个工作流 ID 和版本号，归档后可继续旧会话，无法从归档工作流新建会话。每次智能体调用按时间顺序注入最近的完整成功问答对，最多 10 轮、32000 字符，角色为 user 和 assistant。失败轮次保留用于调试。

迁移 V2（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V2__workflow_chat.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V2__workflow_chat.sql)） 新增 `ag_chat` 和 `ag_chat_turn`。会话、问答和节点轨迹跨服务重启保留。刷新页面不会重新提交消息。如果服务在执行期间意外中断，最后一次节点更新超过 120 秒后，查询或续聊会把未完成的轮次标记为失败，可重新发送。系统不自动重放中断的节点。

## 保存和管理版本

工作流的 `id` 是 UUID，同名工作流可以独立保存。定义中的 `workflow.version` 是 JSON 格式版本，当前固定为 1。数据库中的 `revision` 是每个工作流从 1 递增的历史版本号。

| 请求 | 输入 | 正常结果 |
| --- | --- | --- |
| `POST /api/workflows` | `workflow`、可选 `note` | 201，V1 快照 |
| `GET /api/workflows` | 可选 `archived=false&page=0` | 按更新时间倒序列出工作流摘要 |
| `GET /api/workflows/{id}` | 无 | 当前快照 |
| `POST /api/workflows/{id}/versions` | `workflow`、`expectedRevision`、可选 `note` | 最新快照，定义相同则返回原版本 |
| `GET /api/workflows/{id}/versions` | 可选 `page=0` | 按版本号倒序列出历史摘要，不含定义 |
| `GET /api/workflows/{id}/versions/{revision}` | 无 | 指定版本快照 |
| `POST /api/workflows/{id}/versions/{revision}/restore` | `expectedRevision`、可选 `note` | 复制指定旧版为新快照，记录 `restoredFrom` |
| `POST /api/workflows/{id}/archive` | `expectedRevision` | 归档后的工作流摘要 |
| `POST /api/workflows/{id}/unarchive` | `expectedRevision` | 移回后的工作流摘要 |

快照包含 `id`、`revision`、`workflow`、`note`、`restoredFrom`、`createdAt`。版本说明最长 240 字符。列表统一返回 `items` 和 `hasNext`，每页 20 条，从第 0 页开始。

保存、恢复和归档时传入客户端当前所基于的版本号 `expectedRevision`。例如在 V2 上恢复 V1，向 `/api/workflows/{id}/versions/1/restore` 提交 `{"expectedRevision":2}`。服务端在同一事务中锁定工作流、核对版本及归档状态，再写入变更。归档和移回不改变版本号。归档期间可读取快照，禁止写入新版本。

参数或定义无效返回 400，工作流或版本不存在返回 404，版本或归档状态冲突返回 409。冲突时请先保留本地修改，重新读取最新版本后再决定如何合并，避免直接重试覆盖他人修改。

## 智能体管理与节点引用

迁移 V6（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V6__agent_profiles.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V6__agent_profiles.sql)） 新增智能体配置表 `ag_agent_profile`、工具表 `ag_agent_tool`、Skill 关联表 `ag_agent_skill` 和版本引用表 `ag_revision_agent`。接口沿用管理员登录和 CSRF 校验。

| 请求 | 用途 |
| --- | --- |
| `GET /api/agents` | 列出智能体配置，包含 `id`、`version` 和已停用项 |
| `POST /api/agents` | 新建智能体，返回 201 和已保存的配置 |
| `POST /api/agents/{id}` | 提交完整配置及 `expectedVersion` 更新，未提供的工具和 Skill 按空列表处理 |
| `POST /api/agents/{id}/enabled` | 提交 `expectedVersion` 和 `enabled`，重新启用时校验关联资源 |
| `POST /api/agents/{id}/delete` | 提交 `expectedVersion` 删除尚未被工作流版本引用的配置 |

新建示例中的 UUID 需替换为当前库的资源 ID。`name` 最多 80 字符且唯一，`systemPrompt` 最多 4000 字符，均不能为空。`modelId` 为空时采用系统默认模型。每个智能体最多选择 128 个不同的 MCP 工具和 32 个不同的 Skill。

```json
{
  "name": "设备研判助手",
  "enabled": true,
  "systemPrompt": "根据故障研判指南核对台账，列出影响和待确认事项。",
  "modelId": "00000000-0000-4000-8000-000000000001",
  "mcpTools": [{"serverId":"00000000-0000-4000-8000-000000000002","name":"device_info"}],
  "skillIds": ["00000000-0000-4000-8000-000000000004"]
}
```

在工作流 `AGENT` 节点的 `agentId` 中填写新建接口返回的 `id`。此时 `value` 留空，不能叠加节点自己的模型、工具或 Skill。省略 `agentId` 的节点保持下文的独立配置方式，两种节点可以出现在同一条工作流中。

```json
{"id":"review","type":"AGENT","label":"初步检查","x":0,"y":180,"value":"","agentId":"00000000-0000-4000-8000-000000000005"}
```

校验、保存、运行和续聊时会检查智能体及其关联资源。缺失、停用、工具失效、混用两种配置均返回 400，不回退到默认模型。名称冲突、版本过期或删除被引用的配置返回 409。修改被智能体引用的 MCP 服务地址或协议也会返回 409。

工作流版本固定 `agentId`。同一次运行中相同 ID 的节点使用同一份智能体配置，各自创建 AgentScope 运行实例。编辑共享配置后，历史流程和已有对话在下次执行时使用最新配置。`steps[].agent` 记录当时的名称和版本，独立配置或旧轨迹可为空。接口 `version` 从 0 开始，界面和轨迹从 v1 显示。

## 模型配置与节点引用

模型管理沿用登录会话与 CSRF 校验。配置字段包括显示名称 `name`、服务地址 `baseUrl`、模型标识 `modelName`、密钥 `apiKey` 和启用状态 `enabled`。返回值只包含配置 ID、非密钥字段及并发控制字段 `version`。

| 请求 | 用途 |
| --- | --- |
| `GET /api/models` | 查询全部配置，包含已停用项 |
| `POST /api/models` | 新增配置，返回 201 |
| `POST /api/models/{id}` | 提交完整配置及 `expectedVersion`。密钥留空时复用原密钥，仅限服务地址未变更 |
| `POST /api/models/{id}/test` | 向已启用的配置发起测试调用，成功返回 `elapsedMs` |
| `POST /api/models/{id}/delete` | 提交 `expectedVersion` 删除未被引用的配置 |

配置版本过期、名称重复或删除被引用的模型返回 409。模型连接测试失败返回 502。配置版本与工作流版本独立。

`AGENT`、`LLM`、`EXTRACT` 和 `CLASSIFY` 节点可携带可选的 `modelId`，取值为模型配置 UUID。省略或置空时走系统默认模型。下例使用示意 ID，实际请选用当前数据库中的配置。

```json
{"id":"summarize","type":"AGENT","label":"生成摘要","value":"概括工单","x":0,"y":180,"modelId":"00000000-0000-4000-8000-000000000001"}
```

迁移 V3（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V3__model_profiles.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V3__model_profiles.sql)） 新增模型配置表和版本引用表。模型配置可修改，工作流快照仅固定引用 ID。每次运行时解析全部智能体节点，缺失或停用的引用会导致请求失败。试运行和对话轨迹的 `steps[].model` 记录调用时的显示名称和模型标识。旧轨迹可能没有该字段。`GET /api/runtime` 返回系统默认模式，节点可覆盖默认配置。

## MCP 服务与工具引用

迁移 V4（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V4__mcp_servers.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V4__mcp_servers.sql)） 新增服务表 `ag_mcp_server` 和工作流版本引用表 `ag_revision_mcp`。管理接口沿用管理员登录和 CSRF 校验。

| 请求 | 用途 |
| --- | --- |
| `GET /api/mcp/servers` | 查询全部配置及最近成功获取的 `tools`、`refreshedAt` 和 `version`，不回传凭证 |
| `POST /api/mcp/servers` | 创建服务，返回 201。前端保存启用的服务后另行请求刷新 |
| `POST /api/mcp/servers/{id}` | 提交完整配置及 `expectedVersion` 更新服务，也用于启用或停用 |
| `POST /api/mcp/servers/{id}/refresh` | 向已启用的服务发起初始化并分页获取 `tools/list`，返回最新配置 |
| `POST /api/mcp/servers/{id}/delete` | 提交 `expectedVersion` 删除未引用的服务 |

配置包括唯一名称 `name`、完整 HTTP(S) 地址 `endpoint`、协议 `transport`（`STREAMABLE_HTTP` 或 `SSE`）、认证方式 `authType`（`NONE`、`BEARER` 或 `X_API_KEY`）、凭证 `token` 和启用状态 `enabled`。地址不接受用户信息、查询参数或片段。编辑时凭证留空沿用原值，仅限地址、协议和认证方式未变。连接或凭证变更会清空缓存。每个服务最多缓存 2000 个工具，包含 `name`、`description` 和 `inputSchema`。刷新失败返回 502，不写入部分结果。版本冲突、名称重复或尝试删除、更换已引用服务的地址或协议返回 409。

独立 `MCP` 节点必须指定一个工具。`AGENT` 节点可通过 `mcpTools` 指定最多 128 个不同的服务 ID 与工具名组合。旧工作流未指定时默认为空。示例中的 UUID 需要替换为本库的服务 ID。

```json
{
  "id": "review", "type": "AGENT", "label": "故障研判", "value": "查询台账后研判故障", "x": 0, "y": 180,
  "mcpTools": [
    {"serverId": "00000000-0000-4000-8000-000000000002", "name": "device_info"},
    {"serverId": "00000000-0000-4000-8000-000000000003", "name": "ticket_search"}
  ]
}
```

校验依据数据库中的启用状态和工具清单，无须访问远程服务。快照只固定工具引用，后续刷新同名工具的说明和参数定义会影响下一次运行。每次执行智能体时单独注册允许的工具，遇到同名工具会为模型生成不同的函数名，实际调用时按绑定的服务和原名发起 `tools/call`。节点完成后，试运行和对话轨迹的 `steps[].toolCalls` 记录 `server`、`tool`、`status`（`SUCCEEDED` 或 `FAILED`）和 `elapsedMs`。`events` 中的 MCP 预览会遮盖常见敏感键和当前服务令牌，参数和结果各最多 4096 个字符，每节点合计最多 32768 个字符，超限会提示截断。优先展示结构化结果，否则显示文本，非文本块显示占位提示。该处理只针对预览，不能识别所有业务敏感信息，也不改写工具实际收到的参数、节点输入输出和模型回答。

## Skill 管理与节点引用

迁移 V5（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V5__skills.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V5__skills.sql)） 新增 `ag_skill` 和 `ag_revision_skill`，管理接口沿用管理员登录和 CSRF 校验。

| 请求 | 用途 |
| --- | --- |
| `GET /api/skills` | 列出摘要，包含 `id`、`name`、`description`、`enabled`、`resourceCount`、`version` |
| `GET /api/skills/{id}` | 查询 `skill` 摘要、完整 `markdown` 和相对路径到文本的 `resources` 映射 |
| `POST /api/skills` | 提交 `markdown`、`enabled` 及可选的 `resources`，返回 201 |
| `POST /api/skills/import` | multipart/form-data，重复提交字段 `files`。批量创建并启用，返回 201 和摘要列表 |
| `POST /api/skills/{id}` | 提交完整 Markdown、启用状态和 `expectedVersion`。省略资源映射保留原文件，提供映射则整体替换 |
| `POST /api/skills/{id}/enabled` | 提交 `expectedVersion`、`enabled` 切换状态 |
| `POST /api/skills/{id}/delete` | 提交 `expectedVersion` 删除未引用的 Skill |

导入支持独立的 `.md` 或 ZIP。ZIP 根目录可直接放 `SKILL.md`，也可包含多个同级或独立的 Skill 目录，不允许 Skill 目录相互嵌套。仅支持 UTF-8 文本，参考文件路径不能包含上级目录或隐藏文件。每次最多 20 个上传文件、20 个 Skill、256 个 ZIP 条目，单个文本文件最多 128 KiB，解压后合计不超过 1 MiB。每个 Skill 最多 64 个参考文件。名称由 1 至 64 位文字、数字、短横线或下划线组成，开头为文字或数字。用途最长 1024 字符。任何文件无效或重名都会整批回滚。名称冲突、版本过期或尝试删除已引用项返回 409。

`AGENT` 节点可选 `skillIds`，最多 32 个不重复的 UUID，旧工作流缺省为空。下面示例中的 ID 需替换为本库实际 ID。

```json
{
  "id": "review", "type": "AGENT", "label": "故障研判", "value": "按故障研判指南评估影响", "x": 0, "y": 180,
  "skillIds": ["00000000-0000-4000-8000-000000000004"]
}
```

服务端在校验、保存、运行和续聊前检查授权引用。运行时为每个智能体单独创建 AgentScope `SkillBox`。只注册被授权的 Skill，不启用动态技能库和代码执行。即使文件声明了额外的工具权限，实际 MCP 授权仍取决于该节点的 `mcpTools`。已授权 Skill 的加载记录保存在 `steps[].skillLoads`，字段为 `name`、`version`、`path` 和 `status`。配置版本从 0 起算，界面显示为 v1、v2 等。工作流保存引用，Skill 修改后不保留可回滚的正文副本。

## 结构与语义

工作流包含 `version`（整数 1）、`name`、`nodes`、`edges` 和可选的 `variables`。完整示例见 [example.json](../frontend/src/example.json) 和 [variables.json](../frontend/src/variables.json)。

节点字段有 `id`、`type`、`label`、`value`、`x` 和 `y`。ID 使用字母开头的 1 至 48 位字母、数字、下划线或短横线。坐标仅用于画布。连线使用 `source` 和 `target` 引用 ID。多出口节点的连线必须指定 `branch`，其他连线省略该字段。

### 自定义变量与运行上下文

工作流版本和导出 JSON 中的 `variables` 只包含定义。普通值在接口中以字符串承载，服务端按声明类型校验。变量名和环境变量名以英文字母开头，可含数字、短横线和下划线，最长 48 字符，保留 `input`、`output`、`branch`。工作流和会话变量合计最多 64 个，同一作用域内名称唯一。描述最长 240 字符，单值最长 16000 字符。

```json
{
  "variables": [
    {"scope":"vars","name":"topic","type":"String","defaultValue":"今天","description":"查询日期"},
    {"scope":"conversation","name":"visits","type":"Number","defaultValue":"0","description":"累计次数"}
  ]
}
```

`ASSIGN` 节点支持两种配置。旧版将输入绑定到 `vars.<value>`，沿用原先的上游依赖校验。新版把 `value` 留空，用 `assignments` 向已声明的变量写入。每个操作的 `value` 是最长 4000 字符的模板，支持常量、上游输出、系统和自定义变量。每个节点最多 16 个操作，依次计算，全部成功后才对后续节点可见。节点输出仍为映射后的输入。

```json
{
  "id":"update","type":"ASSIGN","label":"更新查询","x":160,"y":160,"value":"",
  "assignments":[
    {"target":"conversation.visits","operation":"ADD","value":"1"},
    {"target":"vars.topic","operation":"APPEND","value":" · 第 {{conversation.visits}} 次"}
  ]
}
```

| 操作 | 类型 | 行为 |
| --- | --- | --- |
| `SET` | 全部 | 字符串原样保存，数字按十进制处理，布尔值用 `true` 或 `false`，对象和数组使用合法 JSON |
| `ADD` | Number | 十进制相加，负数可用于扣减 |
| `APPEND` | String、Array | 字符串拼接，数组每次追加一个元素。数组元素优先按 JSON 解析，其他文本按字符串追加 |
| `CLEAR` | 全部 | `value` 填空字符串，结果为 null，直接引用渲染为空文本，后续累加或追加从零值开始 |
| `RESET` | 全部 | `value` 填空字符串，重新应用声明的默认值 |

**执行和恢复**

- 每轮从版本定义初始化 `vars`，用当前会话已提交的值覆盖 `conversation` 默认值。试运行不读取或修改正式会话。每个子流程调用和迭代位置有独立作用域，子流程的会话键按调用节点路径和序号区分。输入由调用节点映射，输出由子流程结束节点映射。
- 并行两侧可读取同一变量。若某侧写入，另一侧不能读取或写入该变量。校验器在运行前拒绝冲突。需要共享结果时先分别输出，再在汇聚后执行赋值。
- `steps[].changes` 的每项包含 `key`、`type`、`operation`、`before` 和 `after`。开始节点的 `INIT` 记录初始值及本图使用的环境变量，赋值节点记录每次变更。SSE 和历史详情共用这份轨迹。旧记录允许缺少该字段。
- 等待输入和审核时，恢复逻辑读取已完成步骤的变更，不重复执行赋值。成功时在同一事务内保存轮次和 `ag_chat.variable_state`。失败时可查看该轮中间值，已提交的会话状态保持原样。参考 V9 迁移脚本 [H2](../backend/bootstart/src/main/resources/db/migration/h2/V9__variables.sql) 和 [PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V9__variables.sql)。

**环境变量接口**

| 请求 | 输入或用途 |
| --- | --- |
| `GET /api/environment` | 获取定义和当前版本，敏感值返回 null |
| `POST /api/environment` | `name`、`type`、`description`、`sensitive`、`value`。新增省略 `expectedVersion`，更新传入当前版本，敏感值传 null 表示保留 |
| `POST /api/environment/{name}/delete` | 传入 `expectedVersion` 删除，影响所有引用此名称的工作流 |

普通环境变量按 `{{env.region}}` 引用。环境变量最多 128 个，创建后名称、类型和敏感标记固定。敏感变量仅支持 String，使用现有主密钥加密。HTTP 节点的 `config.bearer` 填写敏感变量名称，例如 `"bearer":"ticketToken"`。校验通过后，运行时在允许的目标上设置 Bearer 认证头，禁止把敏感值作为通用模板变量。敏感凭证在实际发请求时读取。普通环境变量、会话变量及业务输出会存入轨迹，请勿在这些字段中保存凭证。

### 节点输入和输出

节点保留原有 `value` 字段，新增可选的 `config` 对象，所有配置值均为字符串。未填写 `config.input` 时，普通节点默认接收上一节点的输出。填写后先用上游数据渲染输入，再执行节点。结束节点的输入就是最终返回值。ID 与显示名称独立，改名不影响引用。

| 引用 | 取值 |
| --- | --- |
| `{{sys.query}}` | 本轮原始问题或试运行输入，不随上游分类、分支和人工补充而改变 |
| `{{sys.conversation_id}}` | 会话 UUID，试运行返回空字符串 |
| `{{sys.user_id}}` | 登录用户名，对话取会话所属账号 |
| `{{sys.workflow_id}}` | 正在执行的工作流 UUID，未关联工作流的试运行返回空字符串 |
| `{{sys.run_id}}` | 对话的 `message.id` 或试运行的 `runId` |
| `{{sys.turn_number}}` | 会话中的实际轮次，从 1 起算，试运行为 1 |
| `{{input}}` | 在输入映射中指上一步的输出，在模板中指映射后的当前输入 |
| `{{start.output}}` | ID 为 start 的开始节点收到的原始消息 |
| `{{review.input}}`、`{{review.output}}` | 上游节点实际输入、输出 |
| `{{route.branch}}` | 条件、分类、审核选中的 yes 或 no |
| `{{lookup.output.items.0.name}}` | 按对象字段和从 0 开始的数组下标读取 JSON |
| `{{vars.ticket}}` | 本轮工作流变量或旧版临时变量 |
| `{{conversation.city}}` | 当前会话的城市 |
| `{{env.region}}` | 跨流程共享的普通环境变量 |
| `{{vars.products.0.price}}` | 读取数组第一项的 price 字段 |
| `{{accepted.output?}}` | 允许上游分支未执行或 JSON 字段缺失，此时使用空字符串 |

点击「变量」可选择系统变量、工作流变量、会话变量、非敏感环境变量、当前输入和上游节点字段。六个系统变量按名称精确匹配，均为只读文本。对话使用服务端的会话和轮次数据。等待节点恢复后保留原问题、运行 ID 和轮次。子流程继承本轮上下文，只有 `sys.workflow_id` 切换为子流程 ID。子流程的开始节点仍接收调用方映射后的输入。保存和导出工作流时保留变量定义和引用，不附带会话数据和环境变量值。

选择「本轮原始问题」可生成 `"config":{"input":"{{sys.query}}"}`，适合将意图分类之前的问题传给下游模型。引用已有智能体时请在节点输入中传值，独立智能体档案中的提示词仍为静态文本。只有显式引用的系统变量才会插入对应字段，请留意发给外部模型、HTTP 或 MCP 服务的数据。

校验器按连线检查依赖，拒绝不存在、自己、下游以及并行另一侧的节点。互斥分支汇合后，对分支专属值要使用 `?`，或直接使用当前路径的 `{{input}}`。变量值按文本插入一次，用户输入中的模板标记不会再次执行。只有当前图中的已完成节点可供引用，子流程和其他会话有独立作用域。

例如，下游智能体可以同时收到原始工单和上游接口返回的城市。

```json
{
  "id": "review", "type": "AGENT", "label": "研判", "x": 0, "y": 280,
  "value": "分析设备故障对业务的影响。",
  "config": {"input": "工单 {{start.output}}\n城市 {{lookup.output.city}}"}
}
```

### 节点类型

| 类型 | value | 配置及输出 |
| --- | --- | --- |
| START / END | 空 | 原始输入 / 最终返回值 |
| AGENT | 独立系统提示词或留空引用 agentId | 保留 AgentScope、多轮历史、模型、MCP 和 Skill。共享智能体使用节点输入映射传递变量 |
| LLM | 系统提示词 | 按 modelId 单次调用，无自动工具调用、历史注入或 ReAct 循环 |
| CLASSIFY | 两个不同意图，用逗号分隔 | 输出意图名称，按顺序走 yes / no。演示模式检查是否包含首个意图 |
| EXTRACT | 逗号分隔的字段名 | 返回 JSON 对象。演示模式从输入 JSON 中取指定字段 |
| KNOWLEDGE | 每行一段的本地知识文本 | 按词和中文相邻字匹配，取前 limit 段，默认 3。没有命中返回空文本 |
| DOCUMENT | 文本，留空读取节点输入 | 支持 UTF-8 纯文本、基础 Markdown 和 HTML 清理、JSON 规范化。文件内容随工作流保存 |
| CONDITION | 比较值 | operator 支持 contains、equals、starts、gt、lt。输出原输入，按结果走 yes / no |
| LOOP | 循环模板 | 默认 3 轮，limit 控制上限，结果包含 until 时提前停止。输出最后一轮结果 |
| ITERATE | 逐项模板 | 输入为 JSON 数组或非空行，输出按顺序排列的结果字符串数组，项数超出 limit 时失败 |
| PARALLEL / JOIN | 汇聚可填模板 | 端口 yes、no 对应 A、B，两路并行运行。JOIN 等待两路完成，默认按 A、B 顺序用 separator 拼接 |
| ASSIGN | 临时变量名或 `assignments` 操作列表 | 按序更新工作流或会话变量，原样传递节点输入 |
| AGGREGATE | 每行一个模板 | 忽略空项，mode 为 first 时取首个非空值，join 时按 separator 拼接 |
| TEMPLATE | 文本模板 | 渲染后输出字符串 |
| LIST | 空 | 读取数组或多行文本，mode 支持 unique、sort、reverse、count、join、first、last。列表项按文本处理 |
| MCP | JSON 参数对象 | mcpTools 只能有一个已启用并已发现的工具。直接调用，优先返回结构化结果 |
| HTTP | GET 查询参数对象或 POST 请求体 | config.url 为固定地址，method 为 GET 或 POST，POST 留空发送当前输入。仅接受 2xx |
| CODE | 受限 SpEL 表达式 | 可用 #input、#length、#number，支持算术、比较和三元运算，如 `#number * 2 + 1`。禁止类型、属性、方法和赋值 |
| INPUT | 补充提示 | 暂停，继续时将用户补充文本作为输出 |
| OUTPUT | 消息模板 | 在本轮对话 intermediate 中展示，并作为当前节点输出 |
| APPROVAL | 审核提示 | 暂停，通过走 yes，驳回走 no。审核前输入原样传给后续节点 |
| SUBFLOW | 空 | workflowId 和 revision 固定子流程版本。传入当前节点输入，返回子流程最终结果 |

循环与迭代中 `{{index}}` 从 1 计数，`{{item}}` 是当前项（循环中为原输入），`{{previous}}` 是前次结果（第一轮为输入）。两类节点都可选择已保存的子流程作为执行体，每轮把模板结果作为子流程输入，轨迹 ID 如 `batch/2/review`。分隔符 separator 默认换行。

每张图 2 至 32 个节点、最多 64 条边，恰好一个开始和一个结束。条件、意图分类、并行和审核均需 yes 与 no 两条出边，其余非终点各一条。禁止悬空端口、不可达节点和任意回边。并行两路各经过至少一个节点，内部只支持独立直线路径，最终连接同一个汇聚节点。需要等待用户的节点放在主图的非并行区域。循环或迭代最多 50 次，子流程最多嵌套 4 层，单次执行含子图最多 256 个节点。初始输入上限 8000 字符，单步输入和输出各 16000 字符，知识和文档源文本最多 64000 字符，其他节点参数最多 4000 字符。

HTTP 的目标来源须由服务端环境变量 `AGENT_GRAPH_HTTP_ORIGINS` 明确允许，例如 `https://api.example.org,https://internal.example.org:8443`，不带路径和尾斜线，默认禁止访问，不跟随重定向。HTTP 和 MCP 的 JSON 模板把变量放在字符串双引号内，例如 `{"q":"{{input}}"}`，变量按 JSON 字符串转义。导入工作流前检查 URL、子流程、模型和工具授权。地址、文本、输入及输出可能写入快照或调试记录，请勿包含密钥。

### 等待与恢复

迁移 V7（[H2](../backend/bootstart/src/main/resources/db/migration/h2/V7__workflow_interaction.sql)、[PostgreSQL](../backend/bootstart/src/main/resources/db/migration/postgresql/V7__workflow_interaction.sql)）为对话轮次新增 waiting_node 和 intermediate。等待时接口返回 WAITING，提示在当前回复和最后一个步骤的 output 中。提交后继续同一轮，用户输入使用任意非空文本，审核只接受 yes 或 no。

| 接口 | 请求 | 行为 |
| --- | --- | --- |
| `POST /api/runs/{runId}/resume` | `{"nodeId":"decision","reply":"no"}` | 同步继续试运行，内存保留最多 32 项、15 分钟，重启失效 |
| `POST /api/chats/{id}/turns/{turnId}/resume` | `{"nodeId":"owner","reply":"张工"}` | 202，重新订阅原轮次的事件流。重复提交或等待节点已变化返回 409 |

对话从数据库恢复已完成节点、变量和选中的分支，跳过已完成的外部调用。等待期间不受执行超时清理影响。继续时会重新校验当前模型、智能体、工具与 Skill 配置。无等待点的意外中断仍按失败处理。可导入 [工单审核示例](../frontend/src/approval.json) 检查通过、补充和驳回路径。

## Admin 迁移范围

通过「导入」读取 [SAA Admin 画布数据结构](https://github.com/alibaba/spring-ai-alibaba/blob/v2.1.0.1/spring-ai-alibaba-admin/frontend/packages/main/src/types/workflow.ts) 的简单子集。可使用顶层 nodes / edges，或应用详情中的 config 对象及其 JSON 字符串形式。

- 仅接受 Start、LLM、End。转换时重新编号，保留节点名、位置、连接关系和 LLM 的 `config.node_param.sys_prompt_content`。
- 导入前会提示确认。不会迁移供应商配置、用户消息模板、变量引用、重试策略或输出映射。请核对提示词、输入和输出后再运行。
- 遇到其他节点类型将拒绝导入。导出的文件统一使用 Agent Graph v1，不支持直接回写 Admin。

当前使用 Vue 画布和自定义执行契约。工作流版本保存在服务端，未提交草稿留在浏览器。对话和逐轮轨迹持久化，单独的画布试运行不进入对话历史。对话使用 SSE 接收实时进度。
