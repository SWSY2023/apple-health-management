# 发布验证

1. 按 [快速开始](README.md#快速开始) 在干净环境启动。等待 MySQL 就绪，确认 `/api/status` 返回 `{"status":"up"}`，使用首次创建的管理员登录。
2. 在专用 MySQL 库运行 `./scripts/database.sh init` 和 `./scripts/database.sh check`。再次初始化应跳过，指向包含不完整表结构的库时应失败。
3. 按 [贡献指南](CONTRIBUTING.md) 执行构建和检查。使用专用库 `health_management_test` 运行 MySQL 集成测试，覆盖按用户隔离、时间精度、账号变更和重复导入。
4. 在暂存区和准备公开的提交历史中检查私有配置、健康导出、GPS 轨迹、数据库备份和生成文件。
5. 上线前验证 HTTPS、CORS、运行账号权限和上传临时文件空间。
