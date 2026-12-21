# 工作流契约 v1

## API

请求体和响应均使用 JSON。通过前端开发服务器或直接访问后端均可。

| 请求 | 输入 | 正常结果 |
| --- | --- | --- |
| `GET /api/runtime` | 无 | 模型模式 `mode` |
| `POST /api/workflows/validate` | 工作流对象 | 校验结构并编译，返回 `{"valid":true}`，不调用模型 |
| `POST /api/runs` | `{"workflow": 工作流对象, "input": "设备停机"}` | `runId`、`mode`、`output`、`elapsedMs`、`steps` |

每一步包含节点 ID、名称、输出、命中的分支以及耗时。结果一次性返回。结构错误返回 HTTP 400，执行异常返回 HTTP 502，错误正文提供 `message`。示例从仓库根目录执行。

```sh
curl -H 'Content-Type: application/json' --data-binary @frontend/src/example.json http://127.0.0.1:8080/api/workflows/validate
```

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

## 结构与语义

工作流包含 `version`（整数 1）、`name`、`nodes` 和 `edges`。完整示例见 [example.json](../frontend/src/example.json)。

节点字段有 `id`、`type`、`label`、`value`、`x` 和 `y`。ID 使用字母开头的 1 至 48 位字母、数字、下划线或短横线。坐标仅用于画布。连线使用 `source` 和 `target` 引用 ID。条件连线必须指定 `branch`，其他连线省略该字段。

| type | value | 输出规则 |
| --- | --- | --- |
| START | 空字符串 | 接收试运行输入 |
| CONDITION | 关键词 | 保留当前文本，按区分大小写的子串匹配选择 yes 或 no |
| TEMPLATE | 文本模板 | 用上游文本替换全部 `{{input}}`，无表达式求值 |
| AGENT | 系统提示词 | 将上游文本作为用户消息，返回最终助手文本 |
| END | 空字符串 | 返回进入节点的文本 |

每张图允许 2 至 32 个节点、最多 64 条边，恰好一个开始和一个结束节点。条件节点各有一条 yes 和 no 出边，其他非终点各有一条出边。允许分支汇合，每次运行只走一条路径。所有节点必须可达，禁止环、悬空边和重复端口。输入上限 8000 字符，节点参数上限 4000 字符，每步输出上限 16000 字符，模型节点单次等待上限 45 秒。

## Admin 迁移范围

通过「导入」读取 [SAA Admin 画布数据结构](https://github.com/alibaba/spring-ai-alibaba/blob/v2.1.0.1/spring-ai-alibaba-admin/frontend/packages/main/src/types/workflow.ts) 的简单子集。可使用顶层 nodes / edges，或应用详情中的 config 对象及其 JSON 字符串形式。

- 仅接受 Start、LLM、End。转换时重新编号，保留节点名、位置、连接关系和 LLM 的 `config.node_param.sys_prompt_content`。
- 导入前会提示确认。不会迁移供应商配置、用户消息模板、变量引用、重试策略或输出映射。请核对提示词、输入和输出后再运行。
- 遇到其他节点类型将拒绝导入。导出的文件统一使用 Agent Graph v1，不支持直接回写 Admin。

当前使用 Vue 画布和自定义执行契约。工作流版本保存在服务端，未提交草稿留在浏览器。历史执行记录和模型会话尚未持久化。并行、循环、MCP、人工审批、Durable 恢复和 AG-UI 事件流均未接入。
