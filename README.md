# Apple 健康管理系统

一个可自托管的个人健康数据看板。通过浏览器把 iPhone「健康」App 导出的 ZIP 上传到自己部署的服务，集中查看身体成分、日常活动、睡眠和减脂趋势。导入无需登录 Apple ID 或连接 iCloud。

[快速开始](#快速开始) · [界面预览](#界面预览)

## 主要功能

| 功能 | 可以做什么 |
| --- | --- |
| 健康总览与身体趋势 | 查看体重、体脂率和去脂体重的最新读数及变化，按时间范围浏览趋势，把所选期间的身体成分数据导出为 CSV。 |
| 活动与运动 | 对照每日步数和活动消耗，查看所选期间的日均步行与跑步距离、日均锻炼时长和运动记录。 |
| 睡眠与健康统计 | 回顾每晚的核心睡眠、深睡、REM 和清醒时长，查看心肺、步态、跑步及听力指标的每日趋势。 |
| 减脂管理 | 结合身体成分和能量消耗查看长期变化，以 28 天滚动窗口估算日均摄入和热量盈亏。数据不足时，对应估算留空。 |
| Apple 健康导入 | 在「数据同步」页面上传 ZIP，查看后台解析进度、导入历史和数据覆盖范围。 |

### 项目亮点

- **仿液态玻璃效果。** 精心调整的CSS样式，模仿液态玻璃的光线折射效果，Q弹又美观。
- **可重复导入。** 新的 Apple 健康导出通常包含历史记录。重复上传时，系统按记录去重，并补齐新增数据。
- **跨来源校正。** 减脂分析对不同来源的体成分读数做校正和平滑，便于对照长期趋势。
- **按账号隔离。** 管理员可以导入数据并通过 API 管理账号。查看者可以查询自己账号下的数据。

## 界面预览

截图来自项目实际运行界面，使用作者的健康记录。

### 健康总览

集中查看最新身体成分、近期活动指标和体重趋势。

![健康总览，展示体重、体脂率、去脂体重和近期体重趋势](docs/screenshots/dashboard.jpg)

### 睡眠

用堆叠图对比每晚的核心睡眠、深睡、REM 和清醒时长。

![睡眠页面，展示近期睡眠时长和每晚的睡眠分期](docs/screenshots/sleep.jpg)

### 减脂管理

在每日能量账本中对照基础代谢、活动消耗，以及按 28 天滚动窗口估算的日均摄入和热量盈亏。

![减脂管理页面，展示身体成分概览和每日能量账本](docs/screenshots/fatloss.jpg)

## 快速开始

在 macOS、Linux 或 WSL 中准备 JDK 26、Maven、Node.js 24.15+（24.x）和 Docker Compose v2，并启动 Docker。克隆仓库后，从项目根目录运行：

```sh
./scripts/dev-up.sh
```

脚本会安装锁定的前端依赖、启动 MySQL 并在首次创建数据卷时初始化数据库，然后启动 API 和前端。首次运行需要下载镜像和依赖。

1. 等后端启动后，访问 <http://127.0.0.1:5173>。
2. 用 `.env.dev` 中的开发账号登录。默认用户名是 `admin`，密码是 `dev-admin-change-me-123`。
3. 在 iPhone 打开「健康」App，点右上角个人头像，选择「导出所有健康数据」。在项目的「数据同步」页面上传导出的 ZIP，等导入完成后查看看板。

默认 API 地址为 <http://127.0.0.1:8080>，可用 `curl -fsS http://127.0.0.1:8080/api/status` 确认后端已启动。开发服务默认监听本机。按 Ctrl+C 停止前后端，数据库容器会继续运行。停止容器并保留数据：

```sh
docker compose --env-file .env.dev -f docker-compose.dev.yml down
```

需要自定义开发配置时，可以复制 `.env.dev` 为 `.env.local`，然后运行 `ENV_FILE=.env.local ./scripts/dev-up.sh`。修改 Compose 的数据库名称或端口时，请同步更新 `DB_URL`。

### 使用已有 MySQL

推荐使用 MySQL 8.4 LTS。复制开发模板，修改 `.env.local` 中的 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 和首个管理员凭据，再执行：

```sh
cp .env.dev .env.local
# 编辑 .env.local 后再继续
ENV_FILE=.env.local ./scripts/database.sh init
ENV_FILE=.env.local ./start-local.sh
```

初始化账号需要有目标库的建表和写入权限。目标库尚未创建时，还需要有创建该库的权限。另开一个终端运行：

```sh
npm ci --prefix front-end
npm run dev --prefix front-end
```

前端开发代理默认连接 `http://127.0.0.1:8080`。如果修改了 `SERVER_PORT`，启动前端时同时设置 `VITE_API_PROXY_TARGET`。应用只在账号表为空时按配置创建首位管理员，后续可在界面中修改密码。

## 数据库和开发

前端使用 Vue 3、TypeScript 和 Vite，后端使用 Java 26、Spring Boot 和 jOOQ。账号与健康数据存储在 MySQL，登录会话保存在应用进程内存中。

[database/init.sql](database/init.sql) 是唯一的数据库定义文件。它在空库中创建全部表、约束、索引和两条事务锁记录。数据库名称由 Compose 或初始化命令选择。生产环境初始化、手动执行 SQL 和已有数据库的处理方式见 [数据库说明](database/README.md)。

```sh
./mvnw clean verify
npm ci --prefix front-end
npm run lint --prefix front-end
npm run build --prefix front-end
```

Maven 构建从同一份 SQL 离线生成 jOOQ 类型。可选的 MySQL 集成测试会重置专用数据库 `health_management_test` 中的应用表，设置 `HEALTH_TEST_DB_URL`、`HEALTH_TEST_DB_USERNAME` 和 `HEALTH_TEST_DB_PASSWORD` 后运行。接口和认证见 [API 文档](docs/API.md)，前端配置见 [前端说明](front-end/README.md)。

## 部署配置

先用初始化账号准备数据库，再让应用使用具备业务读写权限的账号。参照 [.env.prod](.env.prod)，通过部署平台注入 `SPRING_PROFILES_ACTIVE=prod`、数据库连接、首个管理员凭据和允许的前端来源。使用 HTTPS，生产配置强制启用 Secure 会话 Cookie。

生产前端可部署 `front-end/dist/`，将页面路由回退至 `index.html`，并把同一域名下的 `/api` 转发给后端。当前会话和导入任务在应用进程中运行，部署一个应用实例，并为上传和临时文件预留相应空间。生产数据库连接、上传大小等配置见 [部署模板](.env.prod)。

请在 Git 仓库之外保存真实健康导出、GPS 轨迹、数据库备份和凭据。

## 许可证

[MIT License](LICENSE)
