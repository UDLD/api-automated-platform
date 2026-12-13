# API 与可提交配置

下文路径以 APIFLOW_BASE_URL（含 `/api/v1`）为前缀。ID 10/100/123/124 仅占位，必须查询真实资源后替换。创建 payload 写入 JSON 文件，使用客户端 `--body-file`，避免 shell 展开 `${...}`。

## 资源查询与修改

| 请求 | 用途 |
| --- | --- |
| GET /projects?search=名称 | 项目查询，中文/特殊字符须 URL 编码 |
| GET /projects/{id}/environments | 四套环境配置；密钥返回掩码 |
| GET /apis?projectIds=10,20 | API 元数据与模板 |
| GET /simple-cases?projectIds=10&search=关键字 | 接口用例，搜索也匹配 API 名和 path |
| GET /scenarios?projectIds=10&search=关键字 | 场景列表 |
| GET /simple-cases/{id} 或 /scenarios/{id} | 用例详情和 revision |
| POST /projects/{project}/apis | 创建 API 模板 |
| POST /projects/{project}/simple-cases 或 /projects/{project}/scenarios | 创建用例 |
| PUT /projects/{原项目}/{apis或simple-cases或scenarios}/{id} | 更新 name、document、revision；不是 PATCH |
| GET /inspection-jobs | Job 列表，含配置及 version，无独立 GET /inspection-jobs/{id} |
| POST /inspection-jobs | 创建 Job |
| PATCH /inspection-jobs/{id} | 修改完整 Job 配置并携带 version |
| POST /inspection-jobs/{id}/enable 或 /pause | 启停调度 |
| POST /inspection-jobs/{id}/runs | 立即执行，202；支持 Idempotency-Key |
| POST /schedules/preview | 返回未来五次调度时间 |
| GET /runs/{id} | 运行摘要和用例/步骤结果 |
| POST /runs/{id}/cancel | 请求取消；继续查询到终态 |
| POST /runs/{id}/rerun | 原快照重跑，200，不使用新保存配置 |

若任务确实需要新项目，POST /projects body 为 name、document；创建/配置项目需要 PROJECT_ADMIN 或 ADMIN。配置环境使用 PUT /projects/{project}/environments/{id}，携带 name、version、document，其中 services/variables/secrets 是对象。不要把查询返回的 `******` 当成真实 token 使用；回填占位仅用于保留原密钥。

## API 模板

POST /projects/10/apis：

```json
{
  "name":"查询订单",
  "document":{
    "method":"GET",
    "service":"default",
    "path":"/orders",
    "headers":{},
    "query":{},
    "body":null,
    "timeoutMs":10000
  }
}
```

项目所选环境 services 须包含 default 基础地址。path 使用单个 `/` 开头的路径，不包含主机；query 由平台编码，不手工百分号编码。

## 接口用例

POST /projects/10/simple-cases：

```json
{
  "name":"查询订单应成功",
  "document":{
    "supportedEnvironments":["Test"],
    "variableTimezone":"Asia/Shanghai",
    "variables":{"requestNo":"${sys.uuid}"},
    "steps":[{
      "id":"request","type":"HTTP","apiId":100,"projectId":10,
      "overrides":{"query":{"requestNo":"${vars.requestNo}"}},
      "extract":[{"name":"items","source":"BODY","path":"$.items"}],
      "assertions":[
        {"source":"STATUS","operator":"EQ","expected":200},
        {"source":"BODY","path":"$.ok","operator":"EQ","expected":true}
      ]
    }]
  }
}
```

预期响应为 `{"ok":true,"items":[...]}`；真实业务须依据用户需求/接口定义改写字段，不能盲目复制。API 鉴权可在模板或 overrides.headers 中配置 `"Authorization":"Bearer ${env.token}"`，token 来自当前环境 secrets。

## 场景用例：HTTP、判断、循环和清理

POST /projects/10/scenarios：

```json
{
  "name":"订单列表检查",
  "document":{
    "supportedEnvironments":["Test"],
    "steps":[
      {"id":"query","type":"HTTP","apiId":100,"projectId":10,
       "extract":[{"name":"items","source":"BODY","path":"$.items"}],
       "assertions":[{"source":"STATUS","operator":"EQ","expected":200}]},
      {"id":"has_items","type":"IF",
       "condition":{"operator":"NOT","condition":{"operator":"EMPTY","left":"${vars.items}"}},
       "then":[{"id":"each","type":"FOREACH","collection":"${vars.items}","children":[
         {"id":"remember","type":"SET_VARIABLE","name":"currentId","value":"${loop.item.id}"}
       ]}],
       "else":[{"id":"no_orders","type":"TERMINATE","result":"FAILED"}]}
    ],
    "finally":[{"id":"cleanup_mark","type":"SET_VARIABLE","name":"finished","value":true}]
  }
}
```

IF 的成立/不成立分支为 then/else，FOREACH/POLL 使用 children；静态 ID 在主流程和 finally 中不能重复。设置变量的 name 是变量名。可增加 WAIT.durationMs（0–60000）。POLL 必须提供 maxIterations（1–100）、timeoutMs（1–600000）、intervalMs、until 及 children；先执行子步骤再检查 until。停止流程使用 TERMINATE.result=PASSED/FAILED/SKIPPED。

常用条件/断言运算符：EQ、NE、GT、GTE、LT、LTE、EXISTS、EMPTY、CONTAINS、LENGTH_EQ、SCHEMA。组合条件使用 AND/OR.conditions 数组、NOT.condition 对象。EXISTS 对未定义变量返回不成立；其他操作引用缺失变量通常报错。

## Job 配置

POST /inspection-jobs；修改时用同样配置加上已查询到的 version，PATCH 对应 ID：

```json
{
  "name":"订单接口定时巡检",
  "scenarioIds":[123,124],
  "environmentCode":"Test",
  "params":{},
  "scheduleType":"INTERVAL",
  "intervalSeconds":300,
  "zoneId":"Asia/Shanghai",
  "timeoutSeconds":120,
  "failFast":false,
  "enabled":false
}
```

两种类型 ID 共用 scenarioIds。failFast=false 只表示继续下一个用例，不会将失败变成功。运行参数对所有选中用例提供相同 run 命名空间。

固定间隔为 10–2592000 秒。CRON 六段（秒 分 时 日 月 周），例如每 5 分钟 `0 */5 * * * *`、每天 09:00 `0 0 9 * * *`，同时填写 scheduleType=CRON、cronExpression、zoneId。预览时 POST /schedules/preview 传调度字段，无需创建 Job。用户明确要求启用时可 enabled=true；否则先暂停保存。

调用示例：

```bash
python3 <skill-dir>/scripts/client.py POST /projects/10/simple-cases --body-file case.json
python3 <skill-dir>/scripts/client.py POST /simple-cases/123/runs --body-file run.json --wait
python3 <skill-dir>/scripts/client.py POST /inspection-jobs --body-file job.json
python3 <skill-dir>/scripts/client.py POST /inspection-jobs/5/runs --idempotency-key 'task-unique-check-001' --wait
```

## 失败处理

- 400：检查环境编码、支持环境、JSON、引用/服务配置；不自动降低断言要求。
- 401/403：区分平台会话、CSRF、账号启用和角色；目标 HTTP 的 401 在步骤 response 中，不是平台请求 401。
- 404：重新查询资源，检查是否已删除；不能猜测或自动创建同名替代。
- 409：读取最新 revision/version 并合并；不要移除版本条件强行写入。
- 运行 FAILED：先读 results[].error，再对失败步骤查询 payload，对照 expected/actual、状态码和响应体。
- 等待超时：仅结束本地轮询，保留任务；查原 runId。写请求网络失败时先确认是否已创建，避免重复执行。


## 环境 Account 自动认证

Account 是被测系统认证账号，不是平台成员。GET /projects/{project}/environments/{environment}/accounts 读取脱敏配置；POST 创建、PATCH /{id} 修改（完整配置加 version）、DELETE /{id} 删除、POST /{id}/test 测试、POST /{id}/refresh 刷新。写入需项目管理员或 Admin。密码通过秘密注入，不提交到用例文件；Curl 模板只使用 ${account} / ${password}，header_mode 可为 {"authorization":"Bearer $.result.token"}，expire_time 为分钟。既有 password/curl 留空可保留，查询不返回真实密码、Curl 和 Token。

API document.accountName 设置默认认证名称；HTTP 步骤 accountName 缺省继承，空字符串禁用，非空按目标 API 项目的执行环境匹配同名 Account，缺失不能回退其他环境。由平台自动获取、缓存和提前刷新，不能再在每个用例写重复登录步骤或手工把页面掩码当 Token。认证刷新不会自动重发业务请求。新增认证账号或生产使用仍须处于用户授权范围。
