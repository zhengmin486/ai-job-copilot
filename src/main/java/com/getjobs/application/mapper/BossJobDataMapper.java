package com.getjobs.application.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.getjobs.application.dto.BossJobQuery;
import com.getjobs.application.dto.BucketCount;
import com.getjobs.application.entity.BossJobDataEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface BossJobDataMapper extends BaseMapper<BossJobDataEntity> {

    /**
     * 动态筛选 + 分页（XML: mapper/BossJobDataMapper.xml#selectJobPage）。
     * 第一个参数是分页对象，PaginationInnerInterceptor 自动补 LIMIT 并把 count 回填到 page.total；
     * 返回 List 而不是 IPage，是为了原生 MyBatis 的 MapperMethod 也能识别（它不认 IPage 返回值）。
     */
    List<BossJobDataEntity> selectJobPage(IPage<BossJobDataEntity> page, @Param("q") BossJobQuery query);

    List<BucketCount> countByStatus(@Param("q") BossJobQuery query);

    List<BucketCount> countByCity(@Param("q") BossJobQuery query);

    List<BucketCount> countByIndustry(@Param("q") BossJobQuery query);

    List<BucketCount> countByCompany(@Param("q") BossJobQuery query);

    List<BucketCount> countByExperience(@Param("q") BossJobQuery query);

    List<BucketCount> countByDegree(@Param("q") BossJobQuery query);

    List<BucketCount> countByDay(@Param("q") BossJobQuery query);

    List<BucketCount> countHrActivity(@Param("q") BossJobQuery query);

    List<String> selectSalaries(@Param("q") BossJobQuery query);
}
