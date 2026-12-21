# Agent Graph

在浏览器中拖拽节点、连接分支，保存版本后即可通过对话运行工作流，按轮回看每个节点的执行结果。后端将当前画布编译为 Spring AI Alibaba `StateGraph`，通过 AgentScope Java 的 `ReActAgent` 执行智能体节点。无需生成 Java 代码，也无需重启服务。

![设备故障分流画布](docs/editor.png)

## 本地启动

准备 JDK 21、Maven 3.9+ 和 Node.js 24。首次构建需要访问 Maven Central 和 npm。以下命令从仓库根目录开始，分别使用两个终端。

**终端一，启动后端**

```sh
cd backend
mvn spring-boot:run
```

**终端二，启动前端**

```sh
cd frontend
npm ci
npm run dev
```

打开 [本地工作台](http://127.0.0.1:5173)，默认使用 `admin` / `123456` 登录。通过后端环境变量 `AGENT_ADMIN_PASSWORD` 修改密码，重启后生效。开发服务器把 `/api` 转发到 `127.0.0.1:8080`。默认使用文件型 H2 和离线演示模型。首次运行无需安装数据库或配置 API Key。

1. 点击「校验」确认工作流可以编译，再点「运行」。默认输入包含“停机”，经过故障研判节点。演示模型回显输入，不执行真实语义研判。
2. 在「试运行」把输入改为“广州 3 号机组异响”，再次运行。结果应为“待排查 · 广州 3 号机组异响”。展开执行轨迹可查看每步输出和耗时。
3. 修改判断关键词或文本模板。从节点底部拖到下一节点顶部即可连线，重连会替换该输出端口的原路径。选中连线或节点后按 Delete 删除。
4. 点击「保存版本」，输入可选的版本说明，确认后得到 V1。在「工作流库」可以重新打开已保存的工作流。浏览器仍通过 localStorage 自动保存一个草稿，旧版草稿可直接打开并首次保存。

## 对话与节点调试

![工作流对话和节点调试](docs/chat.png)

在画布上点击「对话」。可以使用当前画布，也可以在顶部下拉框选择已保存的流程。如果画布尚未保存，点击「保存并发送」会先校验并保存版本，再创建会话。

- 用示例流程发送“广州 3 号机组停机”，再发送“备用机组有异响”。展开右侧的「判断紧急程度」，两轮分别走“是”和“否”分支。
- 每条工作流回复下方都有本轮的调试入口。执行中可查看当前节点，结束后可展开查看节点 ID、类型、输入、输出、分支、状态和耗时。手机上点击右上角「调试」。
- 刷新页面会回到本标签页当前会话。退出或重启服务后，重新登录，点击「对话」，从「历史对话」继续。每轮均从开始节点重新执行，失败记录可查看，不纳入后续模型上下文。
- 会话固定使用首轮的工作流版本。点击顶部流程名称可把当时的版本加载到画布。点「流程设计」则返回原画布。要使用修改后的流程，请发起新对话。
- 智能体接收最近最多 10 轮成功问答，合计最多 32000 字符。模型由当前后端配置决定。条件分支和文本模板仅处理本轮上游文本。默认示例只有命中“停机”才会进入智能体。要让每轮都调用模型，在画布上连接「开始 → 智能体 → 结束」，配置系统提示词并启用下方的真实模型模式。

## 工作流版本

- 每次保存都在服务端校验并编译工作流，无需调用模型。名称、节点参数、位置或连线有变化时新增版本。勾选「另存为新工作流」可从 V1 开始独立编辑。
- 点击画布上方的版本号查看历史和 JSON 快照。假设当前是 V2，恢复 V1 会创建 V3，V1 和 V2 都保留。归档会将工作流移至「已归档」，可随时移回。
- 多人基于同一版本修改时，第一次保存成功后，其他提交会收到冲突提示。当前草稿会保留，可以先导出、另存为新工作流或重新打开最新版。
- 「导出」生成当前画布的 Agent Graph v1 JSON，包含节点、连线、参数和布局。可在另一环境「导入」并保存，文件不包含历史版本、对话或连接凭证。当前不支持直接导入 Dify YAML。导入、新建和恢复示例都会解除原版本关联。提示词会以明文保存在浏览器和已保存的快照中，不要放入密钥。试运行输入、输出、执行轨迹和模型会话不写入版本库。

## 数据库配置

默认 H2 文件位于启动用户的 `~/.agent-graph/workflows.mv.db`，重启后保留。可设置 `AGENT_GRAPH_H2_PATH` 指向其他绝对路径，省略 `.mv.db` 后缀。单机使用时只启动一个后端进程访问同一文件。

切换 PostgreSQL 时，先创建空数据库 `agent_graph`，为应用账号授予目标 schema 的建表和读写权限。通过运行环境注入 `AGENT_GRAPH_PG_PASSWORD`，在后端启动配置中设置以下变量，再按原方式启动。

```properties
SPRING_PROFILES_ACTIVE=postgres
AGENT_GRAPH_PG_URL=jdbc:postgresql://127.0.0.1:5432/agent_graph
AGENT_GRAPH_PG_USER=agent_graph
```

两种数据库使用相同的 [Flyway 迁移脚本](backend/bootstart/src/main/resources/db/migration)。启动时 Flyway 自动建表和升级，Hibernate 校验表结构。切换数据库不会自动搬迁数据。单个流程可通过 JSON 导出后重新导入，历史留在原库。

## 模型配置

| 后端环境变量 | 默认值 | 用途 |
| --- | --- | --- |
| `AGENT_MODE` | `demo` | 设为 `openai` 时启用兼容 Chat Completions 的服务 |
| `AGENT_BASE_URL` | `https://api.openai.com/v1` | 服务根地址，示例已包含版本路径 |
| `AGENT_MODEL` | 空 | 服务端提供的模型名 |
| `AGENT_API_KEY` | 空 | 仅通过后端环境或密钥管理工具注入 |

配置后重启后端。真实模式需要同时设置模型名和密钥，使用第三方服务时请显式设置地址。智能体节点会发送系统提示词和上游文本，对话模式还会发送近期问答。禁止将密钥填进画布、JSON 或前端环境。演示模式也会创建真实的 ReActAgent，仅替换模型响应。

工作台使用 Spring Security 的单管理员登录、会话 Cookie 和 CSRF 校验。默认监听回环地址。默认口令仅供本地体验，共享部署前请修改口令并配置 HTTPS。当前没有多租户隔离或调用配额。对话与节点输入输出以明文存入数据库，退出登录会使服务端会话失效，浏览器中的工作流草稿仍保留。

## 代码结构

| 目录 | 实现 |
| --- | --- |
| [backend](backend/pom.xml) | Maven 父工程，聚合三个模块并管理依赖版本 |
| [backend/common](backend/common) | 工作流、节点和连线的数据结构，仅依赖 JDK 21 |
| [backend/app](backend/app) | REST 接口、JPA 存储、版本与会话管理、工作流校验、SAA Graph Core 2.1.0.1 编排和 AgentScope Java 2.0.5 节点 |
| [backend/bootstart](backend/bootstart) | Spring Boot 4.2.0 启动类、Spring Security、数据源配置、Flyway 迁移和可执行 JAR |
| [frontend](frontend) | Vue 3、TypeScript、Vue Flow、Vite |
| [示例工作流](frontend/src/example.json) | 前后端测试共用的 Agent Graph v1 数据 |
| [工作流契约](docs/workflow.md) | 节点与分支语义、API、Admin 迁移范围 |

```mermaid
flowchart TD
    A["Vue 画布"] --> B["工作流 JSON"]
    B --> C["WorkflowValidator"]
    C --> D["GraphEngine 动态构建 StateGraph"]
    D --> E["CompiledGraph"]
    E --> F["条件与模板节点"]
    E --> G["AgentNode"]
    G --> H["AgentScope ReActAgent"]
    H --> I["结果与逐节点轨迹"]
    F --> I
```

后端依赖方向为 `bootstart → app → common`。使用 IntelliJ IDEA 时导入 `backend/pom.xml`，启动 `bootstart` 中的 `com.czhcc.agentgraph.AgentGraphApplication`。在 `backend` 目录也可以通过以下命令构建并运行可执行包。

```sh
mvn clean package
java -jar bootstart/target/agent-graph.jar
```

两套框架使用正式发布版。SAA 2.1.0.1 的 [AgentScope Starter](https://github.com/alibaba/spring-ai-alibaba/blob/v2.1.0.1/spring-boot-starters/spring-ai-alibaba-starter-agentscope/pom.xml) 仍声明 AgentScope 1.0.9，因此本项目直接使用 Graph Core 的异步节点接口，对接 AgentScope 2。每次运行单独编译，模型节点按运行与节点隔离会话。

## 验证

在仓库根目录依次执行。后端测试读取前端示例，请保留完整仓库结构。

```sh
cd backend
mvn clean verify
cd ../frontend
npm ci
npm test
npm run build
```

后端集成测试使用独立的内存 H2。浏览器测试要求前后端按上述方式运行，并使用演示模式及默认测试口令。浏览器测试会创建工作流和会话，建议将后端的 `AGENT_GRAPH_H2_PATH` 指向临时文件，或使用独立的 PostgreSQL 测试库。进入 frontend 后执行以下命令。也可设置 `CHROMIUM_PATH` 指向现有 Chromium 可执行文件，跳过安装步骤。

```sh
npx playwright install chromium
npm run e2e
```

后端测试包含本地 HTTP 模拟服务，检查 OpenAI 兼容请求路径、提示词和响应解析。测试不访问真实模型。
