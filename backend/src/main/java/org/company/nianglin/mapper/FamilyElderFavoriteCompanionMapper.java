package org.company.nianglin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.company.nianglin.entity.FamilyElderFavoriteCompanion;

/**
 * FamilyElderFavoriteCompanion 数据访问接口（V3.9）。
 *
 * <p>常用陪诊员收藏表；通用 CRUD 由 {@link BaseMapper} 提供。</p>
 *
 * <h3>⚠️ 本表的「删除」是物理删除</h3>
 *
 * <p>实体没有 {@code deleted} 列（理由见 {@code FamilyElderFavoriteCompanion} 的类注释），
 * 所以 {@code deleteById} / {@code delete(...)} 走的是真 {@code DELETE}。
 * 这是刻意的：取消收藏后必须能立刻重新收藏，逻辑删除会让唯一键
 * {@code uk_family_elder_companion} 把这条路堵死。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Mapper
public interface FamilyElderFavoriteCompanionMapper extends BaseMapper<FamilyElderFavoriteCompanion> {
}
