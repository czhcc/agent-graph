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

当前使用 Vue 画布和自定义执行契约。工作流草稿、历史执行记录和模型会话尚未在服务端持久化。并行、循环、MCP、人工审批、Durable 恢复和 AG-UI 事件流均未接入。
