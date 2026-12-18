# Mock 服务：使用与技术说明

## 入口与边界

Mock 是 API Flow 的内置模块，与现有前后端一起启动。在左侧“Mock 服务”下选择“Mock 配置”或“调用日志”。沿用平台登录和成员权限，不设服务空间或独立账号；配置不关联项目、环境、Account、用例或巡检。

| 地址 | 用途 |
|---|---|
| `/mock/config` | 配置页面 |
| `/mock/logs` | 调用日志页面 |
| `/api/v1/mock/**` | 管理API，需要平台登录与CSRF |
| `/mock-api/{路径}` | 实际Mock调用，无需平台登录 |

本地页面通常为 `http://127.0.0.1:5173`，后端为 `http://127.0.0.1:18080`，跟随平台现有配置。开发前端代理 `/mock-api` 到平台后端；部署时反向代理也须将该前缀转发至同一后端，不作为前端SPA路由。

## 创建与调用

1. 进入“Mock 配置”，点击“新增 Mock 接口”。
2. 填写名称“订单详情”，方法GET，路径 `/orders/{id}`，启用并保存。
3. 新增响应规则“已支付”，优先级10，状态200，条件如下，响应正文填写 `{"id":"123","status":"PAID","amount":99}`。
4. 再新增默认规则“订单不存在”，勾选默认、启用，状态404，正文 `{"message":"订单不存在"}`。
5. 调试页填写 `/orders/123`，Query填写 `{"status":"PAID"}`，预览后实际调用。

```json
[{"source":"QUERY","key":"status","operator":"EQ","value":"PAID"}]
```

```bash
curl 'http://127.0.0.1:18080/mock-api/orders/123?status=PAID'
```

不提供status参数时命中默认404。API地址与Curl可以复制，参数占位符请替换为实际值。所有配置保存后直接生效；复制接口/规则默认停用，确认配置后再启用。删除接口级联删除规则，历史日志保留。

## 规则匹配

- 方法必须一致；路径区分大小写，末尾 `/` 归一化。支持静态路径和整段 `{参数}`，不支持正则/通配符。
- 方法+等价参数路径唯一，如GET `/users/{id}` 与 `/users/{name}` 不可重复。
- 接口匹配按参数段更少优先、ID升序；相同参数段数量的重叠路径应避免歧义。选定接口后，不尝试其他接口。
- 启用规则按优先级升序、ID升序，第一条命中生效。默认规则最后匹配，每接口最多一条，不能有条件。
- 条件来源PATH、QUERY、HEADER、BODY；多个条件为AND。BODY的key为JSONPath，Header名大小写不敏感。
- 运算EQ、NE、CONTAINS、EXISTS。数字/字符串标量按同文本值比较；多值Query为数组，CONTAINS可判断包含项。EXISTS表示非null。
- 无接口或规则命中时返回明确404，不转发真实服务。

```json
[
  {"source":"PATH","key":"id","operator":"EXISTS"},
  {"source":"HEADER","key":"X-Scenario","operator":"EQ","value":"error"},
  {"source":"BODY","key":"$.user.role","operator":"EQ","value":"admin"}
]
```

状态码200–599；延迟0–10000ms；正文最多256KiB字符。默认Content-Type为JSON；文本响应需设置 `Content-Type: text/plain;charset=UTF-8`。禁止覆盖传输、Cookie、CSP与关键CORS Header。HEAD/204/304不写响应正文。

Curl导入只解析方法、路径、Query、Header和内联正文，绝不执行命令、读取文件或访问真实URL。认证Header移除、敏感JSON字段脱敏；Query可生成规则草稿，需确认响应规则并保存。非JSON请求体不导入。

## 调试、日志与权限

预览匹配分析已保存配置，展示每条规则命中/未命中原因，不等待延迟、不写调用日志。实际调用返回状态、耗时、响应、Header和Trace ID；调试不跟随重定向，也不发送平台会话凭据。

日志支持接口、状态、Trace ID精确过滤和20条分页。请求与响应结构化敏感字段递归替换为 `******`，非JSON正文不记录，长文本截断。日志保留7天，每小时清理最多1000条过期日志；大量积压需多轮。路径不应包含真实密钥。配置和实际响应按填写内容原样展示，请使用测试数据。

所有有效全局角色可以读取配置、日志及预览；编辑、项目管理员和Admin可以维护配置。成员管理仍由平台Admin统一操作。管理API保持登录与CSRF保护，仅实际调用入口匿名开放。

实际Mock调用允许浏览器跨域（`Access-Control-Allow-Origin: *`），不允许跨域凭据；CORS不能作为访问控制。不要用Mock返回真实敏感数据。调用响应设置CSP sandbox和既有安全Header，防止Mock HTML作为平台同源脚本执行。

## 实现与数据表

后端 `com.apiflow.mock`：MockAdminController管理API；MockStore负责事务与SQL；Matcher进行路径/规则匹配；MockRuntimeController处理实际响应和日志；MockPreflightFilter处理预检。前端MockPage使用现有API客户端与权限，位于平台侧栏。

Flyway **V17__integrated_mock.sql** 在平台库创建：

| 表 | 关键字段 | 用途 |
|---|---|---|
| mock_endpoint | id/name/method/path/path_shape/enabled/version | path_shape为参数名归一化路径的SHA256，保证MySQL下大小写唯一性 |
| mock_rule | id/endpoint_id/name/priority/enabled/is_default/document/version | document保存conditions/status/headers/body/delayMs |
| mock_request_log | id/endpoint_id/rule_id/trace_id/method/path/status/duration_ms/document/created_at | 脱敏请求响应与错误；删除接口后保留 |

规则外键级联接口删除；日志不设外键。唯一键 `(method,path_shape)`；写规则锁定父接口，串行保障默认规则唯一；更新需携带version，冲突409。没有空间或独立成员表。

实际请求最多64KiB正文、进程内64并发许可，超过返回413/429。延迟由Servlet线程处理，不占用手动/巡检执行线程组；本期不支持动态脚本、转发、录制或有状态模拟。运行时每次读取已提交规则，无配置发布流程。

管理API前缀 `/api/v1/mock`：

| 方法与路径 | 用途 |
|---|---|
| GET/POST /endpoints | 查询/创建接口 |
| PUT/DELETE /endpoints/{id} | 更新/删除接口 |
| POST /endpoints/{id}/copy | 复制接口和规则 |
| GET/POST /endpoints/{id}/rules | 查询/创建规则 |
| PUT/DELETE /rules/{id} | 更新/删除规则；复制由前端提交新建 |
| POST /preview | 配置匹配预览 |
| POST /parse-curl | 解析Curl |
| GET /logs?endpointId=&status=&traceId=&page=0 | 日志查询 |

## 启动与验证

使用README现有平台启动命令即可，不需要5174/18081或额外MySQL容器。

```bash
./mvnw -f backend/pom.xml test
npm --prefix frontend run build
```

Mock测试使用H2独立测试库和随机HTTP端口，覆盖平台登录/CSRF/全局权限、匿名调用、CORS、条件兜底、日志脱敏、请求体限制、版本冲突、复制和级联删除，不访问业务服务。
