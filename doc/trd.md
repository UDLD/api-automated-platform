# API Flow 技术设计

更新日期：2026-12-13。本文描述当前实现，不将早期规划作为已实现能力。产品行为见 [产品说明](product.md)，启动与部署命令见 [README](../README.md)。

用例相关表设计、执行时序、快照、巡检调度和故障排查的集中说明，见 [用例、执行与巡检技术方案](case-execution-design.md)。

面向使用者的页面操作与配置示例见 [平台使用手册](user-guide.md)。

## 1. 技术栈与代码结构

| 层 | 当前方案 |
| --- | --- |
| 后端 | Java 21 目标版本、Spring Boot 4.0.1、Spring MVC / Security、Spring Data JPA |
| 存储 | MySQL、Flyway；Hibernate ddl-auto=validate |
| 前端 | React 19、TypeScript、Vite、Ant Design 6、React Router、TanStack Query |
| 执行 | Java HttpClient、JSONPath、受限表达式、JSON Schema 校验 |
| 验证 | JUnit / Spring Boot Test、H2 MySQL 模式、Vitest，以及独立 MySQL/API 验证 |

依赖声明和精确安装版本以 pom.xml、package.json、package-lock.json 为准。H2 用于快速集成测试，不替代 MySQL 验证。

当前为模块化单体，没有 Redis、消息中间件或独立执行节点：

~~~text
React Web ──同源 /api/v1── Spring Boot
                           ├─ 身份、权限、配置管理、查询
                           ├─ Worker 调度扫描 → job_run 持久队列
                           ├─ Worker 认领 → Engine → 被测 HTTP 服务
                           └─ JPA / JDBC → MySQL
~~~

主要后端类均位于 backend/src/main/java/com/apiflow：

| 类 | 职责 |
| --- | --- |
| Security / Access / AccessInterceptor | 登录、CSRF、全局权限、写操作审计 |
| ApiController / MemberController / ImportController | REST 入口 |
| Catalog / ProjectService | 定义、环境、引用校验、项目及定义删除 |
| RunService / Worker | Job 配置、触发、认领、心跳、终态及运行删除 |
| Engine / Expression / ScenarioValidator | 步骤执行、变量、条件和结构校验 |
| ReportStore / Maintenance | 分表报告、明细查询及保留策略 |
| Secrets / TargetPolicy / BoundedBody | 密钥加密、目标授权及响应大小限制 |

前端实际文件为 frontend/src/main.tsx 及 ProjectsPage、MembersPage、ProjectEnvironmentModal、StepsEditor、HttpRequestPicker、JobCasePicker 等组件；尚未拆为 features 目录，也未使用 OpenAPI 自动生成客户端。

## 2. 数据模型

时间使用 UTC 与 DATETIME(6)，API 时间返回 ISO 8601 字符串。配置实体以 @Version 防止并发覆盖；API/场景对外字段名为 revision，其余配置通常为 version。这些字段仅是乐观锁，不表示发布版本。

| 表 | 当前用途与主要字段 |
| --- | --- |
| definition | kind=PROJECT / API / SCENARIO / SIMPLE_CASE / ENVIRONMENT；project_id、name、document、deleted、environment_code、创建/更新信息、version |
| platform_account | username、password_hash、role、enabled、version；不关联项目 |
| inspection_job | scenario_ids、environment_code、params_json、schedule_type、interval_seconds、cron_expression、zone_id、next_fire_at、active_run_id、enabled、deleted、timeout_seconds、fail_fast、version、维护信息 |
| job_run | hidden_from_history、job_id、name、trigger_type、scheduled_at、idempotency_key、environment_code、status、snapshot、result、统计、时间、heartbeat_at、cancel_requested、version |
| scenario_run | run_id、scenario_version_id、name、status、error_summary；历史列名 scenario_version_id 当前存场景 ID |
| step_run | scenario_run_id、step_key、parent_key、step_id、iteration、status、duration_ms、detail |
| execution_payload | step_run_id、document，保存请求响应、提取及断言正文 |
| schedule_gap | job_id、missed_from、missed_to、missed_count |
| audit_log | username、action、resource、created_at；当前记录操作元信息，不保存完整变更差异 |

没有独立 project、environment_service、execution_task、job_execution_guard 或 inspection_job_case 表：项目与环境存 definition，服务及变量存 document，Job 的场景顺序存 scenario_ids JSON；job_run 同时承担持久队列，inspection_job.active_run_id 承担互斥标记。

inspection_job / job_run 的 project_id、environment_id 等旧列，以及 scenario_environments_json 为迁移兼容字段，不作为当前 Job 所属项目或逐场景环境配置。owner_username 保留执行身份用途，不用于列表所有权隔离。

关键约束包括项目固定环境唯一键、(job_id, scheduled_at)、(job_id, idempotency_key)、步骤 step_key 及 payload.step_run_id 唯一键。外键关联主要由应用维护，永久删除必须显式清理子记录。

## 3. 身份、权限与审计

Spring Security 使用服务端 Session。先 GET /csrf 获取 token 和 headerName，携带 Cookie 及对应 CSRF 请求头，以表单提交 /login；登录后重新获取 CSRF。普通业务请求使用 JSON，写操作仍需 CSRF。

账号角色为 VIEWER、EDITOR、PROJECT_ADMIN、ADMIN，逐级包含权限。Access 按当前数据库状态判断角色及启用状态，不依赖登录时缓存的角色；前端 /me 每 30 秒同步操作入口。

- VIEWER：读取全部项目、定义、环境和报告。
- EDITOR：增加接口/场景/Job 维护、运行操作与记录删除。
- PROJECT_ADMIN：增加所有项目及环境维护。
- ADMIN：增加全局成员管理。

内置管理员由 ADMIN_USER / ADMIN_PASSWORD 配置，不通过成员 API 修改。普通账号密码使用 BCrypt；账号禁用而非删除，避免丢失历史身份。Admin 不得自行禁用或变更自己的角色。

AccessInterceptor 统一校验路由权限，服务层关键操作也校验权限。审计记录成功写操作的方法、路径、用户名和时间。定时执行使用 Job 保存的执行账号身份检查当前执行权限；不是浏览器 Session 的延长。

## 4. 配置、复制、迁移和删除

### 4.1 固定环境与跨项目请求

EnvironmentCode 固定为 Test / Pre / Pro / Res。新项目初始化四套空环境，不允许增删或改名。环境 document 包含 code、services、variables、secrets。

场景 document.supportedEnvironments 为非空数组，默认 ["Test"]。手动运行和 Job 都必须指定一个 environmentCode，所有选中场景均需支持。

创建运行时，Catalog 按 HTTP apiId 解析接口项目的同编码环境，快照保存实际接口和环境映射。Engine 仅在该 HTTP 请求内切换 services/env，完成后恢复场景环境；project 命名空间仍来源于场景项目变量。

### 4.2 配置维护与复制

保存时由服务端生成 createdBy、createdAt、updatedBy、updatedAt，客户端输入不能伪造这些字段。修改保留创建信息；Job 启停记录更新信息，调度不更新维护信息。历史缺失值允许为空。前端列表只显示创建人和创建时间。

复制由前端深拷贝定义或提取 Job 配置白名单，再调用新建 API，无独立复制端点。场景/接口在原项目创建副本；Job 副本 enabled=false，不携带运行信息。界面在创建前允许修改副本内容。

接口用例使用 definition.kind=SIMPLE_CASE，无需新增表或迁移。document 沿用执行协议：supportedEnvironments 加 steps，steps 必须且只能有一个启用的 HTTP 步骤，禁止 then/else/children、非空 finally 及继续失败策略。编辑表单直接配置该请求，不开放步骤编排，不单独选择用例所属项目。保存及生成快照时均校验限制，接口与用例列表相互独立。

Catalog.isCaseKind 统一识别 SCENARIO / SIMPLE_CASE。Job 的 scenarioIds 为兼容字段名，当前可包含两类 definition ID，顺序执行、环境校验和快照逻辑共用。snapshot.scenarios 中的 kind 标识类型，Worker 和 ReportStore 复用单 HTTP 步骤执行及报告流程。项目/接口/用例删除同时检查两类引用，接口用例不接受手工归属迁移，保存时由 apiId 解析实际接口项目并自动设置 definition.project_id 和 HTTP 步骤 projectId；切换接口可因此自动迁移同一用例。

### 4.3 场景所属项目迁移

PUT /projects/{原项目}/scenarios/{id} 的可选 body.projectId 表示目标项目。路径继续校验原归属，revision 检查并发；目标必须是有效 PROJECT，操作需要编辑及以上角色。

事务内更新同一 definition.project_id，保留 ID、创建信息、支持环境、步骤及 HTTP apiId。Job 继续引用同一 ID；后续运行读取目标项目变量及环境，历史快照不改写。接口和环境编辑不支持更改所属项目。

### 4.4 删除边界

| 对象 | 实现与拒绝条件 |
| --- | --- |
| 项目 | 逻辑删除项目及所属定义；有运行中引用、外部场景接口引用或未删除 Job 引用项目场景时拒绝，不级联删除 Job |
| 场景 | 逻辑删除；未删除 Job 引用（含暂停 Job）或 QUEUED/RUNNING 快照引用时拒绝 |
| 接口 | 逻辑删除；递归检查所有有效场景的 HTTP apiId，以及 QUEUED/RUNNING 快照 apis 引用，存在引用则拒绝 |
| Job | 逻辑删除并停用调度，有 active_run_id 时拒绝 |
| 执行记录 | 永久删除，仅限终态且不仍为 Job 的 active_run_id；保留配置和其他运行 |

运行删除顺序为 execution_payload → step_run → scenario_run → job_run，事务中锁定运行行。批量删除接受 1~100 个正整数 ID，去重、按 ID 排序并复用单条校验；任一失败整批回滚。

## 5. 场景协议与执行引擎

步骤协议当前使用 Map / JSON，ScenarioValidator 校验树结构，Engine 通过 switch 分派，不是多态 DTO 或 StepExecutor 注册表。

~~~json
{
  "supportedEnvironments": ["Test"],
  "steps": [
    {
      "id": "query",
      "type": "HTTP",
      "apiId": 101,
      "overrides": {"query": {"email": "${vars.email}"}},
      "extract": [{"name": "httpStatus", "source": "STATUS"}],
      "assertions": [{"source": "STATUS", "operator": "EQ", "expected": 200}]
    },
    {
      "id": "check_status",
      "type": "IF",
      "condition": {"operator": "EQ", "left": "${vars.httpStatus}", "right": 200},
      "then": [{"id": "done", "type": "TERMINATE", "result": "PASSED"}],
      "else": [{"id": "failed", "type": "TERMINATE", "result": "FAILED"}]
    }
  ],
  "finally": []
}
~~~

以上 apiId 为协议示意，需替换为有效接口；vars.email 需先设置或提取。

| 类型 | 字段 |
| --- | --- |
| HTTP | apiId、可选 projectId、overrides、extract、assertions |
| IF | condition、then、else |
| FOREACH | collection、itemName、indexName、children |
| POLL | children、until、maxIterations、intervalMs、timeoutMs |
| SET_VARIABLE | name、value |
| WAIT | durationMs |
| TERMINATE | result=PASSED / FAILED / SKIPPED |

通用字段包括 id、enabled、onFailure；id 在主流程和 finally 全树唯一。默认失败停止，onFailure=CONTINUE 继续但保留失败标记。POLL 先执行子步骤再判断 until，子步骤异常不会自动视为可重试状态。

命名空间为 project、env、run、vars、loop、response，data 当前为空预留。FOREACH 退出恢复外层 loop；每个场景独立上下文。完整占位符保留类型，混合文本执行插值，未定义变量报错，EXISTS 可返回 false。

HTTP overrides 对 headers/query 等对象按键合并，非对象值直接替换。提取先于断言；支持 source=STATUS / DURATION / HEADER / COOKIE / BODY，BODY 使用 JSONPath，HEADER/COOKIE 使用 key。断言和条件支持 EQ、NE、EXISTS、EMPTY、CONTAINS、LENGTH_EQ、GT/GTE/LT/LTE、SCHEMA；条件额外支持 AND/OR/NOT。Schema 使用 Draft 2020-12，禁止远程引用。

### 用例变量初始化

CaseVariables 在 Engine 执行主流程前校验并初始化上下文。document.variables 必须为对象，变量名匹配 [A-Za-z_][A-Za-z0-9_]*；variableTimezone 默认为 Asia/Shanghai。当前时刻派生日期字段，sys.timestamp 为秒、timestampMs 为毫秒，UUID 和随机整数每个场景执行初始化一次。sys 用于执行时生成值，不是快照中的固定日期或随机值。

自定义变量按 JSON 字段顺序通过 Expression.resolve 解析后写入 vars，允许引用之前已解析的 vars 及 project/env/run/sys；不执行脚本或任意函数。原有 SET_VARIABLE 和响应提取仍可覆盖同名场景变量。接口用例表单提供变量配置，场景协议亦可配置同一字段。日期/随机值不因 HTTP 切换环境而重复生成。保存时校验变量结构、名称和时区，缺失引用执行时产生可查看的失败报告。

### 执行限制

| 项目 | 当前限制 |
| --- | --- |
| 静态步骤 / 嵌套 | 500 / 10 层 |
| 动态执行步骤 | 每场景最多 10000 |
| FOREACH | 最多 100 项 |
| POLL | 1~100 次，总超时最多 600000ms |
| WAIT | 0~60000ms |
| HTTP | 连接超时 5 秒；请求默认 10000ms，并受剩余执行预算约束 |
| 响应体 | 1 MiB，超限直接失败，不是截断保存 |
| 场景主流程 | 最多 10 分钟，并受 Job 剩余预算约束 |
| Job | 可配置 1~1800 秒，默认 1800 秒 |
| finally | 引擎另设 10 秒清理预算，进程崩溃不保证执行 |

请求不自动重试、不跟随重定向。步骤边界、循环、等待和 HTTP 等待中检查取消及超时。场景失败标记不会因继续执行清除；清理失败也记为失败，主动取消保留 CANCELED 语义。

## 6. 调度、队列与快照

Worker 将直接手动用例执行与巡检运行分为两个独立线程池，默认各 4 个工作线程；分别通过 platform.manual-execution-threads / platform.inspection-execution-threads（环境变量 MANUAL_EXECUTION_THREADS / INSPECTION_EXECUTION_THREADS）调整，启动时要求大于 0。manualExecutionScheduler 每秒独立扫描手动队列，taskScheduler 负责巡检队列、到期 Job、失联扫描及既有维护任务。两池独立 submitted 集合与容量检查，队列中巡检积压不会因已满而阻止后续手动任务提交。

分类以 jobId 和快照来源为准：直接接口/场景运行及普通用例 RERUN 进入手动池；Job 立即执行、定时执行及 snapshot.job 存在的 Job RERUN 进入巡检池，不能仅看 triggerType=MANUAL。每个 Job 内用例仍按顺序串行。停机时关闭两个执行池，数据库队列、认领、取消、心跳与终态协议不变；无需迁移。platform.worker-enabled=false 同时关闭 Worker 的两类扫描、执行及失联检测。线程隔离不代表数据库连接、CPU 或目标服务资源也完全隔离。

RunService.trigger 在短事务内锁定 Job，检查计划时点、启停、幂等键和 activeRunId。定时运行使用 (job_id, scheduled_at) 去重，Job 手动触发可携带 Idempotency-Key。存在活跃运行时创建 SKIPPED 记录；正常创建 QUEUED 记录并设置 activeRunId。HTTP 不在入队事务内执行。

固定间隔按计划时点推进，范围 10 秒至 30 天；Cron 使用 Spring 六段格式和 IANA 时区，默认 Asia/Shanghai。超过 60 秒宽限的历史时点合并写入 schedule_gap，推进未来时点，不补跑。预览 API 返回后续五次时点。

Worker 行锁认领 QUEUED，设置 RUNNING / heartbeatAt；90 秒未更新心跳的运行标记 INTERRUPTED，不自动重跑。finish 与释放对应 activeRunId 在同一事务中完成。暂停不取消已有运行；取消排队任务可直接结束，运行中任务由引擎检查取消标记。

状态为 QUEUED、RUNNING、PASSED、FAILED、SKIPPED、CANCELED、INTERRUPTED。运行汇总及场景实际状态同时持久化；请求重试、复杂结果统计和分布式租约不是当前实现。

创建运行时冻结最新场景、接口、环境、项目变量、运行参数和 Job 配置。Job 配置失效或执行账号无权限时，触发可记录 FAILED 而不发送业务请求。历史重跑复制旧快照并创建新运行，仍检查当前权限、场景存在性、环境支持及相关项目有效性。

## 7. 密钥、目标访问与保留策略

Secrets 使用 AES-GCM 随机 IV 加密，部署 SECRET_KEY 至少 32 字符，经 SHA-256 派生密钥。环境快照保存密文，Worker 执行时解密；不是密钥版本引用。当前无密钥版本化轮换机制，更换主密钥前需迁移已有密文及需保留的快照。

环境查询以 ****** 隐藏密钥，保存时保留占位符继续使用旧值。报告按敏感字段名及已知敏感值脱敏，提取出的非空字符串也加入敏感值集合。不要将任意隐私数据都视为能被自动识别；新增敏感字段需配合现有脱敏机制检查。

TargetPolicy 使用部署级 ALLOWED_HOSTS 精确主机白名单，仅允许无内嵌凭据的 HTTP(S)，拒绝解析到链路本地、多播及通配地址。回环和内网地址可在明确授权后使用。当前不按项目保存允许网段，也未实现 DNS 与实际连接 IP 绑定；部署出站网络策略仍需约束目标范围。

Maintenance 启动 60 秒后、每小时清理一次：每批最多 500 条超过 30 天正文，以及 100 条超过 180 天的已结束运行及明细。当前时长在代码固定，非项目可配。正文被清理后 payload 查询返回 expired 标记。

## 8. REST 契约

统一前缀 /api/v1。未登录通常返回 401，权限不足 403，参数或引用状态不允许 400，资源不存在 404，乐观锁冲突 409。业务异常响应为 code、message、traceId；登录/过滤器层错误不保证相同格式。当前没有 fieldErrors 字段契约。

### 身份与配置

| 方法与路径 | 用途 |
| --- | --- |
| GET /csrf；POST /login；POST /logout | CSRF、表单登录、登出 |
| GET /me | 当前账号、角色与权限 |
| GET/POST /members；PATCH /members/{id} | Admin 管理全局成员 |
| GET /environment-options | 四环境枚举 |
| GET/POST /projects；GET/PATCH/DELETE /projects/{id} | 项目查询、创建、修改与删除 |
| GET /projects/{project}/environments | 查询固定环境 |
| PUT /projects/{project}/environments/{id} | 修改已有环境 |
| GET /scenarios/{id} | 独立流程编辑页读取场景定义 |
| GET /simple-cases/{id} | 独立编辑页加载接口用例 |
| GET /apis；GET /scenarios；GET /simple-cases | 接口及两类用例名称查询与项目多选 |
| GET/POST /projects/{project}/apis | 项目接口列表与创建 |
| GET/POST /projects/{project}/scenarios | 项目场景列表与创建 |
| PUT/DELETE /projects/{project}/apis/{id} | 编辑/删除接口 |
| PUT/DELETE /projects/{project}/scenarios/{id} | 编辑/迁移/删除场景 |
| GET/POST /projects/{project}/simple-cases | 接口用例列表与创建 |
| PUT/DELETE /projects/{project}/simple-cases/{id} | 编辑/删除接口用例 |
| POST /projects/{project}/openapi | OpenAPI 3 JSON 基础导入 |

GET /simple-cases 的 search 同时匹配用例名称及 HTTP apiId 对应的当前接口 name / document.path，去除首尾空白并忽略大小写。接口名称或路径编辑后按最新定义搜索；过滤在后端完成，前端不再按用例名称二次过滤，以免丢失接口字段匹配结果。

配置列表通常直接返回数组，并非所有列表都有分页包装。/apis、/scenarios、/simple-cases 支持 search、projectIds；projectIds 可重复或逗号分隔，空值表示全部；/apis 还兼容单值 projectId。

成员创建参数为 username、password、role、enabled；修改为 version、role、enabled 和可选 password，空密码保留原值。用户名 3~64 位字母、数字、点、下划线或短横线；密码至少 12 字符且 UTF-8 不超过 72 字节。

### Job 与运行

| 方法与路径 | 用途 |
| --- | --- |
| GET/POST /inspection-jobs；PATCH/DELETE /inspection-jobs/{id} | Job 查询、创建、修改、删除 |
| POST /inspection-jobs/{id}/enable 或 /pause | 启停 |
| POST /inspection-jobs/{id}/runs | 立即执行，202 返回运行摘要 |
| POST /simple-cases/{id}/runs | 执行接口用例，environmentCode、可选 params，202 返回运行摘要 |
| POST /scenarios/{id}/runs | environmentCode、可选 params，202 返回运行摘要 |
| POST /schedules/preview | 调度预览 |
| GET /runs；GET /runs/{id} | 分页查询、运行详情 |
| POST /runs/{id}/cancel；POST /runs/{id}/rerun | 停止、按历史快照创建新运行 |
| DELETE /runs/{id} | 永久删除已结束记录及明细 |
| POST /runs/batch-delete | {"ids":[1,2]}，成功返回 {"deletedCount":2} |
| GET /scenario-runs/{id}/steps | 步骤分页，每页 50 |
| GET /step-runs/{id}/payload | 请求响应、提取与断言正文 |

Job 配置字段为 name、scenarioIds（可混合两类用例 ID）、environmentCode、params、scheduleType、intervalSeconds/cronExpression、zoneId、timeoutSeconds、failFast、enabled；编辑附带 version。当前无独立 GET /inspection-jobs/{id} 详情端点，列表包含编辑所需配置。

GET /runs 返回 items、total、page、pageSize；page 从 0 开始，pageSize 默认 20、最大 100，按 createdAt、id 倒序。查询条件：jobName、status、triggerType、from、to；时间为 ISO 8601。后端保留 jobId 兼容参数，前端不提供该搜索框，并移除旧页面 URL 的 jobId。

jobName 去除首尾空格后忽略大小写，匹配当前 Job 名或运行保存的名称；% / _ 按字面量处理，手动场景运行不匹配。查询在数据库分页前应用，支持组合条件。

旧 /projects/{project}/inspection-jobs 与 /projects/{project}/runs 为兼容路由，仍返回全局资源，不代表项目归属过滤。旧发布接口和项目成员接口不再使用。

## 9. React 交互与缓存

### 导航顺序与图标

frontend/src/main.tsx 的 nav 数组统一维护排序与图标，渲染时仅按 manageMembers 过滤成员入口，不单独将其插入顶部。

| 顺序 | 页面 | 路由 | 图标 |
| --- | --- | --- | --- |
| 1 | 数据大盘 | /dashboard | BarChartOutlined |
| 2 | 项目管理 | /projects | DeploymentUnitOutlined |
| 3 | 接口管理 | /apis | ApiOutlined |
| 4 | 接口用例 | /simple-cases | ExperimentOutlined |
| 5 | 场景用例 | /scenarios | ApartmentOutlined |
| 6 | 巡检 Job | /inspection-jobs | ClockCircleOutlined |
| 7 | 执行记录 | /runs | HistoryOutlined |
| 8 | 成员管理 | /members | TeamOutlined |

图标均不重复；成员入口仅 ADMIN 可见，直接访问成员 API 仍由后端校验权限。Workspace 管理 sidebarCollapsed，使用 localStorage 键 apiflow.sidebar.collapsed 保存状态；shell.sidebar-collapsed 将侧栏固定为 72px 并同步调整 main 宽度。收起后图标链接保留 aria-label，Tooltip 显示入口名称，折叠按钮提供 aria-expanded。


项目、接口和场景查询条件通过 URL 同步。接口/场景项目多选，未选表示全部；场景编辑的原项目用于更新路径，目标项目通过 body.projectId 提交。

环境配置为项目内弹窗；主流程/finally 为场景编辑页两个区域；HTTP 选择器可跨项目。复制使用新建表单，删除使用确认弹窗并展示后端错误。

执行记录每 2 秒轮询；详情仅在 QUEUED/RUNNING 时每 2 秒轮询。步骤正文按需请求。批量删除仅当前页选择，分页或筛选变化清空；成功后清理选中状态及相关缓存，回到第一页。单条删除空页时回退前一页。

Job 名称搜索框固定 240px，与状态、触发方式和时间筛选在 flex 行内排列，窄屏换行。Job 历史入口通过 jobName 跳转，不再使用隐藏的 Job ID 条件。输入框本地状态与 URL 条件分离；compositionstart 暂停提交，compositionend 提交完整中文，普通输入直接更新筛选。提交保留其他条件、移除旧 jobId、重置页码，使用 replace 更新 URL；外部 URL 变化同步输入值。

场景列表打开执行弹窗时，依据 supportedEnvironments 优先选 Test，否则取首个支持环境。只显示支持的环境，用户可修改；后端仍校验 environmentCode。

列表执行与编辑页保存并执行使用 reserveExecutionTab，在点击事件内、异步请求前预开结果 Tab，避免异步打开被浏览器拦截，并清除 opener。成功后导航至 /runs/{id}/flow，失败关闭预开页；浏览器阻止新 Tab 时提示允许后重试，不创建运行。新建或复制场景保存执行成功后，原页转为已保存场景的编辑地址。

### 场景独立流程图编辑

/scenarios/new、/scenarios/{id}/edit 由 ScenarioPage 承载；顶部以同一 flex 行排列名称、项目、支持环境和操作按钮，窄屏回退换行；页面 h1 保留为屏幕阅读器标题，减少可见标题占用。复制使用 new?copyFrom={id}，列表编辑/名称入口新 Tab 打开。通过 GET /scenarios/{id} 加载定义，保存沿用原 POST/PUT、revision 和 projectId 迁移协议，无新增数据表或步骤类型。

scenarioFlow.ts 将 steps/finally 树转为 SVG 节点与边：顺序节点串联，IF 展示两个分支及汇合，FOREACH/POLL 展示子流程、返回与退出连接，TERMINATE 直接通向结束。布局按子树宽度自动计算，不保存 x/y，不允许自由边修改结构。ScenarioFlowCanvas 提供滚动、缩放、适应视图及节点选择，未选择时收起配置区以扩大画布。

ScenarioStepInspector 配置七类步骤，沿用 HttpRequestPicker、JsonField；节点定位以稳定 step.id 为准，更新按不可变路径操作 steps 树。复制递归生成新 ID，分支新增可创建缺失的空数组；同层排序、整棵子树删除、启停、50 次步骤撤销/重做均作用于原协议。切换主流程/清理流程清空当前步骤操作历史；前后端均限制 500 步骤、10 层嵌套。元数据和变量设置不属于步骤撤销范围。

保存并执行先持久化当前定义，再调用场景运行接口，随后在新 Tab 打开独立执行结果页 /runs/{id}/flow，保留原编辑页；列表选择环境执行也使用同一入口。执行记录列表也可在新 Tab 打开该页面。ExecutionFlowPage 每秒轮询至终态，支持自动跟随当前叶子步骤、选择 Job 中的用例、切换主流程/finally、停止及按快照重跑。ExecutionStepDetail 展示每次迭代的状态、时间、请求、响应和断言。beforeunload 与返回按钮确认保护未保存内容，查看者只能读取配置和图形。

GET /runs/{id}/flow 从不可变运行快照生成图形结构，仅返回用例信息及步骤 ID、类型、名称、分支和循环结构，不返回环境密钥、请求覆盖或条件操作数。无需新增拓扑表。引擎在步骤开始和结束发布进度，ReportStore 按 stepKey 保存 RUNNING 行并在结束时更新同一行；运行终止时收敛未完成步骤状态。执行中的 payload 返回 pending，前端等步骤结束后按需读取脱敏正文，缓存键包含步骤状态。节点按状态聚合循环次数，未命中分支或提前结束的节点显示未执行。

### 接口用例编辑页与调试历史

/simple-cases/new、/simple-cases/{id}/edit 由 SingleCasePage 承载独立编辑、保存、选择环境、运行参数、验证和结果面板；复制使用 new?copyFrom={id}。保存并执行先提交配置，再调用运行接口，结果每秒轮询至终态，步骤 payload 按需查询；支持取消，运行编号通过页面 runId 参数保留。

编辑页通过 reconcileEnvironment 立即协调支持环境与当前执行环境，保存并执行使用协调后的有效值；无支持环境时禁用执行。保存成功同步 single-case 详情缓存，切换接口迁移归属后无需刷新。SingleCaseResult 分离呈现状态指标、响应正文、断言表格、请求详情与响应头；断言明细新增 operator、key，旧明细缺失时显示占位。

接口用例列表的 editor(row) 及执行操作通过 window.open(url, "_blank", "noopener,noreferrer") 打开 /simple-cases/{id}/edit，不替换原列表；点击名称同样走此入口。新建和复制维持当前 Tab 的独立页面。展示名称统一为“接口用例”，保留 SIMPLE_CASE、/simple-cases 和内部组件命名以保持兼容。

SingleCaseResult 仅展示响应正文、断言结果、请求详情与响应头四类结果页签，不渲染提取变量页签；extract 配置、执行及持久化照常保留。HelpTip 基于 Ant Design Tooltip 和 InfoCircleOutlined，挂在“用例配置”“用例变量”“执行验证”标题旁，支持 hover/focus 触发及 aria-label。移除这三处正文常驻说明，错误提示与执行反馈仍直接展示。

job_run.hidden_from_history 区分页面调试与正式历史。RunService.manual 仅为 SIMPLE_CASE 的独立运行设为 true，rerun 继承原标记；Job 触发保持 false，包括只包含接口用例的 Job。GET /runs 及兼容列表在数据库分页前统一过滤 hidden_from_history=true，详情接口仍可读取用于页面验证，该字段不是权限隔离机制。

V15 对 job_id 为空、快照仅含一个 SIMPLE_CASE 且没有 Job 快照标识的旧记录补记隐藏；不隐藏 Job 的历史重跑。迁移只分类、不删除结果，调试数据仍沿用保留策略。建立 (hidden_from_history,created_at,id) 索引。

## 10. 迁移、部署与验证

Flyway SQL 位于 backend/src/main/resources/db/migration，Java 迁移位于 backend/src/main/java/db/migration。当前迁移至 V15：

| 迁移 | 要点 |
| --- | --- |
| V1~V6 | 初始数据、成员、报告、审计、调度间隙、Job 参数及逻辑删除 |
| V7~V10 | 接口/场景直接引用，Job 与运行全局化 |
| V11 / V12 | 历史开发数据重置与固定四环境初始化 |
| V13 | 项目成员最高角色映射到全局角色并移除 project_member |
| V14 | definition 与 inspection_job 创建/更新信息 |
| V15 | job_run.hidden_from_history、历史单接口调试分类及查询索引 |

V11 包含已获当时用户授权的历史测试数据删除语句，是历史迁移，不是日常重置或部署操作。升级旧库前需核对迁移状态并备份；本次文档更新不执行迁移、清空数据或改动运行配置。

运行变量包括 DB_URL、DB_USER、DB_PASSWORD、ADMIN_USER、ADMIN_PASSWORD、SECRET_KEY、ALLOWED_HOSTS、PORT。开发脚本读取本地 .env，文档不记录实际密码。application.yml 默认 8080，本地前端代理配置指向 18080，修改时需同步。Vite 代理使用 ^/api/，避免拦截 /apis 页面。

生产采用 HTTPS 同源反向代理，配置 Session Cookie 安全属性、数据库备份和出站访问范围；不能将开发数据库账号作为生产部署要求。多实例去重基于数据库锁和唯一键，但容量、故障恢复及安全隔离仍需专项验证。

~~~bash
./mvnw -f backend/pom.xml test
npm --prefix frontend test
npm --prefix frontend run build
~~~

最近功能实现验证记录为后端 62 项、前端 9 项测试及前端构建；并已做独立 MySQL/API 验证。此数值是验证快照，不代表覆盖所有生产场景，接口用例新增后已验证本地模拟接口的手动、历史重跑及混合手动/定时巡检。

scripts/smoke.py 会创建测试项目、账号、场景、Job 及运行，并调用本地模拟服务；scripts/roles-smoke.py 会创建并禁用角色验证账号。它们不是纯只读检查，不应在未知数据环境直接运行。

后续规划：模块拆分、强类型契约生成、复杂 OpenAPI、数据驱动、通知、分布式执行节点、可配置并发与保留策略、密钥版本化、趋势分析及专项压测。


### 数据大盘实现

DashboardPage 路由 /dashboard，DashboardController 提供只读 GET /api/v1/dashboard，调用 access.requireRead，所有有效全局角色均可访问。无新增依赖或数据库迁移。

参数：caseType（SIMPLE_CASE/SCENARIO，可空）、creator（创建人精确匹配）、from/to（用例创建时间 ISO 8601，下限包含、上限不包含）、status、search（用例名子串）、page（0 起）、pageSize（1–100，默认 20）。前端日期范围转换为浏览器时区当天开始至结束日期次日开始。类型或状态非法、时间格式错误、时间逆序及分页非法返回 400。

返回 metrics、creators、people、items、total、updatedAt。metrics 中 projects/apis/allCases 为全局未删除资产，其余数量和 successRate 应用类型/创建人/创建日期范围。people 同一范围按创建人聚合，历史空创建人归为“未记录”。status/search 只过滤分页 items。前端初始 status 为 FAILED，进入大盘默认展示失败用例；清除状态或清空筛选后查询全部。清单失败优先，同状态按用例 ID 倒序。

通过 JdbcTemplate 读取 definition 与 scenario_run/job_run，ROW_NUMBER 按用例 ID 分区，按运行 created_at、运行 ID、明细 ID 倒序取最近一个已结束运行中的已结束用例结果。包含 hiddenFromHistory 手动验证，排除 QUEUED/RUNNING，未关联到结果时为 UNEXECUTED；删除的定义不参与统计。成功率按 PASSED/(PASSED+FAILED)，四舍五入到 1 位小数，无分母返回 null。删除历史报告后按剩余结果重算，不额外维护统计快照。

接口只查询元数据和错误摘要，不读取环境密钥、请求正文或步骤 payload。当前从数据库取得每个有效用例的一行结果，在服务内筛选聚合及分页，查询避免逐用例请求；超大规模部署需根据容量验证进一步下推聚合和分页。前端每 30 秒轮询，手动刷新仅触发大盘查询。结果跳转 /runs/{id}/flow?caseId={caseId}，流程页据此初始化选中用例。


多用例运行先进入 /runs/{id}/cases（ExecutionCasesPage），展示快照中全部用例，支持名称和状态筛选，即使未产生 scenario_run 也保留为待执行/未执行。点击名称或详情以 target=_blank 打开 /runs/{id}/flow?caseId={caseId}，保留列表状态。单用例列表入口自动转到流程详情；旧多用例 /flow 未指定 caseId 时转到列表。指定 caseId 的详情固定当前用例，仅跟随该用例内部步骤，不自动切换其他用例。停止与重跑按钮明确作用于整次运行。

## 环境 Account 自动认证设计（2026-12-13）

V16 新增 environment_account 与 account_token_cache。environment_account 保存 id、environment_id、name、config_cipher、cache_key、deleted、version，UNIQUE(environment_id,name)；config_cipher 使用现有 Secrets 的 AES-GCM 保存 account/password/curl/header_mode/expire_time。account_token_cache 以 64 字符 cache_key 为主键，保存 headers_cipher、refreshed_at、expired_at、next_attempt_at、last_error；headers_cipher 中的 Header 和用于报告脱敏的敏感值均加密。

AccountAuthentication 负责校验、快照、缓存和认证；AuthCurl 用受限词法解析 curl，绝不调用 shell。允许 --url、-X/--request、-H/--header、-d/--data/--data-raw/--data-binary 及内联请求体，拒绝 @文件、重定向/TLS 绕过和不支持的参数。认证 HttpClient 连接超时 5 秒、请求最多 10 秒且受用例剩余期限约束，响应最多 1 MiB，不跟随重定向。认证同样使用 TargetPolicy 主机白名单和地址校验。

HTTP 选择用 accountName 表示逻辑名称：API document.accountName 为默认，步骤存在 accountName 字段时覆盖（空字符串显式禁用，字段缺省继承）。Catalog.referenceSnapshot 在 HTTP API 项目所选 environment_code 下查同名 Account，把加密 configCipher、Account ID、environmentId、cacheKey 写入 stepEnvironments[envId].authenticationAccounts[name]。无法匹配时入队校验失败，不跨环境/项目回退。快照不含动态 Token。Worker 解密普通环境并把 Account 快照交给 Context，Engine.scopedHttp 随目标环境切换 accounts 上下文，完成后恢复。

引擎先获取认证 Header，移除模板中大小写同名字段，再解析其余请求变量，最后注入认证 Header。这样即使原 Authorization 引用了无效变量，只要被 Account 覆盖也不会误报缺失。认证返回的完整 Header、原始提取值及密码注册到 Context.sensitive，因此自定义 Header 或响应回显同样被脱敏。认证错误消息不包含 URL 查询、密码或响应正文；有效缓存回退记录 authenticationWarning 并在执行结果页显示。

Token 查询/刷新在独立服务事务中对 environment_account 加 PESSIMISTIC_WRITE 锁，防止多线程/多实例同一 Account 并发登录；缓存按配置代次区分，旧快照不会误用新账号密码生成的 Token。认证成功后按 expire_time 计算 expired_at；提前窗口 min(300 秒,有效期/2)。失败记录安全 last_error、30 秒 next_attempt_at，通过 AuthenticationFailure 的 noRollbackFor 保留诊断；仍有效的缓存允许回退，已过期则抛错阻止业务 HTTP。不存在自动业务重试。

AccountTokenRefresh 使用独立 accountTokenScheduler，每 30 秒扫描最多 100 个已使用且需刷新的当前 Account；未曾获取 Token 的账号不后台首次登录。worker-enabled=false 同时关闭主动刷新，但显式执行认证服务仍可使用。旧配置代次缓存保留供历史快照使用，当前不自动清理代次缓存；大规模账号数量需额外评估刷新吞吐和保留策略。

API 前缀 /api/v1/projects/{project}/environments/{environment}/accounts：GET 列表、POST 创建、PATCH /{id} 更新（携带 version）、DELETE /{id} 逻辑删除、POST /parse-curl 校验导入、POST /{id}/test 测试已保存模板（不写缓存）、POST /{id}/refresh 强制刷新。现有 AccessInterceptor 对这些写入要求 PROJECT_ADMIN/ADMIN。返回 current_token 仅含 Header 名及 ******；密码固定掩码、curl 为空并通过 has_curl 标记已有加密模板，避免模板中的字面量凭据泄露。GET 允许其他有效全局角色读取脱敏元数据。

## Mock 集成模块（2026-12-15）

Mock 后端位于 `com.apiflow.mock`，由现有 Spring Boot 扫描并部署；React `MockPage` 复用主应用导航、API客户端及权限。管理路由 `/api/v1/mock/**` 由现有 Security/AccessInterceptor 校验：读取及配置预览/Curl解析允许全局查看角色，配置写入要求编辑权限。运行时 `/mock-api`、`/mock-api/**` 独立放行和忽略CSRF，不能影响管理路由的认证与CSRF。

Flyway V17 在现有平台库新增 mock_endpoint、mock_rule、mock_request_log，不包含空间、独立成员或环境外键。接口方法与归一化路径摘要唯一；规则以父接口悲观锁串行校验默认唯一性，配置更新携带version乐观锁。Mock实际调用不使用自动化执行线程池、不调用真实上游。匹配、响应边界、日志和API详细设计见[Mock模块说明](mock-service.md)。
