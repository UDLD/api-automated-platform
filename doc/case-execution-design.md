# 用例、执行与巡检技术方案

更新日期：2026-12-13。本文依据当前实体、Flyway 迁移和执行代码编写，供研发理解数据模型、调试执行问题及评估后续扩展。覆盖接口用例、场景用例、手动执行、巡检 Job、报告与大盘；整体技术栈见 [技术设计](trd.md)，页面规则见 [产品说明](product.md)。

## 1. 先理解五个对象

| 对象 | 含义 | 存储 |
| --- | --- | --- |
| 接口 API | HTTP 请求模板，不代表一次测试 | `definition`，kind=API |
| 用例 Case | 请求、断言及流程的可编辑定义 | `definition`，kind=SIMPLE_CASE 或 SCENARIO |
| 巡检 Job | 选择哪些用例、在哪个环境、什么时候运行 | `inspection_job` |
| 运行 Run | 一次执行任务，保存冻结配置与总体状态 | `job_run` |
| 执行报告 | 一次运行中各用例、各步骤的实际结果 | `scenario_run` → `step_run` → `execution_payload` |

一个用例可以手动执行，也可以被多个 Job 引用；一次运行可以只执行一个用例，也可以执行一个 Job 中的多个用例。**Job 是配置，Run 是发生过的一次执行，两者不可混为一张记录。**

接口用例只包含一个启用的 HTTP 步骤；场景用例允许顺序、判断、循环等步骤树。两类用例共用保存、快照、队列、执行引擎及报告存储，不另建两套执行系统。

接口和用例均保存即生效，没有发布流程。数据库 `version`、API 返回的 `revision` 用于并发更新检查，不能理解为业务发布版本。

## 2. 总体架构

```mermaid
flowchart LR
  UI[React 页面] --> API[Spring MVC API]
  API --> Catalog[Catalog 定义校验与快照]
  API --> RS[RunService 事务与状态管理]
  Catalog --> DB[(MySQL)]
  RS --> DB
  Worker[Worker 每秒扫描] --> RS
  Worker --> Engine[Engine 执行步骤树]
  Engine --> Target[被测 HTTP 服务]
  Engine --> Report[ReportStore 进度与报告]
  Report --> DB
  UI --> Query[运行查询与 DashboardController]
  Query --> DB
```

当前为 Spring Boot 单体，使用 JPA 和部分 JDBC；没有 Redis 队列、MQ、Quartz 或独立执行集群。`job_run` 中的 QUEUED 行就是持久任务队列，Worker 在线程池中执行。

## 3. 数据库表关系

以下为**逻辑关联**：迁移没有为这些关系建立物理外键，关联合法性、引用保护及删除顺序由应用服务维护。JSON 内的 ID 也不是数据库外键。

```mermaid
erDiagram
  definition ||--o{ definition : project_id
  definition ||--o{ environment_account : environment_id
  environment_account ||--o{ account_token_cache : configuration_generations
  definition }o--o{ inspection_job : scenario_ids_JSON
  inspection_job o|--o{ job_run : job_id
  inspection_job ||--o{ schedule_gap : job_id
  job_run ||--o{ scenario_run : run_id
  definition ||--o{ scenario_run : scenario_version_id
  scenario_run ||--o{ step_run : scenario_run_id
  step_run ||--o| execution_payload : step_run_id
  platform_account ||--o{ definition : created_by_username
  platform_account ||--o{ inspection_job : created_by_username
```

图中 `definition` 的自关联表示项目拥有接口、环境和用例。HTTP 步骤还通过 `document.steps[*].apiId` 引用 API；一个场景可跨多个项目引用 API。

### 3.1 definition：统一资源定义

| 字段 | 类型/约束 | 用途 |
| --- | --- | --- |
| id | BIGINT，自增主键 | 稳定资源 ID |
| project_id | BIGINT，可空 | API、用例、环境所属项目；PROJECT 本身不依赖上级项目 |
| kind | VARCHAR(255)，非空 | PROJECT / ENVIRONMENT / API / SIMPLE_CASE / SCENARIO |
| name | VARCHAR(255)，非空 | 资源名称 |
| document | LONGTEXT，非空 | JSON 文档；不是 MySQL JSON 列 |
| environment_code | VARCHAR(255)，可空 | 环境行使用 Test / Pre / Pro / Res |
| deleted | BOOLEAN，默认 false | 逻辑删除 |
| created_at / created_by | DATETIME(6) / VARCHAR(255) | 实际创建时间与创建用户名 |
| updated_at / updated_by | DATETIME(6) / VARCHAR(255) | 更新审计信息，后端透传，部分列表隐藏 |
| version | BIGINT，JPA @Version | 并发更新检查 |

索引：`ix_definition_project(project_id,kind,id)`；唯一索引 `ux_project_environment(project_id,kind,environment_code)` 防止同项目重复固定环境。非环境行通常不设置 environment_code。

统一定义表减少两类用例的 CRUD 重复代码；步骤结构可以迭代而不频繁改表。代价是 API 引用、步骤关系、Job 用例列表等需要业务代码解析和验证，无法完全依赖关系型约束或普通索引查询。

### 3.2 inspection_job：巡检配置

| 字段组 | 字段 | 用途 |
| --- | --- | --- |
| 身份 | id、name、deleted | Job 主键、名称和逻辑删除标记 |
| 用例选择 | scenario_ids LONGTEXT | 有序 JSON ID 数组，可混合接口用例和场景用例；1–100 个，不允许重复 |
| 运行配置 | environment_code、params_json | 统一环境编码、运行参数 JSON |
| 调度 | schedule_type、interval_seconds、cron_expression、zone_id | INTERVAL 或 CRON；默认 Asia/Shanghai |
| 下次触发 | enabled、next_fire_at | 是否调度、下一个计划时间 |
| 并发控制 | active_run_id | 当前排队/运行中的 Run，防止同一个 Job 重叠 |
| 执行策略 | timeout_seconds、fail_fast | 总超时 1–1800 秒；失败后是否停止后续用例 |
| 执行身份 | owner_username | 定时触发使用的账号；编辑保存时更新为当前操作者，不是资源隔离条件 |
| 审计/并发 | created_by、created_at、updated_by、updated_at、version | 创建、更新信息和乐观锁 |

索引：`ix_job_due(enabled,next_fire_at)`。当前 Worker 实现仍使用 `findAll()` 扫描 Job，尚未改为利用该索引的到期分页查询。

遗留 `project_id`、`environment_id`、`scenario_environments_json` 为兼容字段，当前 Job 不归属具体项目，保存时分别清空或写入 `{}`，不再用于选择项目环境。

### 3.3 job_run：一次运行及冻结快照

| 字段 | 说明 |
| --- | --- |
| id | Run ID，前端结果页 `/runs/{id}/flow` 使用此 ID |
| job_id | 来自 Job 时填写；用例手动运行和历史重跑可为空 |
| name、owner_username | 执行时名称、执行账号 |
| environment_code | 本次选定的环境编码 |
| trigger_type | MANUAL / SCHEDULED / RERUN |
| scheduled_at | 定时触发对应的计划时间；不是实际开始时间 |
| idempotency_key | Job 立即执行可选幂等键 |
| status | QUEUED / RUNNING / PASSED / FAILED / SKIPPED / CANCELED / INTERRUPTED |
| created_at、started_at、finished_at、heartbeat_at | 创建、实际开始、结束、最近心跳 |
| cancel_requested | 协作取消标记 |
| total_count、passed_count、failed_count、skipped_count | 用例级汇总；不是 HTTP 请求数或步骤数 |
| timeout_seconds | 本次总超时限制 |
| snapshot LONGTEXT | 本次冻结的用例、API、环境、参数等执行输入 |
| result LONGTEXT | 用例级结果摘要，不含完整 steps |
| error_summary | 运行级错误摘要，应用截断至 250 字符 |
| hidden_from_history | 接口用例直接手动验证及其历史重跑为 true；入库但不进执行记录列表 |
| version | JPA 乐观锁版本 |

关键索引与约束：

- `UNIQUE(job_id,scheduled_at)`：同 Job 同计划时间不能重复创建运行。
- `ux_job_run_idempotency(job_id,idempotency_key)`：同 Job 的显式幂等键去重。
- `ix_run_queue(status,heartbeat_at,id)`：队列与超时检测访问路径。
- `ix_run_history(hidden_from_history,created_at,id)`：执行历史筛选。
- `ix_run_owner_created(owner_username,created_at,id)`：保留索引，当前全局查询不以创建人隔离。

遗留 project_id 与早期项目范围幂等约束不承担当前全局 Job 语义。**手动用例执行没有通用幂等键；历史重跑也不等同于重新触发原 Job。**

### 3.4 scenario_run：一次运行里的一个用例

| 字段 | 说明 |
| --- | --- |
| id | 用例执行明细 ID，与用例定义 ID 不同 |
| run_id | 所属 job_run.id |
| scenario_version_id | 实体字段名为 scenarioId；当前保存 definition.id，可指向两类用例 |
| name、status、error_summary | 执行时用例名称、状态和错误摘要 |

唯一约束：`UNIQUE(run_id,scenario_version_id)`，同一次运行内每个用例一条记录。未开始执行的后续用例可能没有 scenario_run 行，通过运行汇总体现未完成数量。

`scenario_version_id` 是历史命名，不表示还有“场景发布版本表”。SIMPLE_CASE 也落在此表；读报告时不要仅按 SCENARIO 理解。

### 3.5 step_run：一次动态步骤调用

| 字段 | 说明 |
| --- | --- |
| id | 数据库步骤执行 ID，即响应中的 stepRunId |
| scenario_run_id | 所属用例执行 |
| step_key | 本次步骤调用 UUID，全局唯一 |
| parent_key | 动态父步骤的 step_key，用于识别分支/循环调用关系 |
| step_id | 用例文档中的静态步骤 ID |
| iteration | 当前层循环迭代序号，从 0 开始；非循环也可能为 0 |
| status、duration_ms | 实际步骤状态、耗时 |
| detail LONGTEXT | JSON 摘要，包含类型、名称、开始结束时间、错误等；请求响应拆到 payload |

索引：`UNIQUE(step_key)`、`ix_step_scenario(scenario_run_id,id)`。

必须区分静态 ID 与动态 key：一个 HTTP 步骤 `query_order` 在 FOREACH 中执行 3 次，会产生 3 条 step_run，step_id 相同，step_key、数据库 id 不同。嵌套循环不能只凭 iteration 判断归属，应结合 parent_key。

### 3.6 execution_payload：步骤正文

`id` 为主键，`step_run_id` 唯一关联一次动态调用；`document LONGTEXT` 存脱敏后的 request、response、extracts、assertions。不是每条步骤都必然存在正文：RUNNING 状态不创建正文；中断发生在步骤完成前时也可能没有正文。

拆表使流程图和运行列表读取轻量摘要；查看某一步时才请求正文，还可以独立清理大体积数据。

### 3.7 辅助表

| 表 | 用途 |
| --- | --- |
| schedule_gap | 记录调度落后超过 60 秒时合并跳过的计划区间：job_id、missed_from、missed_to、missed_count |
| platform_account | username 唯一、BCrypt password_hash、全局 role、enabled、version；创建人按用户名记录，不是账号外键 |
| audit_log | 记录操作账号、动作、资源和时间，用于辅助追踪 |
| flyway_schema_history | Flyway 管理的数据库迁移历史 |

## 4. 用例文档与环境解析

### 4.1 两类用例共用协议

以下为接口用例文档示意，API ID 仅为占位示例：

```json
{
  "supportedEnvironments": ["Test", "Pre"],
  "variableTimezone": "Asia/Shanghai",
  "variables": {"requestNo": "${sys.uuid}"},
  "steps": [{
    "id": "request",
    "type": "HTTP",
    "apiId": 100,
    "projectId": 10,
    "overrides": {"query": {"requestNo": "${vars.requestNo}"}},
    "assertions": [{"source": "STATUS", "operator": "EQ", "expected": 200}],
    "extract": [{"name": "orderId", "source": "BODY", "path": "$.data.id"}]
  }]
}
```

场景沿用 steps，增加 IF 的 then/else、FOREACH/POLL 的 children，以及顶层 finally。接口用例不允许分支、子步骤、非空 finally，也不支持失败后继续。

`ScenarioValidator` 校验步骤 ID 全树唯一、类型、嵌套及数量；`Catalog` 校验引用的 API、项目与环境，接口用例所属项目自动取选中 API 的所属项目。

### 4.2 固定环境与跨项目 HTTP

每个项目固定四行 ENVIRONMENT：Test、Pre、Pro、Res。环境 JSON 中 services 保存服务名到基础 URL 的映射，variables 保存普通变量，secrets 保存 AES-GCM 加密值。

例如场景属于项目 A，但 HTTP 步骤引用项目 B 的 API，选择 Pre 执行时：

1. 场景必须声明支持 Pre。
2. 快照构建查出 A 的 Pre，供场景上下文使用。
3. 对该 HTTP 步骤查出 B 的 Pre，将其环境 ID 注入执行快照。
4. HTTP 执行期间临时切换 env/services 到 B 的 Pre；完成或异常后恢复场景上下文。

前端不能通过步骤 environmentId 绕过统一环境选择；保存用例时去除该字段，由后端创建快照时重新计算。

### 4.3 上下文与变量

| 命名空间 | 来源/作用 |
| --- | --- |
| env | 当前环境变量与解密后的密钥；HTTP 执行期间可能切换到接口项目环境 |
| project | 场景所属项目 document.variables |
| run | 手动执行参数或 Job params |
| vars | 用例自定义变量、SET_VARIABLE 和提取值；每个用例重新初始化 |
| sys | 每次用例执行初始化日期、时间戳、UUID、随机数 |
| response | 最近一次 HTTP 响应，供后续判断、提取和断言使用 |
| loop | 当前循环 item/index；嵌套结束时恢复上一层 |
| data | 预留的数据上下文，Worker 当前初始化为空对象 |

表达式通过受限解析器递归替换，不执行任意 JavaScript。不同命名空间显式访问，不应假定 env、vars、run 会自动互相覆盖。`${sys.uuid}` 等值在同一次用例执行内保持稳定，重跑会重新生成；快照相同不保证动态值或远端业务状态相同。

## 5. 手动执行与不可变快照

```mermaid
sequenceDiagram
  participant UI as React
  participant API as ApiController
  participant RS as RunService
  participant C as Catalog
  participant DB as MySQL
  participant W as Worker
  participant E as Engine
  UI->>API: POST /scenarios/{id}/runs 或 /simple-cases/{id}/runs
  API->>RS: manual(id, environmentCode, params)
  RS->>C: 校验角色、用例、支持环境及 API 引用
  C-->>RS: 用例/API/环境冻结副本
  RS->>DB: 写入 QUEUED job_run 与 snapshot
  API-->>UI: 202 + runId
  W->>DB: 扫描 QUEUED，锁定并认领
  W->>E: 使用 snapshot 初始化上下文
  E->>DB: 经 ReportStore 写开始/结束进度
  W->>RS: finish 状态与汇总
  RS->>DB: 写终态、结束时间、释放 active_run_id
  UI->>API: 轮询摘要、按需请求步骤正文
```

示意中的 Engine 写数据库实际经 `Context.progress → RunService.heartbeat → ReportStore` 完成；Engine 自身不依赖 Repository。

### 5.1 快照冻结哪些内容

`RunService.createGlobal()` 保存：

- scenarios：用例 ID、类型、项目、名称、document、执行环境副本及项目变量。
- apis：实际引用的 API 文档，按 API ID 建索引。
- stepEnvironments：各 HTTP 步骤目标项目的同编码环境副本。
- params、environmentCode、referencedProjects。
- Job 触发时追加 job 元信息及 failFast。

环境 secrets 在快照里仍为加密值，Worker 执行时才解密。快照不是公开 API 的完整返回对象；`GET /runs/{id}/flow` 仅提取图形白名单字段，不返回环境密钥、请求覆盖及条件操作数。

**编辑用例、接口、环境不会修改已创建运行的 snapshot。** 新运行读取最新保存定义；“按快照重跑”复用旧 snapshot，但重新检查当前用例存在、支持环境、项目可用与执行权限。

### 5.2 结果页行为

场景列表选择环境执行、编辑页保存并执行后，在新 Tab 打开 `/runs/{id}/flow`。点击事件中预开 Tab，再提交异步请求，成功跳转、失败关闭，避免弹窗拦截。执行记录中，多用例 Job 先打开 /runs/{id}/cases 用例结果列表，支持执行状态和名称筛选；从列表在新 Tab 打开 /runs/{id}/flow?caseId={caseId}。单用例运行直接进入流程页。

接口用例直接验证仍入 job_run，只是 hidden_from_history=true，常规历史列表隐藏；Job 中执行接口用例正常显示，数据大盘也纳入手动验证结果。

## 6. 执行引擎与结果状态

### 6.1 Worker 的职责

Worker 采用独立的手动调度扫描线程和后台调度扫描线程，每秒分别提交对应类型的 QUEUED 运行。后台线程另处理到期 Job 和 RUNNING 心跳检测。手动池默认 4 并发、巡检池默认 4 并发，各自维护 submitted 集合；可用 MANUAL_EXECUTION_THREADS / INSPECTION_EXECUTION_THREADS 调整正整数容量。普通用例直接执行及重跑进入手动池；Job 立即执行、定时执行及 Job 快照重跑进入巡检池。Job 重跑虽然 job_id 为空，仍通过 snapshot.job 识别。

一类积压或占满不会消耗另一类工作线程，也不会阻止其独立扫描；但数据库、CPU、网络等资源仍共享。一个运行中的用例按选择顺序串行执行，步骤树也串行解释。

`RunService.claim()` 在短事务中对 job_run 加悲观写锁，只允许 QUEUED → RUNNING，写 started_at/heartbeat_at。远端 HTTP 不放在数据库长事务内执行。

### 6.2 步骤执行算法

| 类型 | 当前执行语义 |
| --- | --- |
| HTTP | API 模板与 overrides 合并、解析变量、检查目标主机、发请求、提取和断言 |
| IF | 计算 condition，只解释 then 或 else；未命中分支不创建步骤执行行 |
| FOREACH | collection 必须为数组，最多 100 项；每次设置 loop，解释 children |
| POLL | 执行 children 后判断 until；未满足按 intervalMs 等待；受 maxIterations 和 timeoutMs 双重限制 |
| SET_VARIABLE | 解析 value 后写 vars[name] |
| WAIT | 分片等待并持续检查取消、超时和心跳 |
| TERMINATE | 通过 Halt 提前结束，结果可为 PASSED / FAILED / SKIPPED |

每次动态调用先生成 UUID，创建 RUNNING 记录并上报；执行结束或异常后写状态、耗时与结束时间，再次上报。停用步骤直接跳过，不生成实际调用行。

HTTP overrides 对 headers/query 等对象按一层键合并；非对象直接覆盖，不能假设是任意深度 JSON 合并。query 由 URLEncoder 编码，字符串值中的 `+` 等字符无需手工拼接到 URL。

HTTP 连接超时 5 秒，请求默认超时 10 秒且不超过当前执行剩余时间；单次响应上限 1 MiB。不自动跟随重定向。ALLOWED_HOSTS 为逗号分隔的精确主机白名单，同时检查协议和解析地址。断言不通过产生 FAILED，而不是仅凭 HTTP 2xx 判断整个用例成功。

### 6.3 失败、清理与超时

- 场景步骤默认失败即停止；onFailure=CONTINUE 可继续后续步骤，但 c.failed 保留，最终仍判 FAILED。
- 顶层 finally 在正常、失败、取消后尝试执行；进入清理时单独给予 10 秒预算，忽略用户取消标记，但仍受清理期限约束。不能视为无条件可靠的外部资源补偿。
- 单个用例主流程预算不超过 600 秒，同时受运行总预算限制；Job 总预算最多 1800 秒。
- 静态步骤最多 500 个，嵌套深度最多 10 层；每个用例动态步骤最多 10000 次。
- 不自动重试 HTTP，也不自动重跑中断运行，以免重复产生业务副作用。

### 6.4 运行状态机

```mermaid
stateDiagram-v2
  [*] --> QUEUED
  QUEUED --> RUNNING: claim 加锁认领
  QUEUED --> CANCELED: 排队时取消
  RUNNING --> PASSED: 正常完成
  RUNNING --> FAILED: 断言/配置/超时/清理异常
  RUNNING --> CANCELED: 检测到取消请求
  RUNNING --> INTERRUPTED: 心跳超过90秒
  RUNNING --> SKIPPED: 引擎返回跳过
```

Job 触发阶段还可直接创建终态：同 Job 已有 active_run_id 时创建 SKIPPED；定时触发的配置/身份校验失败可创建 FAILED。此类运行没有真实步骤，不应根据失败数量推断一定存在 HTTP 失败明细。

finish 只接收尚在 QUEUED/RUNNING 的运行，防止迟到结果覆盖已结束状态；若 cancel_requested=true，最终运行优先标记 CANCELED。passed_count/failed_count 按用例结果统计，其余数量计入 skipped_count，因此该字段也包含尚未执行或取消的剩余用例，并非全部都执行过 SKIPPED 步骤。

## 7. 巡检调度、幂等与互斥

```mermaid
sequenceDiagram
  participant W as Worker
  participant RS as RunService
  participant DB as MySQL
  W->>RS: trigger(jobId, SCHEDULED, expected=nextFireAt)
  RS->>DB: SELECT Job FOR UPDATE
  RS->>RS: 校验 enabled 与 expected 是否仍匹配
  alt 计划已落后超过60秒
    RS->>DB: 写 schedule_gap，推进 next_fire_at
  else 正常到期
    RS->>RS: 推进 next_fire_at，构建最新快照
    alt 已有 active_run_id
      RS->>DB: 保存 SKIPPED 运行
    else 可执行
      RS->>DB: 保存 QUEUED 运行并设置 active_run_id
    end
  end
```

### 7.1 保存、启用和触发

1. 保存 Job 校验 1–100 个不重复用例、统一环境支持、执行账号权限、引用服务配置、调度表达式和超时。
2. INTERVAL 间隔为 10 秒至 30 天；CRON 使用 Spring CronExpression，按 zoneId 计算。预览返回未来 5 次计划时间。
3. 启用时重新校验配置并从当前时间计算 next_fire_at；暂停清空下一计划，不取消正在执行的运行。
4. 定时触发按 Job owner_username 检查当前角色；手动立即执行使用当前操作者。账号降级/禁用后不能继续以旧权限调度。
5. 同 Job 的 active_run_id 覆盖排队及运行阶段；finish 仅在匹配当前运行时释放。

### 7.2 两种去重边界

- 定时触发：Job 悲观锁 + expected next_fire_at 校验 + UNIQUE(job_id,scheduled_at)，避免同一计划重复提交。
- 立即执行：可传 `Idempotency-Key`，同 Job 同 key 返回已有运行；不传 key 不提供请求级去重，但仍受同 Job 不重叠约束。

历史 `/runs/{id}/rerun` 创建独立 RERUN 运行，不设置原 job_id，不占原 Job 的 active_run_id。不能将 Job 防重叠解释为“所有来源都不会同时请求同一接口”。

### 7.3 错过计划和进程故障

- 计划落后超过 60 秒，按区间写 schedule_gap 并推进下一触发时间，不逐次补跑错过请求。CRON 合并扫描有 100000 次上限。
- QUEUED 行已持久化，进程恢复后可重新扫描认领。
- RUNNING 超过 90 秒无心跳标记 INTERRUPTED，不自动重投。HTTP 等待与 WAIT 会检查上下文，checkpoint 最多约每秒刷新心跳。
- 心跳超时依赖存活的 Worker 继续扫描；整个服务停机期间无法实时判定，要等服务恢复。

当前是单进程实现。数据库锁有助于并发提交和认领，但尚未提供完整的多实例租约、fencing token、集群容量控制与可靠补偿，不应直接宣称已实现分布式执行或 exactly-once 业务请求。

## 8. 进度入库与可视化查询

### 8.1 四层存储如何协作

| 时机 | 数据变化 |
| --- | --- |
| 接受请求 | job_run 写 QUEUED 和 snapshot |
| 开始用例/步骤进度 | upsert scenario_run；按 step_key upsert RUNNING step_run |
| 步骤结束 | 更新原 step_run 行为终态，拆出 payload；不会为同一次调用新增第二行 |
| 心跳保存结果 | job_run.result 仅保存用例级摘要 |
| 运行结束 | 写总体状态/计数/结束时间，收敛残留 RUNNING 步骤，释放 Job 活跃运行 |
| 页面读取 | 先读运行及步骤摘要，再按 stepRunId 请求正文 |

终态步骤重复上报不再覆盖；运行中同一个 step_key 可以更新直至完成。finishOpenSteps 将残留 RUNNING 收敛为运行终态，若运行 PASSED 则标为 SKIPPED。读取步骤时用实体 status 覆盖 detail JSON 旧值，避免中断后仍显示蓝色运行态。

### 8.2 关键接口

以下路径均以 `/api/v1` 为前缀。

| 接口 | 说明 |
| --- | --- |
| POST /projects/{project}/simple-cases、POST /projects/{project}/scenarios | 保存新用例 |
| PUT /projects/{project}/simple-cases/{id}、PUT /projects/{project}/scenarios/{id} | 修改用例，携带 revision；场景可迁移所属项目 |
| POST /simple-cases/{id}/runs 或 /scenarios/{id}/runs | 手动执行，body 包含 environmentCode、可选 params；返回 202 |
| POST /inspection-jobs、PATCH /inspection-jobs/{id} | 创建/修改 Job，修改携带 version |
| POST /inspection-jobs/{id}/enable 或 /pause | 启用/暂停 |
| POST /inspection-jobs/{id}/runs | 立即执行，支持 Idempotency-Key；返回 202 |
| POST /schedules/preview | 调度预览 |
| GET /runs、GET /runs/{id} | 历史列表、运行与报告详情 |
| GET /runs/{id}/flow | 从快照提取流程结构 |
| GET /scenario-runs/{id}/steps | 分页步骤，当前每页 50 |
| GET /step-runs/{id}/payload | 正文；运行中 pending=true，不存在时 expired=true |
| POST /runs/{id}/cancel、POST /runs/{id}/rerun | 取消、按快照重跑 |
| DELETE /runs/{id}、POST /runs/batch-delete | 单条/批量永久删除终态运行 |
| GET /dashboard | 用例统计、人员分布、最新失败清单 |

### 8.3 前端流程图

ExecutionCasesPage 以快照用例集合生成完整结果列表，每秒轮询至终态，保留尚未开始的用例并支持状态筛选。ExecutionFlowPage 每秒轮询至终态；指定 caseId 后固定当前用例，默认跟随该用例最深层 RUNNING 叶子步骤。节点按静态 step_id 汇总动态调用次数，点击后按 stepRunId 切换不同迭代详情。主流程与 finally 分开展示，未命中分支、停用或提前结束节点显示未执行。

正文查询仅在步骤结束后启用，缓存键包含步骤状态，防止把 RUNNING 时的 pending 缓存为最终结果。大盘跳转可携带 `?caseId={id}` 直接选择 Job 中对应的用例。

## 9. 数据大盘为什么这样统计

大盘统计的是**当前用例的最近结果**，不是一段时间内所有请求的通过率。

1. 从未删除的 SIMPLE_CASE/SCENARIO 定义获得当前用例集合。
2. 在 scenario_run 关联 job_run 后，排除运行级和用例级 QUEUED/RUNNING。
3. 按用例 ID 分区，按 job_run.created_at、job_run.id、scenario_run.id 倒序取首条。
4. 无结果为 UNEXECUTED；成功率 = PASSED / (PASSED + FAILED)，分母为 0 返回 null。
5. 包含 hidden_from_history 手动验证；取消、中断和跳过单列，不计成功率。

创建人、类型、创建日期筛选作用于用例集合；创建日期不限制“最近结果”搜索区间。全局项目/API/用例总数不随下方筛选改变。名称与状态筛选只影响清单，清单默认筛选 FAILED。删除运行或保留期清理后，最近结果会回退到剩余报告，或变为未执行；没有单独保存永久的“最后一次结果”字段。

Job 在构建快照前校验失败、或因重叠跳过，可能只有运行级终态而无 scenario_run；这类事件不会自动替换各用例最近结果，要结合执行历史排查。

## 10. 删除、保留期与安全

- 定义和 Job 逻辑删除；ProjectService 检查 API/用例引用、Job 引用和活跃运行，避免删除仍被使用的资源。
- 执行记录只允许终态永久删除，顺序为 payload → step_run → scenario_run → job_run。批量最多 100 条，在同一事务中完成，任一失败整批回滚。
- Maintenance 启动 60 秒后首次运行，此后每小时执行；清理完成超过 30 天的正文（每轮最多 500 条），超过 180 天的终态运行（每轮最多 100 条）。这是分批清理，不能保证达到期限后立即全部消失。
- 环境密钥使用 SECRET_KEY 派生的 AES-GCM 密钥加密；报告按敏感字段名与敏感值脱敏。SECRET_KEY 更换需有密钥迁移方案，否则旧密文快照也可能无法解密。
- 全局角色为 VIEWER / EDITOR / PROJECT_ADMIN / ADMIN。查看报告与大盘向所有有效成员开放；编辑和执行需要 EDITOR 及以上，项目/环境管理需要 PROJECT_ADMIN 及以上，成员管理需要 ADMIN。

## 11. 调试时如何串起一次执行

以下为只读 SQL 模板，`:run_id`、`:case_id` 应替换为待查 ID；查询 snapshot 或正文前注意其中可能存在配置和敏感业务信息，不直接复制到公开日志。

```sql
-- 1. 运行是否排队、心跳是否停止、是否收到取消请求
SELECT id, job_id, status, environment_code, created_at, started_at,
       finished_at, heartbeat_at, cancel_requested, error_summary
FROM job_run WHERE id = :run_id;

-- 2. 运行内实际开始过哪些用例
SELECT id, scenario_version_id AS case_id, name, status, error_summary
FROM scenario_run WHERE run_id = :run_id ORDER BY id;

-- 3. 静态步骤有哪些动态调用：同 step_id 可出现多次
SELECT s.id, s.step_id, s.step_key, s.parent_key, s.iteration,
       s.status, s.duration_ms
FROM step_run s JOIN scenario_run c ON c.id = s.scenario_run_id
WHERE c.run_id = :run_id AND c.scenario_version_id = :case_id
ORDER BY s.id;

-- 4. Job 下一计划与活跃运行；不要直接 SQL 清空 active_run_id
SELECT id, enabled, next_fire_at, active_run_id, owner_username
FROM inspection_job WHERE id = :job_id;
```

| 现象 | 优先检查 |
| --- | --- |
| 一直 QUEUED | Worker 是否启用、线程池是否已占满、是否有异常日志 |
| 不再定时执行 | enabled、next_fire_at、schedule_gap、owner 当前权限、环境/引用是否有效 |
| Job 不重叠但很多 SKIPPED | 上一轮 active_run_id 是否仍在执行，间隔是否小于执行耗时 |
| HTTP 目标未授权 | ALLOWED_HOSTS 是否包含 API 项目所选环境的精确主机名 |
| 用例定义修改后历史结果没变 | 正常快照行为，创建新运行后比较 |
| HTTP 200 但用例失败 | 断言、提取路径、后续步骤和 finally 错误 |
| 图形有节点但没有执行明细 | 分支未命中、停用、提前结束或用例尚未开始 |
| 正文显示 pending/expired | 步骤尚未完成、完成前中断、保留期清理或正文记录不存在 |
| 大盘和执行记录数量不同 | 大盘按当前用例最近结果；历史列表按 Run 且隐藏直接接口验证 |

## 12. 设计取舍与后续演进

当前实现适合单体部署与中小规模用例管理，以下为建议，不是已完成能力：

| 当前取舍/边界 | 后续方向 |
| --- | --- |
| LONGTEXT JSON 保存步骤和 Job 用例 ID | 高查询量时增加规范化引用表，保留 JSON 为执行协议 |
| Worker 全量扫描 Job 与队列，单进程手动/巡检默认各 4 并发 | 到期分页查询、运行租约与独立执行节点；容量验证后再引入消息队列 |
| 热路径多次上报完整步骤列表，报告再幂等落库 | 增量事件、批量写入、限制单次结果体积 |
| 多实例及事务重试机制不完整 | 明确 Job/Run 锁顺序，处理死锁重试；加入 fencing 和中断恢复审计 |
| 大盘取得每个用例一行后在内存聚合分页 | 大规模时将筛选聚合下推数据库，评估 scenario_run 用例/运行索引和最新结果投影 |
| 最近结果会受报告删除影响 | 如业务要求长期稳定统计，维护独立最新结果表与历史指标快照 |
| finally 为有限时间尽力执行 | 对有副作用业务提供幂等键、补偿任务及人工介入入口 |

## 13. 代码与迁移阅读入口

| 主题 | 文件 |
| --- | --- |
| 定义与校验 | [Catalog.java](../backend/src/main/java/com/apiflow/Catalog.java)、[ScenarioValidator.java](../backend/src/main/java/com/apiflow/ScenarioValidator.java) |
| 变量与表达式 | [CaseVariables.java](../backend/src/main/java/com/apiflow/CaseVariables.java)、[Expression.java](../backend/src/main/java/com/apiflow/Expression.java) |
| 执行事务与快照 | [RunService.java](../backend/src/main/java/com/apiflow/RunService.java) |
| 调度扫描与执行上下文 | [Worker.java](../backend/src/main/java/com/apiflow/Worker.java) |
| 步骤解释与 HTTP | [Engine.java](../backend/src/main/java/com/apiflow/Engine.java) |
| 报告入库与查询 | [ReportStore.java](../backend/src/main/java/com/apiflow/ReportStore.java)、[RunFlow.java](../backend/src/main/java/com/apiflow/RunFlow.java) |
| 删除保护与保留期 | [ProjectService.java](../backend/src/main/java/com/apiflow/ProjectService.java)、[Maintenance.java](../backend/src/main/java/com/apiflow/Maintenance.java) |
| 大盘 | [DashboardController.java](../backend/src/main/java/com/apiflow/DashboardController.java) |
| 数据库演进 | [SQL 迁移](../backend/src/main/resources/db/migration)、[Java 迁移](../backend/src/main/java/db/migration) |

数据库最终结构需合并 SQL 与 Java 迁移阅读，不能仅参考 V1。关键阶段为 V3 报告拆表、V7/V10 移除发布引用、V8/V9 全局 Job、V11/V12 固定环境、V13 全局角色、V14 审计字段、V15 隐藏接口手动验证。Flyway 迁移号与业务版本没有关联。


## 14. 环境 Account 扩展

V16 增加 environment_account（按环境和名称唯一、加密配置、当前缓存代次、乐观锁）和 account_token_cache（加密 Header、刷新/过期时间、失败退避与安全错误）。它们与平台成员账号 platform_account 不同。

API 和 HTTP 步骤通过 accountName 选择；Catalog 构建快照时按 HTTP API 项目和执行环境解析对应配置，将加密认证配置与 cacheKey 放入 stepEnvironments 的 authenticationAccounts。Token 本体只在独立缓存中动态读取，不进入快照。旧快照配置和新配置代次隔离，但同一 Account 的数据库行锁保证不同时刷新。

Engine 在业务请求之前获取 Header，并覆盖大小写同名字段；认证失败只在旧缓存仍有效时允许回退，否则步骤失败。没有业务请求重试。后台刷新使用独立 accountTokenScheduler，与手动/巡检执行池相互独立；正常窗口为过期前 5 分钟，短有效期最多使用一半窗口。完整接口、加密和失效规则见技术设计的“环境 Account 自动认证设计”。
