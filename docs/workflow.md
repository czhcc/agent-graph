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

每一步包含节点 ID、名称、输出、命中的分支以及耗时。结果一次性返回。结构错误返回 HTTP 400，执行异常返回 HTTP 502，错误正文提供 `message`。已登录工作台中，点击「校验」即可编译当前画布。

## 工作流对话

| 请求 | 输入 | 正常结果 |
| --- | --- | --- |
| `POST /api/chats` | `workflowId`、`revision`、`input` | 202，创建会话并提交首轮 |
| `GET /api/chats` | 可选 `page=0` | 当前账号的会话，按更新时间倒序，每页 30 条 |
| `GET /api/chats/{id}` | 可选 `before`，不含该轮 | `chat`、按时间顺序排列的最近 30 轮 `messages`、`hasEarlier` |
| `POST /api/chats/{id}/turns` | `expectedTurn`、`input` | 202，提交下一轮 |
| `GET /api/chats/{id}/turns/{turnId}` | 无 | 本轮 `message` 和有序的节点 `steps` |

创建和续聊的 202 响应包含 `chat` 和 `message`。客户端使用 `chat.id` 和 `message.id` 查询运行状态。前端执行中每 650 毫秒查询一次，直到 `SUCCEEDED` 或 `FAILED`。节点轨迹在节点开始和结束时分别写入。快速节点可能在两次轮询之间完成。响应按轮返回完整文本，不做逐字流式输出。

续聊时传入最近一次读取的 `chat.turnCount` 作为 `expectedTurn`。轮次过期或上一轮正在运行时返回 409。每个会话绑定一个工作流 ID 和版本号，归档后可继续旧会话，无法从归档工作流新建会话。每次智能体调用按时间顺序注入最近的完整成功问答对，最多 10 轮、32000 字符，角色为 user 和 assistant。失败轮次保留用于调试。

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

仅 `AGENT` 节点可携带可选的 `modelId`，取值为模型配置 UUID。省略或置空时走系统默认模型。下例使用示意 ID，实际请选用当前数据库中的配置。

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

仅 `AGENT` 节点可通过 `mcpTools` 指定最多 128 个不同的服务 ID 与工具名组合。旧工作流未指定时默认为空。示例中的 UUID 需要替换为本库的服务 ID。

```json
{
  "id": "review", "type": "AGENT", "label": "故障研判", "value": "查询台账后研判故障", "x": 0, "y": 180,
  "mcpTools": [
    {"serverId": "00000000-0000-4000-8000-000000000002", "name": "device_info"},
    {"serverId": "00000000-0000-4000-8000-000000000003", "name": "ticket_search"}
  ]
}
```

校验依据数据库中的启用状态和工具清单，无须访问远程服务。快照只固定工具引用，后续刷新同名工具的说明和参数定义会影响下一次运行。每次执行智能体时单独注册允许的工具，遇到同名工具会为模型生成不同的函数名，实际调用时按绑定的服务和原名发起 `tools/call`。节点完成后，试运行和对话轨迹的 `steps[].toolCalls` 记录 `server`、`tool`、`status`（`SUCCEEDED` 或 `FAILED`）和 `elapsedMs`。工具调用记录不保存原始参数、响应体或凭证。模型生成的回答可能包含工具返回的信息。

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

工作流包含 `version`（整数 1）、`name`、`nodes` 和 `edges`。完整示例见 [example.json](../frontend/src/example.json)。

节点字段有 `id`、`type`、`label`、`value`、`x` 和 `y`。ID 使用字母开头的 1 至 48 位字母、数字、下划线或短横线。坐标仅用于画布。连线使用 `source` 和 `target` 引用 ID。条件连线必须指定 `branch`，其他连线省略该字段。

| type | value | 输出规则 |
| --- | --- | --- |
| START | 空字符串 | 接收试运行输入 |
| CONDITION | 关键词 | 保留当前文本，按区分大小写的子串匹配选择 yes 或 no |
| TEMPLATE | 文本模板 | 用上游文本替换全部 `{{input}}`，无表达式求值 |
| AGENT | 独立配置填写系统提示词，引用智能体时留空 | 将上游文本作为用户消息，返回最终助手文本 |
| END | 空字符串 | 返回进入节点的文本 |

每张图允许 2 至 32 个节点、最多 64 条边，恰好一个开始和一个结束节点。条件节点各有一条 yes 和 no 出边，其他非终点各有一条出边。允许分支汇合，每次运行只走一条路径。所有节点必须可达，禁止环、悬空边和重复端口。输入上限 8000 字符，节点参数上限 4000 字符，每步输出上限 16000 字符，模型节点单次等待上限 45 秒。

## Admin 迁移范围

通过「导入」读取 [SAA Admin 画布数据结构](https://github.com/alibaba/spring-ai-alibaba/blob/v2.1.0.1/spring-ai-alibaba-admin/frontend/packages/main/src/types/workflow.ts) 的简单子集。可使用顶层 nodes / edges，或应用详情中的 config 对象及其 JSON 字符串形式。

- 仅接受 Start、LLM、End。转换时重新编号，保留节点名、位置、连接关系和 LLM 的 `config.node_param.sys_prompt_content`。
- 导入前会提示确认。不会迁移供应商配置、用户消息模板、变量引用、重试策略或输出映射。请核对提示词、输入和输出后再运行。
- 遇到其他节点类型将拒绝导入。导出的文件统一使用 Agent Graph v1，不支持直接回写 Admin。

当前使用 Vue 画布和自定义执行契约。工作流版本保存在服务端，未提交草稿留在浏览器。对话和逐轮轨迹持久化，单独的画布试运行不进入对话历史。并行、循环、人工审批、Durable 恢复和 AG-UI 事件流均未接入。
