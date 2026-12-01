# Framework 组件初始化 SQL

Framework 提供独立的组件 SQL 导出。每份源模板在导出文件中保留路径与 SHA-256。

```bash
python3 tools/export-schema.py
python3 tools/export-schema.py --vendor mysql
python3 tools/export-schema.py --check
python3 tools/export-schema.py --vendor mysql --check
```

[PostgreSQL](framework-schema.sql) · [MySQL](framework-schema-mysql.sql)

选择数据库方言对应的文件导入空 schema。宿主使用 Flyway 时，按所属应用配置的迁移位置初始化。
需要同时安装业务模块时，由工作区选定 Framework 导出与 Modules 源迁移后合成整库 SQL。
