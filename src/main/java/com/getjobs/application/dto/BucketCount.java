package com.getjobs.application.dto;

import lombok.Data;

/**
 * GROUP BY 聚合查询的通用行结果，由 BossJobDataMapper.xml 的 bucketCountMap 映射。
 */
@Data
public class BucketCount {
    /** 分组名（状态 / 城市 / 行业 / 公司 / 经验 / 学历 / 日期 / HR 名），空值统一归为「未知」 */
    private String name;
    /** 该分组的记录数 */
    private long count;
}
