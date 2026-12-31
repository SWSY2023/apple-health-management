# 数据库初始化

[init.sql](init.sql) 定义 MySQL 的 11 张应用表、索引、约束和两条事务锁记录。应用第一次启动时，如果账号表为空，会读取 `HEALTH_ADMIN_USERNAME` 和 `HEALTH_ADMIN_PASSWORD` 来创建管理员。

## 新部署

开发用 Docker Compose 首次创建数据卷时，会创建 `DB_SCHEMA` 指定的库并执行 `init.sql`。也可以用初始化账号连接已有的 MySQL 8.4 LTS 或 9.x：

```sh
ENV_FILE=.env.local ./scripts/database.sh init
ENV_FILE=.env.local ./scripts/database.sh check
```

`init` 从 `DB_URL` 读取库名，按需创建数据库，再执行脚本。目标库已包含应用表和两条锁记录时会跳过；检测到其他表或部分初始化时会退出，请核实目标库后使用新的空库。MySQL 会逐条提交 DDL，初始化中途失败时应先查看已创建的对象。

如果管理员已经建好了空库，也可以用 MySQL 客户端执行：

```sh
mysql --default-character-set=utf8mb4 -h 127.0.0.1 -u YOUR_SETUP_USER -p YOUR_EMPTY_DATABASE < database/init.sql
```

生产应用使用具备业务读写权限的数据库账号。启动应用时无需 DDL 权限。

## 已有数据库

已经与本脚本结构一致的数据库可以继续使用。旧版本或结构不明的数据库应先备份并比对结构，在测试副本中验证升级或数据导入。不要对已有数据的库直接运行 `init.sql`。保留 Docker 数据卷会保留其中的数据和表结构。
