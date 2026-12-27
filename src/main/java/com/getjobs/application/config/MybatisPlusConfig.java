package com.getjobs.application.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 拦截器配置。
 *
 * <p>分页插件负责把 Mapper 方法里的 {@code IPage} 参数翻译成 SQL 的 LIMIT/OFFSET，
 * 并自动生成 count 语句回填 total，业务代码不再自己 subList。</p>
 *
 * <p>注意两点：</p>
 * <ul>
 *   <li>3.5.9 起 {@code PaginationInnerInterceptor} 拆到了 {@code mybatis-plus-jsqlparser} 模块，
 *       starter 不再自带，pom/gradle 里要单独引，否则编译期找不到类。</li>
 *   <li>MyBatis-Plus 没有单独的 SQLite 方言类，{@link DbType#SQLITE} 走默认的 MySqlDialect，
 *       生成 {@code LIMIT ?, ?}；SQLite 原生支持这种写法，可以正常分页。</li>
 * </ul>
 */
@Configuration
public class MybatisPlusConfig {

    /** 单页最大条数，和前端导出时的 size=1000 对齐；再大按 1000 截断 */
    public static final long MAX_PAGE_SIZE = 1000L;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.SQLITE);
        pagination.setMaxLimit(MAX_PAGE_SIZE);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
