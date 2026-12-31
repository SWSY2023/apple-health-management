# 参与贡献

从项目根目录运行提交前检查：

```sh
for script in mvnw start-local.sh rebuild-and-start-local.sh scripts/*.sh; do
    bash -n "$script" || exit
done
./mvnw clean verify
npm ci --prefix front-end
npm run lint --prefix front-end
npm run build --prefix front-end
```

修改数据库结构时，请更新 [database/init.sql](database/init.sql)，并在空 MySQL 库上验证初始化和集成测试。修改接口时请同步更新 [docs/API.md](docs/API.md)。

提交说明应包含变更目的、验证命令和对已有数据库的影响。请在仓库之外保存凭据、数据库备份和真实健康数据，提交时排除 IDE 配置与生成文件。
