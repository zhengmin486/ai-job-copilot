package com.getjobs.application.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.getjobs.application.config.DataMapperConfig;
import com.getjobs.application.config.MybatisPlusConfig;
import com.getjobs.application.dto.BossJobQuery;
import com.getjobs.application.entity.BossJobDataEntity;
import com.getjobs.application.mapper.BlacklistMapper;
import com.getjobs.application.mapper.BossConfigMapper;
import com.getjobs.application.mapper.BossIndustryMapper;
import com.getjobs.application.mapper.BossJobDataMapper;
import com.getjobs.application.mapper.BossOptionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Boss 岗位动态筛选 / 分页 / 统计聚合的集成测试。
 *
 * <p>用 @MybatisTest 切片启动，数据源指向临时 SQLite 文件（不是真实的 db/getjobs.db），
 * 每个用例前重建 boss_data 表并灌 7 条固定样本；MyBatis-Plus 分页插件通过
 * @Import(MybatisPlusConfig.class) 注册，和线上走同一套拦截器。</p>
 */
@MybatisTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DataMapperConfig.class, MybatisPlusConfig.class})
// @MybatisTest 默认 @Transactional；这里测试要自己 DROP/CREATE 表并跨连接核对，关掉测试事务让 DDL/INSERT 立即提交
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BossJobQueryIntegrationTest {

    private static final Path DB_FILE = createTempDb();

    private static Path createTempDb() {
        try {
            Path path = Files.createTempFile("boss-job-query-test-", ".db");
            path.toFile().deleteOnExit();
            return path;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DB_FILE.toAbsolutePath());
        registry.add("spring.datasource.driver-class-name", () -> "org.sqlite.JDBC");
        registry.add("mybatis.mapper-locations", () -> "classpath*:/mapper/**/*.xml");
        registry.add("mybatis.configuration.map-underscore-to-camel-case", () -> "true");
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private BossJobDataMapper mapper;

    private BossService service;

    /** id -> salary，供「SQL 薪资区间 vs Java parseSalary」一致性用例对照 */
    private final Map<Integer, String> salaryById = new LinkedHashMap<>();

    @BeforeEach
    void resetSchemaAndSeed() throws Exception {
        salaryById.clear();
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS boss_data");
            st.execute("""
                    CREATE TABLE boss_data (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        encrypt_id TEXT, encrypt_user_id TEXT, company_name TEXT, job_name TEXT,
                        salary TEXT, location TEXT, experience TEXT, degree TEXT, hr_name TEXT,
                        hr_position TEXT, hr_active_status TEXT, delivery_status TEXT,
                        job_description TEXT, job_url TEXT, recruitment_status TEXT,
                        company_address TEXT, industry TEXT, introduce TEXT, financing_stage TEXT,
                        company_scale TEXT, created_at TEXT, updated_at TEXT
                    )""");
        }
        // id, 公司, 岗位, 薪资, 城市, 经验, 学历, HR, HR职位, HR活跃, 状态, 行业, created_at
        insertRow(1, "甲公司", "Java开发", "10-15K", "上海", "1-3年", "本科",
                "张三", "招聘专员", "刚刚活跃", "已投递", "互联网", "2026-12-01T09:00:00");
        insertRow(2, "乙公司", "Python开发", "15-30K·15薪", "上海", "1-3年", "本科",
                "李四", "猎头顾问", "今日活跃", "已投递", "人工智能", "2026-12-02T10:00:00");
        insertRow(3, "丙公司", "测试工程师", "8-12K", "杭州", "应届", "本科",
                "王五", null, "3日内活跃", "未投递", "互联网", "2026-12-02T11:00:00");
        insertRow(4, "丁公司", "产品经理", "面议", "深圳", "3-5年", "硕士",
                "赵六", "HRBP", null, "已过滤", "金融", "2026-12-03T08:30:00");
        insertRow(5, "戊公司", "全栈开发", "20K", "上海", "1-3年", "本科",
                "张三", "技术总监", "刚刚活跃", "投递失败", "人工智能", "2026-12-03T09:00:00");
        insertRow(6, "己公司", "前端开发", null, "北京", "应届", "大专",
                null, null, "刚刚活跃", "未投递", null, null);
        insertRow(7, "庚公司", "数据开发", "6-8K", "杭州", "应届", "本科",
                "周七", "招聘主管", "刚刚活跃", "已投递", "互联网", "2026-12-04T09:00:00");

        // BossService 只用到 bossJobDataMapper 和 dataSource，其余 mapper 用 mock 占位
        service = new BossService(
                mock(BossOptionMapper.class),
                mock(BossIndustryMapper.class),
                mock(BossConfigMapper.class),
                mock(BlacklistMapper.class),
                mapper,
                dataSource);
    }

    private void insertRow(int id, String company, String job, String salary, String location,
                           String experience, String degree, String hrName, String hrPosition,
                           String hrActiveStatus, String deliveryStatus, String industry,
                           String createdAt) throws Exception {
        String sql = """
                INSERT INTO boss_data (id, company_name, job_name, salary, location, experience, degree,
                    hr_name, hr_position, hr_active_status, delivery_status, industry, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            ps.setString(2, company);
            ps.setString(3, job);
            ps.setString(4, salary);
            ps.setString(5, location);
            ps.setString(6, experience);
            ps.setString(7, degree);
            ps.setString(8, hrName);
            ps.setString(9, hrPosition);
            ps.setString(10, hrActiveStatus);
            ps.setString(11, deliveryStatus);
            ps.setString(12, industry);
            ps.setString(13, createdAt);
            ps.setString(14, createdAt);
            ps.executeUpdate();
        }
        salaryById.put(id, salary);
    }

    private static BossJobQuery baseQuery() {
        BossJobQuery query = new BossJobQuery();
        query.setOrderByColumn("created_at");
        query.setOrderDirection("DESC");
        return query;
    }

    private BossService.PagedResult list(String sort, String order, int page, int size) {
        return service.listBossJobs(null, null, null, null, null, null, null, page, size, false, sort, order);
    }

    private static Map<String, Long> toMap(List<BossService.NameValue> values) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (BossService.NameValue v : values) {
            map.put(v.name, v.value);
        }
        return map;
    }

    // ---------------------------------------------------------------- 空条件 / 分页

    @Test
    void emptyConditions_returnsAllRowsWithRealSqlPagination() {
        BossService.PagedResult first = list(null, null, 1, 3);

        assertEquals(7, first.total);
        assertEquals(1, first.page);
        assertEquals(3, first.size);
        assertEquals(3, first.items.size());
        // 默认 created_at DESC：庚(12-04) > 戊(12-03 09:00) > 丁(12-03 08:30)
        assertEquals("庚公司", first.items.get(0).getCompanyName());
        assertEquals("戊公司", first.items.get(1).getCompanyName());
        assertEquals("丁公司", first.items.get(2).getCompanyName());
        // ResultMap 显式映射生效：关键字段都有值
        BossJobDataEntity top = first.items.get(0);
        assertEquals("数据开发", top.getJobName());
        assertEquals("6-8K", top.getSalary());
        assertEquals("杭州", top.getLocation());
        assertNotNull(top.getCreatedAt());

        // 最后一页只剩 1 条（created_at 为空的己公司，DESC 时排最后）
        BossService.PagedResult last = list(null, null, 3, 3);
        assertEquals(7, last.total);
        assertEquals(1, last.items.size());
        assertEquals("己公司", last.items.get(0).getCompanyName());

        // 超出总页数：返回空列表，total 仍是 7
        BossService.PagedResult beyond = list(null, null, 4, 3);
        assertEquals(7, beyond.total);
        assertTrue(beyond.items.isEmpty());

        // 非法 page / size 归一化；size 超过上限按 1000 截断
        BossService.PagedResult normalized = list(null, null, 0, 0);
        assertEquals(1, normalized.page);
        assertEquals(20, normalized.size);
        assertEquals(7, normalized.items.size());

        BossService.PagedResult clamped = list(null, null, 1, 5000);
        assertEquals((int) MybatisPlusConfig.MAX_PAGE_SIZE, clamped.size);
        assertEquals(7, clamped.items.size());
    }

    // ---------------------------------------------------------------- 全条件组合

    @Test
    void fullConditions_combineForeachIfKeywordHeadhunterAndSalaryRange() {
        BossJobQuery query = baseQuery();
        query.setStatuses(List.of("已投递", "投递失败"));
        query.setLocation("上海");
        query.setExperience("1-3年");
        query.setDegree("本科");
        query.setKeyword("开发");
        query.setMinK(10.0);
        query.setMaxK(25.0);

        // 先关掉猎头过滤：命中甲(12.5K)、乙(22.5K)、戊(20K)
        query.setFilterHeadhunter(false);
        Page<BossJobDataEntity> withHeadhunterPage = new Page<>(1, 10);
        List<BossJobDataEntity> withHeadhunter = mapper.selectJobPage(withHeadhunterPage, query);
        assertEquals(3, withHeadhunterPage.getTotal());
        assertEquals(List.of("戊公司", "乙公司", "甲公司"), companies(withHeadhunter));

        // 打开猎头过滤：乙公司的 HR 职位是「猎头顾问」，被排除
        query.setFilterHeadhunter(true);
        Page<BossJobDataEntity> withoutHeadhunterPage = new Page<>(1, 10);
        List<BossJobDataEntity> withoutHeadhunter = mapper.selectJobPage(withoutHeadhunterPage, query);
        assertEquals(2, withoutHeadhunterPage.getTotal());
        assertEquals(List.of("戊公司", "甲公司"), companies(withoutHeadhunter));
    }

    private static List<String> companies(List<BossJobDataEntity> rows) {
        List<String> names = new ArrayList<>();
        for (BossJobDataEntity row : rows) names.add(row.getCompanyName());
        return names;
    }

    // ---------------------------------------------------------------- 薪资区间口径一致

    @Test
    void salaryRangeInSql_matchesJavaParseSalary() throws Exception {
        // 字体混淆后的 PUA 字符薪资：Java parseSalary 判为无法解析，SQL 也必须判 NULL，不能被 CAST 成 0
        insertRow(8, "辛公司", "运维开发", "\ue032\ue032-\ue033\ue031K·\ue032\ue035薪", "上海", "1-3年", "本科",
                "钱八", "招聘专员", "刚刚活跃", "未投递", "互联网", "2026-12-05T09:00:00");

        double[][] ranges = {{15.0, Double.NaN}, {Double.NaN, 10.0}, {10.0, 20.0}, {12.5, 12.5}};
        for (double[] range : ranges) {
            BossJobQuery query = baseQuery();
            if (!Double.isNaN(range[0])) query.setMinK(range[0]);
            if (!Double.isNaN(range[1])) query.setMaxK(range[1]);

            List<Integer> expected = new ArrayList<>();
            for (Map.Entry<Integer, String> entry : salaryById.entrySet()) {
                BossService.SalaryInfo info = BossService.parseSalary(entry.getValue());
                if (info == null || info.medianK == null) continue; // 面议 / 空值不命中区间
                boolean ok = true;
                if (query.getMinK() != null) ok = ok && info.medianK >= query.getMinK();
                if (query.getMaxK() != null) ok = ok && info.medianK <= query.getMaxK();
                if (ok) expected.add(entry.getKey());
            }
            expected.sort(Comparator.naturalOrder());

            List<Integer> actual = new ArrayList<>();
            for (BossJobDataEntity row : mapper.selectJobPage(new Page<>(1, 100), query)) {
                actual.add(row.getId().intValue());
            }
            actual.sort(Comparator.naturalOrder());
            assertEquals(expected, actual, "薪资区间 " + range[0] + "~" + range[1] + " 的 SQL 过滤结果应与 Java parseSalary 一致");
        }
    }

    // ---------------------------------------------------------------- 排序白名单

    @Test
    void sortWhitelist_onlyAllowsMappedColumnsAndKnownDirections() {
        // 合法字段：id ASC / DESC
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), ids(list("id", "ASC", 1, 100).items));
        assertEquals(List.of(7, 6, 5, 4, 3, 2, 1), ids(list("id", "DESC", 1, 100).items));

        // 合法字段：companyName 升序，结果与 Java 字符串排序一致
        List<String> expected = new ArrayList<>(List.of("甲公司", "乙公司", "丙公司", "丁公司", "戊公司", "己公司", "庚公司"));
        expected.sort(Comparator.naturalOrder());
        BossService.PagedResult byCompany = list("companyName", "asc", 1, 100);
        assertEquals(expected, companies(byCompany.items));

        // 非法字段：原始列名、拼接注入、未知字段一律拒绝
        assertThrows(IllegalArgumentException.class, () -> list("created_at", "ASC", 1, 20));
        assertThrows(IllegalArgumentException.class, () -> list("id; DROP TABLE boss_data", "ASC", 1, 20));
        assertThrows(IllegalArgumentException.class, () -> list("noSuchField", "ASC", 1, 20));
        // 非法方向同样拒绝
        assertThrows(IllegalArgumentException.class, () -> list("id", "ASC; DROP TABLE boss_data", 1, 20));
        assertThrows(IllegalArgumentException.class, () -> list("id", "sideways", 1, 20));

        // 注入尝试被拦在拼接之前，表和数据完好
        assertEquals(7, list(null, null, 1, 20).total);
    }

    private static List<Integer> ids(List<BossJobDataEntity> rows) {
        List<Integer> ids = new ArrayList<>();
        for (BossJobDataEntity row : rows) ids.add(row.getId().intValue());
        return ids;
    }

    // ---------------------------------------------------------------- 统计聚合

    @Test
    void stats_aggregateInSqlAndKeepResponseShape() {
        BossService.StatsResponse stats = service.getBossStats(null, null, null, null, null, null, null, false);

        assertEquals(7, stats.kpi.total);
        // 已投递：甲公司、乙公司、庚公司 3 条
        assertEquals(3, stats.kpi.delivered);
        assertEquals(2, stats.kpi.pending);
        assertEquals(1, stats.kpi.filtered);
        assertEquals(1, stats.kpi.failed);
        assertEquals(14.4, stats.kpi.avgMonthlyK, 0.0001);

        Map<String, Long> byStatus = toMap(stats.charts.byStatus);
        assertEquals(3L, byStatus.get("已投递"));
        assertEquals(2L, byStatus.get("未投递"));
        assertEquals(1L, byStatus.get("已过滤"));
        assertEquals(1L, byStatus.get("投递失败"));

        // TOP10 按数量降序：上海 3、杭州 2，其后北京/深圳各 1
        assertEquals("上海", stats.charts.byCity.get(0).name);
        assertEquals(3, stats.charts.byCity.get(0).value);
        assertEquals("杭州", stats.charts.byCity.get(1).name);
        assertEquals(2, stats.charts.byCity.get(1).value);
        Map<String, Long> byCity = toMap(stats.charts.byCity);
        assertEquals(1L, byCity.get("北京"));
        assertEquals(1L, byCity.get("深圳"));

        // 行业：互联网 3、人工智能 2、金融 1、空值归「未知」1
        Map<String, Long> byIndustry = toMap(stats.charts.byIndustry);
        assertEquals(3L, byIndustry.get("互联网"));
        assertEquals(2L, byIndustry.get("人工智能"));
        assertEquals(1L, byIndustry.get("金融"));
        assertEquals(1L, byIndustry.get("未知"));

        // 日期趋势按日期升序，created_at 为空的归「未知」排最后
        assertEquals(List.of("2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "未知"),
                stats.charts.dailyTrend.stream().map(v -> v.name).toList());
        assertEquals(List.of(1L, 2L, 2L, 1L, 1L),
                stats.charts.dailyTrend.stream().map(v -> v.value).toList());

        // HR 活跃度：只统计 hr_active_status 非空的 6 条；张三 2 条，hr_name 为空的归「未知」
        Map<String, Long> hrActivity = toMap(stats.charts.hrActivity);
        assertEquals(2L, hrActivity.get("张三"));
        assertEquals(1L, hrActivity.get("未知"));
        assertEquals(6L, hrActivity.values().stream().mapToLong(Long::longValue).sum());

        // 薪资分桶：中位数 7 / 10 / 12.5 / 20 / 22.5 → 动态上限 25K
        Map<String, Long> buckets = new LinkedHashMap<>();
        for (BossService.BucketValue bucket : stats.charts.salaryBuckets) {
            buckets.put(bucket.bucket, bucket.value);
        }
        // 分桶区间左闭右开：20K 与 22.5K 都落在 20-25K，15-20K 为空
        assertEquals(1L, buckets.get("0-10K"));
        assertEquals(2L, buckets.get("10-15K"));
        assertEquals(0L, buckets.get("15-20K"));
        assertEquals(2L, buckets.get("20-25K"));
        assertEquals(0L, buckets.get(">=25K"));
    }

    @Test
    void stats_applySameFiltersAsList() {
        // 只筛「已投递」+ 上海：甲公司、乙公司 2 条命中
        BossService.StatsResponse deliveredInShanghai =
                service.getBossStats(List.of("已投递"), "上海", null, null, null, null, null, false);
        assertEquals(2, deliveredInShanghai.kpi.total);
        assertEquals(2, deliveredInShanghai.kpi.delivered);
        assertEquals(1, deliveredInShanghai.charts.byCity.size());
        assertEquals("上海", deliveredInShanghai.charts.byCity.get(0).name);
        assertEquals(2, deliveredInShanghai.charts.byCity.get(0).value);

        // 关键词 + 猎头过滤与列表同一套条件：排除乙公司后剩 6 条
        BossService.StatsResponse noHeadhunter =
                service.getBossStats(null, null, null, null, null, null, null, true);
        assertEquals(6, noHeadhunter.kpi.total);
        assertFalse(toMap(noHeadhunter.charts.byCompany).containsKey("乙公司"));

        // 与列表 total 对账
        BossService.PagedResult listNoHeadhunter =
                service.listBossJobs(null, null, null, null, null, null, null, 1, 20, true, null, null);
        assertEquals(listNoHeadhunter.total, noHeadhunter.kpi.total);
    }
}
