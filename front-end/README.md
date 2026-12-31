# Health Management UI · 个人健康管理前端

在浏览器中查看体重、体脂率、运动和睡眠的长期变化。你可以上传 Apple 健康导出的 ZIP 文件，跟踪后台导入进度，按时间区间查看图表并导出身体测量记录。

前端使用 Vue 3、TypeScript、Pinia、Vue Router、ECharts 和 Vite。仓库根目录的 Spring Boot 后端负责账户认证、文件解析、MySQL 存储和统计计算。登录和刷新页面读取的都是服务端数据，手机上的新记录需要另行同步。

## 功能

| 页面     | 路由         | 可查看或操作的内容                                  |
| -------- | ------------ | --------------------------------------------------- |
| 健康总览 | `/dashboard` | 最新身体指标、近期活动、体重趋势和导入状态          |
| 身体趋势 | `/weight`    | 按指标和时间范围查看测量记录，导出 CSV              |
| 运动活动 | `/activity`  | 每日步数、活动消耗和单次运动记录                    |
| 睡眠     | `/sleep`     | 每晚睡眠分期、时长和明细                            |
| 健康统计 | `/insights`  | 心肺与恢复、步态、跑步和听力指标                    |
| 减脂管理 | `/fatloss`   | 每日能量账本、28 天滚动摄入估算和体成分变化         |
| 数据同步 | `/sync`      | 上传 ZIP 数据包，查看导入进度、历史任务和数据集概况 |

桌面端使用侧栏，移动端使用底部导航。「外观与显示」支持浅色、深色、跟随系统以及关闭液态玻璃效果。应用会响应系统的减少动态效果偏好。

## 快速开始

首次运行整个项目时，按[仓库快速开始指南](../README.md)启动数据库和后端，并配置管理员账户。

如需单独启动前端，安装 Node.js 24.15.0 或更高的 24.x 版本及其自带的 npm。完整版本范围见 [package.json](./package.json)。从仓库根目录执行以下命令。

```sh
cd front-end
npm ci
npm run dev
```

访问 `http://127.0.0.1:5173`，用后端配置的账户登录。开发服务器仅监听本机，端口被占用时会退出。访问 `http://127.0.0.1:5173/api/status` 可以检查代理与后端的连接，正常时返回 `{"status":"up"}`。

首次导入时，在 iPhone「健康」App 中打开个人资料，选择「导出所有健康数据」。使用管理员账户登录网站，在「数据同步」页面选择导出的 ZIP 原文件，点击「开始导入」。上传完成后，后端会继续解析数据。你可以随时返回该页面查看任务状态。

## 环境配置

共享默认值放在 [`.env`](./.env)，各模式使用以下配置。

| 环境 | 配置文件                                 | 启动开发服务器     | 构建                                          |
| ---- | ---------------------------------------- | ------------------ | --------------------------------------------- |
| 开发 | [`.env.development`](./.env.development) | `npm run dev`      | `npm run build:development`                   |
| 测试 | [`.env.test`](./.env.test)               | `npm run dev:test` | `npm run build:test`                          |
| 生产 | [`.env.production`](./.env.production)   | —                  | `npm run build` 或 `npm run build:production` |

| 变量                    | 默认值                              | 用途                                                                         |
| ----------------------- | ----------------------------------- | ---------------------------------------------------------------------------- |
| `VITE_API_BASE_URL`     | 空                                  | 浏览器请求的后端基础地址。留空时访问同域 `/api`，指定地址时省略末尾的 `/api` |
| `VITE_API_PROXY_TARGET` | `http://127.0.0.1:8080`             | Vite 服务器接收到 `/api` 请求时转发的目标地址                                |
| `VUE_DEVTOOLS_ENABLED`  | 开发为 `true`，测试和生产为 `false` | 控制 Vue DevTools 插件的加载                                                 |

可以复制 [`.env.example`](./.env.example) 为 `.env.development.local`、`.env.test.local` 或 `.env.production.local`，仅取消需要覆盖的配置项的注释。例如，本机后端监听 8081 端口时，在 `.env.development.local` 写入以下一行。

```dotenv
VITE_API_PROXY_TARGET=http://127.0.0.1:8081
```

各模式共用的本地配置可以放在 `.env.local`。Git 会忽略这些本地覆盖文件。修改配置后请重启开发服务器，已部署的静态资源需要重新构建。`VITE_*` 的值可被浏览器读取，请将账户密码、令牌和数据库凭据保留在后端。

## 开发与贡献

以下命令均在 `front-end/` 中执行。使用 `npm ci` 按 [package-lock.json](./package-lock.json) 安装依赖。调整依赖时，使用 npm 更新锁文件并一同提交。

| 命令                 | 作用                                     |
| -------------------- | ---------------------------------------- |
| `npm run type-check` | 使用 vue-tsc 检查 TypeScript 和 Vue 模板 |
| `npm run lint`       | 依次运行 Oxlint 和 ESLint 检查代码       |
| `npm run lint:fix`   | 应用 Oxlint 和 ESLint 支持的自动修复     |
| `npm run format`     | 使用 Prettier 格式化 `src/`              |
| `npm run build`      | 运行类型检查并构建生产静态资源到 `dist/` |
| `npm run preview`    | 在本地预览上一次构建的静态资源           |

`build:test` 使用测试环境的配置生成静态资源。提交改动前，请运行 `npm run lint` 和 `npm run build`，并在拉取请求中说明改动范围和验证步骤。报告问题时，请使用脱敏后的示例数据和截图，避免公开个人健康记录或会话信息。

### 代码组织

```text
src/
├── api/          HTTP 客户端、接口方法与数据类型
├── components/   跨页面复用的图表、图标和分段控件
├── composables/  跨页面复用的组合式函数
├── layout/       桌面与移动端导航、账户和外观设置
├── lib/          日期、数字格式化与视觉效果工具
├── router/       路由表和登录会话检查
├── stores/       Pinia 账户状态与外观偏好
├── styles/       主题变量、基础样式、公共组件和无障碍规则
├── views/        按功能组织的页面、局部逻辑与样式
└── main.ts       应用入口
```

页面专属样式与对应的 Vue 文件放在同一功能目录，通过 `<style scoped src="./ExampleView.css"></style>` 引用。跨页面样式放入 `src/styles/`，由应用入口统一加载。

### 接口与数据

- 网站使用后端会话 Cookie。客户端请求携带凭据，写入操作使用后端提供的 CSRF 令牌。令牌保存在内存中，浏览器本地存储用于记录外观偏好。[HTTP 客户端](./src/api/client.ts) · [账户与测量接口](./src/api/health.ts)
- 身体测量数据中的体脂率使用百分数，例如 `24` 表示 `24%`。图表保留缺失的测量值，导入时间按 `Asia/Shanghai` 展示。[身体趋势图](./src/components/HealthTrendChart.vue)
- Apple 健康导入、运动、睡眠和统计接口集中在 `/api/apple` 下，减脂分析接口集中在 `/api/fatloss` 下。[Apple 健康接口](./src/api/apple.ts) · [减脂分析接口](./src/api/fatloss.ts)

## 部署

执行 `npm run build`，将 `dist/` 中的内容部署到静态服务器的站点根目录。生产环境使用 HTTPS，后端负责设置安全的会话 Cookie。

1. **同域部署**时，保持 `VITE_API_BASE_URL` 为空。配置反向代理，将 `/api/` 连同原始路径转发到后端。上传较大的健康数据包时，代理与后端都需要允许相应的请求体大小和上传时长。
2. **前端路由**使用 History 模式。对于 `/weight` 等前端路径，静态服务器找不到文件时应返回 `index.html`。API 请求应保留后端返回的状态码和响应体。
3. **跨域部署**时，在构建前将 `VITE_API_BASE_URL` 设为后端地址，例如 `https://api.example.com`。后端 CORS 配置需要允许前端的完整来源、凭据和 CSRF 请求头，并为实际部署域名配置会话 Cookie。
