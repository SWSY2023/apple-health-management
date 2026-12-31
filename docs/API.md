# HTTP API

本文中的账号、设备、文件名、时间和健康记录均为虚构示例。

所有时间响应为 ISO 8601。业务日期为上海自然日。错误使用 `application/problem+json`，含 `title`、`status`、`detail`；不返回 SQL 或堆栈。

## 网站登录与会话

浏览器请求使用 `credentials: 'include'`。会话 Cookie 为 HttpOnly，密码不保存到前端存储。

1. `GET /api/auth/csrf` → `{"token":"...","headerName":"X-CSRF-TOKEN"}`，同时建立匿名会话。
2. `POST /api/auth/login`，`Content-Type: application/x-www-form-urlencoded`，表单为 `username=...&password=...`，携带上一步的 CSRF Header 及 Cookie。
3. 登录成功 `200 {"authenticated":true}`，失败 `401`。成功后重新获取 CSRF；Spring Security 在认证时轮换会话及 CSRF。
4. `GET /api/auth/session` → `{"authenticated":true,"username":"admin","role":"ADMIN"}`；未登录返回 `{"authenticated":false,"username":null,"role":null}`。
5. `POST /api/auth/logout` 携带当前 CSRF Header，返回 `{"authenticated":false}` 并使会话失效。

以下查询、导入与历史导入接口必须使用网站会话。


## 持久化用户与权限

用户保存在 MySQL `app_users` 中，密码仅以 BCrypt 哈希保存。首次启动时，如果用户表为空，使用 `HEALTH_ADMIN_USERNAME` 和 `HEALTH_ADMIN_PASSWORD` 创建初始 `ADMIN`。后续重启不会修改数据库用户或重置密码。没有公共注册接口；管理员创建账号。

`ADMIN` 可以管理用户并访问健康数据；`VIEWER` 只读查询健康数据；历史导入与 Apple 导出导入要求管理员权限。健康数据按用户隔离：每个账号只能查询和导入自己的数据。用户名为 3–64 个 ASCII 字母、数字、点、下划线或连字符，首字符为字母或数字，统一以小写保存和登录。密码至少 12 个字符，最多 72 个 UTF-8 字节。

下列账号管理和改密操作使用 JSON、网站会话与当前 CSRF Header。没有权限返回 `403`，会话失效返回 `401`，参数错误返回 `400`，用户名冲突或试图禁用/降级最后一个启用管理员返回 `409`。用户响应不含密码、密码哈希或会话版本。

### GET /api/users

仅管理员可调用，按 ID 返回账号列表：

```json
[{"id":1,"username":"admin","role":"ADMIN","enabled":true,"createdAt":"2026-01-01T00:00:00","updatedAt":"2026-01-01T00:00:00"}]
```

账号创建和更新时间字段为 UTC（数据库 `DATETIME(6)`，响应不带时区后缀）。

### POST /api/users

仅管理员可调用，创建成功返回 `201` 和新账号信息。`role` 为 `ADMIN` 或 `VIEWER`，新账号默认启用。

```json
{"username":"reader","password":"a-strong-unique-password","role":"VIEWER"}
```

### PUT /api/users/{id}

仅管理员可调用，同时设置角色与启用状态。两个字段均必填，成功返回更新后的账号信息。账号角色或启用状态发生改变后，其所有现有会话在下次请求时失效；重新启用不会恢复旧会话。至少保留一个启用的管理员。账号不提供物理删除接口。

```json
{"role":"VIEWER","enabled":false}
```

### POST /api/auth/password

已登录用户修改自己的密码，需要校验当前密码。成功返回 `204`，当前会话立即退出，其他会话在下一次请求时失效；随后重新获取 CSRF 并登录。新密码必须与当前密码不同。

```json
{"currentPassword":"the-current-password","newPassword":"a-new-strong-unique-password"}
```

## POST /api/apple/import/export-zip

要求管理员网站登录会话与 CSRF Header，`Content-Type: multipart/form-data`，字段名 `file`。上传 Apple 健康「导出所有健康数据」得到的 zip 压缩包（最大 2GB，可用 `MULTIPART_MAX_FILE_SIZE`/`MULTIPART_MAX_REQUEST_SIZE` 调整）。导入归属当前登录账号，后台单线程异步执行，立即返回 `202`：

```json
{"id":1,"fileName":"demo-export.zip","fileSizeBytes":4096,"exportDate":null,"status":"RUNNING",
 "errorMessage":null,"counts":null,"meInfo":null,
 "startedAt":"2026-01-03T02:00:00Z","finishedAt":null}
```

解析内容：所有 Record（数量与类别指标，含心率、步数、能量、睡眠分期、体重、体脂、心率变异性等）、Workout 汇总（统计/事件/元数据保存为 JSON）、`workout-routes/*.gpx` 轨迹点、每日 ActivitySummary、`<Me>` 个人信息与导出时间。体重与体脂额外映射到 `health_samples`，体脂比率（0–1）自动换算百分数。全部写入为幂等 upsert，重复导入同一导出安全；`export_cda.xml` 跳过。

### GET /api/apple/import/runs 与 GET /api/apple/import/runs/{id}

两个接口均要求管理员会话，只返回当前账号的任务。`runs` 返回最近导入（默认 20 条，`limit` 可调，最大 100）；`runs/{id}` 返回单次运行。`status` 为 `RUNNING`/`SUCCEEDED`/`FAILED`；`counts` 含各表解析与写入计数（每 5 万条记录刷新一次），`meInfo` 为导出内的个人属性，失败时 `errorMessage` 说明原因（服务重启会把遗留 RUNNING 标记为 FAILED）。

## Apple 健康数据查询

以下接口均要求 `VIEWER` 或 `ADMIN` 会话，只返回当前账号自己的数据。时间均为 UTC ISO 8601；业务日期按上海自然日聚合。

### GET /api/apple/summary

数据集概览：

```json
{"recordCount":20,"workoutCount":1,
 "earliestAt":"2026-01-01T00:00:00Z","latestAt":"2026-01-02T12:00:00Z",
 "lastSuccessfulImport":{"id":1,"finishedAt":"2026-01-03T02:01:00Z","exportDate":"2026-01-03T01:00:00Z"}}
```

摘要接口返回物化统计和最近一次成功导入。指标名称由记录查询参数指定。

### GET /api/apple/daily?types=...&from=YYYY-MM-DD&to=YYYY-MM-DD

按上海日聚合数量指标（`types` 逗号分隔，最多 10 个，如 `HKQuantityTypeIdentifierStepCount,HKQuantityTypeIdentifierActiveEnergyBurned`；日期边界包含当天，可省略）：

```json
[{"date":"2026-01-01","type":"HKQuantityTypeIdentifierStepCount",
  "sum":600.0,"avg":200.0,"min":100.0,"max":300.0,"samples":3}]
```

### GET /api/apple/insights?group=heart&from=YYYY-MM-DD&to=YYYY-MM-DD

`group`、`from` 和 `to` 均必填。`group` 可选 `heart`（心肺与恢复）、`mobility`（步态）、`running`（跑步）或 `hearing`（听力）。起止日期均计入范围，最多 366 天。

每个指标按上海自然日统计符合单位要求的样本。`value` 为当日均值，听力指标取当日最大值。步态百分比按百分数返回。`samples` 为参与统计的样本数。

```json
[{"type":"HKQuantityTypeIdentifierHeartRate","date":"2026-01-01","value":70.0,"samples":1}]
```

### GET /api/apple/records?type=...&from=&to=&limit=&offset=

单个指标的原始样本序列，按测量时间升序；`limit` 默认 1000、最大 10000：

```json
{"limit":2,"offset":0,"points":[
  {"type":"HKQuantityTypeIdentifierHeartRate","kind":"quantity","value":70.0,"rawValue":"70",
   "unit":"count/min","source":"Demo Watch","device":null,
   "startAt":"2026-01-01T01:00:00Z","endAt":"2026-01-01T01:00:00Z"}]}
```

### GET /api/apple/sleep?from=&to=

先按记录开始时间筛选日期，再按夜汇总睡眠分期。上海时间当天 12:00 至次日 12:00 前开始的记录归入同一夜。

```json
[{"date":"2026-01-01","stages":{"asleepCore":240,"asleepDeep":60,"asleepREM":120,"awake":10},
  "asleepMinutes":420,"totalMinutes":430,"intervals":8}]
```

### GET /api/apple/workouts?type=&from=&to=&limit=&offset=

锻炼列表，按开始时间倒序（`type` 可选，如 `HKWorkoutActivityTypeRunning`；`limit` 默认 50、最大 200）：

```json
{"limit":50,"offset":0,"items":[
  {"id":1,"activityType":"HKWorkoutActivityTypeWalking","durationSec":1200.0,
   "totalDistanceKm":1.5,"totalEnergyKcal":100.0,"source":"Demo Watch","device":null,
   "startAt":"2026-01-01T02:00:00Z","endAt":"2026-01-01T02:20:00Z",
   "routePointCount":2,"routeFile":"/workout-routes/route-example.gpx"}]}
```

### GET /api/apple/workouts/{id} 与 GET /api/apple/workouts/{id}/route

详情含 `statistics`（WorkoutStatistics 与心率区间 WorkoutZone）、`events`（分段/暂停）、`metadata`（室内外、天气、时区等）。`route` 返回该锻炼的全部 GPX 轨迹点（`time/lon/lat/elevation/speed/course`），用于前端画路线图。不存在返回 404。

### GET /api/apple/activity-summaries?from=&to=

Apple Watch 每日三环及目标：

```json
[{"date":"2026-01-01","activeEnergy":500.0,"activeEnergyGoal":500.0,"moveTimeMin":0.0,
  "moveTimeGoalMin":0.0,"exerciseTimeMin":20.0,"exerciseTimeGoalMin":30.0,
  "standHours":10.0,"standHoursGoal":12.0}]
```

## GET /api/body-composition

可选 `from=2026-01-01&to=2026-01-31`，均为 `YYYY-MM-DD`，边界包含当天。省略时查询全部记录；开始晚于结束返回 400。只返回当前登录账号自己的数据。

```json
[
  {
    "date": "2026-01-01",
    "bodyWeight": 70.0,
    "bodyFatPercentage": 20.0,
    "leanBodyMass": 56.0,
    "source": "Demo Scale",
    "measuredAt": "2026-01-01T00:00:00Z"
  }
]
```

按日期升序；未配对体脂及去脂体重为 `null`。历史记录 `source=legacy_manual`、`measuredAt=null`。没有记录返回 `[]`。

## POST /api/health/import

要求管理员网站登录会话与 CSRF Header。用于迁移已有体重/体脂记录。

```json
{
  "measurements": [
    {"date":"2025-01-01","bodyWeight":70.0,"bodyFatPercentage":20.0}
  ]
}
```

体脂可为 `null`。历史记录按日期幂等保存到独立表中。同日存在健康体重样本时，查询优先展示健康样本。

在仓库根目录运行以下命令。两个脚本默认读写 Git 已忽略的 `import/private/legacy-measurements.json`。可用 `--output` 指定导出文件，用 `--file` 指定导入文件。

```sh
python3 scripts/export_legacy.py /path/to/measurements.ts
python3 scripts/import_legacy.py
```

## GET /api/status

无需认证，返回 `{"status":"up"}`。这是服务存活端点，不是数据库可用性探针，不暴露配置或个人数据。

## 减脂管理模块（2026-11-08 新增）

所有接口按登录用户隔离数据。业务日期为上海自然日；同一来源同一天的重复体成分记录先取中位数，再按来源校准。体脂以「米家」为基准；Keep 有至少 5 个同日配对样本时使用配对中位差，否则统一增加 2 个百分点。其它来源按「±2 天配对中位差（不足则按月度中位差）」校正。

### GET /api/fatloss/overview

可选参数 `today=YYYY-MM-DD` 指定统计截止日，默认为上海当天。

概览返回归一化后的最新体成分、相较 7/30 天前的变化、近 7/30 天的日均总消耗（TDEE）、估计摄入、热量盈亏与运动消耗，以及归一化报告。估计摄入与热量盈亏按区间内有结果的日账本取均值。窗口截至最近有体成分数据的日期，避免两次导出之间出现空窗口。

### GET /api/fatloss/dashboard?days=90 或 /api/fatloss/dashboard?all=true

减脂页面使用的聚合接口，一次返回 `overview`、`daily` 和 `analysis`，共用一次体成分归一化与能耗数据准备。`days` 范围为 14–366，默认 90；`all=true` 时覆盖当前账户最早至最晚的体成分记录日期。

### GET /api/fatloss/daily?from=YYYY-MM-DD&to=YYYY-MM-DD

每日能量账本（区间 ≤ 366 天）。

- **基础代谢（basalKcal）**：由稳健平滑后的去脂体重按 Katch-McArdle 公式 `370 + 21.6 × 去脂体重(kg)` 推算。**活动消耗（activeKcal）**优先取 Apple ActivitySummary 的每日移动圆环总量；缺少圆环记录时，按 Apple Watch 来源优先选取单一活动能耗来源，避免把时间重叠的不同设备记录相加。
- **体成分平滑**：同一来源同日多条读数先取中位数；体重和体脂再用 Theil–Sen 局部稳健线性拟合，窗口半径分别为 3 天和 7 天。体脂使用 15 天斜率加 5 天去趋势中位数估计水平，降低孤立读数的影响并保留线性趋势。所有展示值、趋势斜率与首尾对比均基于平滑序列。
- **估计摄入**使用账本日期及之前 27 个自然日的日均总消耗，加上 `7400 × 体重趋势斜率(kg/日)`。体重趋势取同期的 Theil–Sen 两两斜率中位数，换算后得到日均热量盈亏。窗口内至少需要 14 个体重测量日，首尾相隔至少 21 天，并有至少 21 天总消耗数据。覆盖不足时返回 `null`。摄入与盈亏字段均表示该 28 天区间的日均估算。

```json
{
  "days": [
    {"date":"2026-01-01","basalKcal":1580,"activeKcal":500,"expenditureKcal":2080,
     "workoutKcal":100,"workoutCount":1,"weightKg":70.0,"fatPct":20.0,"leanKg":56.0,
     "estimatedIntakeKcal":null,"balanceKcal":null}
  ],
  "normalization": {
    "referenceSource":"米家",
    "offsets":[{"sourceName":"Demo Scale","fatPctOffset":0,"weightKgOffset":0,"leanKgOffset":0,"overlapDays":0}],
    "note":"示例数据仅包含一个测量来源。"
  },
  "restingHeartRate":60
}
```

### GET /api/fatloss/workout-fuel?from=...&to=...&limit=60

`from` 和 `to` 均必填，含首尾最多 366 天。`limit` 默认 60，范围为 1–500。

每次运动的供能拆分与区间汇总。相对强度优先用平均心率（HRR，静息心率取近 90 天中位数，最大心率按 Tanaka 公式由导出档案的出生日期推算），其次平均 METs，最后按运动类型默认值。脂肪供能占比按强度曲线（Romijn/Sidossis 型）插值；力量训练蛋白质供能 6%，耐力按时长 2–5%。能量密度：脂肪 9 kcal/g、碳水/蛋白 4 kcal/g。

### GET /api/fatloss/analysis?days=90（14–366）

阶段分析：区间汇总（维持热量、估计摄入、日均盈亏、脂肪/去脂质量变化及周斜率、减重中脂肪能量占比）、按周分解（含每周供能拆分）与规则化建议（`level`: good/info/warn/alert）。
