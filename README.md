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

## 工作流节点与变量

节点库按基础、AI、知识、逻辑、数据、工具、交互和复用分组，共 24 种节点。点击左侧「工单审核示例」即可在演示模式下体验并行、汇聚、智能体、人工审核和补充输入。

1. 点击「运行」，在「试运行」里选择通过或驳回。通过后填写跟进人，点击「继续执行」。
2. 点击「对话」，发送一条工单。可在等待审核时退出，重新登录后从历史对话继续。试运行只短暂保留在服务端内存中。
3. 选中「合并研判结果」，点击模板旁的「变量」，可以插入 `{{review.output}}`。输入映射可组合多个上游值，结束节点的「最终输出」控制返回内容。未执行的分支可用 `{{owner.output?}}` 允许空值。

详细用法见 [节点类型与变量契约](docs/workflow.md#节点输入和输出)。HTTP 请求需在后端设置 `AGENT_GRAPH_HTTP_ORIGINS`，只允许可信服务来源。直接 MCP 节点可在演示模式调用真实工具。导入和运行前请检查所有外部调用。

## 对话与节点调试

![工作流对话和节点调试](docs/chat.png)

在画布上点击「对话」。可以使用当前画布，也可以在顶部下拉框选择已保存的流程。如果画布尚未保存，点击「保存并发送」会先校验并保存版本，再创建会话。

- 用示例流程发送“广州 3 号机组停机”，再发送“备用机组有异响”。展开右侧的「判断紧急程度」，两轮分别走“是”和“否”分支。
- 每条工作流回复下方都有本轮的调试入口。执行中可查看当前节点，结束后可展开查看节点 ID、类型、输入、输出、分支、状态和耗时。手机上点击右上角「调试」。
- 刷新页面会回到本标签页当前会话。退出或重启服务后，重新登录，点击「对话」，从「历史对话」继续。每个新轮次从开始节点执行，等待中的轮次可继续，失败记录可查看，不纳入后续模型上下文。
- 会话固定使用首轮的工作流版本。点击顶部流程名称可把当时的版本加载到画布。点「流程设计」则返回原画布。要使用修改后的流程，请发起新对话。
- 智能体接收最近最多 10 轮成功问答，合计最多 32000 字符。每个节点使用共享智能体或该节点独立配置的模型。条件分支和文本模板仅处理本轮上游文本。默认示例只有命中“停机”才会进入智能体。要让每轮都调用模型，在画布上连接「开始 → 智能体 → 结束」，配置系统提示词，并在智能体节点中选择下方添加的模型。

## 工作流版本

- 每次保存都在服务端校验并编译工作流，无需调用模型。名称、节点参数、位置或连线有变化时新增版本。勾选「另存为新工作流」可从 V1 开始独立编辑。
- 点击画布上方的版本号查看历史和 JSON 快照。假设当前是 V2，恢复 V1 会创建 V3，V1 和 V2 都保留。归档会将工作流移至「已归档」，可随时移回。
- 多人基于同一版本修改时，第一次保存成功后，其他提交会收到冲突提示。当前草稿会保留，可以先导出、另存为新工作流或重新打开最新版。
- 「导出」生成当前画布的 Agent Graph v1 JSON，包含节点、连线、参数和布局。可在另一环境「导入」并保存，文件不包含历史版本、对话或连接凭证。当前不支持直接导入 Dify YAML。导入、新建和恢复示例都会解除原版本关联。提示词会以明文保存在浏览器和已保存的快照中，不要放入密钥。试运行输入、输出、执行轨迹和模型会话不写入版本库。

## 数据库配置

公共配置见 [application.yml](backend/bootstart/src/main/resources/application.yml)。未指定 profile 时使用 `local`。从旧版本升级后首次启动前，在 `backend` 目录执行一次 `mvn clean`，清除旧构建目录中残留的 properties 文件和迁移脚本。

| Profile | 配置文件 | 数据库 | Flyway 迁移目录 |
| --- | --- | --- | --- |
| `local`（默认） | [application-local.yml](backend/bootstart/src/main/resources/application-local.yml) | 文件型 H2 | [db/migration/h2](backend/bootstart/src/main/resources/db/migration/h2) |
| `postgres` | [application-postgres.yml](backend/bootstart/src/main/resources/application-postgres.yml) | PostgreSQL | [db/migration/postgresql](backend/bootstart/src/main/resources/db/migration/postgresql) |
| `test`（仅测试） | [application-test.yml](backend/bootstart/src/test/resources/application-test.yml) | 内存 H2 | [db/migration/h2](backend/bootstart/src/main/resources/db/migration/h2) |

默认 H2 文件是仓库根目录下的 `data/workflows.mv.db`，与 `backend`、`frontend` 同级的 `data` 目录会自动创建。通过 Maven、IDE 或仓库内构建的 JAR 启动时共用此路径。将 JAR 单独部署到源码树外时，默认使用启动工作目录的 `data/workflows.mv.db`。可设置 `AGENT_GRAPH_H2_PATH` 指向其他绝对路径，省略 `.mv.db` 后缀。同一文件只允许一个后端进程访问。

**已有 H2 数据**　程序不会自动搬迁或覆盖旧库。要继续使用旧库，可将 `AGENT_GRAPH_H2_PATH` 设为原用户目录下 `.agent-graph/workflows` 的绝对路径。也可以先停止后端并备份旧文件，再将 `~/.agent-graph/workflows.mv.db` 复制到仓库的 `data/` 目录，避免覆盖已有文件。模型和 MCP 凭证仍使用原来的主密钥，默认密钥文件位置不变。

切换 PostgreSQL 时，先创建空数据库 `agent_graph`，为应用账号授予目标 schema 的建表和读写权限。通过运行环境注入 `AGENT_GRAPH_PG_PASSWORD`，在后端启动配置中设置以下变量，再按原方式启动。

```properties
SPRING_PROFILES_ACTIVE=postgres
AGENT_GRAPH_PG_URL=jdbc:postgresql://127.0.0.1:5432/agent_graph
AGENT_GRAPH_PG_USER=agent_graph
```

Flyway 根据 JDBC 数据库类型将 `classpath:db/migration/{vendor}` 解析到对应子目录。V1 至 V6 保持原有内容，V7 增加对话等待节点和中间消息。后续变更请为两种数据库分别添加新版本脚本。启动时 Flyway 自动建表和升级，Hibernate 校验表结构。切换数据库不会自动搬迁数据。单个流程可通过 JSON 导出后重新导入，历史留在原库。

## 智能体管理

![共享智能体列表](docs/agents.png)

1. 点击画布顶部「智能体管理 → 新建智能体」。填写唯一名称，选择大模型，设置系统提示词，勾选允许使用的 MCP 工具和 Skill。可以在编辑中打开各项管理窗口补充配置。默认演示模型只回显输入，实际使用 MCP 和 Skill 需要支持工具调用的模型。
2. 选中画布上的智能体节点，在「使用智能体」下拉框中选择已启用的配置。右侧展示模型、提示词、工具和 Skill。节点名称可独立修改，例如让「初步检查」和「复核」两个节点使用同一个「设备研判助手」。
3. 旧工作流继续使用「独立配置（仅当前节点）」。要复用现有节点，点击「另存为智能体」，检查配置并点击「保存并使用」。若直接选择其他智能体，节点原有配置不会合并到授权列表，也不会写入新的工作流快照。
4. 试运行或保存版本后发起对话。展开智能体节点可查看执行时的智能体名称、配置版本、实际模型、工具调用和 Skill 加载记录。

![设置模型、提示词、MCP 工具与 Skill](docs/agent-form.png)

![在节点中选择智能体](docs/node-agent.png)

**修改的影响范围**　共享配置按 ID 引用。修改智能体会影响所有引用它的流程，从下一次运行或下一轮对话开始生效，包括历史版本。正在运行的任务沿用启动时的配置。若想让两套配置并存，请新建另一个智能体，再切换目标节点。配置版本号用于并发检查与运行追踪，不提供智能体配置本身的历史回滚。

- 任何工作流版本引用的智能体都不能删除。停用会阻止关联工作流校验、保存和运行。模型、MCP 服务和 Skill 在被智能体引用期间也不能删除。
- 共享节点导出时保留智能体 ID、输入映射和画布信息，跨库导入后需要重新选择目标库的智能体。系统提示词明文保存在数据库中，请勿写入密钥。详见 [智能体接口与节点引用](docs/workflow.md#智能体管理与节点引用)。

## 模型管理

![模型管理界面，使用示例配置](docs/models.png)

1. 在画布顶部点击「模型管理 → 新增模型」，也可以从智能体节点右侧的「管理模型」进入。
2. 填写唯一的显示名称、服务商的模型标识、OpenAI 兼容 API 根地址和 API Key。例如本地服务地址可填 `http://127.0.0.1:11434/v1`，后端会拼接 `/chat/completions`。免鉴权的本地服务可用 `local` 作为占位密钥。远程服务请使用 HTTPS。
3. 保存后可以点击「测试连接」。确认后服务端会发送一条简短的测试请求，可能产生调用费用。测试不会发送工作流、历史对话或节点提示词。
4. 在画布上选中智能体节点，从「大模型」下拉框选择配置。可以让第一个智能体使用研判模型，第二个使用摘要模型。点击「运行」试用，或保存版本后发起对话。在执行轨迹中展开节点，可以查看当时使用的配置名和模型标识。

界面配置无需重启，即使系统默认是 `demo`，显式指定的模型也会调用配置的服务。未指定模型的旧工作流沿用系统默认。每次运行开始时确定模型，编辑同一配置会影响下一次运行，包括旧版本工作流和已有对话的下一轮。如需保留原有路由，请新增模型并保存新的流程版本。

独立配置的节点仅引用模型配置 UUID。跨环境导入后，如果目标库没有对应配置，请为相关节点重新选择模型。缺失或停用的模型会阻止校验、保存和运行。已被任何工作流版本引用的配置无法删除，可以停用。

### 密钥与备份

API Key 仅写入后端，在数据库中使用 AES-GCM 加密保存。编辑时留空保留原密钥，变更服务地址需要重新填写密钥。请勿将密钥填入服务地址、显示名称或提示词。首次保存前请更改默认管理员口令。

- 单机默认在首次保存时生成 `~/.agent-graph/models.key`。可通过 `AGENT_GRAPH_MODEL_KEY_FILE` 指定文件位置，备份数据库时请单独妥善保管该文件。
- 也可以通过 `AGENT_GRAPH_MODEL_MASTER_KEY` 提供 Base64 编码的 32 字节主密钥，优先于文件。共用同一数据库的后端实例必须使用相同的主密钥。
- 迁移数据库时需要一并迁移对应的主密钥。若丢失主密钥，需要重新录入各模型的 API Key。

### 系统默认模型

以下环境变量仅控制选择「系统默认」的节点。

| 后端环境变量 | 默认值 | 用途 |
| --- | --- | --- |
| `AGENT_MODE` | `demo` | 设为 `openai` 时启用兼容 Chat Completions 的服务 |
| `AGENT_BASE_URL` | `https://api.openai.com/v1` | 服务根地址，示例已包含版本路径 |
| `AGENT_MODEL` | 空 | 服务端提供的模型名 |
| `AGENT_API_KEY` | 空 | 仅通过后端环境或密钥管理工具注入 |

配置后重启后端。真实模式需要同时设置模型名和密钥，使用第三方服务时请显式设置地址。智能体节点会发送系统提示词和上游文本，对话模式还会发送近期问答。禁止将密钥填进画布、JSON 或前端环境。演示模式也会创建真实的 ReActAgent，仅替换模型响应。

工作台使用 Spring Security 的单管理员登录、会话 Cookie 和 CSRF 校验。默认监听回环地址。默认口令仅供本地体验，共享部署前请修改口令并配置 HTTPS。当前没有多租户隔离或调用配额。对话与节点输入输出以明文存入数据库，退出登录会使服务端会话失效，浏览器中的工作流草稿仍保留。

## MCP 服务与节点工具

![MCP 服务管理与工具列表](docs/mcp-services.png)

1. 打开画布顶部「MCP 服务 → 新增服务」，填写服务名称和后端能访问的完整地址。选择 Streamable HTTP（如 `https://example.org/mcp`）或 SSE（如 `https://example.org/sse`）。支持无认证、Bearer Token 和 X-API-Key。凭证仅填令牌本身，避免在地址中放密钥。暂不支持启动本地 stdio 进程。
2. 保存启用的服务后，界面自动获取工具列表。展开工具可查看说明和输入参数定义。服务变更后点击「刷新工具」。发现工具只请求清单，不执行业务操作。刷新失败会保留原清单，变更连接地址、协议或凭证后会重新获取。
3. 选中智能体节点，选择支持工具调用的模型，在「MCP 工具」中按服务、工具名或说明搜索并勾选。可以跨多个服务选择工具。例如让「故障研判」读取设备台账和历史工单，让下游的摘要节点只处理上游文本。离线演示模型只回显输入，不会主动调用工具。
4. 试运行，或保存新版本后发起对话。展开节点轨迹可查看实际调用的服务、工具、状态和耗时。模型根据上下文决定是否调用工具。新发现的工具不会自动授权给已有节点。

![按智能体节点选择多个服务的工具](docs/mcp-tools.png)

独立配置的节点在工作流版本和导出的 JSON 中只记录服务 ID 和工具名。跨库导入后，请重新选择目标环境中的工具。已被任何版本引用的服务可以停用，不能删除、更换地址或协议。服务停用或刷新后工具已移除时，相关流程会在校验、保存或运行前提示修复。旧会话仍使用原版本的工具选择。

**授权范围**　每次执行时，AgentScope 只会向模型提供该节点已勾选的工具。模型可能向服务发送业务参数，工具返回的数据也可能进入模型上下文和最终回答。仅接入可信服务，优先使用 HTTPS 和最小权限凭证。勾选写入类工具前请确认允许模型执行对应操作，当前没有逐次调用审批。凭证沿用模型配置的 AES-GCM 主密钥，备份方法见上文。详见 [MCP 接口与工作流字段](docs/workflow.md#mcp-服务与工具引用)。

## Skill 管理与节点授权

![Skill 管理](docs/skills.png)

1. 在顶部「Skill 管理」中点击「导入 Skill」，可以多选 Markdown、ZIP，或直接「新建 Skill」。可用仓库里的 [故障研判 SKILL.md](docs/examples/device-diagnosis/SKILL.md) 试用。Markdown 须以 YAML 头部声明唯一名称 `name` 和用途 `description`，随后填写操作说明。
2. 点击「编辑」可修改正文和说明。ZIP 中的每个 Skill 目录各有一份 `SKILL.md`，可包含 `references/guide.md` 等 UTF-8 文本。在编辑器的文件下拉框中可以切换参考文件。正文需写明何时读取哪个相对路径。
3. 在画布选中「故障研判」智能体，选择支持工具调用的模型，勾选 `device-diagnosis`。可以同时选择多个 Skill。用「广州 3 号机组停机，请按 device-diagnosis 研判」试运行，或保存版本后发起对话。展开节点可查看实际加载的 Skill、版本、文件和结果。
4. 每次执行只向模型提供当前节点已授权的 Skill 摘要。模型通过 AgentScope 的 `load_skill_through_path` 按需读取正文和参考文件。勾选后不保证每次都会加载，默认演示模型只回显输入。Skill 不会自动获得 MCP 工具权限，需在节点中单独勾选。

![按智能体选择 Skill](docs/node-skills.png)

独立配置的节点在工作流版本和导出文件中只保存 Skill ID。编辑同一个 Skill 会影响下一次运行，包括旧版本流程和已有会话的下一轮。若希望保留原行为，可用新名称创建另一份 Skill 并保存新流程版本。被任一版本引用的 Skill 不可删除，停用后会阻止相关流程运行。跨库导入流程后请重新选择目标库中的 Skill。

仅导入可信内容。正文和文本资源以明文保存在数据库，授权后模型可能读取其中的内容。不要在文件中放入密钥。系统不执行包内脚本，不读取服务端本地文件。导入限额和接口见 [Skill 接口说明](docs/workflow.md#skill-管理与节点引用)。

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
    G --> L{"节点配置方式"}
    L --> M["按 ID 读取共享智能体"]
    L --> N["使用节点独立配置"]
    M --> H["AgentScope ReActAgent"]
    N --> H
    H --> K["按需读取 Skill 和参考文件"]
    K --> H
    H --> J["节点已授权的 MCP 工具"]
    J --> H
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

后端集成测试使用独立的内存 H2。浏览器测试要求前后端按上述方式运行，并使用演示模式及默认测试口令。浏览器测试会创建工作流、会话、共享智能体、Skill、本地模拟模型及 MCP 服务配置，建议将后端的 `AGENT_GRAPH_H2_PATH` 指向临时文件，或使用独立的 PostgreSQL 测试库，并为测试单独设置 `AGENT_GRAPH_MODEL_KEY_FILE`。进入 frontend 后执行以下命令。也可设置 `CHROMIUM_PATH` 指向现有 Chromium 可执行文件，跳过安装步骤。

```sh
npx playwright install chromium
npm run e2e
```

后端测试包含本地 HTTP 模拟服务，检查 OpenAI 兼容请求路径、提示词和响应解析。浏览器测试会在本机启动 MCP 测试服务和兼容模型端点，覆盖共享智能体选择与授权隔离、分页发现、同名工具路由、按节点授权、Skill 导入编辑与隔离、对话调试和工具失效。测试不访问真实模型或外部 MCP 服务。
