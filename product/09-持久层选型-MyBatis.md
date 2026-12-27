# 持久层选型：为什么在投递工作台用 MyBatis（动态 SQL）

> 结论先行：投递记录页天然是「多条件筛选 + 排序 + 分页 + 状态统计」，正好落在 MyBatis 动态 SQL 的甜点区。本次把 Boss 岗位列表与统计从「全量查回 + 内存过滤/分页/聚合」改成 XML Mapper 的 SQL 过滤、SQL 分页和 SQL 分组聚合。

## 一、改造前的问题

项目已经在用 MyBatis-Plus 3.5.9 + SQLite，但只用到 `BaseMapper` 和 `QueryWrapper`，`mapper-locations` 配了却没有一个 XML 文件。实际查询是这样做的：

| 接口 | 改造前 | 问题 |
| --- | --- | --- |
| `GET /api/boss/list` | `QueryWrapper` 拼条件 → `selectList` 全量查回 → Java 按薪资区间过滤 → `subList` 截页 | 每次翻页都全表扫；分页是内存假分页；排序写死 `created_at DESC`，没有排序入参 |
| `GET /api/boss/stats` | `selectList` 全量查回 → stream `groupingBy` 统计 8 个维度 | 统计口径散在 Java 代码里，和列表条件各写一遍，容易漂移 |

## 二、为什么选 MyBatis，而不是手写 JDBC 或 JPA

| 方案 | 适合什么 | 在本仓库的取舍 |
| --- | --- | --- |
| 手写 JDBC | 单表、少量固定 SQL | 动态条件要手拼 WHERE 和参数下标，筛选维度一多就难维护 |
| JPA / Hibernate | 领域模型复杂、以实体为中心 | 动态筛选和分组统计要落到 Criteria / JPQL，SQL 不直观 |
| **MyBatis XML** | **多条件动态 SQL + 分页 + 聚合报表** | 条件用 `<if>` / `<foreach>` 声明，聚合用 `GROUP BY` + `ResultMap` 映射，SQL 可直接审阅 |

同类项目的反例：`anime-production-committee/services/cloud` 只有「单键云存档 + 排行榜」，依赖是 `spring-boot-starter-jdbc` + PostgreSQL + Redis，用 JDBC 足够；为了凑技术栈硬塞第二套持久层，只会增加配置和维护成本。MyBatis 放在本仓库的岗位/投递数据上才合理。

## 三、落地内容

### 1. XML Mapper：`src/main/resources/mapper/BossJobDataMapper.xml`

- **条件复用**：`<sql id="jobFilterConditions">` 一份条件片段，列表查询和 8 个统计查询全部 `<include>`，保证「列表筛出什么，统计就统计什么」。
- **动态条件**：状态多选用 `<foreach>` 生成 `IN (...)`；城市/经验/学历/关键词/猎头过滤用 `<if>`；薪资区间用 `<sql id="salaryMedianK">` 表达式在 SQL 里算中位数 K。
- **口径一致**：SQL 的薪资表达式与 `BossService.parseSalary` 同口径（只认 `N-MK` / `NK`，可带 `·N薪`；面议、空值、字体混淆后的 PUA 字符薪资都判 `NULL`）。已用本机库全量数据逐行对账，0 处不一致。
- **聚合查询**：状态、城市 TOP10、行业 TOP10、公司 TOP10、经验、学历、日期趋势、HR 活跃度共 8 个 `GROUP BY` 查询，统一用 `bucketCountMap` 把 `name / cnt` 映射成 `BucketCount`；空值统一归「未知」。
- **ResultMap**：列表查询用 `jobDataMap` 显式映射全部 23 列，不依赖下划线转驼峰的隐式推断。

### 2. 分页插件：`MybatisPlusConfig`

- 注册 `MybatisPlusInterceptor` + `PaginationInnerInterceptor(DbType.SQLITE)`，单页上限 1000（和前端导出 `size=1000` 对齐）。
- 两个踩坑点写在配置类注释里：MyBatis-Plus 3.5.9 起分页拦截器拆到 `mybatis-plus-jsqlparser` 模块，要单独引依赖；SQLite 没有独立方言类，走默认方言生成 `LIMIT ?, ?`，SQLite 原生支持。

### 3. 排序白名单与 `#{}` / `${}` 边界

- `/api/boss/list` 新增 `sort`、`order` 两个入参，`sort` 只接受前端字段名（`createdAt` / `id` / `companyName` / `jobName` / `location` / `deliveryStatus` / `experience` / `degree`），`order` 只接受 `ASC` / `DESC`。
- **所有值一律 `#{}` 预编译**；列名和方向没法用 `#{}` 占位，只能用 `${}` 拼接，所以 `${}` 的取值只能来自 `BossService` 里的 `SORT_COLUMNS` 白名单映射结果，Controller 不把原始入参往下透传。
- 非法字段或方向直接抛 `IllegalArgumentException`，由 `BossAnalyticsController` 的 `@ExceptionHandler` 返回 400，不静默回落默认排序。

### 4. 测试：`BossJobQueryIntegrationTest`

`@MybatisTest` 切片 + 临时 SQLite 文件库（不碰 `db/getjobs.db`），注册与线上同一套分页拦截器，6 个用例：

1. 空条件：全量返回、默认排序、首页 / 末页 / 越界页、`page/size` 归一化与上限截断
2. 全条件组合：状态 `IN` + 城市 + 经验 + 学历 + 关键词 + 猎头过滤 + 薪资区间
3. 薪资区间：SQL 过滤结果与 Java `parseSalary` 逐行一致（含面议、空值、PUA 字符薪资）
4. 排序白名单：合法字段生效；原始列名、拼接注入、非法方向全部拒绝且表数据完好
5. 统计聚合：KPI、8 个维度、空值归「未知」、薪资分桶
6. 统计与列表对账：同一套筛选条件下 `stats.total == list.total`

## 四、边界与没做的事

- 本库 `boss_data` 没有独立的「方向」列，统计维度用的是现有的状态 / 城市 / 行业 / 公司 / 经验 / 学历 / 日期 / HR 活跃度，没有为了凑维度虚构字段。
- 薪资均值与分桶仍在 Java 里用 `parseSalary` 算，SQL 只按同一套筛选条件取 `salary` 一列，避免维护两份薪资分桶逻辑。
- 无参的旧方法 `getBossStats()`（原生 JDBC 统计）未改动，当前接口走的是带筛选参数的重载。
