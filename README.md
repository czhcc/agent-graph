# Agent Graph

在浏览器中拖拽节点、连接分支并试运行。后端将当前画布编译为 Spring AI Alibaba `StateGraph`，通过 AgentScope Java 的 `ReActAgent` 执行智能体节点。无需生成 Java 代码，也无需重启服务。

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

打开 [本地画布](http://127.0.0.1:5173)。开发服务器把 `/api` 转发到 `127.0.0.1:8080`。默认使用离线演示模型，首次运行不需要数据库或 API Key。

1. 点击「校验」确认工作流可以编译，再点「运行」。默认输入包含“停机”，经过故障研判节点。演示模型回显输入，不执行真实语义研判。
2. 在「试运行」把输入改为“广州 3 号机组异响”，再次运行。结果应为“待排查 · 广州 3 号机组异响”。展开执行轨迹可查看每步输出和耗时。
3. 修改判断关键词或文本模板。从节点底部拖到下一节点顶部即可连线，重连会替换该输出端口的原路径。选中连线或节点后按 Delete 删除。
4. 浏览器 localStorage 自动保存一个草稿，包括提示词。使用「导出」保留多个 JSON 版本。导入、新建和恢复示例会替换当前草稿。

## 模型配置

| 后端环境变量 | 默认值 | 用途 |
| --- | --- | --- |
| `AGENT_MODE` | `demo` | 设为 `openai` 时启用兼容 Chat Completions 的服务 |
| `AGENT_BASE_URL` | `https://api.openai.com/v1` | 服务根地址，示例已包含版本路径 |
| `AGENT_MODEL` | 空 | 服务端提供的模型名 |
| `AGENT_API_KEY` | 空 | 仅通过后端环境或密钥管理工具注入 |

配置后重启后端。真实模式需要同时设置模型名和密钥，使用第三方服务时请显式设置地址。智能体节点会发送系统提示词和上游文本。禁止将密钥填进画布、JSON 或前端环境。演示模式也会创建真实的 ReActAgent，仅替换模型响应。

当前应用面向本地开发，默认监听回环地址。未实现鉴权、租户隔离、调用配额或生产审计，请勿直接暴露到公网。

## 代码结构

| 目录 | 实现 |
| --- | --- |
| [backend](backend/pom.xml) | Maven 父工程，聚合三个模块并管理依赖版本 |
| [backend/common](backend/common) | 工作流、节点和连线的数据结构，仅依赖 JDK 21 |
| [backend/app](backend/app) | REST 接口、工作流校验、SAA Graph Core 2.1.0.1 编排和 AgentScope Java 2.0.5 节点 |
| [backend/bootstart](backend/bootstart) | Spring Boot 4.2.0 启动类、应用配置和可执行 JAR |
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

浏览器测试要求前后端按上述方式运行，并使用演示模式。进入 frontend 后执行以下命令。也可设置 `CHROMIUM_PATH` 指向现有 Chromium 可执行文件，跳过安装步骤。

```sh
npx playwright install chromium
npm run e2e
```

后端测试包含本地 HTTP 模拟服务，检查 OpenAI 兼容请求路径、提示词和响应解析。测试不访问真实模型。
