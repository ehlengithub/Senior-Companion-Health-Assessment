package org.company.nianglin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.company.nianglin.entity.ServiceSku;

/**
 * ServiceSku 数据访问接口（ADR-0025）。
 *
 * <p>服务商品表；通用 CRUD 由 {@link BaseMapper} 提供，本接口只声明复杂查询。</p>
 *
 * <p>⚠️ {@link ServiceSku} 不继承 {@code BaseEntity}，因此本 Mapper 的查询
 * <b>不会</b>自动附加 {@code deleted = 0} 条件 —— 本表也没有 {@code deleted} 列。
 * 「下架」由 {@code status = 0} 表达，与 {@code sys_dict} 同构。</p>
 *
 * @since ADR-0025
 */
@Mapper
public interface ServiceSkuMapper extends BaseMapper<ServiceSku> {
}
