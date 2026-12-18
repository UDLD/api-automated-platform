# API Flow · API 接口自动化测试平台

基于 React + Java Spring Boot + JPA + MySQL 的接口自动化平台，支持接口管理、多步骤场景、多环境执行、定时巡检及结果追踪。

[平台使用手册](doc/user-guide.md) · [产品说明](doc/product.md) · [技术设计](doc/trd.md) · [用例、执行与巡检技术方案](doc/case-execution-design.md)

## 核心功能

- **数据大盘**：项目/接口/用例总览、当前用例成功率、人员数量分布，支持类型/创建日期/创建人筛选及失败用例快速排查；左侧“数据大盘”进入。
- **导航布局**：侧栏可收起为 72px 图标栏，浏览器记忆状态；场景编排顶部字段与操作同行，扩展画布空间。
- **项目与环境**：项目增删改查；每个项目固定 Test-测试、Pre-预发、Pro-生产、Res-预留四环境，通过弹窗配置服务地址、变量和加密密钥。
- **接口管理**：项目多选与名称搜索、请求模板编辑、复制、引用保护删除、OpenAPI 3 JSON 基础导入。
- **接口用例**：独立页面选择接口后自动关联其项目，编辑请求覆盖、提取和断言，支持保存并验证、复制、删除及加入巡检；手动验证在编辑页查看，不展示到执行记录列表。
- **场景编排**：独立流程图页面，节点选择配置、分支/循环自动连线、缩放、复制、排序及撤销/重做；HTTP、条件判断、集合遍历、有限轮询、变量设置、等待、终止，以及 finally 清理；支持断言、响应提取、复制、删除和修改所属项目。
- **Account 自动认证**：项目环境内管理多个认证账号，Curl 模板和 JSONPath 生成认证 Header；加密缓存 Token、提前刷新、同名跨环境匹配及执行报告脱敏。
- **跨项目调用**：场景可引用其他项目的接口，HTTP 请求自动使用接口项目的同编码环境。
- **巡检 Job**：跨项目混合选择接口用例与场景用例，统一执行环境，固定间隔或六段 Cron、调度预览、启停、立即执行、复制及删除。
- **执行记录**：快照追溯、取消、历史重跑、步骤明细、脱敏请求响应、Job 名称模糊搜索、单条及批量删除。
- **全局成员权限**：查看 / 编辑 / 项目管理员（所有项目）/ Admin，不按项目或创建人隔离资源。

接口与场景保存即可使用，没有发布或业务版本概念。定义修改影响后续新运行，已创建运行保持原快照。

## 技术栈与目录

| 层 | 技术 |
| --- | --- |
| 前端 | React 19、TypeScript、Vite、Ant Design 6、TanStack Query |
| 后端 | Java 21、Spring Boot 4.0.1、Spring Security、Spring Data JPA |
| 数据库 | MySQL，Flyway 迁移；H2 用于开发及快速测试 |
| 执行 | Java HttpClient、JSONPath、JSON Schema、数据库持久队列 |

~~~text
backend/       后端代码、配置、SQL 与 Java 迁移、测试
frontend/      React 页面、组件与前端测试
doc/           产品说明、技术设计及历史实施记录
scripts/       开发启动、模拟服务和集成验证脚本
compose.yml    可选的本地 MySQL 容器
.env.example   本地配置示例
~~~

## 本地启动

在项目根目录操作。环境要求参照项目构建配置：JDK 21、Node.js 22、npm；数据库可使用已有 MySQL，或下方的 MySQL 8.4 容器。

### 1. 准备配置与数据库

仅新环境复制配置，已有 .env 请直接编辑：

~~~bash
cp .env.example .env
~~~

填写以下配置；不要提交实际密码和密钥：

| 变量 | 用途 |
| --- | --- |
| DB_URL | JDBC 地址，例如 jdbc:mysql://127.0.0.1:3306/apiflow?connectionTimeZone=UTC |
| DB_USER / DB_PASSWORD | 数据库账号及密码，需有表结构迁移权限 |
| ADMIN_USER / ADMIN_PASSWORD | 内置 Admin 账号及密码 |
| SECRET_KEY | 至少 32 字符的随机密钥，用于环境密钥及快照解密 |
| ALLOWED_HOSTS | 允许访问的被测主机，英文逗号分隔，填写主机名而非完整 URL |
| PORT | 本地前后端联调填写 18080；application.yml 默认值为 8080 |

在 .env 中补充 PORT=18080，使其与 frontend/vite.config.ts 的代理目标一致。示例配置未预填该端口；如使用其他端口，同步修改前端代理。

在 MySQL 中创建数据库，并确保 DB_USER 可访问：

~~~sql
CREATE DATABASE IF NOT EXISTS apiflow CHARACTER SET utf8mb4;
~~~

可选：使用仓库的 MySQL 容器。在 .env 中另外设置 MYSQL_ROOT_PASSWORD 后运行：

~~~bash
docker compose up -d mysql
~~~

该容器映射到本机 3307；使用它时将 DB_URL 端口改为 3307，并保持 DB_USER=apiflow、DB_PASSWORD 与容器配置一致。compose.yml 仅启动数据库，不会同时启动前后端。

### 2. 构建并启动后端

~~~bash
./mvnw -f backend/pom.xml clean package
./scripts/dev-backend.sh
~~~

开发启动脚本会读取根目录 .env，优先运行已构建 JAR；没有 JAR 时通过 Maven 启动。修改后端代码后需重新构建并重启。直接运行 java -jar 不会自动读取 .env。

mvnw 优先使用本机 Maven，否则下载并校验 Maven 3.9.11；首次构建需要访问依赖仓库。Flyway 自动迁移，Hibernate 只校验表结构。

### 3. 启动前端

另开终端：

~~~bash
cd frontend
npm ci
npm run dev
~~~

打开 [http://127.0.0.1:5173](http://127.0.0.1:5173)，使用 .env 中配置的管理员账号登录。前端将 /api/ 请求代理到后端 18080，浏览器通过同源 Session 与 CSRF 完成认证。

### 快速启动与停止

完成上述环境配置、后端构建和前端依赖安装后，在项目根目录执行以下命令，同时启动前后端：

~~~bash
./scripts/dev-backend.sh > /tmp/apiflow-backend.log 2>&1 & npm --prefix frontend run dev
~~~

后端在后台运行，日志写入 /tmp/apiflow-backend.log；前端在当前终端运行。访问 [http://127.0.0.1:5173](http://127.0.0.1:5173)。启动前确认服务尚未运行，避免重复启动。

停止前端：在该终端按 **Ctrl + C**。后台后端需另外停止：

~~~bash
lsof -tiTCP:18080 -sTCP:LISTEN | xargs kill
~~~

若前端终端已关闭，可按端口停止前端：

~~~bash
lsof -tiTCP:5173 -sTCP:LISTEN | xargs kill
~~~

以上停止命令会关闭对应端口的监听进程；使用前确认其属于本项目。若修改了服务端口，请使用实际端口。

## 首次使用

1. **创建项目**，点击“配置环境”，配置 Test 的服务地址，例如 default → 被测服务的 HTTP(S) 地址；同时将其主机加入 ALLOWED_HOSTS。
2. **创建接口**，填写服务标识、方法、路径及参数并保存。
3. **创建场景**，选择支持环境，添加 HTTP 步骤及判断、循环、断言和变量提取。
4. **选择环境执行**，或创建 Job 选择场景、统一环境和调度规则。
5. **查看执行记录**，按 Job 名称、状态、触发方式和时间筛选，展开步骤查看详情。

场景列表选择环境执行、编辑页“保存并执行”均在新 Tab 打开独立流程结果页，实时高亮当前步骤；点击节点查看循环迭代、请求响应和断言。执行记录中的多用例 Job 先打开可按状态筛选的用例结果列表，再新 Tab 查看单个用例流程；支持停止整次运行和按快照重跑。历史图形来自运行快照，后续编辑不影响原结果。

场景列表的执行弹窗默认选择 Test-测试；若场景不支持 Test，则选择首个支持环境，执行前可调整。执行记录支持中文 Job 名模糊搜索，拼音输入选字完成后再应用筛选。

接口/场景列表支持项目多选，清空表示全部。Job 和执行记录不设置所属项目。四套环境独立配置，不会将 Test 地址自动复制到其他环境。

项目变量与环境变量均可通过页面维护。常用引用：

| 引用 | 含义 |
| --- | --- |
| ${project.name} | 项目变量中名为 name 的值 |
| ${env.tenant} | 当前环境变量或密钥 |
| ${run.buildId} | 运行参数 |
| ${vars.token} | 场景设置或提取的变量 |
| ${loop.item} / ${loop.index} | 循环项和索引 |
| ${response.status} | 最近 HTTP 响应状态 |
| ${sys.date} / ${sys.dateCompact} | 日期，默认 Asia/Shanghai |
| ${sys.random6} / ${sys.uuid} | 每次执行生成的随机数 / UUID |

完整引用保留 JSON 类型，字符串插值转换为文本。data 为预留命名空间。HTTP 请求参数覆盖示例：

~~~json
{
  "query": {"email": "tester+1@example.com"},
  "headers": {"Accept": "application/json"}
}
~~~

这是 HTTP 步骤的 overrides 内容，查询参数会自动编码，不需要手工拼接 URL。

### 角色与删除规则

| 角色 | 权限 |
| --- | --- |
| 查看 | 查询全部配置和报告 |
| 编辑 | 另可维护接口、场景和 Job，执行测试及删除已结束记录 |
| 项目管理员（所有项目） | 另可管理全部项目及环境 |
| Admin | 另可管理成员、角色、密码及启停账号 |

接口、场景、项目和 Job 的删除受引用或运行状态保护，配置使用逻辑删除。执行记录删除为永久删除，会清理关联明细；批量删除仅选择当前页已结束记录，任一记录不可删除时整批回滚。完整约定见产品文档。

## 测试与验证

~~~bash
./mvnw -f backend/pom.xml test
npm --prefix frontend test
npm --prefix frontend run build
~~~

后端测试使用独立 H2 数据库，覆盖执行引擎、快照、调度、全局权限、资源删除、场景迁移、搜索和批量删除事务。H2 不替代真实 MySQL 的迁移及并发验证。

需要端到端验证时，可在独立开发数据库和已启动后端上运行：

~~~bash
python3 scripts/smoke.py
python3 scripts/roles-smoke.py
~~~

这两个脚本会写入数据：

- smoke.py 默认连接 18080，启动本地 19092/19093 模拟服务，创建项目、账号、接口、场景、Job 和运行，结束时暂停创建的 Job，保留验证数据。需授权 localhost、127.0.0.1，并确保模拟端口空闲。
- roles-smoke.py 验证四角色、已有会话降级和禁用，会创建临时账号与空项目，结束时禁用账号、删除项目。支持 API_BASE；自定义管理员用户名时需核对脚本登录配置。

不要将集成脚本当作只读检查。更完整的协议、限制和验证边界见技术文档。

## 部署与维护

- 前后端分别提供 Dockerfile；前端 nginx 将 /api/ 转发至 backend:8080，部署时需建立对应网络及服务名。
- 生产采用 HTTPS 同源反向代理，设置 SERVER_SERVLET_SESSION_COOKIE_SECURE=true，并管理 Session Cookie、数据库备份和出站访问范围。
- HTTP 目标需精确匹配部署级 ALLOWED_HOSTS，不跟随重定向。应用层校验不能替代出站网络策略。
- 当前单进程将用例手动执行与巡检分池：手动池默认 4 条并发、巡检池默认 4 条并发，独立扫描与占用计数；可通过 MANUAL_EXECUTION_THREADS / INSPECTION_EXECUTION_THREADS 调整（均须大于 0）。Job 立即执行和 Job 快照重跑仍使用巡检池，普通用例重跑使用手动池。每条运行内场景串行；同一 Job 不重叠，已有活跃运行时新触发记为跳过。暂停不取消当前运行。
- 默认每小时分批清理：正文保留 30 天，已结束运行及明细保留 180 天；当前不提供项目级配置界面。
- SECRET_KEY 用于已有环境和历史快照解密，不能直接替换而不迁移密文；当前无版本化轮换界面。
- 当前最新迁移为 V15。历史 V11 包含当时已授权的开发数据重置，旧库升级前需核对迁移状态并备份；不要将它当作日常清理命令。

OpenAPI 复杂引用与合并、数据集导入、通知、公共子场景、任意拓扑自由连线画布、单 Job 场景并发配置等属于后续规划。容量及生产多实例表现需专项验证。

## 常见问题

| 问题 | 排查方向 |
| --- | --- |
| 前端 API 无法连接 | 确认后端启动、PORT 和 Vite 代理端口一致；代理规则保持 ^/api/，避免拦截 /apis 页面 |
| 登录失败或写请求被拒绝 | 核对账号密码及启用状态；自定义客户端应维护 Session Cookie、获取 CSRF 并在登录后刷新 token |
| 目标主机未授权 | 将实际主机加入 ALLOWED_HOSTS 并重启后端，不要填写协议、路径或端口 |
| 环境未配置服务地址 | 检查接口 service 与该项目所选环境 services 的键一致；跨项目请求检查接口项目的同编码环境 |
| 执行时缺少变量 | 检查变量命名空间、执行环境、运行参数以及提取步骤是否先执行 |
| 删除被引用或运行中资源失败 | 先解除场景/Job 引用，或取消并等待运行结束；不会自动破坏关联配置 |
| 密钥无法解密 | 核对部署 SECRET_KEY 是否改变，使用原密钥或完成密文迁移 |


### 数据大盘演示数据

可选脚本 `scripts/dashboard-demo.py` 用于构造五人协作演示数据，仅请求本地模拟接口。先在一个终端运行 `python3 scripts/dashboard-demo.py serve`（默认监听 127.0.0.1:19100），另一个终端运行 `python3 scripts/dashboard-demo.py seed`。需已启动平台、配置根目录 .env 的 Admin 凭据，并在 ALLOWED_HOSTS 中允许 127.0.0.1。

脚本创建专用演示项目、Test/Pre 环境、1 个模拟 API、test01–test05 五个 EDITOR 账号和 30 条用例（16 条接口用例、14 条场景用例）。由对应账号真实创建和执行，预期生成 15 条成功、8 条断言失败、7 条未执行用例，保留在大盘中；接口用例手动验证仍不进入执行记录列表。创建时间为实际时间，不修改历史时间。

随机登录密码与资源 ID 保存在未纳入 Git 的 `.runtime/dashboard-demo.json`（仅当前用户可读写）。重复 seed 依据此清单恢复，不重置已有账号密码；首次运行若用户名已存在则停止。保留清单以防重复创建。模拟服务需保持运行才能重跑用例；在服务终端 Ctrl+C 可关闭，历史大盘结果保留。无需演示数据时，按清单解除引用并删除用例/API/项目、删除终态记录，并在成员页禁用账号。


### AI 接口测试 Skill

[apiflow-api-testing](skills/apiflow-api-testing/SKILL.md) 提供项目/API 发现、接口与场景用例创建、巡检 Job、异步执行和结果分析流程。附 Python 标准库客户端，自动处理 Cookie、CSRF 和结果轮询；平台地址、用户名、密码通过 APIFLOW_BASE_URL、APIFLOW_USERNAME、APIFLOW_PASSWORD 注入，凭据不写入 Skill。完整 payload 见 Skill 的 references 目录。

## Mock 服务

Mock 已集成到 API Flow 现有前后端，在左侧 **Mock 服务 → Mock 配置 / 调用日志** 使用，无需另起服务或登录。无服务空间，配置不关联项目、环境、Account、用例或巡检任务。

- 管理页面：`/mock/config`、`/mock/logs`（本地通常为 `http://127.0.0.1:5173`）。
- 管理 API：`/api/v1/mock/**`，复用平台登录、CSRF 与全局查看/编辑权限。
- 实际调用：`http://127.0.0.1:18080/mock-api/{接口路径}`（端口跟随平台），不要求平台登录。
- 数据由 Flyway V17 在平台数据库创建 Mock 专用表，不创建空间或独立成员表。

新增接口、设置响应规则后即可调用。支持条件匹配、默认兜底、延迟、Curl 导入、调试与脱敏日志。详细配置见 [Mock 使用与技术说明](doc/mock-service.md)。
