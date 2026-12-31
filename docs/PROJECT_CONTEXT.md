# 项目架构

- Vue 前端通过 HTTP API 访问 Spring Boot 后端。
- 时间戳以 UTC 存储，业务日期按 `Asia/Shanghai` 聚合。
- 健康数据按 `user_id` 隔离，查询和导入绑定当前登录用户。
- 会话保存在应用进程内存中，当前部署模型为单实例。

## 后端模块

- `health` 保存体重和体脂样本，并提供身体成分查询。
- `apple` 解析 Apple Health 导出压缩包，保存记录、运动、轨迹、睡眠和活动圆环。
- `fatloss` 基于体成分、活动能耗和运动数据提供减脂分析。
- `user` 保存账号、角色、密码哈希和账号状态。
- `security` 管理会话、CSRF、CORS 和当前用户校验。

## 数据库

[database/init.sql](../database/init.sql) 是数据库结构的来源。默认 Maven 构建从这份脚本离线生成 jOOQ 类型，生成目录为 `target/generated-sources/jooq`。应用启动前先完成数据库初始化，运行账号使用业务读写权限。

## 导入

Apple 导入采用后台单线程处理，写入使用幂等 upsert。任务失败时记录为 `FAILED`，已提交的批次会保留，可重新导入同一个包。自托管部署应监控临时文件空间。

## 配置

`.env.dev` 提供本地开发默认值，`.env.prod` 列出生产配置。`mvnw` 从选定配置文件补充环境变量，同名的显式环境变量优先。机器上的私有配置可保存在已忽略的 `.env.local`。
