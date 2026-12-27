package com.getjobs.application.dto;

import lombok.Data;

import java.util.List;

/**
 * 岗位列表 / 统计聚合共用的筛选条件，字段名直接对应 BossJobDataMapper.xml 里的参数名。
 * 列表和统计共用同一份条件对象，保证两边筛出来的集合永远一致。
 */
@Data
public class BossJobQuery {
    /** 投递状态多选（IN 查询），空表示不限 */
    private List<String> statuses;
    private String location;
    private String experience;
    private String degree;
    /** 薪资区间按中位数 K 过滤，面议 / 无法解析的记录不命中区间条件 */
    private Double minK;
    private Double maxK;
    /** 关键词同时匹配公司名、岗位名、HR 名 */
    private String keyword;
    /** true 时排除 HR 职位含「猎头」的岗位（hr_position 为空视为非猎头） */
    private boolean filterHeadhunter;

    /**
     * 以下两个字段会拼进 ORDER BY 的 ${}，只能由 Service 用白名单映射后的值填充，
     * 不允许直接透传前端入参。
     */
    private String orderByColumn;
    private String orderDirection;
}
